from __future__ import annotations

import aiosqlite

from ..db import Database


async def get_int(db: Database, key: str) -> int | None:
    row = await db.fetchone("SELECT value FROM meta WHERE key = ?", (key,))
    return int(row[0]) if row else None


async def set_value(conn: aiosqlite.Connection, key: str, value: object) -> None:
    await conn.execute(
        "INSERT INTO meta (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
        (key, str(value)),
    )
