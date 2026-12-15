"""Power, temperature and offline rules.

Every rule keeps a small state machine in rules.runtime (JSON), so a restart
in the middle of a washing cycle does not lose track of it.
"""

from __future__ import annotations

import json
import logging
from typing import Any
from zoneinfo import ZoneInfo

from ..clock import Clock
from ..db import Database
from ..devices.base import Reading
from pydantic import ValidationError

from ..errors import AppError, not_found
from ..schemas import RuleIn, RuleOut, RulePatch
from ..timeutil import to_local
from .control import ControlService
from .events import EventLog
from .notify import Notifier
from .repository import DeviceRecord, DeviceRepository

log = logging.getLogger(__name__)

PARAM_FIELDS = ("power_above_w", "power_below_w", "duration_minutes", "temperature_above_c", "notify_recovery")
REQUIRED = {
    "finished": ("power_above_w", "power_below_w", "duration_minutes"),
    "threshold": ("power_above_w", "duration_minutes"),
    "temperature": ("temperature_above_c",),
    "offline": ("duration_minutes",),
    "standby": ("power_below_w", "duration_minutes"),
}
# A single odd reading must not cut power, so the temperature has to be too
# high on this many consecutive polls.
TEMP_CONFIRMATIONS = 2


def fmt(v: float) -> str:
    return f"{v:.1f}".rstrip("0").rstrip(".")


def validate_rule(rule: RuleIn) -> None:
    missing = [f for f in REQUIRED[rule.type] if getattr(rule, f) is None]
    if missing:
        raise AppError(422, "missing_rule_fields", f"{rule.type} rule needs {', '.join(missing)}",
                       {"fields": missing})
    if rule.type == "finished" and rule.power_below_w >= rule.power_above_w:  # type: ignore[operator]
        raise AppError(422, "invalid_rule", "power_below_w must be lower than power_above_w")
    if rule.type == "offline" and rule.switch_off:
        raise AppError(422, "invalid_rule", "an offline device cannot be switched off")
    if not rule.notify and not rule.switch_off:
        raise AppError(422, "invalid_rule", "rule has no action: enable notify and/or switch_off")


class RuleService:
    def __init__(
        self,
        db: Database,
        clock: Clock,
        tz: ZoneInfo,
        repo: DeviceRepository,
        control: ControlService,
        events: EventLog,
        notifier: Notifier,
    ) -> None:
        self.db = db
        self.clock = clock
        self.tz = tz
        self.repo = repo
        self.control = control
        self.events = events
        self.notifier = notifier

    # -- CRUD ----------------------------------------------------------------

    def _out(self, row) -> RuleOut:
        params = json.loads(row["params"] or "{}")
        runtime = json.loads(row["runtime"] or "{}")
        return RuleOut(
            id=row["id"], device_id=row["device_id"], type=row["type"], name=row["name"],
            enabled=bool(row["enabled"]), notify=bool(row["notify"]), switch_off=bool(row["switch_off"]),
            priority=row["priority"], cooldown_minutes=row["cooldown_minutes"],
            status=runtime.get("phase", "idle"),
            last_triggered_at=to_local(row["last_triggered_at"], self.tz),
            **{k: params.get(k) for k in PARAM_FIELDS if k != "notify_recovery"},
            notify_recovery=bool(params.get("notify_recovery", False)),
        )

    async def list(self, device_id: int | None = None) -> list[RuleOut]:
        if device_id is None:
            rows = await self.db.fetchall("SELECT * FROM rules ORDER BY device_id, id")
        else:
            rows = await self.db.fetchall("SELECT * FROM rules WHERE device_id = ? ORDER BY id", (device_id,))
        return [self._out(r) for r in rows]

    async def get(self, rule_id: int) -> RuleOut:
        row = await self.db.fetchone("SELECT * FROM rules WHERE id = ?", (rule_id,))
        if row is None:
            raise not_found("rule", rule_id)
        return self._out(row)

    async def create(self, data: RuleIn) -> RuleOut:
        if await self.repo.get(data.device_id) is None:
            raise AppError(422, "unknown_device", f"device {data.device_id} does not exist")
        validate_rule(data)
        rule_id = await self.db.execute(
            "INSERT INTO rules (device_id, type, name, enabled, params, notify, switch_off, priority, "
            "cooldown_minutes, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (data.device_id, data.type, data.name, int(data.enabled), self._params(data), int(data.notify),
             int(data.switch_off), data.priority, data.cooldown_minutes, int(self.clock.now())),
        )
        return await self.get(rule_id)

    async def update(self, rule_id: int, patch: RulePatch) -> RuleOut:
        cur = await self.get(rule_id)
        base = cur.model_dump(exclude={"id", "status", "last_triggered_at"})
        # Generated clients often send null for every field they leave alone;
        # for the non-nullable settings null means "unchanged".
        changes = {
            k: v for k, v in patch.model_dump(exclude_unset=True).items()
            if v is not None or k in ("power_above_w", "power_below_w", "duration_minutes", "temperature_above_c")
        }
        try:
            merged = RuleIn(**{**base, **changes})
        except ValidationError as e:
            raise AppError(422, "invalid_rule", "rule is not valid", {"errors": e.errors(include_url=False, include_input=False)}) from e
        validate_rule(merged)
        params_changed = any(getattr(merged, f) != getattr(cur, f) for f in PARAM_FIELDS)
        async with self.db.transaction() as conn:
            await conn.execute(
                "UPDATE rules SET name = ?, enabled = ?, params = ?, notify = ?, switch_off = ?, priority = ?, "
                "cooldown_minutes = ? WHERE id = ?",
                (merged.name, int(merged.enabled), self._params(merged), int(merged.notify),
                 int(merged.switch_off), merged.priority, merged.cooldown_minutes, rule_id),
            )
            if params_changed or not merged.enabled:
                # Old progress was measured against old limits.
                await conn.execute("UPDATE rules SET runtime = '{}' WHERE id = ?", (rule_id,))
        return await self.get(rule_id)

    async def delete(self, rule_id: int) -> None:
        await self.get(rule_id)
        await self.db.execute("DELETE FROM rules WHERE id = ?", (rule_id,))

    @staticmethod
    def _params(rule: RuleIn) -> str:
        values = {k: getattr(rule, k) for k in PARAM_FIELDS if getattr(rule, k) is not None}
        if rule.type != "offline":
            values.pop("notify_recovery", None)
        return json.dumps(values)

    # -- evaluation ------------------------------------------------------------

    async def on_reading(self, prev: DeviceRecord, dev: DeviceRecord, reading: Reading) -> None:
        rows = await self.db.fetchall(
            "SELECT * FROM rules WHERE device_id = ? AND enabled = 1 "
            "AND type IN ('finished', 'threshold', 'temperature', 'standby')",
            (dev.id,),
        )
        for row in rows:
            await self._evaluate(row, dev, reading.power_w, reading.temperature_c)

    async def check_offline(self) -> None:
        rows = await self.db.fetchall("SELECT * FROM rules WHERE enabled = 1 AND type = 'offline'")
        for row in rows:
            dev = await self.repo.get(row["device_id"])
            if dev is not None:
                await self._evaluate(row, dev, None, None)

    async def _evaluate(self, row, dev: DeviceRecord, power: float | None, temp: float | None) -> None:
        now = int(self.clock.now())
        params: dict[str, Any] = json.loads(row["params"] or "{}")
        state: dict[str, Any] = json.loads(row["runtime"] or "{}")
        before = dict(state)
        fire: tuple[str, str] | None = None
        rtype = row["type"]
        label = row["name"] or dev.name
        p = power or 0.0

        if rtype == "finished":
            a, b, c = params["power_above_w"], params["power_below_w"], params["duration_minutes"]
            phase = state.get("phase", "idle")
            if phase == "idle":
                if p > a:
                    state = {"phase": "running"}
            elif phase == "running":
                if p < b:
                    state = {"phase": "ending", "since": now}
            elif phase == "ending":
                if p >= b:
                    state = {"phase": "running"}
                elif now - state["since"] >= c * 60:
                    state = {"phase": "idle"}
                    fire = (f"{label}: fertig",
                            f"Die Leistung liegt seit {fmt(c)} Minuten unter {fmt(b)} W.")

        elif rtype == "threshold":
            x, y = params["power_above_w"], params["duration_minutes"]
            if p > x:
                since = state.get("since", now)
                done = state.get("fired", False)
                state = {"phase": "above", "since": since, "fired": done}
                if not done and now - since >= y * 60:
                    state["fired"] = True
                    fire = (f"{label}: hohe Leistung",
                            f"Über {fmt(x)} W seit {fmt(y)} Minuten (aktuell {fmt(p)} W).")
            else:
                state = {"phase": "idle"}

        elif rtype == "temperature":
            x = params["temperature_above_c"]
            if temp is not None and temp > x:
                count = state.get("count", 0) + 1
                done = state.get("fired", False)
                state = {"phase": "above", "count": count, "fired": done}
                if not done and count >= TEMP_CONFIRMATIONS:
                    state["fired"] = True
                    fire = (f"{label}: Temperatur zu hoch",
                            f"{fmt(temp)} °C gemessen, Grenzwert {fmt(x)} °C.")
            elif temp is not None:
                state = {"phase": "idle"}

        elif rtype == "standby":
            # Switched on, but drawing only standby power: e.g. a TV left in standby.
            x, y = params["power_below_w"], params["duration_minutes"]
            if dev.relay and power is not None and power < x:
                since = state.get("since", now)
                done = state.get("fired", False)
                state = {"phase": "standby", "since": since, "fired": done}
                if not done and now - since >= y * 60:
                    state["fired"] = True
                    fire = (f"{label}: Standby", f"Seit {fmt(y)} Minuten unter {fmt(x)} W.")
            else:
                state = {"phase": "idle"}

        elif rtype == "offline":
            x = params["duration_minutes"]
            if dev.online is False and dev.last_seen_at is not None:
                done = state.get("fired", False)
                state = {"phase": "offline", "fired": done, "since": dev.last_seen_at,
                         "notified": state.get("notified", False)}
                if not done and now - dev.last_seen_at >= x * 60:
                    state["fired"] = True
                    fire = (f"{label}: offline", f"Seit {fmt(x)} Minuten nicht erreichbar.")
            else:
                if state.get("notified") and params.get("notify_recovery"):
                    minutes = max(1, (now - state.get("since", now)) // 60)
                    await self._recovered(row, dev, label, minutes)
                state = {"phase": "idle"}

        if state != before:
            await self.db.execute("UPDATE rules SET runtime = ? WHERE id = ?", (json.dumps(state), row["id"]))
        if fire is not None:
            sent = await self._fire(row, dev, *fire, now=now)
            if sent and rtype == "offline":
                # "Wieder online" only follows an offline notice that actually went out.
                state["notified"] = True
                await self.db.execute("UPDATE rules SET runtime = ? WHERE id = ?", (json.dumps(state), row["id"]))

    async def _recovered(self, row, dev: DeviceRecord, label: str, minutes: int) -> None:
        """Only sent after an offline notice, so it never comes without one; no cooldown."""
        title = f"{label}: wieder online"
        message = f"Nach {minutes} Minuten wieder erreichbar."
        await self.events.log(
            "rule_recovered", "rule", f"{title}. {message}", device_id=dev.id,
            data={"rule_id": row["id"], "offline_minutes": minutes},
        )
        if row["notify"]:
            self.notifier.submit(title, message, row["priority"], tags=["rule-offline"])

    async def _fire(self, row, dev: DeviceRecord, title: str, message: str, now: int) -> bool:
        """Returns False when the cooldown suppressed it."""
        last = row["last_triggered_at"]
        if last is not None and now - last < row["cooldown_minutes"] * 60:
            log.info("rule %s suppressed by cooldown", row["id"])
            return False
        await self.db.execute("UPDATE rules SET last_triggered_at = ? WHERE id = ?", (now, row["id"]))
        switched = False
        if row["switch_off"]:
            try:
                await self.control.switch(dev.id, "off", "rule")
                switched = True
            except AppError as e:
                message += f" Ausschalten fehlgeschlagen ({e.code})."
        if switched:
            message += " Das Gerät wurde ausgeschaltet."
        await self.events.log(
            "rule_triggered", "rule", f"{title}. {message}", device_id=dev.id,
            data={"rule_id": row["id"], "rule_type": row["type"], "switched_off": switched},
        )
        if row["notify"]:
            self.notifier.submit(title, message, row["priority"], tags=[f"rule-{row['type']}"])
        return True
