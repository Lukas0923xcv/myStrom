from __future__ import annotations

import asyncio
import logging
from collections.abc import Awaitable, Callable

import httpx

from ..config import NtfySection
from .events import EventLog

log = logging.getLogger(__name__)


class Notifier:
    """Publishes to a self-hosted ntfy server.

    Uses ntfy's JSON publishing (POST to the base URL) instead of the header
    style: HTTP headers must be Latin-1 and German titles contain umlauts.
    Sending happens in background tasks with retries so a slow or dead ntfy
    server never delays polling or rule evaluation.
    """

    def __init__(
        self,
        cfg: NtfySection,
        events: EventLog,
        http: httpx.AsyncClient | None = None,
        retry_delays: tuple[float, ...] = (2.0, 10.0),
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
    ) -> None:
        self.cfg = cfg
        self.events = events
        self._owns_http = http is None
        # trust_env=True: unlike the plugs, ntfy may sit behind the host's proxy.
        self.http = http or httpx.AsyncClient(timeout=10.0, trust_env=True)
        self.retry_delays = retry_delays
        self.sleep = sleep
        self._tasks: set[asyncio.Task[bool]] = set()

    @property
    def configured(self) -> bool:
        return self.cfg.configured

    async def send(
        self, title: str, message: str, priority: int = 3, tags: list[str] | None = None
    ) -> bool:
        """Send once, no retries. Returns True on success."""
        if not self.configured:
            return False
        payload = {
            "topic": self.cfg.topic,
            "title": title,
            "message": message,
            "priority": max(1, min(5, priority)),
        }
        if tags:
            payload["tags"] = tags
        headers = {"Authorization": f"Bearer {self.cfg.token}"} if self.cfg.token else {}
        try:
            resp = await self.http.post(self.cfg.url.rstrip("/"), json=payload, headers=headers)
        except httpx.HTTPError as e:
            log.warning("ntfy request failed: %s", e)
            return False
        if resp.status_code >= 300:
            log.warning("ntfy answered HTTP %s: %s", resp.status_code, resp.text[:200])
            return False
        return True

    def submit(self, title: str, message: str, priority: int = 3, tags: list[str] | None = None) -> None:
        """Send in the background with retries; failures end up in the event log."""
        if not self.configured:
            return
        task = asyncio.create_task(self._send_with_retry(title, message, priority, tags))
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def _send_with_retry(self, title: str, message: str, priority: int, tags: list[str] | None) -> bool:
        for delay in (0.0, *self.retry_delays):
            if delay:
                await self.sleep(delay)
            if await self.send(title, message, priority, tags):
                return True
        await self.events.log(
            "notification_failed", "system", f"Benachrichtigung nicht zugestellt: {title}",
            data={"title": title},
        )
        return False

    async def join(self) -> None:
        """Wait for pending sends (tests, shutdown)."""
        while self._tasks:
            await asyncio.gather(*list(self._tasks), return_exceptions=True)

    async def close(self) -> None:
        for t in list(self._tasks):
            t.cancel()
        await asyncio.gather(*self._tasks, return_exceptions=True)
        if self._owns_http:
            await self.http.aclose()
