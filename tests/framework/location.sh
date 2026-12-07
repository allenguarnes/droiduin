#!/bin/sh
# android.location over GeoClue, never on the system bus: starts a private dbus-daemon (no
# service directories, so nothing can be activated on it) and the fake GeoClue
# (crates/dbus-lite/examples/fake_geoclue.rs), points DROIDUIN_GEOCLUE_BUS at it, and runs
# the location test APKs: the fine one (gps, exact level) and the coarse-only one (network,
# city level) each get a fix through their listener (a gps one with the GNSS provider's
# satellites extra), remove it (GeoClue client stopped), and
# get their last and current location. A run on the bus without GeoClue (no location service)
# checks that there are then no enabled providers and no last location, that a request gets
# nothing, and that the location settings the app then starts for a result (what microG's
# "turn on device location" dialog does on OK) answer at once with RESULT_CANCELED and location
# still off, open the hub's Privacy page, and tell the desktop once why, through a fake
# notification server (crates/dbus-lite/examples/fake_notifications.rs). Each run logs the
# states microG's location settings check reads; with a location service, or the stand-in
# place, they are all on, so that check passes without a dialog. Those runs have location set
# to Allow (real data); with the default (Allow privately without asking) the apps get the
# stand-in place instead, at fine and coarse accuracy, the answer is stored, and taking the
# permission back while the app runs stops it.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/location/build.sh > /dev/null
sh tests/build.sh
sh tests/build.sh -p dbus-lite --example fake_geoclue
sh tests/build.sh -p dbus-lite --example fake_notifications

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

# $1: APK; the rest: more run options.
run() {
    apk=$1
    shift
    DROIDUIN_ROOT=$root/prefix-$apk timeout 120 target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.headless=1 "$@" "$apks/$apk.apk"
}

# Sets prefix $1's permissions file to the rest of the arguments, one line each.
permissions() {
    p=$root/prefix-$1/data/system
    shift
    mkdir -p "$p"
    printf '%s\n' "$@" > "$p/permissions.toml"
}

# Location is Allow (real data) for the GeoClue runs.
permissions location '[app."com.example.location"]' 'location = "allow"'
permissions location-coarse '[app."com.example.location.coarse"]' 'location = "allow"'

dbus-daemon --config-file="$root/bus.conf" --nofork > "$root/bus.log" 2>&1 &
pids="$pids $!"
i=0
until dbus-send --bus="$addr" --print-reply --dest=org.freedesktop.DBus /org/freedesktop/DBus \
    org.freedesktop.DBus.GetId > /dev/null 2>&1; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "private bus did not start"
    sleep 0.1
done

# No location service: GeoClue is not on the bus, nothing is enabled.
DBUS_SESSION_BUS_ADDRESS=$addr target/debug/examples/fake_notifications > "$root/notices.log" 2>&1 &
pids="$pids $!"
wait_for "$root/notices.log" '^ready$'
DROIDUIN_GEOCLUE_BUS=$addr DROIDUIN_NOTIFICATIONS_BUS=$addr run location -J-Ddroiduin.hub=/bin/true \
    > "$root/none.log" 2>&1 || fail "run without GeoClue exited nonzero"
same none "D/Location: providers all=[passive, network, fused, gps] enabled=[] location=false
D/Location: best=null last=null
D/Location: distance=340895 bearing=-29.53 convert=48:51:30.24
D/Location: states gps=false network=false fine=true coarse=true
D/Location: settings result=0 location=false
D/Location: done" "$(grep '^D/Location: ' "$root/none.log")"
grep -q '^I/HostIntents: Opening hub page privacy with /bin/true$' "$root/none.log" ||
    fail "the location settings did not open the hub's Privacy page"
wait_for "$root/notices.log" '^Notify '
same notice "summary=Location Test gets no location body=Location Test is allowed your real location, but this computer has no location service. Choose Allow privately in Droiduin Hub to give it your custom location." \
    "$(grep '^Notify ' "$root/notices.log" | sed 's/.* summary=/summary=/; s/ actions=.*//')"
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
D/Location: states gps=true network=true fine=true coarse=true
D/Location: requested gps
D/Location: fix gps $fix satellites=0
D/Location: last gps $fix satellites=0
D/Location: current gps $fix satellites=0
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
D/Location: states gps=false network=true fine=false coarse=true
D/Location: requested network
D/Location: fix network $fix satellites=none
D/Location: last network $fix satellites=none
D/Location: current network $fix satellites=none
D/Location: done"
kill "$(echo $pids | awk '{print $1}')"

# Allow privately (the default): the stand-in place, without GeoClue. The fine app gets the
# place set in the permissions file, the coarse one the default place on a 2 km grid.
# Fix times are now, so they are masked.
masked() {
    grep '^D/Location: ' "$root/$1.log" | sed 's/time=[0-9]*/time=T/; s/et=+[0-9]*ms/et=T/'
}
unset DROIDUIN_GEOCLUE_BUS
# A first run creates its AOT cache in a detached process: let it finish before deleting.
for lock in "$root"/prefix-location*/data/app/*/aot.lock; do
    [ -e "$lock" ] && flock "$lock" true
done
rm -rf "$root/prefix-location" "$root/prefix-location-coarse"
permissions location '[default]' 'stand_in_location = "35.6812,139.7671"'
run location -J-Dlocation.stay=1 > "$root/private.log" 2>&1 &
app=$!
pids="$pids $app"
wait_for "$root/private.log" '^D/Location: done'
standin='35.6812,139.7671 acc=10 alt=none speed=false bearing=false time=T'
same private "D/Location: providers all=[passive, network, fused, gps] enabled=[passive, network, fused, gps] location=true
D/Location: best=fused last=Location[gps 35.681200,139.767100 hAcc=10.0 et=T {Bundle[{satellites=0, maxCn0=0, meanCn0=0}]}]
D/Location: distance=340895 bearing=-29.53 convert=48:51:30.24
D/Location: states gps=true network=true fine=true coarse=true
D/Location: requested gps
D/Location: fix gps $standin satellites=0
D/Location: last gps $standin satellites=0
D/Location: current gps $standin satellites=0
D/Location: done" "$(masked private)"
toml=$root/prefix-location/data/system/permissions.toml
grep -q '^declared = "location notifications"$' "$toml" || fail "declared groups not stored"
grep -q '^location = "private"$' "$toml" || fail "the default answer was not stored"
# Don't allow, written while it runs (as the hub does): the app stops.
sed -i 's/^location = "private"$/location = "deny"/' "$toml"
i=0
while kill -0 "$app" 2> /dev/null; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "the app kept running after its location permission was revoked"
    sleep 0.1
done
grep -q '^I/Permissions: Permission location revoked; stopping the app' "$root/private.log" ||
    fail "no revoke message"

run location-coarse > "$root/private-coarse.log" 2>&1 || fail "coarse stand-in run failed"
standin='48.8600,2.3600 acc=2000 alt=none speed=false bearing=false time=T'
same private-coarse "D/Location: providers all=[passive, network, fused, gps] enabled=[passive, network, fused] location=true
D/Location: best=fused last=Location[network 48.860000,2.360000 hAcc=2000.0 et=T]
D/Location: distance=340895 bearing=-29.53 convert=48:51:30.24
D/Location: states gps=false network=true fine=false coarse=true
D/Location: requested network
D/Location: fix network $standin satellites=none
D/Location: last network $standin satellites=none
D/Location: current network $standin satellites=none
D/Location: done" "$(masked private-coarse)"
echo "ok: location (no location service: settings result and notice; fine at exact level, coarse at city level, stand-in place, revoke)"
