#!/bin/sh
# Window size modes and letterboxing, live in a headless cage (tools/wl-inject, 420x900,
# density 1). Cage forces every toplevel to its output's size, as a maximized or tiled
# window is held: a window whose shape is locked can't take its own size there, so its
# content is letterboxed. The interactive test APK (-Dinteractive.window) logs the size it
# sees and where touches land, and the R key toggles its requested orientation.
#
# 1. Locked ratio 16:9 (the app's mode in permissions.toml, as the Hub writes it): the
#    content is 420x236 at the top (Android's default vertical position) with a black bar
#    below (Android's default letterbox color); the app sees 420x236 dp, landscape. A click
#    on the bar reaches nothing, one on the content lands at content coordinates. Requesting
#    portrait turns the lock to 9:16: 420x747 at the top.
#    With 16:9 as the default mode instead (the Hub's Windows page) and none of the app's
#    own, the same lock applies.
# 2. Auto (the default), in the 420x900 output (not the default preset's 9:16): the window
#    opens at the preset fitted inside the output (388x690), then a resizable activity fills
#    the window cage forces; requesting portrait still fills it, as on a portrait phone
#    of any ratio (Android letterboxes only for the other orientation); requesting landscape
#    locks it to the default preset's shape turned (800:450 -> 420x236 at the top); portrait
#    again fills it. Its maxAspectRatio (1.5) is ignored, as Android ignores aspect limits
#    of resizeable activities (max_aspect 0.0 in the lock lines). A non-resizeable activity
#    with the same limit keeps it, in a 450x800 output: the preset's shape clamped to 1.5 is
#    letterboxed (450x675 at the top).
# 3. Locked size 300x400: at its size, centered across at the top (60,0).
# 4. Overlay windows: the interactive APK's service (-Dinteractive.overlay) sees "display
#    over other apps" granted (the app op; SYSTEM_ALERT_WINDOW itself is a signature permission
#    it doesn't hold, as on Android) and adds a TYPE_APPLICATION_OVERLAY window from its own
#    context;
#    it opens as a toplevel of its own (cage maximizes every parentless toplevel, so it fills
#    the output, and the app's attributes report that size, as after a user's resize from
#    its edges), the Activity finishes and the window stays, with the app running. Dragging
#    it hands the drag to the compositor's move (the app's gesture is cancelled); a click
#    removes it (the 2 px the app nudges the window by on the press stay within touch slop:
#    the press is still the app's), and with it gone the app exits.
#    Started in the background (no Activity window, render scale 2), the service inflates at
#    density 2 (it asks for the window manager first) and the window opens at that size.
# 5. When weston is installed, on its headless desktop shell (floating windows, 1600x1000,
#    its own socket): the 16:9 window takes its own ratio-correct size (800x450, the phone
#    preset's long side) with no bars, and turns to 450x800 when the app asks for portrait
#    (-Dinteractive.window=turn: no input reaches weston here); remembered as maximized, it
#    opens maximized and letterboxes there (1600x900 in the maximized size).
# The other floating answers (interactive resize, compositors that ignore the answer) are
# unit tests in crates/droiduin/src/display/sizing.rs.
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
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/windows
rm -rf "$root" && mkdir -p "$root/prefix/data/system"
# Bars and the app's background.
bar='#000000'
app='#edecf3'

# run NAME MODE: runs the interactive APK with window mode MODE (none: the default;
# default:MODE: no mode of its own, MODE as the default mode) and the steps in
# $root/NAME.steps, in an output of $size (default 420x900), with the system property $prop
# (default interactive.window=1), the extra run arguments $args (default none), run options
# $runopts before them and environment $runenv (default none).
run() {
    perms=$root/prefix/data/system/permissions.toml
    case $2 in
    none) rm -f "$perms" ;;
    default:*) printf '[default]\nwindow_mode = "%s"\n' "${2#default:}" > "$perms" ;;
    *) printf '[app."com.example.interactive"]\nwindow = "%s"\n' "$2" > "$perms" ;;
    esac
    log=$root/$1.log
    target/debug/wl-inject --size "${size:-420x900}" --log "$log" --script "$root/$1.steps" -- \
        env DROIDUIN_ROOT="$root/prefix" ${runenv:-} target/debug/droiduin run ${runopts:-} \
        --framework target/framework \
        -J-Ddroiduin.density=1 -J-D"${prop:-interactive.window=1}" \
        tests/apks/interactive/build/interactive.apk ${args:-} || {
        echo "FAIL: $1: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    }
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
        echo "FAIL: $1: framework gaps or uncaught exceptions:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
        exit 1
    fi
}

# lines NAME: the app's size lines and the display's sizing lines.
lines() {
    grep "^D/Size: \|^I/droiduin: window 0: \(letterbox\|lock\|size mode\)" "$root/$1.log" |
        sed 's/^[DI]\/[a-z]*: //I'
}

expect() {
    got=$(lines "$1")
    if [ "$got" != "$2" ]; then
        printf 'FAIL: %s:\n--- want\n%s\n--- got\n%s\n' "$1" "$2" "$got" >&2
        exit 1
    fi
}

cat > "$root/ratio.steps" << EOF
wait-log "^D/Size: 420x236 dp" 30000
wait 300
screenshot $root/ratio.png
expect-pixel 10 10 $app 8
expect-pixel 10 234 $app 8
expect-pixel 10 238 $bar 4
expect-pixel 410 890 $bar 4
click 400 880
click 210 118
wait-log "^D/Size: touch"
key r
wait-log "^D/Size: 420x747 dp"
wait 300
screenshot $root/ratio-portrait.png
expect-pixel 10 745 $app 8
expect-pixel 10 749 $bar 4
click 210 850
click 210 24
wait-log "^D/Size: touch 210,24"
key Escape
wait-exit 30000
EOF
run ratio ratio:16:9
expect ratio 'window 0: size mode ratio:16:9, lock Ratio(Ratio { w: 16, h: 9 })
window 0: letterbox 420x236 at 0,0 in 420x900 logical
420x236 dp, 420x236 px, view 420x236, landscape
touch 210,118
request orientation 1
window 0: lock Ratio(Ratio { w: 9, h: 16 }) (Shape { orientation: 1, min_aspect: 0.0, max_aspect: 0.0, resizeable: true })
window 0: letterbox 420x747 at 0,0 in 420x900 logical
420x747 dp, 420x747 px, view 420x747, portrait
touch 210,24'

# The default mode (the Hub's Windows page) locks an app without a mode of its own.
cat > "$root/default.steps" << EOF
wait-log "^D/Size: 420x236 dp" 30000
key Escape
wait-exit 30000
EOF
run default default:ratio:16:9
expect default 'window 0: size mode ratio:16:9 (default), lock Ratio(Ratio { w: 16, h: 9 })
window 0: letterbox 420x236 at 0,0 in 420x900 logical
420x236 dp, 420x236 px, view 420x236, landscape'

cat > "$root/auto.steps" << EOF
wait-log "^D/Size: 420x900 dp" 30000
key r
wait-log "^I/droiduin: window 0: lock Auto"
wait 500
expect-pixel 10 10 $app 8
key r
wait-log "^D/Size: 420x236 dp"
wait 300
screenshot $root/auto-landscape.png
expect-pixel 10 232 $app 8
expect-pixel 10 240 $bar 4
key r
wait-log "^I/droiduin: window 0: letterbox off"
wait 500
expect-pixel 10 10 $app 8
key Escape
wait-exit 30000
EOF
run auto none
# It opened at the preset's shape fitted inside the output less room for panels and a title
# bar (450x800 doesn't fit 420x900 less 32x96), before cage forced the output's size.
grep -q '^I/droiduin: window 0: toplevel .* size=388x690 min=200x200 logical$' "$root/auto.log" || {
    echo "FAIL: auto: opening size not fitted to the output" >&2
    grep '^I/droiduin: window 0: toplevel' "$root/auto.log" >&2
    exit 1
}
expect auto 'window 0: size mode auto (default), lock Free
420x900 dp, 420x900 px, view 420x900, portrait
request orientation 1
window 0: lock Auto(Ratio { w: 450, h: 800 }, Limits { orientation: Portrait, min: 0, max: 0 }) (Shape { orientation: 1, min_aspect: 0.0, max_aspect: 0.0, resizeable: true })
request orientation 0
window 0: lock Auto(Ratio { w: 800, h: 450 }, Limits { orientation: Landscape, min: 0, max: 0 }) (Shape { orientation: 0, min_aspect: 0.0, max_aspect: 0.0, resizeable: true })
window 0: letterbox 420x236 at 0,0 in 420x900 logical
420x236 dp, 420x236 px, view 420x236, landscape
request orientation 1
window 0: lock Auto(Ratio { w: 450, h: 800 }, Limits { orientation: Portrait, min: 0, max: 0 }) (Shape { orientation: 1, min_aspect: 0.0, max_aspect: 0.0, resizeable: true })
window 0: letterbox off
420x900 dp, 420x900 px, view 420x900, portrait'

cat > "$root/fixed.steps" << EOF
wait-log "^D/Size: " 30000
key Escape
wait-exit 30000
EOF
size=450x800 args='--component com.example.interactive.FixedRatio' run fixed none
expect fixed 'window 0: size mode auto (default), lock Free
window 0: lock Auto(Ratio { w: 1000, h: 1500 }, Limits { orientation: Any, min: 0, max: 1500 }) (Shape { orientation: -1, min_aspect: 0.0, max_aspect: 1.5, resizeable: false })
window 0: letterbox 450x675 at 0,0 in 450x800 logical
450x675 dp, 450x675 px, view 450x675, portrait'

cat > "$root/size.steps" << EOF
wait-log "^D/Size: 300x400 dp" 30000
wait 300
screenshot $root/size.png
expect-pixel 58 200 $bar 4
expect-pixel 62 200 $app 8
expect-pixel 200 398 $app 8
expect-pixel 200 402 $bar 4
key Escape
wait-exit 30000
EOF
run size size:300x400
expect size 'window 0: size mode size:300x400, lock Size(300, 400)
window 0: letterbox 300x400 at 60,0 in 420x900 logical
300x400 dp, 300x400 px, view 300x400, portrait'

cat > "$root/overlay.steps" << EOF
wait-log "^D/Overlay: shown" 30000
wait-log "^D/Overlay: after activity" 10000
wait 300
screenshot $root/overlay.png
expect-pixel 210 450 #3366cc 4
drag 100 100 200 200
wait-log "^D/Overlay: drag cancelled"
click 210 450
wait-log "^D/Overlay: removed"
wait-exit 10000
EOF
prop=interactive.overlay=1 run overlay none
# The compositor's resize (cage maximizes the overlay) races the activity's end, so its
# line is checked on its own, wherever it lands; the first draw shows the window at its own
# size or already at cage's, whichever configure came first.
got=$(grep '^D/Overlay: \|^I/droiduin: window [0-9]*: overlay\|^I/Window: Overlay' \
    "$root/overlay.log" | sed 's/^[DI]\/[a-zA-Z]*: //' | grep -v '^resized ' |
    sed 's/^shown \(200x120\|420x900\)$/shown/')
grep -qx 'D/Overlay: resized 420x900 params 420x900' "$root/overlay.log" || {
    echo "FAIL: overlay: the compositor's size never reached the app's LayoutParams" >&2
    exit 1
}
want='canDrawOverlays=true op=0 permission=-1
density=1.0
window 1: overlay app_id=droiduin-com.example.interactive size 200x120 px
shown
activity destroyed
Overlay windows still shown; the app ends when they close
after activity attached=true
drag cancelled
window 1: overlay move started
removed attached=false
service destroyed'
if [ "$got" != "$want" ]; then
    printf 'FAIL: overlay:\n--- want\n%s\n--- got\n%s\n' "$want" "$got" >&2
    exit 1
fi

cat > "$root/overlay-bg.steps" << EOF
wait-log "^D/Overlay: shown" 30000
click 210 450
wait-log "^D/Overlay: removed"
EOF
prop=interactive.overlay=background runopts=--background runenv=DROIDUIN_RENDER_SCALE=2 \
    run overlay-bg none
got=$(grep '^D/Overlay: density\|^I/droiduin: window [0-9]*: overlay app_id\|^D/Overlay: removed' \
    "$root/overlay-bg.log" | sed 's/^[DI]\/[a-zA-Z]*: //')
want='density=2.0
window 0: overlay app_id=droiduin-com.example.interactive size 400x240 px
removed attached=false'
if [ "$got" != "$want" ]; then
    printf 'FAIL: overlay-bg:\n--- want\n%s\n--- got\n%s\n' "$want" "$got" >&2
    exit 1
fi

# wrun NAME VALUE: runs the interactive APK (16:9) under weston with
# -Dinteractive.window=VALUE; the app finishes by itself, and weston ends with it.
wrun() {
    log=$root/$1.log
    timeout 120 env -u WAYLAND_DISPLAY -u DISPLAY weston -B headless --renderer=pixman \
        --no-config -S "droiduin-test-windows-$$" --width=1600 --height=1000 -- \
        env WAYLAND_DISPLAY="droiduin-test-windows-$$" DROIDUIN_ROOT="$root/prefix" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dinteractive.window="$2" tests/apks/interactive/build/interactive.apk > "$log" 2>&1 || {
        echo "FAIL: $1: weston run failed; log:" >&2
        cat "$log" >&2
        exit 1
    }
}
floating=skipped
if command -v weston > /dev/null; then
    printf '[app."com.example.interactive"]\nwindow = "ratio:16:9"\n' \
        > "$root/prefix/data/system/permissions.toml"
    sizes=$root/prefix/data/data/com.example.interactive/.droiduin_window
    rm -f "$sizes"
    wrun floating turn
    expect floating 'window 0: size mode ratio:16:9, lock Ratio(Ratio { w: 16, h: 9 })
800x450 dp, 800x450 px, view 800x450, landscape
request orientation 1
window 0: lock Ratio(Ratio { w: 9, h: 16 }) (Shape { orientation: 1, min_aspect: 0.0, max_aspect: 0.0, resizeable: true })
450x800 dp, 450x800 px, view 450x800, portrait'
    echo "900 506 1" > "$sizes"
    wrun maximized exit
    grep -q '^I/droiduin: window 0: letterbox 1600x900 at 0,0 in 1600x[0-9]* logical$' \
        "$root/maximized.log" && grep -q '^D/Size: 1600x900 dp' "$root/maximized.log" || {
        echo "FAIL: maximized: not letterboxed to 1600x900:" >&2
        grep '^I/droiduin: window\|^D/Size' "$root/maximized.log" >&2
        exit 1
    }
    floating=weston
fi

echo "ok: windows (locked ratio and size letterboxed in a forced size, the default mode for apps without their own, bars take no input, the app sees its content size; Auto letterboxes a requested orientation only in the other one and keeps aspect limits only for non-resizeable activities; rotation turns the lock; overlay windows are desktop windows of their own that outlive the Activity, at the display density from a background service; floating: $floating)"
