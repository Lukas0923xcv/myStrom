from __future__ import annotations

from typing import Any

from .base import (
    DeviceInfo,
    DevicePathNotFound,
    DeviceProtocolError,
    Reading,
    normalize_mac,
    resolve_type,
)
from .client import MyStromHttp


def _opt_float(data: dict[str, Any], key: str) -> float | None:
    v = data.get(key)
    if isinstance(v, bool) or not isinstance(v, (int, float)):
        return None
    return float(v)


def parse_report(data: Any) -> Reading:
    if not isinstance(data, dict) or not isinstance(data.get("relay"), bool):
        raise DeviceProtocolError("report has no boolean 'relay'")
    boot_id = data.get("boot_id")
    tsb = data.get("time_since_boot")
    return Reading(
        relay=data["relay"],
        power_w=_opt_float(data, "power"),
        temperature_c=_opt_float(data, "temperature"),
        energy_since_boot_ws=_opt_float(data, "energy_since_boot"),
        boot_id=str(boot_id) if boot_id not in (None, "") else None,
        time_since_boot_s=int(tsb) if isinstance(tsb, (int, float)) and not isinstance(tsb, bool) else None,
    )


def parse_info(data: Any) -> DeviceInfo:
    if not isinstance(data, dict) or not isinstance(data.get("mac"), str):
        raise DeviceProtocolError("info has no 'mac'")
    try:
        mac = normalize_mac(data["mac"])
    except ValueError as e:
        raise DeviceProtocolError(str(e)) from e
    version = data.get("version")
    return DeviceInfo(
        mac=mac,
        type_code=resolve_type(data.get("type")),
        firmware=str(version) if version is not None else None,
        raw=data,
    )


class SwitchDriver:
    """Switch CH v1, CH v2, EU and Zero. They share the same local API."""

    def __init__(self, api: MyStromHttp) -> None:
        self.api = api

    async def probe(self) -> DeviceInfo:
        try:
            data = await self.api.get("/api/v1/info")
            if isinstance(data, dict):
                return parse_info(data)
        except (DevicePathNotFound, DeviceProtocolError):
            pass
        # Firmware before the v1 API only knows the legacy path.
        return parse_info(await self.api.get("/info.json"))

    async def read(self) -> Reading:
        return parse_report(await self.api.get("/report"))

    async def set_relay(self, on: bool) -> None:
        # The plug answers with an empty body; the caller reads /report afterwards.
        await self.api.get("/relay", params={"state": "1" if on else "0"})

    async def toggle(self) -> bool:
        data = await self.api.get("/toggle")
        if isinstance(data, dict) and isinstance(data.get("relay"), bool):
            return data["relay"]
        raise DeviceProtocolError("toggle response has no boolean 'relay'")
