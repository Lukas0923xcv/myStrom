# Plan

Status: implemented (phases 2 to 8). Deviations from this plan are noted where they happened. Checked against the official API docs (api.mystrom.ch, Postman collection, 15.12.2026) and the `python-mystrom` library used by Home Assistant. No real device tested yet.

## 1. Findings from the myStrom API docs

| Topic | Result |
|---|---|
| `GET /report` | `power` (W), `Ws` (average W since the previous `/report` call), `relay` (bool), `temperature` (°C), `boot_id` (hex string), `energy_since_boot` (Ws, divide by 3 600 000 for kWh), `time_since_boot` (s). Last four only on newer firmware. |
| Switching | `GET /relay?state=1` and `state=0` return an empty body. `GET /toggle` returns `{"relay": true}`. |
| Info | `GET /api/v1/info` returns `version`, `mac` (12 hex chars, no separators), `type` (number), `ssid`, `ip`, `static`, `signal`, ... Legacy firmware: `/info.json`, where `type` can be a string code (`WSW`, `WS2`, `WSE`, `LCS`). |
| Type codes | 101 Switch CH v1 (`WSW`), 106 Switch CH v2 (`WS2`), 107 Switch EU (`WSE`), 120 Switch Zero (`LCS`). Not implemented but reserved: 102 Bulb, 103/104/118 Buttons, 105 LED Strip, 110 PIR. |
| Discovery | UDP broadcast to port 7979, 8-byte packet: bytes 0–5 MAC, then type. The docs describe the last two bytes as the type number, `python-mystrom` reads byte 6 as type and byte 7 as status flags (child, registered, online, restarted). I parse byte 6 as type and ignore byte 7 until a real device shows otherwise. |
| Token | If set in the plug's web UI, every request needs `Token: <token>`. |
| CORS | Not irrelevant for us: if a request carries `Accept-Encoding`, the plug requires `Referer` or `Origin` starting with `http://<plug-ip>`. httpx sends `Accept-Encoding` by default, so the device client sends `Referer: http://<ip>/` on every request. The fake plug enforces the same rule so a regression shows up in tests. |
| Temperature | Also `GET /api/v1/temperature` (`measured`, `compensation`, `compensated`). Not needed, `/report` has the compensated value. |

Built-in plug features I won't use: `/timer`, `/power_cycle`, internet monitor. All timing lives in the server so the state is visible in one place.

## 2. Repo structure

```
/server
  pyproject.toml              deps pinned, Python >= 3.11
  config.example.toml
  openapi.json                exported, committed, checked by a test
  install.sh  update.sh  uninstall.sh
  systemd/mystrom-server.service
  src/mystrom_server/
    main.py                   app factory, lifespan starts/stops background tasks
    config.py                 TOML -> pydantic settings
    db/                       connection (aiosqlite, WAL), migrate.py, migrations/0001_init.sql, ...
    devices/                  base.py (driver protocol + registry), switch.py, discovery.py, energy.py
    services/                 poller.py, control.py, history.py, rollup.py, scheduler.py,
                              timers.py, rules.py, notify.py (ntfy), events.py, bus.py (SSE fan-out)
    api/                      auth.py, errors.py, routers per resource
  scripts/export_openapi.py
  tests/
    fakeplug.py               fake myStrom plug (plain asyncio HTTP), reboot and outage simulation
    test_*.py
/app                          Android, Gradle Kotlin DSL, version catalog
  app/src/main/java/ch/serverlukas/mystrom/
    data/ (api, repository, settings), ui/ (screens, components, theme), widget/, di/
/docs
  plan.md  install.md  cloudflare-tunnel.md  ntfy.md
README.md                     German
```

## 3. Server design decisions

Database access: aiosqlite with plain SQL, no ORM. The schema is small and the hot path (inserting samples, aggregate queries) is simpler and faster as hand-written SQL.

Migrations: own versioned runner instead of Alembic. Numbered files in `db/migrations/NNNN_name.sql`, current version in `PRAGMA user_version`, each file runs in one transaction. Alembic would pull in SQLAlchemy only for this. The runner runs on startup and from `update.sh`.

Timestamps: stored as UTC epoch seconds (INTEGER). All local-time logic uses `zoneinfo.ZoneInfo("Europe/Zurich")`; Debian ships tzdata, and the `tzdata` pip package is a fallback.

Device layer: a `DeviceDriver` protocol (`probe`, `read`, `set_relay`, `toggle`) and a registry keyed by type code. `SwitchDriver` serves 101/106/107/120. A bulb or PIR later means one new driver class plus a capability flag; the poller and API only see the protocol. All `/report` fields are treated as optional because CH v1 firmware omits several.

Energy total: per device the server keeps `energy_offset_wh`, `last_boot_id` and `last_energy_since_boot_ws`. On each sample:

- same `boot_id` and counter did not go down: `total = offset + counter`
- `boot_id` changed or counter went down: `offset += last counter`, then as above
- no counter in the firmware: integrate `power` with the trapezoid rule; gaps longer than 3 poll intervals are not integrated (the plug was offline, guessing would invent energy)

Device IP changes: the discovery listener runs permanently. If a known MAC announces from a new IP, the host is updated and an event is logged. That makes DHCP changes harmless.

## 4. Scheduling approach

Plain asyncio, no APScheduler. Reasons: APScheduler 3.x has no native asyncio store for our own tables and 4.x is still pre-release with a changing API; our jobs need persistence in our own tables anyway (timers must survive a restart, schedules need `next_run_at` for the app). Background tasks, all started in the FastAPI lifespan:

| Task | Interval | Job |
|---|---|---|
| poller | 30 s (config), one coroutine per device, started with jitter | read `/report`, update state, store sample, publish SSE, feed rule engine |
| clock | every 1 s check, wakes at the earliest due item | due schedules, due timers (incl. auto-off), offline rules |
| rollup | every 5 min | builds closed 5-minute and hourly buckets incrementally |
| maintenance | nightly 03:15 local | final rollup pass, deletes raw > 30 days and 5-min > 1 year, `PRAGMA optimize`, WAL checkpoint |
| discovery | continuous UDP listener | |

The rollup itself runs every 5 minutes instead of only nightly: otherwise the history charts for today would have to read raw samples for the current day and aggregates for older days through two code paths. The nightly job still does the deletion and a catch-up pass, which matches the retention rules you set.

DST: a schedule stores local wall time `HH:MM` and a weekday bitmask. The next run is computed in Europe/Zurich and stored as UTC. A time that does not exist (spring forward, 02:30 on 29.03.2026) runs at 03:00. A time that exists twice (autumn, 02:30 on 25.10.2026) runs once, at the first occurrence. Day/week/month/year boundaries are local midnights converted to UTC, so a DST day has 23 or 25 hourly buckets. Weeks start on Monday.

Missed runs: if the server was down when a schedule was due, it is not executed afterwards (switching a heater on 6 hours late is worse than not at all). Timers that became due while the server was down run on startup if they are less than 10 minutes late, otherwise they are marked `missed` and logged.

## 5. Database schema (migration 0001)

```sql
devices(
  id INTEGER PK, mac TEXT UNIQUE NOT NULL, host TEXT NOT NULL, port INTEGER DEFAULT 80,
  name TEXT NOT NULL, type_code INTEGER, firmware TEXT,
  icon TEXT, category TEXT, token TEXT,           -- token never leaves the server
  auto_off_minutes INTEGER,                       -- NULL = off
  sort_order INTEGER DEFAULT 0, created_at INTEGER, updated_at INTEGER)

device_state(                                     -- 1:1, rewritten on every poll
  device_id PK FK, online INTEGER, relay INTEGER, power_w REAL, temperature_c REAL,
  energy_total_wh REAL, energy_offset_wh REAL, last_boot_id TEXT,
  last_energy_since_boot_ws REAL, has_energy_counter INTEGER,
  consecutive_failures INTEGER, last_seen_at INTEGER, relay_on_since INTEGER)

samples(device_id, ts, power_w, relay, temperature_c, energy_total_wh,
        PRIMARY KEY(device_id, ts)) WITHOUT ROWID          -- 30 days
agg_5m(device_id, bucket_start, power_avg, power_min, power_max,
       energy_wh, temperature_avg, on_seconds, sample_count,
       PRIMARY KEY(device_id, bucket_start)) WITHOUT ROWID  -- 1 year
agg_1h(same columns)                                         -- forever

groups(id PK, name, icon, sort_order)
group_members(group_id FK, device_id FK, position, PK(group_id, device_id))
scenes(id PK, name, icon, sort_order)
scene_actions(scene_id FK, device_id FK, relay INTEGER, PK(scene_id, device_id))

schedules(id PK, name, target_type TEXT CHECK IN ('device','group','scene'),
          target_id INTEGER, action TEXT CHECK IN ('on','off','toggle','activate'),
          time_local TEXT, weekdays INTEGER,   -- bit 0 = Monday
          enabled INTEGER, next_run_at INTEGER, last_run_at INTEGER, created_at INTEGER)

timers(id PK, kind TEXT CHECK IN ('oneshot','auto_off'), target_type, target_id,
       action, due_at INTEGER, status TEXT CHECK IN ('pending','done','cancelled','missed','failed'),
       created_at INTEGER, source TEXT)

rules(id PK, device_id FK, type TEXT CHECK IN ('finished','threshold','temperature','offline'),
      name, enabled, params TEXT,            -- JSON, validated per type by pydantic
      notify INTEGER, switch_off INTEGER, priority INTEGER (1-5),
      cooldown_minutes INTEGER, last_triggered_at INTEGER,
      runtime TEXT)                          -- JSON state machine, survives restart

events(id INTEGER PK AUTOINCREMENT, ts, device_id NULL, type, source, message, data TEXT)
  INDEX(ts), INDEX(device_id, id), INDEX(type, id)

meta(key PK, value)                          -- e.g. last rollup position
```

Deleting a device cascades to its samples, aggregates, state, rules, group memberships, scene actions and pending timers; schedules that target it are deleted, events keep their rows with `device_id` set to NULL and the name in `data`.

## 6. Rules

Evaluated on every poll result (offline rule on the clock tick). Each rule has a small state machine stored in `runtime`.

- Finished: `idle` → `running` when power > A → `ending` when power < B, back to `running` if it rises above B → fires when below B for C minutes → `idle`.
- Threshold: fires when power > X continuously for Y minutes; actions notify and/or switch off.
- Temperature: fires when temperature > X on two consecutive samples (one bad reading must not cut power); switches off and notifies.
- Offline: fires when the device has been offline for X minutes.
- Cooldown: after firing, the rule cannot fire again for `cooldown_minutes`.

Every firing writes an event (`rule_triggered`) and, if it switches, a switch event with source `rule`.

## 7. Notifications (ntfy)

Published as JSON to the server base URL (`{"topic", "title", "message", "priority", "tags"}`) instead of header style, because headers must be Latin-1 and the German titles contain umlauts. Optional access token as `Authorization: Bearer`. Failures are logged as events and retried twice with backoff; they never block the poller. Example texts: «Waschmaschine fertig», «Gerät offline: Boiler seit 10 Minuten nicht erreichbar».

## 8. Auth and security

- API key generated by `install.sh` (32 random bytes, URL-safe), printed once. The config stores only its SHA-256 hash; the check hashes the presented key and compares with `hmac.compare_digest`.
- Failed auth: per client IP, 10 failures within 10 minutes → 429 for 15 minutes, in memory.
- `CF-Connecting-IP` is trusted only when the TCP peer is in `trusted_proxies` (default `127.0.0.1`, `::1`; add the cloudflared host if it runs in another LXC). Otherwise anyone on the LAN could send a fake header and dodge the rate limit.
- `/healthz` is the only open endpoint. OpenAPI UI (`/docs`) is off by default.
- Plug tokens are write-only in the API: responses contain `has_token: true/false`.

## 9. API endpoints (`/api/v1`, JSON)

Error format everywhere: `{"error": {"code": "device_offline", "message": "...", "details": {...}}}`. Status codes: 400 invalid input, 401 missing/wrong key, 404 unknown id, 409 conflict (e.g. MAC already added), 422 validation, 429 rate limit, 502 plug answered with an error, 504 plug unreachable.

| Method | Path | Purpose |
|---|---|---|
| GET | `/healthz` | no auth, DB check |
| GET | `/system` | version, server time, timezone, poll interval, ntfy configured |
| POST | `/system/test-notification` | sends a test message via ntfy |
| GET | `/discovery` | plugs seen via UDP in the last 10 min, marked if already added |
| GET | `/devices` | list with current state |
| POST | `/devices` | add by host (+ optional token, name); probes `/api/v1/info` first |
| GET / PATCH / DELETE | `/devices/{id}` | details; rename, icon, category, token, host, auto-off |
| POST | `/devices/{id}/on`, `/off`, `/toggle` | returns new state |
| GET | `/devices/{id}/history?range=day\|week\|month\|year&date=YYYY-MM-DD&resolution=auto\|raw\|5m\|1h\|1d\|1mo` | power and energy series plus totals |
| GET | `/devices/{id}/totals` | kWh today, this week, month, year |
| GET | `/stream?device_id=` | SSE: `device_state` (full device object, sent after every poll and switch) and `event` (event log entry); snapshot of all devices on connect; keepalive comment every 15 s |
| GET / POST | `/groups` | |
| GET / PUT / DELETE | `/groups/{id}` | members as ordered list |
| POST | `/groups/{id}/on`, `/off` | |
| GET / POST | `/scenes`, GET / PUT / DELETE `/scenes/{id}` | |
| POST | `/scenes/{id}/activate` | |
| GET / POST | `/schedules` | filter `device_id`, `group_id` |
| GET / PATCH / DELETE | `/schedules/{id}` | PATCH also for enable/disable |
| GET / POST | `/timers` | POST `{target_type, target_id, action, minutes}` |
| DELETE | `/timers/{id}` | cancel |
| GET / POST | `/rules` | filter `device_id` |
| GET / PATCH / DELETE | `/rules/{id}` | |
| GET | `/events?before_id=&limit=&device_id=&type=&source=` | keyset pagination, newest first, returns `next_before_id` |

`resolution=auto` picks raw for day, 5m for week, 1h for month, 1d for year. Allowed per range: day raw/5m/1h, week 5m/1h/1d, month 1h/1d, year 1d/1mo. History responses carry local timestamps with offset (ISO 8601) so the app does not need its own DST logic.

Group/scene switching runs per plug concurrently; the response lists per-plug results, so one offline plug does not fail the whole call (HTTP 207 is avoided, it is 200 with per-item `ok`).

## 10. App

- Kotlin 2.4.21 (Hilt 2.61 cannot read Kotlin 2.5 metadata yet), Compose, Material 3, single activity, Navigation Compose, MVVM, Hilt, minSdk 29, target SDK 37, compile SDK 37.2.
- API layer: generated from `server/openapi.json` with the openapi-generator Gradle plugin (`kotlin`, `jvm-retrofit2`, `kotlinx_serialization`) into `build/generated`. The spec is designed for the generator: no `oneOf` (rule params are a flat object with type-specific optional fields).
- SSE via OkHttp `okhttp-sse`, reconnect with backoff, only while a screen is visible.
- API key: AES-GCM key in the Android Keystore, ciphertext in DataStore. (`EncryptedSharedPreferences` is deprecated.)
- Charts: Vico 2.
- Widgets: Glance, state in Glance DataStore, toggle via `ActionCallback` that calls the server and updates the widget; WorkManager refresh every 15 min, plus refresh when the app is in the foreground.
- All strings in `res/values/strings.xml`, German with Swiss spelling.

## 11. Testing

- pytest + pytest-asyncio, httpx `AsyncClient` against the app, the fake plug on localhost ports.
- Fake plug: configurable firmware profile (CH v1 without energy counter, CH v2/EU/Zero with), token, CORS rule, simulated reboot (new `boot_id`, counter back to 0), simulated outage, controllable power curve.
- Clock injected everywhere (no `time.time()` in services), so schedule, timer, rule and DST tests run without sleeping.
- `install.sh` tested in Debian 12 and 13 containers with systemd (Docker Hub was rate-limited, so the images were built from Microsoft's devcontainer Debian bases).
- App: JVM tests for JSON decoding, request encoding, error mapping and widget state, plus a contract test against a running server. No emulator: this build machine has no KVM.

## 12. Open items (not blocking)

- Plug IPs: not given. Default is discovery plus add-by-IP. Note: UDP broadcast only reaches the LXC if it is on the same L2 segment as the plugs.
- Subdomain: not given. Docs use `mystrom.server-lukas.com` as a placeholder to replace.
