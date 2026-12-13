#!/bin/sh
# End-to-end alarms kept by droiduin-system (crates/system/src/broker/am/alarms.rs), as
# Android's AlarmManagerService keeps them: installs the alarms test app into a fresh prefix,
# then:
# - a first run sets alarms with broadcast PendingIntents (A on the wall clock, B, C and the
#   mutable M on the elapsed clock) and an alarm clock, which getNextAlarmClock answers, and
#   exits;
# - a second run, a new process, finds A's and C's records (the broker holds them for the
#   alarms), cancels C and the alarm clock with equal PendingIntents made anew, and exits;
# - A, M and B fire after the app exited: the broker starts it in the background and its
#   receiver gets them, M with EXTRA_ALARM_COUNT 1 (the immutable ones take no fill-in, as on
#   Android); C never fires;
# - `droiduin boot-completed` (the login unit's command) sends BOOT_COMPLETED: the app, not
#   running, is started for its receiver;
# - an alarm set before `droiduin stop` (the app no longer running), `clear-data` or
#   `uninstall` (and an install again) never fires: those drop the app's alarms, as Android's
#   force stop does;
# - the host's time zone changes (a link of the test's that the broker watches in place of
#   /etc/localtime: the host's zone is never touched): TIMEZONE_CHANGED, with the zone, starts
#   the app (not running; an alarm keeps the broker) for its receiver, which isn't exported;
#   with the app running, its registered RECEIVER_NOT_EXPORTED receiver gets it, and its
#   default zone (TimeZone.getDefault) is the new one.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -f target/framework/priv-app/CalendarProvider.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/alarms/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/alarms
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$t/no-session-bus"
# The broker's socket: never the desktop's (the gate gives each step its own runtime dir).
# A short path: socket paths under it must fit in sun_path. The broker stays while alarms
# are set (Calendar Storage sets one on BOOT_COMPLETED): it exits once its runtime dir goes.
own_rt=""
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt=/run/user/$(id -u)/droiduin-alarms.$$
    export XDG_RUNTIME_DIR="$own_rt"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
trap '[ -z "$own_rt" ] || rm -rf "$own_rt"' EXIT
mkdir -p "$t/zone"
ln -s /usr/share/zoneinfo/Pacific/Chatham "$t/zone/localtime"
export DROIDUIN_LOCALTIME="$t/zone/localtime"
set_zone() { # set_zone <id>: replaces the link, as timedatectl does
    ln -sfn "/usr/share/zoneinfo/$1" "$t/zone/localtime.new"
    mv -T "$t/zone/localtime.new" "$t/zone/localtime"
}
# Full logs for the next hour: the background runs log their lines.
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/alarms/build/alarms.apk > /dev/null 2>&1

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
run() { # run <log> [<run args>...]
    log=$1
    shift
    timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.alarms "$@" > "$t/$log" 2>&1 || {
        echo "FAIL: run $log exited nonzero:" >&2
        cat "$t/$log" >&2
        exit 1
    }
}

start=$(date +%s)
run first.log
check "first run" "D/Alarms: set next=true show=true" "$(grep '^D/Alarms: ' "$t/first.log")"
run second.log
check "second run" "D/Alarms: found A=true C=true none=false
D/Alarms: canceled next=null" "$(grep '^D/Alarms: ' "$t/second.log")"

# A, M and B (25, 26 and 27 s after the first run), with C's time (29 s) and a margin
# passed.
alog=$DROIDUIN_ROOT/log/com.example.alarms.log
while [ $(($(date +%s) - start)) -lt 36 ]; do
    sleep 1
done
check "fired" "D/Alarms: fired A fresh=true count=-1
D/Alarms: fired M fresh=true count=1
D/Alarms: fired B fresh=true count=-1" "$(grep '^D/Alarms: fired' "$alog" 2> /dev/null)"

$d boot-completed
for _ in $(seq 600); do
    grep -q '^D/Alarms: boot' "$alog" 2> /dev/null && break
    sleep 0.1
done
check "boot" "D/Alarms: boot android.intent.action.BOOT_COMPLETED fresh=true" \
    "$(grep '^D/Alarms: boot' "$alog" 2> /dev/null)"

# The process BOOT_COMPLETED started stays cached: a force stop ends it.
check "stop cached" "com.example.alarms stopped" "$($d stop com.example.alarms 2>&1)"
# Each drop: an alarm 6 s on, then the command, and a wait past its time. A clear or an
# uninstall removes the app's log: a late alarm would start a new one.
dropped() { # dropped <alarm> <command...>
    alarm=$1
    shift
    run "set-$alarm.log" --component .MainActivity --extra "set=$alarm"
    check "set $alarm" "D/Alarms: set $alarm" "$(grep '^D/Alarms: ' "$t/set-$alarm.log")"
    "$@" > "$t/drop-$alarm.log" 2>&1 || {
        echo "FAIL: $* failed:" >&2
        cat "$t/drop-$alarm.log" >&2
        fail=1
    }
    sleep 9
    check "$alarm dropped" "" "$(grep "^D/Alarms: fired $alarm" "$alog" 2> /dev/null)"
}
dropped D $d stop com.example.alarms
check "stop not running" "com.example.alarms is not running" "$(cat "$t/drop-D.log")"
dropped E $d clear-data com.example.alarms
reinstall() {
    $d uninstall com.example.alarms &&
        $d install --framework target/framework tests/apks/alarms/build/alarms.apk
}
dropped F reinstall
check "force stops" 4 "$(grep -c 'com.example.alarms was force stopped' \
    "$DROIDUIN_ROOT/log/droiduin-system.log")"

# The zone changes with the app not running (its run ended): an alarm keeps the broker.
run hold.log --component .MainActivity --extra set=hold
check "set hold" "D/Alarms: set hold" "$(grep '^D/Alarms: ' "$t/hold.log")"
set_zone Asia/Kathmandu
for _ in $(seq 600); do
    grep -q '^D/Alarms: zone' "$alog" 2> /dev/null && break
    sleep 0.1
done
check "zone stopped" "D/Alarms: zone Asia/Kathmandu fresh=true" "$(grep '^D/Alarms: zone' "$alog" 2> /dev/null)"
# With the app running (the run may go to the process the broadcast started).
timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.alarms --component .MainActivity --extra watch=1 > "$t/watch.log" 2>&1 &
wpid=$!
for _ in $(seq 600); do
    grep -q '^D/Alarms: watching' "$t/watch.log" "$alog" 2> /dev/null && break
    sleep 0.1
done
set_zone America/St_Johns
wait "$wpid" || true
for _ in $(seq 300); do
    grep -q '^D/Alarms: zone running' "$t/watch.log" "$alog" 2> /dev/null && break
    sleep 0.1
done
check "zone running" "D/Alarms: zone running America/St_Johns default=America/St_Johns" \
    "$(grep -h '^D/Alarms: zone running' "$t/watch.log" "$alog" 2> /dev/null)"
$d stop com.example.alarms > /dev/null 2>&1 || true

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e Alarms -e AppThread -e droiduin-system -e Exception -e '^W/' -e '^E/' "$f" \
            | head -60 >&2 || true
    done
    exit 1
fi
echo "alarms: all checks passed"
