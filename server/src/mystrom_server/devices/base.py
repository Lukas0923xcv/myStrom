from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Protocol


class DeviceError(Exception):
    """Base for everything that can go wrong talking to a plug."""


class DeviceUnreachable(DeviceError):
    pass


class DeviceAuthError(DeviceError):
    """The plug rejected the request: wrong or missing token, or CORS check."""


class DeviceProtocolError(DeviceError):
    """The plug answered, but not with something we understand."""


class DevicePathNotFound(DeviceProtocolError):
    pass


@dataclass(frozen=True)
class DeviceType:
    code: int
    name: str
    kind: str          # "switch", later "bulb", "button", "pir"
    supported: bool


# Codes from the official docs (api.mystrom.ch, "Device types").
DEVICE_TYPES: dict[int, DeviceType] = {
    t.code: t
    for t in [
        DeviceType(101, "Switch CH v1", "switch", True),
        DeviceType(102, "Bulb", "bulb", False),
        DeviceType(103, "Button+", "button", False),
        DeviceType(104, "Button", "button", False),
        DeviceType(105, "LED Strip", "bulb", False),
        DeviceType(106, "Switch CH v2", "switch", True),
        DeviceType(107, "Switch EU", "switch", True),
        DeviceType(110, "Motion Sensor", "pir", False),
        DeviceType(113, "modulo STECCO / CUBO", "other", False),
        DeviceType(118, "Button Plus 2nd gen", "button", False),
        DeviceType(120, "Switch Zero", "switch", True),
    ]
}

# Legacy firmware (/info.json) reports the type as a string code.
LEGACY_TYPE_CODES: dict[str, int] = {
    "WSW": 101, "WRB": 102, "WBP": 103, "WBS": 104, "WRS": 105,
    "WS2": 106, "WSE": 107, "WMS": 110, "WLL": 113, "BP2": 118, "LCS": 120,
}


def resolve_type(raw: Any) -> int | None:
    if isinstance(raw, bool):
        return None
    if isinstance(raw, int):
        return raw
    if isinstance(raw, str):
        s = raw.strip()
        if s.isdigit():
            return int(s)
        return LEGACY_TYPE_CODES.get(s.upper())
    return None


def type_name(code: int | None) -> str | None:
    t = DEVICE_TYPES.get(code) if code is not None else None
    return t.name if t else None


_MAC_CHARS = re.compile(r"[^0-9A-Fa-f]")


def normalize_mac(mac: str) -> str:
    """Canonical form as the plug's own API reports it: 12 upper-case hex digits."""
    cleaned = _MAC_CHARS.sub("", mac).upper()
    if len(cleaned) != 12:
        raise ValueError(f"not a MAC address: {mac!r}")
    return cleaned


@dataclass(frozen=True)
class DeviceInfo:
    mac: str
    type_code: int | None
    firmware: str | None
    raw: dict[str, Any] = field(default_factory=dict)


@dataclass(frozen=True)
class Reading:
    relay: bool
    power_w: float | None = None
    temperature_c: float | None = None
    energy_since_boot_ws: float | None = None
    boot_id: str | None = None
    time_since_boot_s: int | None = None


class DeviceDriver(Protocol):
    """What the rest of the server needs from a device.

    Switches implement all of it. A future bulb or PIR driver would implement
    probe/read and declare which control methods it supports.
    """

    async def probe(self) -> DeviceInfo: ...
    async def read(self) -> Reading: ...
    async def set_relay(self, on: bool) -> None: ...
    async def toggle(self) -> bool: ...
