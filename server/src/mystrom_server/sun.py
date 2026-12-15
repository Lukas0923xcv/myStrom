"""Sunrise and sunset without extra dependencies.

The algorithm from the U.S. Naval Observatory's "Almanac for Computers"
(1990), accurate to a few minutes at mid latitudes, which is plenty for
switching a lamp. Returns UTC instants, so daylight saving time does not
matter here; the schedule code converts to local time.
"""

from __future__ import annotations

import math
from datetime import date, datetime, timedelta, timezone

# Official sunrise/sunset: centre of the sun 50 arc minutes below the horizon
# (refraction plus the sun's radius).
ZENITH = 90.833


def sun_event(day: date, latitude: float, longitude: float, rising: bool) -> datetime | None:
    """UTC time of sunrise (rising=True) or sunset on `day`, None during polar day/night."""
    rad = math.radians
    deg = math.degrees
    n = day.timetuple().tm_yday
    lng_hour = longitude / 15.0
    t = n + ((6.0 if rising else 18.0) - lng_hour) / 24.0
    m = 0.9856 * t - 3.289
    true_long = (m + 1.916 * math.sin(rad(m)) + 0.020 * math.sin(rad(2 * m)) + 282.634) % 360.0
    ra = deg(math.atan(0.91764 * math.tan(rad(true_long)))) % 360.0
    # Right ascension must be in the same quadrant as the true longitude.
    ra += (math.floor(true_long / 90.0) * 90.0) - (math.floor(ra / 90.0) * 90.0)
    ra /= 15.0
    sin_dec = 0.39782 * math.sin(rad(true_long))
    cos_dec = math.cos(math.asin(sin_dec))
    cos_h = (math.cos(rad(ZENITH)) - sin_dec * math.sin(rad(latitude))) / (cos_dec * math.cos(rad(latitude)))
    if cos_h > 1 or cos_h < -1:
        return None
    h = (360.0 - deg(math.acos(cos_h))) if rising else deg(math.acos(cos_h))
    h /= 15.0
    local_mean = h + ra - 0.06571 * t - 6.622
    ut = (local_mean - lng_hour) % 24.0
    return datetime(day.year, day.month, day.day, tzinfo=timezone.utc) + timedelta(hours=ut)
