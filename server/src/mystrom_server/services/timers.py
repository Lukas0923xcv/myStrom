from __future__ import annotations

import logging
from zoneinfo import ZoneInfo

from ..clock import Clock
from ..db import Database
from ..errors import AppError, not_found
from ..schemas import TimerIn, TimerOut
from ..timeutil import to_local
from .actions import ActionRunner
from .events import EventLog
from .repository import DeviceRecord

log = logging.getLogger(__name__)

# Timers that came due while the server was down still run if they are at
# most this late; "switch off in 30 min" should still happen after a quick
# restart, but not hours later.
LATE_LIMIT_S = 600


class TimerService:
    def __init__(
        self, db: Database, clock: Clock, tz: ZoneInfo, runner: ActionRunner, events: EventLog
    ) -> None:
        self.db = db
        self.clock = clock
        self.tz = tz
        self.runner = runner
        self.events = events

    def _out(self, row) -> TimerOut:
        return TimerOut(
            id=row["id"], kind=row["kind"], target_type=row["target_type"], target_id=row["target_id"],
            action=row["action"], due_at=to_local(row["due_at"], self.tz), status=row["status"],
            created_at=to_local(row["created_at"], self.tz),
        )

    async def list(self, include_finished: bool = False, device_id: int | None = None) -> list[TimerOut]:
        sql, params = "SELECT * FROM timers WHERE 1 = 1", []
        if not include_finished:
            sql += " AND status = 'pending'"
        if device_id is not None:
            sql += " AND target_type = 'device' AND target_id = ?"
            params.append(device_id)
        rows = await self.db.fetchall(sql + " ORDER BY due_at, id", params)
        return [self._out(r) for r in rows]

    async def get(self, timer_id: int) -> TimerOut:
        row = await self.db.fetchone("SELECT * FROM timers WHERE id = ?", (timer_id,))
        if row is None:
            raise not_found("timer", timer_id)
        return self._out(row)

    async def create(self, data: TimerIn) -> TimerOut:
        await self.runner.validate(data.target_type, data.target_id, data.action)
        now = int(self.clock.now())
        timer_id = await self.db.execute(
            "INSERT INTO timers (kind, target_type, target_id, action, due_at, source, created_at) "
            "VALUES ('oneshot', ?, ?, ?, ?, 'app', ?)",
            (data.target_type, data.target_id, data.action, now + data.minutes * 60, now),
        )
        return await self.get(timer_id)

    async def cancel(self, timer_id: int) -> None:
        timer = await self.get(timer_id)
        if timer.status != "pending":
            raise AppError(409, "timer_not_pending", f"timer {timer_id} is already {timer.status}")
        await self.db.execute("UPDATE timers SET status = 'cancelled' WHERE id = ?", (timer_id,))

    # -- auto-off ------------------------------------------------------------

    async def on_relay_change(self, prev: DeviceRecord, new: DeviceRecord) -> None:
        """Relay listener: (re)arm auto-off when a plug turns on, drop it when it turns off."""
        await self.sync_auto_off(new)

    async def sync_auto_off(self, dev: DeviceRecord) -> None:
        want = dev.relay and dev.auto_off_minutes and dev.relay_on_since is not None
        due = (dev.relay_on_since + dev.auto_off_minutes * 60) if want else None  # type: ignore[operator]
        # Read and replace in one transaction: a settings change and a relay
        # change arriving together must not leave two auto-off timers behind.
        async with self.db.transaction() as conn:
            async with conn.execute(
                "SELECT id, due_at FROM timers WHERE kind = 'auto_off' AND status = 'pending' "
                "AND target_type = 'device' AND target_id = ?",
                (dev.id,),
            ) as cur:
                pending = list(await cur.fetchall())
            now = int(self.clock.now())
            if len(pending) == 1 and due is not None:
                existing = pending[0]["due_at"]
                # Keep it if it is the same timer, or both are overdue anyway.
                if existing == due or (due <= now and existing <= now):
                    return
            for p in pending:
                await conn.execute("UPDATE timers SET status = 'cancelled' WHERE id = ?", (p["id"],))
            if due is not None:
                # If auto-off is configured while the plug has been on for
                # longer already, switch off on the next tick.
                due = max(due, int(self.clock.now()))
                await conn.execute(
                    "INSERT INTO timers (kind, target_type, target_id, action, due_at, source, created_at) "
                    "VALUES ('auto_off', 'device', ?, 'off', ?, 'auto_off', ?)",
                    (dev.id, due, int(self.clock.now())),
                )

    # -- execution -------------------------------------------------------------

    async def run_due(self) -> None:
        now = self.clock.now()
        rows = await self.db.fetchall(
            "SELECT * FROM timers WHERE status = 'pending' AND due_at <= ? ORDER BY due_at", (int(now),)
        )
        for row in rows:
            # Each status change only applies to a timer that is still pending:
            # a cancel that arrived while an earlier timer's plug call was
            # running must win.
            if now - row["due_at"] > LATE_LIMIT_S:
                claimed = await self.db.execute_count(
                    "UPDATE timers SET status = 'missed' WHERE id = ? AND status = 'pending'", (row["id"],)
                )
                if not claimed:
                    continue
                await self.events.log(
                    "timer_missed", "timer", "Timer verpasst (Server war nicht erreichbar)",
                    device_id=row["target_id"] if row["target_type"] == "device" else None,
                    data={"timer_id": row["id"]},
                )
                continue
            # Claim first, so neither a slow plug nor the next tick can run it twice.
            claimed = await self.db.execute_count(
                "UPDATE timers SET status = 'done' WHERE id = ? AND status = 'pending'", (row["id"],)
            )
            if not claimed:
                continue
            error = await self.runner.run(row["target_type"], row["target_id"], row["action"], "timer")
            if error:
                await self.db.execute("UPDATE timers SET status = 'failed' WHERE id = ?", (row["id"],))
                await self.events.log(
                    "timer_failed", "timer", f"Timer fehlgeschlagen ({error})",
                    device_id=row["target_id"] if row["target_type"] == "device" else None,
                    data={"timer_id": row["id"], "error": error},
                )
