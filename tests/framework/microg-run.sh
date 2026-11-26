#!/bin/sh
# Opt-in end-to-end test of real microG (the release the hub's Components page pins), offline.
# The APKs are never committed: they are looked for in $DROIDUIN_MICROG_APKS (default
# target/microg-dl, as the pinned file names) and the test skips without them; pass --fetch
# to download them from microG's GitHub release (checked against their SHA-256).
#
# microG checks in with Google on its own, so everything after the download runs in a new
# network namespace with no interface but a down loopback, with the host resolver's sockets
# (systemd-resolved, avahi, nscd) hidden: no route to Google, no name lookups. The test
# checks that before starting anything and fails otherwise. Nothing signs in.
#
# In a fresh prefix: installs GmsCore and the Companion as the Components page does
# (--installer droiduin-component, microG's own certificate), then
# - opens microG's Self-Check in a headless cage (tools/wl-inject) and reads its results from
#   the view dump: signature spoofing, both packages installed with the right signature,
#   the permissions it asks for, battery optimizations (the legacy Services Framework,
#   GsfProxy, isn't part of the release and is reported missing, as on a phone without it);
# - a client app (tests/apks/gmsclient) speaking Google Play services' binder protocol binds
#   microG's Clearcut logger service (which starts microG in the background through
#   droiduin-system), calls IGmsServiceBroker.getService and gets the API's binder back in
#   IGmsCallbacks.onPostInitComplete, from microG's uid;
# - the same client reads the Gservices provider (content://com.google.android.gsf.gservices):
#   a value stored in microG's gservices database (as check-in would store it) comes back for
#   its prefix, and an unknown prefix gives null, as microG answers.
# Startup and binding times are printed.
set -eu
cd "$(dirname "$0")/../.."

dl=${DROIDUIN_MICROG_APKS:-$PWD/target/microg-dl}
release=https://github.com/microg/GmsCore/releases/download/v0.3.18.252432
gms=com.google.android.gms-252432036.apk
gms_sha=1094fa60ace2367ac52bd08d1bd4f33fa8144ba930e355121b28234b8ebbf382
vending=com.android.vending-84022636.apk
vending_sha=3f1bde2f72bca746fbb53b61a32c2a85fcb026f886ee96d6fe9a05de9a6c6d5b

if [ -z "${DROIDUIN_MICROG_OFFLINE:-}" ]; then
    for f in "$gms:$gms_sha" "$vending:$vending_sha"; do
        apk=$dl/${f%%:*}
        if [ ! -f "$apk" ]; then
            if [ "${1:-}" != "--fetch" ]; then
                echo "skip: microg-run ($apk missing; run with --fetch to download microG)"
                exit 0
            fi
            mkdir -p "$dl"
            curl -sSfL --retry 3 -o "$apk.part" "$release/${f%%:*}"
            mv "$apk.part" "$apk"
        fi
        echo "${f#*:}  $apk" | sha256sum -c --quiet
    done
    # Build before going offline (cargo may fetch crates).
    [ -f target/framework/framework.jar ] || sh framework/build.sh
    [ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
    [ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
    sh tests/apks/gmsclient/build.sh > /dev/null
    sh tests/build.sh -p droiduin -p system -p wl-inject
    empty=$PWD/target/framework-tests/microg-run-empty
    mkdir -p "$empty"
    # Root in a new user namespace to make the network namespace and hide the resolver
    # sockets, then back to this user's ids in a nested one (droiduin's sandbox maps them).
    exec unshare --user --map-root-user --net --mount sh -c '
        for d in /run/systemd/resolve /run/avahi-daemon /run/nscd /var/run/nscd; do
            if [ -d "$d" ]; then mount --bind "$0" "$d"; fi
        done
        exec unshare --user --map-user="$1" --map-group="$2" \
            env DROIDUIN_MICROG_OFFLINE=1 DROIDUIN_MICROG_APKS="$3" sh "$4"' \
        "$empty" "$(id -u)" "$(id -g)" "$dl" "$0"
fi

# Offline from here: only a loopback interface, and no host name resolves.
if [ "$(awk 'NR > 2 { sub(":", "", $1); print $1 }' /proc/self/net/dev)" != lo ]; then
    echo "FAIL: not isolated: network interfaces $(awk 'NR > 2 { print $1 }' /proc/self/net/dev)" >&2
    exit 1
fi
if getent hosts android.googleapis.com > /dev/null 2>&1; then
    echo "FAIL: not isolated: android.googleapis.com resolves" >&2
    exit 1
fi

# Detailed logs: the checks read Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1 DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
t=$PWD/target/framework-tests/microg-run
rm -rf "$t" && mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's. A short path (socket
# paths under it, and wl-inject's own runtime dir, must fit in sun_path): the gate's per-step
# dir, else a private one in the user's runtime dir, removed at exit.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    XDG_RUNTIME_DIR=$(mktemp -d "${XDG_RUNTIME_DIR:-/tmp}/droiduin-microg.XXXXXX")
    export XDG_RUNTIME_DIR
    trap 'rm -rf "$XDG_RUNTIME_DIR"' EXIT
fi
fw=$PWD/target/framework
d=target/debug/droiduin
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

for apk in "$DROIDUIN_MICROG_APKS/$gms" "$DROIDUIN_MICROG_APKS/$vending"; do
    $d install --installer droiduin-component --framework "$fw" "$apk" > "$t/install.log" 2>&1 || {
        echo "FAIL: installing $apk:" >&2
        cat "$t/install.log" >&2
        exit 1
    }
done
$d install --framework "$fw" tests/apks/gmsclient/build/gmsclient.apk > /dev/null 2>&1

# Self-Check (density 1 at 480x1000: every result fits the first layout's dump).
cat > "$t/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 120000
wait 1000
screenshot $t/selfcheck.png
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 480x1000 --log "$t/selfcheck.log" --script "$t/steps" -- \
    $d run --framework "$fw" -J-Ddroiduin.density=1 -J-Ddroiduin.dump_views=2 \
    com.google.android.gms --component 'org.microg.gms.ui.SelfCheckFragment$AsActivity' || {
    echo "FAIL: wl-inject failed; microG log:" >&2
    grep -v '\[INFO\]' "$t/selfcheck.log" >&2 || true
    exit 1
}
# "<name> <checked|unchecked>" per result, in order.
results=$(awk '
    / app:id\/self_check_name / { sub(/^[^"]*"/, ""); sub(/"$/, ""); name = $0 }
    / app:id\/self_check_result / { print name, ($0 ~ / checked / ? "checked" : "unchecked") }
    ' "$t/selfcheck.log")
check "self-check" "System spoofs signature: checked
microG Services installed: checked
microG Services has correct signature: checked
microG Companion / Play Store installed: checked
microG Companion / Play Store has correct signature: checked
microG Services Framework installed: unchecked
Permission to android.permission.ACCESS_COARSE_LOCATION: checked
Permission to android.permission.ACCESS_FINE_LOCATION: checked
Permission to android.permission.ACCESS_BACKGROUND_LOCATION: checked
Permission to android.permission.READ_EXTERNAL_STORAGE: checked
Permission to android.permission.WRITE_EXTERNAL_STORAGE: checked
Permission to android.permission.GET_ACCOUNTS: checked
Permission to android.permission.POST_NOTIFICATIONS: checked
Permission to android.permission.READ_PHONE_STATE: checked
Permission to android.permission.RECEIVE_SMS: checked
Permission to android.permission.SYSTEM_ALERT_WINDOW: unchecked
Permission to interact with work profile: checked
Battery optimizations ignored: checked" "$results"

# A Gservices value, as check-in would store it, in microG's database (its schema, version 3,
# as its gservices DatabaseHelper creates it on first use).
db=$t/prefix/data/data/com.google.android.gms/databases
mkdir -p "$db"
sqlite3 "$db/gservices.db" "
    CREATE TABLE IF NOT EXISTS main (name TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS overrides (name TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS saved_system (name TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS saved_secure (name TEXT PRIMARY KEY, value TEXT);
    PRAGMA user_version = 3;
    INSERT INTO main VALUES ('droiduin:test', '1');"

log=$(timeout 300 $d run --framework "$fw" -J-Ddroiduin.headless=1 com.example.gmsclient 2>&1) || {
    echo "FAIL: the client exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
echo "$log" > "$t/client.log"
check client "D/GmsClient: bind true
D/GmsClient: connected com.google.android.gms/org.microg.gms.clearcut.ClearcutLoggerService
D/GmsClient: broker com.google.android.gms.common.internal.IGmsServiceBroker remote=true
D/GmsClient: clearcut onPostInitComplete 0 com.google.android.gms.clearcut.internal.IClearcutLoggerService from=[com.google.android.gms] remote=true
D/GmsClient: gservices droiduin: [name, value] droiduin:test=1
D/GmsClient: gservices missing: null
D/GmsClient: done" "$(echo "$log" | grep '^D/GmsClient: ' || true)"

if [ $fail != 0 ]; then
    echo "logs: $t/selfcheck.log $t/client.log $t/prefix/log/" >&2
    exit 1
fi
grep -h -e '^I/Launcher: Resumed' "$t/selfcheck.log" | sed 's/^/  /'
echo "$log" | grep -e '^I/GmsClient: ' | sed 's/^/  /'
echo "ok: microg-run (self-check, GMS service broker round trip, Gservices provider; offline)"
