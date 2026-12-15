from __future__ import annotations

from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import asynccontextmanager

from fastapi import APIRouter, Depends, FastAPI
from fastapi.responses import JSONResponse

from . import __version__
from .api import collections as collections_api
from .api import devices as devices_api
from .api import events as events_api
from .api import stream as stream_api
from .api import system as system_api
from .api.deps import require_api_key
from .api.errors import ERROR_RESPONSES, install_error_handlers
from .api.middleware import SecurityHeadersMiddleware
from .config import Settings
from .context import AppContext
from .schemas import ErrorResponse, HealthOut

ContextFactory = Callable[[], Awaitable[AppContext]]


def create_app(
    settings: Settings,
    *,
    context_factory: ContextFactory | None = None,
    start_background: bool = True,
) -> FastAPI:
    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        if not settings.server.api_key_sha256:
            raise RuntimeError("server.api_key_sha256 is empty; run 'mystrom-server gen-key'")
        ctx = await (context_factory() if context_factory else AppContext.create(settings))
        app.state.ctx = ctx
        if start_background:
            await ctx.start_background()
        try:
            yield
        finally:
            await ctx.close()

    app = FastAPI(
        title="myStrom Server",
        version=__version__,
        description="Local control and monitoring of myStrom WiFi Switches.",
        lifespan=lifespan,
        # Interactive docs would be reachable through the tunnel without auth.
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        default_response_class=JSONResponse,
    )
    install_error_handlers(app)

    app.add_middleware(SecurityHeadersMiddleware)

    @app.get(
        "/healthz", response_model=HealthOut, tags=["system"], operation_id="health",
        responses={503: {"model": ErrorResponse}},
    )
    async def healthz() -> HealthOut:
        await app.state.ctx.db.fetchone("SELECT 1")
        return HealthOut()

    api = APIRouter(prefix="/api/v1", dependencies=[Depends(require_api_key)], responses=ERROR_RESPONSES)
    api.include_router(system_api.router)
    api.include_router(devices_api.router)
    api.include_router(devices_api.totals_router)
    api.include_router(collections_api.groups)
    api.include_router(collections_api.scenes)
    api.include_router(collections_api.schedules)
    api.include_router(collections_api.timers)
    api.include_router(collections_api.rules)
    api.include_router(events_api.router)
    api.include_router(stream_api.router)
    app.include_router(api)
    return app
