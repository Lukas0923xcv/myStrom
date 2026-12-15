from __future__ import annotations

from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

from ..clock import Clock
from ..db import Database
from ..errors import AppError
from ..schemas import EnergyTotalsOut, HistoryOut, HistoryPoint, HistoryTotals
from . import meta
from .aggregate import Bucket, bucketize, merge_by
from .rollup import FIVE_MIN, HOUR, KEY_1H, KEY_5M, RAW_RETENTION_S

ALLOWED = {
    "day": ("raw", "5m", "1h"),
    "week": ("5m", "1h", "1d"),
    "month": ("1h", "1d"),
    "year": ("1d", "1mo"),
}
AUTO = {"day": "raw", "week": "5m", "month": "1h", "year": "1d"}


def local_midnight(d: date, tz: ZoneInfo) -> datetime:
    # Midnight always exists in Europe/Zurich (DST switches at 02:00/03:00).
    return datetime(d.year, d.month, d.day, tzinfo=tz)


def period_bounds(range_: str, day: date, tz: ZoneInfo) -> tuple[datetime, datetime]:
    """Local period containing `day`. Weeks start on Monday."""
    if range_ == "day":
        start = day
        end = day + timedelta(days=1)
    elif range_ == "week":
        start = day - timedelta(days=day.weekday())
        end = start + timedelta(days=7)
    elif range_ == "month":
        start = day.replace(day=1)
        end = (start.replace(year=start.year + 1, month=1) if start.month == 12
               else start.replace(month=start.month + 1))
    elif range_ == "year":
        start = date(day.year, 1, 1)
        end = date(day.year + 1, 1, 1)
    else:
        raise ValueError(range_)
    return local_midnight(start, tz), local_midnight(end, tz)


class HistoryService:
    def __init__(self, db: Database, clock: Clock, tz: ZoneInfo, poll_interval: float) -> None:
        self.db = db
        self.clock = clock
        self.tz = tz
        self.poll_interval = poll_interval

    def today(self) -> date:
        return datetime.fromtimestamp(self.clock.now(), self.tz).date()

    async def history(
        self, device_id: int, range_: str, day: date | None, resolution: str
    ) -> HistoryOut:
        day = day or self.today()
        if not 2000 <= day.year <= 2200:
            raise AppError(422, "invalid_date", "date out of range")
        if resolution == "auto":
            resolution = AUTO[range_]
            # Raw samples are kept for 30 days; older days come from 5-minute aggregates.
            if resolution == "raw":
                _, day_end = period_bounds(range_, day, self.tz)
                if day_end.timestamp() < self.clock.now() - RAW_RETENTION_S + 86400:
                    resolution = "5m"
        if resolution not in ALLOWED[range_]:
            raise AppError(
                422, "invalid_resolution",
                f"resolution {resolution} is not available for range {range_}",
                {"allowed": list(ALLOWED[range_])},
            )
        start_dt, end_dt = period_bounds(range_, day, self.tz)
        start, end = int(start_dt.timestamp()), int(end_dt.timestamp())

        if resolution == "raw":
            buckets = await self._raw_buckets(device_id, start, end, 0)
        elif resolution == "5m":
            buckets = await self._agg_buckets(device_id, start, end, "agg_5m", KEY_5M, FIVE_MIN)
        else:
            buckets = await self._agg_buckets(device_id, start, end, "agg_1h", KEY_1H, HOUR)
            if resolution == "1d":
                buckets = merge_by(buckets, self._local_day_start)
            elif resolution == "1mo":
                buckets = merge_by(buckets, self._local_month_start)

        points = [
            HistoryPoint(
                ts=datetime.fromtimestamp(b.start, self.tz),
                power_avg_w=_r(b.power_avg),
                power_min_w=_r(b.power_min),
                power_max_w=_r(b.power_max),
                energy_wh=round(b.energy_wh, 3),
                temperature_avg_c=_r(b.temp_avg),
                on_seconds=b.on_seconds,
            )
            for b in buckets
        ]
        total = Bucket(start=start)
        for b in buckets:
            total.merge(b)
        return HistoryOut(
            device_id=device_id,
            range=range_,  # type: ignore[arg-type]
            resolution=resolution,  # type: ignore[arg-type]
            start=start_dt,
            end=end_dt,
            points=points,
            totals=HistoryTotals(
                energy_kwh=round(total.energy_wh / 1000.0, 6),
                power_avg_w=_r(total.power_avg),
                power_max_w=_r(total.power_max),
                on_seconds=total.on_seconds,
            ),
        )

    async def totals(self, device_id: int) -> EnergyTotalsOut:
        today = self.today()
        now = int(self.clock.now()) + 1
        values = {}
        for key, range_ in (("today_kwh", "day"), ("week_kwh", "week"), ("month_kwh", "month"), ("year_kwh", "year")):
            start_dt, _ = period_bounds(range_, today, self.tz)
            wh = await self.energy_between(device_id, int(start_dt.timestamp()), now)
            values[key] = round(wh / 1000.0, 6)
        return EnergyTotalsOut(device_id=device_id, **values)

    async def energy_between(self, device_id: int, start: int, end: int) -> float:
        """Wh used in [start, end): hourly aggregates where final, raw samples for the rest."""
        until = await meta.get_int(self.db, KEY_1H)
        wh = 0.0
        tail_start = start
        if until is not None and until > start:
            row = await self.db.fetchone(
                "SELECT COALESCE(SUM(energy_wh), 0) FROM agg_1h "
                "WHERE device_id = ? AND bucket_start >= ? AND bucket_start < ?",
                (device_id, start, min(end, until)),
            )
            wh += float(row[0])
            tail_start = min(max(start, until), end)
        a = await self._total_at(device_id, tail_start)
        b = await self._total_at(device_id, end)
        if a is not None and b is not None:
            wh += max(0.0, b - a)
        return wh

    async def _total_at(self, device_id: int, ts: int) -> float | None:
        row = await self.db.fetchone(
            "SELECT energy_total_wh FROM samples WHERE device_id = ? AND ts < ? ORDER BY ts DESC LIMIT 1",
            (device_id, ts),
        )
        if row is None:
            # Device has no sample before ts (added later): its total starts at the first one.
            row = await self.db.fetchone(
                "SELECT energy_total_wh FROM samples WHERE device_id = ? AND ts >= ? ORDER BY ts LIMIT 1",
                (device_id, ts),
            )
        return float(row[0]) if row and row[0] is not None else None

    async def _raw_buckets(self, device_id: int, start: int, end: int, size: int) -> list[Bucket]:
        if end <= start:
            return []
        prev = await self.db.fetchone(
            "SELECT energy_total_wh FROM samples WHERE device_id = ? AND ts < ? ORDER BY ts DESC LIMIT 1",
            (device_id, start),
        )
        samples = await self.db.fetchall(
            "SELECT ts, power_w, relay, temperature_c, energy_total_wh FROM samples "
            "WHERE device_id = ? AND ts >= ? AND ts < ? ORDER BY ts",
            (device_id, start, end),
        )
        return bucketize(samples, size, prev[0] if prev else None, self.poll_interval)

    async def _agg_buckets(
        self, device_id: int, start: int, end: int, table: str, key: str, size: int
    ) -> list[Bucket]:
        until = await meta.get_int(self.db, key)
        buckets: list[Bucket] = []
        tail_start = start
        if until is not None and until > start:
            rows = await self.db.fetchall(
                f"SELECT * FROM {table} WHERE device_id = ? AND bucket_start >= ? AND bucket_start < ? "
                "ORDER BY bucket_start",
                (device_id, start, min(end, until)),
            )
            buckets = [Bucket.from_agg_row(r) for r in rows]
            tail_start = max(start, until)
        # Buckets the rollup has not finished yet come straight from raw samples.
        buckets += await self._raw_buckets(device_id, tail_start, end, size)
        return buckets

    def _local_day_start(self, ts: int) -> int:
        d = datetime.fromtimestamp(ts, self.tz).date()
        return int(local_midnight(d, self.tz).timestamp())

    def _local_month_start(self, ts: int) -> int:
        d = datetime.fromtimestamp(ts, self.tz).date().replace(day=1)
        return int(local_midnight(d, self.tz).timestamp())


def _r(v: float | None) -> float | None:
    return None if v is None else round(v, 2)
