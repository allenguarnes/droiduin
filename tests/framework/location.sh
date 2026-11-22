#!/bin/sh
# android.location over GeoClue, never on the system bus: starts a private dbus-daemon (no
# service directories, so nothing can be activated on it) and the fake GeoClue
# (crates/dbus-lite/examples/fake_geoclue.rs), points DROIDUIN_GEOCLUE_BUS at it, and runs
# the location test APKs: the fine one (gps, exact level) and the coarse-only one (network,
# city level) each get a fix through their listener, remove it (GeoClue client stopped), and
# get their last and current location. A run without the override checks that there are
# then no enabled providers and no last location.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/location/build.sh > /dev/null
cargo build -q
cargo build -q -p dbus-lite --example fake_geoclue

root=target/framework-tests/location
rm -rf "$root"
mkdir -p "$root"
apks=tests/apks/location/build

# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-location-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$root/bus.conf"

pids=
cleanup() {
    for pid in $pids; do
        kill "$pid" 2> /dev/null || true
    done
}
trap cleanup EXIT INT TERM

fail() {
    echo "FAIL: $1" >&2
    for f in "$root"/*.log; do
        echo "--- $f" >&2
        cat "$f" >&2
    done
    exit 1
}

# Waits (up to 30 s) until file $1 has a line matching $2.
wait_for() {
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 300 ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}

# Compares $2 (want) with $3 (got) for $1.
same() {
    if [ "$2" != "$3" ]; then
        printf '%s\n' "$2" > "$root/want-$1.txt"
        printf '%s\n' "$3" > "$root/got-$1.txt"
        diff -u "$root/want-$1.txt" "$root/got-$1.txt" >&2 || true
        fail "$1 differs"
    fi
}

run() {
    DROIDUIN_ROOT=$root/prefix-$1 timeout 120 target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.headless=1 "$apks/$1.apk"
}

# No override: GeoClue is never asked, nothing is enabled.
run location > "$root/none.log" 2>&1 || fail "run without GeoClue exited nonzero"
same none "D/Location: providers all=[passive, network, fused, gps] enabled=[] location=false
D/Location: best=null last=null
D/Location: distance=340895 bearing=-29.53 convert=48:51:30.24
D/Location: done" "$(grep '^D/Location: ' "$root/none.log")"

dbus-daemon --config-file="$root/bus.conf" --nofork > "$root/bus.log" 2>&1 &
pids="$pids $!"
i=0
until dbus-send --bus="$addr" --print-reply --dest=org.freedesktop.DBus /org/freedesktop/DBus \
    org.freedesktop.DBus.GetId > /dev/null 2>&1; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "private bus did not start"
    sleep 0.1
done
export DROIDUIN_GEOCLUE_BUS="$addr"

# $1: APK, $2: wanted fake GeoClue calls, $3: wanted app lines.
check() {
    target/debug/examples/fake_geoclue "$addr" > "$root/geoclue-$1.log" 2>&1 &
    fake=$!
    pids="$pids $fake"
    wait_for "$root/geoclue-$1.log" '^ready$'
    run "$1" > "$root/$1.log" 2>&1 || fail "$1 exited nonzero"
    wait_for "$root/geoclue-$1.log" '^Stop$'
    kill "$fake"
    wait "$fake" 2> /dev/null || true
    same "$1-geoclue" "$2" "$(grep -v '^ready$' "$root/geoclue-$1.log")"
    same "$1" "$3" "$(grep '^D/Location: ' "$root/$1.log")"
}

fix='48.8584,2.2945 acc=12 alt=35.5 speed=false bearing=false time=1700000000250'
check location "AvailableAccuracyLevel
GetClient
Set DesktopId=droiduin-com.example.location
Set RequestedAccuracyLevel=8
Start
GetAll Location
Stop" "D/Location: providers all=[passive, network, fused, gps] enabled=[passive, network, fused, gps] location=true
D/Location: best=fused last=null
D/Location: distance=340895 bearing=-29.53 convert=48:51:30.24
D/Location: requested gps
D/Location: fix gps $fix
D/Location: last gps $fix
D/Location: current gps $fix
D/Location: done"

check location-coarse "AvailableAccuracyLevel
GetClient
Set DesktopId=droiduin-com.example.location.coarse
Set RequestedAccuracyLevel=4
Start
GetAll Location
Stop" "D/Location: providers all=[passive, network, fused, gps] enabled=[passive, network, fused] location=true
D/Location: best=fused last=null
D/Location: distance=340895 bearing=-29.53 convert=48:51:30.24
D/Location: requested network
D/Location: fix network $fix
D/Location: last network $fix
D/Location: current network $fix
D/Location: done"
echo "ok: location (no GeoClue, fine at exact level, coarse at city level)"
