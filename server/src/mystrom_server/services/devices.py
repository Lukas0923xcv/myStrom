from __future__ import annotations

import logging
import sqlite3
from typing import Any

from ..clock import Clock
from ..devices.base import DeviceError, DeviceInfo, Reading, type_name
from ..devices.discovery import Announcement
from ..devices.registry import is_supported
from ..errors import AppError, not_found
from ..schemas import DeviceCreate, DevicePatch
from ..db import Database
from .control import device_error_to_app
from .events import EventLog
from .poller import Poller
from .repository import DeviceRecord, DeviceRepository

log = logging.getLogger(__name__)

# A spoofed or chatty announcement is checked against the plug at most this often.
ANNOUNCE_RECHECK_S = 300


class DeviceService:
    """Adding, changing and removing plugs."""

    def __init__(
        self, db: Database, repo: DeviceRepository, poller: Poller, events: EventLog, clock: Clock
    ) -> None:
        self.db = db
        self.repo = repo
        self.poller = poller
        self.events = events
        self.clock = clock
        self._announce_checks: dict[str, int] = {}

    async def _probe(self, host: str, port: int, token: str | None, label: str) -> tuple[DeviceInfo, Reading]:
        driver = self.poller.make_driver(host, port, token, None)
        try:
            info = await driver.probe()
        except DeviceError as e:
            raise device_error_to_app(e, label) from e
        if not is_supported(info.type_code):
            raise AppError(
                422,
                "unsupported_device",
                f"device type {info.type_code} ({type_name(info.type_code) or 'unknown'}) is not supported",
                {"type_code": info.type_code},
            )
        # Read once with the real driver: proves the token works for /report too.
        driver = self.poller.make_driver(host, port, token, info.type_code)
        try:
            reading = await driver.read()
        except DeviceError as e:
            raise device_error_to_app(e, label) from e
        return info, reading

    async def add(self, data: DeviceCreate) -> DeviceRecord:
        token = data.token or None
        info, reading = await self._probe(data.host, data.port, token, data.host)
        if await self.repo.get_by_mac(info.mac) is not None:
            raise AppError(409, "device_exists", f"a device with MAC {info.mac} is already added", {"mac": info.mac})
        name = data.name or f"{type_name(info.type_code) or 'myStrom'} {info.mac[-4:]}"
        now = int(self.clock.now())
        try:
            async with self.db.transaction() as conn:
                device_id = await self.repo.insert(
                    conn,
                    {
                        "mac": info.mac,
                        "host": data.host,
                        "port": data.port,
                        "name": name,
                        "type_code": info.type_code,
                        "firmware": info.firmware,
                        "icon": data.icon or None,
                        "category": data.category or None,
                        "token": token,
                    },
                    now,
                )
                await self.events.log(
                    "device_added", "app", f"Gerät hinzugefügt: {name}",
                    device_id=device_id, data={"mac": info.mac, "host": data.host}, conn=conn,
                )
        except sqlite3.IntegrityError as e:
            raise AppError(409, "device_exists", f"a device with MAC {info.mac} is already added") from e
        dev = await self.repo.get(device_id)
        assert dev is not None
        added = await self.poller.apply_reading(dev, reading)
        self.poller.device_added(device_id)
        return added or dev

    async def update(self, device_id: int, patch: DevicePatch) -> DeviceRecord:
        dev = await self.repo.get(device_id)
        if dev is None:
            raise not_found("device", device_id)
        given = patch.model_fields_set
        values: dict[str, Any] = {}
        if "name" in given and patch.name:
            values["name"] = patch.name
        for key in ("icon", "category"):
            if key in given:
                values[key] = getattr(patch, key) or None
        if "sort_order" in given and patch.sort_order is not None:
            values["sort_order"] = patch.sort_order
        if "auto_off_minutes" in given:
            values["auto_off_minutes"] = patch.auto_off_minutes or None

        host = patch.host if "host" in given and patch.host else dev.host
        port = patch.port if "port" in given and patch.port else dev.port
        token = (patch.token or None) if "token" in given else dev.token
        connection_changed = (host, port, token) != (dev.host, dev.port, dev.token)
        if connection_changed:
            info, _ = await self._probe(host, port, token, dev.name)
            if info.mac != dev.mac:
                raise AppError(
                    409, "mac_mismatch",
                    f"{host} is a different device (MAC {info.mac}, expected {dev.mac})",
                    {"expected": dev.mac, "found": info.mac},
                )
            values.update(host=host, port=port, token=token, firmware=info.firmware)

        now = int(self.clock.now())
        async with self.db.transaction() as conn:
            await self.repo.update_device(conn, device_id, values, now)
            if host != dev.host:
                await self.events.log(
                    "device_host_changed", "app", f"{dev.name}: neue Adresse {host}",
                    device_id=device_id, data={"old": dev.host, "new": host}, conn=conn,
                )
        new = await self.repo.get(device_id)
        assert new is not None
        return new

    async def remove(self, device_id: int) -> None:
        dev = await self.repo.get(device_id)
        if dev is None:
            raise not_found("device", device_id)
        await self.poller.device_removed(device_id)
        async with self.db.transaction() as conn:
            await self.repo.delete(conn, device_id)
            await self.events.log(
                "device_removed", "app", f"Gerät entfernt: {dev.name}",
                data={"name": dev.name, "mac": dev.mac}, conn=conn,
            )

    async def on_announce(self, ann: Announcement) -> None:
        """Follow DHCP changes: a known MAC announcing from a new IP.

        Announcements are unauthenticated UDP; anyone on the LAN can send one
        with a known MAC. The new address is only accepted after the device
        there answers with that MAC (and accepts the plug token), otherwise
        readings and the token would go to an impostor.
        """
        now = int(self.clock.now())
        last = self._announce_checks.get(ann.mac)
        if last is not None and now - last < ANNOUNCE_RECHECK_S:
            return
        dev = await self.repo.get_by_mac(ann.mac)
        if dev is None or dev.host == ann.host:
            return
        self._announce_checks[ann.mac] = now
        if len(self._announce_checks) > 1000:
            self._announce_checks = {m: t for m, t in self._announce_checks.items() if now - t < ANNOUNCE_RECHECK_S}
        try:
            info = await self.poller.make_driver(ann.host, dev.port, dev.token, dev.type_code).probe()
            await self.poller.make_driver(ann.host, dev.port, dev.token, dev.type_code).read()
        except DeviceError as e:
            log.warning("ignoring announcement of %s from %s: %s", dev.mac, ann.host, e)
            return
        if info.mac != dev.mac:
            log.warning("ignoring announcement of %s from %s: device there is %s", dev.mac, ann.host, info.mac)
            return
        async with self.db.transaction() as conn:
            await self.repo.update_device(conn, dev.id, {"host": ann.host}, now)
            await self.events.log(
                "device_host_changed", "system", f"{dev.name}: neue Adresse {ann.host}",
                device_id=dev.id, data={"old": dev.host, "new": ann.host}, conn=conn,
            )
        log.info("device %s moved from %s to %s", dev.name, dev.host, ann.host)

