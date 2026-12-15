from __future__ import annotations

import json
from typing import Any
from zoneinfo import ZoneInfo

import aiosqlite

from ..clock import Clock
from ..db import Database
from ..schemas import EventOut
from ..timeutil import to_local
from .bus import EventBus

# Sources of switching actions and other events.
SOURCES = ("app", "schedule", "timer", "rule", "device", "system")


class EventLog:
    def __init__(self, db: Database, bus: EventBus, clock: Clock, tz: ZoneInfo) -> None:
        self.db = db
        self.bus = bus
        self.clock = clock
        self.tz = tz

    async def log(
        self,
        type: str,
        source: str,
        message: str,
        *,
        device_id: int | None = None,
        data: dict[str, Any] | None = None,
        conn: aiosqlite.Connection | None = None,
    ) -> EventOut:
        ts = int(self.clock.now())
        payload = json.dumps(data or {}, ensure_ascii=False)
        sql = "INSERT INTO events (ts, device_id, type, source, message, data) VALUES (?, ?, ?, ?, ?, ?)"
        params = (ts, device_id, type, source, message, payload)
        if conn is not None:
            cur = await conn.execute(sql, params)
            event_id = cur.lastrowid
            await cur.close()
        else:
            event_id = await self.db.execute(sql, params)
        out = EventOut(
            id=event_id or 0,
            ts=to_local(ts, self.tz),
            device_id=device_id,
            type=type,
            source=source,
            message=message,
            data=data or {},
        )
        payload = out.model_dump(mode="json")
        # Inside a transaction, announce the event only once it is stored.
        self.db.after_commit(lambda: self.bus.publish("event", payload))
        return out

    def row_to_out(self, row: aiosqlite.Row) -> EventOut:
        return EventOut(
            id=row["id"],
            ts=to_local(row["ts"], self.tz),
            device_id=row["device_id"],
            type=row["type"],
            source=row["source"],
            message=row["message"],
            data=json.loads(row["data"] or "{}"),
        )
