#!/bin/sh
# Builds Droiduin from this checkout and installs it into the prefix ($DROIDUIN_ROOT,
# default ~/.droiduin) with `droiduin setup`. Run it again after pulling to update:
# the installation is replaced in place, and installed apps and their data stay.
set -eu
cd "$(dirname "$0")"

die() { echo "install.sh: $*" >&2; exit 1; }
command -v cargo > /dev/null || die "cargo not found: install Rust (https://rustup.rs)"
command -v javac > /dev/null || die "javac not found: install JDK 21 and put it on PATH"

cargo build --release            # droiduin and its WebView helper
cargo build --release -p hub     # Droiduin Hub
sh framework/build.sh            # Droiduin's Android framework
sh framework/res/build.sh        # Android's system resources (needs aapt2)
sh framework/fonts/build.sh      # bundled fonts
target/release/droiduin setup
