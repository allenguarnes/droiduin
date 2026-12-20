#!/bin/sh
# End-to-end multi-process test: the procs test APK (tests/apks/procs), installed, runs
# headless, sandboxed and with DROIDUIN_NO_USERNS=1, through one session:
# - the main process binds a service of a process name without activities (:worker): the
#   supervisor starts that process for it (asked by droiduin-system), the binder is a proxy
#   and answers with :worker's own pid; the main process also fails to kill a process that is
#   not the app's (a sleep this test started, which lives on);
# - started, that service restarts the app as ProcessPhoenix does: an activity in
#   :phoenix kills the main process (exit 137), starts it again and exits; the new main
#   process has its own statics; :worker, its client gone and its service stopped, exits
#   idle (exit 0; the idle time of a process other than the main one is shortened here, with
#   the activity manager constant max_empty_time_millis);
# - the new main process crashes; its crash handler opens a crash screen in :crash and exits
#   with 10; the crash screen starts a service of :crash, in its own process;
# - a `droiduin run` while only the crash screen runs reaches a new main process, whose
#   activity ends the session.
# - the crash screen's process opens its own connection to droiduin-system (lazily, through
#   the sandbox host when sandboxed), registers a binder and finds it again.
# Then, with the default idle time, a background start for :worker while the app does not run
# (`run --background --process`, as droiduin-system starts it) brings up that process alone,
# no main process first, and it stays its 30 s before it exits idle.
# Last, a background start for :ping, whose Application binds :pong's service and sends
# :pong's manifest receiver a broadcast; :pong's binds :ping's. The broadcast runs in :pong
# alone, its answer reaches the receivers :ping and :pong registered at runtime (not exported)
# once each, and the two processes, bound to each other, both exit idle. droiduin-system's
# start of :pong goes to the supervisor, which starts it itself: no main process runs.
# A provider that throws an Error in its process's start, swallowed by the app's default
# handler (tests/apks/legacy :prov): the process attached first, as on Android, and exits idle.
# The AOT cache: a process other than the main one never records it (the :worker run leaves
# no training data and no cache); in a run that began with :worker, the main process a later
# launch starts does, and the cache is created once the run has ended.
# The app declares 20 process names besides the main one: FarActivity binds the service of the
# 20th (:far), past the 16 processes an app runs at once, which still starts in a process of
# its own (a slot is taken as a process starts, not per name) and exits idle once unbound.
# Last, an android:isolatedProcess service (IsolatedActivity), sandboxed and not: bound with
# bindService and as two bindIsolatedService instances, it runs in three processes of its own,
# each with its own isolated uid (Process.isIsolated, a callback's Binder.getCallingUid), that
# end once unbound; sandboxed, none reads the app's data dir or shared storage or sees another
# process (its own PID namespace). An instance name for a service that is not isolated is
# refused.
# Asserted from the shared log: each process's name and pid, Application.onCreate once per
# process, the exit codes, the order where it is fixed, and that the outer `run` ends after
# the last process (every exit is logged by then).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/procs/build.sh > /dev/null
sh tests/apks/legacy/build.sh > /dev/null
sh tests/build.sh -p droiduin

sh tests/build.sh -p system

t=$PWD/target/framework-tests/procs
apk=$PWD/tests/apks/procs/build/procs.apk
pkg=com.example.procs
d=$PWD/target/debug/droiduin
rm -rf "$t"
mkdir -p "$t/home"
fw=$t/fw
# The framework without the shared base archive's class list (cds/base.rs): every first
# run of an app records its AOT cache, as these checks expect.
mkdir -p "$fw"
for f in target/framework/*.jar target/framework/framework-res.apk target/framework/fonts; do
    [ ! -e "$f" ] || ln -s "$PWD/$f" "$fw/"
done
# One prefix for both sessions: droiduin-system, which may outlive the first, serves the
# prefix it started with.
root=$t/prefix
# Nothing of the desktop session: no bus is reachable.
export HOME="$t/home" XDG_DATA_HOME="$t/xdg"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$t/no-bus" DBUS_SYSTEM_BUS_ADDRESS="unix:path=$t/no-bus"
unset AT_SPI_BUS_ADDRESS XDG_ACTIVATION_TOKEN
# The broker's socket: never the desktop's (the gate gives each step its own). Short: socket
# paths under it must fit in sun_path.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    export XDG_RUNTIME_DIR="$PWD/target/procs-rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
sleep 600 &
victim=$!
run=
trap 'kill $victim $run 2>/dev/null || true' EXIT

DROIDUIN_ROOT="$root" "$d" install --framework "$fw" "$apk" > /dev/null 2>&1
mkdir -p "$root/data/system"
printf '[global]\nactivity_manager_constants = "max_empty_time_millis=3000"\n' \
    > "$root/data/system/settings.toml"

fail=0
check() { # check <mode> <what> <want> <got>
    if [ "$3" != "$4" ]; then
        echo "FAIL ($1): $2" >&2
        printf '%s\n' "$3" > "$t/want.txt"
        printf '%s\n' "$4" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}

# session <mode> [VAR=value...]: runs the session, then checks its log.
session() {
    mode=$1
    shift
    log=$t/$mode.log
    rm -f "$root/data/data/$pkg/files/stage"
    env "$@" DROIDUIN_ROOT="$root" timeout 180 "$d" run --framework "$fw" \
        -J-Ddroiduin.headless=1 "$pkg" --component .MainActivity --ei "victim=$victim" > "$log" 2>&1 &
    run=$!
    for _ in $(seq 600); do
        grep -q "D/Procs: crash screen pid" "$log" && break
        sleep 0.1
    done
    env "$@" DROIDUIN_ROOT="$root" timeout 60 "$d" run --framework "$fw" \
        -J-Ddroiduin.headless=1 "$pkg" --component .MainActivity --extra from=desktop \
        > "$t/$mode.second.log" 2>&1 || true
    status=0
    wait $run || status=$?
    run=
    check "$mode" "outer run exit status" 0 "$status"
    check "$mode" "the second run reaches the new main process" \
        "I/droiduin: $pkg is running: delivered" "$(cat "$t/$mode.second.log")"

    procs=$(grep 'D/Procs: app onCreate' "$log" | sed 's/.*process=\([^ ]*\) .*named=\(.*\)/\1 \2/')
    check "$mode" "Application.onCreate once per process, in order" "$pkg true
$pkg:worker true
$pkg:phoenix true
$pkg true
$pkg:crash true
$pkg true" "$procs"
    pids=$(grep 'D/Procs: app onCreate' "$log" | sed 's/.* pid=\([0-9]*\).*/\1/')
    check "$mode" "a pid per process" 6 "$(echo "$pids" | sort -u | wc -l | tr -d ' ')"
    p1=$(echo "$pids" | sed -n 1p)
    pw=$(echo "$pids" | sed -n 2p)
    p2=$(echo "$pids" | sed -n 3p)
    p3=$(echo "$pids" | sed -n 4p)
    p4=$(echo "$pids" | sed -n 5p)
    p5=$(echo "$pids" | sed -n 6p)

    steps=$(grep -E 'D/Procs: |I/droiduin: process .* exited' "$log" \
        | grep -v 'app onCreate' | sed 's/^\[[^]]*\] //')
    check "$mode" "the session's steps" "$(sort << EOF
D/Procs: main onCreate stage=0 counter=0 pid=$p1 from=null
D/Procs: WorkerService onCreate process=$pkg:worker pid=$pw
D/Procs: worker bound proxy=true pid=$pw
I/droiduin: process $pkg:worker (pid $pw) exited with 0
D/Procs: phoenix onCreate counter=0 pid=$p2
I/droiduin: process $pkg (pid $p1) exited with 137
D/Procs: main onCreate stage=1 counter=0 pid=$p3 from=null
I/droiduin: process $pkg:phoenix (pid $p2) exited with 0
D/Procs: crashed: stage 1 crash
I/droiduin: process $pkg (pid $p3) exited with 10
D/Procs: crash screen pid=$p4 counter=0
D/Procs: CrashService onCreate process=$pkg:crash pid=$p4
D/Procs: crash binder found itself true
D/Procs: main onCreate stage=2 counter=0 pid=$p5 from=desktop
D/Procs: crash screen done
I/droiduin: process $pkg:crash (pid $p4) exited with 0
I/droiduin: process $pkg (pid $p5) exited with 0
EOF
)" "$(echo "$steps" | sort)"
    # before <a> <b>: step a comes first.
    before() {
        a=$(echo "$steps" | grep -n -F "$1" | head -n 1 | cut -d: -f1)
        b=$(echo "$steps" | grep -n -F "$2" | head -n 1 | cut -d: -f1)
        [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ] || {
            echo "FAIL ($mode): '$1' not before '$2'" >&2
            fail=1
        }
    }
    before "exited with 137" "main onCreate stage=1"
    before "worker bound" "phoenix onCreate"
    before "crash screen pid" "main onCreate stage=2"
    # Every process's exit is in the log when the outer run returns (the step set above), and
    # the crash screen comes after the crash: the crashing process may still be exiting (its
    # VM writes the AOT cache's training data), as on Android.
    before "crashed: stage 1 crash" "crash screen pid"
    # Lines of other processes than the main one carry their name.
    check "$mode" "the worker's lines carry its name" 1 \
        "$(grep -c "^\[$pkg:worker\] D/Procs: WorkerService onCreate" "$log")"
    check "$mode" "the crash screen's lines carry its name" 1 \
        "$(grep -c "^\[$pkg:crash\] D/Procs: crash screen pid" "$log")"
    grep -q "signal 9 to $victim refused" "$log" || {
        echo "FAIL ($mode): killing a process that is not the app's was not refused" >&2
        fail=1
    }
    kill -0 $victim || {
        echo "FAIL ($mode): a process that is not the app's was killed" >&2
        fail=1
    }
    if grep -q 'NotImplemented' "$log"; then
        echo "FAIL ($mode): NotImplemented in $log" >&2
        fail=1
    fi
}

session sandbox
session host DROIDUIN_NO_USERNS=1

# isolated <mode> [VAR=value...]: the isolated service's session.
isolated() {
    mode=isolated-$1
    shift
    log=$t/$mode.log
    status=0
    env "$@" DROIDUIN_ROOT="$root" timeout 120 "$d" run --framework "$fw" \
        -J-Ddroiduin.headless=1 "$pkg" --component .IsolatedActivity > "$log" 2>&1 || status=$?
    check "$mode" "exit status" 0 "$status"
    case $mode in
        isolated-sandbox) read="missing,missing others=false" ;;
        *) read="data-secret,storage-secret others=true" ;;
    esac
    s=$pkg:sandboxed
    lines=$(grep -E 'D/Procs: (isolated|instance|IsolatedService)' "$log" | sed 's/^\[[^]]*\] //')
    check "$mode" "three isolated processes, each its own" "$(sort << EOF
D/Procs: IsolatedService onCreate isolated=true
D/Procs: IsolatedService onCreate isolated=true
D/Procs: IsolatedService onCreate isolated=true
D/Procs: IsolatedService onDestroy
D/Procs: IsolatedService onDestroy
D/Procs: IsolatedService onDestroy
D/Procs: instance of a non-isolated service refused
D/Procs: isolated a bind=true
D/Procs: isolated b bind=true
D/Procs: isolated plain bind=true
D/Procs: isolated plain uid=true isIsolated=true callback=true caller=true read=$read process=$s
D/Procs: isolated a uid=true isIsolated=true callback=true caller=true read=$read process=$s:$pkg.IsolatedService:a
D/Procs: isolated b uid=true isIsolated=true callback=true caller=true read=$read process=$s:$pkg.IsolatedService:b
D/Procs: isolated uids distinct=true
D/Procs: isolated done
EOF
)" "$(echo "$lines" | sort)"
    check "$mode" "they started and exited" "$(sort << EOF
I/droiduin: process $s exited with 0
I/droiduin: process $s started
I/droiduin: process $s:$pkg.IsolatedService:a exited with 0
I/droiduin: process $s:$pkg.IsolatedService:a started
I/droiduin: process $s:$pkg.IsolatedService:b exited with 0
I/droiduin: process $s:$pkg.IsolatedService:b started
EOF
)" \
        "$(grep "I/droiduin: process $s" "$log" | sed 's/ (pid [0-9]*)//' | sort)"
    # Unbinding ends them: their exits come before the activity finishes.
    done_at=$(grep -n 'D/Procs: isolated done' "$log" | cut -d: -f1)
    last_exit=$(grep -n "I/droiduin: process $s.* exited" "$log" | tail -n 1 | cut -d: -f1)
    [ -n "$done_at" ] && [ -n "$last_exit" ] && [ "$last_exit" -lt "$done_at" ] || {
        echo "FAIL ($mode): the isolated processes did not end once unbound" >&2
        fail=1
    }
}

# A background start for :worker alone, with the default idle time.
rm "$root/data/system/settings.toml"
log=$t/direct.log
began=$(date +%s)
status=0
DROIDUIN_ROOT="$root" timeout 120 "$d" run --background --process "$pkg:worker" \
    --framework "$fw" -J-Ddroiduin.headless=1 "$pkg" > "$log" 2>&1 || status=$?
took=$(($(date +%s) - began))
check direct "exit status" 0 "$status"
check direct "only :worker started" "$pkg:worker" \
    "$(grep 'D/Procs: app onCreate' "$log" | sed 's/.*process=\([^ ]*\) .*/\1/')"
check direct "only :worker exited" "I/droiduin: process $pkg:worker exited with 0" \
    "$(grep 'I/droiduin: process .* exited' "$log" | sed 's/ (pid [0-9]*)//')"
[ "$took" -ge 30 ] || {
    echo "FAIL (direct): :worker exited idle after $took s, before its 30 s" >&2
    fail=1
}
app=$root/data/app/$pkg
check direct ":worker does not record the AOT cache" 1 \
    "$(grep -c 'JVM start [0-9]* ms (no AOT cache yet: this process does not record it)' "$log")"
check direct "no AOT training data or cache from :worker" "" \
    "$(find "$app" -name 'aot.aotconf' -o -name 'aot-*')"

# :ping and :pong, bound to each other, with the short idle time.
printf '[global]\nactivity_manager_constants = "max_empty_time_millis=3000"\n' \
    > "$root/data/system/settings.toml"
log=$t/cycle.log
status=0
DROIDUIN_ROOT="$root" timeout 90 "$d" run --background --process "$pkg:ping" \
    --framework "$fw" -J-Ddroiduin.headless=1 "$pkg" > "$log" 2>&1 || status=$?
check cycle "exit status" 0 "$status"
check cycle "the broadcast runs in :pong only" "[$pkg:pong] D/Procs: hello received in $pkg:pong" \
    "$(grep 'hello received' "$log")"
check cycle "the answer reaches both processes' runtime receivers once" \
    "[$pkg:ping] D/Procs: heard $pkg:pong in $pkg:ping
[$pkg:pong] D/Procs: heard $pkg:pong in $pkg:pong" "$(grep 'D/Procs: heard' "$log" | sort)"
check cycle "only :ping and :pong started" "$pkg:ping
$pkg:pong" "$(grep 'D/Procs: app onCreate' "$log" | sed 's/.*process=\([^ ]*\) .*/\1/' | sort)"
check cycle "both bound" "[$pkg:ping] D/Procs: bound PongService
[$pkg:pong] D/Procs: bound PingService" "$(grep 'D/Procs: bound' "$log" | sort)"
check cycle "both exited idle, and no other process" "I/droiduin: process $pkg:ping exited with 0
I/droiduin: process $pkg:pong exited with 0" \
    "$(grep 'I/droiduin: process .* exited' "$log" | sed 's/ (pid [0-9]*)//' | sort)"

# A process whose provider throws an Error at its start, which the app's default handler
# swallows, running the main looper itself (tests/apks/legacy :prov): attached before its
# providers were installed, as on Android, it exits idle (only an attached process does)
# with 0, as any idle process.
log=$t/broken.log
status=0
DROIDUIN_ROOT="$root" "$d" install --framework "$fw" \
    "$PWD/tests/apks/legacy/build/legacy.apk" > /dev/null 2>&1
DROIDUIN_ROOT="$root" timeout 60 "$d" run --background --process com.example.legacy:prov \
    --framework "$fw" -J-Ddroiduin.headless=1 com.example.legacy > "$log" 2>&1 || status=$?
check broken "exit status" 0 "$status"
check broken "the handler swallowed the provider's Error, then the process exited idle" \
    "[com.example.legacy:prov] D/Legacy: swallowed java.lang.NoClassDefFoundError: com/example/legacy/Missing on main
[com.example.legacy:prov] I/AppThread: Nothing runs: exiting
I/droiduin: process com.example.legacy:prov exited with 0" \
    "$(grep 'D/Legacy: swallowed\|I/AppThread: \|I/droiduin: process .* exited' "$log" \
        | sed 's/ (pid [0-9]*)//')"

# A run that begins with :worker; a launch then starts the main process (stage 2: its
# activity finishes at once), which records the AOT cache.
log=$t/aot.log
echo 2 > "$root/data/data/$pkg/files/stage"
DROIDUIN_ROOT="$root" timeout 90 "$d" run --background --process "$pkg:worker" \
    --framework "$fw" -J-Ddroiduin.headless=1 "$pkg" > "$log" 2>&1 &
run=$!
for _ in $(seq 300); do
    grep -q "D/Procs: app onCreate" "$log" && break
    sleep 0.1
done
check aot "the launch reaches the running app" "I/droiduin: $pkg is running: delivered" \
    "$(DROIDUIN_ROOT="$root" timeout 60 "$d" run --framework "$fw" \
        -J-Ddroiduin.headless=1 "$pkg" --component .MainActivity --extra from=aot 2>&1)"
status=0
wait $run || status=$?
run=
check aot "exit status" 0 "$status"
check aot "the main process started after :worker" "$pkg:worker
$pkg" "$(grep 'D/Procs: app onCreate' "$log" | sed 's/.*process=\([^ ]*\) .*/\1/')"
check aot "only the main process records" \
    "no AOT cache yet: this process does not record it
recording the AOT cache" "$(sed -n 's/.*JVM start [0-9]* ms (\([^)]*\)).*/\1/p' "$log")"
# The detached creation consumes the training data, then lets go of the lock.
for _ in $(seq 600); do
    [ -e "$app/aot.aotconf" ] || break
    sleep 0.1
done
flock "$app/aot.lock" true
check aot "one AOT cache, from the main process's run" 1 \
    "$(find "$app" -name 'aot-*.aot' | wc -l | tr -d ' ')"
# :far, the app's 20th process name, with the short idle time.
log=$t/far.log
status=0
DROIDUIN_ROOT="$root" timeout 90 "$d" run --framework "$fw" -J-Ddroiduin.headless=1 "$pkg" \
    --component .FarActivity > "$log" 2>&1 || status=$?
check far "exit status" 0 "$status"
check far ":far started in a process of its own" "$pkg
$pkg:far" "$(grep 'D/Procs: app onCreate' "$log" | sed 's/.*process=\([^ ]*\) .*/\1/')"
check far "its service answers from that process" "D/Procs: far bound pid=$(grep \
    "^\[$pkg:far\] D/Procs: app onCreate" "$log" | sed 's/.* pid=\([0-9]*\).*/\1/') own=false" \
    "$(grep 'D/Procs: far ' "$log")"
check far "both exited, :far idle" "I/droiduin: process $pkg exited with 0
I/droiduin: process $pkg:far exited with 0" \
    "$(grep 'I/droiduin: process .* exited' "$log" | sed 's/ (pid [0-9]*)//' | sort)"
isolated sandbox
isolated host DROIDUIN_NO_USERNS=1
if [ "$fail" != 0 ]; then
    echo "logs: $t/*.log" >&2
    [ ! -e "$app/aot.log" ] || cat "$app/aot.log" >&2
    exit 1
fi
echo "ok: procs (sandboxed and unsandboxed)"
