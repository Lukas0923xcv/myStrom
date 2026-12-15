from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field

HOST_PATTERN = r"^[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$"


class ErrorBody(BaseModel):
    code: str = Field(description="Stable machine-readable error code")
    message: str
    details: dict[str, Any] | None = None


class ErrorResponse(BaseModel):
    error: ErrorBody


class HealthOut(BaseModel):
    status: Literal["ok"] = "ok"


class SystemOut(BaseModel):
    version: str
    server_time: datetime
    timezone: str
    poll_interval_seconds: float
    ntfy_configured: bool
    device_count: int


class DeviceStateOut(BaseModel):
    online: bool | None = Field(description="null until the first poll")
    relay: bool | None
    power_w: float | None
    temperature_c: float | None
    energy_total_kwh: float = Field(description="Continuous total since the device was added")
    last_seen_at: datetime | None
    relay_on_since: datetime | None


class DeviceOut(BaseModel):
    id: int
    mac: str
    host: str
    port: int
    name: str
    type_code: int | None
    type_name: str | None
    firmware: str | None
    icon: str | None
    category: str | None
    has_token: bool = Field(description="The plug token itself is never returned")
    has_energy_counter: bool
    auto_off_minutes: int | None
    sort_order: int
    state: DeviceStateOut


class DeviceCreate(BaseModel):
    host: str = Field(pattern=HOST_PATTERN, max_length=253, description="IP address or hostname of the plug")
    port: int = Field(80, ge=1, le=65535)
    token: str | None = Field(None, max_length=128, description="API token set in the plug's web UI")
    name: str | None = Field(None, min_length=1, max_length=64)
    icon: str | None = Field(None, max_length=32)
    category: str | None = Field(None, max_length=32)


class DevicePatch(BaseModel):
    """Only fields present in the request are changed. Empty string or null clears token, icon and category."""

    name: str | None = Field(None, min_length=1, max_length=64)
    host: str | None = Field(None, pattern=HOST_PATTERN, max_length=253)
    port: int | None = Field(None, ge=1, le=65535)
    token: str | None = Field(None, max_length=128)
    icon: str | None = Field(None, max_length=32)
    category: str | None = Field(None, max_length=32)
    sort_order: int | None = None
    auto_off_minutes: int | None = Field(None, ge=0, le=1440, description="0 or null disables auto-off")


class DiscoveredOut(BaseModel):
    mac: str
    host: str
    type_code: int
    type_name: str | None
    supported: bool
    seen_at: datetime
    device_id: int | None = Field(description="Set if this plug is already added")


class EventOut(BaseModel):
    id: int
    ts: datetime
    device_id: int | None
    type: str
    source: str
    message: str
    data: dict[str, Any]
