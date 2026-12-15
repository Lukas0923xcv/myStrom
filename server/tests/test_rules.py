from .conftest import add_plug


async def make_rule(h, **body):
    r = await h.client.post("/api/v1/rules", json=body)
    assert r.status_code == 201, r.text
    return r.json()


async def step(h, plug, dev_id, seconds, power=None, relay=None, temp=None):
    if relay is not None:
        plug.relay = relay
    if power is not None:
        plug.power_on_w = power
    if temp is not None:
        plug.temperature_c = temp
    h.clock.advance(seconds)
    await h.ctx.poller.poll(dev_id)
    await h.ctx.notifier.join()


async def test_finished_rule_washing_machine(harness, plug):
    dev = await add_plug(harness, plug, name="Waschmaschine")
    rule = await make_rule(harness, device_id=dev["id"], type="finished", power_above_w=20,
                           power_below_w=5, duration_minutes=3, priority=4)
    d = dev["id"]
    await step(harness, plug, d, 30, power=2000, relay=True)
    assert (await harness.client.get(f"/api/v1/rules/{rule['id']}")).json()["status"] == "running"
    await step(harness, plug, d, 30, power=2)      # pause in the program, below B
    await step(harness, plug, d, 60, power=300)    # back up: still running
    await step(harness, plug, d, 30, power=1.5)
    await step(harness, plug, d, 120, power=1.5)
    assert harness.ntfy == []
    await step(harness, plug, d, 60, power=1.5)    # 3 minutes below 5 W
    assert len(harness.ntfy) == 1
    msg = harness.ntfy[0]
    assert msg["auth"] == "Bearer tk_test"
    assert msg["body"]["topic"] == "mystrom"
    assert msg["body"]["title"] == "Waschmaschine: fertig"
    assert msg["body"]["message"] == "Die Leistung liegt seit 3 Minuten unter 5 W."
    assert msg["body"]["priority"] == 4
    # Stays quiet while idle.
    await step(harness, plug, d, 600, power=1.5)
    assert len(harness.ntfy) == 1


async def test_threshold_rule_switches_off(harness, plug):
    dev = await add_plug(harness, plug, name="Heizlüfter")
    await make_rule(harness, device_id=dev["id"], type="threshold", power_above_w=1000,
                    duration_minutes=2, switch_off=True)
    d = dev["id"]
    await step(harness, plug, d, 30, power=1500, relay=True)
    await step(harness, plug, d, 60, power=1500)
    assert plug.relay is True
    await step(harness, plug, d, 60, power=1500)
    assert plug.relay is False
    assert "Das Gerät wurde ausgeschaltet." in harness.ntfy[0]["body"]["message"]
    row = await harness.ctx.db.fetchone("SELECT source FROM events WHERE type = 'device_switched' ORDER BY id DESC")
    assert row["source"] == "rule"


async def test_temperature_rule_needs_two_readings(harness, plug):
    dev = await add_plug(harness, plug, name="Boiler")
    await make_rule(harness, device_id=dev["id"], type="temperature", temperature_above_c=60, switch_off=True)
    d = dev["id"]
    await step(harness, plug, d, 30, relay=True, temp=75)
    await step(harness, plug, d, 30, temp=40)
    assert plug.relay is True
    await step(harness, plug, d, 30, temp=75)
    await step(harness, plug, d, 30, temp=76)
    assert plug.relay is False
    assert harness.ntfy[0]["body"]["title"] == "Boiler: Temperatur zu hoch"


async def test_offline_rule_and_cooldown(harness, plug):
    dev = await add_plug(harness, plug, name="Kühlschrank")
    await make_rule(harness, device_id=dev["id"], type="offline", duration_minutes=5, cooldown_minutes=60)
    d = dev["id"]
    plug.offline = True
    for _ in range(3):
        await step(harness, plug, d, 30)
    await harness.ctx.background.tick()
    assert harness.ntfy == []
    harness.clock.advance(4 * 60)
    await harness.ctx.background.tick()
    await harness.ctx.notifier.join()
    assert harness.ntfy[0]["body"]["message"] == "Seit 5 Minuten nicht erreichbar."

    # Back online and offline again within the cooldown: no second message.
    plug.offline = False
    await step(harness, plug, d, 30)
    await harness.ctx.background.tick()
    plug.offline = True
    for _ in range(3):
        await step(harness, plug, d, 30)
    harness.clock.advance(10 * 60)
    await harness.ctx.background.tick()
    await harness.ctx.notifier.join()
    assert len(harness.ntfy) == 1
    types = [r[0] for r in await harness.ctx.db.fetchall("SELECT type FROM events WHERE type = 'rule_triggered'")]
    assert types == ["rule_triggered"]


async def test_rule_validation(harness, plug):
    dev = await add_plug(harness, plug)
    r = await harness.client.post("/api/v1/rules", json={"device_id": dev["id"], "type": "finished", "power_above_w": 10})
    assert r.json()["error"]["code"] == "missing_rule_fields"
    r = await harness.client.post("/api/v1/rules", json={
        "device_id": dev["id"], "type": "finished", "power_above_w": 10, "power_below_w": 20, "duration_minutes": 1})
    assert r.json()["error"]["code"] == "invalid_rule"
    r = await harness.client.post("/api/v1/rules", json={
        "device_id": dev["id"], "type": "offline", "duration_minutes": 1, "switch_off": True})
    assert r.json()["error"]["code"] == "invalid_rule"
    r = await harness.client.post("/api/v1/rules", json={"device_id": 999, "type": "offline", "duration_minutes": 1})
    assert r.json()["error"]["code"] == "unknown_device"


async def test_rule_patch_resets_progress(harness, plug):
    dev = await add_plug(harness, plug)
    rule = await make_rule(harness, device_id=dev["id"], type="threshold", power_above_w=50, duration_minutes=10)
    await step(harness, plug, dev["id"], 30, power=100, relay=True)
    assert (await harness.client.get(f"/api/v1/rules/{rule['id']}")).json()["status"] == "above"
    r = await harness.client.patch(f"/api/v1/rules/{rule['id']}", json={"power_above_w": 80})
    assert r.json()["status"] == "idle"
    assert r.json()["power_above_w"] == 80
    r = await harness.client.patch(f"/api/v1/rules/{rule['id']}", json={"enabled": False})
    assert r.json()["enabled"] is False
    assert len((await harness.client.get("/api/v1/rules", params={"device_id": dev["id"]})).json()) == 1


async def test_failed_notification_is_logged(harness, plug):
    dev = await add_plug(harness, plug, name="Pumpe")
    await make_rule(harness, device_id=dev["id"], type="threshold", power_above_w=10, duration_minutes=0)
    harness.ntfy_fail[0] = True
    await step(harness, plug, dev["id"], 30, relay=True)
    row = await harness.ctx.db.fetchone("SELECT message FROM events WHERE type = 'notification_failed'")
    assert row["message"] == "Benachrichtigung nicht zugestellt: Pumpe: hohe Leistung"


async def test_test_notification_endpoint(harness):
    r = await harness.client.post("/api/v1/system/test-notification")
    assert r.json() == {"ok": True}
    assert harness.ntfy[0]["body"]["title"] == "myStrom Testnachricht"
    harness.ntfy_fail[0] = True
    r = await harness.client.post("/api/v1/system/test-notification")
    assert r.status_code == 502
