#!/bin/sh
# The starting window, live in a headless cage (tools/wl-inject, 420x900, density 1): the test
# app's activity sleeps four seconds (room for a loaded machine) in onCreate, and screenshots during the sleep show the theme's
# starting window, never what is behind the window; after its first frame, the app's content.
#
# 1. starting.apk, Droiduin's title bar on: the windowBackground color (#3366cc) fills the
#    content area and the bar takes it; then the content (#00aa55).
# 2. splash.apk, no title bar: the Android 12 splash screen's background (#ffcc00) with its
#    icon (a red disc, #cc0033) centered; then the content.
# 3. layers.apk, title bar on: a launch screen layer-list window background, its color
#    (#6633cc, which the bar takes) with the icon centered in the content area; then the
#    content.
# 4. splash.apk again on a GPU cage (--renderer gles2; skipped without a render node or when
#    cage can't start): raster shows the starting window while the GPU renderer loads, then
#    the GPU renderer takes over and draws the app's frames.
set -eu
cd "$(dirname "$0")/../.."
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/starting/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/starting
rm -rf "$root"
mkdir -p "$root"

# run NAME CAPTION: runs build/NAME.apk with DROIDUIN_CAPTION=CAPTION and $root/NAME.steps.
run() {
    log=$root/$1.log
    target/debug/wl-inject --size 420x900 --log "$log" --script "$root/$1.steps" -- \
        env DROIDUIN_CAPTION="$2" DROIDUIN_ROOT="$root/$1/prefix" target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 \
        "tests/apks/starting/build/$1.apk" || {
        echo "FAIL: $1: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    }
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log"; then
        echo "FAIL: $1: framework gaps, uncaught exceptions or panics:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log" >&2
        exit 1
    fi
}

# 1. The window background, under the title bar (40 px) in its color.
cat > "$root/starting.steps" << STEPS
wait-log "^D/Starting: onCreate sleeping" 30000
wait 300
screenshot $root/starting-during.png
expect-pixel 200 4 #3366cc 4
expect-pixel 10 60 #3366cc 4
expect-pixel 210 480 #3366cc 4
expect-pixel 410 890 #3366cc 4
wait-log "First frame on screen" 10000
wait 300
screenshot $root/starting-after.png
expect-pixel 210 480 #00aa55 4
key Escape
wait-exit 30000
STEPS
run starting always

# 2. The splash screen: background and icon, no title bar.
cat > "$root/splash.steps" << STEPS
wait-log "^D/Starting: onCreate sleeping" 30000
wait 300
screenshot $root/splash-during.png
expect-pixel 10 10 #ffcc00 4
expect-pixel 410 890 #ffcc00 4
expect-pixel 210 450 #cc0033 8
expect-pixel 210 330 #ffcc00 4
wait-log "First frame on screen" 10000
wait 300
screenshot $root/splash-after.png
expect-pixel 210 450 #00aa55 4
key Escape
wait-exit 30000
STEPS
run splash off

# 3. A launch screen drawable: its bottom layer's color, and the icon in the content's middle.
cat > "$root/layers.steps" << STEPS
wait-log "^D/Starting: onCreate sleeping" 30000
wait 300
screenshot $root/layers-during.png
expect-pixel 200 4 #6633cc 4
expect-pixel 10 60 #6633cc 4
expect-pixel 210 470 #cc0033 8
expect-pixel 210 420 #6633cc 4
wait-log "First frame on screen" 10000
wait 300
screenshot $root/layers-after.png
expect-pixel 210 470 #00aa55 4
key Escape
wait-exit 30000
STEPS
run layers always

# 4. The splash screen on a GPU cage, then the app's frames from the GPU renderer.
if ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    echo "skip: starting window on a GPU cage (no render node)"
else
    sed "s/splash-/gpu-/" "$root/splash.steps" > "$root/gpu.steps"
    log=$root/gpu.log
    if target/debug/wl-inject --renderer gles2 --size 420x900 --log "$log" \
        --script "$root/gpu.steps" -- env DROIDUIN_CAPTION=off DROIDUIN_ROOT="$root/gpu/prefix" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        tests/apks/starting/build/splash.apk; then
        grep -q '^I/droiduin: renderer \(Vulkan\|Gl\) ' "$log" || {
            echo "FAIL: GPU cage: no GPU renderer took over:" >&2
            grep '^I/droiduin: renderer' "$log" >&2
            exit 1
        }
        echo "ok: starting window on a GPU cage, then $(grep -o '^I/droiduin: renderer [A-Za-z]*' "$log" | tail -n 1 | cut -d' ' -f3)"
    elif ! grep -q '^D/Starting' "$log"; then
        # The app never started: cage (or its GPU renderer) did not come up.
        echo "skip: starting window on a GPU cage (cage did not start; see $log)"
    else
        echo "FAIL: GPU cage: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    fi
fi

echo "ok: starting (window background under the title bar, splash screen background and icon, launch screen drawable, then the app's first frame)"
