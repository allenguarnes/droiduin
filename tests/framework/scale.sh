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
# Resources.getSystem() reports the window's density both times, and a configuration
# context (another locale) the window's metrics. One made at density 2, and another package's
# context, kept across the relaunch and a resize of the output to 1000 px wide, follow both
# changes (density, width, screen width in dp) and keep their own locale.
# Then window identity and size memory, at scale 1: the toplevel's app_id is the desktop file
# id, its title follows Activity.setTitle (a click retitles it), it has a 200x200 dp minimum,
# and it opens at the size remembered in the app's data directory; cage maximizes it, so the
# next run opens maximized at the same floating size. Cage has neither server-side
# decorations nor xdg-activation: the log says so (and that the launcher's token is unused).
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
sh tests/apks/hello/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/scale
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log
# Another package, whose context the app keeps (interactive.metrics).
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin install --framework target/framework \
    tests/apks/hello/build/hello.apk > /dev/null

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
# A narrower output: the window resizes in place (no relaunch).
resize 1000 720
wait-log "^D/Held: .*/1000/"
key Escape
wait-exit 30000
EOF2

target/debug/wl-inject --size 1280x720 --scale 2 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.dump_views=1 -J-Dinteractive.metrics=1 \
    tests/apks/interactive/build/interactive.apk || {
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
# Resources.getSystem() has the window's density, not the launch default, and follows it; so
# does a configuration context's (another locale), with the window's width too.
check "system density 2" '^D/Density: app=2.0/1280 system=2.0 locale=2.0/1280$'
check "system density 1 after relaunch" '^D/Density: app=1.0/640 system=1.0 locale=1.0/640$'
check "kept contexts follow the window" '^D/Held: locale=1.0/1000/1000/fr package=1.0/1000/1000$'
# 400 px wide, centred; its y depends on the status text's line height.
check "button at density 2" '^D/ViewRoot:         android.widget.Button app:id/button \[440,[0-9]*\]\[840,[0-9]*\]$'

size=$root/prefix/data/data/com.example.interactive/.droiduin_window
echo "500 600 0" > "$size"
cat > "$root/window-steps" <<'EOF2'
wait-log "^I/Window: First frame on screen" 30000
click 640 380
wait-log "^I/droiduin: window 0: title \"Clicked 1\"$"
key Escape
wait-exit 30000
EOF2
wlog=$root/window.log
run_window() {
    target/debug/wl-inject --size 1280x720 --log "$wlog" --script "$root/window-steps" -- \
        env XDG_ACTIVATION_TOKEN=droiduin-test DROIDUIN_ROOT="$root/prefix" \
        target/debug/droiduin run --framework target/framework -J-Dinteractive.title=1 \
        tests/apks/interactive/build/interactive.apk || {
        echo "FAIL: window run failed; app log:" >&2
        grep -v '\[INFO\]' "$wlog" >&2 || true
        exit 1
    }
}
run_window
log=$wlog
check "app_id, title, size, min" '^I/droiduin: window 0: toplevel app_id=droiduin-com.example.interactive title="Droiduin input test" size=500x600 min=200x200 logical$'
check "decorations" '^I/droiduin: window 0: decorations client (none drawn)$'
check "launcher token" '^W/droiduin: no xdg_activation_v1; the launcher.s token is unused$'
check "size saved" '^I/Window: Saved window size 500x600 dp, maximized$'
[ "$(cat "$size")" = "500 600 1" ] || { echo "FAIL: size file: $(cat "$size")" >&2; exit 1; }
run_window
check "size restored" '^I/Window: Restored window size 500x600 dp, maximized$'
check "opened maximized" '^I/droiduin: window 0: toplevel .* size=500x600 min=200x200 logical maximized$'
echo "ok: scale (output scale 2 -> density 2, 1280x720 px buffer for a 640x360 window; scale 1 relaunches at density 1; system, configuration-context and other-package Resources follow the window, kept ones too; window app_id, live title, min size, size memory)"
