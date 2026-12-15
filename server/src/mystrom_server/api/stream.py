from __future__ import annotations

import asyncio
import json
from collections.abc import AsyncIterator, Awaitable, Callable

from fastapi import APIRouter, Depends, Query, Request
from fastapi.responses import StreamingResponse

from ..context import AppContext
from ..errors import AppError
from .deps import get_ctx

router = APIRouter(tags=["live"])

KEEPALIVE_S = 15.0
# Each stream holds a queue and a connection; a handful of phones and widgets
# need far fewer. The cap keeps a leaked key from exhausting the server.
MAX_STREAMS = 20


def sse(kind: str, data: dict) -> str:
    return f"event: {kind}\ndata: {json.dumps(data, ensure_ascii=False, separators=(',', ':'))}\n\n"


async def event_stream(
    ctx: AppContext,
    device_id: int | None,
    is_disconnected: Callable[[], Awaitable[bool]],
    keepalive_s: float = KEEPALIVE_S,
) -> AsyncIterator[str]:
    with ctx.bus.subscribe() as queue:
        # Snapshot first, so the client never has to combine a REST call and
        # the stream to get a consistent starting state.
        for dev in await ctx.repo.list():
            if device_id is None or dev.id == device_id:
                yield sse("device_state", dev.to_out(ctx.settings.tz).model_dump(mode="json"))
        yield ": ready\n\n"
        while True:
            try:
                msg = await asyncio.wait_for(queue.get(), keepalive_s)
            except asyncio.TimeoutError:
                if await is_disconnected():
                    return
                # Cloudflare closes idle connections after 100 s; comments keep it open.
                yield ": keepalive\n\n"
                continue
            if device_id is not None:
                msg_device = msg.data.get("device_id") if msg.kind == "event" else msg.data.get("id")
                if msg_device != device_id:
                    continue
            yield sse(msg.kind, msg.data)


@router.get(
    "/stream",
    operation_id="stream",
    summary="Server-Sent Events: device_state (full device object) and event (event log entry)",
    response_class=StreamingResponse,
    responses={200: {"content": {"text/event-stream": {}}, "description": "Event stream"}},
)
async def stream(
    request: Request,
    device_id: int | None = Query(None, description="Only this device"),
    ctx: AppContext = Depends(get_ctx),
) -> StreamingResponse:
    if ctx.bus.subscriber_count >= MAX_STREAMS:
        raise AppError(503, "too_many_streams", "too many open live streams", headers={"Retry-After": "30"})
    return StreamingResponse(
        event_stream(ctx, device_id, request.is_disconnected),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache, no-store", "X-Accel-Buffering": "no"},
    )
