from __future__ import annotations

import logging
from collections import deque

from ..clock import Clock

log = logging.getLogger(__name__)


class FailedAuthLimiter:
    """Blocks a client IP after too many failed API key attempts.

    In memory on purpose: a restart clears blocks, which is fine for a single
    user server, and it keeps failed attempts from writing to the database.
    """

    MAX_TRACKED = 10_000

    def __init__(self, clock: Clock, *, max_failures: int, window_s: float, block_s: float) -> None:
        self.clock = clock
        self.max_failures = max_failures
        self.window_s = window_s
        self.block_s = block_s
        self._failures: dict[str, deque[float]] = {}
        self._blocked_until: dict[str, float] = {}

    def retry_after(self, ip: str) -> float:
        """Seconds until the IP may try again, 0 if not blocked."""
        until = self._blocked_until.get(ip)
        if until is None:
            return 0.0
        remaining = until - self.clock.now()
        if remaining <= 0:
            del self._blocked_until[ip]
            return 0.0
        return remaining

    def record_failure(self, ip: str) -> None:
        now = self.clock.now()
        if len(self._failures) >= self.MAX_TRACKED and ip not in self._failures:
            self._prune(now)
            if len(self._failures) >= self.MAX_TRACKED:
                # All entries are fresh (a spread-out attack): forget the oldest half.
                oldest = sorted(self._failures, key=lambda k: self._failures[k][-1] if self._failures[k] else 0)
                for k in oldest[: self.MAX_TRACKED // 2]:
                    del self._failures[k]
        q = self._failures.setdefault(ip, deque())
        q.append(now)
        while q and q[0] < now - self.window_s:
            q.popleft()
        if len(q) >= self.max_failures:
            self._blocked_until[ip] = now + self.block_s
            q.clear()
            # One line per block, so tools like fail2ban can pick it up.
            log.warning("blocking %s for %ss after %s failed authentication attempts", ip, int(self.block_s), self.max_failures)

    def record_success(self, ip: str) -> None:
        self._failures.pop(ip, None)

    def _prune(self, now: float) -> None:
        for ip in [ip for ip, q in self._failures.items() if not q or q[-1] < now - self.window_s]:
            del self._failures[ip]
        for ip in [ip for ip, until in self._blocked_until.items() if until <= now]:
            del self._blocked_until[ip]
