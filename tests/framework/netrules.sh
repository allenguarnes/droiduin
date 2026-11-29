#!/bin/sh
# The hub's Networking settings end to end, applied to a running app (tests/apks/netrules,
# which connects to a TCP server and sends from an unconnected UDP socket over and over,
# logging each change): IP block rules and the per-app network access switch, written to
# permissions.toml as the hub writes it (one rename). With a TCP test server on 127.0.0.1
# (recorded as an app's, tests/framework/app-server.sh) and UDP datagrams to a documentation
# address (192.0.2.1, TEST-NET-1: sent or not routed, never answered):
#  1. no rules: the connection is made, the datagram not blocked;
#  2. a rule for every app (127.0.0.1 tcp <port>): the connection fails as no route to the
#     host (EHOSTUNREACH: NoRouteToHostException), at once, while the app runs;
#  3. the app's own rule (127.0.0.0/8) and a rule for every app (192.0.2.0/24 udp): the
#     connection and the unconnected UDP send (sendto with an address) fail so;
#  4. rules removed: both go through again, and the server saw the connections;
#  5. network access off: the app is stopped (as for a permission taken back); launched
#     again, it has no TCP sockets (EACCES, as without the INTERNET permission);
#  6. network access back on, while it runs: the connection is made again.
# Nothing leaves the machine but those datagrams. Runs headless with no display, a private
# bus with no service directories and a runtime dir of its own.
set -eu
cd "$(dirname "$0")/../.."
if [ -z "${NETRULES_SESSION:-}" ] && command -v dbus-run-session > /dev/null; then
    NETRULES_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$0"
fi
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/netrules/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/netrules
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-nr.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
[ -n "${NETRULES_SESSION:-}" ] || export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
d=$PWD/target/debug/droiduin
permissions=$DROIDUIN_ROOT/data/system/permissions.toml
pkg=com.example.netrules

server=
app=
cleanup() {
    for p in $app $server; do
        kill "$p" 2> /dev/null || true
    done
    for p in $app $server; do
        wait "$p" 2> /dev/null || true
    done
    [ -z "$rt" ] || rm -rf "$rt"
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    for f in "$work"/*.log; do
        [ -f "$f" ] && sed "s|^|  ${f##*/}: |" "$f" >&2
    done
    exit 1
}

python3 -I -u -c '
import socket
s = socket.socket()
s.bind(("127.0.0.1", 0))
s.listen(16)
print("port", s.getsockname()[1], flush=True)
while True:
    c, _ = s.accept()
    print("connection", flush=True)
    c.close()
' > "$work/server.log" 2>&1 &
server=$!
i=0
until grep -q '^port ' "$work/server.log"; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no server"
    sleep 0.1
done
port=$(sed -n 's/^port \([0-9]*\)$/\1/p' "$work/server.log")
. tests/framework/app-server.sh
app_server "$port"

"$d" install --framework target/framework tests/apks/netrules/build/netrules.apk \
    > "$work/install.log" 2>&1 || fail "install"

# settings <global rules> <app rules> <network on|off>: the networking settings, as the hub
# writes them (a later table's keys override earlier ones'); replaced in one rename.
settings() {
    {
        cat "$permissions"
        printf '\n[network]\nblock = "%s"\n' "$1"
        printf '\n[app."%s"]\nblock = "%s"\nnetwork = "%s"\n' "$pkg" "$2" \
            "$([ "$3" = on ] && echo true || echo false)"
    } > "$permissions.new"
    mv "$permissions.new" "$permissions"
}

# launch <log>: starts the app in the background.
launch() {
    log=$1
    "$d" run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" \
        --component "$pkg.MainActivity" \
        --extra "port=$port" --extra udp=192.0.2.1 > "$work/$log" 2>&1 &
    app=$!
}

# expect <log> <pattern>: up to 60 s for the probe's latest line to match.
expect() {
    i=0
    until sed -n 's/^D\/Net: //p' "$work/$1" 2> /dev/null | tail -n 1 | grep -qx -- "$2"; do
        i=$((i + 1))
        [ $i -le 600 ] || fail "timed out waiting for '$2' in $1"
        kill -0 "$app" 2> /dev/null || fail "the app exited waiting for '$2' ($1)"
        sleep 0.1
    done
}

blocked=NoRouteToHostException
launch app.log
# 1. A datagram to TEST-NET is sent, or fails when the host has no route there; never
# blocked.
expect app.log 'tcp=ok udp=.*'
udp=$(sed -n 's/^D\/Net: tcp=ok udp=//p' "$work/app.log" | tail -n 1)
[ "$udp" != "$blocked" ] || fail "a datagram blocked without rules"
# 2.
settings "127.0.0.1 tcp $port" "" on
expect app.log "tcp=$blocked udp=$udp"
# 3.
settings "192.0.2.0/24 udp" "127.0.0.0/8" on
expect app.log "tcp=$blocked udp=$blocked"
# 4.
before=$(grep -c '^connection' "$work/server.log")
settings "" "" on
expect app.log "tcp=ok udp=$udp"
sleep 0.5
[ "$(grep -c '^connection' "$work/server.log")" -gt "$before" ] || fail "no connection reached the server"
# 5.
settings "" "" off
i=0
while kill -0 "$app" 2> /dev/null; do
    i=$((i + 1))
    [ $i -le 300 ] || fail "the app outlived its network access"
    sleep 0.1
done
wait "$app" 2> /dev/null || true
app=
grep -q 'a permission was taken back' "$work/app.log" || fail "not stopped for the permission"
launch offline.log
expect offline.log 'tcp=BindException udp=.*'
# 6.
settings "" "" on
expect offline.log "tcp=ok udp=.*"

grep -q 'AndroidRuntime' "$work"/*.log && fail "the app crashed"
echo "ok: netrules (block rules for every app and per app over TCP and unconnected UDP, live; network access off stops the app, back on applies live)"
