#!/bin/sh
# usage: sh tests/build.sh <cargo build arguments>
# What the test scripts run instead of `cargo build -q`. Inside a gate run it builds nothing:
# tests/gate.sh builds every binary and example the scripts use up front, in one fixed set of
# builds, and sets DROIDUIN_GATE_BUILT. A script's own build would select a different set of
# packages, so cargo would unify features differently and relink target/debug/droiduin (a
# new inode) under the apps other scripts are running from it. Outside the gate it builds.
# A build of the droiduin binary (`-p droiduin`, not an example) builds droiduin-system too
# (`-p system`): droiduin starts the broker binary beside its own, else a stale one.
[ -z "${DROIDUIN_GATE_BUILT:-}" ] || exit 0
droiduin= keep=
prev=
for arg; do
    [ "$prev" = -p ] || [ "$prev" = --package ] || prev=
    case "$prev$arg" in
        -pdroiduin | --packagedroiduin | --package=droiduin) droiduin=1 ;;
        # droiduin-system already, or an example build (no binaries).
        -psystem | --packagesystem | --package=system | --example*) keep=1 ;;
    esac
    prev=$arg
done
[ -z "$droiduin" ] || [ -n "$keep" ] || set -- "$@" -p system
cd "$(dirname "$0")/.." && exec cargo build -q "$@"
