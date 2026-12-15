from __future__ import annotations

from datetime import date

from fastapi import APIRouter, Depends, Query, Response, status

from ..context import AppContext
from ..errors import not_found
from ..schemas import (
    DeviceCreate, DeviceOut, DevicePatch, EnergyTotalsOut, ErrorResponse, HistoryOut, HistoryRange, Resolution,
)
from .deps import get_ctx
from .errors import DEVICE_ERROR_RESPONSES

router = APIRouter(prefix="/devices", tags=["devices"])
totals_router = APIRouter(tags=["devices"])


@totals_router.get(
    "/totals",
    response_model=list[EnergyTotalsOut],
    operation_id="listTotals",
    summary="kWh today/week/month/year for all devices in one request (feature totals_all)",
)
async def all_totals(ctx: AppContext = Depends(get_ctx)) -> list[EnergyTotalsOut]:
    return [await ctx.history.totals(d.id) for d in await ctx.repo.list()]


@router.get("", response_model=list[DeviceOut], operation_id="listDevices")
async def list_devices(ctx: AppContext = Depends(get_ctx)) -> list[DeviceOut]:
    tz = ctx.settings.tz
    return [d.to_out(tz) for d in await ctx.repo.list()]


@router.post(
    "",
    response_model=DeviceOut,
    status_code=status.HTTP_201_CREATED,
    operation_id="addDevice",
    summary="Add a plug by IP; the server contacts it first",
    responses={
        **DEVICE_ERROR_RESPONSES,
        409: {"model": ErrorResponse, "description": "Plug already added"},
        422: {"model": ErrorResponse, "description": "Invalid input or unsupported device type"},
    },
)
async def add_device(body: DeviceCreate, ctx: AppContext = Depends(get_ctx)) -> DeviceOut:
    dev = await ctx.devices.add(body)
    return dev.to_out(ctx.settings.tz)


@router.get(
    "/{device_id}", response_model=DeviceOut, operation_id="getDevice",
    responses={404: DEVICE_ERROR_RESPONSES[404]},
)
async def get_device(device_id: int, ctx: AppContext = Depends(get_ctx)) -> DeviceOut:
    dev = await ctx.repo.get(device_id)
    if dev is None:
        raise not_found("device", device_id)
    return dev.to_out(ctx.settings.tz)


@router.patch(
    "/{device_id}",
    response_model=DeviceOut,
    operation_id="updateDevice",
    summary="Change name, icon, category, address, token or auto-off",
    responses={**DEVICE_ERROR_RESPONSES, 409: {"model": ErrorResponse, "description": "New address is another plug"}},
)
async def update_device(device_id: int, body: DevicePatch, ctx: AppContext = Depends(get_ctx)) -> DeviceOut:
    dev = await ctx.devices.update(device_id, body)
    if "auto_off_minutes" in body.model_fields_set:
        await ctx.timers.sync_auto_off(dev)
    return dev.to_out(ctx.settings.tz)


@router.delete(
    "/{device_id}", status_code=status.HTTP_204_NO_CONTENT, operation_id="deleteDevice",
    responses={404: DEVICE_ERROR_RESPONSES[404]},
)
async def delete_device(device_id: int, ctx: AppContext = Depends(get_ctx)) -> Response:
    await ctx.devices.remove(device_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/{device_id}/on", response_model=DeviceOut, operation_id="switchDeviceOn", responses=DEVICE_ERROR_RESPONSES)
async def switch_on(device_id: int, ctx: AppContext = Depends(get_ctx)) -> DeviceOut:
    return (await ctx.control.switch(device_id, "on", "app")).to_out(ctx.settings.tz)


@router.post("/{device_id}/off", response_model=DeviceOut, operation_id="switchDeviceOff", responses=DEVICE_ERROR_RESPONSES)
async def switch_off(device_id: int, ctx: AppContext = Depends(get_ctx)) -> DeviceOut:
    return (await ctx.control.switch(device_id, "off", "app")).to_out(ctx.settings.tz)


@router.post("/{device_id}/toggle", response_model=DeviceOut, operation_id="toggleDevice", responses=DEVICE_ERROR_RESPONSES)
async def toggle(device_id: int, ctx: AppContext = Depends(get_ctx)) -> DeviceOut:
    return (await ctx.control.switch(device_id, "toggle", "app")).to_out(ctx.settings.tz)


@router.get(
    "/{device_id}/history",
    response_model=HistoryOut,
    operation_id="getDeviceHistory",
    summary="Power and energy for a local day/week/month/year",
    responses={404: DEVICE_ERROR_RESPONSES[404], 422: {"model": ErrorResponse, "description": "Invalid resolution"}},
)
async def history(
    device_id: int,
    range: HistoryRange = Query("day"),
    date: date | None = Query(None, description="Any day inside the period, default today (Europe/Zurich)"),
    resolution: Resolution = Query(
        "auto", description="auto: raw for day, 5m for week, 1h for month, 1d for year"
    ),
    ctx: AppContext = Depends(get_ctx),
) -> HistoryOut:
    if await ctx.repo.get(device_id) is None:
        raise not_found("device", device_id)
    return await ctx.history.history(device_id, range, date, resolution)


@router.get(
    "/{device_id}/totals",
    response_model=EnergyTotalsOut,
    operation_id="getDeviceTotals",
    summary="kWh today, this week, this month and this year",
    responses={404: DEVICE_ERROR_RESPONSES[404]},
)
async def totals(device_id: int, ctx: AppContext = Depends(get_ctx)) -> EnergyTotalsOut:
    if await ctx.repo.get(device_id) is None:
        raise not_found("device", device_id)
    return await ctx.history.totals(device_id)
