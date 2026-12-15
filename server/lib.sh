# shellcheck shell=bash disable=SC2034
# Shared by install.sh, update.sh and uninstall.sh. Not meant to be run directly.

APP_DIR=/opt/mystrom-server
SRC_DIR=$APP_DIR/src
VENV=$APP_DIR/venv
CONF_DIR=/etc/mystrom-server
CONF=$CONF_DIR/config.toml
DATA_DIR=/var/lib/mystrom-server
SERVICE=mystrom-server
UNIT=/etc/systemd/system/$SERVICE.service
DROPIN_DIR=/etc/systemd/system/$SERVICE.service.d
USER_NAME=mystrom

info() { printf '\033[1m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[33mWARN: %s\033[0m\n' "$*" >&2; }
die()  { printf '\033[31mERROR: %s\033[0m\n' "$*" >&2; exit 1; }

require_root() {
    [ "$(id -u)" -eq 0 ] || die "run as root (sudo $0)"
}

has_systemd() {
    [ -d /run/systemd/system ]
}

check_python() {
    python3 - <<'PY' || die "Python 3.11 or newer is required (Debian 12 or 13)"
import sys
sys.exit(0 if sys.version_info >= (3, 11) else 1)
PY
}

as_service_user() {
    runuser -u "$USER_NAME" -- "$@"
}

install_venv() {
    info "Installing Python package into $VENV"
    if [ ! -x "$VENV/bin/python" ]; then
        python3 -m venv "$VENV"
    fi
    "$VENV/bin/pip" install --quiet --upgrade pip
    "$VENV/bin/pip" install --quiet --upgrade "$SRC_DIR/server"
}

run_migrations() {
    info "Applying database migrations"
    as_service_user "$VENV/bin/mystrom-server" --config "$CONF" migrate
}

wait_healthy() {
    local port
    port=$(sed -n 's/^port *= *\([0-9]*\).*/\1/p' "$CONF" | head -n1)
    port=${port:-8080}
    for _ in $(seq 1 30); do
        if "$VENV/bin/python" -c "import urllib.request,sys; urllib.request.urlopen('http://127.0.0.1:$port/healthz', timeout=2)" 2>/dev/null; then
            return 0
        fi
        sleep 1
    done
    return 1
}

start_service() {
    systemctl daemon-reload
    systemctl enable --quiet "$SERVICE"
    systemctl restart "$SERVICE"
    if wait_healthy; then
        return 0
    fi
    # 226/NAMESPACE: the container cannot create the mount namespaces some
    # hardening options need. Turn those off and try once more.
    if [ "$(systemctl show -p ExecMainStatus --value "$SERVICE")" = "226" ]; then
        warn "systemd sandboxing is not available in this container; disabling the mount-namespace options"
        mkdir -p "$DROPIN_DIR"
        cat > "$DROPIN_DIR/lxc.conf" <<'UNIT'
[Service]
ProtectSystem=no
ProtectHome=no
PrivateTmp=no
ProtectKernelTunables=no
ProtectKernelModules=no
ProtectControlGroups=no
ReadWritePaths=
UNIT
        systemctl daemon-reload
        systemctl restart "$SERVICE"
        wait_healthy && return 0
    fi
    journalctl -u "$SERVICE" -n 30 --no-pager || true
    die "service did not become healthy, see the log above"
}
