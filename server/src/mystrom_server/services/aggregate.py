"""Bucket arithmetic shared by the rollup job and history queries.

Buckets keep sums rather than averages, so merging 5-minute buckets into
hours (or hours into local days) gives exact weighted averages.

Energy per bucket is the increase of the device's continuous energy total
between the last sample before the bucket and the last sample in it. Using
the previous bucket's last value (and not the first sample inside the
bucket) makes sure no energy falls between two buckets.
"""

from __future__ import annotations

from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass
from typing import Any


@dataclass
class Bucket:
    start: int
    power_sum: float = 0.0
    power_n: int = 0
    power_min: float | None = None
    power_max: float | None = None
    temp_sum: float = 0.0
    temp_n: int = 0
    energy_wh: float = 0.0
    on_seconds: int = 0
    sample_count: int = 0

    @property
    def power_avg(self) -> float | None:
        return self.power_sum / self.power_n if self.power_n else None

    @property
    def temp_avg(self) -> float | None:
        return self.temp_sum / self.temp_n if self.temp_n else None

    def add_power(self, p: float | None) -> None:
        if p is None:
            return
        self.power_sum += p
        self.power_n += 1
        self.power_min = p if self.power_min is None else min(self.power_min, p)
        self.power_max = p if self.power_max is None else max(self.power_max, p)

    def add_temp(self, t: float | None) -> None:
        if t is not None:
            self.temp_sum += t
            self.temp_n += 1

    def merge(self, other: Bucket) -> None:
        self.power_sum += other.power_sum
        self.power_n += other.power_n
        for v in (other.power_min,):
            if v is not None:
                self.power_min = v if self.power_min is None else min(self.power_min, v)
        for v in (other.power_max,):
            if v is not None:
                self.power_max = v if self.power_max is None else max(self.power_max, v)
        self.temp_sum += other.temp_sum
        self.temp_n += other.temp_n
        self.energy_wh += other.energy_wh
        self.on_seconds += other.on_seconds
        self.sample_count += other.sample_count

    @classmethod
    def from_agg_row(cls, row: Any) -> Bucket:
        n = int(row["sample_count"] or 0)
        avg, tavg = row["power_avg"], row["temperature_avg"]
        return cls(
            start=int(row["bucket_start"]),
            power_sum=(avg or 0.0) * n,
            power_n=n if avg is not None else 0,
            power_min=row["power_min"],
            power_max=row["power_max"],
            temp_sum=(tavg or 0.0) * n,
            temp_n=n if tavg is not None else 0,
            energy_wh=float(row["energy_wh"] or 0.0),
            on_seconds=int(row["on_seconds"] or 0),
            sample_count=n,
        )

    def agg_values(self) -> tuple:
        return (
            self.start, self.power_avg, self.power_min, self.power_max,
            self.energy_wh, self.temp_avg, self.on_seconds, self.sample_count,
        )


# (ts, power_w, relay, temperature_c, energy_total_wh)
Sample = Sequence[Any]


def bucketize(
    samples: Iterable[Sample], size: int, prev_total: float | None, poll_interval: float
) -> list[Bucket]:
    """Group raw samples (ordered by ts) into fixed-size buckets aligned to the epoch.

    size=0 gives one bucket per sample (raw resolution).
    """
    buckets: list[Bucket] = []
    current: Bucket | None = None
    last_total = prev_total
    bucket_base: float | None = prev_total
    on_samples = 0

    def close() -> None:
        nonlocal on_samples
        if current is None:
            return
        limit = size if size else int(poll_interval)
        current.on_seconds = min(limit, int(round(on_samples * poll_interval)))
        on_samples = 0

    for ts, power, relay, temp, total in samples:
        start = int(ts) // size * size if size else int(ts)
        if current is None or start != current.start:
            close()
            current = Bucket(start=start)
            buckets.append(current)
            bucket_base = last_total
        current.add_power(power)
        current.add_temp(temp)
        current.sample_count += 1
        if relay:
            on_samples += 1
        if total is not None:
            if bucket_base is None:
                # No earlier sample at all: measure from the first one we have.
                bucket_base = total
            current.energy_wh = max(0.0, total - bucket_base)
            last_total = total
    close()
    return buckets


def merge_by(buckets: Iterable[Bucket], key: Callable[[int], int]) -> list[Bucket]:
    out: dict[int, Bucket] = {}
    for b in buckets:
        k = key(b.start)
        target = out.get(k)
        if target is None:
            target = out[k] = Bucket(start=k)
        target.merge(b)
    return [out[k] for k in sorted(out)]
