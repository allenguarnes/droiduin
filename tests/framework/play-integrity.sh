#!/bin/sh
# End-to-end proof of the Play Integrity component (tests/framework/play-integrity.sh): with
# the external component installed (`droiduin component install droiduin-integrity
# $DROIDUIN_INTEGRITY_ARCHIVE`, the archive the droiduin-integrity repository's package.sh
# makes), an app
# binds Play Integrity's express service through com.android.vending and gets a locally
# minted token whose pinned-JWS payload reports evaluationType BASIC and the verified-boot
# verdict true — MEETS_BASIC_INTEGRITY. tests/apks/integrity is the client: it binds twice,
# once naming microG's service class explicitly and once with only the bind action plus
# setPackage, to show both broker paths (crates/system Packages::resolve with
# droiduin.overlay, H1) reach the component. Without the component no bind resolves (vending
# and microG are not installed here); after `droiduin component remove droiduin-integrity` the
# same binds refuse again.
#
# With $DROIDUIN_INTEGRITY_ARCHIVE_MICROG also set, a fourth phase installs real microG (its
# release APKs, as tests/framework/microg-run.sh installs them: $DROIDUIN_MICROG_APKS, default
# target/microg-dl) and then the coexisting flavor, which claims only com.android.vending's
# Integrity actions: the install must succeed with microG's Play Store already installed, both
# bind shapes must still get the component's own token, and microG's packages must be
# untouched (the control proving microG keeps serving accounts and its own services).
# Skips (exit 0) when DROIDUIN_INTEGRITY_ARCHIVE is not set, and the microG phase alone when
# DROIDUIN_INTEGRITY_ARCHIVE_MICROG is not set or microG's APKs are missing.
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
        "the droiduin-integrity repository's package.sh and re-run with it set)"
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
    'Installed com.droiduin.integrity 1.1 (Droiduin Play Integrity), icon: none' \
    'Installed component droiduin-integrity 1.1')" "$out"
check "component install records the installer" "droiduin-component" \
    "$(awk -F'\t' '$1 == "com.droiduin.integrity" { print $7 }' \
        "$DROIDUIN_ROOT/data/system/packages.list")"

# Phase 2: with the component, both bind shapes reach com.droiduin.integrity's service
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
    "$(logged com.droiduin.integrity 2 -e '^I/PlayIntegrity: onBind com.google' | wc -l)"
stopped com.example.integrity
stopped com.droiduin.integrity
# Removing the package clears its logs, so keep the component's answer for post-mortems.
cp "$DROIDUIN_ROOT"/log/com.droiduin.integrity.log* "$t/" 2> /dev/null || true

# Phase 3: removing the component restores the honest failure.
out=$(timeout 300 $d component remove droiduin-integrity 2> "$t/remove.err") || {
    echo "FAIL: component remove exited nonzero:" >&2
    cat "$t/remove.err" >&2
    cleanup
    exit 1
}
check "component remove" "$(printf '%s\n' \
    'Uninstalled com.droiduin.integrity' \
    'Removed component droiduin-integrity')" "$out"
if grep -q '^com.droiduin.integrity	' "$DROIDUIN_ROOT/data/system/packages.list"; then
    echo "FAIL: the component's package is still installed" >&2
    fail=1
fi
run removed
check "after remove: both binds refuse again" "$no_component" \
    "$(cat "$t/removed.client" | sort)"
stopped com.example.integrity

# Phase 4: the coexisting flavor, with microG installed. Its release APKs are installed first
# as tests/framework/microg-run.sh installs them (`--installer droiduin-component`, microG's
# pinned certificate). The archive carries only com.droiduin.integrity, a package name of its
# own, so microG's occupied com.android.vending must not stop the install; its overlay claims
# only com.android.vending's two Integrity actions, so binds through the Play Store's package
# name land on the component while microG keeps its own packages.
if [ -z "${DROIDUIN_INTEGRITY_ARCHIVE_MICROG:-}" ]; then
    cleanup
    echo "skip: DROIDUIN_INTEGRITY_ARCHIVE_MICROG is not set (the coexisting flavor's archive;" \
        "build it with the droiduin-integrity repository's package.sh and re-run with it set)"
    exit 0
fi
dl=${DROIDUIN_MICROG_APKS:-$PWD/target/microg-dl}
gms=com.google.android.gms-252432036.apk
vending=com.android.vending-84022636.apk
for apk in "$gms" "$vending"; do
    [ -f "$dl/$apk" ] || {
        cleanup
        echo "skip: microG's release APK $dl/$apk is missing (tests/framework/microg-run.sh" \
            "--fetch downloads them)"
        exit 0
    }
done
for apk in "$gms" "$vending"; do
    out=$(timeout 900 $d install --installer droiduin-component --framework target/framework \
        "$dl/$apk" 2>&1) || {
        echo "FAIL: installing microG's $apk exited nonzero:" >&2
        echo "$out" >&2
        cleanup
        exit 1
    }
done
out=$(timeout 300 $d component install droiduin-integrity \
    "$DROIDUIN_INTEGRITY_ARCHIVE_MICROG" 2> "$t/install-microg.err") || {
    echo "FAIL: the coexisting flavor's component install exited nonzero (microG's packages" \
        "occupy com.android.vending and com.google.android.gms):" >&2
    cat "$t/install-microg.err" >&2
    cleanup
    exit 1
}
check "microG flavor install" "$(printf '%s\n' \
    'Installed com.droiduin.integrity 1.1 (Droiduin Play Integrity), icon: none' \
    'Installed component droiduin-integrity 1.1')" "$out"
# What the installed component claims: exactly the two Integrity actions against
# com.android.vending, nothing against com.google.android.gms (microG's own package name) and
# no account action, so no account bind can be redirected here.
check "microG flavor's overlay pairs" \
    "$(printf 'overlay\tcom.android.vending\t%s\noverlay\tcom.android.vending\t%s' \
        com.google.android.play.core.expressintegrityservice.BIND_EXPRESS_INTEGRITY_SERVICE \
        com.google.android.play.core.integrityservice.BIND_INTEGRITY_SERVICE)" \
    "$(grep '^overlay' "$DROIDUIN_ROOT/data/app/com.droiduin.integrity/components")"

# Both bind shapes, twice: the same client lines as phase 2, with microG's packages installed.
basic="$(printf '%s\n' \
    'D/IntegrityClient: PI_BIND explicit TOKEN_OK' \
    'D/IntegrityClient: PI_BIND setpackage TOKEN_OK' \
    'D/IntegrityClient: PLAY_INTEGRITY_REPORT MEETS_BASIC_INTEGRITY' \
    'D/IntegrityClient: PLAY_INTEGRITY_REPORT MEETS_BASIC_INTEGRITY' \
    | sort)"
run microg1
check "with microG: both binds mint a verified basic-integrity token (run 1)" "$basic" \
    "$(cat "$t/microg1.client" | sort)"
stopped com.example.integrity
run microg2
check "with microG: both binds mint a verified basic-integrity token (run 2)" "$basic" \
    "$(cat "$t/microg2.client" | sort)"
stopped com.example.integrity
check "the component answered all four binds" "4" \
    "$(logged com.droiduin.integrity 4 -e '^I/PlayIntegrity: onBind com.google' | wc -l)"

# The control: microG still owns its package names and answers for them. Each package's
# installed base.apk is the very release APK installed above (same SHA-256, so not replaced
# by ours) with the component installer, and microG's GmsCore index still declares its two
# account authenticators (com.google, com.google.work) — the services an account bind
# resolves to, which our overlay pairs above cannot claim. This is what "microG keeps
# serving accounts" means here: the package and authenticator microG installed are intact,
# and no overlay pair of the component names an account action.
for pair in "com.android.vending:$vending" "com.google.android.gms:$gms"; do
    pkg=${pair%%:*} apk=${pair#*:}
    check "$pkg is still microG's release APK, from the component installer" \
        "$(sha256sum "$dl/$apk" | cut -d' ' -f1)	droiduin-component" \
        "$(sha256sum "$DROIDUIN_ROOT/data/app/$pkg/base.apk" | cut -d' ' -f1)	$(awk -F'\t' \
            -v p="$pkg" '$1 == p { print $7 }' "$DROIDUIN_ROOT/data/system/packages.list")"
done
check "microG's account authenticators are still installed" "$(printf '%s\n' \
    com.google com.google.work)" "$(awk -F'\t' '$1 == "authenticator" { print $2 }' \
        "$DROIDUIN_ROOT/data/app/com.google.android.gms/components" | sort)"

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
