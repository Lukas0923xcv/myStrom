"""Weekly consumption summary sent through ntfy."""

from __future__ import annotations

import logging
from zoneinfo import ZoneInfo

from ..clock import Clock
from ..config import ReportSection
from .history import HistoryService
from .notify import Notifier
from .repository import DeviceRepository
from .schedules import next_run

log = logging.getLogger(__name__)

WEEK_S = 7 * 86400


def _kwh(v: float) -> str:
    return f"{v:.2f}" if v < 10 else f"{v:.1f}" if v < 100 else f"{v:.0f}"


class WeeklyReport:
    def __init__(
        self, cfg: ReportSection, clock: Clock, tz: ZoneInfo,
        repo: DeviceRepository, history: HistoryService, notifier: Notifier,
    ) -> None:
        self.cfg = cfg
        self.clock = clock
        self.tz = tz
        self.repo = repo
        self.history = history
        self.notifier = notifier

    @property
    def enabled(self) -> bool:
        return self.cfg.weekly and self.notifier.configured

    def seconds_until_next(self) -> float:
        now = self.clock.now()
        nxt = next_run(now, self.cfg.time, 1 << (self.cfg.weekday - 1), self.tz)
        return max(1.0, (nxt or now + WEEK_S) - now)

    async def build(self) -> tuple[str, str]:
        """The last 7 days up to now, per device, compared with the 7 days before."""
        now = int(self.clock.now())
        rows = []
        for dev in await self.repo.list():
            this_week = await self.history.energy_between(dev.id, now - WEEK_S, now + 1) / 1000
            rows.append((dev.name, this_week))
        total = sum(v for _, v in rows)
        before = 0.0
        for dev in await self.repo.list():
            before += await self.history.energy_between(dev.id, now - 2 * WEEK_S, now - WEEK_S) / 1000
        price = self.cfg.price_rp_per_kwh
        cost = f", CHF {total * price / 100:.2f}" if price > 0 else ""
        lines = [f"Total {_kwh(total)} kWh{cost}"]
        if before > 0.01:
            change = (total - before) / before * 100
            lines.append(f"{change:+.0f} % gegenüber der Woche davor")
        for name, value in sorted(rows, key=lambda r: r[1], reverse=True):
            if value >= 0.005:
                lines.append(f"{name}: {_kwh(value)} kWh")
        return "Verbrauch der letzten 7 Tage", "\n".join(lines)

    async def send(self) -> bool:
        title, message = await self.build()
        ok = await self.notifier.send(title, message, 2, ["bar_chart"])
        if not ok:
            log.warning("weekly report could not be sent")
        return ok
