-- Timestamps are UTC epoch seconds (INTEGER). Local time is derived in code.

CREATE TABLE devices (
    id               INTEGER PRIMARY KEY,
    mac              TEXT    NOT NULL UNIQUE,
    host             TEXT    NOT NULL,
    port             INTEGER NOT NULL DEFAULT 80,
    name             TEXT    NOT NULL,
    type_code        INTEGER,
    firmware         TEXT,
    icon             TEXT,
    category         TEXT,
    token            TEXT,
    auto_off_minutes INTEGER,
    sort_order       INTEGER NOT NULL DEFAULT 0,
    created_at       INTEGER NOT NULL,
    updated_at       INTEGER NOT NULL
);

CREATE TABLE device_state (
    device_id                 INTEGER PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    online                    INTEGER,
    relay                     INTEGER,
    power_w                   REAL,
    temperature_c             REAL,
    energy_total_wh           REAL    NOT NULL DEFAULT 0,
    energy_offset_wh          REAL    NOT NULL DEFAULT 0,
    last_boot_id              TEXT,
    last_energy_since_boot_ws REAL,
    has_energy_counter        INTEGER NOT NULL DEFAULT 0,
    consecutive_failures      INTEGER NOT NULL DEFAULT 0,
    last_seen_at              INTEGER,
    relay_on_since            INTEGER
);

CREATE TABLE samples (
    device_id       INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    ts              INTEGER NOT NULL,
    power_w         REAL,
    relay           INTEGER,
    temperature_c   REAL,
    energy_total_wh REAL,
    PRIMARY KEY (device_id, ts)
) WITHOUT ROWID;

CREATE TABLE agg_5m (
    device_id       INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    bucket_start    INTEGER NOT NULL,
    power_avg       REAL,
    power_min       REAL,
    power_max       REAL,
    energy_wh       REAL    NOT NULL DEFAULT 0,
    temperature_avg REAL,
    on_seconds      INTEGER NOT NULL DEFAULT 0,
    sample_count    INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (device_id, bucket_start)
) WITHOUT ROWID;

CREATE TABLE agg_1h (
    device_id       INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    bucket_start    INTEGER NOT NULL,
    power_avg       REAL,
    power_min       REAL,
    power_max       REAL,
    energy_wh       REAL    NOT NULL DEFAULT 0,
    temperature_avg REAL,
    on_seconds      INTEGER NOT NULL DEFAULT 0,
    sample_count    INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (device_id, bucket_start)
) WITHOUT ROWID;

CREATE TABLE groups (
    id         INTEGER PRIMARY KEY,
    name       TEXT    NOT NULL,
    icon       TEXT,
    sort_order INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE group_members (
    group_id  INTEGER NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    device_id INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    position  INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (group_id, device_id)
);

CREATE TABLE scenes (
    id         INTEGER PRIMARY KEY,
    name       TEXT    NOT NULL,
    icon       TEXT,
    sort_order INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE scene_actions (
    scene_id  INTEGER NOT NULL REFERENCES scenes(id) ON DELETE CASCADE,
    device_id INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    relay     INTEGER NOT NULL,
    PRIMARY KEY (scene_id, device_id)
);

CREATE TABLE schedules (
    id          INTEGER PRIMARY KEY,
    name        TEXT    NOT NULL DEFAULT '',
    target_type TEXT    NOT NULL CHECK (target_type IN ('device', 'group', 'scene')),
    target_id   INTEGER NOT NULL,
    action      TEXT    NOT NULL CHECK (action IN ('on', 'off', 'toggle', 'activate')),
    time_local  TEXT    NOT NULL,
    weekdays    INTEGER NOT NULL,
    enabled     INTEGER NOT NULL DEFAULT 1,
    next_run_at INTEGER,
    last_run_at INTEGER,
    created_at  INTEGER NOT NULL
);
CREATE INDEX schedules_target ON schedules (target_type, target_id);

CREATE TABLE timers (
    id          INTEGER PRIMARY KEY,
    kind        TEXT    NOT NULL CHECK (kind IN ('oneshot', 'auto_off')),
    target_type TEXT    NOT NULL CHECK (target_type IN ('device', 'group')),
    target_id   INTEGER NOT NULL,
    action      TEXT    NOT NULL CHECK (action IN ('on', 'off', 'toggle')),
    due_at      INTEGER NOT NULL,
    status      TEXT    NOT NULL DEFAULT 'pending'
                CHECK (status IN ('pending', 'done', 'cancelled', 'missed', 'failed')),
    source      TEXT    NOT NULL DEFAULT 'app',
    created_at  INTEGER NOT NULL
);
CREATE INDEX timers_pending ON timers (status, due_at);

CREATE TABLE rules (
    id                INTEGER PRIMARY KEY,
    device_id         INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    type              TEXT    NOT NULL CHECK (type IN ('finished', 'threshold', 'temperature', 'offline')),
    name              TEXT    NOT NULL DEFAULT '',
    enabled           INTEGER NOT NULL DEFAULT 1,
    params            TEXT    NOT NULL DEFAULT '{}',
    notify            INTEGER NOT NULL DEFAULT 1,
    switch_off        INTEGER NOT NULL DEFAULT 0,
    priority          INTEGER NOT NULL DEFAULT 3 CHECK (priority BETWEEN 1 AND 5),
    cooldown_minutes  INTEGER NOT NULL DEFAULT 30,
    last_triggered_at INTEGER,
    runtime           TEXT    NOT NULL DEFAULT '{}',
    created_at        INTEGER NOT NULL
);
CREATE INDEX rules_device ON rules (device_id);

CREATE TABLE events (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    ts        INTEGER NOT NULL,
    device_id INTEGER REFERENCES devices(id) ON DELETE SET NULL,
    type      TEXT    NOT NULL,
    source    TEXT    NOT NULL,
    message   TEXT    NOT NULL,
    data      TEXT    NOT NULL DEFAULT '{}'
);
CREATE INDEX events_ts ON events (ts);
CREATE INDEX events_device ON events (device_id, id);
CREATE INDEX events_type ON events (type, id);

CREATE TABLE meta (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
