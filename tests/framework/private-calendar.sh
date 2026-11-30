#!/bin/sh
# End-to-end private calendars (droiduin.app.PrivateCalendar, framework/calendar-provider's
# PrivateStore): an app allowed its calendar ("Allow") uses Calendar Storage, the store
# allowed apps share; one allowed it privately ("Allow privately") a store of its own, run in
# its process over a database in its data dir. Two copies of tests/apks/calendar-c,
# com.example.calendar.c (Allow) and .d (Allow privately), in a fresh prefix:
# - lean: both installed, allowed privately by default, they get no Calendar Storage;
# - migration: permissions.toml as an earlier Droiduin wrote it (no version), where c's
#   "private" meant the shared store, reads as Allow (written back as version 2), which
#   brings Calendar Storage at c's start; d's answer, given after, is a real Allow privately;
# - d writes its calendar, an event and a reminder; c writes its own; each sees only its own
#   (other apps can't reach d's store, nor d the shared one), and d's database is in d's
#   data dir; `droiduin calendar` counts each app's calendars in each store;
# - d's reminder fires while d doesn't run: its own alarm, kept by droiduin-system, starts d
#   in the background, its store passes the reminder to d's receiver, which reads the alert;
# - switching d to Allow shows it the shared store (c's calendar), and back its own again:
#   nothing moved;
# - `droiduin calendar move` moves exactly d's calendar, with its events, to the shared store
#   (c then sees it, and d too once allowed) and back to d's private store, with counts;
# - uninstalling d removes its private store with its data.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/CalendarProvider.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/CalendarProvider.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/calendar-c/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/private-calendar
rm -rf "$t"
mkdir -p "$t"
export XDG_DATA_HOME="$t/xdg-data"
export DROIDUIN_ROOT="$t/prefix"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own). A short path: socket paths under it must fit in sun_path.
own_rt=""
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt="$PWD/target/pcal-rt"
    export XDG_RUNTIME_DIR="$own_rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
trap '[ -z "$own_rt" ] || rm -rf "$own_rt"' EXIT
d="target/debug/droiduin"
fw=target/framework
c=com.example.calendar.c
dd=com.example.calendar.d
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
storages() {
    cut -f1,7 "$DROIDUIN_ROOT/data/system/packages.list" 2> /dev/null | grep '^com.android.providers' || true
}
perms=$DROIDUIN_ROOT/data/system/permissions.toml
# answer <package> allow|private: the user's calendar answer for it (as the hub writes it).
answer() {
    sed -i "/^\[app.\"$1\"\]/,/^\[/ { /^calendar = /d }" "$perms"
    sed -i "/^\[app.\"$1\"\]/a calendar = \"$2\"" "$perms"
}
# idle <package>: waits for a background run of it (an alarm's) to end, so the next run is
# its own and not handed to that one.
idle() {
    lock=$DROIDUIN_ROOT/data/data/$1/.droiduin_launch.lock
    for _ in $(seq 120); do
        [ -e "$lock" ] || return 0
        flock -n -s "$lock" true 2> /dev/null && return 0
        sleep 0.5
    done
}
# app <package> <name> [run options]: runs it headless to its end, its log in $t/<name>.log;
# prints its lines but reminders (a store started again offers a reminder nobody marked
# fired once more, as Android's Calendar Storage does).
app() {
    pkg=$1 name=$2
    shift 2
    idle "$pkg"
    timeout 120 $d run --framework $fw -J-Ddroiduin.headless=1 "$pkg" \
        --component com.example.calendar.c.MainActivity "$@" \
        > "$t/$name.log" 2>&1 || {
        echo "FAIL: $name exited nonzero:" >&2
        cat "$t/$name.log" >&2
        exit 1
    }
    grep '^D/CalC: ' "$t/$name.log" | grep -v -e '^D/CalC: done' -e '^D/CalC: reminder'
}

mkdir -p "$DROIDUIN_ROOT/data/system"
# Full logs for the next hour: d's background run logs its reminder line.
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
# Lean: apps allowed their calendar privately (the default for new requests) need no
# Calendar Storage.
$d install --framework $fw tests/apks/calendar-c/build/calendar-d.apk > /dev/null 2>&1
$d install --framework $fw tests/apks/calendar-c/build/calendar-c.apk > /dev/null 2>&1
check "private only: no storage" "" "$(storages)"
# The file as an earlier Droiduin left it (version 1, no version line): c allowed
# "privately", which then meant the shared store.
printf '[app."%s"]\ndeclared = "calendar notifications"\ncalendar = "private"\n[app."%s"]\ndeclared = "calendar notifications"\n' \
    $c $dd > "$perms"

check "d writes" "D/CalC: wrote calendar=true event=true reminder=true" \
    "$(app $dd d-write --extra mode=write --ei reminder=20)"
check "c writes" "D/CalC: wrote calendar=true event=true reminder=false" \
    "$(app $c c-write --extra mode=write)"
# c's start found it allowed, which brought Calendar Storage, and wrote the version.
check "migrated" 'version = "2"
calendar = "allow"
calendar = "private"' "$(grep -e '^version' -e '^calendar' "$perms")"
check "allowed: storage" "com.android.providers.calendar	droiduin-preinstalled" "$(storages)"
check "c sees its own" "D/CalC: sees calendars=Calendar c events=Event c" "$(app $c c-list)"
check "d sees its own" "D/CalC: sees calendars=Calendar d events=Event d,Ping d" \
    "$(app $dd d-list)"
check "d's store in its data dir" "yes no" \
    "$([ -s "$DROIDUIN_ROOT/data/data/$dd/droiduin-calendar/calendar.db" ] && echo yes || echo no) \
$([ -e "$DROIDUIN_ROOT/data/data/$dd/databases/calendar.db" ] && echo yes || echo no)"
check "counts" "shared 1 1
private 0 0
shared 0 0
private 1 2" "$($d calendar $c; $d calendar $dd)"

# d's reminder, about 20 s after it wrote: its alarm starts d in the background (or reaches
# a run of it under way).
dlog=$DROIDUIN_ROOT/log/$dd.log
for _ in $(seq 240); do
    cat "$dlog" "$t"/d-*.log 2> /dev/null | grep -q '^D/CalC: reminder' && break
    sleep 0.5
done
check "d's reminder" "D/CalC: reminder $dd com.android.calendar alert=Ping d" \
    "$(cat "$dlog" "$t"/d-*.log 2> /dev/null | grep '^D/CalC: reminder' | sort -u)"
check "c got no reminder" "" "$(grep -h '^D/CalC: reminder' "$DROIDUIN_ROOT/log/$c.log" 2> /dev/null)"

# Switching stores moves nothing: allowed, d sees the shared store; privately, its own again.
answer $dd allow
check "d allowed: shared" "D/CalC: sees calendars=Calendar c events=Event c" "$(app $dd d-allowed)"
answer $dd private
check "d private again" "D/CalC: sees calendars=Calendar d events=Event d,Ping d" \
    "$(app $dd d-private)"

# Move d's calendars to the shared store: c sees them, then d once allowed; c's stay.
check "move to shared" "Moved 1 calendar and 2 events to the app's shared calendar storage" \
    "$($d calendar move --framework $fw $dd shared 2> "$t/move-shared.err")"
check "moved counts" "shared 1 2
private 0 0" "$($d calendar $dd)"
check "c sees d's" "D/CalC: sees calendars=Calendar c,Calendar d events=Event c,Event d,Ping d" \
    "$(app $c c-after-move)"
check "d private: empty" "D/CalC: sees calendars= events=" "$(app $dd d-empty)"
check "moving mark gone" "" "$(grep moving_calendars "$perms" || true)"
answer $dd allow
check "d allowed: its moved calendar" \
    "D/CalC: sees calendars=Calendar c,Calendar d events=Event c,Event d,Ping d" \
    "$(app $dd d-allowed-moved)"

# And back to its private store: exactly d's calendar goes.
check "move to private" "Moved 1 calendar and 2 events to the app's private calendar" \
    "$($d calendar move --framework $fw $dd private 2> "$t/move-private.err")"
check "moved back counts" "shared 0 0
private 1 2
shared 1 1" "$($d calendar $dd; $d calendar $c | head -1)"
check "c sees its own again" "D/CalC: sees calendars=Calendar c events=Event c" "$(app $c c-end)"
answer $dd private
check "d private: back" "D/CalC: sees calendars=Calendar d events=Event d,Ping d" "$(app $dd d-end)"
check "nothing to move" "Nothing to move: $dd has no calendars there" \
    "$($d calendar move --framework $fw $dd private 2>&1)"

# Uninstalled, d's private store goes with its data.
idle $dd
$d uninstall $dd < /dev/null > /dev/null 2>&1
check "d's store gone" "" "$(ls -d "$DROIDUIN_ROOT/data/data/$dd" 2> /dev/null)"

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$t"/*.err "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e CalC -e Calendar -e PrivateCalendar -e droiduin-system -e Exception \
            -e '^W/' -e '^E/' "$f" | head -60 >&2 || true
    done
    exit 1
fi
echo "private-calendar: all checks passed"
