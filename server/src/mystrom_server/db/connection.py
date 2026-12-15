from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator, Callable, Iterable
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

import aiosqlite


class Database:
    """One shared SQLite connection in WAL mode.

    aiosqlite runs every statement on a single worker thread, so the
    connection itself is safe. What is not safe is a transaction spanning
    several awaits while another coroutine writes on the same connection:
    that write would silently become part of the open transaction. All writes
    therefore go through one lock. Reads skip the lock; WAL lets them run
    while the poller writes.
    """

    def __init__(self, path: str | Path) -> None:
        self.path = str(path)
        self._conn: aiosqlite.Connection | None = None
        self._lock = asyncio.Lock()
        self._after_commit: list[Callable[[], None]] | None = None

    async def open(self) -> None:
        if self.path != ":memory:":
            Path(self.path).parent.mkdir(parents=True, exist_ok=True)
        # isolation_level=None: no implicit BEGIN from the sqlite3 module,
        # transactions are opened explicitly in transaction().
        self._conn = await aiosqlite.connect(self.path, isolation_level=None)
        self._conn.row_factory = aiosqlite.Row
        await self._conn.execute("PRAGMA journal_mode=WAL")
        await self._conn.execute("PRAGMA synchronous=NORMAL")
        await self._conn.execute("PRAGMA foreign_keys=ON")
        await self._conn.execute("PRAGMA busy_timeout=5000")

    async def close(self) -> None:
        if self._conn is not None:
            await self._conn.close()
            self._conn = None

    @property
    def conn(self) -> aiosqlite.Connection:
        if self._conn is None:
            raise RuntimeError("database is not open")
        return self._conn

    async def fetchone(self, sql: str, params: Iterable[Any] = ()) -> aiosqlite.Row | None:
        async with self.conn.execute(sql, tuple(params)) as cur:
            return await cur.fetchone()

    async def fetchall(self, sql: str, params: Iterable[Any] = ()) -> list[aiosqlite.Row]:
        async with self.conn.execute(sql, tuple(params)) as cur:
            return list(await cur.fetchall())

    async def execute(self, sql: str, params: Iterable[Any] = ()) -> int:
        """Run one write statement on its own. Returns lastrowid."""
        async with self._lock:
            async with self.conn.execute(sql, tuple(params)) as cur:
                return cur.lastrowid or 0

    async def execute_count(self, sql: str, params: Iterable[Any] = ()) -> int:
        """Run one write statement on its own. Returns the number of changed rows."""
        async with self._lock:
            async with self.conn.execute(sql, tuple(params)) as cur:
                return cur.rowcount

    @asynccontextmanager
    async def transaction(self) -> AsyncIterator[aiosqlite.Connection]:
        async with self._lock:
            await self.conn.execute("BEGIN IMMEDIATE")
            self._after_commit = []
            try:
                yield self.conn
            except BaseException:
                self._after_commit = None
                await self.conn.execute("ROLLBACK")
                raise
            else:
                await self.conn.execute("COMMIT")
                callbacks, self._after_commit = self._after_commit, None
                for callback in callbacks:
                    callback()

    def after_commit(self, callback: Callable[[], None]) -> None:
        """Run `callback` once the open transaction has committed; right away if none is open."""
        if self._after_commit is None:
            callback()
        else:
            self._after_commit.append(callback)

    @asynccontextmanager
    async def exclusive(self) -> AsyncIterator[aiosqlite.Connection]:
        """Lock without opening a transaction, for scripts that manage their own."""
        async with self._lock:
            yield self.conn
