#!/bin/sh
# Opt-in test of the hub's launch states inside a headless cage (tools/wl-inject),
# 1100x700, with tests/apks/exits installed in a prefix under target/ and host
# settings off (DROIDUIN_HOST=none). exits ends as its files/mode says.
#
# Run 1 (mode 3000): Launch in the list reads "Launching…" until the app's first
# frame, then the app runs and finishes by itself: the hub says running, then
# stopped (once the window is gone: the run, its prefix's first, is still writing
# the AOT cache), and the exit record, written when it ends, says status 0.
# Run 2 (mode crash): the app throws on start: the hub says crashed with the
# exception, never running; its page shows why and the log's crash part.
# Run 3 (mode kill): the app kills its own process (Process.killProcess(myPid())): the hub
# says stopped, not crashed, and the exit record says status 0, as Android shows no crash.
# Run 4 (no mode): an app started outside the hub (headless, by this script)
# shows as running; Show hands a launch to it (still running); SIGTERM to it
# (a PID this script started) stops it without a crash.
# Run 5 (mode crash, outside the hub, without --log, as from a terminal): the exit record
# says it kept no log, and the hub says it crashed without offering the earlier runs' log
# (no View log on its page).
#
# The hub and the apps it starts get a private D-Bus session with no service
# activation (tests/hub/bus.conf). Skips when cage is missing. Not part of
# tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
if [ -z "${HUB_LAUNCH_SESSION:-}" ]; then
    HUB_LAUNCH_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p wl-inject
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/exits/build.sh > /dev/null

root=$PWD/target/hub-tests/launch
rm -rf "$root" && mkdir -p "$root/prefix/system" "$root/config" "$root/config-dirs"
ln -s "$PWD/target/framework" "$root/prefix/system/framework"
env_vars="DROIDUIN_HOST=none DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg \
    XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs"
# shellcheck disable=SC2086 # env_vars is a list of assignments
env $env_vars target/debug/droiduin install tests/apks/exits/build/exits.apk > "$root/install.log" 2>&1
data=$root/prefix/data/data/com.example.exits
mkdir -p "$data/files"
pids=
trap 'kill $pids 2> /dev/null || true' EXIT

# run_hub NAME: runs the steps in $root/NAME.steps, logging to $root/NAME.log.
run_hub() {
    # shellcheck disable=SC2086 # env_vars is a list of assignments
    target/debug/wl-inject --size 1100x700 --log "$root/$1.log" --script "$root/$1.steps" -- \
        env $env_vars DBUS_SESSION_BUS_ADDRESS="$DBUS_SESSION_BUS_ADDRESS" \
        target/debug/droiduin-hub || {
        echo "FAIL: wl-inject failed ($1); hub log:" >&2
        grep '^hub:\|panicked' "$root/$1.log" >&2 || true
        exit 1
    }
}
fail() {
    echo "FAIL: $1" >&2
    exit 1
}

# Coordinates: exits' row is centered at y=240 (under the list's filter bar), its Launch
# button at (929,240); on its page the Launch/Show button is at (978,92) and, after a crash, View log
# at (937,195).
echo 3000 > "$data/files/mode"
cat > "$root/clean.steps" << EOF
wait-log "^hub: first frame" 20000
wait 300
click 929 240
wait-log "^hub: com.example.exits launching"
wait 150
screenshot $root/launching.png
wait-log "^hub: com.example.exits running" 60000
wait-log "^hub: com.example.exits stopped" 60000
wait 300
screenshot $root/stopped.png
EOF
run_hub clean
i=0
until [ -f "$data/.droiduin_exit" ] || [ $i -ge 200 ]; do
    i=$((i + 1))
    sleep 0.05
done
grep -qx 'status 0' "$data/.droiduin_exit" || fail "no clean exit recorded"

echo crash > "$data/files/mode"
cat > "$root/crash.steps" << EOF
wait-log "^hub: first frame" 20000
wait 300
click 929 240
wait-log "^hub: com.example.exits launching"
wait-log "^hub: com.example.exits crashed: java.lang.IllegalStateException: exits: crashing on start as asked" 60000
wait 300
screenshot $root/crashed-list.png
click 600 240
wait-log "^hub: app page com.example.exits"
wait 300
click 937 195
wait-log "^hub: com.example.exits crash log"
wait 300
screenshot $root/crashed.png
EOF
run_hub crash
! grep -q '^hub: com.example.exits running' "$root/crash.log" || fail "the crashing app showed as running"

echo kill > "$data/files/mode"
cat > "$root/kill.steps" << EOF
wait-log "^hub: first frame" 20000
wait 300
click 929 240
wait-log "^hub: com.example.exits running" 60000
wait-log "^hub: com.example.exits stopped" 60000
EOF
run_hub kill
# The hub starts showing the previous run's crash: only lines after the launch count.
! sed -n '/^hub: com.example.exits launching/,$p' "$root/kill.log" | grep -q '^hub: com.example.exits crashed' ||
    fail "an app that killed itself showed as crashed"
grep -qx 'status 0' "$data/.droiduin_exit" || fail "a self-kill not recorded as status 0"

rm "$data/files/mode"
# shellcheck disable=SC2086 # env_vars is a list of assignments
env -u WAYLAND_DISPLAY $env_vars target/debug/droiduin run com.example.exits > "$root/app-outside.log" 2>&1 &
app=$!
pids="$pids $app"
cat > "$root/outside.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: com.example.exits running" 60000
click 600 240
wait-log "^hub: app page com.example.exits"
wait 300
screenshot $root/running.png
click 978 92
wait-log "^hub: com.example.exits launching"
wait-log "^hub: com.example.exits running" 30000
wait-log "^hub: com.example.exits stopped" 30000
EOF
run_hub outside &
hub=$!
pids="$pids $hub"
i=0
until [ "$(cat "$root/outside.log" 2> /dev/null | grep -c '^hub: com.example.exits running')" -ge 2 ]; do
    i=$((i + 1))
    [ $i -lt 1200 ] || fail "the launch handed to the running app did not settle"
    sleep 0.05
done
kill -TERM "$app"
wait "$app" || true
wait "$hub"
grep -qx 'status 143' "$data/.droiduin_exit" || fail "SIGTERM not recorded as status 143"
! grep -q '^hub: com.example.exits crashed' "$root/outside.log" || fail "a stopped app showed as crashed"

echo crash > "$data/files/mode"
# shellcheck disable=SC2086 # env_vars is a list of assignments
env -u WAYLAND_DISPLAY $env_vars target/debug/droiduin run com.example.exits > "$root/app-terminal.log" 2>&1 || true
grep -qx 'log none' "$data/.droiduin_exit" || fail "a run without --log not recorded so: $(cat "$data/.droiduin_exit")"
cat > "$root/terminal.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: com.example.exits crashed, no log kept: " 30000
click 600 240
wait-log "^hub: app page com.example.exits"
wait 300
click 937 195
wait 500
screenshot $root/crashed-no-log.png
EOF
run_hub terminal
! grep -q '^hub: com.example.exits crash log' "$root/terminal.log" || fail "an earlier run's log offered as the crash's"
echo "ok: hub launch states"
