#!/bin/sh
# usage: sh tests/build.sh <cargo build arguments>
# What the test scripts run instead of `cargo build -q`. Inside a gate run it builds nothing:
# tests/gate.sh builds every binary and example the scripts use up front, in one fixed set of
# builds, and sets DROIDUIN_GATE_BUILT. A script's own build would select a different set of
# packages, so cargo would unify features differently and relink target/debug/droiduin (a
# new inode) under the apps other scripts are running from it. Outside the gate it builds.
[ -z "${DROIDUIN_GATE_BUILT:-}" ] || exit 0
cd "$(dirname "$0")/.." && exec cargo build -q "$@"
