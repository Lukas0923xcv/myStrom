from __future__ import annotations

from fastapi import APIRouter, Depends

from .. import FEATURES, __version__
from ..context import AppContext
from ..errors import AppError
from ..schemas import DiscoveredOut, ErrorResponse, NotificationTestOut, SystemOut
from ..devices.base import type_name
from ..devices.registry import is_supported
from ..timeutil import to_local
from .deps import get_ctx

router = APIRouter(tags=["system"])


@router.get("/system", response_model=SystemOut, operation_id="getSystem")
async def get_system(ctx: AppContext = Depends(get_ctx)) -> SystemOut:
    return SystemOut(
        version=__version__,
        features=list(FEATURES),
        server_time=to_local(ctx.clock.now(), ctx.settings.tz),
        timezone=ctx.settings.location.timezone,
        poll_interval_seconds=ctx.settings.polling.interval_seconds,
        ntfy_configured=ctx.settings.ntfy.configured,
        device_count=await ctx.repo.count(),
    )


@router.get(
    "/discovery",
    response_model=list[DiscoveredOut],
    operation_id="listDiscovered",
    summary="Plugs that announced themselves via UDP in the last 10 minutes",
)
async def list_discovered(ctx: AppContext = Depends(get_ctx)) -> list[DiscoveredOut]:
    known = {d.mac: d.id for d in await ctx.repo.list()}
    return [
        DiscoveredOut(
            mac=a.mac,
            host=a.host,
            type_code=a.type_code,
            type_name=type_name(a.type_code),
            supported=is_supported(a.type_code),
            seen_at=to_local(a.seen_at, ctx.settings.tz),
            device_id=known.get(a.mac),
        )
        for a in ctx.discovery.recent()
    ]


@router.post(
    "/system/test-notification",
    response_model=NotificationTestOut,
    operation_id="testNotification",
    summary="Send a test message through ntfy",
    responses={
        502: {"model": ErrorResponse, "description": "ntfy did not accept the message"},
        503: {"model": ErrorResponse, "description": "ntfy is not configured"},
    },
)
async def test_notification(ctx: AppContext = Depends(get_ctx)) -> NotificationTestOut:
    if not ctx.notifier.configured:
        raise AppError(503, "ntfy_not_configured", "set [ntfy] url and topic in the server config")
    ok = await ctx.notifier.send("myStrom Testnachricht", "Benachrichtigungen funktionieren.", 3, ["test"])
    if not ok:
        raise AppError(502, "ntfy_failed", "ntfy did not accept the message, see the server log")
    return NotificationTestOut(ok=True)
