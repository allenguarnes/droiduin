#!/bin/sh
# Writes THIRD-PARTY-NOTICES for the release packages: the licenses and notices of everything
# they ship that is not Droiduin's own code (the Rust crates linked into the binaries, Skia and
# the libraries in its prebuilt binary, fonts, hyphenation patterns, AOSP code and data, a
# pointer to the bundled Java runtime's legal/ directory). Ship it beside LICENSE and NOTICE.
#   sh packaging/third-party.sh [OUTPUT]     default: target/release-notices/THIRD-PARTY-NOTICES
# Needs cargo (the dependency graph, from Cargo.lock; crate sources in the Cargo registry, as
# after a release build) and python3, and the framework build's fonts and hyphen-data
# (target/framework, or $DROIDUIN_FRAMEWORK_DIR). Deterministic for a given checkout and build.
# Crates with no license file of their own are named on stderr (see third-party/crates/SOURCES).
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(dirname "$here")
out=${1:-$root/target/release-notices/THIRD-PARTY-NOTICES}
mkdir -p "$(dirname "$out")"
exec python3 -I "$here/third-party/notices.py" "$root" \
    "${DROIDUIN_FRAMEWORK_DIR:-$root/target/framework}" "$out"
