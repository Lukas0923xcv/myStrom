"""Continuous energy total across plug reboots.

The plug's energy_since_boot counter starts at zero after every reboot or
power loss. We keep an offset so the stored total never goes backwards:

    total = offset + counter

When boot_id changes (or the counter shrinks, for firmware that has no
boot_id), the new offset is the total we had before, so consumption from the
new boot is added on top. Energy used between the last poll and the reboot is
lost; there is no way to read it after the fact.

Plugs without a counter (CH v1) get the power integrated with the trapezoid
rule instead. Gaps longer than max_gap_s are skipped because the plug was
offline and any value would be invented.
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class EnergyState:
    total_wh: float = 0.0
    offset_wh: float = 0.0
    boot_id: str | None = None
    counter_ws: float | None = None
    last_power_w: float | None = None
    last_ts: int | None = None
    has_counter: bool = False


def advance(
    state: EnergyState,
    *,
    ts: int,
    power_w: float | None,
    counter_ws: float | None,
    boot_id: str | None,
    max_gap_s: float,
) -> EnergyState:
    if counter_ws is not None:
        counter_wh = counter_ws / 3600.0
        if state.counter_ws is None:
            # First reading with a counter: continue from the existing total
            # instead of crediting everything since the plug's last boot.
            offset = state.total_wh - counter_wh
        elif boot_id != state.boot_id or counter_ws < state.counter_ws:
            offset = state.total_wh
        else:
            offset = state.offset_wh
        return EnergyState(
            total_wh=offset + counter_wh,
            offset_wh=offset,
            boot_id=boot_id,
            counter_ws=counter_ws,
            last_power_w=power_w,
            last_ts=ts,
            has_counter=True,
        )

    total = state.total_wh
    if (
        state.last_ts is not None
        and state.last_power_w is not None
        and power_w is not None
        and 0 < ts - state.last_ts <= max_gap_s
    ):
        total += (state.last_power_w + power_w) / 2.0 * (ts - state.last_ts) / 3600.0
    return EnergyState(
        total_wh=total,
        offset_wh=state.offset_wh,
        boot_id=boot_id,
        counter_ws=None,
        last_power_w=power_w,
        last_ts=ts,
        has_counter=False,
    )
