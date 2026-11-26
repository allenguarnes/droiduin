#!/bin/sh
# Opt-in test of Force stop, from the hub (inside a headless cage, tools/wl-inject,
# 1100x700) and from `droiduin stop`, with tests/apks/exits installed in a prefix under
# target/ and host settings off (DROIDUIN_HOST=none). The app runs headless, started by this
# script (its PID is the only one this script ends, if a stop failed).
#
# Run 1: the app runs; its hub page's Force stop (after the confirmation) ends it: the run
# exits with 143, the exit record says status 143, the hub says stopped (not crashed).
# Run 2: the same with the app's main thread hung (mode hang).
# Run 3: `droiduin stop` on a hung app: it ends the same way; a second stop says it is not
# running.
#
# The hub and the apps get a private D-Bus session with no service activation
# (tests/hub/bus.conf). Skips when cage is missing. Not part of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
if [ -z "${HUB_STOP_SESSION:-}" ]; then
    HUB_STOP_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p wl-inject
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/exits/build.sh > /dev/null

root=$PWD/target/hub-tests/stop
rm -rf "$root" && mkdir -p "$root/prefix/system" "$root/config" "$root/config-dirs"
ln -s "$PWD/target/framework" "$root/prefix/system/framework"
env_vars="DROIDUIN_HOST=none DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg \
    XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs"
# shellcheck disable=SC2086 # env_vars is a list of assignments
env $env_vars target/debug/droiduin install tests/apks/exits/build/exits.apk > "$root/install.log" 2>&1
data=$root/prefix/data/data/com.example.exits
mkdir -p "$data/files"
app=
trap '[ -z "$app" ] || kill -KILL $app 2> /dev/null || true' EXIT

fail() {
    echo "FAIL: $1" >&2
    exit 1
}

# start NAME MODE: starts the app headless (mode MODE; none: stays up), logging to
# $root/NAME.app.log, and waits until it runs (with MODE hang: until it hangs).
start() {
    rm -f "$data/files/mode"
    [ "$2" = none ] || echo "$2" > "$data/files/mode"
    # shellcheck disable=SC2086 # env_vars is a list of assignments
    env -u WAYLAND_DISPLAY $env_vars target/debug/droiduin run com.example.exits \
        > "$root/$1.app.log" 2>&1 &
    app=$!
    ready='^I/Launcher: Resumed'
    [ "$2" != hang ] || ready='^D/Exits: hanging$'
    i=0
    until grep -q "$ready" "$root/$1.app.log" 2> /dev/null; do
        i=$((i + 1))
        [ $i -lt 1200 ] || fail "$1: the app did not start; log: $(tail -5 "$root/$1.app.log")"
        sleep 0.05
    done
}

# stopped NAME: the app's run ended with 143 within 10 s, and the record says so.
stopped() {
    i=0
    while kill -0 "$app" 2> /dev/null; do
        i=$((i + 1))
        [ $i -lt 200 ] || fail "$1: the app still runs"
        sleep 0.05
    done
    code=0
    wait "$app" || code=$?
    app=
    [ "$code" = 143 ] || fail "$1: the run exited with $code, want 143"
    grep -qx 'status 143' "$data/.droiduin_exit" || fail "$1: no stop recorded (status 143)"
}

# hub_stop NAME: the hub's Force stop on the app's page. Coordinates: exits' row at y=204;
# on its page Force stop at (880,92), the confirmation's Force stop at (711,189).
hub_stop() {
    cat > "$root/$1.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: com.example.exits running" 60000
click 600 204
wait-log "^hub: app page com.example.exits"
wait 300
click 880 92
wait 600
screenshot $root/$1-confirm.png
click 711 189
wait-log "^hub: force stopping com.example.exits$"
wait-log "^hub: com.example.exits stopped$" 30000
wait-log "^hub: droiduin stop: done$" 30000
wait 300
screenshot $root/$1-stopped.png
EOF
    # shellcheck disable=SC2086 # env_vars is a list of assignments
    target/debug/wl-inject --size 1100x700 --log "$root/$1.log" --script "$root/$1.steps" -- \
        env $env_vars DBUS_SESSION_BUS_ADDRESS="$DBUS_SESSION_BUS_ADDRESS" \
        target/debug/droiduin-hub || {
        echo "FAIL: wl-inject failed ($1); hub log:" >&2
        grep '^hub:\|panicked' "$root/$1.log" >&2 || true
        exit 1
    }
    ! grep -q '^hub: com.example.exits crashed' "$root/$1.log" || fail "$1: shown as crashed"
}

start running none
hub_stop running
stopped running

start hung hang
hub_stop hung
stopped hung

start cli hang
# shellcheck disable=SC2086 # env_vars is a list of assignments
out=$(env $env_vars target/debug/droiduin stop com.example.exits 2>&1) || fail "cli: stop failed: $out"
[ "$out" = "com.example.exits stopped" ] || fail "cli: stop said '$out'"
stopped cli
# shellcheck disable=SC2086 # env_vars is a list of assignments
out=$(env $env_vars target/debug/droiduin stop com.example.exits 2>&1)
[ "$out" = "com.example.exits is not running" ] || fail "cli: a second stop said '$out'"
echo "ok: hub force stop (running and hung apps from the hub's page; droiduin stop)"
