#!/bin/sh
# End-to-end Calendar Storage (framework/calendar-provider, AOSP's CalendarProvider2): the
# preinstalled package com.android.providers.calendar serves com.android.calendar to every
# app from one database in its own process, through droiduin-system. Installs calendar-a (a
# calendar app writing as the sync adapter of its local calendar) and calendar-b (another
# app holding READ_CALENDAR only) into a fresh prefix, which gets Calendar Storage
# preinstalled, then:
# - calendar-b, sandboxed, starts first: the package is installed and enabled as on a phone
#   (what Business Calendar checks) and a privileged system app (FLAG_SYSTEM, privateFlags'
#   PRIVATE_FLAG_PRIVILEGED; calendar-b itself is not), the provider resolves to it with its
#   read permission, writes are refused (no WRITE_CALENDAR), the database file is out of its reach, and it
#   observes the events URI;
# - calendar-a creates its local calendar as sync adapter, a daily event with an exception
#   date, an event due in 80 s with a one-minute reminder (hasAlarm set), an extended
#   property (refused unless as the sync adapter), and reads the event back as an entity
#   (EventsEntity's iterator, with its extended property);
# - calendar-b's observer hears the change (Calendar Storage notifies its root URI) and it
#   reads the daily event's instances of the week from the other app's data: by range, by day
#   and by search, the exception date left out (recurrence expansion);
# - about 20 s later, Calendar Storage's alarm, which droiduin-system keeps after Calendar
#   Storage's process exited idle, fires its reminder: the broker starts Calendar Storage in
#   the background, the EVENT_REMINDER broadcast reaches calendar-b's receiver, which reads
#   the alert, and wakes calendar-a, which no longer runs, in the background
#   (FLAG_RECEIVER_INCLUDE_BACKGROUND). Calendar Storage, started cold for it, sets the
#   reminder again (AOSP's rescheduleMissedAlarms: no app marked the alert fired), so it may
#   come twice, as on a phone whose Calendar Storage process had been killed;
# - with its calendar permission denied, calendar-b is refused reads;
# - the database is the provider's own, under the prefix.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/CalendarProvider.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/CalendarProvider.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/calendar-a/build.sh > /dev/null
sh tests/apks/calendar-b/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/calendar
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own). A short path: socket paths under it must fit in sun_path.
own_rt=""
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt="$PWD/target/cal-rt"
    export XDG_RUNTIME_DIR="$own_rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
# Full logs for the next hour: calendar-a's background run logs its reminder line.
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/calendar-a/build/calendar-a.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/calendar-b/build/calendar-b.apk > /dev/null 2>&1

fail=0
bpid=""
# The broker stays while Calendar Storage's alarms are set: it exits once its runtime dir goes
# (the gate removes its own).
trap '[ -z "$bpid" ] || kill "$bpid" 2> /dev/null || true; [ -z "$own_rt" ] || rm -rf "$own_rt"' EXIT
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}

check "preinstalled" "com.android.providers.calendar	droiduin-preinstalled" \
    "$(cut -f1,7 "$DROIDUIN_ROOT/data/system/packages.list" | grep '^com.android.providers.calendar')"

timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.calendar.b > "$t/b.log" 2>&1 &
bpid=$!
for _ in $(seq 120); do
    grep -q '^D/CalB: ready' "$t/b.log" && break
    kill -0 "$bpid" 2> /dev/null || break
    sleep 0.5
done
check "calendar-b ready" "D/CalB: storage enabled=true system=true privileged=true own=false provider=com.android.providers.calendar,android.permission.READ_CALENDAR calendars=0 write=SecurityException type=vnd.android.cursor.dir/event db=false
D/CalB: ready" "$(grep -e '^D/CalB: storage' -e '^D/CalB: ready' "$t/b.log")"

timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.calendar.a > "$t/a.log" 2>&1 || {
    echo "FAIL: calendar-a exited nonzero:" >&2
    cat "$t/a.log" >&2
    exit 1
}
check "calendar-a" "D/CalA: wrote calendar=true events=true,true hasAlarm=1 extended=IllegalArgumentException,true entity=Standup,1
D/CalA: done" "$(grep '^D/CalA: ' "$t/a.log")"

for _ in $(seq 240); do
    kill -0 "$bpid" 2> /dev/null || break
    sleep 0.5
done
if kill -0 "$bpid" 2> /dev/null; then
    echo "FAIL: calendar-b still runs" >&2
    fail=1
    kill "$bpid"
fi
wait "$bpid" 2> /dev/null || true
bpid=""
check "calendar-b" "D/CalB: observed content://com.android.calendar self=false instances=1,2,4,5 byDay=1,2,4,5 search=1,2,4,5
D/CalB: broadcast android.intent.action.EVENT_REMINDER com.android.calendar alarmTime=true
D/CalB: reminder alert=Ping,1min
D/CalB: done" "$(grep -e '^D/CalB: observed' -e '^D/CalB: broadcast' -e '^D/CalB: reminder' \
    -e '^D/CalB: done' -e '^D/CalB: timeout' "$t/b.log" | awk '!seen[$0]++')"

# calendar-a, gone since, was started in the background for the reminder.
alog=$DROIDUIN_ROOT/log/com.example.calendar.a.log
for _ in $(seq 60); do
    grep -q '^D/CalA: reminder' "$alog" 2> /dev/null && break
    sleep 0.5
done
check "calendar-a woken" "D/CalA: reminder android.intent.action.EVENT_REMINDER com.android.calendar alarmTime=true" \
    "$(grep '^D/CalA: reminder' "$alog" 2> /dev/null | sort -u)"

# Don't allow: reads are refused.
printf '[app."com.example.calendar.b"]\ncalendar = "deny"\n' >> "$DROIDUIN_ROOT/data/system/permissions.toml"
timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.calendar.b > "$t/b-denied.log" 2>&1 || true
check "denied" "D/CalB: storage enabled=true system=true privileged=true own=false read=SecurityException" \
    "$(grep '^D/CalB: ' "$t/b-denied.log")"

db=$DROIDUIN_ROOT/data/data/com.android.providers.calendar/databases/calendar.db
[ -s "$db" ] || { echo "FAIL: no Calendar Storage database at $db" >&2; fail=1; }

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e CalA -e CalB -e CalendarProvider -e AppThread -e droiduin-system -e Exception \
            -e '^W/' -e '^E/' "$f" | head -60 >&2 || true
    done
    exit 1
fi
echo "calendar: all checks passed"
