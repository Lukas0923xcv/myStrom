#!/usr/bin/env bash
# Removes the myStrom server. Config and data are kept unless --purge is given.
#
#   sudo /opt/mystrom-server/src/server/uninstall.sh [--purge]
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
# Copy the helpers first: this script deletes the folder it lives in.
TMP_LIB=$(mktemp)
cp "$HERE/lib.sh" "$TMP_LIB"
# shellcheck source=lib.sh
. "$TMP_LIB"
rm -f "$TMP_LIB"

PURGE=0
case "${1:-}" in
    --purge) PURGE=1 ;;
    "") ;;
    *) die "unknown option: $1" ;;
esac

require_root

if has_systemd && systemctl list-unit-files "$SERVICE.service" >/dev/null 2>&1; then
    info "Stopping and disabling $SERVICE"
    systemctl disable --now "$SERVICE" 2>/dev/null || true
fi
rm -f "$UNIT"
rm -rf "$DROPIN_DIR"
if has_systemd; then
    systemctl daemon-reload || true
fi

info "Removing $APP_DIR"
rm -rf "$APP_DIR"

if [ "$PURGE" -eq 1 ]; then
    info "Purging $CONF_DIR, $DATA_DIR and user $USER_NAME"
    rm -rf "$CONF_DIR" "$DATA_DIR"
    if id "$USER_NAME" >/dev/null 2>&1; then
        userdel "$USER_NAME"
    fi
else
    info "Kept $CONF_DIR and $DATA_DIR (use --purge to delete them)"
fi
info "Uninstalled"
