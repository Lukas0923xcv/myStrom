from __future__ import annotations

from fastapi import APIRouter, Depends, Query, Response, status

from ..context import AppContext
from ..schemas import (
    BulkSwitchOut, ErrorResponse, GroupIn, GroupOut, RuleIn, RuleOut, RulePatch, SceneIn, SceneOut,
    ScheduleIn, ScheduleOut, SchedulePatch, TimerIn, TimerOut,
)
from .deps import get_ctx

NOT_FOUND = {404: {"model": ErrorResponse, "description": "Unknown id"}}
INVALID = {422: {"model": ErrorResponse, "description": "Invalid input"}}

groups = APIRouter(prefix="/groups", tags=["groups"])
scenes = APIRouter(prefix="/scenes", tags=["scenes"])
schedules = APIRouter(prefix="/schedules", tags=["schedules"])
timers = APIRouter(prefix="/timers", tags=["timers"])
rules = APIRouter(prefix="/rules", tags=["rules"])


def _no_content() -> Response:
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# -- groups --------------------------------------------------------------


@groups.get("", response_model=list[GroupOut], operation_id="listGroups")
async def list_groups(ctx: AppContext = Depends(get_ctx)):
    return await ctx.groups.list()


@groups.post("", response_model=GroupOut, status_code=201, operation_id="createGroup", responses=INVALID)
async def create_group(body: GroupIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.groups.create(body)


@groups.get("/{group_id}", response_model=GroupOut, operation_id="getGroup", responses=NOT_FOUND)
async def get_group(group_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.groups.get(group_id)


@groups.put("/{group_id}", response_model=GroupOut, operation_id="updateGroup", responses={**NOT_FOUND, **INVALID})
async def update_group(group_id: int, body: GroupIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.groups.replace(group_id, body)


@groups.delete("/{group_id}", status_code=204, operation_id="deleteGroup", responses=NOT_FOUND)
async def delete_group(group_id: int, ctx: AppContext = Depends(get_ctx)):
    await ctx.groups.delete(group_id)
    return _no_content()


@groups.post("/{group_id}/on", response_model=BulkSwitchOut, operation_id="switchGroupOn", responses=NOT_FOUND)
async def group_on(group_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.groups.switch(group_id, True, "app")


@groups.post("/{group_id}/off", response_model=BulkSwitchOut, operation_id="switchGroupOff", responses=NOT_FOUND)
async def group_off(group_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.groups.switch(group_id, False, "app")


# -- scenes --------------------------------------------------------------


@scenes.get("", response_model=list[SceneOut], operation_id="listScenes")
async def list_scenes(ctx: AppContext = Depends(get_ctx)):
    return await ctx.scenes.list()


@scenes.post("", response_model=SceneOut, status_code=201, operation_id="createScene", responses=INVALID)
async def create_scene(body: SceneIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.scenes.create(body)


@scenes.get("/{scene_id}", response_model=SceneOut, operation_id="getScene", responses=NOT_FOUND)
async def get_scene(scene_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.scenes.get(scene_id)


@scenes.put("/{scene_id}", response_model=SceneOut, operation_id="updateScene", responses={**NOT_FOUND, **INVALID})
async def update_scene(scene_id: int, body: SceneIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.scenes.replace(scene_id, body)


@scenes.delete("/{scene_id}", status_code=204, operation_id="deleteScene", responses=NOT_FOUND)
async def delete_scene(scene_id: int, ctx: AppContext = Depends(get_ctx)):
    await ctx.scenes.delete(scene_id)
    return _no_content()


@scenes.post("/{scene_id}/activate", response_model=BulkSwitchOut, operation_id="activateScene", responses=NOT_FOUND)
async def activate_scene(scene_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.scenes.activate(scene_id, "app")


# -- schedules -------------------------------------------------------------


@schedules.get("", response_model=list[ScheduleOut], operation_id="listSchedules")
async def list_schedules(
    device_id: int | None = Query(None), group_id: int | None = Query(None), ctx: AppContext = Depends(get_ctx)
):
    if device_id is not None:
        return await ctx.schedules.list("device", device_id)
    if group_id is not None:
        return await ctx.schedules.list("group", group_id)
    return await ctx.schedules.list()


@schedules.post("", response_model=ScheduleOut, status_code=201, operation_id="createSchedule", responses=INVALID)
async def create_schedule(body: ScheduleIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.schedules.create(body)


@schedules.get("/{schedule_id}", response_model=ScheduleOut, operation_id="getSchedule", responses=NOT_FOUND)
async def get_schedule(schedule_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.schedules.get(schedule_id)


@schedules.patch(
    "/{schedule_id}", response_model=ScheduleOut, operation_id="updateSchedule", responses={**NOT_FOUND, **INVALID}
)
async def update_schedule(schedule_id: int, body: SchedulePatch, ctx: AppContext = Depends(get_ctx)):
    return await ctx.schedules.update(schedule_id, body)


@schedules.delete("/{schedule_id}", status_code=204, operation_id="deleteSchedule", responses=NOT_FOUND)
async def delete_schedule(schedule_id: int, ctx: AppContext = Depends(get_ctx)):
    await ctx.schedules.delete(schedule_id)
    return _no_content()


# -- timers ----------------------------------------------------------------


@timers.get("", response_model=list[TimerOut], operation_id="listTimers")
async def list_timers(
    device_id: int | None = Query(None),
    include_finished: bool = Query(False, description="Also done, cancelled, missed and failed timers"),
    ctx: AppContext = Depends(get_ctx),
):
    return await ctx.timers.list(include_finished, device_id)


@timers.post(
    "", response_model=TimerOut, status_code=201, operation_id="createTimer",
    summary="One-shot timer, e.g. switch off in 30 minutes", responses=INVALID,
)
async def create_timer(body: TimerIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.timers.create(body)


@timers.delete(
    "/{timer_id}", status_code=204, operation_id="cancelTimer",
    responses={**NOT_FOUND, 409: {"model": ErrorResponse, "description": "Timer is not pending"}},
)
async def cancel_timer(timer_id: int, ctx: AppContext = Depends(get_ctx)):
    await ctx.timers.cancel(timer_id)
    return _no_content()


# -- rules -----------------------------------------------------------------


@rules.get("", response_model=list[RuleOut], operation_id="listRules")
async def list_rules(device_id: int | None = Query(None), ctx: AppContext = Depends(get_ctx)):
    return await ctx.rules.list(device_id)


@rules.post("", response_model=RuleOut, status_code=201, operation_id="createRule", responses=INVALID)
async def create_rule(body: RuleIn, ctx: AppContext = Depends(get_ctx)):
    return await ctx.rules.create(body)


@rules.get("/{rule_id}", response_model=RuleOut, operation_id="getRule", responses=NOT_FOUND)
async def get_rule(rule_id: int, ctx: AppContext = Depends(get_ctx)):
    return await ctx.rules.get(rule_id)


@rules.patch("/{rule_id}", response_model=RuleOut, operation_id="updateRule", responses={**NOT_FOUND, **INVALID})
async def update_rule(rule_id: int, body: RulePatch, ctx: AppContext = Depends(get_ctx)):
    return await ctx.rules.update(rule_id, body)


@rules.delete("/{rule_id}", status_code=204, operation_id="deleteRule", responses=NOT_FOUND)
async def delete_rule(rule_id: int, ctx: AppContext = Depends(get_ctx)):
    await ctx.rules.delete(rule_id)
    return _no_content()
