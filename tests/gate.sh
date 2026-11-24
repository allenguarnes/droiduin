#!/bin/sh
# Merge gate: everything a change to main must pass. Lint, all Rust tests, the
# framework build (with the API drift check), and every end-to-end script.
# Corpus tests (T4) stay opt-in: pass --corpus to include them.
set -eu
cd "$(dirname "$0")/.."
# One build or test run per checkout at a time: a second one waits here instead of rebuilding
# target/ under the first (a concurrent install.sh and tests/gate.sh broke both). flock -o
# holds the lock itself, so daemons the run starts (sccache) don't inherit it.
if [ -z "${DROIDUIN_BUILD_LOCK:-}" ]; then
    mkdir -p target
    flock -n target/.build.lock true ||
        echo "Waiting for another build or test run in this checkout to finish..." >&2
    DROIDUIN_BUILD_LOCK=1 exec flock -o target/.build.lock sh tests/gate.sh "$@"
fi
log=target/gate
mkdir -p "$log"
# Safety net: nothing a test installs may land in the user's ~/.local/share (app menu).
export XDG_DATA_HOME="$PWD/$log/xdg"
mkdir -p "$XDG_DATA_HOME"
failed=""
# Droiduin and the test scripts need JDK 25 (JAVA_HOME, else java on PATH): fail at once
# instead of in every step.
jdk_home=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}
jdk=$(sed -n 's/^JAVA_VERSION="\([0-9]*\).*/\1/p' "$jdk_home/release" 2>/dev/null)
if [ "${jdk:-0}" -lt 25 ]; then
    echo "gate: $jdk_home is JDK ${jdk:-?}; Droiduin needs JDK 25 or newer (set JAVA_HOME and PATH)"
    exit 1
fi

step() {
    name=$1
    shift
    if "$@" > "$log/$name.log" 2>&1; then
        echo "ok    $name"
    else
        echo "FAIL  $name (see $log/$name.log)"
        failed="$failed $name"
    fi
}

step clippy cargo clippy -q --all-targets -- -D warnings
# The hub is outside default-members (GPUI is large): lint and build it on its own.
hub() { cargo clippy -q -p hub --all-targets -- -D warnings && cargo build -q -p hub && cargo test -q -p hub; }
step hub hub
step licenses cargo deny check licenses
step cargo-test cargo test -q
step framework sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
step smoke sh tests/dex/smoke.sh
step translate sh tests/translate/run.sh
for t in tests/framework/*.sh; do
    step "$(basename "$t" .sh)" sh "$t"
done
if [ "${1:-}" = "--corpus" ]; then
    step corpus cargo test -q -p dex2class --release --test corpus -- --ignored
fi

if [ -n "$failed" ]; then
    echo "gate failed:$failed"
    exit 1
fi
echo "gate passed"
