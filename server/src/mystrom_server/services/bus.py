from __future__ import annotations

import asyncio
import logging
from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from typing import Any

log = logging.getLogger(__name__)


@dataclass(frozen=True)
class BusMessage:
    kind: str
    data: dict[str, Any]


class EventBus:
    """In-process fan-out for live updates (SSE).

    Each subscriber gets its own bounded queue. A slow client loses messages
    instead of making the poller wait or the server grow memory without bound;
    state messages are full snapshots, so the next one repairs the gap.
    """

    def __init__(self, queue_size: int = 200) -> None:
        self.queue_size = queue_size
        self._subscribers: set[asyncio.Queue[BusMessage]] = set()

    @contextmanager
    def subscribe(self) -> Iterator[asyncio.Queue[BusMessage]]:
        q: asyncio.Queue[BusMessage] = asyncio.Queue(self.queue_size)
        self._subscribers.add(q)
        try:
            yield q
        finally:
            self._subscribers.discard(q)

    def publish(self, kind: str, data: dict[str, Any]) -> None:
        msg = BusMessage(kind, data)
        for q in self._subscribers:
            try:
                q.put_nowait(msg)
            except asyncio.QueueFull:
                log.debug("dropping %s for a slow subscriber", kind)

    @property
    def subscriber_count(self) -> int:
        return len(self._subscribers)
