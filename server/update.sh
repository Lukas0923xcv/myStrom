#!/usr/bin/env bash
# Updates an installed myStrom server: pull, update venv, back up the
# database, run migrations, restart.
#
#   sudo /opt/mystrom-server/src/server/update.sh            # git pull in /opt/mystrom-server/src
#   sudo ./server/update.sh --from /path/to/checkout          # copy from a local checkout instead
set -euo pipefail

# This script lives inside the checkout it updates. Bash reads scripts while
# running them, so replacing the file mid-run can execute garbage. Run from a
# private copy instead.
if [ -z "${MYSTROM_UPDATE_COPY:-}" ]; then
    SELF_DIR=$(cd "$(dirname "$0")" && pwd)
    TMP=$(mktemp -d)
    cp "$SELF_DIR/update.sh" "$SELF_DIR/lib.sh" "$TMP/"
    MYSTROM_UPDATE_COPY="$TMP" exec bash "$TMP/update.sh" "$@"
fi
trap 'rm -rf "$MYSTROM_UPDATE_COPY"' EXIT

HERE=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=lib.sh
. "$HERE/lib.sh"

FROM=""
while [ $# -gt 0 ]; do
    case "$1" in
        --from) FROM=$(cd "$2" && pwd); shift 2 ;;
        -h|--help) sed -n '2,7p' "$0"; exit 0 ;;
        *) die "unknown option: $1" ;;
    esac
done

require_root
[ -d "$SRC_DIR" ] || die "$SRC_DIR not found; run install.sh first"

OLD=$(git -C "$SRC_DIR" rev-parse --short HEAD 2>/dev/null || echo "?")
if [ -n "$FROM" ]; then
    info "Copying source from $FROM"
    if [ -d "$FROM/.git" ] && [ -d "$SRC_DIR/.git" ]; then
        git -C "$SRC_DIR" fetch --quiet "$FROM" HEAD
        git -C "$SRC_DIR" reset --quiet --hard FETCH_HEAD
    else
        rm -rf "$SRC_DIR"
        mkdir -p "$SRC_DIR"
        cp -a "$FROM/." "$SRC_DIR/"
    fi
else
    info "Pulling latest version"
    git -C "$SRC_DIR" pull --quiet --ff-only || die "git pull failed (private repo? use --from <checkout>)"
fi
NEW=$(git -C "$SRC_DIR" rev-parse --short HEAD 2>/dev/null || echo "?")
info "Version $OLD -> $NEW"

install_venv

# The unit file may have changed too.
install -m 644 "$SRC_DIR/server/systemd/mystrom-server.service" "$UNIT"

if has_systemd; then
    systemctl daemon-reload
    systemctl stop "$SERVICE" || true
fi

DB=$(sed -n 's/^path *= *"\(.*\)".*/\1/p' "$CONF" | head -n1)
if [ -n "$DB" ] && [ -f "$DB" ]; then
    BACKUP="$DATA_DIR/backup-$(date +%Y%m%d-%H%M%S).db"
    info "Backing up database to $BACKUP"
    as_service_user "$VENV/bin/python" - "$DB" "$BACKUP" <<'PY'
import sqlite3, sys
src, dst = sqlite3.connect(sys.argv[1]), sqlite3.connect(sys.argv[2])
with dst:
    src.backup(dst)
PY
    # Keep the three newest backups.
    # shellcheck disable=SC2012  # names are our own timestamps
    ls -1t "$DATA_DIR"/backup-*.db 2>/dev/null | tail -n +4 | xargs -r rm -f
fi

run_migrations

# Installs before 0.2 created the database world-readable (the folder itself
# was already closed); tighten existing files too.
chmod -R o-rwx "$DATA_DIR"

if has_systemd; then
    info "Restarting $SERVICE"
    start_service
fi
info "Update complete"
