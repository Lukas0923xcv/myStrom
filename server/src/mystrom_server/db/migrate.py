"""Versioned migration runner.

Migrations are numbered SQL files in this package (NNNN_name.sql). The
applied version lives in PRAGMA user_version, which SQLite stores in the file
header and changes atomically with the rest of the transaction, so a failed
migration leaves the version untouched.
"""

from __future__ import annotations

import logging
import re
from dataclasses import dataclass
from importlib import resources

from .connection import Database

log = logging.getLogger(__name__)

_NAME = re.compile(r"^(\d{4})_[a-z0-9_]+\.sql$")


@dataclass(frozen=True)
class Migration:
    version: int
    name: str
    sql: str


def available_migrations() -> list[Migration]:
    found = []
    for entry in resources.files(__package__).joinpath("migrations").iterdir():
        m = _NAME.match(entry.name)
        if m:
            found.append(Migration(int(m.group(1)), entry.name, entry.read_text("utf-8")))
    found.sort(key=lambda x: x.version)
    for expected, mig in enumerate(found, start=1):
        if mig.version != expected:
            raise RuntimeError(f"migration numbering has a gap or duplicate at {mig.name}")
    return found


async def current_version(db: Database) -> int:
    row = await db.fetchone("PRAGMA user_version")
    return int(row[0]) if row else 0


async def migrate(db: Database) -> list[str]:
    """Apply pending migrations. Returns the names of the applied files."""
    applied = []
    version = await current_version(db)
    migrations = available_migrations()
    if migrations and version > migrations[-1].version:
        raise RuntimeError(
            f"database schema version {version} is newer than this software "
            f"({migrations[-1].version}); refusing to start"
        )
    for mig in migrations:
        if mig.version <= version:
            continue
        log.info("applying migration %s", mig.name)
        script = f"BEGIN IMMEDIATE;\n{mig.sql}\nPRAGMA user_version = {mig.version};\nCOMMIT;"
        async with db.exclusive() as conn:
            try:
                await conn.executescript(script)
            except Exception:
                if conn.in_transaction:
                    await conn.execute("ROLLBACK")
                raise
        applied.append(mig.name)
    return applied
