from mystrom_server.db import Database
from mystrom_server.db.migrate import available_migrations, current_version, migrate


async def test_migrate_fresh_and_idempotent(tmp_path):
    db = Database(tmp_path / "m.db")
    await db.open()
    try:
        applied = await migrate(db)
        assert applied == [m.name for m in available_migrations()]
        assert await current_version(db) == len(applied)
        assert await migrate(db) == []
        tables = {r[0] for r in await db.fetchall("SELECT name FROM sqlite_master WHERE type='table'")}
        assert {"devices", "device_state", "samples", "agg_5m", "agg_1h", "events", "rules", "timers"} <= tables
        mode = await db.fetchone("PRAGMA journal_mode")
        assert mode[0] == "wal"
    finally:
        await db.close()


async def test_refuses_newer_schema(tmp_path):
    db = Database(tmp_path / "m.db")
    await db.open()
    try:
        await db.execute("PRAGMA user_version = 999")
        try:
            await migrate(db)
        except RuntimeError as e:
            assert "newer" in str(e)
        else:
            raise AssertionError("expected RuntimeError")
    finally:
        await db.close()
