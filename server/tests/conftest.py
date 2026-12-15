from __future__ import annotations

import json
from collections.abc import AsyncIterator
from dataclasses import dataclass
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI

from mystrom_server.clock import FakeClock
from mystrom_server.config import Settings, hash_api_key
from mystrom_server.context import AppContext
from mystrom_server.main import create_app

from .fakeplug import FakePlug

API_KEY = "test-key-0123456789"


@pytest.fixture
def clock() -> FakeClock:
    return FakeClock()


@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    return Settings.model_validate(
        {
            "server": {"api_key_sha256": hash_api_key(API_KEY), "trusted_proxies": ["10.0.0.5"]},
            "database": {"path": str(tmp_path / "test.db")},
            "polling": {"interval_seconds": 30, "timeout_seconds": 2, "offline_after_failures": 3},
            "discovery": {"enabled": False, "port": 0},
            "auth": {"max_failures": 5, "window_seconds": 600, "block_seconds": 900},
            "ntfy": {"url": "http://ntfy.test", "topic": "mystrom", "token": "tk_test"},
        }
    )


@dataclass
class Harness:
    ctx: AppContext
    client: httpx.AsyncClient
    clock: FakeClock
    app: FastAPI
    ntfy: list[dict]
    ntfy_fail: list[bool]

    def client_from(self, ip: str, headers: dict[str, str] | None = None) -> httpx.AsyncClient:
        """Client whose TCP peer address is `ip`, without the API key unless given."""
        transport = httpx.ASGITransport(app=self.app, client=(ip, 1234))
        return httpx.AsyncClient(transport=transport, base_url="http://test", headers=headers)


@pytest.fixture
async def harness(settings: Settings, clock: FakeClock) -> AsyncIterator[Harness]:
    """App with the real lifespan, but no background tasks: tests drive polls explicitly."""
    holder: dict[str, AppContext] = {}
    sent: list[dict] = []
    fail: list[bool] = [False]

    def ntfy_handler(request: httpx.Request) -> httpx.Response:
        if fail[0]:
            return httpx.Response(500)
        sent.append({"body": json.loads(request.content), "auth": request.headers.get("authorization")})
        return httpx.Response(200, json={"id": "x"})

    async def factory() -> AppContext:
        ntfy_http = httpx.AsyncClient(transport=httpx.MockTransport(ntfy_handler))
        ctx = await AppContext.create(settings, clock, notifier_http=ntfy_http)
        ctx.notifier.retry_delays = (0.0,)
        holder["ctx"] = ctx
        return ctx

    app = create_app(settings, context_factory=factory, start_background=False)
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(
            transport=transport, base_url="http://test", headers={"Authorization": f"Bearer {API_KEY}"}
        ) as client:
            yield Harness(holder["ctx"], client, clock, app, sent, fail)


@pytest.fixture
async def plug() -> AsyncIterator[FakePlug]:
    async with FakePlug() as p:
        yield p


async def add_plug(h: Harness, plug: FakePlug, **extra: object) -> dict:
    resp = await h.client.post("/api/v1/devices", json={"host": plug.host, "port": plug.port, **extra})
    assert resp.status_code == 201, resp.text
    return resp.json()
