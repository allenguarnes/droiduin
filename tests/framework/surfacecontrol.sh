#!/bin/sh
# End-to-end test of SurfaceControl layers with the surfacecontrol test APK, live inside a
# headless cage through tools/wl-inject (420x900, density 1). A SurfaceView at (20,20)
# 300x200 is blue (#1565c0); layer A (red #e53935, lockCanvas on Surface(SurfaceControl)) is
# under the view's SurfaceControl at window (40,40) 100x100; layer B (green #43a047, EGL,
# drawn while offscreen) is reparented under it at window (80,80) 100x100 with a higher z;
# layer C (orange #ff9800) is under the window's root SurfaceControl at (300,400) 80x80, above
# the window. Each Space applies one transaction (see the app's MainActivity):
# 1. A above B, A cropped to its left half (window x 40..90), C moved to (300,500) at half
#    alpha (blended over the window where the compositor has wp_alpha_modifier_v1).
# 2. B hidden; A reparented to the window's root (window (20,20), still cropped) above the
#    window; C opaque.
# 3. A and C reparented to null and released: gone; B released while parented: stays hidden.
# Headless first: the same transactions run (no display), and nothing throws; then the
# SurfaceView lifecycle checks (LifecycleActivity, headless): AOSP's callback contract through
# visibility flips, detach and reattach, a recycling list, stop/start and recreate() with a
# pooled view, each surfaceCreated doing new Surface(getSurfaceControl()); and the exact
# callbacks of each cause that changes a SurfaceView's surface, as AOSP android-15 orders them
# (own visibility, an ancestor's, alpha, size, Activity stop/start, detach/attach, with the
# default lifecycle and SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT). Last, live: a surface above the
# window hidden without being destroyed (ancestor INVISIBLE, alpha 0, size zero, own
# visibility under FOLLOWS_ATTACHMENT) leaves no frame on screen and shows its old one again;
# and a surface below the window whose view has alpha 0 from the start shows once the alpha
# is 1 (the window's hole follows the view's alpha, as Google Maps needs for its map).
#
# Native layers (LayersActivity, jni/layers.c): ASurfaceControl layers filled with
# AHardwareBuffers from the CPU and GL, in every state a transaction sets, checked by pixel and
# by what the callbacks report. Four sessions: under the view's Surface and under its
# SurfaceControl, in the app's process and in one of its own (:gpu); on cage's pixman renderer,
# which takes no dmabufs (buffers go through shared memory), and on its GLES renderer, where
# GL's buffers go as dmabufs if the drivers allow (skipped where cage has no such renderer).
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/surfacecontrol/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject
apk=tests/apks/surfacecontrol/build/surfacecontrol.apk

root=target/framework-tests/surfacecontrol
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}

# ---- headless: the API runs without a display ----
headless=$root/headless.log
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" > "$headless" 2>&1 &
pid=$!
i=0
while ! grep -q '^D/Sc: step 0 applied' "$headless"; do
    i=$((i + 1))
    if [ $i -gt 300 ] || ! kill -0 $pid 2> /dev/null; then
        kill $pid 2> /dev/null || true
        fail "headless run did not apply its layers" "$headless"
    fi
    sleep 0.1
done
kill $pid 2> /dev/null || true
wait $pid 2> /dev/null || true
grep -q '^D/Sc: offscreen control valid true, view control before creation null$' \
    "$headless" || fail "SurfaceControl before the view's surface" "$headless"
grep -q '^D/Sc: layers built: egl true, surfaces true true true$' "$headless" ||
    fail "headless layers" "$headless"

# ---- SurfaceView lifecycle contract (headless) ----
life=$root/lifecycle.log
DROIDUIN_ROOT="$root/prefix" timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" --component .LifecycleActivity \
    > "$life" 2>&1 || true
if grep -q '^E/ScLife: VIOLATION' "$life" ||
    ! grep -q '^D/ScLife: done: .* violations 0$' "$life"; then
    fail "SurfaceView lifecycle contract" "$life"
fi
# One line per case: "NAME|EVENTS" (AOSP's callbacks, and the Activity's lifecycle, in order).
bad=0
while IFS='|' read -r name events; do
    if ! grep -qxF "D/ScLife: case $name: $events" "$life"; then
        echo "FAIL: case $name: want '$events', got:" \
            "$(grep -F "D/ScLife: case $name:" "$life" || echo none)" >&2
        bad=1
    fi
done <<'CASES'
default: own invisible|destroyed
default: own visible|created changed redraw
default: own gone|destroyed
default: own visible again|created changed redraw
default: ancestor invisible|-
default: ancestor visible|-
default: ancestor gone|-
default: ancestor visible from gone|-
default: alpha 0|redraw
default: alpha 1|redraw
default: zero size|-
default: size back|-
default: resize|changed redraw
default: resize back|changed redraw
default: activity stop|onPause destroyed onStop
default: activity start|onRestart onStart onResume created changed redraw
default: detach|destroyed
default: attach|created changed redraw
attachment: own gone|destroyed
attachment: lifecycle set while gone|created changed redraw
attachment: own visible from gone|-
attachment: own invisible|-
attachment: own visible|-
attachment: own gone|-
attachment: own visible again|-
attachment: ancestor invisible|-
attachment: ancestor visible|-
attachment: ancestor gone|-
attachment: ancestor visible from gone|-
attachment: alpha 0|redraw
attachment: alpha 1|redraw
attachment: zero size|-
attachment: size back|-
attachment: resize|changed redraw
attachment: resize back|changed redraw
attachment: activity stop|onPause onStop destroyed
attachment: activity start|onRestart onStart onResume created changed redraw
attachment: detach|destroyed
attachment: attach|created changed redraw
attachment: own invisible before default|-
default: lifecycle set while invisible|destroyed
default: own visible after attachment|created changed redraw
probe removed|destroyed
CASES
[ $bad = 0 ] || fail "SurfaceView callbacks per cause" "$life"

# ---- live in cage ----
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Sc: step 0 applied" 15000
wait 1000
screenshot $root/built.png
expect-pixel 250 180 #1565c0 4
expect-pixel 50 50 #e53935 4
expect-pixel 150 150 #43a047 4
expect-pixel 100 100 #43a047 4
expect-pixel 340 440 #ff9800 4
expect-pixel 400 700 #fafafa 4
expect-pixel 10 10 #fafafa 4
key space
wait-log "^D/Sc: step 1 applied"
wait 1000
screenshot $root/step1.png
expect-pixel 80 100 #e53935 4
expect-pixel 100 100 #43a047 4
expect-pixel 120 60 #1565c0 4
expect-pixel 50 50 #e53935 4
expect-pixel 340 440 #fafafa 4
key space
wait-log "^D/Sc: step 2 applied"
wait 1000
screenshot $root/step2.png
expect-pixel 30 110 #e53935 4
expect-pixel 100 60 #1565c0 4
expect-pixel 150 150 #1565c0 4
expect-pixel 340 540 #ff9800 4
key space
wait-log "^D/Sc: step 3 applied"
wait-log "^D/Sc: released: valid false false false"
wait 1000
screenshot $root/step3.png
expect-pixel 30 110 #1565c0 4
expect-pixel 150 150 #1565c0 4
expect-pixel 340 540 #fafafa 4
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" || fail "wl-inject failed" "$log"

# ---- live: hidden surfaces leave nothing on screen and keep their frame ----
hide=$root/hide.log
{
    echo 'wait-log "^D/ScHide: drawn" 30000'
    echo 'wait 1000'
    echo 'expect-pixel 170 120 #e53935 4'
    echo 'expect-pixel 170 400 #fafafa 4'
    for n in 1 2 3 4 5 6 7 8; do
        echo 'key space'
        echo "wait-log \"^D/ScHide: hide step $n\$\""
        echo 'wait 500'
        echo "screenshot $root/hide$n.png"
        if [ $((n % 2)) = 1 ]; then
            echo 'expect-pixel 170 120 #fafafa 4'
        else
            echo 'expect-pixel 170 120 #e53935 4'
        fi
        # The view below the window: no hole while its alpha is 0, one from step 4 on.
        if [ $n -lt 4 ]; then
            echo 'expect-pixel 170 400 #fafafa 4'
        else
            echo 'expect-pixel 170 400 #1565c0 4'
        fi
    done
    echo 'key Escape'
    echo 'wait-log "^D/ScHide: hide: created 1 destroyed 0$"'
    echo 'wait-exit 30000'
} > "$root/hide-steps"
target/debug/wl-inject --size 420x900 --log "$hide" --script "$root/hide-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" --component .HideActivity || fail "hidden surfaces" "$hide"
cat "$hide" >> "$log"

# Half alpha: blended over the window's #fafafa, or opaque (logged) without the protocol.
alpha="blended"
if grep -q '^I/droiduin: layer alpha shows opaque' "$log"; then
    alpha="opaque (no wp_alpha_modifier_v1)"
    want='#ff9800'
else
    want='#fcc97d'
fi
cat > "$root/Probe.java" <<'EOF'
public class Probe {
    public static void main(String[] a) throws Exception {
        java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.File(a[0]));
        int got = img.getRGB(Integer.parseInt(a[1]), Integer.parseInt(a[2]));
        int want = Integer.parseInt(a[3].substring(1), 16);
        for (int s = 0; s < 24; s += 8) {
            if (Math.abs((got >> s & 0xff) - (want >> s & 0xff)) > 6) {
                System.err.printf("FAIL: (%s,%s) is #%06x, want %s%n", a[1], a[2],
                        got & 0xffffff, a[3]);
                System.exit(1);
            }
        }
    }
}
EOF
java "$root/Probe.java" "$root/step1.png" 340 540 "$want" || fail "half alpha layer" "$log"

# ---- native layers ----
t=$PWD/$root
d=$PWD/target/debug/droiduin
{
    # step <n> <callbacks> <controls>: waits for the step's end (Space starts all but 0).
    step() {
        [ "$1" = 0 ] || echo 'key space'
        echo "wait-log \"^I/ScNative: step $1: commits $2 completes $2 controls $3 wrong 0$\" 60000"
        echo "wait-log \"^D/ScLayers: step $1: 0$\" 20000"
        echo 'wait 300'
        echo "screenshot @-$1.png"
    }
    # four <x> <y> <dx> <dy> <colors>: the centers of a layer's quarters, left to right.
    four() {
        echo "expect-pixel $1 $2 #$5 4"
        echo "expect-pixel $(($1 + $3)) $2 #$6 4"
        echo "expect-pixel $1 $(($2 + $4)) #$7 4"
        echo "expect-pixel $(($1 + $3)) $(($2 + $4)) #$8 4"
    }
    red=e53935 green=43a047 blue=1e88e5 yellow=fdd835
    echo 'wait-log "^I/Window: First frame on screen" 60000'
    step 0 1 3
    four 50 50 40 40 $red $green $blue $yellow
    echo 'expect-pixel 220 120 #8e24aa 4'
    echo 'expect-pixel 186 86 #00ffff 4'
    echo 'expect-pixel 300 200 #000000 4'
    echo 'expect-pixel 340 100 #fafafa 4'
    step 1 1 2
    four 50 50 40 40 $blue $red $yellow $green
    echo 'expect-pixel 130 130 #00897b 4'
    echo 'expect-pixel 220 120 #000000 4'
    step 2 1 2
    echo "expect-pixel 50 50 #$green 4"
    echo "expect-pixel 50 90 #$yellow 4"
    echo 'expect-pixel 90 50 #000000 4'
    echo 'expect-pixel 130 130 #000000 4'
    echo 'expect-pixel 310 145 #000000 4'
    step 3 1 2
    four 140 50 40 40 $blue $blue $red $red
    echo 'expect-pixel 50 50 #000000 4'
    echo 'expect-pixel 290 145 #000000 4'
    echo 'expect-pixel 240 128 #000000 4'
    step 4 1 4
    four 50 50 40 40 $green $yellow $red $blue
    four 130 40 20 20 $yellow $blue $green $red
    four 180 40 20 20 $yellow $green $blue $red
    four 230 40 20 20 $red $blue $green $yellow
    step 5 1 5
    echo 'expect-pixel 80 80 #ff9800 4'
    echo 'expect-pixel 46 46 #00ffff 4'
    echo 'expect-pixel 100 50 #000000 4'
    echo 'expect-pixel 150 60 #000000 4'
    four 190 50 20 20 $yellow $green $blue $red
    echo 'expect-pixel 250 40 #000000 4'
    step 6 60 1
    echo 'expect-pixel 80 80 #d81b60 4'
    echo 'expect-pixel 46 46 #00ffff 4'
    echo 'expect-pixel 280 200 #546e7a 4'
    step 7 1 1
    echo 'expect-pixel 80 80 #546e7a 4'
    echo 'expect-pixel 46 46 #546e7a 4'
    echo 'expect-pixel 190 50 #546e7a 4'
    step 8 1 1
    echo 'expect-pixel 80 80 #d81b60 4'
    echo 'expect-pixel 46 46 #00ffff 4'
    echo "expect-pixel 190 50 #$yellow 4"
    echo 'key Escape'
    echo 'wait-exit 60000'
} > "$t/layers.steps"

# layers <renderer> <activity>: the steps in LayersActivity's subclass, logged to
# $t/<renderer>-<activity>.log. Its own display, broker and bus, as xproc-surface.sh's, and its
# own prefix: an app that runs already is not started again.
layers() {
    name=$1-$2
    case $2 in
        Surface) component=.LayersActivity; tag=s ;;
        RemoteControl) component=.LayersActivity\$RemoteControl; tag=rc ;;
        Control) component=.LayersActivity\$Control; tag=c ;;
        Remote) component=.LayersActivity\$Remote; tag=r ;;
    esac
    # Keep XDG_RUNTIME_DIR short so sandbox Unix sockets stay well under SUN_LEN (108 bytes).
    rt=${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/sc-$$-$tag
    mkdir -m 700 "$rt"
    sed "s|@|$t/$name|" "$t/layers.steps" > "$t/$name.steps"
    ok=0
    env -u WAYLAND_DISPLAY -u DISPLAY -u AT_SPI_BUS_ADDRESS -u XDG_ACTIVATION_TOKEN \
        DROIDUIN_AUDIO=null DROIDUIN_ROOT="$t/prefix-$name" \
        DBUS_SESSION_BUS_ADDRESS="unix:path=$t/no-bus" \
        DBUS_SYSTEM_BUS_ADDRESS="unix:path=$t/no-bus" \
        timeout -k 10 300 target/debug/wl-inject --renderer "$1" --size 420x900 \
        --log "$t/$name.log" --script "$t/$name.steps" -- sh -c '
        WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
            exec "$2" run --framework target/framework -J-Ddroiduin.density=1 \
            com.example.surfacecontrol --component "$3"' \
        sh "$rt" "$d" "$component" >> "$t/$name.out" 2>&1 || ok=1
    rm -rf "$rt"
    return $ok
}

# One at a time: they write the same desktop entry.
for name in pixman-Surface pixman-RemoteControl gles2-Control gles2-Remote; do
    DROIDUIN_ROOT="$t/prefix-$name" "$d" install --framework target/framework "$apk" \
        > "$t/$name.out" 2>&1 || { cat "$t/$name.out" >&2; exit 1; }
done
layers pixman Surface & first=$!
layers pixman RemoteControl & second=$!
wait $first || { cat "$t/pixman-Surface.out" >&2; fail "native layers" "$t/pixman-Surface.log"; }
wait $second || {
    cat "$t/pixman-RemoteControl.out" >&2
    fail "native layers from another process" "$t/pixman-RemoteControl.log"
}
native="shared memory"
layers gles2 Control & first=$!
layers gles2 Remote & second=$!
for name in Control Remote; do
    if [ $name = Control ]; then pid=$first; else pid=$second; fi
    # Without a GLES renderer cage ends before the app starts.
    if ! wait $pid && grep -q '^I/droiduin: process' "$t/gles2-$name.log" 2> /dev/null; then
        cat "$t/gles2-$name.out" >&2
        fail "native layers on GLES ($name)" "$t/gles2-$name.log"
    fi
done
if grep -q '^I/ScNative: step 8' "$t/gles2-Remote.log" 2> /dev/null; then
    native="$native; GLES: $(sed -n 's/^I\/droiduin: layer buffers go as //p' "$t/gles2-Remote.log" | head -n 1)"
fi
# Half transparent orange over black, or opaque without wp_alpha_modifier_v1.
for shot in "$t"/*-2.png; do
    half='#804c00'
    ! grep -q '^I/droiduin: layer alpha shows opaque' "${shot%-2.png}.log" || half='#ff9800'
    java "$root/Probe.java" "$shot" 290 145 "$half" || fail "half alpha native layer" "${shot%-2.png}.log"
done
cat "$headless" "$life" "$t"/pixman-*.log "$t"/gles2-*.log >> "$log"

if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
    exit 1
fi
echo "ok: surfacecontrol (layers under a SurfaceView and the window root: lockCanvas + EGL" \
    "producers, position, z order, crop, visibility, reparent, release; alpha $alpha;" \
    "SurfaceView lifecycle contract and callbacks per cause; hidden surfaces leave no frame;" \
    "native layers in the app's process and another: $native)"
