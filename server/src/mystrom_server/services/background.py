from __future__ import annotations

import asyncio
import logging
from zoneinfo import ZoneInfo

from ..clock import Clock
from .rollup import Rollup
from .rules import RuleService
from .report import WeeklyReport
from .schedules import ScheduleService, next_run
from .timers import TimerService

log = logging.getLogger(__name__)

TICK_S = 1.0
ROLLUP_EVERY_S = 300
MAINTENANCE_AT = "03:15"
ALL_DAYS = 0b1111111


class Background:
    """The in-process scheduler: plain asyncio loops, see docs/plan.md section 4."""

    def __init__(
        self,
        clock: Clock,
        tz: ZoneInfo,
        schedules: ScheduleService,
        timers: TimerService,
        rules: RuleService,
        rollup: Rollup,
        report: WeeklyReport | None = None,
    ) -> None:
        self.clock = clock
        self.tz = tz
        self.schedules = schedules
        self.timers = timers
        self.rules = rules
        self.rollup = rollup
        self.report = report
        self._tasks: list[asyncio.Task[None]] = []

    async def tick(self) -> None:
        """Everything that is due by wall-clock time. Each part fails on its own."""
        for name, job in (
            ("schedules", self.schedules.run_due),
            ("timers", self.timers.run_due),
            ("offline rules", self.rules.check_offline),
        ):
            try:
                await job()
            except Exception:
                log.exception("%s failed", name)

    def start(self) -> None:
        self._tasks = [
            asyncio.create_task(self._loop(self.tick, lambda: TICK_S), name="tick"),
            asyncio.create_task(self._loop(self.rollup.run, lambda: ROLLUP_EVERY_S), name="rollup"),
            asyncio.create_task(
                self._loop(self.rollup.maintenance, self._until_maintenance, initial=True), name="maintenance"
            ),
        ]
        if self.report is not None and self.report.enabled:
            self._tasks.append(asyncio.create_task(
                self._loop(self.report.send, self.report.seconds_until_next, initial=True), name="weekly-report",
            ))

    async def stop(self) -> None:
        for t in self._tasks:
            t.cancel()
        await asyncio.gather(*self._tasks, return_exceptions=True)
        self._tasks = []

    def _until_maintenance(self) -> float:
        # Recomputed each night so the job stays at 03:15 local across DST.
        now = self.clock.now()
        nxt = next_run(now, MAINTENANCE_AT, ALL_DAYS, self.tz)
        return max(1.0, (nxt or now + 86400) - now)

    async def _loop(self, job, delay, initial: bool = False) -> None:
        if initial:
            await asyncio.sleep(delay())
        while True:
            try:
                await job()
            except asyncio.CancelledError:
                raise
            except Exception:
                log.exception("background job %s failed", getattr(job, "__name__", job))
            await asyncio.sleep(delay())
