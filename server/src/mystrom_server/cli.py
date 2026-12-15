from __future__ import annotations

import argparse
import asyncio
import logging
import os
import secrets
import sys

from .config import hash_api_key, load_settings

DEFAULT_CONFIG = "/etc/mystrom-server/config.toml"


def _config_path(args: argparse.Namespace) -> str:
    return args.config or os.environ.get("MYSTROM_CONFIG", DEFAULT_CONFIG)


def cmd_serve(args: argparse.Namespace) -> int:
    import uvicorn

    from .main import create_app

    settings = load_settings(_config_path(args))
    app = create_app(settings)
    # proxy_headers off: uvicorn would otherwise replace the peer address with
    # X-Forwarded-For, and the auth rate limiter needs the real TCP peer to
    # decide whether CF-Connecting-IP can be trusted.
    uvicorn.run(
        app,
        host=settings.server.host,
        port=settings.server.port,
        proxy_headers=False,
        log_level=args.log_level.lower(),
        access_log=False,
    )
    return 0


def cmd_migrate(args: argparse.Namespace) -> int:
    from .db import Database
    from .db.migrate import migrate

    settings = load_settings(_config_path(args))

    async def run() -> list[str]:
        db = Database(settings.database.path)
        await db.open()
        try:
            return await migrate(db)
        finally:
            await db.close()

    applied = asyncio.run(run())
    print("applied: " + ", ".join(applied) if applied else "database is up to date")
    return 0


def cmd_backup(args: argparse.Namespace) -> int:
    """Consistent copy while the server runs (a plain cp could miss the WAL)."""
    import sqlite3

    settings = load_settings(_config_path(args))
    src = sqlite3.connect(f"file:{settings.database.path}?mode=ro", uri=True)
    dst = sqlite3.connect(args.target)
    try:
        with dst:
            src.backup(dst)
    finally:
        src.close()
        dst.close()
    print(f"backup written to {args.target}")
    return 0


def cmd_report(args: argparse.Namespace) -> int:
    """Send the weekly report now, e.g. to try the [report] settings."""
    from .context import AppContext

    settings = load_settings(_config_path(args))

    async def run() -> bool:
        ctx = await AppContext.create(settings)
        try:
            if not ctx.notifier.configured:
                print("ntfy is not configured", file=sys.stderr)
                return False
            title, message = await ctx.report.build()
            print(f"{title}\n{message}")
            return await ctx.report.send()
        finally:
            await ctx.close()

    return 0 if asyncio.run(run()) else 1


def cmd_gen_key(args: argparse.Namespace) -> int:
    key = secrets.token_urlsafe(32)
    print(f"api_key = {key}")
    print(f"api_key_sha256 = {hash_api_key(key)}")
    return 0


def cmd_hash_key(args: argparse.Namespace) -> int:
    key = sys.stdin.readline().strip()
    if not key:
        print("no key on stdin", file=sys.stderr)
        return 1
    print(hash_api_key(key))
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="mystrom-server")
    parser.add_argument("--config", help=f"config file (default: $MYSTROM_CONFIG or {DEFAULT_CONFIG})")
    parser.add_argument("--log-level", default="INFO", choices=["DEBUG", "INFO", "WARNING", "ERROR"])
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("serve", help="run the server").set_defaults(func=cmd_serve)
    sub.add_parser("migrate", help="apply database migrations").set_defaults(func=cmd_migrate)
    sub.add_parser("gen-key", help="generate a new API key and its hash").set_defaults(func=cmd_gen_key)
    backup = sub.add_parser("backup", help="write a consistent copy of the database")
    backup.add_argument("target", help="file to write, e.g. /root/mystrom-backup.db")
    backup.set_defaults(func=cmd_backup)
    sub.add_parser("report", help="send the weekly consumption report now").set_defaults(func=cmd_report)
    sub.add_parser("hash-key", help="print the SHA-256 of a key read from stdin").set_defaults(func=cmd_hash_key)
    args = parser.parse_args(argv)
    logging.basicConfig(level=args.log_level, format="%(levelname)s %(name)s: %(message)s")
    # One line per plug request every 30 s would bury everything else in the journal.
    logging.getLogger("httpx").setLevel(logging.WARNING)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
