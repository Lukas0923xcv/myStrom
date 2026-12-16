# How the myStrom homelab system works

This document explains the whole system: what each part does, how data flows between them, and why things are built the way they are. For step-by-step setup, see [install.md](install.md), [cloudflare-tunnel.md](cloudflare-tunnel.md) and [ntfy.md](ntfy.md). The German [README](../README.md) is the short version.

State described here: server 0.2.0, app 1.1.0.

## What it is

The project replaces the myStrom cloud and app with your own setup. It has two parts:

- **The server** runs in a Debian container on Proxmox. It is the only thing that talks to the plugs. It reads every plug every 30 seconds, stores the measurements, switches plugs on request, runs schedules, timers and rules, and sends notifications.
- **The Android app** talks only to the server, never to a plug. It shows live power, history and consumption, lets you switch plugs, and manages schedules, timers, rules, groups and scenes. Two home screen widgets and a Quick Settings tile come with it.

Nothing depends on a myStrom account or the internet, except remote access (Cloudflare Tunnel) and push notifications (your ntfy server).

## The big picture

```
                         internet                              your home network
                            │
  Phone (app, widgets,      │      ┌──────────────┐    HTTP :8080    ┌────────────────────┐
  Quick Settings tile) ─────┼────► │  Cloudflare  │ ───────────────► │  myStrom server    │
     HTTPS + API key        │      │  Tunnel      │  (cloudflared)   │  Debian LXC        │
                            │      └──────────────┘                  │  FastAPI + SQLite  │
                            │                                        └─────────┬──────────┘
  ntfy app on the phone ◄───┼──── your ntfy server ◄──── notifications ───────┤
                            │                                                  │ HTTP :80 every 30 s
                            │                                        ┌─────────▼──────────┐
                            │                                        │  myStrom plugs     │
                            │                                        │  (CH v1/v2, EU,    │
                            │                                        │   Zero)            │
                            │                                        └────────────────────┘
```

At home and away, the app uses the same `https://` tunnel address, so there is nothing to switch. A plain `http://` LAN address also works, but only inside the home network (see [Security](#security)).

## The plugs

myStrom WiFi Switches have a small built-in web server with a documented local REST API (api.mystrom.ch). The server uses four endpoints:

| Request | Used for |
|---|---|
| `GET /report` | Current state: `power` (W), `relay` (on/off), `temperature` (°C), and on newer firmware `energy_since_boot` (Ws), `boot_id`, `time_since_boot` |
| `GET /relay?state=1` / `state=0` | Switch on / off |
| `GET /toggle` | Toggle, answers with the new relay state |
| `GET /api/v1/info` (old firmware: `/info.json`) | MAC address, device type, firmware version |

Details that matter:

- **Token:** if a token is set in a plug's own web interface, every request needs the header `Token: <token>`. The server stores the token in its database and never returns it through its API; the app only sees `has_token: true/false`.
- **CORS protection:** newer firmware rejects requests that carry `Accept-Encoding` unless `Referer` or `Origin` points at the plug itself. The HTTP library sends `Accept-Encoding` automatically, so the server always adds `Referer: http://<plug-ip>/`.
- **Device types:** 101 Switch CH v1, 106 CH v2, 107 EU, 120 Zero. Old firmware reports string codes (`WSW`, `WS2`, `WSE`, `LCS`), which are mapped to the same numbers. The device layer is built so bulbs, buttons or motion sensors could get their own driver later; adding such a device today is refused as "unsupported".
- **Discovery:** plugs announce themselves with an 8-byte UDP broadcast on port 7979 (MAC address and type). Broadcasts do not cross VLANs, so automatic discovery only works if the server sits in the same network segment as the plugs. Adding by IP address always works.
- **Concurrency:** the plugs' web servers are small and get confused by overlapping requests. The server keeps one lock per plug, so a poll and a switch command never hit the same plug at the same time.

## The server

### Process layout

The server is one Python process (FastAPI, run by uvicorn, managed by systemd as `mystrom-server`). Next to the web API, it runs a few background loops with plain asyncio:

| Loop | Interval | Job |
|---|---|---|
| Poller | 30 s per plug (configurable), start times spread out | Read `/report`, store the sample, update state, push to the app, feed the rules |
| Clock tick | 1 s | Run due schedules and timers, check offline rules |
| Rollup | 5 min | Turn raw samples into 5-minute and hourly aggregates |
| Maintenance | nightly 03:15 (local) | Final rollup, delete old data, tidy the database file |
| Discovery listener | continuous | Receive UDP announcements |
| Weekly report | optional, e.g. Sunday 19:00 | Send a consumption summary through ntfy |

Why no scheduler library: timers must survive restarts and schedules need a stored "next run" for the app, so both live in the database anyway. A one-second loop that reads them is simpler and easy to test with a fake clock.

### Data storage

Everything lives in one SQLite file, `/var/lib/mystrom-server/mystrom.db`, in WAL mode (reads do not block the writer). The main tables:

| Table | Content |
|---|---|
| `devices`, `device_state` | Configured plugs (name, address, token, icon, auto-off) and their latest state (on/off, watts, temperature, online, energy counters) |
| `samples` | Every poll: time, power, relay, temperature, running energy total. Kept 30 days. |
| `agg_5m`, `agg_1h` | 5-minute aggregates (kept 1 year) and hourly aggregates (kept forever): average/min/max power, energy, on-time, temperature |
| `groups`, `group_members`, `scenes`, `scene_actions` | Groups and scenes |
| `schedules`, `timers`, `rules` | Automation, including each rule's internal state |
| `events` | Event log |
| `meta` | Bookkeeping, e.g. how far the rollup has progressed |

Schema changes go through numbered migration files (`server/src/mystrom_server/db/migrations/`). The applied version is stored in the database file itself (`PRAGMA user_version`). The server and `update.sh` apply missing migrations automatically, each in one transaction, so a failed migration changes nothing.

All timestamps are stored in UTC. Everything shown to people uses Europe/Zurich, including the start and end of days, weeks and months.

### Energy: a total that survives reboots

Newer plugs count energy since their last start (`energy_since_boot`). That counter starts again from zero after every power cut or reboot. The server turns it into one continuous total per device:

```
total = offset + counter
```

When `boot_id` changes, or the counter goes down, the plug has restarted. The server then sets the offset to the previous total, so consumption continues from where it was. Energy used between the last poll and the restart is lost; there is no way to read it afterwards.

Two more cases:

- **When a plug is added**, energy it counted before (possibly months) is not credited; the total starts at zero.
- **Old CH v1 plugs** have no counter. For them the server integrates the measured power over time (average of two readings times the time between them). Gaps longer than three poll intervals, i.e. when the plug was offline, are skipped instead of guessed.

### History and totals

Raw samples are too many for long ranges, so a rollup job condenses them every 5 minutes into 5-minute buckets, and those into hourly buckets. Energy per bucket is the increase of the running total from the end of the previous bucket to the end of this one, so no energy falls between two buckets.

A history request names a period (day, week, month or year, in local time) and a resolution:

| Period | Default resolution | Also possible |
|---|---|---|
| Day | raw (5-minute data for days older than 30 days) | 5 min, 1 h |
| Week | 5 min | 1 h, 1 day |
| Month | 1 h | 1 day |
| Year | 1 day | 1 month |

The newest few minutes are not rolled up yet; the server computes them from raw samples on the fly, so "today" is always complete. Days on which the clocks change have 23 or 25 hourly buckets.

"kWh today / this week / this month / this year" (shown on the device screen, the overview and the consumption screen) is computed the same way.

### Switching and live updates

A switch command from the app (or a schedule, timer or rule) goes through one path:

1. Take the plug's lock and read the device record fresh.
2. Send `/relay` or `/toggle` to the plug.
3. Read `/report` right away, so the answer carries the new state and power.
4. Store the new state and log a "switched" event with its source (app, schedule, timer, rule).
5. Release the lock, then notify everything that reacts to changes (auto-off, rules, live stream).

Step 5 happens outside the lock on purpose: a rule may switch the same plug again, and would otherwise wait for itself.

The app does not poll the server. It opens one long-lived connection (`GET /api/v1/stream`, Server-Sent Events). The server first sends the full state of every device, then a message after every poll and every switch (`device_state`) and for every new log entry (`event`). Every 15 seconds without news it sends a short keepalive, because Cloudflare closes idle connections after 100 seconds. An event is only sent after it is safely stored.

Pressing the button on the plug itself is noticed at the next poll and logged with the source "Taste am Gerät".

### Online and offline

After 3 failed polls in a row (90 seconds with default settings) a plug counts as offline: the app shows a badge, the power value is cleared so no stale watts look live, and an "offline" event is logged. The first successful poll brings it back online.

If a plug gets a new IP address (DHCP), the server notices its UDP announcement from the new address. Because anyone in the network could send such a packet, the server first asks the device at the new address for its MAC and checks the token. It only follows the move if the answer matches.

### Groups and scenes

- A **group** is a named list of plugs that you switch on or off together.
- A **scene** sets each listed plug to a fixed state (on or off), and leaves out plugs you did not include.

Both switch all plugs at the same time. The answer lists the result per plug, so one unreachable plug does not fail the whole action; the app shows "3 von 4 Geräten geschaltet".

### Schedules

A schedule switches a device or group, or activates a scene, on chosen weekdays.

- **At a time:** stored as local time ("06:30"). The next run is computed in Swiss time. Spring forward: a time between 02:00 and 03:00 that does not exist runs at 03:00. Autumn: a time that happens twice runs once, at the first occurrence.
- **At sunrise or sunset (server 0.2):** with an offset in minutes, e.g. 30 minutes before sunset. Times come from a standard astronomical formula for the location in the server config (default Zurich), accurate to a few minutes.
- **Missed runs:** if the server was down when a schedule was due and is more than 2 minutes late, that run is skipped and logged as "verpasst". Switching a heater on hours late is worse than not at all.

### Timers and auto-off

- **One-shot timers:** "switch off in 30 minutes", for a device or a group. If the server was down, a timer that is at most 10 minutes late still runs; later ones are logged as missed. A cancelled timer never runs, even if it is cancelled at the exact moment another timer is being executed.
- **Auto-off per device:** "always switch off X minutes after it was switched on". Whenever a plug turns on, from any source including its own button, the server creates an auto-off timer; when it turns off, the timer is removed.

### Rules and notifications

Rules watch one device and react with a notification, by switching the plug off, or both. Each rule keeps a small state in the database, so a restart in the middle of a washing cycle does not lose track.

| Rule | Fires when | Typical use |
|---|---|---|
| Fertig-Meldung | power was above A, then stays below B for C minutes | Washing machine done |
| Schwellwert | power above X for Y minutes | Forgotten space heater |
| Temperatur | plug temperature above X on two readings in a row | Overheating protection, switches off |
| Offline | plug unreachable for X minutes; optionally "wieder online" afterwards (0.2) | Fridge, router, freezer |
| Standby-Aus (0.2) | switched on but below X W for Y minutes | TV left in standby |

After firing, a rule stays quiet for its cooldown (default 30 minutes), so a flapping value does not flood your phone. "Wieder online" is only sent after an offline notice that actually went out.

Notifications go to your own ntfy server (URL, topic, optional token in the config), with German texts and a priority from 1 (silent) to 5 (urgent). They are sent in the background with two retries, so a slow ntfy server never delays polling. If sending fails, the event log says so. The app itself has no push function; the ntfy app on your phone shows the messages.

Optionally the server sends a weekly report: consumption of the last 7 days per device, the total, the change against the week before and, with a price set, the cost.

### Event log

Every switch (with its source), every rule firing, offline/online change, added or removed device, missed schedule or timer and failed notification is stored. The app shows the log newest first, filterable by device and type, and loads older entries while you scroll.

### The API

All endpoints are under `/api/v1` and use JSON. The OpenAPI description is generated from the server code and committed as `server/openapi.json`; the app's network code is generated from that file on every build, so app and server cannot drift apart unnoticed.

| Area | Endpoints |
|---|---|
| Status | `GET /healthz` (no key), `GET /system`, `POST /system/test-notification`, `GET /discovery` |
| Devices | `GET/POST /devices`, `GET/PATCH/DELETE /devices/{id}`, `POST /devices/{id}/on`, `/off`, `/toggle` |
| History | `GET /devices/{id}/history`, `GET /devices/{id}/totals`, `GET /totals` (0.2) |
| Groups and scenes | `GET/POST /groups`, `GET/PUT/DELETE /groups/{id}`, `POST /groups/{id}/on`, `/off`; same for `/scenes` with `/activate` |
| Automation | `/schedules`, `/timers`, `/rules` with the usual create, read, change, delete |
| Log and live | `GET /events`, `GET /stream` |

Errors always look the same: `{"error": {"code": "device_unreachable", "message": "...", "details": {...}}}`. The `code` is stable; the app turns it into a German message. Important codes: `unauthorized` (401), `too_many_failed_attempts` (429), `device_unreachable` (504, plug offline), `device_auth_failed` (502, plug token wrong), `validation_error` (422).

### Server versions and compatibility

`GET /system` returns the version and a list of optional features (since 0.2: `totals_all`, `sun_schedules`, `standby_rule`, `offline_recovery`). The app checks that list and only offers what the connected server supports. All new fields are optional, so:

- a new app works with an old server (it simply hides the new options),
- an old app works with a new server (it ignores fields it does not know; a sunset schedule appears to it as a normal time, the next run).

Both directions are covered by automated tests.

## The app

### Structure

The app is written in Kotlin with Jetpack Compose and Material 3, one activity, ViewModels per screen, Hilt for wiring. Layers:

- **Network:** Retrofit with a client generated from `openapi.json`. One adjustment: fields you do not change are left out of update requests, so renaming a device cannot accidentally clear its token or icon.
- **Repository:** one central place that holds the current devices, groups, scenes and totals. Screens, widgets and the tile all read from it, so they always agree.
- **Live updates:** one SSE connection while the app is visible (it is closed when the app goes to the background, so a phone in a pocket keeps no connection open). It reconnects with increasing pauses after errors, and waits a minute after a wrong key so it does not trigger the server's lockout.
- **Settings:** stored with DataStore on the phone. The API key is encrypted with an AES key that lives in the Android Keystore and never leaves the phone; only the encrypted form is stored. Backups of app data are switched off, because the encrypted key would be useless on another phone anyway.
- **Offline cache:** the last known device list is kept in app storage (written at most once a minute), so without a connection the overview still shows the last state with a warning.

### Screens

| Screen | What it shows |
|---|---|
| Einrichtung | First start: server address and API key, connection test |
| Übersicht | One card per plug (name, icon, watts, consumption today, switch, offline badge), quick buttons for groups and scenes, household total |
| Verbrauch | Consumption per device for today, week, month or year, sorted, with share and cost |
| Gerät | Live power of the last 15 minutes, temperature, kWh today and this month, history chart (day as a power curve, week/month/year as energy bars), CSV export, timers with "Ausschalten in …", schedules and rules of this device |
| Gruppen | Groups and scenes: create, edit, switch |
| Zeitpläne | Running timers and schedules, editor with time or sunrise/sunset, weekdays, on/off |
| Regeln | Rules per device, editor with a plain-German explanation for every field |
| Ereignisse | Event log with filters |
| Einstellungen | Server address and key, Quick Settings tile device, electricity price, ntfy info and test message, disconnect |

Lists reload whenever a screen becomes visible again, for example after saving in an editor. Pull down to reload by hand.

Costs are calculated in the app from the electricity price you enter in Rappen per kWh. The price stays on the phone.

### Widgets and the Quick Settings tile

- **Small widget:** one plug. Tap anywhere to switch it; shows the name, watts, on/off and the time of the values.
- **Larger widget:** several plugs or a whole group, each with a switch and watts; for a group also "Ein" and "Aus" for all.
- **Quick Settings tile:** switches the device chosen in the settings. On a locked phone, Android asks you to unlock first.

A tap goes to the server immediately; the widget shows the expected new state right away and corrects it when the server answers. A tap switches to the opposite of what the widget shows, so an old value on the widget never makes a tap do the reverse. A second tap while the first is still under way is ignored.

The app draws widgets itself instead of leaving it to Glance's background job, which Android may postpone for minutes while the app is closed. In the background, Android allows a widget refresh at most every 15 minutes; after an app update or a reboot the widgets refresh once on their own, and while the app is open they follow the live updates.

### Signing and updates

Android only installs an update over an app signed with the same key, and only then keeps its data (server address, encrypted API key). Builds are signed with the key in `app/signing/mystrom-signing.keystore`, described by `app/keystore.properties`. Both are excluded from git because the repository is public. Keep the keystore file; without it, the next APK can only be installed after uninstalling the old one and entering the address and key again.

## Remote access

The server itself only speaks plain HTTP on port 8080 inside your network. cloudflared, running separately, connects outward to Cloudflare and forwards `https://<subdomain>.server-lukas.com` to it. No port on your router needs to be opened.

| Feature | At home | Away |
|---|---|---|
| Switching, live values, history, everything in the app | yes (tunnel or LAN address) | yes (tunnel address) |
| Widgets and Quick Settings tile | yes | yes |
| Finding new plugs automatically | yes | no (the server sees only its own network); adding by IP works |
| Notifications | if ntfy is reachable | if ntfy is reachable from the internet |

Do not put a Cloudflare Access login in front of the subdomain: the app cannot complete a browser login. The API key protects the API instead.

## Security

| Threat | Protection |
|---|---|
| Someone on the internet calls the API | Every endpoint except `/healthz` needs the API key (32 random bytes). The server stores only its SHA-256 hash and compares in constant time. |
| Guessing the key | After 10 wrong keys within 10 minutes, the address is blocked for 15 minutes and the block is logged (usable by fail2ban). The correct key always works, so nobody can lock you out by sending wrong keys from the same tunnel address. |
| Faking the client address | `CF-Connecting-IP` is only trusted from addresses in `trusted_proxies` (the cloudflared host). |
| Key sent unencrypted | The app allows `http://` only for home-network addresses (private IPs, `.local`, `.lan`, single names like `nas`); everything else must be `https://`. Disguised public IPs (`http://3627733018`) are rejected. The app does not follow redirects. |
| Plug tokens leaking | Stored only in the server database, never returned by the API. Database files are readable only by the service user. |
| A fake device in the LAN takes over a plug's address | Address changes are only accepted after the device at the new address proves the right MAC and token. |
| Caching or oversized requests | Responses carry `Cache-Control: no-store`; requests over 64 KiB are rejected; at most 20 live streams. |
| The service itself | Runs as user `mystrom` without any Linux capabilities. Where the container allows it, the rest of the system is read-only (`ProtectSystem=strict`) and only the data folder is writable; in an LXC without nesting, `install.sh` switches these parts off automatically. |

The plugs' own API is never exposed outside your network; only the server talks to them.

## Installation and operation

Short version (details in [install.md](install.md)):

| Task | Command (as root in the container) |
|---|---|
| Install | `git clone https://github.com/Lukas0923xcv/myStrom.git /root/myStrom` then `/root/myStrom/server/install.sh` |
| Update | `/opt/mystrom-server/src/server/update.sh` (pulls, updates, backs up the database, migrates, restarts) |
| Remove | `/opt/mystrom-server/src/server/uninstall.sh` (keeps data), with `--purge` everything |
| Log | `journalctl -u mystrom-server -f` |
| Backup | `/opt/mystrom-server/venv/bin/mystrom-server --config /etc/mystrom-server/config.toml backup /root/backup.db` |
| Try the weekly report | same, with `report` instead of `backup <file>` |

Files:

| Path | Content |
|---|---|
| `/opt/mystrom-server/` | Program (git checkout in `src/`, Python environment in `venv/`) |
| `/etc/mystrom-server/config.toml` | Settings: port, key hash, trusted proxies, poll interval, location, ntfy, weekly report |
| `/var/lib/mystrom-server/` | Database and the last three backups made by `update.sh` |

Building the app: `./gradlew assembleDebug` in `app/` (needs JDK 17+ and the Android SDK); see the README.

## Testing

| What | How |
|---|---|
| Server logic | 114 pytest tests with a fake plug (`server/tests/fakeplug.py`) that imitates the real API, including token, CORS rule, reboots and outages, and a fake clock for schedules, timers, DST and rules |
| Installation | `install.sh`, `update.sh` (including 0.1 → 0.2 with existing data) and `uninstall.sh` in Debian 12 and 13 containers with systemd |
| App logic | JVM tests for JSON handling, request encoding, error mapping, URL policy, CSV export and widget state; a widget test that taps a placed widget against the real server |
| App screens | UI tests (Robolectric) that drive the real screens against the real server and fake plugs, with screenshots; run against server 0.2 and the original 0.1 |
| Continuous integration | GitHub Actions runs all of the above on every push |

Not covered: a real myStrom plug (the tests use the fake plug, built from the official API documentation) and the app on a physical device beyond everyday use of version 1.0.1.

## Where to find things in the code

| Part | Path |
|---|---|
| Plug communication and discovery | `server/src/mystrom_server/devices/` |
| Polling, switching, rules, schedules, timers, history, reports | `server/src/mystrom_server/services/` |
| HTTP API, auth, live stream | `server/src/mystrom_server/api/` |
| Database and migrations | `server/src/mystrom_server/db/` |
| Install, update, uninstall, systemd unit | `server/*.sh`, `server/systemd/` |
| App network, settings, live updates, cache | `app/app/src/main/java/com/serverlukas/mystrom/data/` |
| App screens | `app/app/src/main/java/com/serverlukas/mystrom/ui/` |
| Widgets and tile | `app/app/src/main/java/com/serverlukas/mystrom/widget/`, `.../tile/` |
| All app texts (German) | `app/app/src/main/res/values/strings.xml` |
