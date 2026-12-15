from __future__ import annotations

from dataclasses import dataclass, fields
from typing import Any
from zoneinfo import ZoneInfo

import aiosqlite

from ..db import Database
from ..devices.base import type_name
from ..devices.energy import EnergyState
from ..schemas import DeviceOut, DeviceStateOut
from ..timeutil import to_local


def _bool(v: Any) -> bool | None:
    return None if v is None else bool(v)


@dataclass(frozen=True)
class DeviceRecord:
    id: int
    mac: str
    host: str
    port: int
    name: str
    type_code: int | None
    firmware: str | None
    icon: str | None
    category: str | None
    token: str | None
    auto_off_minutes: int | None
    sort_order: int
    created_at: int
    updated_at: int
    online: bool | None
    relay: bool | None
    power_w: float | None
    temperature_c: float | None
    energy_total_wh: float
    energy_offset_wh: float
    last_boot_id: str | None
    last_energy_since_boot_ws: float | None
    has_energy_counter: bool
    consecutive_failures: int
    last_seen_at: int | None
    relay_on_since: int | None

    @classmethod
    def from_row(cls, row: aiosqlite.Row) -> DeviceRecord:
        values = {f.name: row[f.name] for f in fields(cls)}
        for key in ("online", "relay"):
            values[key] = _bool(values[key])
        values["has_energy_counter"] = bool(values["has_energy_counter"])
        values["energy_total_wh"] = values["energy_total_wh"] or 0.0
        values["energy_offset_wh"] = values["energy_offset_wh"] or 0.0
        values["consecutive_failures"] = values["consecutive_failures"] or 0
        return cls(**values)

    def energy_state(self) -> EnergyState:
        return EnergyState(
            total_wh=self.energy_total_wh,
            offset_wh=self.energy_offset_wh,
            boot_id=self.last_boot_id,
            counter_ws=self.last_energy_since_boot_ws,
            last_power_w=self.power_w,
            last_ts=self.last_seen_at,
            has_counter=self.has_energy_counter,
        )

    def to_out(self, tz: ZoneInfo) -> DeviceOut:
        return DeviceOut(
            id=self.id,
            mac=self.mac,
            host=self.host,
            port=self.port,
            name=self.name,
            type_code=self.type_code,
            type_name=type_name(self.type_code),
            firmware=self.firmware,
            icon=self.icon,
            category=self.category,
            has_token=bool(self.token),
            has_energy_counter=self.has_energy_counter,
            auto_off_minutes=self.auto_off_minutes,
            sort_order=self.sort_order,
            state=DeviceStateOut(
                online=self.online,
                relay=self.relay,
                power_w=self.power_w,
                temperature_c=self.temperature_c,
                energy_total_kwh=round(self.energy_total_wh / 1000.0, 6),
                last_seen_at=to_local(self.last_seen_at, tz),
                relay_on_since=to_local(self.relay_on_since, tz),
            ),
        )


_SELECT = """
SELECT d.id, d.mac, d.host, d.port, d.name, d.type_code, d.firmware, d.icon, d.category,
       d.token, d.auto_off_minutes, d.sort_order, d.created_at, d.updated_at,
       s.online, s.relay, s.power_w, s.temperature_c, s.energy_total_wh, s.energy_offset_wh,
       s.last_boot_id, s.last_energy_since_boot_ws, s.has_energy_counter,
       s.consecutive_failures, s.last_seen_at, s.relay_on_since
FROM devices d LEFT JOIN device_state s ON s.device_id = d.id
"""

DEVICE_COLUMNS = {
    "host", "port", "name", "type_code", "firmware", "icon", "category",
    "token", "auto_off_minutes", "sort_order",
}
STATE_COLUMNS = {
    "online", "relay", "power_w", "temperature_c", "energy_total_wh", "energy_offset_wh",
    "last_boot_id", "last_energy_since_boot_ws", "has_energy_counter",
    "consecutive_failures", "last_seen_at", "relay_on_since",
}


class DeviceRepository:
    def __init__(self, db: Database) -> None:
        self.db = db

    async def get(self, device_id: int) -> DeviceRecord | None:
        row = await self.db.fetchone(_SELECT + " WHERE d.id = ?", (device_id,))
        return DeviceRecord.from_row(row) if row else None

    async def get_by_mac(self, mac: str) -> DeviceRecord | None:
        row = await self.db.fetchone(_SELECT + " WHERE d.mac = ?", (mac,))
        return DeviceRecord.from_row(row) if row else None

    async def list(self) -> list[DeviceRecord]:
        rows = await self.db.fetchall(_SELECT + " ORDER BY d.sort_order, d.name COLLATE NOCASE, d.id")
        return [DeviceRecord.from_row(r) for r in rows]

    async def ids(self) -> list[int]:
        return [r[0] for r in await self.db.fetchall("SELECT id FROM devices")]

    async def count(self) -> int:
        row = await self.db.fetchone("SELECT COUNT(*) FROM devices")
        return int(row[0]) if row else 0

    async def insert(self, conn: aiosqlite.Connection, values: dict[str, Any], now: int) -> int:
        cols = ["mac", *sorted(k for k in values if k in DEVICE_COLUMNS)]
        params = [values[c] for c in cols] + [now, now]
        placeholders = ", ".join("?" for _ in params)
        cur = await conn.execute(
            f"INSERT INTO devices ({', '.join(cols)}, created_at, updated_at) VALUES ({placeholders})",
            params,
        )
        device_id = cur.lastrowid
        await cur.close()
        await conn.execute("INSERT INTO device_state (device_id) VALUES (?)", (device_id,))
        return int(device_id)

    async def update_device(self, conn: aiosqlite.Connection, device_id: int, values: dict[str, Any], now: int) -> None:
        unknown = set(values) - DEVICE_COLUMNS
        if unknown:
            raise ValueError(f"unknown device columns: {unknown}")
        if not values:
            return
        assignments = ", ".join(f"{k} = ?" for k in values)
        await conn.execute(
            f"UPDATE devices SET {assignments}, updated_at = ? WHERE id = ?",
            [*values.values(), now, device_id],
        )

    async def update_state(self, conn: aiosqlite.Connection, device_id: int, values: dict[str, Any]) -> None:
        unknown = set(values) - STATE_COLUMNS
        if unknown:
            raise ValueError(f"unknown state columns: {unknown}")
        if not values:
            return
        assignments = ", ".join(f"{k} = ?" for k in values)
        await conn.execute(
            f"UPDATE device_state SET {assignments} WHERE device_id = ?", [*values.values(), device_id]
        )

    async def delete(self, conn: aiosqlite.Connection, device_id: int) -> None:
        # Schedules and timers point at devices without a foreign key (the
        # target can also be a group or scene), so clean them up explicitly.
        await conn.execute("DELETE FROM schedules WHERE target_type = 'device' AND target_id = ?", (device_id,))
        await conn.execute("DELETE FROM timers WHERE target_type = 'device' AND target_id = ?", (device_id,))
        await conn.execute("DELETE FROM devices WHERE id = ?", (device_id,))
