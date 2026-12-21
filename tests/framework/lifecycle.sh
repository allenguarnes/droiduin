#!/bin/sh
# End-to-end lifecycle test: builds framework.jar and framework-res.apk (if missing) and the
# lifecycle test APK, runs it with `droiduin run`, and checks the app's log
# lines: Application and Activity lifecycle in order, the Activity in ActivityThread's records
# (read by reflection, as libraries do), the window's system bar state (theme
# colors and light bars, setters, insets controller appearance/behavior, legacy system UI
# flags), a layout requested in a frame's animation phase (View.postOnAnimation, a frame
# callback) done in that frame, a Handler.postDelayed that calls finish(), then teardown, posts
# made before the main Looper goes idle still run, posts after it quit are refused with a single
# warning, and a clean exit. Full logs: off by default (no diagnostic line such as
# "I/droiduin: settings"), on with the hub's switch in the settings store (an expiry time).
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
unset DROIDUIN_VERBOSE
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/lifecycle/build.sh > /dev/null
sh tests/build.sh

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/lifecycle
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 \
    tests/apks/lifecycle/build/lifecycle.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Lifecycle: ' || true)
want='D/Lifecycle: Application.onCreate com.example.lifecycle main=true
D/Lifecycle: onCreate android.intent.action.MAIN true com.example.lifecycle/.MainActivity app=LifecycleApp files=files
D/Lifecycle: resources OK theme=true
D/Lifecycle: bars theme status=ff112233 nav=ff445566 divider=ff778899 appearance=8 contrast=false,true
D/Lifecycle: bars set status=80000000 nav=0 divider=1 contrast=true,false legacy=16 appearance=8 behavior=2 controllable=0 sysui=10 same=true
D/Lifecycle: onStart
D/Lifecycle: onPostCreate
D/Lifecycle: onResume
D/Lifecycle: onPostResume
D/Lifecycle: onTopResumedActivityChanged true
D/Lifecycle: same-frame layout postOnAnimation=true,20 frameCallback=true,30
D/Lifecycle: postDelayed fired, finishing
D/Lifecycle: finish() returned, isFinishing=true
D/Lifecycle: onTopResumedActivityChanged false
D/Lifecycle: onPause isFinishing=true front=MainActivity/1
D/Lifecycle: onStop
D/Lifecycle: onDestroy isDestroyed=true
D/Lifecycle: late posts accepted=true,true
D/Lifecycle: late post ran
D/Lifecycle: late post ran
D/Lifecycle: post after quit refused'
if [ "$got" != "$want" ]; then
    echo "FAIL: lifecycle log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
# Posts to the quit main Looper are refused with one warning line, no stack trace.
warnings=$(echo "$log" | grep -c 'dead thread' || true)
traces=$(echo "$log" | grep -c 'IllegalStateException' || true)
if [ "$warnings" != 1 ] || [ "$traces" != 0 ]; then
    echo "FAIL: posts after quit: $warnings warnings (want 1), $traces traces (want 0)" >&2
    echo "$log" >&2
    exit 1
fi
[ -d "$root/data/data/com.example.lifecycle/files" ] || {
    echo "FAIL: getFilesDir() was not created under the prefix" >&2
    exit 1
}
if echo "$log" | grep -q '^I/droiduin: settings '; then
    echo "FAIL: a diagnostic line without full logs" >&2
    exit 1
fi
mkdir -p "$root/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) > "$root/data/system/settings.toml"
DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/lifecycle/build/lifecycle.apk 2>&1 |
    grep -q '^I/droiduin: settings ' || {
    echo "FAIL: no diagnostic line with Full logs on" >&2
    exit 1
}
echo "ok: lifecycle ($(echo "$got" | wc -l) steps; full logs off by default, on by setting)"
