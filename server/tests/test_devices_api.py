import json

from .conftest import add_plug
from .fakeplug import FakePlug


async def events(h, type_=None):
    rows = await h.ctx.db.fetchall("SELECT type, source, message, data FROM events ORDER BY id")
    out = [dict(r) for r in rows]
    return [e for e in out if type_ is None or e["type"] == type_]


async def test_add_device(harness, plug):
    dev = await add_plug(harness, plug, name="Waschmaschine", icon="washing_machine")
    assert dev["mac"] == plug.mac
    assert dev["name"] == "Waschmaschine"
    assert dev["type_name"] == "Switch CH v2"
    assert dev["has_token"] is False
    assert dev["has_energy_counter"] is True
    assert dev["state"]["online"] is True
    assert dev["state"]["relay"] is False
    assert "token" not in dev
    assert [e["type"] for e in await events(harness)] == ["device_added"]

    r = await harness.client.get("/api/v1/devices")
    assert [d["id"] for d in r.json()] == [dev["id"]]


async def test_default_name_from_type_and_mac(harness, plug):
    dev = await add_plug(harness, plug)
    assert dev["name"] == f"Switch CH v2 {plug.mac[-4:]}"


async def test_add_duplicate_is_conflict(harness, plug):
    await add_plug(harness, plug)
    r = await harness.client.post("/api/v1/devices", json={"host": plug.host, "port": plug.port})
    assert r.status_code == 409
    assert r.json()["error"]["code"] == "device_exists"


async def test_add_unreachable(harness):
    plug = FakePlug()
    await plug.start()
    await plug.stop()
    r = await harness.client.post("/api/v1/devices", json={"host": plug.host, "port": plug.port})
    assert r.status_code == 504
    assert r.json()["error"]["code"] == "device_unreachable"


async def test_add_unsupported_type(harness):
    async with FakePlug(type_code=102) as bulb:
        r = await harness.client.post("/api/v1/devices", json={"host": bulb.host, "port": bulb.port})
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "unsupported_device"


async def test_add_validation_error(harness):
    r = await harness.client.post("/api/v1/devices", json={"host": "http://x/y"})
    assert r.status_code == 422
    body = r.json()["error"]
    assert body["code"] == "validation_error"
    assert body["details"]["errors"][0]["loc"] == ["body", "host"]


async def test_token_is_stored_but_never_returned(harness):
    async with FakePlug(token="geheim") as plug:
        r = await harness.client.post("/api/v1/devices", json={"host": plug.host, "port": plug.port})
        assert r.status_code == 502
        assert r.json()["error"]["code"] == "device_auth_failed"

        dev = await add_plug(harness, plug, token="geheim")
        assert dev["has_token"] is True
        assert "geheim" not in json.dumps(dev)
        listing = (await harness.client.get("/api/v1/devices")).text
        assert "geheim" not in listing
        r = await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
        assert r.status_code == 200
        assert plug.requests[-1].headers["token"] == "geheim"


async def test_patch_device(harness, plug):
    dev = await add_plug(harness, plug)
    r = await harness.client.patch(
        f"/api/v1/devices/{dev['id']}",
        json={"name": "Boiler", "icon": "water_heater", "category": "Bad", "auto_off_minutes": 60},
    )
    assert r.status_code == 200, r.text
    body = r.json()
    assert (body["name"], body["icon"], body["category"], body["auto_off_minutes"]) == (
        "Boiler", "water_heater", "Bad", 60,
    )
    r = await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"icon": None, "auto_off_minutes": 0})
    assert r.json()["icon"] is None
    assert r.json()["auto_off_minutes"] is None
    assert r.json()["name"] == "Boiler"


async def test_patch_token_is_verified(harness):
    async with FakePlug() as plug:
        dev = await add_plug(harness, plug)
        plug.token = "neu"
        r = await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"token": "falsch"})
        assert r.status_code == 502
        r = await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"token": "neu"})
        assert r.status_code == 200
        assert r.json()["has_token"] is True


async def test_patch_host_to_other_device_is_rejected(harness, plug):
    dev = await add_plug(harness, plug)
    async with FakePlug() as other:
        r = await harness.client.patch(f"/api/v1/devices/{dev['id']}", json={"port": other.port})
    assert r.status_code == 409
    assert r.json()["error"]["code"] == "mac_mismatch"


async def test_delete_device(harness, plug):
    dev = await add_plug(harness, plug)
    r = await harness.client.delete(f"/api/v1/devices/{dev['id']}")
    assert r.status_code == 204
    assert (await harness.client.get(f"/api/v1/devices/{dev['id']}")).status_code == 404
    assert await harness.ctx.db.fetchall("SELECT * FROM samples") == []
    removed = await events(harness, "device_removed")
    assert json.loads(removed[0]["data"])["mac"] == plug.mac
    assert (await harness.client.delete(f"/api/v1/devices/{dev['id']}")).status_code == 404


async def test_on_off_toggle(harness, plug):
    dev = await add_plug(harness, plug)
    base = f"/api/v1/devices/{dev['id']}"
    r = await harness.client.post(f"{base}/on")
    assert r.status_code == 200
    assert r.json()["state"]["relay"] is True
    assert r.json()["state"]["power_w"] == 100.0
    assert plug.relay is True

    r = await harness.client.post(f"{base}/toggle")
    assert r.json()["state"]["relay"] is False
    r = await harness.client.post(f"{base}/off")  # already off: no new event
    assert r.json()["state"]["relay"] is False

    switched = await events(harness, "device_switched")
    assert [(e["source"], e["message"]) for e in switched] == [
        ("app", f"{dev['name']} eingeschaltet"),
        ("app", f"{dev['name']} ausgeschaltet"),
    ]


async def test_control_unreachable_plug(harness, plug):
    dev = await add_plug(harness, plug)
    plug.offline = True
    r = await harness.client.post(f"/api/v1/devices/{dev['id']}/on")
    assert r.status_code == 504
    assert r.json()["error"]["code"] == "device_unreachable"


async def test_control_unknown_device(harness):
    r = await harness.client.post("/api/v1/devices/999/on")
    assert r.status_code == 404
