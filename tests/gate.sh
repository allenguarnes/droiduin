#!/bin/sh
# Merge gate: everything a change to main must pass. Lint, all Rust tests, the
# framework build (with the API drift check), and every end-to-end script.
# Corpus tests (T4) stay opt-in: pass --corpus to include them.
#
# usage: tests/gate.sh [--corpus] [-j N]
#
# Order: the debug-profile Rust steps (clippy, hub, cargo-test, then a prebuild of every binary
# and example the scripts build) run one after another, since cargo locks target/debug per
# invocation anyway. Beside them run the license check and, in target/release, the framework
# build and graphics.sh's release droiduin. Then smoke, translate and tests/framework/*.sh run
# N at a time (-j N or DROIDUIN_GATE_JOBS), longest first by the previous run's times. The
# default N fits both CPU and memory: min(nproc/4, (MemAvailable - 2 GiB) / job_mb, 8), at
# least 1, where job_mb is the measured peak of one script (JVM, cage, PipeWire, CEF). Each
# step also waits to start until job_mb + 2 GiB is available, so other load on the machine
# slows the gate down instead of pushing it into swap. Each gets its own XDG_DATA_HOME (target/gate/xdg/<step>) and
# XDG_RUNTIME_DIR (droiduin keys sandbox sockets by package there), and test APKs are built
# once per run (tests/apks/once.sh). The scripts in `serial` run alone afterwards.
# Each result line shows the step's time; the last line is `gate passed` or
# `gate failed: <steps>`.
set -eu
cd "$(dirname "$0")/.."
log=target/gate
# Memory per concurrent end-to-end script (measured: 260-640 MiB PSS each, translate 3.2 GiB
# but alone at the front; 3.8 GiB for six at once), and what the gate
# leaves free for everything else.
job_mb=1024
reserve_mb=2048
mem_available_mb() { awk '/^MemAvailable:/ { print int($2 / 1024) }' /proc/meminfo; }

# step <name> <command...>: runs it with its output in $log/<name>.log, prints the result
# line and records it in $log/<name>.status as "<ok|FAIL> <seconds>".
step() {
    name=$1
    shift
    t0=$(date +%s)
    if "$@" > "$log/$name.log" 2>&1; then r=ok; else r=FAIL; fi
    t=$(($(date +%s) - t0))
    echo "$r $t" > "$log/$name.status"
    if [ $r = ok ]; then
        printf 'ok    %-16s %4ss\n' "$name" "$t"
    else
        printf 'FAIL  %s (see %s/%s.log) %ss\n' "$name" "$log" "$name" "$t"
    fi
}

# Internal: one end-to-end step, run by xargs (`--step <name>`).
if [ "${1:-}" = --step ]; then
    name=$2
    floor=$((job_mb + reserve_mb))
    waited=
    while [ "$(mem_available_mb)" -lt $floor ]; do
        [ -n "$waited" ] || echo "wait  $name: under ${floor} MiB of memory available" >&2
        waited=1
        sleep 1
    done
    export XDG_DATA_HOME="$PWD/$log/xdg/$name"
    mkdir -p "$XDG_DATA_HOME"
    export XDG_RUNTIME_DIR="$DROIDUIN_GATE_RT/$name"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
    case $name in
    smoke) step smoke sh tests/dex/smoke.sh ;;
    translate) step translate sh tests/translate/run.sh ;;
    *) step "$name" sh "tests/framework/$name.sh" ;;
    esac
    exit 0
fi

# One build or test run per checkout at a time: a second one waits here instead of rebuilding
# target/ under the first (a concurrent install.sh and tests/gate.sh broke both). flock -o
# holds the lock itself, so daemons the run starts (sccache) don't inherit it.
if [ -z "${DROIDUIN_BUILD_LOCK:-}" ]; then
    mkdir -p target
    flock -n target/.build.lock true ||
        echo "Waiting for another build or test run in this checkout to finish..." >&2
    DROIDUIN_BUILD_LOCK=1 exec flock -o target/.build.lock sh tests/gate.sh "$@"
fi

usage() {
    echo "usage: tests/gate.sh [--corpus] [-j N]" >&2
    exit 2
}
corpus=
jobs=${DROIDUIN_GATE_JOBS:-}
while [ $# -gt 0 ]; do
    case $1 in
    --corpus) corpus=1 ;;
    -j) [ $# -gt 1 ] || usage; jobs=$2; shift ;;
    -j*) jobs=${1#-j} ;;
    *) usage ;;
    esac
    shift
done
if [ -z "$jobs" ]; then
    jobs=$(($(nproc) / 4))
    by_mem=$((($(mem_available_mb) - reserve_mb) / job_mb))
    [ "$jobs" -le "$by_mem" ] || jobs=$by_mem
    [ "$jobs" -le 8 ] || jobs=8
    [ "$jobs" -ge 1 ] || jobs=1
fi
case $jobs in *[!0-9]* | 0) usage ;; esac

# Droiduin and the test scripts need JDK 25 (JAVA_HOME, else java on PATH): fail at once
# instead of in every step.
jdk_home=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}
jdk=$(sed -n 's/^JAVA_VERSION="\([0-9]*\).*/\1/p' "$jdk_home/release" 2>/dev/null)
if [ "${jdk:-0}" -lt 25 ]; then
    echo "gate: $jdk_home is JDK ${jdk:-?}; Droiduin needs JDK 25 or newer (set JAVA_HOME and PATH)"
    exit 1
fi

# The previous run's step times order the end-to-end steps (longest first).
times=$(for f in "$log"/*.status; do
    [ -f "$f" ] || continue
    echo "$(cut -d' ' -f2 "$f") $(basename "$f" .status)"
done)
rm -rf "$log"
mkdir -p "$log/xdg"
# Safety net: nothing a test installs may land in the user's ~/.local/share (app menu).
export XDG_DATA_HOME="$PWD/$log/xdg"
# Test APK builds are shared between scripts: tests/apks/once.sh builds each once per run.
DROIDUIN_GATE_RUN="$$-$(date +%s)"
export DROIDUIN_GATE_RUN
# A short base: Unix socket paths under it must fit in sun_path.
DROIDUIN_GATE_RT=$(mktemp -d "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/droiduin-gate.XXXXXX")
export DROIDUIN_GATE_RT
trap 'rm -rf "$DROIDUIN_GATE_RT"' EXIT
start=$(date +%s)
echo "gate: end-to-end steps $jobs at a time ($(mem_available_mb) MiB available)"

# Scripts that run alone, after the concurrent ones. Keep this list short; each entry needs
# a reason.
serial=""

# Debug-profile Rust steps, then everything the scripts build in target/debug (so their own
# `cargo build` calls are no-ops that never relink a binary another script is running).
# The hub is outside default-members (GPUI is large): lint and build it on its own.
hub() { cargo clippy -q -p hub --all-targets -- -D warnings && cargo build -q -p hub && cargo test -q -p hub; }
prebuild() {
    cargo build -q &&
        cargo build -q -p droiduin -p wl-inject -p webview -p settings --example dump &&
        cargo build -q -p dbus-lite --examples
}
rust() {
    step clippy cargo clippy -q --all-targets -- -D warnings
    step hub hub
    step cargo-test cargo test -q
    step prebuild prebuild
}
# Beside them, sharing no outputs: cargo deny only reads metadata, and target/release has a
# cargo lock of its own.
framework() {
    sh framework/build.sh &&
        { [ -f target/framework/framework-res.apk ] || sh framework/res/build.sh; } &&
        { [ -d target/framework/fonts ] || sh framework/fonts/build.sh; }
}
side() {
    step licenses cargo deny check licenses
    step framework framework
    step prebuild-release cargo build -q --release -p droiduin
}
rust &
rust_pid=$!
side &
side_pid=$!
wait $rust_pid || true
wait $side_pid || true

# The end-to-end steps, longest first (new ones first: they may be long).
scripts=$(for t in tests/framework/*.sh; do basename "$t" .sh; done)
for s in smoke translate $scripts; do
    case " $serial " in *" $s "*) continue ;; esac
    t=$(echo "$times" | awk -v s="$s" '$2 == s { print $1 }')
    echo "${t:-9999} $s"
done | sort -rn | cut -d' ' -f2 | xargs -P "$jobs" -n 1 sh tests/gate.sh --step
for s in $serial; do
    sh tests/gate.sh --step "$s"
done
steps="clippy hub cargo-test prebuild licenses framework prebuild-release smoke translate $scripts"
if [ -n "$corpus" ]; then
    step corpus cargo test -q -p dex2class --release --test corpus -- --ignored
    steps="$steps corpus"
fi

failed=""
for s in $steps; do
    grep -q '^ok' "$log/$s.status" 2> /dev/null || failed="$failed $s"
done
t=$(($(date +%s) - start))
echo "total $((t / 60))m$((t % 60))s"
if [ -n "$failed" ]; then
    echo "gate failed:$failed"
    exit 1
fi
echo "gate passed"
