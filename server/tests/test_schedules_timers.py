from datetime import datetime
from zoneinfo import ZoneInfo

from .conftest import add_plug
from .fakeplug import FakePlug

TZ = ZoneInfo("Europe/Zurich")


def at(y, mo, d, h, mi):
    return datetime(y, mo, d, h, mi, tzinfo=TZ).timestamp()


async def event_types(h):
    return [r[0] for r in await h.ctx.db.fetchall("SELECT type FROM events ORDER BY id")]


async def test_schedule_switches_device_at_local_time(harness, plug):
    harness.clock.t = at(2026, 12, 15, 6, 0)  # Tuesday
    dev = await add_plug(harness, plug)
    r = await harness.client.post("/api/v1/schedules", json={
        "name": "Morgen", "target_type": "device", "target_id": dev["id"], "action": "on",
        "time": "06:30", "weekdays": [1, 2, 3, 4, 5],
    })
    assert r.status_code == 201, r.text
    sched = r.json()
    assert sched["next_run_at"] == "2026-12-15T06:30:00+01:00"

    harness.clock.t = at(2026, 12, 15, 6, 29)
    await harness.ctx.background.tick()
    assert plug.relay is False
    harness.clock.t = at(2026, 12, 15, 6, 30) + 1
    await harness.ctx.background.tick()
    assert plug.relay is True
    row = await harness.ctx.db.fetchone("SELECT source FROM events WHERE type = 'device_switched'")
    assert row["source"] == "schedule"
    sched = (await harness.client.get(f"/api/v1/schedules/{sched['id']}")).json()
    assert sched["next_run_at"] == "2026-12-16T06:30:00+01:00"
    assert sched["last_run_at"].startswith("2026-12-15T06:30")


async def test_missed_schedule_is_skipped(harness, plug):
    harness.clock.t = at(2026, 12, 15, 6, 0)
    dev = await add_plug(harness, plug)
    await harness.client.post("/api/v1/schedules", json={
        "target_type": "device", "target_id": dev["id"], "action": "on", "time": "06:30", "weekdays": [2],
    })
    harness.clock.t = at(2026, 12, 15, 9, 0)  # server was down
    await harness.ctx.background.tick()
    assert plug.relay is False
    assert "schedule_missed" in await event_types(harness)
    sched = (await harness.client.get("/api/v1/schedules")).json()[0]
    assert sched["next_run_at"] == "2026-12-22T06:30:00+01:00"


async def test_schedule_validation(harness, plug):
    dev = await add_plug(harness, plug)
    base = {"target_type": "device", "target_id": dev["id"], "time": "06:30", "weekdays": [1]}
    r = await harness.client.post("/api/v1/schedules", json={**base, "action": "activate"})
    assert r.json()["error"]["code"] == "invalid_action"
    r = await harness.client.post("/api/v1/schedules", json={**base, "action": "on", "target_id": 999})
    assert r.json()["error"]["code"] == "unknown_target"
    r = await harness.client.post("/api/v1/schedules", json={**base, "action": "on", "time": "25:00"})
    assert r.status_code == 422


async def test_disable_and_enable_schedule(harness, plug):
    dev = await add_plug(harness, plug)
    r = await harness.client.post("/api/v1/schedules", json={
        "target_type": "device", "target_id": dev["id"], "action": "off", "time": "22:00", "weekdays": [1, 2, 3, 4, 5, 6, 7],
    })
    sid = r.json()["id"]
    r = await harness.client.patch(f"/api/v1/schedules/{sid}", json={"enabled": False})
    assert r.json()["enabled"] is False and r.json()["next_run_at"] is None
    r = await harness.client.patch(f"/api/v1/schedules/{sid}", json={"enabled": True, "time": "23:15"})
    assert r.json()["next_run_at"].endswith("23:15:00+01:00")
    assert (await harness.client.delete(f"/api/v1/schedules/{sid}")).status_code == 204


async def test_oneshot_timer(harness, plug):
    dev = await add_plug(harness, plug)
    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    r = await harness.client.post("/api/v1/timers", json={"target_id": dev["id"], "minutes": 30})
    assert r.status_code == 201
    timer = r.json()
    assert timer["status"] == "pending"
    harness.clock.advance(29 * 60)
    await harness.ctx.background.tick()
    assert plug.relay is True
    harness.clock.advance(61)
    await harness.ctx.background.tick()
    assert plug.relay is False
    assert (await harness.client.get("/api/v1/timers")).json() == []
    done = (await harness.client.get("/api/v1/timers", params={"include_finished": True})).json()
    assert done[0]["status"] == "done"
    row = await harness.ctx.db.fetchone("SELECT source FROM events WHERE type = 'device_switched' ORDER BY id DESC")
    assert row["source"] == "timer"


async def test_cancel_timer(harness, plug):
    dev = await add_plug(harness, plug)
    timer = (await harness.client.post("/api/v1/timers", json={"target_id": dev["id"], "action": "on", "minutes": 5})).json()
    assert (await harness.client.delete(f"/api/v1/timers/{timer['id']}")).status_code == 204
    assert (await harness.client.delete(f"/api/v1/timers/{timer['id']}")).status_code == 409
    harness.clock.advance(600)
    await harness.ctx.background.tick()
    assert plug.relay is False


async def test_late_timer_is_missed(harness, plug):
    dev = await add_plug(harness, plug)
    await harness.client.post("/api/v1/timers", json={"target_id": dev["id"], "action": "on", "minutes": 5})
    harness.clock.advance(5 * 60 + 601)
    await harness.ctx.background.tick()
    assert plug.relay is False
    assert "timer_missed" in await event_types(harness)


async def test_auto_off_after_any_switch_on(harness, plug):
    dev = await add_plug(harness, plug)
    await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"auto_off_minutes": 10})
    # Switched on with the physical button, noticed by the poller.
    plug.press_button()
    harness.clock.advance(30)
    await harness.ctx.poller.poll(dev["id"])
    timers = (await harness.client.get("/api/v1/timers", params={"device_id": dev["id"]})).json()
    assert [t["kind"] for t in timers] == ["auto_off"]
    harness.clock.advance(10 * 60)
    await harness.ctx.background.tick()
    assert plug.relay is False


async def test_auto_off_cancelled_when_switched_off_and_rearmed(harness, plug):
    dev = await add_plug(harness, plug)
    await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"auto_off_minutes": 10})
    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    await harness.client.post(f"/api/v1/devices/{dev['id']}/off")
    assert (await harness.client.get("/api/v1/timers")).json() == []
    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    assert len((await harness.client.get("/api/v1/timers")).json()) == 1


async def test_auto_off_configured_while_on(harness, plug):
    dev = await add_plug(harness, plug)
    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    harness.clock.advance(3600)
    await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"auto_off_minutes": 30})
    await harness.ctx.background.tick()
    assert plug.relay is False


async def test_timer_for_group(harness):
    async with FakePlug() as p1, FakePlug() as p2:
        d1, d2 = await add_plug(harness, p1), await add_plug(harness, p2)
        g = (await harness.client.post("/api/v1/groups", json={"name": "Wohnzimmer", "device_ids": [d1["id"], d2["id"]]})).json()
        r = await harness.client.post("/api/v1/timers", json={"target_type": "group", "target_id": g["id"], "action": "on", "minutes": 1})
        assert r.status_code == 201
        r = await harness.client.post("/api/v1/timers", json={"target_type": "group", "target_id": g["id"], "action": "toggle", "minutes": 1})
        assert r.json()["error"]["code"] == "invalid_action"
        harness.clock.advance(60)
        await harness.ctx.background.tick()
        assert p1.relay and p2.relay
