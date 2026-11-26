#!/bin/sh
# Frames only when something changes, in a headless cage (tools/wl-inject, density 1):
# 1. A static overlay draws nothing more: the WebView test APK without the CEF component
#    shows its placeholder ("The WebView component is missing"), the overlay apps saw when
#    the component stopped; over 5 s idle the app submits at most a handful of frames (the
#    first ones), not one per refresh.
# 2. An endless animation (the interactive APK's indeterminate ProgressBar, for 3 s) keeps
#    to the output's refresh rate (cage's 60 Hz): frames never run faster than the display
#    refreshes, even where a compositor answers frame callbacks at once (Window.EARLY_SHARE).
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
sh tests/apks/webview/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/idle
rm -rf "$root" && mkdir -p "$root"

# frames LOG: the frames the app's main thread submitted (its exit statistics).
frames() {
    sed -n 's/^I\/Window: \([0-9]*\) frames, main thread.*/\1/p' "$1"
}

# 1. The placeholder, idle.
cat > "$root/static.steps" << EOF
wait-log "^W/WebView: The WebView component is not installed" 30000
wait-log "^I/Window: First frame on screen" 30000
wait 5000
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$root/static.log" --script "$root/static.steps" -- \
    env DROIDUIN_ROOT="$root/static/prefix" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 tests/apks/webview/build/webview.apk \
    2> "$root/static.inject" || {
    echo "FAIL: static: wl-inject failed; app log:" >&2
    cat "$root/static.log" >&2
    exit 1
}
n=$(frames "$root/static.log")
[ -n "$n" ] && [ "$n" -le 6 ] || {
    echo "FAIL: static: ${n:-no} frames for an idle placeholder over 5 s (want at most 6)" >&2
    exit 1
}

# 2. A spinner for 3 s: at most 1.25 x 60 frames a second (and some, so it did animate).
cat > "$root/spin.steps" << EOF
wait-exit 30000
EOF
target/debug/wl-inject --log "$root/spin.log" --script "$root/spin.steps" -- \
    env DROIDUIN_ROOT="$root/spin/prefix" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dinteractive.spin=3000 \
    tests/apks/interactive/build/interactive.apk 2> "$root/spin.inject" || {
    echo "FAIL: spin: wl-inject failed; app log:" >&2
    cat "$root/spin.log" >&2
    exit 1
}
m=$(frames "$root/spin.log")
[ -n "$m" ] && [ "$m" -ge 60 ] && [ "$m" -le 250 ] || {
    echo "FAIL: spin: ${m:-no} frames in 3 s of animation (want 60 to 250 at 60 Hz)" >&2
    exit 1
}
echo "ok: idle (static placeholder: $n frames in 5 s; spinner: $m frames in about 3 s)"
