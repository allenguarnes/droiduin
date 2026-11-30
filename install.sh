#!/bin/sh
# Builds Droiduin from this checkout and installs it into the prefix ($DROIDUIN_ROOT,
# default ~/.droiduin) with `droiduin setup`. Run it again after pulling to update:
# the installation is replaced in place, and installed apps and their data stay.
#   ./install.sh [--with-arm-translation]
# --with-arm-translation then builds and installs ARM translation's component (a few
# minutes; see `droiduin component build arm64-bridge`), as the Hub's Components page does.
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
arm=
for arg; do
    case $arg in
        --with-arm-translation) arm=1 ;;
        *) die "unknown option $arg (usage: ./install.sh [--with-arm-translation])" ;;
    esac
done
command -v cargo > /dev/null || die "cargo not found: install Rust (https://rustup.rs)"
command -v javac > /dev/null || die "javac not found: install JDK 25 and put it on PATH"
# Droiduin runs apps on JDK 25 or newer (its AOT cache), found through JAVA_HOME, else PATH.
jdk=$(javac -version 2>&1 | sed -n 's/^javac \([0-9]*\).*/\1/p')
[ "${jdk:-0}" -ge 25 ] || die "javac on PATH is JDK ${jdk:-?}: Droiduin needs JDK 25 or newer"
if [ -n "${JAVA_HOME:-}" ]; then
    jdk=$(sed -n 's/^JAVA_VERSION="\([0-9]*\).*/\1/p' "$JAVA_HOME/release" 2>/dev/null)
    [ "${jdk:-0}" -ge 25 ] || die "JAVA_HOME ($JAVA_HOME) is JDK ${jdk:-?}: Droiduin needs JDK 25 or newer"
fi

cargo build --release            # droiduin and its WebView and speech helpers
cargo build --release -p hub     # Droiduin Hub
sh framework/build.sh            # Droiduin's Android framework
sh framework/res/build.sh        # Android's system resources (needs aapt2)
sh framework/fonts/build.sh      # bundled fonts
target/release/droiduin setup
[ -z "$arm" ] || target/release/droiduin component build arm64-bridge
