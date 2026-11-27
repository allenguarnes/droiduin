#!/bin/sh
# End-to-end sync manager (droiduin.app.SyncManager behind ContentResolver's sync methods) with
# a test app (tests/apks/sync) that has an authenticator for its own account type and a sync
# adapter for its provider's authority, in a fresh prefix (droiduin-system's account store,
# secrets in the 0600 file fallback):
# - the adapter is found from its service's sync-adapter meta-data; before any setting the
#   account's syncability is unknown (-1), master sync on, automatic sync off, and an authority
#   without an adapter not syncable (0);
# - adding the account runs an initialization sync, which the auto-initializing adapter
#   answers by marking the account syncable without performing a sync;
# - with automatic sync off a requested sync doesn't run, a manual one does: on a
#   SyncAdapterThread, with a client of the authority's provider, active (isSyncActive,
#   getCurrentSyncs) while it runs; turning automatic sync on syncs;
# - notifyChange schedules an upload sync (pending, canceled by cancelSync), not without
#   syncToNetwork; a soft error leaves a retry pending, a hard error doesn't; with the master
#   switch off nothing syncs, turning it on syncs; periodic syncs are kept per extras, at
#   least 15 minutes apart, and refuse manual extras; status listeners hear settings,
#   pending and active changes;
# - a second run (a new process) reads the settings back from the app's .droiduin_sync, and an
#   account added while it runs gets its initialization sync.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_KEYRING=file
# Apps the broker starts inherit its environment: never a window on the desktop, never the
# desktop's session bus.
unset WAYLAND_DISPLAY DISPLAY DBUS_SESSION_BUS_ADDRESS DROIDUIN_KEYRING_BUS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/sync/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/sync
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    export XDG_RUNTIME_DIR="$PWD/target/sync-rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/sync/build/sync.apk > /dev/null 2>&1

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
# run <log>: the app's lines (tag Sync) and errors.
run() {
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 com.example.sync \
        > "$t/$1.log" 2>&1 || {
        echo "FAIL: run $1 exited nonzero:" >&2
        cat "$t/$1.log" >&2
        exit 1
    }
}

run first
check first "D/Sync: adapters com.example.sync.items/com.example.sync visible true uploads true parallel false always false
D/Sync: before syncable -1 master true auto false unknown authority 0
D/Sync: added true initialized true performed 0
D/Sync: auto off: performed 0 pending false
D/Sync: manual: active true current 1 com.example.sync.items true ended true performed 1 thread SyncAdapterThread-N provider true tag manual upload false
D/Sync: auto on: synced true auto true thread SyncAdapterThread-N provider true tag null upload false
D/Sync: change: upload pending true canceled true without syncToNetwork false
D/Sync: errors: soft true retry pending true hard true retry pending false
D/Sync: master: off performed 4 on synced true master true
D/Sync: periodic [900 1][7200 0] after remove [7200 0]
D/Sync: periodic manual refused
D/Sync: listener heard 7" \
    "$(grep -e '^D/Sync: ' -e '^E/' "$t/first.log")"
# The sync manager's own lines: what ran, never the account's name.
check "sync log" "I/SyncManager: Syncing com.example.sync.items (com.example.sync account) (initialization)
I/SyncManager: Synced com.example.sync.items (com.example.sync account): done
I/SyncManager: Syncing com.example.sync.items (com.example.sync account)" \
    "$(grep '^I/SyncManager: ' "$t/first.log" | sed 's/ in [0-9]* ms$//' | head -3)"

settings="$DROIDUIN_ROOT/data/data/com.example.sync/.droiduin_sync"
check "settings file" "master	1
authority	com.example.sync	sam	com.example.sync.items	1	1" \
    "$(grep -e '^master' -e "^authority	com.example.sync	sam	" "$settings")"

run second
check second "D/Sync: kept: master true syncable 1 auto true periodic [7200 0]
D/Sync: added tia initialized true auto false performed 0" \
    "$(grep -e '^D/Sync: ' -e '^E/' "$t/second.log")"

[ "$fail" = 0 ] || exit 1
echo "sync: ok"
