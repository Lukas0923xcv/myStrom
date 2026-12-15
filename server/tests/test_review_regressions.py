"""Regression tests for bugs found in a code review of 0.2."""

import asyncio
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

from .conftest import add_plug

TZ = ZoneInfo("Europe/Zurich")


async def test_concurrent_toggles_log_both_switches(harness, plug):
    dev = await add_plug(harness, plug)
    await asyncio.gather(
        harness.client.post(f"/api/v1/devices/{dev['id']}/toggle"),
        harness.client.post(f"/api/v1/devices/{dev['id']}/toggle"),
    )
    rows = await harness.ctx.db.fetchall("SELECT message FROM events WHERE type = 'device_switched' ORDER BY id")
    assert plug.relay is False
    assert [r["message"].split()[-1] for r in rows] == ["eingeschaltet", "ausgeschaltet"]


async def test_cancel_during_run_wins(harness, plug):
    dev = await add_plug(harness, plug)
    plug.relay = True
    await harness.client.post("/api/v1/timers", json={"target_id": dev["id"], "action": "off", "minutes": 1})
    t2 = (await harness.client.post("/api/v1/timers", json={"target_id": dev["id"], "action": "on", "minutes": 1})).json()
    harness.clock.advance(61)
    original = harness.ctx.runner.run

    async def run_and_cancel_the_other(*args, **kwargs):
        result = await original(*args, **kwargs)
        if args[2] == "off":
            assert (await harness.client.delete(f"/api/v1/timers/{t2['id']}")).status_code == 204
        return result

    harness.ctx.runner.run = run_and_cancel_the_other
    await harness.ctx.timers.run_due()
    assert plug.relay is False
    row = await harness.ctx.db.fetchone("SELECT status FROM timers WHERE id = ?", (t2["id"],))
    assert row["status"] == "cancelled"


async def test_auto_off_shortened_replaces_timer(harness, plug):
    dev = await add_plug(harness, plug)
    await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"auto_off_minutes": 60})
    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"auto_off_minutes": 10})
    timers = (await harness.client.get("/api/v1/timers")).json()
    assert len(timers) == 1
    due = datetime.fromisoformat(timers[0]["due_at"]).timestamp()
    assert abs(due - (harness.clock.now() + 600)) < 2


async def test_old_day_defaults_to_aggregates(harness, plug):
    dev = await add_plug(harness, plug)
    start = int(harness.clock.now()) - 40 * 86400
    rows = [(dev["id"], ts, 100.0, 1, 22.0, (ts - start) * 100 / 3600) for ts in range(start, start + 86400, 60)]
    async with harness.ctx.db.transaction() as conn:
        await conn.execute("DELETE FROM samples")
        await conn.executemany("INSERT INTO samples VALUES (?, ?, ?, ?, ?, ?)", rows)
    await harness.ctx.rollup.maintenance()  # rolls up, then deletes raw samples older than 30 days
    day = (datetime.fromtimestamp(start, TZ) + timedelta(hours=12)).date()
    r = (await harness.client.get(f"/api/v1/devices/{dev['id']}/history", params={"range": "day", "date": day.isoformat()})).json()
    assert r["resolution"] == "5m"
    assert len(r["points"]) > 0


async def test_rule_patch_with_nulls(harness, plug):
    dev = await add_plug(harness, plug)
    rule = (await harness.client.post("/api/v1/rules", json={
        "device_id": dev["id"], "type": "temperature", "temperature_above_c": 50})).json()
    r = await harness.client.patch(f"/api/v1/rules/{rule['id']}", json={"enabled": None, "name": None, "priority": 4})
    assert r.status_code == 200
    assert r.json()["enabled"] is True
    assert r.json()["priority"] == 4
    r = await harness.client.patch(f"/api/v1/rules/{rule['id']}", json={"temperature_above_c": None})
    assert r.status_code == 422


async def test_out_of_range_dates(harness, plug):
    dev = await add_plug(harness, plug)
    for rng in ("day", "month", "year"):
        r = await harness.client.get(f"/api/v1/devices/{dev['id']}/history", params={"range": rng, "date": "9999-12-31"})
        assert r.status_code == 422


async def test_chunked_body_limit(harness):
    async def chunks():
        for _ in range(100):
            yield b"x" * 1024

    r = await harness.client.post("/api/v1/devices", content=chunks(), headers={"Content-Type": "application/json"})
    assert r.status_code == 413


async def test_recovery_only_after_a_sent_offline_notice(harness, plug):
    from .test_rules import make_rule, step

    dev = await add_plug(harness, plug, name="Server")
    await make_rule(harness, device_id=dev["id"], type="offline", duration_minutes=1,
                    cooldown_minutes=60, notify_recovery=True)
    d = dev["id"]

    async def outage():
        plug.offline = True
        for _ in range(3):
            await step(harness, plug, d, 30)
        harness.clock.advance(120)
        await harness.ctx.background.tick()
        plug.offline = False
        await step(harness, plug, d, 30)
        await harness.ctx.background.tick()
        await harness.ctx.notifier.join()

    await outage()
    await outage()  # second offline notice is held back by the cooldown
    titles = [m["body"]["title"] for m in harness.ntfy]
    assert titles == ["Server: offline", "Server: wieder online"]


async def test_event_is_published_only_after_commit(harness):
    with harness.ctx.bus.subscribe() as q:
        try:
            async with harness.ctx.db.transaction() as conn:
                await harness.ctx.events.log("device_added", "app", "x", conn=conn)
                assert q.empty()
                raise RuntimeError("rollback")
        except RuntimeError:
            pass
        assert q.empty()
        async with harness.ctx.db.transaction() as conn:
            await harness.ctx.events.log("device_added", "app", "y", conn=conn)
        assert q.get_nowait().data["message"] == "y"
