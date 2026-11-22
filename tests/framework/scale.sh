#!/bin/sh
# Integer output scale without fractional scaling: runs the interactive test APK
# in a headless cage whose output is 1280x720 at scale 2 (wl_output.scale and
# wl_surface.preferred_buffer_scale, no wp_fractional_scale_v1 in use), so the
# window is 640x360 logical. The app must lay out at density 2 into a 2x buffer
# from its first frame: the view dump shows 1280x720 px with the 200x56 dp
# Button at 400x112 px, and the screenshot shows the Button at that size. (An
# app inflated at density 1, the scale arriving only after its first frame,
# draws the Button 200 px wide in the centre, missing the probed pixel.) The output scale
# then drops to 1: a density change, so the Activity relaunches and draws at density 1.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject

root=target/framework-tests/scale
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# Button bounds at density 2: about [440,356][840,468]; its background has
# 4 dp insets, so (460, 440) is on the background only at 2x.
cat > "$root/steps" <<'EOF2'
wait-log "^D/ViewRoot: first measure" 30000
move 100 100
wait 300
screenshot target/framework-tests/scale/shot.png
expect-pixel 460 440 #d5d7d6 8
# Back to scale 1 after the first frame: the density change relaunches the Activity, which
# inflates again at density 1 (Button 200x56 at [540,358][740,414]).
scale 1
wait-log "^I/Launcher: Relaunching .* for config changes 0x1000$"
wait 300
screenshot target/framework-tests/scale/scale1.png
expect-pixel 560 370 #d5d7d6 8
expect-pixel 460 440 #edecf3 8
key Escape
wait-exit 10000
EOF2

target/debug/wl-inject --size 1280x720 --scale 2 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.dump_views=1 tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
}

check() {
    grep -q "$2" "$log" || {
        echo "FAIL: $1: no line matches $2; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2
        exit 1
    }
}
check "2x first layout" '^D/ViewRoot: first measure+layout 1280x720 '
# 400 px wide, centred; its y depends on the status text's line height.
check "button at density 2" '^D/ViewRoot:       android.widget.Button app:id/button \[440,[0-9]*\]\[840,[0-9]*\]$'
echo "ok: scale (output scale 2 -> density 2, 1280x720 px buffer for a 640x360 window; scale 1 relaunches at density 1)"
