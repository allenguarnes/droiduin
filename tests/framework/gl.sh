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
# 2b. Alpha in an opaque window (-Dgl.alpha=1), live in cage: CLEAR in a hardware-layer view
#    and DST_OUT in a RenderNode compositing layer without paint erase only their own drawing
#    (the parent shows); CLEAR without a layer and an empty SurfaceView's hole show black, as
#    on Android. Kept layers: a layered panel slides and fades for 30 frames with no layer
#    rendered again (the app logs droiduin's layer counters), then a child of it and a child
#    of a nested layer change color and show; a layer paint's color filter shows. When weston is installed, on its headless desktop (pixman, a screenshot through
#    weston-screenshooter): those black parts are the window's backdrop, not the desktop.
# 2c. Stale layers (-Dgl.stale=1), live in cage: kept layers draw again when anything inside
#    them changed. A RecyclerView-like list in a hardware-layer panel scrolls with recycling,
#    fades out, is rebound in place while invisible (scrap cells detached, rebound, attached
#    again at the same bounds, in a requested layout) and fades back in; the same list rebound
#    while its layer is kept; a child changed below a group that redraws itself instead of
#    passing onDescendantInvalidated up; a child changed before the app draws its layered
#    parent into a Bitmap. Then with -Ddroiduin.no_layer_cache=1
#    no layer is kept.
# 2d. Hidden window, live in cage with the GL view rendering continuously (-Dgl.continuous=1):
#    cage's output turned off hides the window, so the Activity stops and, as on Android, both
#    surfaces are destroyed before onStop (the GL thread lets go of its EGL surface and draws
#    nothing until shown again); shown, the Activity restarts and both surfaces are created
#    again: the canvas thread fills its new surface and the GL view draws on, as the
#    screenshot shows.
# 3. TextureViews (-Dgl.texture=1), headless then live in cage: one an EGL14 thread renders
#    into through its SurfaceTexture (purple, top half yellow: the read back keeps the frame
#    upright), one filled through lockCanvas and drawn with a transform squeezing it into its
#    left half. Their getBitmap pixels and the view tree drawn into a Bitmap are logged and
#    checked, and live, the screenshot. Prints the app's 1080x1920 frame read back timing.
#    Headless, a GL frame rendered into an RGBA_8888 ImageReader's Surface (camera effects
#    read frames back this way) comes out as an upright RGBA Image.
# 4. A HARDWARE bitmap (-Dgl.hardware=1) on a GPU cage (--renderer gles2; skipped without a
#    render node or when cage can't start): decoded as HARDWARE, its pixels move to the GPU
#    renderer's texture (the native statistics count it under gpu bitmaps), it draws there, and
#    copy() reads it back.
# 4a. The same on a GPU cage whose Vulkan loader finds no device (VK_LOADER_VENDOR_ID_FILTER):
#    Vulkan is refused without crashing and GL draws.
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
sh tests/build.sh -p droiduin -p wl-inject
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
# The snapshot waits for both surfaces' first frames (their threads draw whenever the machine
# lets them); snapshot_max_ms keeps a loaded machine from cutting that wait short.
snap=$root/snapshot.png
DROIDUIN_ROOT="$root/prefix" timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Ddroiduin.snapshot_max_ms=30000 \
    "-J-Ddroiduin.snapshot=$PWD/$snap" "$apk" \
    > "$root/snapshot.log" 2>&1 || fail "snapshot run" "$root/snapshot.log"
[ -f "$snap" ] || fail "no snapshot" "$root/snapshot.log"
# expect-pixel for a PNG: <x> <y> <#rrggbb> triples, each within 4 per channel. With
# @#rrggbb first, coordinates are relative to the first pixel of that color (row by row).
cat > "$root/Probe.java" <<'EOF'
public class Probe {
    static boolean near(int got, int want) {
        for (int s = 0; s < 24; s += 8) {
            if (Math.abs((got >> s & 0xff) - (want >> s & 0xff)) > 4) {
                return false;
            }
        }
        return true;
    }

    public static void main(String[] a) throws Exception {
        java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.File(a[0]));
        int fails = 0, ox = 0, oy = 0, first = 1;
        if (a.length > 1 && a[1].startsWith("@")) {
            int origin = Integer.parseInt(a[1].substring(2), 16);
            first = 2;
            find:
            for (oy = 0; oy < img.getHeight(); oy++) {
                for (ox = 0; ox < img.getWidth(); ox++) {
                    if (near(img.getRGB(ox, oy), origin)) {
                        break find;
                    }
                }
            }
            if (oy == img.getHeight()) {
                System.err.printf("FAIL: %s has no %s pixel%n", a[0], a[1].substring(1));
                System.exit(1);
            }
        }
        for (int i = first; i + 2 < a.length; i += 3) {
            int x = ox + Integer.parseInt(a[i]), y = oy + Integer.parseInt(a[i + 1]);
            int got = img.getRGB(x, y), want = Integer.parseInt(a[i + 2].substring(1), 16);
            if (!near(got, want)) {
                System.err.printf("FAIL: %s (%d,%d) is #%06x, want #%06x%n", a[0], x, y,
                        got & 0xffffff, want);
                fails++;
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
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" || fail "wl-inject failed" "$log"
cat "$headless" "$root/snapshot.log" "$es1" >> "$log"

# ---- 2d. a hidden window destroys its surfaces, shown again it gets new ones ----
hidden=$root/hidden.log
cat > "$root/steps-hidden" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: canvas center" 15000
wait-log "^D/Gl: gl center" 15000
wait 500
output off
wait-log "^D/Gl: onStop$" 5000
wait 2000
output on
wait-log "^D/Gl: onRestart$" 5000
wait-log "^D/Gl: gl center again" 10000
wait-log "^D/Gl: canvas surfaceCreated true #2" 10000
wait 1000
screenshot $root/shown.png
expect-pixel 170 120 #1565c0 4
expect-pixel 170 340 #ff9800 4
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$hidden" --script "$root/steps-hidden" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.continuous=1 "$apk" || fail "hidden window" "$hidden"
# In order: both surfaces destroyed, onStop, onRestart, both created again; the GL view drew
# nothing in between (the same frame count at its destroy and create) and draws orange again.
pat='canvas surfaceDestroyed\|gl surfaceDestroyed #1\|onStop\|onRestart\|canvas surfaceCreated true #2\|gl surfaceCreated #2'
seq=$(sed -n "s/^D\/Gl: \($pat\).*/\1/p" "$hidden" | tr '\n' ,)
case $seq in
"canvas surfaceDestroyed,gl surfaceDestroyed #1,onStop,onRestart,"*) ;;
*) fail "hidden window: want both surfaces destroyed before onStop, got $seq" "$hidden" ;;
esac
case $seq in
*"canvas surfaceCreated true #2"*) ;;
*) fail "hidden window: the canvas surface isn't created again: $seq" "$hidden" ;;
esac
case $seq in
*"gl surfaceCreated #2"*) ;;
*) fail "hidden window: the GL surface isn't created again: $seq" "$hidden" ;;
esac
gone=$(sed -n 's/^D\/Gl: gl surfaceDestroyed #1, gl frames \([0-9]*\)$/\1/p' "$hidden")
back=$(sed -n 's/^D\/Gl: gl surfaceCreated #2, gl frames \([0-9]*\)$/\1/p' "$hidden")
# GLSurfaceView's own surfaceCreated restarts its GL thread before the app's callback logs,
# so one new frame may land in between; drawing while hidden (seconds at 60 Hz) adds dozens.
[ -n "$gone" ] && [ -n "$back" ] && [ $((back - gone)) -ge 0 ] && [ $((back - gone)) -le 1 ] ||
    fail "hidden window: the GL view drew without a surface (frames $gone, then $back)" "$hidden"
grep -q '^D/Gl: gl center again #ff9800' "$hidden" ||
    fail "hidden window: the GL view doesn't draw its triangle again" "$hidden"
cat "$hidden" >> "$log"

# ---- 2a. a SurfaceView clipped by its parent and the window ----
# Parent (20,20) 200x150 (#9e9e9e); frame blue x<100, orange 100..200, magenta beyond.
clipsnap=$root/clip-snapshot.png
DROIDUIN_ROOT="$root/prefix" timeout 60 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dgl.clip=1 \
    -J-Ddroiduin.snapshot_max_ms=30000 \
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
wait-exit 30000
STEPS
clip=$root/clip.log
target/debug/wl-inject --size 420x900 --log "$clip" --script "$root/steps-clip" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.clip=1 "$apk" || fail "live clipped SurfaceView" "$clip"
cat "$root/clip-snapshot.log" "$clip" >> "$log"

# ---- 2b. alpha left in an opaque window ----
# Panels at (20,20), (140,20), (260,20), (140,140), (260,140) on teal; their middles are
# probed. Cage composites over black, so it shows the layers (teal) but not the backdrop.
cat > "$root/steps-alpha" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: alpha drawn" 15000
wait 500
screenshot $root/alpha.png
expect-pixel 70 70 #00897b 4
expect-pixel 30 30 #e53935 4
expect-pixel 190 70 #000000 4
expect-pixel 310 70 #00897b 4
expect-pixel 190 190 #000000 4
expect-pixel 310 190 #00897b 4
wait-log "^D/Gl: layer moved rendered=0 reused=[1-9]" 15000
wait-log "^D/Gl: layer changed" 5000
wait 300
screenshot $root/alpha-layers.png
expect-pixel 70 310 #1e88e5 4
expect-pixel 25 265 #ffffff 4
expect-pixel 190 310 #ffff00 4
expect-pixel 145 265 #ffff00 4
expect-pixel 310 310 #43a047 4
expect-pixel 265 265 #3949ab 4
key Escape
wait-exit 30000
STEPS
alpha=$root/alpha.log
target/debug/wl-inject --size 420x900 --log "$alpha" --script "$root/steps-alpha" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.alpha=1 "$apk" || fail "live alpha in an opaque window" "$alpha"
# Weston's desktop shows behind its windows: the erased middle and the empty SurfaceView's
# hole must be the backdrop's black, not the desktop.
backdrop=skipped
if command -v weston > /dev/null && command -v weston-screenshooter > /dev/null; then
    rm -rf "$root/weston" && mkdir -p "$root/weston"
    cat > "$root/weston/run.sh" <<RUN
#!/bin/sh
env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.alpha=1 "$apk" > "$root/weston/app.log" 2>&1 &
app=\$!
i=0
until grep -q '^D/Gl: alpha drawn' "$root/weston/app.log" || [ \$i -gt 300 ]; do
    sleep 0.1
    i=\$((i + 1))
done
sleep 1
(cd "$root/weston" && weston-screenshooter)
kill \$app
wait \$app
RUN
    timeout 120 env -u WAYLAND_DISPLAY -u DISPLAY -u DBUS_SESSION_BUS_ADDRESS weston -B headless \
        --renderer=pixman --no-config --debug -S "droiduin-test-gl-$$" --width=800 \
        --height=1000 -- env WAYLAND_DISPLAY="droiduin-test-gl-$$" DROIDUIN_CAPTION=off \
        sh "$root/weston/run.sh" > "$root/weston/weston.log" 2>&1 ||
        fail "weston alpha run" "$root/weston/app.log"
    shot=$(ls "$root"/weston/*.png 2> /dev/null | head -1)
    [ -n "$shot" ] || fail "no weston screenshot" "$root/weston/weston.log"
    java "$root/Probe.java" "$shot" '@#00897b' 70 70 '#00897b' 190 70 '#000000' \
        190 190 '#000000' 310 190 '#00897b' || fail "the desktop shows through" \
        "$root/weston/app.log"
    backdrop=weston
fi
cat "$alpha" >> "$log"

# ---- 2c. stale layers ----
# Lists at (20,20) and (20,100), 60 px cells; panels C (20,180) and D (140,180) with a 40x40
# child at (10,10). After the scroll, list A's cells start 30 px left of the panel.
cat > "$root/steps-stale" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: stale ready rendered=[0-9]* reused=[1-9]" 15000
wait 300
screenshot $root/stale.png
expect-pixel 50 50 #e53935 4
expect-pixel 350 50 #6d4c41 4
expect-pixel 50 130 #e53935 4
expect-pixel 50 210 #e53935 4
expect-pixel 170 210 #e53935 4
key space
wait-log "^D/Gl: stale scrolled first=1" 10000
wait-log "^D/Gl: stale done" 10000
wait 300
screenshot $root/stale-done.png
expect-pixel 80 50 #6d4c41 4
expect-pixel 140 50 #3949ab 4
expect-pixel 320 50 #1e88e5 4
expect-pixel 365 50 #43a047 4
expect-pixel 50 130 #fdd835 4
expect-pixel 110 130 #8e24aa 4
expect-pixel 350 130 #e53935 4
expect-pixel 50 210 #1e88e5 4
expect-pixel 170 210 #1e88e5 4
key Escape
wait-exit 30000
STEPS
stale=$root/stale.log
target/debug/wl-inject --size 420x900 --log "$stale" --script "$root/steps-stale" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.stale=1 "$apk" || fail "stale layers" "$stale"
# Layer caching off: the same frames keep no layer.
cat > "$root/steps-nocache" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Gl: stale ready rendered=[1-9][0-9]* reused=0\$" 15000
key Escape
wait-exit 30000
STEPS
nocache=$root/no-layer-cache.log
target/debug/wl-inject --size 420x900 --log "$nocache" --script "$root/steps-nocache" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Ddroiduin.no_layer_cache=1 -J-Dgl.stale=1 "$apk" ||
    fail "droiduin.no_layer_cache kept layers" "$nocache"
cat "$stale" "$nocache" >> "$log"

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
grep -q '^D/Gl: texture reader 64x48 pixel stride 4 row stride 256 top #fdd835ff bottom #6a1b9aff$' \
    "$texture" || fail "GL frame through an ImageReader" "$texture"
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
wait-exit 30000
STEPS
live=$root/texture-live.log
target/debug/wl-inject --size 420x900 --log "$live" --script "$root/steps-texture" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dgl.texture=1 "$apk" || fail "live TextureView" "$live"
grep -q '^D/Gl: texture gl available 300x200$' "$live" || fail "texture listener" "$live"
check_texture "$live"
cat "$texture" "$live" >> "$log"

# ---- 4. a HARDWARE bitmap on the GPU ----
hardware_result="HARDWARE bitmap skipped (no render node)"
if ls /dev/dri/renderD* > /dev/null 2>&1; then
    cat > "$root/steps-hardware" <<STEPS
wait-log "^D/Gl: hardware " 60000
screenshot $root/hardware.png
expect-pixel 100 450 #e91e63 4
expect-pixel 320 450 #3f51b5 4
key Escape
wait-exit 30000
STEPS
    live=$root/hardware.log
    if target/debug/wl-inject --renderer gles2 --size 420x900 --log "$live" \
        --script "$root/steps-hardware" -- env DROIDUIN_ROOT="$root/prefix" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Ddroiduin.native_stats=1 -J-Dgl.hardware=1 "$apk"; then
        grep -q '^I/droiduin: renderer \(Vulkan\|Gl\) ' "$live" || fail "GPU cage: no GPU renderer" "$live"
        grep -q '^D/Gl: hardware HARDWARE copy #e91e63 #3f51b5$' "$live" ||
            fail "HARDWARE bitmap copy read back" "$live"
        # 1000x1000 N32: 4 MB in a texture, none on the CPU.
        grep -q 'gpu bitmaps 4M' "$live" || fail "HARDWARE bitmap not on the GPU" "$live"
        hardware_result="HARDWARE bitmap on $(grep -o '^I/droiduin: renderer [A-Za-z]*' "$live" | tail -n 1 | cut -d' ' -f3)"
        cat "$live" >> "$log"
    elif ! grep -q '^D/Gl: ' "$live"; then
        hardware_result="HARDWARE bitmap skipped (cage did not start)"
    else
        fail "live HARDWARE bitmap" "$live"
    fi
    # ---- 4a. Vulkan loader present but no GPU that presents: falls back to GL ----
    # The vendor filter (loader 1.4.3xx and later) hides every device from a created instance,
    # as a VM's CPU-only lavapipe does; the instance's teardown once crashed with the loader
    # already unloaded. Older loaders ignore the filter and pick the GPU: skipped then.
    live=$root/novk.log
    if [ "${hardware_result#HARDWARE bitmap on}" = "$hardware_result" ]; then
        novk_result="no-Vulkan fallback skipped (no GPU cage)"
    elif ! target/debug/wl-inject --renderer gles2 --size 420x900 --log "$live" \
        --script "$root/steps-hardware" -- env DROIDUIN_ROOT="$root/prefix" \
        VK_LOADER_VENDOR_ID_FILTER=0xffff target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 -J-Dgl.hardware=1 "$apk"; then
        fail "no-Vulkan fallback" "$live"
    elif grep -q '^I/droiduin: renderer Vulkan on ' "$live"; then
        novk_result="no-Vulkan fallback skipped (loader ignores VK_LOADER_VENDOR_ID_FILTER)"
    else
        grep -q '^W/droiduin: renderer Vulkan unavailable: no GPU can present to Wayland$' "$live" ||
            fail "no-Vulkan run: Vulkan not refused" "$live"
        grep -q '^I/droiduin: renderer Gl on ' "$live" || fail "no-Vulkan run: no GL fallback" "$live"
        novk_result="no presentable Vulkan GPU falls back to GL"
        cat "$live" >> "$log"
    fi
else
    novk_result="no-Vulkan fallback skipped (no render node)"
fi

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
    "$canvas; hide + move; hidden window destroys and recreates surfaces; clipped to parent and window; stale layers redrawn; TextureView GL + lockCanvas + transform, headless and live; layers keep erases, opaque" \
    "window over black: $backdrop; $hardware_result; $novk_result)"
