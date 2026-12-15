import json

import pytest

from mystrom_server.devices.discovery import Announcement

from .conftest import add_plug
from .fakeplug import FakePlug


async def poll(h, device_id):
    return await h.ctx.poller.poll(device_id)


async def test_poll_stores_sample_and_state(harness, plug):
    dev = await add_plug(harness, plug)
    plug.relay = True
    plug.temperature_c = 31.0
    harness.clock.advance(30)
    rec = await poll(harness, dev["id"])
    assert rec.power_w == 100.0
    assert rec.temperature_c == 31.0
    assert rec.relay is True
    rows = await harness.ctx.db.fetchall("SELECT ts, power_w, relay FROM samples ORDER BY ts")
    assert [(r["power_w"], r["relay"]) for r in rows] == [(0.0, 0), (100.0, 1)]


async def test_manual_button_press_is_logged_with_source_device(harness, plug):
    dev = await add_plug(harness, plug)
    plug.press_button()
    harness.clock.advance(30)
    await poll(harness, dev["id"])
    row = await harness.ctx.db.fetchone("SELECT source FROM events WHERE type = 'device_switched'")
    assert row["source"] == "device"


async def test_offline_after_three_failures_and_back_online(harness, plug):
    dev = await add_plug(harness, plug)
    plug.offline = True
    for i in range(3):
        harness.clock.advance(30)
        rec = await poll(harness, dev["id"])
        assert rec.online is (i < 2)
    assert rec.power_w is None
    # A fourth failure must not log a second offline event.
    harness.clock.advance(30)
    await poll(harness, dev["id"])
    plug.offline = False
    harness.clock.advance(30)
    rec = await poll(harness, dev["id"])
    assert rec.online is True
    types = [r[0] for r in await harness.ctx.db.fetchall("SELECT type FROM events ORDER BY id")]
    assert types == ["device_added", "device_offline", "device_online"]


async def test_energy_total_survives_plug_reboot(harness, plug):
    plug.energy_ws = 50_000_000  # energy from before the plug was added must not count
    dev = await add_plug(harness, plug)
    plug.relay = True
    plug.consume(3600)  # 100 Wh
    harness.clock.advance(30)
    rec = await poll(harness, dev["id"])
    assert rec.energy_total_wh == pytest.approx(100)

    plug.reboot()
    plug.relay = True
    plug.consume(360)  # 10 Wh after reboot
    harness.clock.advance(30)
    rec = await poll(harness, dev["id"])
    assert rec.energy_total_wh == pytest.approx(110)
    r = await harness.client.get(f"/api/v1/devices/{dev['id']}")
    assert r.json()["state"]["energy_total_kwh"] == pytest.approx(0.11)


async def test_energy_integrated_for_v1_without_counter(harness):
    async with FakePlug(type_code=101, energy_counter=False, temperature=False) as plug:
        dev = await add_plug(harness, plug)
        assert dev["has_energy_counter"] is False
        plug.relay = True
        harness.clock.advance(30)
        await poll(harness, dev["id"])  # 0 W -> 100 W over 30 s: 0.4167 Wh
        harness.clock.advance(36)
        rec = await poll(harness, dev["id"])  # 100 W for 36 s: 1 Wh
        assert rec.energy_total_wh == pytest.approx(30 * 50 / 3600 + 1)
        assert rec.temperature_c is None


async def test_state_changes_are_published(harness, plug):
    dev = await add_plug(harness, plug)
    with harness.ctx.bus.subscribe() as q:
        await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
        kinds = []
        while not q.empty():
            kinds.append(q.get_nowait())
    assert ("device_state", True) in [(m.kind, m.data.get("state", {}).get("relay")) for m in kinds]
    assert "event" in [m.kind for m in kinds]


async def test_discovery_follows_verified_ip_change(harness, plug):
    dev = await add_plug(harness, plug)
    # The plug got a new address from DHCP; the server still has the old one.
    async with harness.ctx.db.transaction() as conn:
        await conn.execute("UPDATE devices SET host = '127.0.0.9' WHERE id = ?", (dev["id"],))
    await harness.ctx.devices.on_announce(Announcement(plug.mac, plug.host, 106, harness.clock.now()))
    rec = await harness.ctx.repo.get(dev["id"])
    assert rec.host == plug.host
    row = await harness.ctx.db.fetchone("SELECT data FROM events WHERE type = 'device_host_changed'")
    assert json.loads(row["data"]) == {"old": "127.0.0.9", "new": plug.host}


async def test_spoofed_announcement_is_ignored(harness, plug):
    dev = await add_plug(harness, plug)
    # Unreachable address: nothing answers with this MAC there.
    await harness.ctx.devices.on_announce(Announcement(plug.mac, "10.66.66.66", 106, harness.clock.now()))
    assert (await harness.ctx.repo.get(dev["id"])).host == plug.host
    # Reachable, but a different plug answers: still ignored.
    async with FakePlug(port=0) as other:
        async with harness.ctx.db.transaction() as conn:
            await conn.execute("UPDATE devices SET port = ? WHERE id = ?", (other.port, dev["id"]))
        harness.clock.advance(301)
        await harness.ctx.devices.on_announce(Announcement(plug.mac, other.host, 106, harness.clock.now()))
    rec = await harness.ctx.repo.get(dev["id"])
    assert rec.host == plug.host


async def test_background_loop_polls(settings, clock, plug):
    """The real loop with a short interval, to make sure the task wiring works."""
    import asyncio

    from mystrom_server.context import AppContext

    settings.polling.interval_seconds = 1
    ctx = await AppContext.create(settings, clock)
    try:
        from mystrom_server.schemas import DeviceCreate

        dev = await ctx.devices.add(DeviceCreate(host=plug.host, port=plug.port))
        plug.relay = True
        for _ in range(40):
            await asyncio.sleep(0.1)
            rec = await ctx.repo.get(dev.id)
            if rec.relay:
                break
        assert rec.relay is True
    finally:
        await ctx.close()
