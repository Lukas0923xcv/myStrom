#!/usr/bin/env bash
# Installs the myStrom server on a fresh Debian 12/13 (LXC or VM).
#
# Run from a clone of the repository:
#   git clone https://github.com/Lukas0923xcv/myStrom.git && sudo myStrom/server/install.sh
#
# Options:
#   --port N       listen port (default 8080), only used when creating the config
#   --no-start     install everything but do not enable/start the service
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=lib.sh
. "$HERE/lib.sh"

PORT=8080
START=1
while [ $# -gt 0 ]; do
    case "$1" in
        --port) PORT=$2; shift 2 ;;
        --no-start) START=0; shift ;;
        -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
        *) die "unknown option: $1" ;;
    esac
done

require_root
[ -f /etc/debian_version ] || die "this script supports Debian only"
REPO_ROOT=$(cd "$HERE/.." && pwd)
[ -f "$REPO_ROOT/server/pyproject.toml" ] || die "run install.sh from inside the repository checkout"

info "Installing system packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq python3 python3-venv git ca-certificates >/dev/null
check_python

info "Creating system user $USER_NAME"
if ! id "$USER_NAME" >/dev/null 2>&1; then
    useradd --system --home-dir "$DATA_DIR" --no-create-home --shell /usr/sbin/nologin "$USER_NAME"
fi

install -d -m 755 -o root -g root "$APP_DIR"
install -d -m 750 -o root -g "$USER_NAME" "$CONF_DIR"
install -d -m 750 -o "$USER_NAME" -g "$USER_NAME" "$DATA_DIR"

info "Copying source to $SRC_DIR"
if [ -d "$REPO_ROOT/.git" ]; then
    rm -rf "$SRC_DIR"
    git clone --quiet "$REPO_ROOT" "$SRC_DIR"
    git -C "$SRC_DIR" checkout --quiet "$(git -C "$REPO_ROOT" rev-parse HEAD)"
    # update.sh should pull from GitHub, not from the folder install.sh ran in.
    ORIGIN=$(git -C "$REPO_ROOT" remote get-url origin 2>/dev/null || true)
    BRANCH=$(git -C "$REPO_ROOT" rev-parse --abbrev-ref HEAD)
    if [ -n "$ORIGIN" ]; then
        git -C "$SRC_DIR" remote set-url origin "$ORIGIN"
        if [ "$BRANCH" != "HEAD" ]; then
            git -C "$SRC_DIR" checkout --quiet -B "$BRANCH"
            git -C "$SRC_DIR" branch --quiet --set-upstream-to="origin/$BRANCH" 2>/dev/null || true
        fi
    fi
else
    rm -rf "$SRC_DIR"
    mkdir -p "$SRC_DIR"
    cp -a "$REPO_ROOT/." "$SRC_DIR/"
    warn "not a git checkout: update.sh will need --from <path>"
fi

install_venv

NEW_KEY=""
if [ -f "$CONF" ]; then
    info "Keeping existing $CONF"
else
    info "Creating $CONF"
    KEYS=$("$VENV/bin/mystrom-server" gen-key)
    NEW_KEY=$(printf '%s\n' "$KEYS" | sed -n 's/^api_key = //p')
    HASH=$(printf '%s\n' "$KEYS" | sed -n 's/^api_key_sha256 = //p')
    sed -e "s|^api_key_sha256 = \"\"|api_key_sha256 = \"$HASH\"|" \
        -e "0,/^port = 8080/s//port = $PORT/" \
        "$SRC_DIR/server/config.example.toml" > "$CONF.tmp"
    install -m 640 -o root -g "$USER_NAME" "$CONF.tmp" "$CONF"
    rm -f "$CONF.tmp"
fi

run_migrations

info "Installing systemd unit"
install -m 644 "$SRC_DIR/server/systemd/mystrom-server.service" "$UNIT"

if [ "$START" -eq 1 ]; then
    has_systemd || die "systemd is not running; use --no-start and start the server yourself"
    info "Starting $SERVICE"
    start_service
fi

PORT_NOW=$(sed -n 's/^port *= *\([0-9]*\).*/\1/p' "$CONF" | head -n1)
IP=$(hostname -I 2>/dev/null | awk '{print $1}')
echo
info "Done. Server: http://${IP:-<ip>}:${PORT_NOW:-8080}"
if [ -n "$NEW_KEY" ]; then
    echo
    echo "  API key (shown only now, store it in a password manager):"
    echo
    echo "    $NEW_KEY"
    echo
    echo "  Enter it in the app under Einrichtung. Only its SHA-256 hash is stored on the server."
    echo "  New key later: $VENV/bin/mystrom-server gen-key, put the hash into $CONF, restart."
fi
