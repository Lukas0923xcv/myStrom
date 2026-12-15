"""Features added in 0.2. Old clients must keep working: every field is optional."""

import json
from datetime import date, datetime
from zoneinfo import ZoneInfo

import pytest

from mystrom_server.db import Database
from mystrom_server.db.migrate import migrate
from mystrom_server.services.schedules import next_sun_run, weekdays_to_mask
from mystrom_server.sun import sun_event

from .conftest import add_plug
from .test_rules import make_rule, step

TZ = ZoneInfo("Europe/Zurich")
ZRH = (47.3769, 8.5417)


def local(ts):
    return datetime.fromtimestamp(ts, TZ)


def test_sun_times_for_zurich():
    # Reference values from published tables, within a few minutes.
    rise = sun_event(date(2026, 6, 21), *ZRH, rising=True).astimezone(TZ)
    sets = sun_event(date(2026, 6, 21), *ZRH, rising=False).astimezone(TZ)
    assert abs((rise.hour * 60 + rise.minute) - (5 * 60 + 28)) <= 4
    assert abs((sets.hour * 60 + sets.minute) - (21 * 60 + 26)) <= 4
    winter = sun_event(date(2026, 12, 21), *ZRH, rising=False).astimezone(TZ)
    assert abs((winter.hour * 60 + winter.minute) - (16 * 60 + 37)) <= 4
    assert sun_event(date(2026, 6, 21), 78.2, 15.6, rising=True) is None  # Svalbard: midnight sun


def test_next_sun_run_with_offset_and_weekdays():
    after = datetime(2026, 12, 15, 12, 0, tzinfo=TZ).timestamp()  # Tuesday noon
    every_day = weekdays_to_mask([1, 2, 3, 4, 5, 6, 7])
    t = next_sun_run(after, "sunset", -30, every_day, TZ, *ZRH)
    assert local(t).date() == date(2026, 12, 15)
    base = sun_event(date(2026, 12, 15), *ZRH, rising=False).timestamp()
    assert t == int(base) - 30 * 60
    saturday = weekdays_to_mask([6])
    assert local(next_sun_run(after, "sunrise", 0, saturday, TZ, *ZRH)).date() == date(2026, 12, 19)


async def test_system_lists_features(harness):
    body = (await harness.client.get("/api/v1/system")).json()
    assert body["version"] == "0.2.0"
    assert {"totals_all", "sun_schedules", "standby_rule", "offline_recovery"} <= set(body["features"])


async def test_totals_for_all_devices(harness, plug):
    dev = await add_plug(harness, plug)
    r = await harness.client.get("/api/v1/totals")
    assert r.status_code == 200
    assert [t["device_id"] for t in r.json()] == [dev["id"]]


async def test_sun_schedule_runs_and_old_style_request_still_works(harness, plug):
    harness.clock.t = datetime(2026, 12, 15, 12, 0, tzinfo=TZ).timestamp()
    dev = await add_plug(harness, plug)
    # A 0.1 app sends no trigger: plain time schedule as before.
    r = await harness.client.post("/api/v1/schedules", json={
        "target_type": "device", "target_id": dev["id"], "action": "off", "time": "23:00", "weekdays": [2],
    })
    assert r.json()["trigger"] == "time"
    assert r.json()["next_run_at"] == "2026-12-15T23:00:00+01:00"

    r = await harness.client.post("/api/v1/schedules", json={
        "target_type": "device", "target_id": dev["id"], "action": "on", "time": "00:00", "weekdays": [1, 2, 3, 4, 5, 6, 7],
        "trigger": "sunset", "offset_minutes": 15,
    })
    assert r.status_code == 201, r.text
    s = r.json()
    assert (s["trigger"], s["offset_minutes"]) == ("sunset", 15)
    due = datetime.fromisoformat(s["next_run_at"])
    assert 16 <= due.hour <= 17
    # Old clients see the next run time in `time`.
    assert s["time"] == due.strftime("%H:%M")

    harness.clock.t = due.timestamp() + 1
    await harness.ctx.background.tick()
    assert plug.relay is True

    r = await harness.client.patch(f"/api/v1/schedules/{s['id']}", json={"offset_minutes": -10})
    assert r.json()["offset_minutes"] == -10
    assert r.json()["trigger"] == "sunset"


async def test_standby_rule_switches_off(harness, plug):
    dev = await add_plug(harness, plug, name="Fernseher")
    await make_rule(harness, device_id=dev["id"], type="standby", power_below_w=5,
                    duration_minutes=10, switch_off=True, notify=False)
    d = dev["id"]
    await step(harness, plug, d, 30, power=120, relay=True)   # watching TV
    await step(harness, plug, d, 60, power=1.5)               # standby
    await step(harness, plug, d, 9 * 60, power=1.5)
    assert plug.relay is True
    await step(harness, plug, d, 60, power=1.5)
    assert plug.relay is False
    assert harness.ntfy == []


async def test_offline_rule_recovery_notice(harness, plug):
    dev = await add_plug(harness, plug, name="Kühlschrank")
    rule = await make_rule(harness, device_id=dev["id"], type="offline", duration_minutes=5, notify_recovery=True)
    assert rule["notify_recovery"] is True
    d = dev["id"]
    plug.offline = True
    for _ in range(3):
        await step(harness, plug, d, 30)
    harness.clock.advance(5 * 60)
    await harness.ctx.background.tick()
    plug.offline = False
    await step(harness, plug, d, 30)
    await harness.ctx.background.tick()
    await harness.ctx.notifier.join()
    titles = [m["body"]["title"] for m in harness.ntfy]
    assert titles == ["Kühlschrank: offline", "Kühlschrank: wieder online"]


async def test_recovery_needs_opt_in(harness, plug):
    dev = await add_plug(harness, plug, name="Router")
    rule = await make_rule(harness, device_id=dev["id"], type="offline", duration_minutes=1)
    assert rule["notify_recovery"] is False
    plug.offline = True
    for _ in range(3):
        await step(harness, plug, dev["id"], 30)
    harness.clock.advance(120)
    await harness.ctx.background.tick()
    plug.offline = False
    await step(harness, plug, dev["id"], 30)
    await harness.ctx.background.tick()
    await harness.ctx.notifier.join()
    assert [m["body"]["title"] for m in harness.ntfy] == ["Router: offline"]


async def test_migration_keeps_existing_rules_and_schedules(tmp_path):
    """Simulates the update of a 0.1 installation."""
    from mystrom_server.db import migrate as m

    db = Database(tmp_path / "old.db")
    await db.open()
    try:
        first = m.available_migrations()[0]
        async with db.exclusive() as conn:
            await conn.executescript(f"BEGIN;\n{first.sql}\nPRAGMA user_version = 1;\nCOMMIT;")
            await conn.executescript(
                "INSERT INTO devices (id, mac, host, name, created_at, updated_at) VALUES (1, 'AA', 'h', 'D', 0, 0);"
                "INSERT INTO rules (device_id, type, params, created_at) VALUES (1, 'finished', '{\"power_above_w\": 20}', 0);"
                "INSERT INTO schedules (target_type, target_id, action, time_local, weekdays, created_at) "
                "VALUES ('device', 1, 'on', '07:00', 127, 0);"
            )
        assert await migrate(db) == ["0002_sun_schedules_standby_rule.sql"]
        rule = await db.fetchone("SELECT type, params FROM rules")
        assert (rule["type"], json.loads(rule["params"])) == ("finished", {"power_above_w": 20})
        sched = await db.fetchone("SELECT trigger, offset_minutes, time_local FROM schedules")
        assert tuple(sched) == ("time", 0, "07:00")
        await db.execute(
            "INSERT INTO rules (device_id, type, params, created_at) VALUES (1, 'standby', '{}', 0)"
        )
        fk = await db.fetchall("PRAGMA foreign_key_check")
        assert fk == []
    finally:
        await db.close()


async def test_weekly_report(harness, plug):
    from .test_history import fill

    dev = await add_plug(harness, plug, name="Boiler")
    now = int(harness.clock.now())
    # 50 W for two weeks: both weeks about 8.4 kWh.
    await fill(harness, dev["id"], now - 14 * 86400, now, power_w=50.0, step=300)
    await harness.ctx.rollup.run()
    harness.ctx.report.cfg.price_rp_per_kwh = 30
    title, message = await harness.ctx.report.build()
    assert title == "Verbrauch der letzten 7 Tage"
    lines = message.split("\n")
    assert lines[0].startswith("Total 8.") and "CHF 2." in lines[0]
    assert lines[1] == "+0 % gegenüber der Woche davor"
    assert lines[2].startswith("Boiler: 8.")
    assert await harness.ctx.report.send()
    assert harness.ntfy[-1]["body"]["title"] == "Verbrauch der letzten 7 Tage"


def test_backup_cli(tmp_path):
    import sqlite3
    import subprocess
    import sys

    db = tmp_path / "live.db"
    con = sqlite3.connect(db)
    con.execute("PRAGMA journal_mode=WAL")
    con.execute("CREATE TABLE t (x)")
    con.execute("INSERT INTO t VALUES (42)")
    con.commit()
    cfg = tmp_path / "c.toml"
    cfg.write_text(f'[database]\npath = "{db}"\n')
    target = tmp_path / "copy.db"
    subprocess.run([sys.executable, "-m", "mystrom_server.cli", "--config", str(cfg), "backup", str(target)], check=True)
    assert sqlite3.connect(target).execute("SELECT x FROM t").fetchone() == (42,)
    con.close()
