#!/bin/sh
# Builds Droiduin from this checkout and installs it into the prefix ($DROIDUIN_ROOT,
# default ~/.droiduin) with `droiduin setup`. Run it again after pulling to update:
# the installation is replaced in place, and installed apps and their data stay.
set -eu
cd "$(dirname "$0")"

# One build or test run per checkout at a time: a second one waits here instead of rebuilding
# target/ under the first (a concurrent install.sh and tests/gate.sh broke both). flock -o
# holds the lock itself, so daemons the run starts (sccache) don't inherit it.
if [ -z "${DROIDUIN_BUILD_LOCK:-}" ]; then
    mkdir -p target
    flock -n target/.build.lock true ||
        echo "Waiting for another build or test run in this checkout to finish..." >&2
    DROIDUIN_BUILD_LOCK=1 exec flock -o target/.build.lock sh ./install.sh "$@"
fi
die() { echo "install.sh: $*" >&2; exit 1; }
command -v cargo > /dev/null || die "cargo not found: install Rust (https://rustup.rs)"
command -v javac > /dev/null || die "javac not found: install JDK 21 and put it on PATH"

cargo build --release            # droiduin and its WebView helper
cargo build --release -p hub     # Droiduin Hub
sh framework/build.sh            # Droiduin's Android framework
sh framework/res/build.sh        # Android's system resources (needs aapt2)
sh framework/fonts/build.sh      # bundled fonts
target/release/droiduin setup
