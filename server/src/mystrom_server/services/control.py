from __future__ import annotations

import logging
from typing import Literal

from ..devices.base import DeviceAuthError, DeviceError, DeviceUnreachable
from ..errors import AppError, not_found
from .locks import DeviceLocks
from .poller import Poller
from .repository import DeviceRecord, DeviceRepository

log = logging.getLogger(__name__)

Action = Literal["on", "off", "toggle"]


def device_error_to_app(e: DeviceError, dev_name: str) -> AppError:
    if isinstance(e, DeviceUnreachable):
        return AppError(504, "device_unreachable", f"{dev_name} is not reachable", {"reason": str(e)})
    if isinstance(e, DeviceAuthError):
        return AppError(
            502, "device_auth_failed", f"{dev_name} rejected the request (check the plug token)", {"reason": str(e)}
        )
    return AppError(502, "device_error", f"{dev_name} returned an unexpected response", {"reason": str(e)})


class ControlService:
    def __init__(self, repo: DeviceRepository, poller: Poller, locks: DeviceLocks) -> None:
        self.repo = repo
        self.poller = poller
        self.locks = locks

    async def switch(self, device_id: int, action: Action, source: str) -> DeviceRecord:
        dev = await self.repo.get(device_id)
        if dev is None:
            raise not_found("device", device_id)
        driver = self.poller.driver_for(dev)
        async with self.locks[device_id]:
            try:
                if action == "toggle":
                    relay = await driver.toggle()
                else:
                    relay = action == "on"
                    await driver.set_relay(relay)
            except DeviceError as e:
                raise device_error_to_app(e, dev.name) from e
            try:
                reading = await driver.read()
            except DeviceError as e:
                log.info("switched %s but follow-up read failed: %s", dev.name, e)
                reading = None
        if reading is not None:
            return await self.poller.apply_reading(dev, reading, source=source)
        return await self.poller.apply_relay_only(dev, relay, source)
