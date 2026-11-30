#!/bin/sh
# End-to-end Contacts Storage (framework/contacts-provider, AOSP's ContactsProvider2 and
# CallLogProvider): the preinstalled package com.android.providers.contacts serves
# com.android.contacts and call_log to every app from its databases in its own process,
# through droiduin-system. Installs contacts-a (writing as the sync adapter of its own local
# accounts) and contacts-b (another app holding READ_CONTACTS and READ_CALL_LOG only) into a
# fresh prefix, which gets no Contacts Storage while they aren't allowed their contacts and
# call log (allowed privately, each has stores of its own, tests/framework/private-contacts.sh),
# then both allowed (Allow: the shared store), which installs it at contacts-b's start, then:
# - contacts-b, sandboxed, starts first: the package is installed and enabled, both
#   authorities resolve to it with their read permissions, writes are refused (no
#   WRITE_CONTACTS), the database file is out of its reach, and it observes the contacts;
# - contacts-a writes, in one batch, Ada Lovelace in two accounts (same name and email) with a
#   phone number and a photo, and Charles Babbage: Contacts Storage joins the two Ada raw
#   contacts into one contact (aggregation); the sync adapter's rows are clean, an app's edit
#   marks its raw contact dirty; then it logs a call;
# - contacts-b's observer hears the change (Contacts Storage notifies its root URI) and it reads
#   the other app's data: the joined contact, a phone lookup by a differently formatted number
#   (PHONE_NUMBERS_EQUAL), an email lookup, a name filter (the search index), the address book
#   index labels, the display photo (a file of the photo store) and the thumbnail, and the call;
# - with its contacts permission denied, contacts-b is refused reads;
# - the databases and the photo store are the provider's own, under the prefix;
# - Contacts Storage set no alarm (no periodic job): once the apps and it exited idle, the
#   broker exits too (it stays while any alarm is set).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Detailed logs: the broker logs the alarms it is given.
export DROIDUIN_VERBOSE=1
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/ContactsProvider.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/ContactsProvider.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/contacts-a/build.sh > /dev/null
sh tests/apks/contacts-b/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/contacts
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own). A short path: socket paths under it must fit in sun_path.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    export XDG_RUNTIME_DIR="$PWD/target/con-rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/contacts-a/build/contacts-a.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/contacts-b/build/contacts-b.apk > /dev/null 2>&1
storages() {
    cut -f1,7 "$DROIDUIN_ROOT/data/system/packages.list" 2> /dev/null | grep '^com.android.providers' || true
}
not_allowed=$(storages)
# The user allows both their contacts and call log (the shared stores).
for app in com.example.contacts.a com.example.contacts.b; do
    printf '[app."%s"]\ncontacts = "allow"\ncall_log = "allow"\n' $app \
        >> "$DROIDUIN_ROOT/data/system/permissions.toml"
done

fail=0
bpid=""
trap '[ -z "$bpid" ] || kill "$bpid" 2> /dev/null || true' EXIT
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}

check "not allowed: no storage" "" "$not_allowed"

timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.contacts.b > "$t/b.log" 2>&1 &
bpid=$!
for _ in $(seq 120); do
    grep -q '^D/ContactsB: ready' "$t/b.log" && break
    kill -0 "$bpid" 2> /dev/null || break
    sleep 0.5
done
check "preinstalled" "com.android.providers.contacts	droiduin-preinstalled" "$(storages)"
check "contacts-b ready" "D/ContactsB: storage enabled=true provider=com.android.providers.contacts,android.permission.READ_CONTACTS calls=com.android.providers.contacts,android.permission.READ_CALL_LOG contacts=0 write=SecurityException type=vnd.android.cursor.dir/contact db=false
D/ContactsB: ready" "$(grep -e '^D/ContactsB: storage' -e '^D/ContactsB: ready' "$t/b.log")"

timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.contacts.a > "$t/a.log" 2>&1 || {
    echo "FAIL: contacts-a exited nonzero:" >&2
    cat "$t/a.log" >&2
    exit 1
}
check "contacts-a" "D/ContactsA: wrote contacts=2 raw=3 joined=true dirty=0,1 call=true
D/ContactsA: done" "$(grep '^D/ContactsA: ' "$t/a.log")"

for _ in $(seq 240); do
    kill -0 "$bpid" 2> /dev/null || break
    sleep 0.5
done
if kill -0 "$bpid" 2> /dev/null; then
    echo "FAIL: contacts-b still runs" >&2
    fail=1
    kill "$bpid"
fi
wait "$bpid" 2> /dev/null || true
bpid=""
check "contacts-b" "D/ContactsB: observed content://com.android.contacts self=false contacts=2 raw=2 phone=Ada Lovelace email=Ada Lovelace filter=Charles B. Babbage index=A:1,C:1 photo=256,96
D/ContactsB: call 6502530000,42,1
D/ContactsB: done" "$(grep -e '^D/ContactsB: observed' -e '^D/ContactsB: call' \
    -e '^D/ContactsB: done' -e '^D/ContactsB: timeout' "$t/b.log")"

# Don't allow: reads are refused.
printf '[app."com.example.contacts.b"]\ncontacts = "deny"\n' >> "$DROIDUIN_ROOT/data/system/permissions.toml"
timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.contacts.b > "$t/b-denied.log" 2>&1 || true
check "denied" "D/ContactsB: storage enabled=true read=SecurityException" \
    "$(grep '^D/ContactsB: ' "$t/b-denied.log")"

data=$DROIDUIN_ROOT/data/data/com.android.providers.contacts
for f in databases/contacts2.db databases/profile.db databases/calllog.db; do
    [ -s "$data/$f" ] || { echo "FAIL: no Contacts Storage database at $data/$f" >&2; fail=1; }
done
[ -n "$(find "$data/files/photos" -type f 2> /dev/null)" ] ||
    { echo "FAIL: no display photo in $data/files/photos" >&2; fail=1; }

# The pid of this prefix's broker, if it runs.
broker() {
    for p in /proc/[0-9]*; do
        [ "$(cat "$p/comm" 2> /dev/null)" = droiduin-system ] &&
            tr '\0' '\n' < "$p/environ" 2> /dev/null | grep -qxF "DROIDUIN_ROOT=$DROIDUIN_ROOT" &&
            echo "${p#/proc/}"
    done
    return 0
}
for _ in $(seq 180); do
    [ -n "$(broker)" ] || break
    sleep 0.5
done
if [ -n "$(broker)" ]; then
    echo "FAIL: droiduin-system still runs after Contacts Storage's use" >&2
    fail=1
    $d stop com.android.providers.contacts > /dev/null 2>&1 || true
fi
check "no alarm" "" "$(grep 'sets an alarm' "$DROIDUIN_ROOT/log/droiduin-system.log")"

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e ContactsA -e ContactsB -e ContactsProvider -e CallLogProvider -e AppThread \
            -e droiduin-system -e Exception -e '^W/' -e '^E/' "$f" | head -60 >&2 || true
    done
    exit 1
fi
echo "contacts: all checks passed"
