-- Schedules can follow sunrise or sunset with an offset instead of a fixed time.
ALTER TABLE schedules ADD COLUMN trigger TEXT NOT NULL DEFAULT 'time'
    CHECK (trigger IN ('time', 'sunrise', 'sunset'));
ALTER TABLE schedules ADD COLUMN offset_minutes INTEGER NOT NULL DEFAULT 0;

-- New rule type 'standby'. SQLite cannot change a CHECK constraint in place,
-- so the table is rebuilt with the same columns and data.
CREATE TABLE rules_new (
    id                INTEGER PRIMARY KEY,
    device_id         INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    type              TEXT    NOT NULL CHECK (type IN ('finished', 'threshold', 'temperature', 'offline', 'standby')),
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
INSERT INTO rules_new SELECT id, device_id, type, name, enabled, params, notify, switch_off, priority,
    cooldown_minutes, last_triggered_at, runtime, created_at FROM rules;
DROP TABLE rules;
ALTER TABLE rules_new RENAME TO rules;
CREATE INDEX rules_device ON rules (device_id);
