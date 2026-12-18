#!/bin/sh
# Merge gate: everything a change to main must pass. Lint, all Rust tests, the
# framework build (with the API drift check), and every end-to-end script.
# Corpus tests (T4) stay opt-in: pass --corpus to include them.
#
# usage: tests/gate.sh [--corpus] [-j N]
#
# Order: the debug-profile Rust steps (clippy, hub, cargo-test, then a prebuild of every binary
# and example the scripts use) run one after another, since cargo locks target/debug per
# invocation anyway. Beside them run the license check, the framework build, the release
# droiduin (graphics, res and text) and the AArch64 build check. The scripts' own builds
# (tests/build.sh) are skipped in a gate run, and the `binaries` step fails if a binary
# changed while they ran. Then smoke,
# translate and tests/framework/*.sh run N at a time (-j N or DROIDUIN_GATE_JOBS), longest
# first by the previous run's times; the timing-sensitive step (camera) runs
# alone after them, on an otherwise idle machine. The default N fits both CPU and memory:
# min(nproc/2, (MemAvailable - reserve_mb) / job_mb, 8), at least 1. Each step
# also waits to start until job_mb + reserve_mb is available, so other load on the machine
# slows the gate down instead of pushing it into swap. Each step gets its own XDG_DATA_HOME
# (target/gate/xdg/<step>) and XDG_RUNTIME_DIR (sandbox sockets live there), and test APKs
# are built once per run (tests/apks/once.sh).
# Each result line shows the step's time; then the total. The last line is `gate passed` or
# `gate failed: <steps>`.
set -eu
cd "$(dirname "$0")/.."
log=target/gate
# Memory per concurrent end-to-end step (measured: 260-640 MiB PSS per script, translate's own
# pool 3.2 GiB, at most 4.1 GiB for six steps at once), and what the gate leaves free for
# everything else.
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
    # A short name: the sandbox's sockets (<dir>/wl-<pid>-<ns>/droiduin/<id>/<socket>) must
    # fit in sun_path (108 bytes), or the app is not started.
    export XDG_RUNTIME_DIR="$DROIDUIN_GATE_RT/$(printf %s "$name" | cksum | cut -c1-6)"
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
    jobs=$(($(nproc) / 2))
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
# Safety net: account secrets never reach the user's desktop keyring.
export DROIDUIN_KEYRING=file
unset DROIDUIN_KEYRING_BUS
# Safety net: no test reaches the user's session bus (its systemd would get app scopes,
# its portals and services requests); tests that need a bus start a private one.
export DBUS_SESSION_BUS_ADDRESS="unix:path=$PWD/$log/no-session-bus"
# The hardware decoder probe's 15 s are too few beside the other steps (19 s at -j8).
export DROIDUIN_HWDEC_PROBE_SECS=45
# Test APK builds are shared between scripts: tests/apks/once.sh builds each once per run.
DROIDUIN_GATE_RUN="$$-$(date +%s)"
export DROIDUIN_GATE_RUN
# A short base: Unix socket paths under it must fit in sun_path.
DROIDUIN_GATE_RT=$(mktemp -d "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/droiduin-gate.XXXXXX")
export DROIDUIN_GATE_RT
trap 'rm -rf "$DROIDUIN_GATE_RT"' EXIT
start=$(date +%s)
echo "gate: end-to-end steps $jobs at a time ($(mem_available_mb) MiB available)"

# Debug-profile Rust steps, then everything the scripts use in target/debug, which they don't
# build themselves in a gate run (tests/build.sh): any other package set unifies features
# differently and would relink target/debug/droiduin under the apps running from it. Every
# example of the default members first (examples turn on dev-dependency features, so their
# droiduin differs), then the binaries last: target/debug/droiduin is the one `cargo build`
# makes.
# The hub is outside default-members (GPUI is large): lint and build it on its own.
hub() { cargo clippy -q -p hub --all-targets -- -D warnings && cargo build -q -p hub && cargo test -q -p hub; }
prebuild() { cargo build -q --examples && cargo build -q; }
rust() {
    step clippy cargo clippy -q --all-targets -- -D warnings
    step hub hub
    step cargo-test cargo test -q
    step prebuild prebuild
}
# Beside them, sharing no outputs: cargo deny only reads metadata, target/release has a
# cargo lock of its own, and the AArch64 check (tests/aarch64.sh) builds nothing in
# target/debug but build scripts.
# The resource build also links preinstalled packages (Calendar and Contacts Storage): rebuild
# when one's manifest or resources changed, not only when framework-res.apk is missing.
res_fresh() {
    [ -f target/framework/framework-res.apk ] || return 1
    # The device overlay and the build script make framework-res.apk itself.
    [ -z "$(find framework/res/overlay framework/res/build.sh -newer target/framework/framework-res.apk)" ] || return 1
    for entry in calendar-provider:CalendarProvider contacts-provider:ContactsProvider; do
        apk=target/framework/priv-app/${entry#*:}.apk
        src=framework/${entry%%:*}
        [ -f "$apk" ] && [ -z "$(find "$src/AndroidManifest.xml" "$src/res" -newer "$apk")" ] || return 1
    done
}
# framework/build.sh rebuilds everything (26 s): skip it when every jar it makes is there and
# none of its inputs is newer than framework.jar, the first jar it writes. The AOSP API files
# (target/aosp) are fixed by the tag in build.sh; framework/gen is its own output.
framework_fresh() {
    jar=target/framework/framework.jar
    for f in "$jar" target/framework/org.apache.http.legacy.jar \
        target/framework/com.android.location.provider.jar \
        target/framework/androidx.window.extensions.jar target/framework/androidx.window.sidecar.jar \
        target/framework/priv-app/CalendarProvider.jar target/framework/priv-app/ContactsProvider.jar \
        target/framework/aot-base.classlist; do
        [ -f "$f" ] || return 1
    done
    [ -z "$(find framework/build.sh framework/aot-base.classlist framework/src framework/jdk-http \
        framework/apache-http framework/location-provider framework/window-extensions \
        framework/window-sidecar framework/android-common framework/calendar-provider/src \
        framework/calendar-provider/compile-only framework/contacts-provider/src \
        framework/contacts-provider/compile-only crates/apigen Cargo.lock \
        -newer "$jar" 2> /dev/null | head -1)" ]
}
framework() {
    { framework_fresh || sh framework/build.sh; } &&
        { res_fresh || sh framework/res/build.sh; } &&
        sh framework/fonts/build.sh # fetches only the fonts not there yet
}
side() {
    step licenses cargo deny check licenses
    step framework framework
    step prebuild-release cargo build -q --release -p droiduin
    step aarch64 sh tests/aarch64.sh
    step bridge-fetch sh bridge/tests/fetch.sh
}
rust &
rust_pid=$!
side &
side_pid=$!
wait $rust_pid || true
wait $side_pid || true

# From here on the scripts build nothing (tests/build.sh); a failed prebuild fails the gate
# on its own. The binaries step checks that none of these changed during the scripts.
export DROIDUIN_GATE_BUILT=1
built="target/debug/droiduin target/debug/wl-inject target/release/droiduin"
stamp() { stat -c '%n inode %i modified %y' $built 2>&1; }
stamp > "$log/binaries.before"
binaries() {
    echo "after the prebuild:"
    cat "$log/binaries.before"
    echo "after the end-to-end steps:"
    stamp | tee "$log/binaries.after"
    cmp -s "$log/binaries.before" "$log/binaries.after" || {
        echo "changed while the end-to-end steps ran (a script built with cargo, not tests/build.sh?)"
        return 1
    }
}

# The end-to-end steps, longest first (new ones first: they may be long). app-server.sh is a
# helper the scripts source, not a test. The solo steps have real-time limits that the other
# steps' load breaks (camera: a 20 fps preview + analysis floor; codec: its encoder-probe host
# process SIGSEGVs when the GPU is busy, gate 2026-12-18 twice, green solo): they run one at a
# time after the pool.
solo="camera codec"
scripts=$(for t in tests/framework/*.sh; do
    s=$(basename "$t" .sh)
    case $s in app-server) ;; *) echo "$s" ;; esac
done)
for s in smoke translate $scripts; do
    case " $solo " in *" $s "*) continue ;; esac
    t=$(echo "$times" | awk -v s="$s" '$2 == s { print $1 }')
    echo "${t:-9999} $s"
done | sort -rn | cut -d' ' -f2 | xargs -P "$jobs" -n 1 sh tests/gate.sh --step
for s in $solo; do
    sh tests/gate.sh --step "$s"
done
step binaries binaries
steps="clippy hub cargo-test prebuild licenses framework prebuild-release aarch64 smoke translate $scripts binaries"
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
