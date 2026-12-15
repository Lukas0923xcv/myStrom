from datetime import datetime
from zoneinfo import ZoneInfo

import pytest

from .conftest import add_plug

TZ = ZoneInfo("Europe/Zurich")


def at(y, mo, d, h=0, mi=0):
    return int(datetime(y, mo, d, h, mi, tzinfo=TZ).timestamp())


async def fill(h, device_id, start, end, power_w=100.0, step=30):
    """Replace the device's samples with constant power and a matching energy total."""
    rows, total = [], 0.0
    for ts in range(start, end, step):
        rows.append((device_id, ts, power_w, 1 if power_w else 0, 22.0, total))
        total += power_w * step / 3600
    async with h.ctx.db.transaction() as conn:
        await conn.execute("DELETE FROM samples WHERE device_id = ?", (device_id,))
        await conn.executemany(
            "INSERT INTO samples (device_id, ts, power_w, relay, temperature_c, energy_total_wh) "
            "VALUES (?, ?, ?, ?, ?, ?)", rows,
        )


async def test_day_history_all_resolutions_agree(harness, plug):
    dev = await add_plug(harness, plug)
    d = dev["id"]
    await fill(harness, d, at(2026, 12, 14), at(2026, 12, 15, 12))
    harness.clock.t = at(2026, 12, 15, 12, 3)
    await harness.ctx.rollup.run()

    results = {}
    for res in ("raw", "5m", "1h"):
        r = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "day", "date": "2026-12-15", "resolution": res})
        assert r.status_code == 200, r.text
        results[res] = r.json()
    # 12 hours of 100 W = 1.2 kWh, whatever the resolution.
    for res, body in results.items():
        assert body["totals"]["energy_kwh"] == pytest.approx(1.2, abs=0.002), res
        assert body["totals"]["power_avg_w"] == 100
    assert len(results["1h"]["points"]) == 12
    assert len(results["5m"]["points"]) == 144
    assert results["1h"]["points"][0]["ts"] == "2026-12-15T00:00:00+01:00"
    assert results["1h"]["start"] == "2026-12-15T00:00:00+01:00"
    assert results["1h"]["end"] == "2026-12-16T00:00:00+01:00"


async def test_unrolled_tail_comes_from_raw(harness, plug):
    dev = await add_plug(harness, plug)
    d = dev["id"]
    await fill(harness, d, at(2026, 12, 15, 0), at(2026, 12, 15, 10))
    harness.clock.t = at(2026, 12, 15, 10)
    # No rollup has run at all.
    r = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "day", "date": "2026-12-15", "resolution": "1h"})
    # 1200 samples are 1199 intervals: the first sample has no predecessor.
    assert r.json()["totals"]["energy_kwh"] == pytest.approx(1.0 - 100 * 30 / 3600 / 1000, abs=1e-6)
    await harness.ctx.rollup.run()
    r2 = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "day", "date": "2026-12-15", "resolution": "1h"})
    assert r2.json()["totals"]["energy_kwh"] == pytest.approx(r.json()["totals"]["energy_kwh"])


async def test_dst_day_has_23_hourly_buckets(harness, plug):
    dev = await add_plug(harness, plug)
    d = dev["id"]
    await fill(harness, d, at(2026, 3, 29), at(2026, 3, 30), step=60)
    harness.clock.t = at(2026, 3, 31)
    await harness.ctx.rollup.run()
    r = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "day", "date": "2026-03-29", "resolution": "1h"})
    body = r.json()
    assert len(body["points"]) == 23
    assert body["totals"]["energy_kwh"] == pytest.approx(2.3 - 100 * 60 / 3600 / 1000, abs=1e-6)
    r = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "week", "date": "2026-03-29", "resolution": "1d"})
    days = r.json()["points"]
    assert [p["ts"][:10] for p in days] == ["2026-03-29"]
    assert days[0]["energy_wh"] == pytest.approx(2300, abs=2)


async def test_year_by_month_and_totals(harness, plug):
    dev = await add_plug(harness, plug)
    d = dev["id"]
    await fill(harness, d, at(2026, 11, 30), at(2026, 12, 15, 12), power_w=50, step=300)
    harness.clock.t = at(2026, 12, 15, 12)
    await harness.ctx.rollup.run()
    r = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "year", "date": "2026-06-01", "resolution": "1mo"})
    months = r.json()["points"]
    assert [p["ts"][:7] for p in months] == ["2026-11", "2026-12"]
    assert months[1]["energy_wh"] == pytest.approx(50 * (14 * 24 + 12), abs=1)

    totals = (await harness.client.get(f"/api/v1/devices/{d}/totals")).json()
    assert totals["today_kwh"] == pytest.approx(0.6, abs=0.01)
    assert totals["week_kwh"] == pytest.approx(0.05 * 36, abs=0.01)  # Monday 00:00 to Tuesday 12:00
    assert totals["month_kwh"] == pytest.approx(0.05 * (14 * 24 + 12), abs=0.01)
    assert totals["year_kwh"] == pytest.approx(0.05 * (15 * 24 + 12), abs=0.01)


async def test_invalid_resolution(harness, plug):
    dev = await add_plug(harness, plug)
    r = await harness.client.get(f"/api/v1/devices/{dev['id']}/history", params={"range": "year", "resolution": "raw"})
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "invalid_resolution"
    r = await harness.client.get("/api/v1/devices/999/history")
    assert r.status_code == 404


async def test_retention(harness, plug):
    dev = await add_plug(harness, plug)
    d = dev["id"]
    await fill(harness, d, at(2026, 10, 1), at(2026, 12, 15), step=3600)
    harness.clock.t = at(2026, 12, 15, 12)
    await harness.ctx.rollup.maintenance()
    oldest = (await harness.ctx.db.fetchone("SELECT MIN(ts) FROM samples"))[0]
    assert oldest >= harness.clock.t - 30 * 86400
    oldest_1h = (await harness.ctx.db.fetchone("SELECT MIN(bucket_start) FROM agg_1h"))[0]
    assert oldest_1h == at(2026, 10, 1)
    # The October history survives in the hourly table.
    r = await harness.client.get(f"/api/v1/devices/{d}/history", params={"range": "month", "date": "2026-10-10", "resolution": "1d"})
    assert len(r.json()["points"]) == 31
