#!/bin/sh
# End-to-end Binder between apps through droiduin-system (crates/system): installs ipc-b (an
# AIDL service it registers with ServiceManager.addService) and ipc-a (its client) into a
# fresh prefix, runs B headless in the background, then A, both sandboxed, and checks A's
# lines:
# - the service is found by name, as a proxy (not a local binder), answers its descriptor,
#   a ping and a sync call;
# - identity: B's Binder.getCallingUid() is A's own uid (from packages.list, stamped by the
#   broker), distinct from B's, and B names A as its caller the way microG does (the calling
#   pid looked up among B's own processes, where it must not be found, sandboxed too, where
#   every app's main process has the same pid; then getPackagesForUid); A can't register a
#   service under B's name (forged HELLOs are crates/system's tests);
# - install-time permissions agree between an app's own check and droiduin-system's check of
#   its uid: B (signed with ipc-c's key) holds ipc-c's signature permission, A (unsigned) does
#   not, and neither holds the platform's signature permission INSTALL_PACKAGES they request;
#   B's own check (its ready line) and A's check of B's uid give the same answers;
# - runtime permissions of B's (Allow privately, Allow, Don't allow) checked by A by B's uid
#   and by its package name (PackageManager.checkPermission, as microG checks its clients):
#   granted as B's own check grants them; an unknown package holds nothing;
# - B's app ops checked by A (AppOpsManager for another uid, as an app passing data on checks
#   its clients: microG its location clients): A holds location with Allow (the user's own),
#   so B, with Allow privately, gets none of it; B's camera (Allow) is allowed, its microphone
#   (Don't allow) not, and another package for B's uid nothing;
# - 50 one-way calls arrive in order;
# - nested calls: B calls A's callback while A waits, three deep, and every callback runs on
#   A's waiting thread (holding its lock);
# - file descriptors both ways (pipes; a 500 KB parcel goes as a memfd);
# - an own binder sent back is itself; released proxies free the broker's nodes and let B's
#   binders go; one proxy per remote binder;
# - a 2 MB parcel fails with TransactionTooLargeException and the connection keeps working;
# - B's exit fires A's death recipient and later calls throw DeadObjectException.
# Then the same client unsandboxed (DROIDUIN_NO_USERNS=1: A opens its connection itself)
# against a new B, and the broker exits once both are gone (idle exit).
#
# Cross-app components (the broker's activity manager), with ipc-c, which has no launcher
# activity and is never started here: ipc-a's ComponentsActivity binds ipc-c's service,
# which starts ipc-c in the background (no window; its log shows the start, onBind and
# onUnbind per intent bound, onDestroy and its idle exit), calls it, resolves it by action
# through the PackageManager (as microG's companion finds microG's services), binds it
# implicitly, is refused a service guarded by a permission it lacks, starts and stops it; binds ipc-c's service of a process of its own
# (:own, which the supervisor starts for it, with its own Application; a provider of :own
# answers from the same pid, and :own itself queries a provider of ipc-c's main process, also
# through its hidden IContentProvider: query, call and insert reach it there), and
# :own exits idle once unbound; sends an ordered broadcast through ipc-c's
# manifest receiver (result code and data back) whose PONG reaches A's runtime receiver;
# queries ipc-c's provider (which sees A as its calling package; its read permission held,
# its signature write permission not: insert refused), resolves it by authority through the
# PackageManager, and reads a file from it (the descriptor ipc-c opened names, read raw
# from A's /proc, only its Android path); reaches a provider disabled in ipc-c's manifest
# only while ipc-c has enabled it at runtime (resolved through the PackageManager, created
# in the running ipc-c on demand; Meta's apps enable theirs so); reaches a non-exported
# provider only for the URI ipc-c granted; has ipc-c send A's PendingIntent (to a receiver
# only A can reach; the creator ipc-c sees is A); can't start ipc-c's unexported activity
# (implicitly not found, by name denied); gets an activity result from ipc-c (a
# no-UI activity, whose getCallingPackage is A), and the result of ipc-c's activity PendingIntent A sends with
# startIntentSenderForResult (getCallingPackage is A, the sender, not ipc-c, its creator:
# microG's FIDO takes the calling app from it); sends a Message to ipc-c's Messenger (AOSP's IMessenger descriptor;
# a Bundle and its own replyTo Messenger; the answer comes back), and makes a one-way call
# whose stub writes to its reply parcel, as Play Store's do; then, ipc-c idle and
# gone, an implicit broadcast wakes ipc-c's manifest receiver only with
# FLAG_INCLUDE_STOPPED_PACKAGES (goAsync), and ipc-c exits idle again. Along the way: a
# query over 1 MB (rows in a memfd), and revoking one package's URI grant leaves another's.
#
# Then ipc-a's BrokerActivity, one step per run:
# - pending: PendingIntents are records in the broker. ipc-a leaves ipc-c (kept running)
#   PendingIntents for its own private receiver (mutable, updated after ipc-c got it), its
#   private service and activity, and one it cancels (update, no-create rules checked), and
#   exits; ipc-b's FireActivity has ipc-c send them: the creator, kinds and mutability come
#   from the broker, the canceled one is refused, ipc-c can't cancel ipc-a's, and ipc-a,
#   started in the background, gets the broadcast (with ipc-c's fill-in), the service start
#   and the activity (headless) as its own;
# - background-start: ipc-c's service, in the background, starts ipc-a's activity and its
#   own: both blocked (Android 10+'s background activity starts; the broker logs each) under
#   ipc-a's plain binding, both started under its BIND_ALLOW_ACTIVITY_STARTS binding (ipc-b's
#   FireActivity above binds so too, for ipc-c's sends of ipc-a's activity PendingIntent);
# - service-restart: ipc-c's process is killed while ipc-a is bound with BIND_AUTO_CREATE:
#   ipc-a is disconnected, the broker restarts ipc-c, and ipc-a is connected again;
# - provider-cold: ipc-a queries ipc-c's provider while ipc-c doesn't run: the broker starts
#   it, it answers promptly, stays while ipc-a holds the provider, and exits once released;
# - a new broker: ipc-c, attached to a broker that is killed while it can't connect again,
#   attaches to the next one when that asks it to (no start timeout); a broker whose socket
#   is removed exits on its own, and ipc-c and ipc-a reach the next one; ipc-c in the
#   background with a started service, its broker gone for good, stops it and exits at once
#   (no settle time), so it can't keep the next broker from starting it;
# - display: ipc-a, headless though it inherits a WAYLAND_DISPLAY (as a run from a desktop
#   terminal does), starts ipc-c's activity, and ipc-c runs headless too (no WAYLAND_DISPLAY);
#   then from inside the test's own cage (wl-inject), ipc-a starts ipc-c's activity, and the
#   broker, started without a display, starts ipc-c on ipc-a's (the cage's WAYLAND_DISPLAY);
#   and ipc-c, started headless for a headless ipc-a's binding, shows the activity ipc-b then
#   starts from inside the cage in the cage (the same process: a connection to the caller's
#   display comes with the start); and ipc-c's activity that ipc-b starts for a result and that
#   finishes itself leaves the screen at once, though ipc-c's process stays until its idle
#   exit, and ipc-b gets the result;
# - restart: ipc-b registered its service and a runtime receiver; the test kills the broker
#   (the one of this test's prefix): ipc-b connects again and registers both again, and a new
#   ipc-a finds the service and reaches the receiver. (URI grants are not restored: the
#   broker forgets them, as Android does non-persistable grants on a reboot.)
# The broker's idle memory and CPU are printed.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/ipc-b/build.sh > /dev/null
sh tests/apks/ipc-a/build.sh > /dev/null
sh tests/apks/ipc-c/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

t=$PWD/target/framework-tests/ipc
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own).
# A short path: socket paths under it must fit in sun_path.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    export XDG_RUNTIME_DIR="$PWD/target/ipc-rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
# Full logs for every app for the next hour, as the hub's switch sets them: the checks read
# the debug lines of ipc-c's background runs (`run --log`). Processes other than the main one
# exit after 3 s idle, not 30 s (AppThread), as the main one does.
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "max_empty_time_millis=3000" \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/ipc-b/build/ipc-b.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/ipc-a/build/ipc-a.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/ipc-c/build/ipc-c.apk > /dev/null 2>&1
# B's runtime answers, which A checks: Allow privately, Allow, Don't allow.
printf '[app."com.example.ipc.b"]\nlocation = "private"\ncamera = "allow"\nmicrophone = "deny"\n' \
    >> "$DROIDUIN_ROOT/data/system/permissions.toml"
# A's: location Allow, which it may not pass to B (Allow privately).
printf '[app."com.example.ipc.a"]\nlocation = "allow"\n' \
    >> "$DROIDUIN_ROOT/data/system/permissions.toml"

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
# start_b <round>: B in the background, until it says it is ready.
start_b() {
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.ipc.b > "$t/b-$1.log" 2>&1 &
    bpid=$!
    for _ in $(seq 120); do
        grep -q '^D/IpcB: ready' "$t/b-$1.log" && return
        kill -0 "$bpid" 2> /dev/null || break
        sleep 0.5
    done
    echo "FAIL: ipc-b did not get ready ($1):" >&2
    cat "$t/b-$1.log" >&2
    exit 1
}
# run_a <round>: A's lines, after B exited.
run_a() {
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.ipc.a > "$t/a-$1.log" 2>&1 || {
        echo "FAIL: ipc-a exited nonzero ($1):" >&2
        cat "$t/a-$1.log" >&2
        exit 1
    }
    for _ in $(seq 60); do
        kill -0 "$bpid" 2> /dev/null || break
        sleep 0.5
    done
    if kill -0 "$bpid" 2> /dev/null; then
        echo "FAIL: ipc-b still runs after die() ($1)" >&2
        fail=1
        kill "$bpid"
        wait "$bpid" 2> /dev/null || true
    fi
    bpid=""
}
want="D/IpcA: found true local false
D/IpcA: descriptor com.example.ipc.IIpc ping true
D/IpcA: add 5
D/IpcA: uid caller is mine true, distinct from b true, app range true
D/IpcA: caller package com.example.ipc.a
D/IpcA: b uid names com.example.ipc.b true
D/IpcA: permissions -1,-1 b 0,-1
D/IpcA: b runtime uid 0 0 -1 name 0 0 -1 unknown -1
D/IpcA: b ops location 1 monitor 1 camera 0 microphone 1 wrong package 1
D/IpcA: squat refused true
D/IpcA: posted in order 50
D/IpcA: nested 6 on the waiting thread true
D/IpcA: readFd hello pipe
D/IpcA: pipeWith from b
D/IpcA: b keeps one proxy true
D/IpcA: tokens add nodes 20
D/IpcA: tokens released true
D/IpcA: b let them go true
D/IpcA: one proxy here true
D/IpcA: echo 500000 true
D/IpcA: echo 2000000 too large
D/IpcA: still working 2
D/IpcA: death notice true alive false
D/IpcA: dead call DeadObjectException"

start_b sandboxed
check "b's own permissions" "D/IpcB: ready uid in app range true permissions 0,-1" \
    "$(grep '^D/IpcB: ready' "$t/b-sandboxed.log")"
run_a sandboxed
check sandboxed "$want" "$(grep -e '^D/IpcA: ' -e '^E/IpcA: ' "$t/a-sandboxed.log" | grep -v '^D/IpcA: broker ')"
start_b host
DROIDUIN_NO_USERNS=1 run_a host
check "unsandboxed client" "$want" "$(grep -e '^D/IpcA: ' -e '^E/IpcA: ' "$t/a-host.log" | grep -v '^D/IpcA: broker ')"

# The broker started by the first app exits once no app is connected (10 s idle).
broker=$(sed -n 's/^D\/IpcA: broker //p' "$t/a-host.log")
if [ -n "$broker" ]; then
    for _ in $(seq 40); do
        [ -d "/proc/$broker" ] || break
        sleep 0.5
    done
    if [ -d "/proc/$broker" ]; then
        echo "FAIL: droiduin-system ($broker) still runs with no app connected" >&2
        fail=1
        # Only if it is ours: its log is in this test's prefix.
        grep -q "droiduin-system" "/proc/$broker/cmdline" 2> /dev/null && kill "$broker"
    fi
else
    echo "FAIL: no broker pid from ipc-a" >&2
    fail=1
fi

# Cross-app components (see the top). ipc-c's processes log to the prefix (`run --log`).
timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.ipc.a --component com.example.ipc.a.ComponentsActivity \
    > "$t/components.log" 2>&1 || {
    echo "FAIL: ipc-a components exited nonzero:" >&2
    cat "$t/components.log" >&2
    exit 1
}
want="D/IpcA: bound true .EchoService remote true
D/IpcA: echo true
D/IpcA: implicit resolved com.example.ipc.c/com.example.ipc.c.EchoService exported true
D/IpcA: implicit same binder true
D/IpcA: guarded refused
D/IpcA: started .EchoService
D/IpcA: stopped true
D/IpcA: own process com.example.ipc.c:own, its provider there true, the main process's provider gave it from-own, through its IContentProvider from-icp,ping:x@com.example.ipc.c,new
D/IpcA: ordered result 2 a,c
D/IpcA: pong from c
D/IpcA: query 2 rows, first hello, provider saw me true com.example.ipc.a
D/IpcA: big query 3000 rows whole true
D/IpcA: type vnd.android.cursor.dir/vnd.example.note
D/IpcA: resolved com.example.ipc.c/com.example.ipc.c.NotesProvider app com.example.ipc.c
D/IpcA: late before unresolved, no answer
D/IpcA: late enabled resolved com.example.ipc.c.LateProvider, late from c for com.example.ipc.a
D/IpcA: late default unresolved, no answer
D/IpcA: insert refused
D/IpcA: file file from c at /data/data/com.example.ipc.c/files/note.txt
D/IpcA: files before grant refused
D/IpcA: granted secret
D/IpcA: grant after revoking b true
D/IpcA: revoked refused
D/IpcA: ungranted refused
D/IpcA: private receiver got pending intent
D/IpcA: pending creator com.example.ipc.a mine true sent 1 delivered true
D/IpcA: hidden activity not found, denied
D/IpcA: result 7 42 x! from com.example.ipc.a
D/IpcA: pending result 8 42 y! from com.example.ipc.a
D/IpcA: messenger android.os.IMessenger answer 2 7 echo:hi sender mine true
D/IpcA: one-way call writing its reply true
D/IpcA: unbound
D/IpcA: woke"
# The PONG may arrive before or after the ordered result.
check components "$(printf '%s\n' "$want" | sort)" \
    "$(grep -e '^D/IpcA: ' -e '^E/IpcA: ' "$t/components.log" | sort)"
clog="$DROIDUIN_ROOT/log/com.example.ipc.c.log"
for _ in $(seq 120); do
    [ "$(cat "$clog"* 2> /dev/null | grep -c '^I/AppThread: Nothing runs: exiting')" -ge 2 ] && break
    sleep 0.5
done
want="I/Launcher: Started in the background for another app or process
D/IpcC: EchoService onCreate
D/IpcC: EchoService onBind null
D/IpcC: EchoService onBind com.example.ipc.c.ECHO
D/IpcC: EchoService onStartCommand s1
D/IpcC: ping ordered true
I/Launcher: Starting com.example.ipc.c/.ResultActivity for com.example.ipc.a
D/IpcC: ResultActivity for x
I/Launcher: Starting com.example.ipc.c/.ResultActivity for com.example.ipc.a
D/IpcC: ResultActivity for y
D/IpcC: EchoService onUnbind
D/IpcC: EchoService onUnbind
D/IpcC: EchoService onDestroy
I/AppThread: Nothing runs: exiting
I/Launcher: Started in the background for another app or process
D/IpcC: woken 2
I/AppThread: Nothing runs: exiting"
# Oldest log first: the first background start rotated to .log.1.
check "ipc-c lifecycle" "$want" "$(cat "$clog.1" "$clog" 2> /dev/null \
    | grep -e '^D/IpcC: ' -e '^E/IpcC: ' -e '^I/Launcher: Started in the background' \
        -e 'Starting com.example' -e '^I/AppThread: Nothing runs')"
check "ipc-c's own process" "[com.example.ipc.c:own] I/Launcher: Started in the background for another app or process
[com.example.ipc.c:own] D/IpcC: OwnService onCreate com.example.ipc.c:own
[com.example.ipc.c:own] I/AppThread: Nothing runs: exiting" \
    "$(cat "$clog.1" "$clog" 2> /dev/null | grep '^\[com.example.ipc.c:own\] ' \
        | grep -e 'D/IpcC: ' -e 'Started in the background' -e 'Nothing runs')"
# The process ends after its last line (the VM exits, a recording run writes the AOT cache):
# under load that takes a while.
clock="$DROIDUIN_ROOT/data/data/com.example.ipc.c/.droiduin_launch.lock"
for _ in $(seq 60); do
    flock -n "$clock" true && break
    sleep 0.5
done
if ! flock -n "$clock" true; then
    echo "FAIL: ipc-c still runs after its idle exit" >&2
    fail=1
fi

# stopped <package>: waits until no process of it runs (its launch lock is free).
stopped() {
    lock="$DROIDUIN_ROOT/data/data/$1/.droiduin_launch.lock"
    for _ in $(seq 120); do
        flock -n "$lock" true && return 0
        sleep 0.5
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
    for _ in $(seq 120); do
        [ "$(cat "$DROIDUIN_ROOT/log/$pkg.log"* 2> /dev/null | grep -c "$@")" -ge "$count" ] && break
        sleep 0.5
    done
    cat "$DROIDUIN_ROOT/log/$pkg.log"* 2> /dev/null | grep "$@" | sort
}
step() { # step <name>: ipc-a's BrokerActivity step, headless.
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.ipc.a --component com.example.ipc.a.BrokerActivity --extra "step=$1" \
        > "$t/step-$1.log" 2>&1 || {
        echo "FAIL: ipc-a step $1 exited nonzero:" >&2
        cat "$t/step-$1.log" >&2
        fail=1
    }
    grep -e '^D/IpcA: ' -e '^E/IpcA: ' "$t/step-$1.log" || true
}

# PendingIntents sent after their creator exited.
check pending "D/IpcA: pending update same true
D/IpcA: pending no create found true missing true
D/IpcA: pending held 4" "$(step pending)"
stopped com.example.ipc.a
timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
    com.example.ipc.b --component com.example.ipc.b.FireActivity > "$t/fire.log" 2>&1 || true
check fire "D/IpcB: fired creator com.example.ipc.a kinds true mutable true sent 3 canceled refused cancel refused" \
    "$(grep -e '^D/IpcB: ' -e '^E/IpcB: ' "$t/fire.log")"
check "pending intents as ipc-a" "D/IpcA: pending service started s
D/IpcA: private receiver got later v2 fill c
D/IpcA: shown for pending intent" \
    "$(logged com.example.ipc.a 3 -e '^D/IpcA: pending service' -e '^D/IpcA: private receiver' \
        -e '^D/IpcA: shown for')"
stopped com.example.ipc.a
stopped com.example.ipc.c

# Background activity starts: ipc-c's service, in the background, starts ipc-a's activity and
# one of its own; both are blocked (logged by the broker) while ipc-a binds it plainly, and
# start while ipc-a (shown) binds it with BIND_ALLOW_ACTIVITY_STARTS.
check "background starts" "D/IpcA: background start plain 1
D/IpcA: background start allowed 1
D/IpcA: started by ipc-c allowed" "$(step background-start)"
check "background starts in ipc-c" "D/IpcC: ResultActivity for allowed" \
    "$(logged com.example.ipc.c 1 -e '^D/IpcC: ResultActivity for' | sed 's/^\[[^]]*\] //')"
syslog="$DROIDUIN_ROOT/log/droiduin-system.log"
check "background starts in the broker" "W/droiduin-system: Background activity launch blocked: com.example.ipc.c -> com.example.ipc.a/com.example.ipc.a.BrokerActivity
W/droiduin-system: Background activity launch blocked: com.example.ipc.c -> com.example.ipc.c/com.example.ipc.c.ResultActivity
I/droiduin-system: activity start: com.example.ipc.c -> com.example.ipc.a/com.example.ipc.a.BrokerActivity: bound by a visible app
I/droiduin-system: activity start: com.example.ipc.c -> com.example.ipc.c/com.example.ipc.c.ResultActivity: bound by a visible app" \
    "$(cat "$syslog"* | grep -e 'Background activity launch blocked: com.example.ipc.c' \
        -e 'activity start: com.example.ipc.c ' | sed 's/ (uid [^)]*)//' \
        | grep -e BrokerActivity -e ResultActivity)"
stopped com.example.ipc.a
stopped com.example.ipc.c

# A bound service restarted after its process died; meanwhile a client of the dead process's
# provider throws DeadObjectException.
check "service restart" "D/IpcA: dead provider client DeadObjectException
D/IpcA: service restart disconnected true connected again true new binder true echo true" \
    "$(step service-restart)"
stopped com.example.ipc.c

# A provider of an app that doesn't run: the broker starts it for the provider, which
# answers within 2 s; the client's ContentProviderClient keeps ipc-c running past its idle
# time (the same process answers 8 s later), and ipc-c exits idle once it is closed.
check "provider in a stopped app" "D/IpcA: cold provider rows 2 in time true
D/IpcA: held provider same process true" "$(step provider-cold)"
stopped com.example.ipc.c

# Background limits, with a 2 s settle time (Android's is 60 s): a service ipc-c started
# itself is stopped once ipc-c is in the background (its client gone), and ipc-c exits.
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "background_settle_time=2000,max_empty_time_millis=3000" \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
check "linger" "D/IpcA: linger plain true" "$(step linger-plain)"
started=$(date +%s)
check "service stopped in the background" "D/IpcC: LingerService onDestroy
D/IpcC: LingerService onStartCommand plain
W/Services: Stopping service due to app idle: com.example.ipc.c/.LingerService" \
    "$(logged com.example.ipc.c 3 -e 'LingerService' -e 'due to app idle')"
stopped com.example.ipc.c && echo "ipc: ipc-c exited $(($(date +%s) - started)) s after its client (settle 2 s)"
rm -f "$DROIDUIN_ROOT"/log/com.example.ipc.c.log*
# A foreground service keeps it: still running well past the settle and idle times.
check "linger foreground" "D/IpcA: linger foreground true" "$(step linger-foreground)"
sleep 8
lock="$DROIDUIN_ROOT/data/data/com.example.ipc.c/.droiduin_launch.lock"
if flock -n "$lock" true; then
    echo "FAIL: ipc-c with a foreground service exited in the background" >&2
    fail=1
fi
check "foreground service kept" "D/IpcC: LingerService onStartCommand foreground" \
    "$(logged com.example.ipc.c 1 -e 'LingerService' -e 'due to app idle' -e 'Nothing runs')"
broker_of_prefix() {
    for p in $(pgrep -x droiduin-system || true); do
        if tr '\0' '\n' < "/proc/$p/environ" 2> /dev/null | grep -qx "DROIDUIN_ROOT=$DROIDUIN_ROOT"; then
            echo "$p"
        fi
    done
}
# A new broker meets an app attached to one that is gone: ipc-c (kept by its foreground
# service) loses its broker while the runtime dir is out of reach, so it can't connect again
# on its own; the next broker, started for ipc-a's bind, asks ipc-c to attach (`run
# --background`, a launch message to the running app), and it does, at once.
gone=$(broker_of_prefix)
chmod 000 "$XDG_RUNTIME_DIR"
kill $gone
logged com.example.ipc.c 1 -e 'Not connected to droiduin-system again' > /dev/null
chmod 700 "$XDG_RUNTIME_DIR"
started=$(date +%s)
check "attach to a new broker" "D/IpcA: linger plain true" "$(step linger-plain)"
took=$(($(date +%s) - started))
if [ "$took" -ge 30 ]; then
    echo "FAIL: ipc-c took $took s to attach to the new broker" >&2
    fail=1
fi
# A broker whose socket is removed (its runtime dir cleaned up, as a test run's) exits on
# its own, so it can't keep ipc-c from the next one, which new apps reach.
stale=$(broker_of_prefix)
rm "$XDG_RUNTIME_DIR"/droiduin/sys-*.sock
for _ in $(seq 20); do
    [ -d "/proc/$stale" ] || break
    sleep 0.5
done
if [ -d "/proc/$stale" ]; then
    echo "FAIL: droiduin-system ($stale) still runs with its socket removed" >&2
    fail=1
    kill "$stale"
fi
started=$(date +%s)
check "after a removed socket" "D/IpcA: linger plain true" "$(step linger-plain)"
took=$(($(date +%s) - started))
if [ "$took" -ge 30 ]; then
    echo "FAIL: ipc-c took $took s to reach the broker after its socket was removed" >&2
    fail=1
fi
# An orphan: ipc-c, in the background with a service it started (Android's 60 s settle time
# again), loses its broker for good (the runtime dir out of reach, as a test run's removed
# under a background microG): nothing can send it work, and while it runs no other broker
# can start ipc-c, so it stops the service and exits at once, as Android's apps die with
# system_server.
$d stop com.example.ipc.c > /dev/null
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "max_empty_time_millis=3000" > "$DROIDUIN_ROOT/data/system/settings.toml"
rm -f "$DROIDUIN_ROOT"/log/com.example.ipc.c.log*
check "orphan's service" "D/IpcA: linger plain true" "$(step linger-plain)"
gone=$(broker_of_prefix)
chmod 000 "$XDG_RUNTIME_DIR"
kill $gone
started=$(date +%s)
lock="$DROIDUIN_ROOT/data/data/com.example.ipc.c/.droiduin_launch.lock"
for _ in $(seq 60); do
    flock -n "$lock" true && break
    sleep 0.5
done
took=$(($(date +%s) - started))
chmod 700 "$XDG_RUNTIME_DIR"
if ! flock -n "$lock" true || [ "$took" -ge 20 ]; then
    echo "FAIL: ipc-c, orphaned in the background, still ran $took s after its broker ended" >&2
    fail=1
fi
check "orphan exits" "D/IpcC: LingerService onDestroy
I/AppThread: No droiduin-system to work for: exiting
W/Services: Stopping service due to app idle: com.example.ipc.c/.LingerService" \
    "$(logged com.example.ipc.c 3 -e 'LingerService onDestroy' -e 'due to app idle' \
        -e 'No droiduin-system')"
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "background_settle_time=2000,max_empty_time_millis=3000" \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
# A music player: its foreground service outlives its window.
timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 com.example.ipc.a \
    --component com.example.ipc.a.BrokerActivity --extra step=player > "$t/step-player.log" 2>&1 &
ppid=$!
for _ in $(seq 120); do
    grep -q '^D/IpcA: player in the foreground' "$t/step-player.log" && break
    sleep 0.5
done
sleep 8
if ! kill -0 "$ppid" 2> /dev/null; then
    echo "FAIL: ipc-a's foreground service ended with its window:" >&2
    cat "$t/step-player.log" >&2
    fail=1
fi
$d stop com.example.ipc.c > /dev/null
# An update (`droiduin setup`): ipc-c, running in the background only (a started service,
# Android's 60 s settle time again), is stopped; ipc-a, in use (its foreground service), keeps
# running on the old version and is listed; the broker is restarted and ipc-a connects again.
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
# ipc-a runs (its player): the step goes to that process, whose log has its line.
step linger-plain > /dev/null
for _ in $(seq 120); do
    grep -q '^D/IpcA: linger plain true' "$t/step-player.log" && break
    sleep 0.5
done
check "linger before setup" "D/IpcA: linger plain true" \
    "$(grep '^D/IpcA: linger' "$t/step-player.log")"
old_broker=$(broker_of_prefix)
setup_out=$($d setup --framework target/framework 2>&1) || {
    echo "FAIL: setup:" >&2
    echo "$setup_out" >&2
    fail=1
}
echo "$setup_out" > "$t/setup.log"
check "setup restarts" "com.example.ipc.c stopped
Restarted droiduin-system (apps connect to the new one)
Still running the previous version: com.example.ipc.a (restart them to update)" \
    "$(echo "$setup_out" | grep -e ' stopped' -e '^Restarted' -e '^Still running')"
if ! flock -n "$DROIDUIN_ROOT/data/data/com.example.ipc.c/.droiduin_launch.lock" true; then
    echo "FAIL: ipc-c still runs after setup" >&2
    fail=1
fi
for _ in $(seq 20); do
    [ -z "$old_broker" ] || [ ! -d "/proc/$old_broker" ] && break
    sleep 0.5
done
if [ -z "$old_broker" ] || [ -d "/proc/$old_broker" ]; then
    echo "FAIL: setup did not stop droiduin-system ($old_broker)" >&2
    fail=1
fi
for _ in $(seq 60); do
    grep -q 'Connected to droiduin-system again' "$t/step-player.log" && break
    sleep 0.5
done
if ! kill -0 "$ppid" 2> /dev/null || ! grep -q 'Connected to droiduin-system again' "$t/step-player.log"; then
    echo "FAIL: ipc-a (in use) did not keep running and connect to the new broker" >&2
    fail=1
fi
$d stop com.example.ipc.a > /dev/null
wait "$ppid" 2> /dev/null || true

# An activity the broker starts opens on the caller's display. A headless caller has none,
# whatever WAYLAND_DISPLAY it inherited (a path nothing listens on), and nor has its target.
WAYLAND_DISPLAY=$t/inherited-display timeout 300 $d run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dipc.display_wait_ms=3000 com.example.ipc.a \
    --component com.example.ipc.a.BrokerActivity --extra step=display > "$t/step-headless.log" 2>&1 || {
    echo "FAIL: ipc-a headless display step exited nonzero:" >&2
    cat "$t/step-headless.log" >&2
    fail=1
}
check "display of a headless caller's target" "D/IpcC: display null" \
    "$(logged com.example.ipc.c 1 '^D/IpcC: display ')"
stopped com.example.ipc.c
# ipc-a runs in the test's cage (WAYLAND_DISPLAY as an absolute path, so the broker's runtime
# dir stays the test's).
rt=$XDG_RUNTIME_DIR
target/debug/wl-inject --log "$t/display.log" --step "wait-log ^D/IpcA:.display.started 120000" \
    --step "wait-exit 120000" -- sh -c 'echo "socket $XDG_RUNTIME_DIR/$WAYLAND_DISPLAY"
        WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
        exec "$2" run --framework target/framework \
        com.example.ipc.a --component com.example.ipc.a.BrokerActivity --extra step=display' \
    sh "$rt" "$PWD/$d" > /dev/null 2>&1 || {
    echo "FAIL: wl-inject (display step) failed:" >&2
    cat "$t/display.log" >&2
    fail=1
}
export XDG_RUNTIME_DIR="$rt"
socket=$(sed -n 's/^socket //p' "$t/display.log")
check "display of a started app" "D/IpcC: display $socket" \
    "$(logged com.example.ipc.c 2 '^D/IpcC: display ' | grep -v 'display null$')"
stopped com.example.ipc.c
# A process started headless shows an activity a caller with a display starts in it later
# (one process, as on Android): ipc-a, headless, binds ipc-c's service (ipc-c starts with no
# display), then from inside the cage ipc-b starts ipc-c's ColorActivity, which the same
# process shows in the cage (the broker passes a connection to ipc-b's display with the start).
timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 -J-Dipc.hold_ms=120000 \
    com.example.ipc.a --component com.example.ipc.a.BrokerActivity --extra step=hold \
    > "$t/step-hold.log" 2>&1 &
hpid=$!
for _ in $(seq 120); do
    grep -q '^D/IpcA: hold bound' "$t/step-hold.log" && break
    sleep 0.5
done
check "hold" "D/IpcA: hold bound true" "$(grep '^D/IpcA: hold' "$t/step-hold.log")"
# The cage's app runs ipc-b and follows ipc-c's log, for wait-log.
target/debug/wl-inject --log "$t/late.log" --step "wait-log ^D/IpcB:.show.started 120000" \
    --step "wait-log ^D/IpcC:.color.created 60000" --step "wait 3000" \
    --step "screenshot $t/late.png" --step "expect-pixel 200 200 #c03060 8" \
    -- sh -c 'tail -n 0 -F "$DROIDUIN_ROOT/log/com.example.ipc.c.log" 2> /dev/null &
        tp=$!
        WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
            "$2" run --framework target/framework -J-Dipc.display_wait_ms=6000 \
            com.example.ipc.b --component com.example.ipc.b.ShowActivity
        kill $tp' \
    sh "$rt" "$PWD/$d" > /dev/null 2>&1 || {
    echo "FAIL: ipc-c, started headless, did not show its activity on a later caller's display:" >&2
    cat "$t/late.log" >&2
    fail=1
}
export XDG_RUNTIME_DIR="$rt"
# One process: the start for the binding, then the activity (each start begins a new log).
check "late display in the same process" "I/Launcher: Started in the background for another app or process
D/IpcC: color created" "$(grep -e '^I/Launcher: Started in the background' -e '^D/IpcC: color created' \
    "$DROIDUIN_ROOT/log/com.example.ipc.c.log")"
kill "$hpid" 2> /dev/null || true
wait "$hpid" 2> /dev/null || true
$d stop com.example.ipc.c > /dev/null
stopped com.example.ipc.c
# An activity another app started for a result finishes on its own while its process stays
# (other apps' components keep it; here the 3 s idle exit): its window is gone at once, not
# when the process exits, and the caller gets the result.
target/debug/wl-inject --log "$t/finish.log" --step "wait-log ^D/IpcC:.color.created 120000" \
    --step "wait 1000" --step "expect-pixel 200 200 #c03060 8" \
    --step "wait-log ^D/IpcC:.color.destroyed 20000" --step "wait 150" \
    --step "screenshot $t/finish.png" --step "expect-pixel 200 200 #3060c0 8" \
    --step "wait-log ^D/IpcB:.color.result.7.0 5000" \
    -- sh -c 'tail -n 0 -F "$DROIDUIN_ROOT/log/com.example.ipc.c.log" 2> /dev/null &
        tp=$!
        WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
            "$2" run --framework target/framework -J-Dipc.display_wait_ms=8000 \
            -J-Dipc.color_finish_ms=2000 com.example.ipc.b --component com.example.ipc.b.ShowActivity
        kill $tp' \
    sh "$rt" "$PWD/$d" > /dev/null 2>&1 || {
    echo "FAIL: the window of an activity started for a result stayed after it finished:" >&2
    cat "$t/finish.log" >&2
    fail=1
}
export XDG_RUNTIME_DIR="$rt"
stopped com.example.ipc.c
# An app kept only by another app's binding, whose broker goes while it can't connect again
# (the runtime dir out of reach, as when a session's is removed), exits once idle: no broker
# can send it work, and the next one starts it again when needed.
timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 -J-Dipc.hold_ms=120000 \
    com.example.ipc.a --component com.example.ipc.a.BrokerActivity --extra step=hold \
    > "$t/step-orphan.log" 2>&1 &
hpid=$!
for _ in $(seq 120); do
    grep -q '^D/IpcA: hold bound' "$t/step-orphan.log" && break
    sleep 0.5
done
check "orphan hold" "D/IpcA: hold bound true" "$(grep '^D/IpcA: hold' "$t/step-orphan.log")"
gone=$(broker_of_prefix)
chmod 000 "$XDG_RUNTIME_DIR"
kill $gone
clog=$DROIDUIN_ROOT/log/com.example.ipc.c.log
for _ in $(seq 60); do
    grep -q 'Not connected to droiduin-system again' "$clog" && break
    sleep 0.5
done
chmod 700 "$XDG_RUNTIME_DIR"
stopped com.example.ipc.c || echo "FAIL: ipc-c, orphaned by its broker, did not exit idle" >&2
kill "$hpid" 2> /dev/null || true
wait "$hpid" 2> /dev/null || true

# The broker killed while ipc-b runs: ipc-b registers again.
start_b restart
broker=""
for p in $(pgrep -x droiduin-system || true); do
    if tr '\0' '\n' < "/proc/$p/environ" 2> /dev/null | grep -qx "DROIDUIN_ROOT=$DROIDUIN_ROOT"; then
        broker=$p
    fi
done
if [ -n "$broker" ]; then
    # Idle cost: memory, and CPU over 5 s with ipc-b connected and nothing happening.
    ticks() { awk '{print $14 + $15}' "/proc/$broker/stat"; }
    before=$(ticks)
    sleep 5
    echo "ipc: broker idle: $(grep VmRSS "/proc/$broker/status" | tr -s ' '), $(($(ticks) - before)) CPU ticks in 5 s"
    kill "$broker"
    for _ in $(seq 60); do
        grep -q 'Connected to droiduin-system again' "$t/b-restart.log" && break
        sleep 0.5
    done
    check "restart" "D/IpcA: restart found true
D/IpcA: restart add 5" "$(step restart)"
    for _ in $(seq 60); do
        kill -0 "$bpid" 2> /dev/null || break
        sleep 0.5
    done
    check "receiver after restart" "D/IpcB: hello again" "$(grep '^D/IpcB: hello' "$t/b-restart.log")"
else
    echo "FAIL: no droiduin-system of this test's prefix" >&2
    fail=1
fi
kill "$bpid" 2> /dev/null || true
bpid=""

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e IpcA -e IpcB -e IpcC -e AppThread -e Launcher -e Binder -e droiduin-system -e Exception -e '^W/' -e '^E/' "$f" \
            | head -60 >&2 || true
    done
    exit 1
fi
echo "ipc: all checks passed"
