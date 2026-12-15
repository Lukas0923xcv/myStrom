import asyncio

from mystrom_server.api.stream import event_stream

from .conftest import add_plug


async def test_event_pagination_and_filters(harness, plug):
    dev = await add_plug(harness, plug)
    for _ in range(5):
        await harness.client.post(f"/api/v1/devices/{dev['id']}/toggle")
    r = await harness.client.get("/api/v1/events", params={"limit": 4})
    page = r.json()
    assert len(page["items"]) == 4
    ids = [e["id"] for e in page["items"]]
    assert ids == sorted(ids, reverse=True)
    r = await harness.client.get("/api/v1/events", params={"limit": 4, "before_id": page["next_before_id"]})
    page2 = r.json()
    assert len(page2["items"]) == 2  # 5 switches + device_added = 6
    assert page2["next_before_id"] is None
    r = await harness.client.get("/api/v1/events", params={"type": "device_switched", "source": "app", "device_id": dev["id"]})
    assert len(r.json()["items"]) == 5
    assert r.json()["items"][0]["message"].endswith("eingeschaltet")


async def test_stream_snapshot_then_updates(harness, plug):
    dev = await add_plug(harness, plug)

    async def connected():
        return False

    gen = event_stream(harness.ctx, dev["id"], connected, keepalive_s=0.05)
    first = await gen.__anext__()
    assert first.startswith("event: device_state\n")
    assert await gen.__anext__() == ": ready\n\n"
    assert await asyncio.wait_for(gen.__anext__(), 1) == ": keepalive\n\n"

    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    seen = []
    for _ in range(2):
        seen.append(await asyncio.wait_for(gen.__anext__(), 1))
    kinds = sorted(s.split("\n")[0] for s in seen)
    assert kinds == ["event: device_state", "event: event"]
    await gen.aclose()


async def test_stream_filters_other_devices(harness, plug):
    dev = await add_plug(harness, plug)

    async def disconnected():
        return True

    gen = event_stream(harness.ctx, dev["id"] + 1, disconnected, keepalive_s=0.05)
    assert await gen.__anext__() == ": ready\n\n"
    await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    # Nothing for this device id; the generator ends on the next keepalive.
    rest = [chunk async for chunk in gen]
    assert rest == []
