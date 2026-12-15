from __future__ import annotations

import logging
from dataclasses import dataclass, field

import httpx

from .api.ratelimit import FailedAuthLimiter
from .clock import Clock, SystemClock
from .config import Settings
from .db import Database
from .db.migrate import migrate
from .devices.discovery import DiscoveryListener
from .services.actions import ActionRunner
from .services.background import Background
from .services.bus import EventBus
from .services.control import ControlService
from .services.devices import DeviceService
from .services.events import EventLog
from .services.groups import GroupService, SceneService
from .services.history import HistoryService
from .services.notify import Notifier
from .services.rollup import Rollup
from .services.rules import RuleService
from .services.schedules import ScheduleService
from .services.timers import TimerService
from .services.locks import DeviceLocks
from .services.poller import Poller
from .services.report import WeeklyReport
from .services.repository import DeviceRepository

log = logging.getLogger(__name__)


@dataclass
class AppContext:
    """Everything the request handlers and background tasks share."""

    settings: Settings
    clock: Clock
    db: Database
    http: httpx.AsyncClient
    bus: EventBus
    events: EventLog
    repo: DeviceRepository
    locks: DeviceLocks
    poller: Poller
    control: ControlService
    devices: DeviceService
    discovery: DiscoveryListener
    limiter: FailedAuthLimiter
    groups: GroupService
    scenes: SceneService
    runner: ActionRunner
    schedules: ScheduleService
    timers: TimerService
    notifier: Notifier
    rules: RuleService
    rollup: Rollup
    history: HistoryService
    background: Background
    report: WeeklyReport
    _owns_http: bool = True
    _background: list[str] = field(default_factory=list)

    @classmethod
    async def create(
        cls,
        settings: Settings,
        clock: Clock | None = None,
        http: httpx.AsyncClient | None = None,
        notifier_http: httpx.AsyncClient | None = None,
    ) -> AppContext:
        clock = clock or SystemClock()
        db = Database(settings.database.path)
        await db.open()
        applied = await migrate(db)
        if applied:
            log.info("applied migrations: %s", ", ".join(applied))
        owns_http = http is None
        if http is None:
            # trust_env=False: an HTTP(S)_PROXY in the environment must never
            # receive requests meant for plugs on the LAN.
            http = httpx.AsyncClient(
                trust_env=False,
                limits=httpx.Limits(max_connections=50, max_keepalive_connections=0),
            )
        bus = EventBus()
        events = EventLog(db, bus, clock, settings.tz)
        repo = DeviceRepository(db)
        locks = DeviceLocks()
        poller = Poller(
            db=db, repo=repo, http=http, events=events, bus=bus, clock=clock, settings=settings, locks=locks
        )
        control = ControlService(repo, poller, locks)
        devices = DeviceService(db, repo, poller, events, clock)
        discovery = DiscoveryListener(clock, settings.discovery.port)
        discovery.on_announce = devices.on_announce
        limiter = FailedAuthLimiter(
            clock,
            max_failures=settings.auth.max_failures,
            window_s=settings.auth.window_seconds,
            block_s=settings.auth.block_seconds,
        )
        tz = settings.tz
        groups = GroupService(db, control)
        scenes = SceneService(db, control, events)
        runner = ActionRunner(repo, control, groups, scenes)
        schedules = ScheduleService(
            db, clock, tz, runner, events, settings.location.latitude, settings.location.longitude,
        )
        timers = TimerService(db, clock, tz, runner, events)
        notifier = Notifier(settings.ntfy, events, notifier_http)
        rules = RuleService(db, clock, tz, repo, control, events, notifier)
        rollup = Rollup(db, clock, settings.polling.interval_seconds)
        history = HistoryService(db, clock, tz, settings.polling.interval_seconds)
        report = WeeklyReport(settings.report, clock, tz, repo, history, notifier)
        background = Background(clock, tz, schedules, timers, rules, rollup, report)
        poller.relay_listeners.append(timers.on_relay_change)
        poller.reading_listeners.append(rules.on_reading)
        return cls(
            settings=settings, clock=clock, db=db, http=http, bus=bus, events=events, repo=repo,
            locks=locks, poller=poller, control=control, devices=devices, discovery=discovery,
            limiter=limiter, groups=groups, scenes=scenes, runner=runner, schedules=schedules,
            timers=timers, notifier=notifier, rules=rules, rollup=rollup, history=history,
            background=background, report=report, _owns_http=owns_http,
        )

    async def start_background(self) -> None:
        await self.poller.start()
        self._background.append("poller")
        self.background.start()
        self._background.append("background")
        if self.settings.discovery.enabled:
            await self.discovery.start()
            self._background.append("discovery")

    async def close(self) -> None:
        if "discovery" in self._background:
            await self.discovery.stop()
        if "background" in self._background:
            await self.background.stop()
        await self.poller.stop()
        await self.notifier.close()
        if self._owns_http:
            await self.http.aclose()
        await self.db.close()
