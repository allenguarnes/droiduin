#!/bin/sh
# End-to-end test of SurfaceView surfaces and app GLES with the gl test APK: a SurfaceView a
# background thread fills with blue (#1565c0) through lockCanvas, and a GLSurfaceView (GLES 2)
# that clears to green (#2e7d32) and draws a triangle textured from an orange (#ff9800)
# Bitmap uploaded with GLUtils, then reads its center and corner back with glReadPixels.
#
# 1. Headless: the SurfaceView's surface is in memory (its last frame's center is probed
#    through the SurfaceView self-test hook) and EGL runs on a surfaceless/device display,
#    window surfaces being pbuffers; the logged pixels are checked.
# 2. Live, inside a headless cage through tools/wl-inject (420x900, density 1): both surfaces
#    are subsurfaces below the window, which punches holes for them. cage renders with
#    pixman (no dmabuf), so Mesa presents the GL surface through its wl_shm software path;
#    the screenshot is probed at both views. Then Space hides the SurfaceView: its surface is
#    destroyed, and the GLSurfaceView's subsurface and hole move up into its place.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/gl/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject
apk=tests/apks/gl/build/gl.apk

root=target/framework-tests/gl
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}

# ---- 1. headless ----
headless=$root/headless.log
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" > "$headless" 2>&1 &
pid=$!
i=0
while ! grep -q '^D/Gl: gl center' "$headless" || ! grep -q '^D/Gl: canvas center' "$headless"
do
    i=$((i + 1))
    if [ $i -gt 300 ] || ! kill -0 $pid 2> /dev/null; then
        kill $pid 2> /dev/null || true
        fail "headless run did not draw" "$headless"
    fi
    sleep 0.1
done
kill $pid 2> /dev/null || true
wait $pid 2> /dev/null || true
grep -q '^D/Gl: canvas surfaceChanged 300x200$' "$headless" || fail "canvas surface size" "$headless"
grep -q '^D/Gl: canvas center #1565c0$' "$headless" || fail "headless canvas pixel" "$headless"
grep -q '^D/Gl: gl texture 1 uploaded, error 0x0$' "$headless" || fail "GLUtils upload" "$headless"
grep -q '^D/Gl: gl center #ff9800 corner #2e7d32 error 0x0$' "$headless" ||
    fail "headless GL pixels" "$headless"

# ---- 2. live in cage ----
# SurfaceView at (20,20) 300x200, GLSurfaceView at (20,240) 300x200; the triangle covers the
# GL view's center, its bottom-left corner is the clear color.
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: canvas center" 15000
wait-log "^D/Gl: gl center" 15000
wait 1000
screenshot $root/live.png
expect-pixel 170 120 #1565c0 4
expect-pixel 22 22 #1565c0 4
expect-pixel 170 340 #ff9800 4
expect-pixel 24 436 #2e7d32 4
expect-pixel 370 120 #fafafa 4
expect-pixel 170 230 #fafafa 4
key space
wait-log "^D/Gl: canvas surfaceDestroyed"
wait-log "^D/Gl: canvas hidden"
wait 1000
screenshot $root/moved.png
expect-pixel 170 120 #ff9800 4
expect-pixel 24 216 #2e7d32 4
expect-pixel 170 340 #fafafa 4
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" || fail "wl-inject failed" "$log"
cat "$headless" >> "$log"

if grep -q 'NotImplemented\|^Exception in thread' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread' "$log" >&2
    exit 1
fi
renderer=$(sed -n 's/^D\/Gl: gl onSurfaceCreated: //p' "$root/app.log" | head -1)
canvas=$(sed -n 's/^D\/Gl: canvas posted \(.*\)$/\1/p' "$root/app.log" | head -1)
echo "ok: gl (headless canvas + GL readback; live subsurfaces in cage: $renderer; canvas" \
    "$canvas; hide + move)"
