from __future__ import annotations

from datetime import datetime, timezone
from zoneinfo import ZoneInfo


def to_local(ts: float | int | None, tz: ZoneInfo) -> datetime | None:
    if ts is None:
        return None
    return datetime.fromtimestamp(ts, tz=timezone.utc).astimezone(tz)
