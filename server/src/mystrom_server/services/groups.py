from __future__ import annotations

import asyncio

from ..db import Database
from ..errors import AppError, not_found
from ..schemas import BulkSwitchOut, GroupIn, GroupOut, SceneAction, SceneIn, SceneOut, SwitchResult
from .control import ControlService
from .events import EventLog


async def ensure_devices_exist(db: Database, device_ids: list[int]) -> None:
    if not device_ids:
        return
    if len(set(device_ids)) != len(device_ids):
        raise AppError(422, "duplicate_device", "a device is listed more than once")
    placeholders = ",".join("?" for _ in device_ids)
    rows = await db.fetchall(f"SELECT id FROM devices WHERE id IN ({placeholders})", device_ids)
    missing = sorted(set(device_ids) - {r[0] for r in rows})
    if missing:
        raise AppError(422, "unknown_device", f"unknown device ids: {missing}", {"device_ids": missing})


async def switch_many(control: ControlService, pairs: list[tuple[int, str]], source: str) -> BulkSwitchOut:
    """Switch several plugs concurrently; per-plug lock keeps each plug consistent."""

    async def one(device_id: int, action: str) -> SwitchResult:
        try:
            dev = await control.switch(device_id, action, source)  # type: ignore[arg-type]
            return SwitchResult(device_id=device_id, ok=True, relay=dev.relay)
        except AppError as e:
            return SwitchResult(device_id=device_id, ok=False, error_code=e.code)

    results = list(await asyncio.gather(*(one(d, a) for d, a in pairs)))
    ok = sum(1 for r in results if r.ok)
    return BulkSwitchOut(results=results, ok_count=ok, failed_count=len(results) - ok)


class GroupService:
    def __init__(self, db: Database, control: ControlService) -> None:
        self.db = db
        self.control = control

    async def list(self) -> list[GroupOut]:
        groups = await self.db.fetchall("SELECT * FROM groups ORDER BY sort_order, name COLLATE NOCASE, id")
        members = await self.db.fetchall("SELECT group_id, device_id FROM group_members ORDER BY group_id, position")
        by_group: dict[int, list[int]] = {}
        for m in members:
            by_group.setdefault(m["group_id"], []).append(m["device_id"])
        return [
            GroupOut(id=g["id"], name=g["name"], icon=g["icon"], sort_order=g["sort_order"],
                     device_ids=by_group.get(g["id"], []))
            for g in groups
        ]

    async def get(self, group_id: int) -> GroupOut:
        for g in await self.list():
            if g.id == group_id:
                return g
        raise not_found("group", group_id)

    async def create(self, data: GroupIn) -> GroupOut:
        await ensure_devices_exist(self.db, data.device_ids)
        async with self.db.transaction() as conn:
            cur = await conn.execute(
                "INSERT INTO groups (name, icon, sort_order) VALUES (?, ?, ?)",
                (data.name, data.icon or None, data.sort_order),
            )
            group_id = cur.lastrowid
            await self._write_members(conn, group_id, data.device_ids)
        return await self.get(group_id)

    async def replace(self, group_id: int, data: GroupIn) -> GroupOut:
        await self.get(group_id)
        await ensure_devices_exist(self.db, data.device_ids)
        async with self.db.transaction() as conn:
            await conn.execute(
                "UPDATE groups SET name = ?, icon = ?, sort_order = ? WHERE id = ?",
                (data.name, data.icon or None, data.sort_order, group_id),
            )
            await conn.execute("DELETE FROM group_members WHERE group_id = ?", (group_id,))
            await self._write_members(conn, group_id, data.device_ids)
        return await self.get(group_id)

    async def delete(self, group_id: int) -> None:
        await self.get(group_id)
        async with self.db.transaction() as conn:
            await conn.execute("DELETE FROM schedules WHERE target_type = 'group' AND target_id = ?", (group_id,))
            await conn.execute("DELETE FROM timers WHERE target_type = 'group' AND target_id = ?", (group_id,))
            await conn.execute("DELETE FROM groups WHERE id = ?", (group_id,))

    async def switch(self, group_id: int, on: bool, source: str) -> BulkSwitchOut:
        group = await self.get(group_id)
        action = "on" if on else "off"
        return await switch_many(self.control, [(d, action) for d in group.device_ids], source)

    @staticmethod
    async def _write_members(conn, group_id: int, device_ids: list[int]) -> None:
        await conn.executemany(
            "INSERT INTO group_members (group_id, device_id, position) VALUES (?, ?, ?)",
            [(group_id, d, i) for i, d in enumerate(device_ids)],
        )


class SceneService:
    def __init__(self, db: Database, control: ControlService, events: EventLog) -> None:
        self.db = db
        self.control = control
        self.events = events

    async def list(self) -> list[SceneOut]:
        scenes = await self.db.fetchall("SELECT * FROM scenes ORDER BY sort_order, name COLLATE NOCASE, id")
        actions = await self.db.fetchall(
            "SELECT sa.scene_id, sa.device_id, sa.relay FROM scene_actions sa "
            "JOIN devices d ON d.id = sa.device_id ORDER BY sa.scene_id, d.sort_order, d.id"
        )
        by_scene: dict[int, list[SceneAction]] = {}
        for a in actions:
            by_scene.setdefault(a["scene_id"], []).append(SceneAction(device_id=a["device_id"], relay=bool(a["relay"])))
        return [
            SceneOut(id=s["id"], name=s["name"], icon=s["icon"], sort_order=s["sort_order"],
                     actions=by_scene.get(s["id"], []))
            for s in scenes
        ]

    async def get(self, scene_id: int) -> SceneOut:
        for s in await self.list():
            if s.id == scene_id:
                return s
        raise not_found("scene", scene_id)

    async def create(self, data: SceneIn) -> SceneOut:
        await ensure_devices_exist(self.db, [a.device_id for a in data.actions])
        async with self.db.transaction() as conn:
            cur = await conn.execute(
                "INSERT INTO scenes (name, icon, sort_order) VALUES (?, ?, ?)",
                (data.name, data.icon or None, data.sort_order),
            )
            scene_id = cur.lastrowid
            await self._write_actions(conn, scene_id, data.actions)
        return await self.get(scene_id)

    async def replace(self, scene_id: int, data: SceneIn) -> SceneOut:
        await self.get(scene_id)
        await ensure_devices_exist(self.db, [a.device_id for a in data.actions])
        async with self.db.transaction() as conn:
            await conn.execute(
                "UPDATE scenes SET name = ?, icon = ?, sort_order = ? WHERE id = ?",
                (data.name, data.icon or None, data.sort_order, scene_id),
            )
            await conn.execute("DELETE FROM scene_actions WHERE scene_id = ?", (scene_id,))
            await self._write_actions(conn, scene_id, data.actions)
        return await self.get(scene_id)

    async def delete(self, scene_id: int) -> None:
        await self.get(scene_id)
        async with self.db.transaction() as conn:
            await conn.execute("DELETE FROM schedules WHERE target_type = 'scene' AND target_id = ?", (scene_id,))
            await conn.execute("DELETE FROM scenes WHERE id = ?", (scene_id,))

    async def activate(self, scene_id: int, source: str) -> BulkSwitchOut:
        scene = await self.get(scene_id)
        result = await switch_many(
            self.control, [(a.device_id, "on" if a.relay else "off") for a in scene.actions], source
        )
        await self.events.log(
            "scene_activated", source, f"Szene «{scene.name}» aktiviert",
            data={"scene_id": scene.id, "ok": result.ok_count, "failed": result.failed_count},
        )
        return result

    @staticmethod
    async def _write_actions(conn, scene_id: int, actions: list[SceneAction]) -> None:
        await conn.executemany(
            "INSERT INTO scene_actions (scene_id, device_id, relay) VALUES (?, ?, ?)",
            [(scene_id, a.device_id, int(a.relay)) for a in actions],
        )
