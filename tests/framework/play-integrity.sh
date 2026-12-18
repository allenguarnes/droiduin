#!/bin/sh
# End-to-end proof of the Play Integrity component (tests/framework/play-integrity.sh): with
# the external component installed (`droiduin component install droiduin-integrity
# $DROIDUIN_INTEGRITY_ARCHIVE`, the archive ~/Projects/droiduin-integrity/package.sh makes), an app
# binds Play Integrity's express service through com.android.vending and gets a locally
# minted token whose pinned-JWS payload reports evaluationType BASIC and the verified-boot
# verdict true — MEETS_BASIC_INTEGRITY. tests/apks/integrity is the client: it binds twice,
# once naming microG's service class explicitly and once with only the bind action plus
# setPackage, to show both broker paths (crates/system Packages::resolve with
# droiduin.overlay, H1) reach the component. Without the component no bind resolves (vending
# and microG are not installed here); after `droiduin component remove droiduin-integrity` the
# same binds refuse again. Skips (exit 0) when DROIDUIN_INTEGRITY_ARCHIVE is not set.
#
# Isolation (AGENTS.md §5): own prefix (DROIDUIN_ROOT + XDG_DATA_HOME under target/), own
# short runtime dir, a private D-Bus with no service directories (tests/hub/bus.conf), head
# apps (DROIDUIN_HOST=none), kill only PIDs this script started.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/integrity/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/play-integrity
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own; a short path, so socket paths under it fit in sun_path).
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    export XDG_RUNTIME_DIR="$PWD/target/pi"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
# A private session bus (no servicedir, no standard_session_servicedirs) so no desktop
# service can start on it with this test's environment.
sed 's|<listen>.*</listen>|<listen>unix:path='"$XDG_RUNTIME_DIR"'/bus</listen>|' \
    tests/hub/bus.conf > "$t/bus.conf"
dbus-daemon --config-file="$t/bus.conf" --nofork > "$t/bus.log" 2>&1 &
bus_pid=$!
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/bus"
# Full logs for every app for the next hour, as the hub's switch sets them: the checks read
# the background services' logs. Background processes exit after 3 s idle, not 30 s.
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "max_empty_time_millis=3000" \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
d="target/debug/droiduin"
# `droiduin component install` takes the prefix's own framework, like the hub's installs.
out=$(timeout 300 $d setup --framework target/framework 2>&1) || {
    echo "FAIL: setup exited nonzero:" >&2
    echo "$out" >&2
    exit 1
}

fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}
# stopped <package>: waits until no process of it runs (its launch lock is free).
stopped() {
    lock="$DROIDUIN_ROOT/data/data/$1/.droiduin_launch.lock"
    for _ in $(seq 600); do
        flock -n "$lock" true && return 0
        sleep 0.1
    done
    echo "FAIL: $1 still runs" >&2
    fail=1
    return 1
}
# logged <package> <count> <grep pattern options...>: waits until the package's background
# logs have <count> matching lines; prints them.
logged() {
    pkg=$1 count=$2
    shift 2
    for _ in $(seq 600); do
        [ "$(cat "$DROIDUIN_ROOT/log/$pkg.log"* 2> /dev/null | grep -c "$@")" -ge "$count" ] && break
        sleep 0.1
    done
    cat "$DROIDUIN_ROOT/log/$pkg.log"* 2> /dev/null | grep "$@" | sort
}
# run <name>: the client app, headless; its "D/IntegrityClient:" lines go to <name>.client.
run() {
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.integrity --component com.example.integrity/.MainActivity \
        > "$t/$1.log" 2>&1 || {
        echo "FAIL: integrity client run $1 exited nonzero:" >&2
        cat "$t/$1.log" >&2
        fail=1
    }
    grep -e '^D/IntegrityClient: ' -e '^E/IntegrityClient: ' "$t/$1.log" > "$t/$1.client" || true
}
broker_of_prefix() {
    for p in $(pgrep -x droiduin-system || true); do
        if tr '\0' '\n' < "/proc/$p/environ" 2> /dev/null | grep -qx "DROIDUIN_ROOT=$DROIDUIN_ROOT"; then
            echo "$p"
        fi
    done
}
cleanup() {
    broker=$(broker_of_prefix)
    [ -z "$broker" ] || kill $broker 2> /dev/null || true
    kill "$bus_pid" 2> /dev/null || true
}

no_component="$(printf '%s\n' \
    'D/IntegrityClient: PI_BIND explicit NO_COMPONENT' \
    'D/IntegrityClient: PI_BIND setpackage NO_COMPONENT' \
    | sort)"

out=$(timeout 300 $d install --framework target/framework \
    tests/apks/integrity/build/integrity.apk 2>&1) || {
    echo "FAIL: installing the integrity client failed:" >&2
    echo "$out" >&2
    cleanup
    exit 1
}

# Phase 1: nothing answers Integrity binds without the component (vending and microG are not
# installed in this prefix), so both bind shapes refuse.
run first
check "no component: both binds refuse" "$no_component" "$(cat "$t/first.client" | sort)"
stopped com.example.integrity

if [ -z "${DROIDUIN_INTEGRITY_ARCHIVE:-}" ]; then
    cleanup
    echo "skip: DROIDUIN_INTEGRITY_ARCHIVE is not set (build the component archive with" \
        "~/Projects/droiduin-integrity/package.sh and re-run with it set)"
    exit 0
fi

out=$(timeout 300 $d component install droiduin-integrity \
    "$DROIDUIN_INTEGRITY_ARCHIVE" 2> "$t/install.err") || {
    echo "FAIL: component install exited nonzero:" >&2
    cat "$t/install.err" >&2
    cleanup
    exit 1
}
check "component install" "$(printf '%s\n' \
    'Installed dev.droiduin.playintegrity 1.0 (Droiduin Play Integrity), icon: none' \
    'Installed component droiduin-integrity 1.0')" "$out"
check "component install records the installer" "droiduin-component" \
    "$(awk -F'\t' '$1 == "dev.droiduin.playintegrity" { print $7 }' \
        "$DROIDUIN_ROOT/data/system/packages.list")"

# Phase 2: with the component, both bind shapes reach dev.droiduin.playintegrity's service
# (the broker prepends the overlay for explicit-component and setPackage binds alike) and
# each verifies a minted token: evaluationType BASIC, verified-boot verdict true.
run token
check "with component: both binds mint a verified basic-integrity token" "$(printf '%s\n' \
    'D/IntegrityClient: PI_BIND explicit TOKEN_OK' \
    'D/IntegrityClient: PI_BIND setpackage TOKEN_OK' \
    'D/IntegrityClient: PLAY_INTEGRITY_REPORT MEETS_BASIC_INTEGRITY' \
    'D/IntegrityClient: PLAY_INTEGRITY_REPORT MEETS_BASIC_INTEGRITY' \
    | sort)" "$(cat "$t/token.client" | sort)"
check "the component answered both binds" "2" \
    "$(logged dev.droiduin.playintegrity 2 -e '^I/PlayIntegrity: onBind com.google' | wc -l)"
stopped com.example.integrity
stopped dev.droiduin.playintegrity
# Removing the package clears its logs, so keep the component's answer for post-mortems.
cp "$DROIDUIN_ROOT"/log/dev.droiduin.playintegrity.log* "$t/" 2> /dev/null || true

# Phase 3: removing the component restores the honest failure.
out=$(timeout 300 $d component remove droiduin-integrity 2> "$t/remove.err") || {
    echo "FAIL: component remove exited nonzero:" >&2
    cat "$t/remove.err" >&2
    cleanup
    exit 1
}
check "component remove" "$(printf '%s\n' \
    'Uninstalled dev.droiduin.playintegrity' \
    'Removed component droiduin-integrity')" "$out"
if grep -q '^dev.droiduin.playintegrity	' "$DROIDUIN_ROOT/data/system/packages.list"; then
    echo "FAIL: the component's package is still installed" >&2
    fail=1
fi
run removed
check "after remove: both binds refuse again" "$no_component" \
    "$(cat "$t/removed.client" | sort)"
stopped com.example.integrity

cleanup

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e IntegrityClient -e PlayIntegrity -e AppThread -e Launcher \
            -e droiduin-system -e Exception -e '^W/' -e '^E/' "$f" | head -60 >&2 || true
    done
    exit 1
fi
echo "play-integrity.sh passed"
