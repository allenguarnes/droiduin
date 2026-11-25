#!/bin/sh
# End-to-end Binder between apps through droiduin-system (crates/system): installs ipc-b (an
# AIDL service it registers with ServiceManager.addService) and ipc-a (its client) into a
# fresh prefix, runs B headless in the background, then A, both sandboxed, and checks A's
# lines:
# - the service is found by name, as a proxy (not a local binder), answers its descriptor,
#   a ping and a sync call;
# - identity: B's Binder.getCallingUid() is A's own uid (from packages.list, stamped by the
#   broker), distinct from B's, and B's getPackagesForUid names A; A can't register a service
#   under B's name (forged HELLOs are crates/system's tests);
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
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/ipc-b/build.sh > /dev/null
sh tests/apks/ipc-a/build.sh > /dev/null
cargo build -q -p droiduin -p system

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
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/ipc-b/build/ipc-b.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/ipc-a/build/ipc-a.apk > /dev/null 2>&1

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

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log; do
        echo "--- $f" >&2
        grep -e IpcA -e IpcB -e Binder -e droiduin-system -e Exception -e '^W/' -e '^E/' "$f" \
            | head -60 >&2 || true
    done
    exit 1
fi
echo "ipc: all checks passed"
