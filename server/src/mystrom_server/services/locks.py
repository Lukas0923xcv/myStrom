from __future__ import annotations

import asyncio
from collections import defaultdict


class DeviceLocks:
    """One lock per plug.

    The plugs run a very small HTTP server; overlapping requests (a poll
    while a switch command is running) sometimes fail or return the state
    from before the switch. Serialising per plug avoids both.
    """

    def __init__(self) -> None:
        self._locks: defaultdict[int, asyncio.Lock] = defaultdict(asyncio.Lock)

    def __getitem__(self, device_id: int) -> asyncio.Lock:
        return self._locks[device_id]

    def discard(self, device_id: int) -> None:
        self._locks.pop(device_id, None)
