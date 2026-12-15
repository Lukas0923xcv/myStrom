"""Incremental rollup of raw samples into 5-minute and hourly aggregates, plus retention.

The rollup runs every 5 minutes so history queries can read finished buckets
from the aggregate tables and only compute the last few minutes from raw
samples. meta.rollup_5m_until / rollup_1h_until mark how far each table is
complete; everything before that mark is final.
"""

from __future__ import annotations

import logging

from ..clock import Clock
from ..db import Database
from . import meta
from .aggregate import Bucket, bucketize, merge_by

log = logging.getLogger(__name__)

FIVE_MIN = 300
HOUR = 3600
# A sample written a moment after a bucket ends must still land in it, so
# buckets are closed a little late.
GRACE_S = 15

RAW_RETENTION_S = 30 * 86400
AGG_5M_RETENTION_S = 365 * 86400

KEY_5M = "rollup_5m_until"
KEY_1H = "rollup_1h_until"

_INSERT = (
    "INSERT OR REPLACE INTO {table} (device_id, bucket_start, power_avg, power_min, power_max, "
    "energy_wh, temperature_avg, on_seconds, sample_count) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
)


class Rollup:
    def __init__(self, db: Database, clock: Clock, poll_interval: float) -> None:
        self.db = db
        self.clock = clock
        self.poll_interval = poll_interval

    async def run(self) -> None:
        await self._rollup_5m()
        await self._rollup_1h()

    async def _rollup_5m(self) -> None:
        end = (int(self.clock.now()) - GRACE_S) // FIVE_MIN * FIVE_MIN
        since = await meta.get_int(self.db, KEY_5M)
        if since is None:
            row = await self.db.fetchone("SELECT MIN(ts) FROM samples")
            if row is None or row[0] is None:
                return
            since = int(row[0]) // FIVE_MIN * FIVE_MIN
        if end <= since:
            return
        device_ids = [r[0] for r in await self.db.fetchall(
            "SELECT DISTINCT device_id FROM samples WHERE ts >= ? AND ts < ?", (since, end)
        )]
        rows_out: list[tuple] = []
        for device_id in device_ids:
            prev = await self.db.fetchone(
                "SELECT energy_total_wh FROM samples WHERE device_id = ? AND ts < ? ORDER BY ts DESC LIMIT 1",
                (device_id, since),
            )
            samples = await self.db.fetchall(
                "SELECT ts, power_w, relay, temperature_c, energy_total_wh FROM samples "
                "WHERE device_id = ? AND ts >= ? AND ts < ? ORDER BY ts",
                (device_id, since, end),
            )
            for b in bucketize(samples, FIVE_MIN, prev[0] if prev else None, self.poll_interval):
                rows_out.append((device_id, *b.agg_values()))
        async with self.db.transaction() as conn:
            await conn.executemany(_INSERT.format(table="agg_5m"), rows_out)
            await meta.set_value(conn, KEY_5M, end)

    async def _rollup_1h(self) -> None:
        until_5m = await meta.get_int(self.db, KEY_5M)
        if until_5m is None:
            return
        end = until_5m // HOUR * HOUR
        since = await meta.get_int(self.db, KEY_1H)
        if since is None:
            row = await self.db.fetchone("SELECT MIN(bucket_start) FROM agg_5m")
            if row is None or row[0] is None:
                return
            since = int(row[0]) // HOUR * HOUR
        if end <= since:
            return
        rows = await self.db.fetchall(
            "SELECT * FROM agg_5m WHERE bucket_start >= ? AND bucket_start < ? ORDER BY device_id, bucket_start",
            (since, end),
        )
        by_device: dict[int, list[Bucket]] = {}
        for r in rows:
            by_device.setdefault(r["device_id"], []).append(Bucket.from_agg_row(r))
        rows_out = [
            (device_id, *b.agg_values())
            for device_id, buckets in by_device.items()
            for b in merge_by(buckets, lambda ts: ts // HOUR * HOUR)
        ]
        async with self.db.transaction() as conn:
            await conn.executemany(_INSERT.format(table="agg_1h"), rows_out)
            await meta.set_value(conn, KEY_1H, end)

    async def prune(self) -> dict[str, int]:
        """Retention: raw 30 days, 5-minute aggregates 1 year, hourly forever.

        Only data that is already rolled up is deleted, so a stalled rollup
        never loses samples.
        """
        now = int(self.clock.now())
        until_5m = await meta.get_int(self.db, KEY_5M) or 0
        until_1h = await meta.get_int(self.db, KEY_1H) or 0
        raw_cut = min(now - RAW_RETENTION_S, until_5m)
        agg_cut = min(now - AGG_5M_RETENTION_S, until_1h)
        async with self.db.transaction() as conn:
            c1 = await conn.execute("DELETE FROM samples WHERE ts < ?", (raw_cut,))
            c2 = await conn.execute("DELETE FROM agg_5m WHERE bucket_start < ?", (agg_cut,))
            c3 = await conn.execute(
                "DELETE FROM timers WHERE status != 'pending' AND created_at < ?", (now - RAW_RETENTION_S,)
            )
            counts = {"samples": c1.rowcount, "agg_5m": c2.rowcount, "timers": c3.rowcount}
        log.info("retention: deleted %s", counts)
        return counts

    async def maintenance(self) -> None:
        await self.run()
        await self.prune()
        async with self.db.exclusive() as conn:
            await conn.execute("PRAGMA optimize")
            await conn.execute("PRAGMA wal_checkpoint(TRUNCATE)")
