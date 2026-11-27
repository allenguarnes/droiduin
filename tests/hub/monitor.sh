#!/bin/sh
# Opt-in test of the hub's Monitor page (inside a headless cage, tools/wl-inject, 1100x700),
# with tests/apks/exits installed in a prefix under target/ and host settings off
# (DROIDUIN_HOST=none). The app runs headless with its log (`run --log`, so its processes
# have names), started by this script (its PID is the only one this script ends, if the stop
# failed).
#
# The hub opens at the Monitor page (`--page monitor`): it samples, the app's row shows it
# running with nonzero memory (the hub logs each running app's processes and memory); the
# list then shows only the running apps (kept in settings.toml); the row opens to its
# processes and graphs; the row's Force stop (after the confirmation) ends
# the app (the run exits with 143) and the page then counts no app running. Leaving the page
# stops the sampling. Screenshots in target/hub-tests/monitor/.
#
# The hub and the app get a private D-Bus session with no service activation
# (tests/hub/bus.conf), and runtime dirs of their own (the hub's is wl-inject's). Skips when cage is missing. Not part
# of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
if [ -z "${HUB_MONITOR_SESSION:-}" ]; then
    HUB_MONITOR_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p wl-inject
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/exits/build.sh > /dev/null

root=$PWD/target/hub-tests/monitor
rm -rf "$root" && mkdir -p "$root/prefix/system" "$root/config" "$root/config-dirs"
ln -s "$PWD/target/framework" "$root/prefix/system/framework"
rt=/run/user/$(id -u)/droiduin-hub-monitor-$$
mkdir -m 700 "$rt"
env_vars="DROIDUIN_HOST=none DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg \
    XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs"
# shellcheck disable=SC2086 # env_vars is a list of assignments
env $env_vars target/debug/droiduin install tests/apks/exits/build/exits.apk > "$root/install.log" 2>&1
log=$root/prefix/log/com.example.exits.log
app=
trap '[ -z "$app" ] || kill -KILL $app 2> /dev/null || true; rm -rf "$rt"' EXIT

fail() {
    echo "FAIL: $1" >&2
    exit 1
}

# shellcheck disable=SC2086 # env_vars is a list of assignments
env -u WAYLAND_DISPLAY -u DISPLAY $env_vars XDG_RUNTIME_DIR="$rt" target/debug/droiduin run --log com.example.exits \
    > "$root/run.out" 2>&1 &
app=$!
i=0
# Its main process is up (the supervisor's line; the launcher's own lines stay out of the log
# by default).
until grep -q '^I/droiduin: process com.example.exits started' "$log" 2> /dev/null; do
    i=$((i + 1))
    [ $i -lt 1200 ] || fail "the app did not start; output: $(tail -n 5 "$root/run.out")"
    sleep 0.05
done

# Coordinates: the list's Running choice at (988,260); the app's row (the first, by CPU) at
# (600,375); opened, its Force stop at (620,412); the confirmation's Force stop at (711,189);
# Apps in the sidebar at (60,73).
cat > "$root/steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: monitor: com.example.exits runs, [0-9]+ processes, [1-9][0-9]* bytes" 60000
wait-log "^hub: monitor: 1 apps running"
wait 2500
screenshot $root/running.png
click 988 260
wait-log "^hub: monitor: rows = running$"
wait 500
screenshot $root/running-only.png
click 600 375
wait 1500
screenshot $root/open.png
click 620 412
wait 600
screenshot $root/confirm.png
click 711 189
wait-log "^hub: monitor: force stopping com.example.exits$"
wait-log "^hub: monitor: droiduin stop com.example.exits: Ok" 30000
wait-log "^hub: monitor: 0 apps running" 10000
wait 300
screenshot $root/stopped.png
click 60 73
wait-log "^hub: monitor paused$"
EOF
# shellcheck disable=SC2086 # env_vars is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/hub.log" --script "$root/steps" -- \
    env $env_vars DBUS_SESSION_BUS_ADDRESS="$DBUS_SESSION_BUS_ADDRESS" \
    target/debug/droiduin-hub --page monitor || {
    echo "FAIL: wl-inject failed; hub log:" >&2
    grep '^hub:\|panicked' "$root/hub.log" >&2 || true
    exit 1
}
i=0
while kill -0 "$app" 2> /dev/null; do
    i=$((i + 1))
    [ $i -lt 200 ] || fail "the app still runs"
    sleep 0.05
done
code=0
wait "$app" || code=$?
app=
[ "$code" = 143 ] || fail "the run exited with $code, want 143"
grep -qx 'hub_monitor_rows = "running"' "$root/prefix/data/system/settings.toml" ||
    fail "settings.toml lacks hub_monitor_rows"
echo "ok: hub monitor (a running app's row with its memory, opened, force stopped)"
