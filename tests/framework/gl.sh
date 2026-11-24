#!/bin/sh
# End-to-end test of SurfaceView surfaces and app GLES with the gl test APK: a SurfaceView a
# background thread fills with blue (#1565c0) through lockCanvas, and a GLSurfaceView (GLES 2)
# that clears to green (#2e7d32) and draws a triangle textured from an orange (#ff9800)
# Bitmap uploaded with GLUtils, then reads its center and corner back with glReadPixels.
#
# 1. Headless: the SurfaceView's surface is in memory (its last frame's center is probed
#    through the SurfaceView self-test hook) and EGL runs on a surfaceless/device display,
#    window surfaces being pbuffers; the logged pixels are checked.
# 1a. Headless snapshot (-Ddroiduin.snapshot): both surfaces' last frames (the GL one read back
#    on swap) are composited below the window at their views, through its holes; the PNG is
#    probed.
# 1b. Headless GLES 1.x (-Dgl.es1=1): a GLSurfaceView with the default context version draws
#    through the renderer's GL10 object (clear, a fixed-function triangle from a client vertex
#    array, placed and colored through glOrthof/glTranslatex/glColor4x, glReadPixels) and
#    checks the static GLES10 binding on the same context. Where the driver has no GLES 1.x
#    contexts (Arch's Mesa and libglvnd are built without them), this runs on the desktop
#    OpenGL context that stands in for one; skipped only if that fails too.
# 2. Live, inside a headless cage through tools/wl-inject (420x900, density 1): both surfaces
#    are subsurfaces below the window, which punches holes for them. cage renders with
#    pixman (no dmabuf), so Mesa presents the GL surface through its wl_shm software path;
#    the screenshot is probed at both views. Then Space hides the SurfaceView: its surface is
#    destroyed, and the GLSurfaceView's subsurface and hole move up into its place.
# 2a. Clipping (-Dgl.clip=1), headless snapshot then live in cage: an on-top 600x300
#    SurfaceView in a 200x150 parent, wider than the window too. Only the parent's part of it
#    shows, uncropped and unscaled; scrolling the parent re-crops the static frame, scrolling it
#    out of view hides the surface, and scrolling back shows it again.
# 3. TextureViews (-Dgl.texture=1), headless then live in cage: one an EGL14 thread renders
#    into through its SurfaceTexture (purple, top half yellow: the read back keeps the frame
#    upright), one filled through lockCanvas and drawn with a transform squeezing it into its
#    left half. Their getBitmap pixels and the view tree drawn into a Bitmap are logged and
#    checked, and live, the screenshot. Prints the app's 1080x1920 frame read back timing.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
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

# ---- 1a. headless snapshot: SurfaceView content under the window's holes ----
snap=$root/snapshot.png
DROIDUIN_ROOT="$root/prefix" timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "-J-Ddroiduin.snapshot=$PWD/$snap" "$apk" \
    > "$root/snapshot.log" 2>&1 || fail "snapshot run" "$root/snapshot.log"
[ -f "$snap" ] || fail "no snapshot" "$root/snapshot.log"
# expect-pixel for a PNG: <x> <y> <#rrggbb> triples, each within 4 per channel.
cat > "$root/Probe.java" <<'EOF'
public class Probe {
    public static void main(String[] a) throws Exception {
        java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.File(a[0]));
        int fails = 0;
        for (int i = 1; i + 2 < a.length; i += 3) {
            int x = Integer.parseInt(a[i]), y = Integer.parseInt(a[i + 1]);
            int got = img.getRGB(x, y), want = Integer.parseInt(a[i + 2].substring(1), 16);
            for (int s = 0; s < 24; s += 8) {
                if (Math.abs((got >> s & 0xff) - (want >> s & 0xff)) > 4) {
                    System.err.printf("FAIL: %s (%d,%d) is #%06x, want #%06x%n", a[0], x, y,
                            got & 0xffffff, want);
                    fails++;
                    break;
                }
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }
}
EOF
java "$root/Probe.java" "$snap" 170 120 '#1565c0' 22 22 '#1565c0' 170 340 '#ff9800' \
    24 436 '#2e7d32' 370 120 '#fafafa' 170 230 '#fafafa' ||
    fail "snapshot lacks the SurfaceView content" "$root/snapshot.log"

# ---- 1b. GLES 1.x, headless: the default context version, drawn through the GL10 object ----
es1=$root/es1.log
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dgl.es1=1 "$apk" > "$es1" 2>&1 &
pid=$!
i=0
es1_result="GLES 1 fixed function"
while ! grep -q '^I/Gl: es1 GL10 calls/s' "$es1"; do
    i=$((i + 1))
    if [ $i -gt 300 ] || ! kill -0 $pid 2> /dev/null; then
        kill $pid 2> /dev/null || true
        if grep -q 'createContext failed: EGL_BAD_ALLOC$' "$es1"; then
            es1_result="skip: GLES 1 (the driver has no GLES 1.x or desktop OpenGL contexts)"
            echo "$es1_result"
            break
        fi
        fail "headless GLES 1 run did not draw" "$es1"
    fi
    sleep 0.1
done
kill $pid 2> /dev/null || true
wait $pid 2> /dev/null || true
case $es1_result in
skip:*) ;;
*)
    grep -q '^D/Gl: es1 version true static true lights true ' "$es1" ||
        fail "GLES 1 context" "$es1"
    grep -q '^D/Gl: es1 center #ff9800 corner #2e7d32 error 0x0$' "$es1" ||
        fail "GLES 1 pixels" "$es1"
    if grep -q '^I/droiduin: GLES 1 runs on a desktop OpenGL context$' "$es1"; then
        es1_result="$es1_result on desktop OpenGL"
    fi
    ;;
esac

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
cat "$headless" "$root/snapshot.log" "$es1" >> "$log"

# ---- 2a. a SurfaceView clipped by its parent and the window ----
# Parent (20,20) 200x150 (#9e9e9e); frame blue x<100, orange 100..200, magenta beyond.
clipsnap=$root/clip-snapshot.png
DROIDUIN_ROOT="$root/prefix" timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dgl.clip=1 \
    "-J-Ddroiduin.snapshot=$PWD/$clipsnap" "$apk" > "$root/clip-snapshot.log" 2>&1 ||
    fail "clip snapshot run" "$root/clip-snapshot.log"
java "$root/Probe.java" "$clipsnap" 70 95 '#1565c0' 170 95 '#ff9800' 300 95 '#fafafa' \
    70 250 '#fafafa' || fail "snapshot shows the SurfaceView outside its parent" \
    "$root/clip-snapshot.log"
cat > "$root/steps-clip" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: clip drawn 600x300" 15000
wait 1000
screenshot $root/clip.png
expect-pixel 70 95 #1565c0 4
expect-pixel 170 95 #ff9800 4
expect-pixel 300 95 #fafafa 4
expect-pixel 410 95 #fafafa 4
expect-pixel 70 250 #fafafa 4
key space
wait-log "^D/Gl: clip scrolled 100,0"
wait 1000
screenshot $root/clip-scrolled.png
expect-pixel 70 95 #ff9800 4
expect-pixel 170 95 #e91e63 4
expect-pixel 300 95 #fafafa 4
key space
wait-log "^D/Gl: clip scrolled 100,400"
wait 1000
screenshot $root/clip-hidden.png
expect-pixel 70 95 #9e9e9e 4
expect-pixel 300 95 #fafafa 4
key space
wait-log "^D/Gl: clip scrolled 0,0"
wait 1000
screenshot $root/clip-back.png
expect-pixel 70 95 #1565c0 4
expect-pixel 170 95 #ff9800 4
expect-pixel 300 95 #fafafa 4
key Escape
wait-exit 10000
STEPS
clip=$root/clip.log
target/debug/wl-inject --size 420x900 --log "$clip" --script "$root/steps-clip" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.clip=1 "$apk" || fail "live clipped SurfaceView" "$clip"
cat "$root/clip-snapshot.log" "$clip" >> "$log"

# ---- 3. TextureView ----
texture=$root/texture.log
DROIDUIN_ROOT="$root/prefix" timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dgl.texture=1 "$apk" > "$texture" 2>&1 &
pid=$!
i=0
while ! grep -q '^D/Gl: texture done' "$texture"; do
    i=$((i + 1))
    if [ $i -gt 600 ] || ! kill -0 $pid 2> /dev/null; then
        kill $pid 2> /dev/null || true
        fail "headless TextureView run did not finish" "$texture"
    fi
    sleep 0.1
done
kill $pid 2> /dev/null || true
wait $pid 2> /dev/null || true
check_texture() {
    grep -q '^D/Gl: texture gl swapped 30 frames, error 0x0$' "$1" || fail "texture GL" "$1"
    grep -q '^D/Gl: texture gl bitmap 300x200 top #fdd835 bottom #6a1b9a$' "$1" ||
        fail "texture GL getBitmap" "$1"
    grep -q '^D/Gl: texture canvas bitmap center #00838f$' "$1" ||
        fail "texture canvas getBitmap" "$1"
    grep -q '^D/Gl: texture tree gl #fdd835 #6a1b9a canvas left #00838f right #fafafa$' "$1" ||
        fail "texture views drawn in the tree" "$1"
}
check_texture "$texture"
# Views at (20,20) and (20,240), 300x200; the canvas frame is squeezed into the left half.
cat > "$root/steps-texture" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: texture tree" 15000
wait 500
screenshot $root/texture.png
expect-pixel 170 70 #fdd835 4
expect-pixel 170 170 #6a1b9a 4
expect-pixel 95 340 #00838f 4
expect-pixel 245 340 #fafafa 4
wait-log "^D/Gl: texture done" 30000
key Escape
wait-exit 10000
STEPS
live=$root/texture-live.log
target/debug/wl-inject --size 420x900 --log "$live" --script "$root/steps-texture" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.texture=1 "$apk" || fail "live TextureView" "$live"
grep -q '^D/Gl: texture gl available 300x200$' "$live" || fail "texture listener" "$live"
check_texture "$live"
cat "$texture" "$live" >> "$log"

if grep -q 'NotImplemented\|^Exception in thread' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread' "$log" >&2
    exit 1
fi
renderer=$(sed -n 's/^D\/Gl: gl onSurfaceCreated: //p' "$root/app.log" | head -1)
canvas=$(sed -n 's/^D\/Gl: canvas posted \(.*\)$/\1/p' "$root/app.log" | head -1)
sed -n 's/^I\/Gl: \(texture 1080x1920.*\)$/  debug natives: \1/p' "$texture"
sed -n 's/^I\/Gl: \(es1 GL10 calls.*\)$/  debug natives: \1/p' "$es1"
echo "ok: gl (headless canvas + GL readback; snapshot composites surfaces; $es1_result; live subsurfaces in cage: $renderer; canvas" \
    "$canvas; hide + move; clipped to parent and window; TextureView GL + lockCanvas + transform, headless and live)"
