from __future__ import annotations

import logging
from datetime import datetime, time, timedelta, timezone
from zoneinfo import ZoneInfo

from ..clock import Clock
from ..db import Database
from ..errors import not_found
from ..schemas import ScheduleIn, ScheduleOut, SchedulePatch
from ..sun import sun_event
from ..timeutil import to_local
from .actions import ActionRunner
from .events import EventLog

log = logging.getLogger(__name__)

# A schedule found overdue by more than this (server was down) is skipped:
# switching a heater on hours late is worse than not switching it.
MISSED_AFTER_S = 120


def weekdays_to_mask(days: list[int]) -> int:
    mask = 0
    for d in days:
        if not 1 <= d <= 7:
            raise ValueError(f"weekday {d} out of range 1..7")
        mask |= 1 << (d - 1)
    return mask


def mask_to_weekdays(mask: int) -> list[int]:
    return [d for d in range(1, 8) if mask & (1 << (d - 1))]


def resolve_local(day, hhmm: str, tz: ZoneInfo) -> int:
    """UTC timestamp of a local wall-clock time, with DST rules:

    - time in the spring-forward gap (e.g. 02:30 on the last Sunday of March)
      -> the first instant after the gap (03:00)
    - time that occurs twice in autumn -> the first occurrence
    """
    h, m = (int(x) for x in hhmm.split(":"))
    naive = datetime.combine(day, time(h, m))
    first = naive.replace(tzinfo=tz, fold=0)
    if first.astimezone(timezone.utc).astimezone(tz).replace(tzinfo=None) == naive:
        return int(first.timestamp())
    # Non-existent: walk forward from the earliest candidate until the local
    # clock has passed the requested time; that is the end of the gap.
    t = int(naive.replace(tzinfo=tz, fold=1).timestamp()) // 60 * 60
    while datetime.fromtimestamp(t, tz).replace(tzinfo=None) < naive:
        t += 60
    return t


def next_run(after: float, hhmm: str, mask: int, tz: ZoneInfo) -> int | None:
    """First run strictly after `after`."""
    if mask == 0:
        return None
    today = datetime.fromtimestamp(after, tz).date()
    for offset in range(0, 9):
        day = today + timedelta(days=offset)
        if not mask & (1 << day.weekday()):
            continue
        ts = resolve_local(day, hhmm, tz)
        if ts > after:
            return ts
    return None


def next_sun_run(
    after: float, event: str, offset_minutes: int, mask: int, tz: ZoneInfo, latitude: float, longitude: float,
) -> int | None:
    """First sunrise/sunset (plus offset) on an allowed weekday strictly after `after`.

    Weekdays refer to the local date of the sun event itself, so "sunset
    -30 min on Saturday" means Saturday's sunset.
    """
    if mask == 0:
        return None
    today = datetime.fromtimestamp(after, tz).date()
    for offset_days in range(0, 9):
        day = today + timedelta(days=offset_days)
        if not mask & (1 << day.weekday()):
            continue
        utc = sun_event(day, latitude, longitude, rising=event == "sunrise")
        if utc is None:
            continue
        ts = int(utc.timestamp()) + offset_minutes * 60
        if ts > after:
            return ts
    return None


class ScheduleService:
    def __init__(
        self, db: Database, clock: Clock, tz: ZoneInfo, runner: ActionRunner, events: EventLog,
        latitude: float = 47.3769, longitude: float = 8.5417,
    ) -> None:
        self.db = db
        self.clock = clock
        self.tz = tz
        self.runner = runner
        self.events = events
        self.latitude = latitude
        self.longitude = longitude

    def _next(self, after: float, trigger: str, time_local: str, offset: int, mask: int) -> int | None:
        if trigger == "time":
            return next_run(after, time_local, mask, self.tz)
        return next_sun_run(after, trigger, offset, mask, self.tz, self.latitude, self.longitude)

    def _out(self, row) -> ScheduleOut:
        trigger = row["trigger"]
        time_text = row["time_local"]
        if trigger != "time" and row["next_run_at"] is not None:
            # Clients that know nothing about sun schedules still show a sensible time.
            time_text = datetime.fromtimestamp(row["next_run_at"], self.tz).strftime("%H:%M")
        return ScheduleOut(
            id=row["id"],
            name=row["name"],
            target_type=row["target_type"],
            target_id=row["target_id"],
            action=row["action"],
            time=time_text,
            weekdays=mask_to_weekdays(row["weekdays"]),
            enabled=bool(row["enabled"]),
            next_run_at=to_local(row["next_run_at"], self.tz) if row["enabled"] else None,
            last_run_at=to_local(row["last_run_at"], self.tz),
            trigger=trigger,
            offset_minutes=row["offset_minutes"],
        )

    async def list(self, target_type: str | None = None, target_id: int | None = None) -> list[ScheduleOut]:
        sql, params = "SELECT * FROM schedules", []
        if target_type is not None:
            sql += " WHERE target_type = ? AND target_id = ?"
            params = [target_type, target_id]
        rows = await self.db.fetchall(sql + " ORDER BY time_local, id", params)
        return [self._out(r) for r in rows]

    async def get(self, schedule_id: int) -> ScheduleOut:
        row = await self.db.fetchone("SELECT * FROM schedules WHERE id = ?", (schedule_id,))
        if row is None:
            raise not_found("schedule", schedule_id)
        return self._out(row)

    async def create(self, data: ScheduleIn) -> ScheduleOut:
        await self.runner.validate(data.target_type, data.target_id, data.action)
        mask = weekdays_to_mask(data.weekdays)
        now = self.clock.now()
        nxt = self._next(now, data.trigger, data.time, data.offset_minutes, mask) if data.enabled else None
        schedule_id = await self.db.execute(
            "INSERT INTO schedules (name, target_type, target_id, action, time_local, weekdays, enabled, "
            "next_run_at, created_at, trigger, offset_minutes) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (data.name, data.target_type, data.target_id, data.action, data.time, mask,
             int(data.enabled), nxt, int(now), data.trigger, data.offset_minutes),
        )
        return await self.get(schedule_id)

    async def update(self, schedule_id: int, patch: SchedulePatch) -> ScheduleOut:
        cur = await self.get(schedule_id)
        stored = await self.db.fetchone("SELECT time_local FROM schedules WHERE id = ?", (schedule_id,))
        # For sun schedules `time` in the output is the next run, not what is stored.
        base = {**cur.model_dump(), "time": stored["time_local"]}
        merged = ScheduleIn(**{**base, **patch.model_dump(exclude_unset=True, exclude_none=True)})
        await self.runner.validate(merged.target_type, merged.target_id, merged.action)
        mask = weekdays_to_mask(merged.weekdays)
        nxt = (
            self._next(self.clock.now(), merged.trigger, merged.time, merged.offset_minutes, mask)
            if merged.enabled else None
        )
        async with self.db.transaction() as conn:
            await conn.execute(
                "UPDATE schedules SET name = ?, target_type = ?, target_id = ?, action = ?, time_local = ?, "
                "weekdays = ?, enabled = ?, next_run_at = ?, trigger = ?, offset_minutes = ? WHERE id = ?",
                (merged.name, merged.target_type, merged.target_id, merged.action, merged.time, mask,
                 int(merged.enabled), nxt, merged.trigger, merged.offset_minutes, schedule_id),
            )
        return await self.get(schedule_id)

    async def delete(self, schedule_id: int) -> None:
        await self.get(schedule_id)
        await self.db.execute("DELETE FROM schedules WHERE id = ?", (schedule_id,))

    async def run_due(self) -> None:
        now = self.clock.now()
        rows = await self.db.fetchall(
            "SELECT * FROM schedules WHERE enabled = 1 AND next_run_at IS NOT NULL AND next_run_at <= ? "
            "ORDER BY next_run_at",
            (int(now),),
        )
        for row in rows:
            try:
                await self._run_one(row, now)
            except Exception:
                # One broken schedule must not block the others or re-run every second.
                log.exception("schedule %s failed", row["id"])

    async def _run_one(self, row, now: float) -> None:
        label = row["name"] or f"Zeitplan {row['id']}"
        # Advance first: if the action fails in an unexpected way, the
        # schedule still runs once, not on every tick until it counts as missed.
        nxt = self._next(now, row["trigger"], row["time_local"], row["offset_minutes"], row["weekdays"])
        missed = now - row["next_run_at"] > MISSED_AFTER_S
        await self.db.execute(
            "UPDATE schedules SET next_run_at = ?, last_run_at = ? WHERE id = ?",
            (nxt, row["last_run_at"] if missed else int(now), row["id"]),
        )
        if missed:
            await self.events.log(
                "schedule_missed", "schedule", f"{label}: verpasst (Server war nicht erreichbar)",
                data={"schedule_id": row["id"], "due_at": row["next_run_at"]},
            )
        else:
            error = await self.runner.run(row["target_type"], row["target_id"], row["action"], "schedule")
            if error:
                await self.events.log(
                    "schedule_failed", "schedule", f"{label}: fehlgeschlagen ({error})",
                    data={"schedule_id": row["id"], "error": error},
                )
