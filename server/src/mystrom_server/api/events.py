from __future__ import annotations

from fastapi import APIRouter, Depends, Query

from ..context import AppContext
from ..schemas import EventPage
from .deps import get_ctx

router = APIRouter(tags=["events"])


@router.get("/events", response_model=EventPage, operation_id="listEvents", summary="Event log, newest first")
async def list_events(
    before_id: int | None = Query(None, description="Return events older than this id"),
    limit: int = Query(50, ge=1, le=200),
    device_id: int | None = Query(None),
    type: str | None = Query(None, description="e.g. device_switched, device_offline, rule_triggered"),
    source: str | None = Query(None, description="app, schedule, timer, rule, device, system"),
    ctx: AppContext = Depends(get_ctx),
) -> EventPage:
    # Keyset pagination: stable while new events arrive, unlike OFFSET.
    sql, params = "SELECT * FROM events WHERE 1 = 1", []
    for col, val in (("device_id", device_id), ("type", type), ("source", source)):
        if val is not None:
            sql += f" AND {col} = ?"
            params.append(val)
    if before_id is not None:
        sql += " AND id < ?"
        params.append(before_id)
    rows = await ctx.db.fetchall(sql + " ORDER BY id DESC LIMIT ?", [*params, limit + 1])
    items = [ctx.events.row_to_out(r) for r in rows[:limit]]
    return EventPage(items=items, next_before_id=items[-1].id if len(rows) > limit else None)
