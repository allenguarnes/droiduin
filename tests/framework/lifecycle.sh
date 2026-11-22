#!/bin/sh
# End-to-end lifecycle test: builds framework.jar and framework-res.apk (if missing) and the
# lifecycle test APK, runs it with `droiduin run`, and checks the app's log
# lines: Application and Activity lifecycle in order, a Handler.postDelayed
# that calls finish(), then teardown and a clean exit.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/lifecycle/build.sh > /dev/null
cargo build -q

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
D/Lifecycle: onStart
D/Lifecycle: onPostCreate
D/Lifecycle: onResume
D/Lifecycle: onPostResume
D/Lifecycle: postDelayed fired, finishing
D/Lifecycle: finish() returned, isFinishing=true
D/Lifecycle: onPause isFinishing=true
D/Lifecycle: onStop
D/Lifecycle: onDestroy isDestroyed=true'
if [ "$got" != "$want" ]; then
    echo "FAIL: lifecycle log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
[ -d "$root/data/data/com.example.lifecycle/files" ] || {
    echo "FAIL: getFilesDir() was not created under the prefix" >&2
    exit 1
}
echo "ok: lifecycle ($(echo "$got" | wc -l) steps)"
