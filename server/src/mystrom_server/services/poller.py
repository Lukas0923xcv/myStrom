from __future__ import annotations

import asyncio
import logging
import random
from collections.abc import Awaitable, Callable
from typing import Any

import httpx

from ..clock import Clock
from ..config import Settings
from ..db import Database
from ..devices.base import DeviceDriver, DeviceError, Reading
from ..devices.energy import advance
from ..devices.registry import make_driver
from .bus import EventBus
from .events import EventLog
from .locks import DeviceLocks
from .repository import DeviceRecord, DeviceRepository

log = logging.getLogger(__name__)

# Called after every successful reading with (previous, current, reading).
ReadingListener = Callable[[DeviceRecord, DeviceRecord, Reading], Awaitable[None]]
# Called after every state change of online/offline with (previous, current).
StateListener = Callable[[DeviceRecord, DeviceRecord], Awaitable[None]]


def switch_message(name: str, relay: bool) -> str:
    return f"{name} eingeschaltet" if relay else f"{name} ausgeschaltet"


class Poller:
    def __init__(
        self,
        *,
        db: Database,
        repo: DeviceRepository,
        http: httpx.AsyncClient,
        events: EventLog,
        bus: EventBus,
        clock: Clock,
        settings: Settings,
        locks: DeviceLocks,
    ) -> None:
        self.db = db
        self.repo = repo
        self.http = http
        self.events = events
        self.bus = bus
        self.clock = clock
        self.settings = settings
        self.locks = locks
        self.reading_listeners: list[ReadingListener] = []
        self.state_listeners: list[StateListener] = []
        # Called whenever the relay changes, whoever caused it (app, button, schedule).
        self.relay_listeners: list[StateListener] = []
        self._tasks: dict[int, asyncio.Task[None]] = {}

    @property
    def interval(self) -> float:
        return self.settings.polling.interval_seconds

    def driver_for(self, dev: DeviceRecord) -> DeviceDriver:
        return self.make_driver(dev.host, dev.port, dev.token, dev.type_code)

    def make_driver(self, host: str, port: int, token: str | None, type_code: int | None) -> DeviceDriver:
        return make_driver(
            self.http,
            host=host,
            port=port,
            token=token,
            timeout=self.settings.polling.timeout_seconds,
            type_code=type_code,
        )

    # -- background loop -------------------------------------------------

    async def start(self) -> None:
        for device_id in await self.repo.ids():
            self.device_added(device_id)

    def device_added(self, device_id: int) -> None:
        if device_id in self._tasks:
            return
        # Spread the first polls over one interval so many plugs do not all
        # get hit in the same second.
        delay = random.uniform(0, self.interval)
        self._tasks[device_id] = asyncio.create_task(self._loop(device_id, delay), name=f"poll-{device_id}")

    async def device_removed(self, device_id: int) -> None:
        task = self._tasks.pop(device_id, None)
        if task is not None:
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)
        self.locks.discard(device_id)

    async def stop(self) -> None:
        tasks = list(self._tasks.values())
        self._tasks.clear()
        for t in tasks:
            t.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)

    async def _loop(self, device_id: int, delay: float) -> None:
        await asyncio.sleep(delay)
        while True:
            try:
                await self.poll(device_id)
            except asyncio.CancelledError:
                raise
            except Exception:
                log.exception("poll of device %s failed unexpectedly", device_id)
            await asyncio.sleep(self.interval)

    # -- one poll --------------------------------------------------------

    async def poll(self, device_id: int) -> DeviceRecord | None:
        dev = await self.repo.get(device_id)
        if dev is None:
            return None
        driver = self.driver_for(dev)
        async with self.locks[device_id]:
            try:
                reading = await driver.read()
            except DeviceError as e:
                log.debug("poll %s (%s) failed: %s", dev.name, dev.host, e)
                return await self.apply_failure(dev)
        return await self.apply_reading(dev, reading)

    async def apply_reading(self, dev: DeviceRecord, reading: Reading, source: str = "device") -> DeviceRecord:
        """Store a successful reading. `source` is who caused a relay change, if any."""
        ts = int(self.clock.now())
        energy = advance(
            dev.energy_state(),
            ts=ts,
            power_w=reading.power_w,
            counter_ws=reading.energy_since_boot_ws,
            boot_id=reading.boot_id,
            max_gap_s=3 * self.interval,
        )
        relay_on_since = dev.relay_on_since
        if reading.relay and not dev.relay:
            relay_on_since = ts
        elif not reading.relay:
            relay_on_since = None

        async with self.db.transaction() as conn:
            await self.repo.update_state(
                conn,
                dev.id,
                {
                    "online": 1,
                    "relay": int(reading.relay),
                    "power_w": reading.power_w,
                    "temperature_c": reading.temperature_c,
                    "energy_total_wh": energy.total_wh,
                    "energy_offset_wh": energy.offset_wh,
                    "last_boot_id": energy.boot_id,
                    "last_energy_since_boot_ws": energy.counter_ws,
                    "has_energy_counter": int(energy.has_counter),
                    "consecutive_failures": 0,
                    "last_seen_at": ts,
                    "relay_on_since": relay_on_since,
                },
            )
            await conn.execute(
                "INSERT OR REPLACE INTO samples (device_id, ts, power_w, relay, temperature_c, energy_total_wh) "
                "VALUES (?, ?, ?, ?, ?, ?)",
                (dev.id, ts, reading.power_w, int(reading.relay), reading.temperature_c, energy.total_wh),
            )
            if dev.online is False:
                await self.events.log(
                    "device_online", "system", f"{dev.name} ist wieder online", device_id=dev.id, conn=conn
                )
            if dev.relay is not None and dev.relay != reading.relay:
                await self.events.log(
                    "device_switched",
                    source,
                    switch_message(dev.name, reading.relay),
                    device_id=dev.id,
                    data={"relay": reading.relay},
                    conn=conn,
                )

        new = await self.repo.get(dev.id)
        assert new is not None
        self._publish(new)
        if dev.relay != reading.relay:
            await self._notify(self.relay_listeners, dev, new)
        await self._notify(self.reading_listeners, dev, new, reading)
        if dev.online is False:
            await self._notify(self.state_listeners, dev, new)
        return new

    async def apply_failure(self, dev: DeviceRecord) -> DeviceRecord:
        failures = dev.consecutive_failures + 1
        goes_offline = failures >= self.settings.polling.offline_after_failures and dev.online is not False
        async with self.db.transaction() as conn:
            values: dict[str, Any] = {"consecutive_failures": failures}
            if goes_offline:
                # Old watts would look live in the app; better show nothing.
                values.update(online=0, power_w=None)
            await self.repo.update_state(conn, dev.id, values)
            if goes_offline:
                await self.events.log(
                    "device_offline",
                    "system",
                    f"{dev.name} ist offline",
                    device_id=dev.id,
                    data={"failures": failures},
                    conn=conn,
                )
        new = await self.repo.get(dev.id)
        assert new is not None
        if goes_offline:
            self._publish(new)
            await self._notify(self.state_listeners, dev, new)
        return new

    async def apply_relay_only(self, dev: DeviceRecord, relay: bool, source: str) -> DeviceRecord:
        """Used when a switch command worked but the follow-up /report did not."""
        ts = int(self.clock.now())
        changed = dev.relay != relay
        async with self.db.transaction() as conn:
            values: dict[str, Any] = {"relay": int(relay)}
            if relay and not dev.relay:
                values["relay_on_since"] = ts
            elif not relay:
                values["relay_on_since"] = None
            await self.repo.update_state(conn, dev.id, values)
            if changed:
                await self.events.log(
                    "device_switched", source, switch_message(dev.name, relay),
                    device_id=dev.id, data={"relay": relay}, conn=conn,
                )
        new = await self.repo.get(dev.id)
        assert new is not None
        self._publish(new)
        if changed:
            await self._notify(self.relay_listeners, dev, new)
        return new

    def _publish(self, dev: DeviceRecord) -> None:
        self.bus.publish("device_state", dev.to_out(self.settings.tz).model_dump(mode="json"))

    async def _notify(self, listeners: list, *args: Any) -> None:
        for listener in listeners:
            try:
                await listener(*args)
            except Exception:
                log.exception("listener %r failed", listener)
