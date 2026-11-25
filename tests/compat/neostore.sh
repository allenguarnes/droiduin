#!/bin/sh
# Neo Store (com.machiav3lli.fdroid, an F-Droid client) launch, opt-in like the survey. Its
# Application.onCreate calls its own R8-reshaped copy of LSPosed's HiddenApiBypass, whose
# real body writes ART offsets through sun.misc.Unsafe; the translator must stub it. Checks
# that the app draws a first frame that isn't blank and logs no FATAL exception. The app
# may try to sync its repositories over the network; the checks don't depend on it.
#
# The APK isn't redistributable from here: put it at target/user-apks/neostore/base.apk
# (or name it in NEOSTORE_APK); skips when it is absent.
#
# usage: tests/compat/neostore.sh
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
. tests/compat/lib.sh
apk=${NEOSTORE_APK:-target/user-apks/neostore/base.apk}
[ -f "$apk" ] || { echo "skip: $apk absent"; exit 0; }
compat_setup
pkg=com.machiav3lli.fdroid
dir=target/compat/neostore

fail() {
    echo "FAIL: $1" >&2
    tail -n 60 "$dir/run.log" >&2
    exit 1
}

install_app "$apk" "$dir"
[ -f "$DROIDUIN_ROOT/data/app/$pkg/classes.jar" ] || { tail -n 20 "$dir/install.log" >&2; exit 1; }
snap=$PWD/$dir/snapshot.png
timeout -k 5 120 "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 \
    "-J-Ddroiduin.snapshot=$snap" "$pkg" > "$dir/run.log" 2>&1 || true
! grep -q 'FATAL EXCEPTION\|^Exception in thread "main"' "$dir/run.log" \
    || fail "crashed: $(first_failure "$dir/run.log")"
[ -f "$snap" ] || fail "no first frame"
edges=$(java tests/compat/Compat.java blank "$snap")
awk "BEGIN { exit !($edges >= 1) }" || fail "first frame is blank"
echo "ok: neostore (first frame drawn, $edges edge lines)"
