#!/bin/sh
# Merge gate: everything a change to main must pass. Lint, all Rust tests, the
# framework build (with the API drift check), and every end-to-end script.
# Corpus tests (T4) stay opt-in: pass --corpus to include them.
set -eu
cd "$(dirname "$0")/.."
log=target/gate
mkdir -p "$log"
failed=""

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

step clippy cargo clippy -q --workspace --all-targets -- -D warnings
step licenses cargo deny check licenses
step cargo-test cargo test -q --workspace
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
