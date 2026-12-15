from __future__ import annotations

from collections.abc import Callable

import httpx

from .base import DEVICE_TYPES, DeviceDriver
from .client import MyStromHttp
from .switch import SwitchDriver

DriverFactory = Callable[[MyStromHttp], DeviceDriver]

_FACTORIES: dict[str, DriverFactory] = {
    "switch": SwitchDriver,
}


def is_supported(type_code: int | None) -> bool:
    t = DEVICE_TYPES.get(type_code) if type_code is not None else None
    return bool(t and t.supported and t.kind in _FACTORIES)


def make_driver(
    http: httpx.AsyncClient,
    *,
    host: str,
    port: int,
    token: str | None,
    timeout: float,
    type_code: int | None,
) -> DeviceDriver:
    t = DEVICE_TYPES.get(type_code) if type_code is not None else None
    # Unknown type (e.g. a probe before the type is known) is treated as a
    # switch, because probing only needs the shared /api/v1/info endpoint.
    kind = t.kind if t else "switch"
    factory = _FACTORIES.get(kind)
    if factory is None:
        raise ValueError(f"no driver for device kind {kind!r}")
    return factory(MyStromHttp(http, host, port, token, timeout))
