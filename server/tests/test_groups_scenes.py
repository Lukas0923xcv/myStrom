from .conftest import add_plug
from .fakeplug import FakePlug


async def test_group_crud_and_switch_with_offline_member(harness):
    async with FakePlug() as p1, FakePlug() as p2:
        d1, d2 = await add_plug(harness, p1), await add_plug(harness, p2)
        r = await harness.client.post("/api/v1/groups", json={"name": "Büro", "device_ids": [d2["id"], d1["id"]]})
        assert r.status_code == 201
        g = r.json()
        assert g["device_ids"] == [d2["id"], d1["id"]]

        p2.offline = True
        r = await harness.client.post(f"/api/v1/groups/{g['id']}/on")
        assert r.status_code == 200
        body = r.json()
        assert (body["ok_count"], body["failed_count"]) == (1, 1)
        failed = [x for x in body["results"] if not x["ok"]][0]
        assert failed == {"device_id": d2["id"], "ok": False, "relay": None, "error_code": "device_unreachable"}
        assert p1.relay is True

        r = await harness.client.put(f"/api/v1/groups/{g['id']}", json={"name": "Büro 2", "device_ids": [d1["id"]]})
        assert r.json()["device_ids"] == [d1["id"]]
        r = await harness.client.post("/api/v1/groups", json={"name": "x", "device_ids": [999]})
        assert r.json()["error"]["code"] == "unknown_device"
        r = await harness.client.post("/api/v1/groups", json={"name": "x", "device_ids": [d1["id"], d1["id"]]})
        assert r.json()["error"]["code"] == "duplicate_device"


async def test_deleting_group_removes_its_schedules(harness, plug):
    d = await add_plug(harness, plug)
    g = (await harness.client.post("/api/v1/groups", json={"name": "G", "device_ids": [d["id"]]})).json()
    await harness.client.post("/api/v1/schedules", json={
        "target_type": "group", "target_id": g["id"], "action": "off", "time": "23:00", "weekdays": [1],
    })
    assert (await harness.client.delete(f"/api/v1/groups/{g['id']}")).status_code == 204
    assert (await harness.client.get("/api/v1/schedules")).json() == []
    assert (await harness.client.get(f"/api/v1/groups/{g['id']}")).status_code == 404


async def test_deleting_device_removes_it_from_groups(harness, plug):
    d = await add_plug(harness, plug)
    g = (await harness.client.post("/api/v1/groups", json={"name": "G", "device_ids": [d["id"]]})).json()
    await harness.client.delete(f"/api/v1/devices/{d['id']}")
    assert (await harness.client.get(f"/api/v1/groups/{g['id']}")).json()["device_ids"] == []


async def test_scene_sets_each_plug(harness):
    async with FakePlug() as p1, FakePlug() as p2:
        d1, d2 = await add_plug(harness, p1), await add_plug(harness, p2)
        p2.relay = True
        r = await harness.client.post("/api/v1/scenes", json={
            "name": "Fernsehabend", "actions": [{"device_id": d1["id"], "relay": True}, {"device_id": d2["id"], "relay": False}],
        })
        assert r.status_code == 201
        scene = r.json()
        r = await harness.client.post(f"/api/v1/scenes/{scene['id']}/activate")
        assert r.json()["ok_count"] == 2
        assert (p1.relay, p2.relay) == (True, False)
        row = await harness.ctx.db.fetchone("SELECT message FROM events WHERE type = 'scene_activated'")
        assert row["message"] == "Szene «Fernsehabend» aktiviert"


async def test_schedule_activates_scene(harness, plug):
    d = await add_plug(harness, plug)
    scene = (await harness.client.post("/api/v1/scenes", json={"name": "S", "actions": [{"device_id": d["id"], "relay": True}]})).json()
    r = await harness.client.post("/api/v1/schedules", json={
        "target_type": "scene", "target_id": scene["id"], "action": "activate", "time": "18:00", "weekdays": [1, 2, 3, 4, 5, 6, 7],
    })
    assert r.status_code == 201
    harness.clock.t = (await harness.ctx.db.fetchone("SELECT next_run_at FROM schedules"))[0]
    await harness.ctx.background.tick()
    assert plug.relay is True
