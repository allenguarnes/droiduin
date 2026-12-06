#!/bin/sh
# Pointer capture (View.requestPointerCapture) over real Wayland input, in a headless KWin
# (cage has no pointer constraints): the interactive APK's CaptureActivity, driven by
# tools/wl-inject's kwin-input (KWin's fake input moves the pointer by relative deltas, which
# KWin sends on as relative pointer motion). First, uncaptured, a lone drag motion reaches the
# app within 300 ms though this KWin answers no frame callback. Checks that a request is granted (the view and
# the Activity hear it), relative motion arrives as captured MOVEs from SOURCE_MOUSE_RELATIVE
# with the deltas as X/Y and AXIS_RELATIVE_X/Y, buttons as DOWN/BUTTON_PRESS/BUTTON_RELEASE/UP
# and the wheel as SCROLL; Escape alone reaches the app and keeps capture; Ctrl+Shift+Esc
# releases it without reaching the app; capture ends with window focus and is not granted
# again until asked; and the app's own release ends it. A NativeActivity (the ndk sample,
# when clang is installed) gets captured events in its AInputQueue with AXIS_RELATIVE_X/Y. Then, in cage (tools/wl-inject),
# which lacks pointer constraints: the request is refused, and an uncaptured click is DOWN,
# BUTTON_PRESS, BUTTON_RELEASE, UP.
# Skipped when kwin_wayland is not installed.
#
# Isolation: as tests/framework/parent-windows.sh (KWin's own runtime dir, private bus, HOME
# and XDG dirs under target/, no system bus).
set -eu
cd "$(dirname "$0")/../.."
if ! command -v kwin_wayland > /dev/null || ! command -v qdbus6 > /dev/null; then
    echo "ok: pointer-capture (skipped: no kwin_wayland or qdbus6)"
    exit 0
fi
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_CAPTION=off DROIDUIN_VERBOSE=1
# KWin's virtual output takes shm buffers.
export DROIDUIN_RENDERER=raster
unset DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

t=$PWD/target/framework-tests/pointer-capture
rm -rf "$t"
mkdir -p "$t/kwin/home" "$t/kwin/config" "$t/kwin/data" "$t/kwin/cache" "$t/kwin/state"
export XDG_DATA_HOME="$t/xdg-data" DROIDUIN_ROOT="$t/prefix"
rt=/run/user/$(id -u)/droiduin-pc.$$
mkdir -m 700 "$rt"
bus_out=$(dbus-daemon --config-file=tests/hub/bus.conf --print-address=1 --print-pid=1 --fork)
bus=$(echo "$bus_out" | sed -n 1p)
buspid=$(echo "$bus_out" | sed -n 2p)
kpid=""
ipid=""
apid=""
cleanup() {
    exec 3>&- 2> /dev/null || true
    for p in $apid $ipid $kpid; do kill "$p" 2> /dev/null || true; done
    for p in $apid $ipid $kpid; do wait "$p" 2> /dev/null || true; done
    kill "$buspid" 2> /dev/null || true
    rm -rf "$rt"
}
trap cleanup EXIT
env -i PATH="$PATH" HOME="$t/kwin/home" XDG_CONFIG_HOME="$t/kwin/config" \
    XDG_DATA_HOME="$t/kwin/data" XDG_CACHE_HOME="$t/kwin/cache" XDG_STATE_HOME="$t/kwin/state" \
    XDG_RUNTIME_DIR="$rt" DBUS_SESSION_BUS_ADDRESS="$bus" \
    DBUS_SYSTEM_BUS_ADDRESS=unix:path=/nonexistent KWIN_COMPOSE=Q \
    KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 \
    timeout 600 kwin_wayland --virtual --no-lockscreen --no-global-shortcuts --socket wl \
    --width 1280 --height 900 > "$t/kwin.log" 2>&1 &
kpid=$!
for _ in $(seq 100); do [ -S "$rt/wl" ] && break; sleep 0.1; done
[ -S "$rt/wl" ] || { echo "FAIL: KWin did not start:" >&2; cat "$t/kwin.log" >&2; exit 1; }

fail() { # fail <what> <log>
    echo "FAIL: $1" >&2
    [ -z "${2:-}" ] || tail -40 "$2" >&2
    exit 1
}
# wait_for <log> <regex>: up to 60 s.
wait_for() {
    for _ in $(seq 600); do grep -q "$2" "$1" 2> /dev/null && return 0; sleep 0.1; done
    fail "waiting for $2" "$1"
}
count() { grep -c "$1" "$log" || true; }
# wait_count <regex> <n>: until the app's log has <n> lines matching, up to 10 s.
wait_count() {
    for _ in $(seq 100); do [ "$(count "$1")" = "$2" ] && return 0; sleep 0.1; done
    fail "waiting for $2 lines of $1 (got $(count "$1"))" "$log"
}
# The input device first, so the app's seat has a pointer and a keyboard from the start.
mkfifo "$t/input"
target/debug/kwin-input "$rt/wl" < "$t/input" > "$t/input.log" 2>&1 &
ipid=$!
exec 3> "$t/input"
wait_for "$t/input.log" '^ready$'
send() { printf '%s\n' "$@" >&3; }
# key <evdev code>: a press and release.
key() { send "key $1 1" "key $1 0" "wait 50"; }
KEY_ESC=1 KEY_R=19 KEY_H=35 KEY_C=46 KEY_LEFTCTRL=29 KEY_LEFTSHIFT=42 BTN_LEFT=272

# kwin <name> <script>: runs a KWin script on the app's window (`w`).
kwin() {
    printf 'for (const w of workspace.windowList()) if (w.normalWindow) { %s }\n' "$2" \
        > "$t/$1.js"
    qdbus6 --bus "$bus" org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript \
        "$t/$1.js" "$1" > /dev/null
    qdbus6 --bus "$bus" org.kde.KWin /Scripting org.kde.kwin.Scripting.start > /dev/null
}

d=target/debug/droiduin
log=$t/app.log
$d install --framework target/framework tests/apks/interactive/build/interactive.apk \
    > /dev/null 2>&1
XDG_RUNTIME_DIR="$rt" WAYLAND_DISPLAY=wl DBUS_SESSION_BUS_ADDRESS="$bus" \
    timeout 300 $d run --framework target/framework -J-Ddroiduin.density=1 \
    com.example.interactive --component com.example.interactive.CaptureActivity \
    > "$log" 2>&1 &
apid=$!
wait_for "$log" '^D/Capture: focus true'
# KWin centers the window on the 1280x900 output: the pointer goes onto it.
send "abs 640 450" "wait 200"

# ---- a lone drag motion is dispatched at the next frame ----
# Motion is batched for the next frame, and this KWin answers no frame callback: the frame
# must come anyway, as a vsync always does, without a later event flushing the batch.
send "button $BTN_LEFT 1"
wait_for "$log" '^D/Capture: pointer ACTION_DOWN src=0x2002 '
send "rel 9 0"
start=$(date +%s%N)
for _ in $(seq 300); do grep -q '^D/Capture: drag ' "$log" && break; sleep 0.01; done
ms=$((($(date +%s%N) - start) / 1000000))
grep -q '^D/Capture: drag ' "$log" || fail "a lone drag motion was held back (${ms} ms)" "$log"
[ "$ms" -le 300 ] || fail "a lone drag motion took $ms ms" "$log"
send "button $BTN_LEFT 0"
wait_for "$log" '^D/Capture: pointer ACTION_UP src=0x2002 '

# ---- granted ----
key $KEY_C
wait_for "$log" '^D/Capture: view capture true'
wait_for "$log" '^D/Capture: activity capture true'
key $KEY_H
wait_for "$log" '^D/Capture: has true'
send "rel 10 -5"
wait_for "$log" '^D/Capture: ACTION_MOVE src=0x20004 x=10.0 y=-5.0 rx=10.0 ry=-5.0 buttons=0 ab=0 v=0.0 tool=3$'
send "button $BTN_LEFT 1" "rel 3 4" "button $BTN_LEFT 0"
wait_for "$log" '^D/Capture: ACTION_DOWN src=0x20004 x=0.0 y=0.0 rx=0.0 ry=0.0 buttons=1 ab=0 '
wait_for "$log" '^D/Capture: ACTION_BUTTON_PRESS src=0x20004 .* buttons=1 ab=1 '
wait_for "$log" '^D/Capture: ACTION_MOVE src=0x20004 x=3.0 y=4.0 rx=3.0 ry=4.0 buttons=1 ab=0 '
wait_for "$log" '^D/Capture: ACTION_BUTTON_RELEASE src=0x20004 .* buttons=0 ab=1 '
wait_for "$log" '^D/Capture: ACTION_UP src=0x20004 .* buttons=0 ab=0 '
send "axis 0 15"
wait_for "$log" '^D/Capture: ACTION_SCROLL src=0x20004 .* v=-'
# Escape alone is the app's, and capture holds.
key $KEY_ESC
wait_for "$log" '^D/Capture: key 111$'
key $KEY_H
wait_count '^D/Capture: has true' 2

# ---- the release shortcut ----
send "key $KEY_LEFTCTRL 1" "key $KEY_LEFTSHIFT 1" "key $KEY_ESC 1" "key $KEY_ESC 0" \
    "key $KEY_LEFTSHIFT 0" "key $KEY_LEFTCTRL 0"
wait_for "$log" '^D/Capture: view capture false'
wait_for "$log" '^D/Capture: activity capture false'
[ "$(count '^D/Capture: key 111$')" = 1 ] || fail "Ctrl+Shift+Esc reached the app" "$log"
n=$(count '^D/Capture: ACTION_MOVE')
send "rel 7 7" "wait 300"
[ "$(count '^D/Capture: ACTION_MOVE')" = "$n" ] || fail "captured motion after release" "$log"

# ---- focus loss ends it; it comes back only when asked ----
key $KEY_C
wait_count '^D/Capture: view capture true' 2
kwin minimize 'w.minimized = true;'
wait_for "$log" '^D/Capture: focus false'
wait_count '^D/Capture: view capture false' 2
kwin restore 'w.minimized = false; workspace.activeWindow = w;'
wait_count '^D/Capture: focus true' 2
send "abs 640 450" "rel 1 1" "wait 500"
[ "$(count '^D/Capture: view capture true')" = 2 ] || fail "capture came back unasked" "$log"
key $KEY_C
wait_count '^D/Capture: view capture true' 3

# ---- the app's own release ----
key $KEY_R
wait_count '^D/Capture: view capture false' 3
kill "$apid" 2> /dev/null || true
wait "$apid" 2> /dev/null || true
apid=""

# ---- a NativeActivity: captured events in its native input queue ----
# The ndk sample's CaptureActivity asks for capture from Java when focused (its
# libnativeactivity.so logs captured events' X/Y, relative axes and buttons).
if command -v clang > /dev/null; then
    sh tests/apks/ndk/build.sh > /dev/null 2>&1
    nlog=$t/native.log
    # KWin composes in software here (KWIN_COMPOSE=Q) and advertises dmabuf formats it then
    # fails to import, a fatal Wayland error: Mesa's on RDNA1, NVIDIA's block-linear ones
    # (KWin's GL compositing imports both). So the sample's EGL window draws in software
    # (shm), which is what this KWin takes anyway: Mesa's software EGL, chosen as glvnd's only
    # vendor, since LIBGL_ALWAYS_SOFTWARE steers Mesa alone and glvnd tries NVIDIA's first.
    mesa_egl=$(grep -l '"libEGL_mesa' /etc/glvnd/egl_vendor.d/*.json \
        /usr/share/glvnd/egl_vendor.d/*.json 2> /dev/null | head -1 || true)
    env XDG_RUNTIME_DIR="$rt" WAYLAND_DISPLAY=wl DBUS_SESSION_BUS_ADDRESS="$bus" \
        ${mesa_egl:+__EGL_VENDOR_LIBRARY_FILENAMES=$mesa_egl} \
        LIBGL_ALWAYS_SOFTWARE=1 timeout 300 $d run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dndk.capture=1 tests/apks/ndk/build/ndk.apk > "$nlog" 2>&1 &
    apid=$!
    wait_for "$nlog" '^I/NativeSample: lifecycle focus 1'
    send "abs 640 450" "wait 300" "rel 6 -2"
    wait_for "$nlog" '^I/NativeSample: captured action=2 x=6 y=-2 rx=6 ry=-2 buttons=0$'
    send "button $BTN_LEFT 1" "button $BTN_LEFT 0"
    wait_for "$nlog" '^I/NativeSample: captured action=0 x=0 y=0 rx=0 ry=0 buttons=1$'
    wait_for "$nlog" '^I/NativeSample: captured action=1 x=0 y=0 rx=0 ry=0 buttons=0$'
    kill "$apid" 2> /dev/null || true
    wait "$apid" 2> /dev/null || true
    apid=""
    native="; a NativeActivity's queue gets them"
else
    native="; NativeActivity skipped: no clang"
fi

# ---- refused without pointer constraints (cage) ----
clog=$t/cage.log
target/debug/wl-inject --size 1280x720 --log "$clog" \
    --step 'wait-log "^D/Capture: focus true" 60000' \
    --step 'move 640 360' --step 'key c' --step 'wait 500' --step 'key h' \
    --step 'wait-log "^D/Capture: has false"' --step 'click 640 360' \
    --step 'wait-log "^D/Capture: pointer ACTION_UP "' --step 'wait 300' \
    -- env DROIDUIN_ROOT="$t/prefix" $d run --framework target/framework \
    -J-Ddroiduin.density=1 com.example.interactive \
    --component com.example.interactive.CaptureActivity > "$t/cage-inject.log" 2>&1 \
    || fail "wl-inject run" "$t/cage-inject.log"
! grep -q '^D/Capture: view capture true' "$clog" || fail "capture granted without pointer constraints" "$clog"
# An uncaptured click, as Android's cursor input mapper sends it: DOWN, BUTTON_PRESS with the
# action button (generic motion), BUTTON_RELEASE, UP; engines drawing their own UI click on
# the button events alone.
[ "$(grep '^D/Capture: pointer ' "$clog")" = "D/Capture: pointer ACTION_DOWN src=0x2002 ab=0
D/Capture: pointer ACTION_BUTTON_PRESS src=0x2002 ab=1
D/Capture: pointer ACTION_BUTTON_RELEASE src=0x2002 ab=1
D/Capture: pointer ACTION_UP src=0x2002 ab=0" ] || fail "uncaptured click events" "$clog"
echo "ok: pointer-capture (a lone drag motion in $ms ms; granted with relative motion, buttons and wheel as captured events; Esc kept, Ctrl+Shift+Esc, focus loss and release end it; refused without pointer constraints; uncaptured clicks with button events$native)"
