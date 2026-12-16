#!/bin/sh
# An app whose background activity the user restricted (the hub's "Background activity"
# switch off: permissions.toml's background = "restricted") leaves no process behind once its
# last window is gone (crates/droiduin/src/supervisor.rs). The procs test APK's
# ChannelActivity starts a sticky service with a thread of its own in :channel (as a push
# channel's process); each run is sandboxed, in a headless cage (tools/wl-inject), one
# droiduin-system serving all runs from the test's own runtime dir, on a private bus.
# 1. close (restricted): the compositor closes the window (close-window); the main process
#    exits, and RESTRICTED_GRACE (10 s) later the supervisor ends :channel and the run: every
#    process the run made (launcher, sandbox host, supervisor, app processes) is gone, by
#    pid; meanwhile the app shows as running (its instance lock held, not ending). The broker
#    is the same one throughout and exits idle afterwards; none starts again.
# 2. kill (restricted): the main process ends itself (Process.killProcess(myPid())) with
#    its window open and :channel running: the same end, no window close needed.
# 3. on (not restricted): after the close, :channel lives on (Android's rule: a process with
#    a started service stays; only the background settle time, 60 s, stops it), and the app
#    shows as running; `droiduin stop` ends the whole tree.
# 4. legacy: an app targeting API 25 (tests/apks/legacy), started in the background with no
#    window (`run --background --process :svc`), starts a sticky service. Restricted, the
#    start is refused whatever its target (AOSP appRestrictedInBackgroundLOSP: null, no
#    exception) and the process exits idle, and ActivityManager.isBackgroundRestricted() says
#    so. Not restricted, the service keeps its process past the background settle time
#    (lowered to 2 s), as Android's background check exempts the app.
# 5. provider wake: a client's activity queries the provider of a restricted host app
#    (tests/apks/restricted) that doesn't run; the broker starts the host in the background,
#    its Application's startService and startForegroundService of its own service are refused
#    (null), the query answers, and the host exits idle once the client released the provider
#    instead of a started service keeping it.
set -eu
cd "$(dirname "$0")/../.."
ulimit -c 0
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY AT_SPI_BUS_ADDRESS XDG_ACTIVATION_TOKEN
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/procs/build.sh > /dev/null
sh tests/apks/legacy/build.sh > /dev/null
sh tests/apks/restricted/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

t=$PWD/target/framework-tests/restricted
rm -rf "$t"
mkdir -p "$t/home"
root=$t/prefix
pkg=com.example.procs
d=$PWD/target/debug/droiduin
export HOME="$t/home" XDG_DATA_HOME="$t/xdg"
# The broker's socket and the sandbox's run dirs: the test's own (the gate gives each step
# one). Short: socket paths under it must fit in sun_path.
own_rt=
if [ -n "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$XDG_RUNTIME_DIR
else
    rt=/run/user/$(id -u)/droiduin-restricted.$$
    mkdir -m 700 "$rt"
    own_rt=$rt
    export XDG_RUNTIME_DIR="$rt"
fi
# A private bus with no service directories: nothing is ever activated on it.
addr="unix:abstract=droiduin-restricted-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$t/bus.conf"
export DBUS_SESSION_BUS_ADDRESS="$addr" DBUS_SYSTEM_BUS_ADDRESS="$addr"
pids=
cleanup() {
    for p in $pids; do
        kill "$p" 2> /dev/null || true
    done
    [ -z "$own_rt" ] || rm -rf "$own_rt"
}
trap cleanup EXIT INT TERM
dbus-daemon --config-file="$t/bus.conf" --nofork > "$t/bus.log" 2>&1 &
pids="$pids $!"

DROIDUIN_ROOT="$root" XDG_DATA_HOME="$t/xdg" "$d" install --framework target/framework \
    tests/apks/procs/build/procs.apk > /dev/null 2>&1
perms=$root/data/system/permissions.toml
mkdir -p "$root/data/system"
touch "$perms"
cp "$perms" "$t/permissions.base"
restrict() { # restrict yes|no: the app's "Background activity" switch off or on.
    cp "$t/permissions.base" "$perms"
    [ "$1" = no ] || printf '[app."%s"]\nbackground = "restricted"\n' "$pkg" >> "$perms"
}

fail=0
err() {
    echo "FAIL ($phase): $1" >&2
    fail=1
}

# The droiduin-system processes of this test's runtime dir.
brokers() {
    for p in $(ps -e -o pid= -o args= | awk '/droiduin-system/ && !/awk/ { print $1 }'); do
        tr '\0' '\n' < "/proc/$p/environ" 2> /dev/null | grep -qx "XDG_RUNTIME_DIR=$rt" \
            && echo "$p"
    done
    return 0
}

# sample ROOT OUT: while ROOT runs, records every process under it (pid, then its innermost
# namespace pid, then its command) in OUT.procs, and this test's brokers in OUT.brokers.
sample() {
    while [ -d "/proc/$1" ]; do
        ps -e -o pid= -o ppid= -o args= | awk -v root="$1" '
            { pid[NR] = $1; ppid[NR] = $2; $1 = $2 = ""; args[NR] = $0 }
            END {
                keep[root] = 1
                do {
                    added = 0
                    for (i = 1; i <= NR; i++)
                        if (keep[ppid[i]] && !keep[pid[i]]) { keep[pid[i]] = 1; added = 1 }
                } while (added)
                for (i = 1; i <= NR; i++)
                    if (keep[pid[i]] && pid[i] != root && args[i] !~ /droiduin-system|cage|wl-inject|sleep/)
                        print pid[i] args[i]
            }' | while read -r p rest; do
            ns=$(awk '/^NSpid:/ { print $NF }' "/proc/$p/status" 2> /dev/null) || continue
            echo "$p ${ns:-$p} $rest"
        done >> "$2.procs"
        brokers >> "$2.brokers"
        sleep 0.3
    done
}

# run NAME [EXTRA...]: ChannelActivity in the cage, steps in $t/NAME.steps, extras after
# --extra; the app's output in $t/NAME.log, then its exit status ("app exit N": a stopped
# app's 143 does not fail wl-inject). Returns once wl-inject has started (its pid in $wl);
# `finish` waits for it and its sampler.
run() {
    name=$1
    shift
    rm -f "$t/$name.procs" "$t/$name.brokers"
    target/debug/wl-inject --size 420x900 --log "$t/$name.log" --script "$t/$name.steps" -- \
        sh -c 'WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
            DROIDUIN_ROOT="$2" XDG_DATA_HOME="$3" "$4" run --framework target/framework \
            -J-Ddroiduin.density=1 com.example.procs --component .ChannelActivity "$5" "$6"
            echo "app exit $?"' \
        sh "$rt" "$root" "$t/xdg" "$d" "$@" > "$t/$name.wl.log" 2>&1 &
    wl=$!
    pids="$pids $wl"
    sample "$wl" "$t/$name" &
    sampler=$!
}

finish() {
    status=0
    wait "$wl" || status=$?
    wait "$sampler" || true
    [ "$status" = 0 ] || {
        err "wl-inject exited with $status"
        cat "$t/$name.wl.log" >&2
        grep -v '\[INFO\]' "$t/$name.log" | tail -40 >&2
    }
}

want() { # want PATTERN WHAT: the run's log has a line matching PATTERN
    grep -q -- "$1" "$t/$name.log" || err "$2 (no line matches $1)"
}

# The pid (host) of process NAME of the run, from its start line and the samples.
pid_of() {
    ns=$(sed -n "s/.*I\/droiduin: process $1 started (pid \([0-9]*\)).*/\1/p" "$t/$name.log" | tail -1)
    [ -n "$ns" ] || return 0
    awk -v ns="$ns" '$2 == ns { print $1 }' "$t/$name.procs" | tail -1
}

# Every process the run made is gone (within 3 s of wl-inject's exit: the sandbox host goes
# with its parent's death signal).
all_gone() {
    left=
    for _ in $(seq 30); do
        left=
        for p in $(awk '{ print $1 }' "$t/$name.procs" | sort -u); do
            [ ! -d "/proc/$p" ] || left="$left $p"
        done
        [ -n "$left" ] || return 0
        sleep 0.1
    done
    err "processes of the run still there:$left"
    for p in $left; do
        grep "^$p " "$t/$name.procs" | tail -1 >&2
    done
}

# The app shows as running in the hub: its instance lock held and not marked ending.
shows_running() {
    lock=$root/data/data/$pkg/.droiduin_launch.lock
    if flock -n -s "$lock" true 2> /dev/null; then
        err "$1: the app's instance lock is free: the hub shows it stopped"
    elif [ "$(sed -n 2p "$lock")" = ending ]; then
        err "$1: the app is marked ending: the hub shows it stopped"
    fi
}

# One broker served the run, it exits idle (10 s with no app) and none starts again.
broker_rests() {
    n=$(sort -u "$t/$name.brokers" | grep -c . || true)
    [ "$n" = 1 ] || err "$n droiduin-system processes during the run, want 1: $(sort -u "$t/$name.brokers" | tr '\n' ' ')"
    b=$(sort -u "$t/$name.brokers" | head -1)
    for _ in $(seq 40); do
        [ -n "$b" ] && [ -d "/proc/$b" ] || break
        sleep 0.5
    done
    [ -z "$b" ] || [ ! -d "/proc/$b" ] || err "droiduin-system ($b) did not exit idle"
    sleep 5
    again=$(brokers)
    [ -z "$again" ] || err "droiduin-system started again after the app ended: $again"
}

# Waits up to 60 s for the run's log to match PATTERN.
wait_log() {
    for _ in $(seq 600); do
        grep -q -- "$1" "$t/$name.log" 2> /dev/null && return 0
        sleep 0.1
    done
    err "timed out waiting for $1"
    return 1
}

# 1. Restricted, the window closed.
phase=close
restrict yes
cat > "$t/close.steps" << EOF
wait-log "D/Procs: channel running" 120000
wait 1000
close-window
wait-exit 40000
EOF
run close --extra none=0
if wait_log "process $pkg (pid [0-9]*) exited"; then
    closed=$(date +%s)
    shows_running "after the main process exited"
fi
finish
took=$(($(date +%s) - ${closed:-0}))
[ "$took" -le 16 ] || err "the run ended $took s after the main process, want about 10 s"
want "I/droiduin: window 0: closed" "the window closed"
want "process $pkg (pid [0-9]*) exited with 0" "the main process exited on close"
want "background activity restricted and no window for 10 s: ending the app" \
    "the supervisor ended the restricted app"
want "process $pkg:channel (pid [0-9]*) exited with 143" ":channel ended by the supervisor"
want "^app exit 0$" "the run ended with the main process's status"
[ -n "$(pid_of "$pkg:channel")" ] || err "no pid for :channel"
all_gone
broker_rests

# 2. Restricted, the main process kills itself while its window is open.
phase=kill
cat > "$t/kill.steps" << EOF
wait-log "D/Procs: main killing itself" 120000
wait-exit 40000
EOF
run kill --extra exit=kill
finish
want "D/Procs: channel running" ":channel ran"
want "process $pkg (pid [0-9]*) exited" "the main process ended itself"
want "background activity restricted and no window for 10 s: ending the app" \
    "the supervisor ended the restricted app"
want "process $pkg:channel (pid [0-9]*) exited with 143" ":channel ended by the supervisor"
want "^app exit 0$" "the run ended as the main process did (ending itself counts as 0)"
all_gone
broker_rests

# 3. Not restricted: :channel outlives the window, and Stop ends it.
phase=on
restrict no
cat > "$t/on.steps" << EOF
wait-log "D/Procs: channel running" 120000
wait 1000
close-window
wait-exit 90000
EOF
run on --extra none=0
if wait_log "process $pkg (pid [0-9]*) exited"; then
    sleep 15
    channel=$(pid_of "$pkg:channel")
    if [ -z "$channel" ] || [ ! -d "/proc/$channel" ]; then
        err ":channel did not outlive the window (pid '${channel:-none}')"
    fi
    shows_running "with only :channel left"
fi
DROIDUIN_ROOT="$root" XDG_DATA_HOME="$t/xdg" "$d" stop "$pkg" > "$t/on.stop.log" 2>&1 \
    || err "droiduin stop failed: $(cat "$t/on.stop.log")"
finish
want "I/droiduin: stopping the app" "Stop reached the supervisor"
want "process $pkg:channel (pid [0-9]*) exited with 143" "Stop ended :channel"
want "^app exit 143$" "a stopped run"
! grep -q "background activity restricted" "$t/on.log" || err "an unrestricted app was ended"
all_gone

# 4. A legacy app's started service in the background, restricted and not.
legacy=com.example.legacy
DROIDUIN_ROOT="$root" XDG_DATA_HOME="$t/xdg" "$d" install --framework target/framework \
    tests/apks/legacy/build/legacy.apk > /dev/null 2>&1
printf '[global]\nactivity_manager_constants = "background_settle_time=2000,max_empty_time_millis=3000"\n' \
    > "$root/data/system/settings.toml"
# background LIMIT: a background start of :svc for at most LIMIT s; its log in $t/$name.log,
# its exit status in $status.
background() {
    status=0
    DROIDUIN_ROOT="$root" XDG_DATA_HOME="$t/xdg" timeout "$1" "$d" run --background \
        --process "$legacy:svc" --framework target/framework -J-Ddroiduin.headless=1 \
        "$legacy" > "$t/$name.log" 2>&1 || status=$?
}
phase=legacy-restricted
name=legacy-restricted
cp "$t/permissions.base" "$perms"
printf '[app."%s"]\nbackground = "restricted"\n' "$legacy" >> "$perms"
background 60
[ "$status" = 0 ] || err "exit status $status, want 0"
want "D/Legacy: app onCreate process=$legacy:svc restricted=true" "isBackgroundRestricted()"
want "W/Services: Background start not allowed: service .*background activity restricted" \
    "the service start was refused"
! grep -q "D/Legacy: sticky started" "$t/$name.log" || err "a restricted app's service started"
want "process $legacy:svc (pid [0-9]*) exited with 0" ":svc exited idle"
phase=legacy-on
name=legacy-on
cp "$t/permissions.base" "$perms"
background 10
[ "$status" = 124 ] || err "exit status $status, want 124: :svc did not outlive the settle time"
want "D/Legacy: app onCreate process=$legacy:svc restricted=false" "isBackgroundRestricted()"
want "D/Legacy: sticky started" "the service started"
! grep -q "Stopping service" "$t/$name.log" || err "an unrestricted legacy app's service was stopped"
rm "$root/data/system/settings.toml"

# 5. A restricted app woken in the background by another app's provider query.
phase=provider-wake
name=provider-wake
host=com.example.restricted
for apk in host client; do
    DROIDUIN_ROOT="$root" XDG_DATA_HOME="$t/xdg" "$d" install --framework target/framework \
        "tests/apks/restricted/build/$apk.apk" > /dev/null 2>&1
done
cp "$t/permissions.base" "$perms"
printf '[app."%s"]\nbackground = "restricted"\n' "$host" >> "$perms"
# The host's debug lines in its log (the broker's background runs log there).
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$root/data/system/settings.toml"
hostlog=$root/log/$host.log
status=0
DROIDUIN_ROOT="$root" XDG_DATA_HOME="$t/xdg" timeout 60 "$d" run --framework target/framework \
    -J-Ddroiduin.headless=1 "$host.client" > "$t/$name.log" 2>&1 || status=$?
[ "$status" = 0 ] || err "the client's exit status $status, want 0"
want "D/RestrictedClient: query 1 hello" "the provider answered"
# Released, the host exits after its idle time (3 s), not the background settle time.
for _ in $(seq 150); do
    grep -q "process $host (pid [0-9]*) exited" "$hostlog" 2> /dev/null && break
    sleep 0.1
done
cp "$hostlog" "$t/$name.host.log" 2> /dev/null || touch "$t/$name.host.log"
name=$name.host
want "D/Restricted: startService null" "startService refused"
want "D/Restricted: startForegroundService null" "startForegroundService refused"
[ "$(grep -c "W/Services: Background start not allowed: service" "$t/$name.log")" = 2 ] \
    || err "two refused starts logged"
! grep -q "D/Restricted: service started" "$t/$name.log" || err "the host's service started"
want "I/AppThread: Nothing runs: exiting" "the host exited idle"
want "process $host (pid [0-9]*) exited with 0" "the host's process ended"
rm "$root/data/system/settings.toml"

if grep -q 'NotImplemented\|FATAL EXCEPTION\|panicked' "$t"/close.log "$t"/kill.log "$t"/on.log \
        "$t"/legacy-*.log "$t"/provider-wake*.log; then
    echo "FAIL: framework gaps, uncaught exceptions or panics:" >&2
    grep -B2 -A6 'NotImplemented\|FATAL EXCEPTION\|panicked' "$t"/*.log >&2
    fail=1
fi
[ "$fail" = 0 ] || exit 1
echo "restricted: ok"
