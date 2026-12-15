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
    features: list[str] = Field(
        default_factory=list,
        description="Optional features this server offers; clients enable matching UI only when listed",
    )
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


# -- history -----------------------------------------------------------

HistoryRange = Literal["day", "week", "month", "year"]
Resolution = Literal["auto", "raw", "5m", "1h", "1d", "1mo"]


class HistoryPoint(BaseModel):
    ts: datetime = Field(description="Start of the bucket (local time with offset)")
    power_avg_w: float | None
    power_min_w: float | None
    power_max_w: float | None
    energy_wh: float
    temperature_avg_c: float | None
    on_seconds: int


class HistoryTotals(BaseModel):
    energy_kwh: float
    power_avg_w: float | None
    power_max_w: float | None
    on_seconds: int


class HistoryOut(BaseModel):
    device_id: int
    range: HistoryRange
    resolution: Resolution
    start: datetime
    end: datetime
    points: list[HistoryPoint]
    totals: HistoryTotals


class EnergyTotalsOut(BaseModel):
    device_id: int
    today_kwh: float
    week_kwh: float
    month_kwh: float
    year_kwh: float


# -- groups and scenes ---------------------------------------------------


class GroupIn(BaseModel):
    name: str = Field(min_length=1, max_length=64)
    icon: str | None = Field(None, max_length=32)
    sort_order: int = 0
    device_ids: list[int] = Field(default_factory=list, description="Order is kept")


class GroupOut(BaseModel):
    id: int
    name: str
    icon: str | None
    sort_order: int
    device_ids: list[int]


class SceneAction(BaseModel):
    device_id: int
    relay: bool


class SceneIn(BaseModel):
    name: str = Field(min_length=1, max_length=64)
    icon: str | None = Field(None, max_length=32)
    sort_order: int = 0
    actions: list[SceneAction] = Field(default_factory=list)


class SceneOut(BaseModel):
    id: int
    name: str
    icon: str | None
    sort_order: int
    actions: list[SceneAction]


class SwitchResult(BaseModel):
    device_id: int
    ok: bool
    relay: bool | None = None
    error_code: str | None = None


class BulkSwitchOut(BaseModel):
    """Per-plug results: one offline plug does not fail the whole request."""

    results: list[SwitchResult]
    ok_count: int
    failed_count: int


# -- schedules and timers ----------------------------------------------------

TargetType = Literal["device", "group", "scene"]
ScheduleAction = Literal["on", "off", "toggle", "activate"]
TIME_PATTERN = r"^([01]\d|2[0-3]):[0-5]\d$"
ScheduleTrigger = Literal["time", "sunrise", "sunset"]


class ScheduleIn(BaseModel):
    name: str = Field("", max_length=64)
    target_type: TargetType
    target_id: int
    action: ScheduleAction = Field(description="device: on/off/toggle, group: on/off, scene: activate")
    time: str = Field(pattern=TIME_PATTERN, description="Local time HH:MM (Europe/Zurich)")
    weekdays: list[int] = Field(min_length=1, description="ISO weekdays, 1 = Monday ... 7 = Sunday")
    enabled: bool = True
    trigger: ScheduleTrigger = Field("time", description="time: at `time`; sunrise/sunset: `time` is ignored")
    offset_minutes: int = Field(0, ge=-240, le=240, description="For sunrise/sunset: minutes after (negative: before)")


class SchedulePatch(BaseModel):
    name: str | None = Field(None, max_length=64)
    target_type: TargetType | None = None
    target_id: int | None = None
    action: ScheduleAction | None = None
    time: str | None = Field(None, pattern=TIME_PATTERN)
    weekdays: list[int] | None = Field(None, min_length=1)
    enabled: bool | None = None
    trigger: ScheduleTrigger | None = None
    offset_minutes: int | None = Field(None, ge=-240, le=240)


class ScheduleOut(BaseModel):
    id: int
    name: str
    target_type: TargetType
    target_id: int
    action: ScheduleAction
    time: str
    weekdays: list[int]
    enabled: bool
    next_run_at: datetime | None
    last_run_at: datetime | None
    trigger: ScheduleTrigger = "time"
    offset_minutes: int = 0


TimerTarget = Literal["device", "group"]
TimerAction = Literal["on", "off", "toggle"]


class TimerIn(BaseModel):
    target_type: TimerTarget = "device"
    target_id: int
    action: TimerAction = "off"
    minutes: int = Field(ge=1, le=1440)


class TimerOut(BaseModel):
    id: int
    kind: Literal["oneshot", "auto_off"]
    target_type: TimerTarget
    target_id: int
    action: TimerAction
    due_at: datetime
    status: Literal["pending", "done", "cancelled", "missed", "failed"]
    created_at: datetime


# -- rules ---------------------------------------------------------------------

RuleType = Literal["finished", "threshold", "temperature", "offline", "standby"]


class RuleFields(BaseModel):
    """Type-specific fields are flat and optional so generated clients stay simple.

    finished:    power_above_w (A), power_below_w (B), duration_minutes (C)
    threshold:   power_above_w (X), duration_minutes (Y)
    temperature: temperature_above_c (X)
    offline:     duration_minutes (X), notify_recovery
    standby:     power_below_w (X), duration_minutes (Y): switched on but below X W for Y minutes
    """

    name: str = Field("", max_length=64)
    enabled: bool = True
    notify: bool = True
    switch_off: bool = False
    priority: int = Field(3, ge=1, le=5, description="ntfy priority, 1 = min ... 5 = urgent")
    cooldown_minutes: int = Field(30, ge=0, le=10080)
    power_above_w: float | None = Field(None, ge=0)
    power_below_w: float | None = Field(None, ge=0)
    duration_minutes: float | None = Field(None, ge=0, le=10080)
    temperature_above_c: float | None = Field(None, ge=-40, le=150)
    notify_recovery: bool = Field(False, description="Offline rule: also notify when the device is back")


class RuleIn(RuleFields):
    device_id: int
    type: RuleType


class RulePatch(BaseModel):
    name: str | None = Field(None, max_length=64)
    enabled: bool | None = None
    notify: bool | None = None
    switch_off: bool | None = None
    priority: int | None = Field(None, ge=1, le=5)
    cooldown_minutes: int | None = Field(None, ge=0, le=10080)
    power_above_w: float | None = Field(None, ge=0)
    power_below_w: float | None = Field(None, ge=0)
    duration_minutes: float | None = Field(None, ge=0, le=10080)
    temperature_above_c: float | None = Field(None, ge=-40, le=150)
    notify_recovery: bool | None = None


class RuleOut(RuleIn):
    id: int
    status: str = Field(description="Current state of the rule, e.g. idle, running, ending, above")
    last_triggered_at: datetime | None


# -- events and notifications ------------------------------------------------


class EventPage(BaseModel):
    items: list[EventOut]
    next_before_id: int | None = Field(description="Pass as before_id for the next (older) page; null at the end")


class NotificationTestOut(BaseModel):
    ok: bool
