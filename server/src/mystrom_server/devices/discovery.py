"""Passive discovery: myStrom devices broadcast an 8-byte UDP packet to port 7979.

Bytes 0-5 are the MAC. The official docs call the last two bytes the device
type; python-mystrom (used by Home Assistant) reads byte 6 as the type and
byte 7 as status flags. Type codes all fit into one byte, so byte 6 works
under both readings.
"""

from __future__ import annotations

import asyncio
import logging
import socket
from collections.abc import Awaitable, Callable
from dataclasses import dataclass

from ..clock import Clock

log = logging.getLogger(__name__)

PACKET_LEN = 8
MAX_SEEN = 256


@dataclass(frozen=True)
class Announcement:
    mac: str
    host: str
    type_code: int
    seen_at: float


def parse_announcement(data: bytes, host: str, seen_at: float) -> Announcement | None:
    if len(data) != PACKET_LEN:
        return None
    return Announcement(mac=data[0:6].hex().upper(), host=host, type_code=data[6], seen_at=seen_at)


AnnounceCallback = Callable[[Announcement], Awaitable[None]]


class _Protocol(asyncio.DatagramProtocol):
    def __init__(self, owner: DiscoveryListener) -> None:
        self.owner = owner

    def datagram_received(self, data: bytes, addr: tuple) -> None:
        self.owner._received(data, addr[0])


class DiscoveryListener:
    def __init__(self, clock: Clock, port: int = 7979, max_age_s: float = 600) -> None:
        self.clock = clock
        self.port = port
        self.max_age_s = max_age_s
        self.seen: dict[str, Announcement] = {}
        self.on_announce: AnnounceCallback | None = None
        self._transport: asyncio.DatagramTransport | None = None
        self._tasks: set[asyncio.Task] = set()

    async def start(self) -> None:
        loop = asyncio.get_running_loop()
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        try:
            sock.bind(("0.0.0.0", self.port))
        except OSError as e:
            sock.close()
            # Discovery is a convenience; the server stays useful without it.
            log.warning("discovery disabled, cannot bind UDP %s: %s", self.port, e)
            return
        self._transport, _ = await loop.create_datagram_endpoint(lambda: _Protocol(self), sock=sock)
        self.port = sock.getsockname()[1]
        log.info("discovery listening on UDP %s", self.port)

    async def stop(self) -> None:
        if self._transport is not None:
            self._transport.close()
            self._transport = None
        for t in list(self._tasks):
            t.cancel()
        await asyncio.gather(*self._tasks, return_exceptions=True)

    def _received(self, data: bytes, host: str) -> None:
        ann = parse_announcement(data, host, self.clock.now())
        if ann is None:
            return
        self.seen[ann.mac] = ann
        if len(self.seen) > MAX_SEEN:
            # Random MACs from a flood must not grow memory without bound.
            for mac, _ in sorted(self.seen.items(), key=lambda kv: kv[1].seen_at)[: len(self.seen) - MAX_SEEN]:
                del self.seen[mac]
        if self.on_announce is not None:
            task = asyncio.create_task(self._notify(ann))
            self._tasks.add(task)
            task.add_done_callback(self._tasks.discard)

    async def _notify(self, ann: Announcement) -> None:
        try:
            assert self.on_announce is not None
            await self.on_announce(ann)
        except Exception:
            log.exception("discovery callback failed for %s", ann.mac)

    def recent(self) -> list[Announcement]:
        cutoff = self.clock.now() - self.max_age_s
        for mac in [m for m, a in self.seen.items() if a.seen_at < cutoff]:
            del self.seen[mac]
        return sorted(self.seen.values(), key=lambda a: a.host)
