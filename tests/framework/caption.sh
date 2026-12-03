#!/bin/sh
# Droiduin's own title bar, live in a headless cage (tools/wl-inject, 420x900, density 1).
# cage lets clients decorate, so the bar is drawn there by default; wl-inject turns it off for
# other tests (DROIDUIN_CAPTION=off), and these runs turn it back on (always) unless they
# check the setting itself. The bar is 40 px: Back at (20,20), the size menu's button at
# (300,20), maximize at (362,20) (cage offers no minimize), close at (398,20).
#
# 1. Back: the bar's Back button goes to the app's top OnBackInvokedCallback, Alt+Left to
#    the next one, and the mouse's side button the Activity's default (the app opted in to
#    back callbacks), which finishes it.
# 1b. Back on a root screen that moves the task to the back (an app's callback):
#    moveTaskToBack(true) answers true and closes the window, which cage cannot minimize
#    (apps that get false re-enter their own Back handling).
# 2. The Hub's switches off: Escape, Alt+Left and the side button do nothing, the bar's Back
#    still works, and close finishes the app.
# 3. Window (night mode): the app sees its content below the bar (420x860), a click on the
#    content lands at content coordinates, one on the title reaches nothing; the size menu's
#    16:9 letterboxes the content below the bar, restarts the app at it and is stored as the
#    app's mode; Rotate (a live change) turns it to 9:16; maximize and a double click on the title send their requests; App info opens
#    the app's Hub page (a stand-in hub); a two-finger touchpad swipe right is Back.
# 3b. The Hub's lists and default mode: the app without its own mode opens locked to the
#    default mode; its menu shows the shown sizes and ratios (custom names too), and Use
#    default goes back to the default mode.
# 3c. The Input menu: with the app's Touch input on, choosing Mouse makes a click a
#    mouse again at once (no restart), and Touch a finger on the touchscreen; each choice is
#    stored as the Hub's switch is.
# 3d. An app whose process ends as its Activity is destroyed (Unity's player) comes back
#    after the size menu's 9:16 restarts it: the supervisor starts it again at 9:16. Its new,
#    ratio-locked window opens with its size as both min and max size, as a locked size's
#    window, so tiling compositors (Hyprland, Sway) float it at its ratio instead of tiling
#    it to another shape, then takes the lock's hints after its first frame.
# 4. The title bar setting: with the Hub's default the bar is drawn here; with "the
#    desktop's", none is, and the app gets the whole window.
# 5. HiDPI (cage at scale 2): the bar is 80 px and Back works at its scaled place.
# 6. When weston is installed: on its desktop shell (no decoration protocol, floating), the
#    bar is drawn and the floating window keeps its content size (450x800 dp).
# 7. Full-size app windows over the Activity (-Dinteractive.cover: added through the
#    WindowManager as Telegram's photo viewer and story editor are): the window covers the
#    content, never the bar, which keeps its input; clearing FLAG_NOT_FOCUSABLE (or, with
#    Telegram's attributes, FLAG_ALT_FOCUSABLE_IM) with updateViewLayout gives it focus and
#    keys (with Telegram's, into an EditText whose input type is a bare flag, as its story
#    editor's text tool sets it); a window removed on a press (its release never comes) leaves the bar working; a
#    hidden window (root view GONE) shows the Activity and lets clicks and keys through;
#    Close ends the app while a window is shown.
# The swipe detector's rules are unit-tested (tests/framework/units/BackSwipeTest.java), the
# bar's layout, hit-testing and menu in crates/droiduin/src/display/caption.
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

root=target/framework-tests/caption
rm -rf "$root"
apk=tests/apks/interactive/build/interactive.apk

# run NAME CAPTION PROPS...: runs the interactive APK with DROIDUIN_CAPTION=CAPTION ("-":
# unset) in prefix $root/NAME, the steps in $root/NAME.steps; extra -J properties follow.
run() {
    name=$1 caption=$2
    shift 2
    log=$root/$name.log
    prefix=$root/$name/prefix
    if [ "$caption" = - ]; then set -- env -u DROIDUIN_CAPTION "$@"; else set -- env DROIDUIN_CAPTION="$caption" "$@"; fi
    target/debug/wl-inject --size 420x900 ${scale:+--scale "$scale"} --log "$log" \
        --script "$root/$name.steps" -- "$@" DROIDUIN_ROOT="$prefix" target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 $props "$apk" || {
        echo "FAIL: $name: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    }
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log"; then
        echo "FAIL: $name: framework gaps, uncaught exceptions or panics:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log" >&2
        exit 1
    fi
}

# prefix NAME [PERMISSIONS [SETTINGS]]: a fresh prefix with these permissions.toml and
# settings.toml contents.
prefix() {
    mkdir -p "$root/$1/prefix/data/system"
    [ -z "${2:-}" ] || printf '%b' "$2" > "$root/$1/prefix/data/system/permissions.toml"
    [ -z "${3:-}" ] || printf '%b' "$3" > "$root/$1/prefix/data/system/settings.toml"
}

# want NAME PATTERN: the log of run NAME has a line matching PATTERN.
want() {
    grep -q "$2" "$root/$1.log" || {
        echo "FAIL: $1: no line matches $2; app log:" >&2
        grep '^I/droiduin: window\|^D/\|^I/Bridge\|^I/HostIntents' "$root/$1.log" >&2
        exit 1
    }
}

# 1. Back through the bar, Alt+Left and the side button.
mkdir -p "$root"
cat > "$root/back.steps" << EOF
wait-log "^D/Back: view dispatcher same=true group=true$" 30000
wait 300
move 20 20
wait 300
screenshot $root/back-hover.png
click 20 20
wait-log "^D/Back: invoked high$"
keydown Alt_L
key Left
keyup Alt_L
wait-log "^D/Back: invoked low$"
click 210 450 side
wait-exit 30000
EOF
prefix back
props=-J-Dinteractive.back=1 run back always
got=$(grep '^D/Back: ' "$root/back.log" | sed 's/^D\/Back: //' | grep -v '^view dispatcher')
want='started high edge=2
invoked high
keyUp canceled=true
invoked low
keyUp canceled=true
finish
keyUp canceled=true'
[ "$got" = "$want" ] || {
    printf 'FAIL: back:\n--- want\n%s\n--- got\n%s\n' "$want" "$got" >&2
    exit 1
}

# 1b. Back moving the task to the back: cage can't minimize, so the window closes as its
# Close does (a compositor that can would get set_minimized instead).
cat > "$root/totask.steps" << EOF
wait-log "^D/Size: " 30000
wait 300
click 20 20
wait-log "^D/Back: moveTaskToBack true$"
wait-exit 30000
EOF
prefix totask
props="-J-Dinteractive.totask=1 -J-Dinteractive.window=1" run totask always WAYLAND_DEBUG=client
grep -q '^I/droiduin: window 0: no minimize here: closing it$' "$root/totask.log" || {
    echo "FAIL: totask: moving the task to the back did not close the window cage can't minimize" >&2
    exit 1
}

# 2. The Back shortcuts off in the Hub: nothing but the bar's Back, then close.
cat > "$root/off.steps" << EOF
wait-log "^D/Back: view dispatcher same=true group=true$" 30000
wait 300
key Escape
keydown Alt_L
key Left
keyup Alt_L
click 210 450 side
wait 500
click 20 20
wait-log "^D/Back: invoked high$"
click 398 20
wait-exit 30000
EOF
prefix off '[default]\nback_escape = "false"\nback_mouse = "false"\nback_alt_left = "false"\n'
props=-J-Dinteractive.back=1 run off always
got=$(grep -c '^D/Back: invoked\|^D/Back: finish' "$root/off.log" || true)
[ "$got" = 1 ] || {
    echo "FAIL: off: a switched-off shortcut was Back:" >&2
    grep '^D/Back: ' "$root/off.log" >&2
    exit 1
}
want off '^I/droiduin: window 0: title bar Close$'

# 3. The window: content below the bar, the size menu, window buttons, App info, swipe.
# The size menu opens below its button: Automatic at y=58, rows 32 apart; with the default
# lists, 16:9 at y=447, Foldable preview at y=488, Rotate at y=529, App info at y=561. The
# Input menu opens below its own button, at (322,20): Mouse at y=86, Touch at y=118, Key
# mapping at y=187, Show keys while playing at y=219, Edit key mapping at y=251.
cat > "$root/hub.sh" << 'EOF'
#!/bin/sh
echo "$@" > "$(dirname "$0")/hub.args"
EOF
chmod +x "$root/hub.sh"
app=edecf3
cat > "$root/window.steps" << EOF
wait-log "^D/Size: 420x860 dp" 30000
wait 300
screenshot $root/window.png
expect-pixel 200 4 #$app 4
expect-pixel 10 60 #$app 8
click 210 450
wait-log "^D/Size: touch 210,410$"
click 200 20
click 300 20
wait-log "size menu open"
wait 300
screenshot $root/menu.png
click 200 447
wait-log "^D/Size: 420x236 dp"
wait 300
screenshot $root/letterbox.png
expect-pixel 10 300 #000000 4
expect-pixel 10 100 #$app 8
click 300 20
wait-log "size menu open"
wait 200
click 200 529
wait-log "^D/Size: 420x747 dp"
click 362 20
wait-log "title bar Maximize"
click 150 20
click 150 20
wait 300
click 300 20
wait-log "size menu open"
wait 200
click 200 561
wait-log "^I/HostIntents: Opening hub page app:com.example.interactive"
wait 500
hswipe 210 450 -60
wait 500
hswipe 210 450 -300
wait-exit 30000
EOF
prefix window '' '[droiduin]\nnight_mode = "dark"\n'
props="-J-Dinteractive.window=1 -J-Ddroiduin.hub=$PWD/$root/hub.sh" \
    run window always WAYLAND_DEBUG=client
want window '^I/droiduin: window 0: title bar Droiduin.s$'
want window '^I/droiduin: window 0: letterbox 420x236 at 0,0 in 420x860 logical$'
want window '^I/droiduin: window 0: lock Ratio(Ratio { w: 9, h: 16 }) (rotate)$'
want window '^I/Launcher: Restarting com.example.interactive/.MainActivity at the window.s new size$'
# The maximize button and the double click each sent a request (cage keeps its size).
requests=$(grep -c 'xdg_toplevel#[0-9]*\.\(un\)\{0,1\}set_maximized()' "$root/window.log" || true)
[ "$requests" -ge 2 ] || {
    echo "FAIL: window: $requests maximize requests, want 2" >&2
    exit 1
}
want window '^I/Bridge: Back from a touchpad swipe$'
# The size menu's button draws its resize icon before the label: on the bar's middle row,
# the pill starts somewhere in x=200..336 (its left edge follows the label's width) and the
# icon's diagonal crosses 13-19 px into it, with the pill's color between it and the label.
# The screenshot is wl-inject's 8-bit RGB PNG, decoded down to that row.
python3 -I - "$root/window.png" << 'EOF' || {
import struct, sys, zlib
data = open(sys.argv[1], "rb").read()
i, idat = 8, b""
while i < len(data):
    n, kind = struct.unpack(">I4s", data[i:i + 8])
    chunk = data[i + 8:i + 8 + n]
    if kind == b"IHDR":
        w = struct.unpack(">I", chunk[:4])[0]
    elif kind == b"IDAT":
        idat += chunk
    i += 12 + n
raw, stride, prev = zlib.decompressobj().decompress(idat, 64 * (w * 3 + 1)), w * 3, bytearray(w * 3)
for y in range(21):
    f, row = raw[y * (stride + 1)], bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
    for x in range(stride):
        a, b, c = row[x - 3] if x >= 3 else 0, prev[x], prev[x - 3] if x >= 3 else 0
        p = a + b - c
        pred = [0, a, b, (a + b) // 2, a if abs(p - a) <= min(abs(p - b), abs(p - c)) else b if abs(p - b) <= abs(p - c) else c][f]
        row[x] = (row[x] + pred) & 0xff
    prev = row
px = [sum(prev[x * 3:x * 3 + 3]) // 3 for x in range(200, 336)]
x0 = next((x for x, v in enumerate(px) if abs(v - px[0]) > 4), None)
sys.exit(not (x0 is not None and min(px[x0 + 13:x0 + 20]) < 0x60 and min(px[x0 + 22:x0 + 26]) > 0x90))
EOF
    echo "FAIL: window: no resize icon on the size menu's button" >&2
    exit 1
}
grep -q 'window = "ratio:16:9"' "$root/window/prefix/data/system/permissions.toml" || {
    echo "FAIL: window: the size menu's mode was not stored" >&2
    exit 1
}
[ "$(cat "$root/hub.args" 2> /dev/null)" = "--page app:com.example.interactive" ] || {
    echo "FAIL: window: App info did not open the app's Hub page" >&2
    exit 1
}
touches=$(grep -c '^D/Size: touch' "$root/window.log")
[ "$touches" = 1 ] || {
    echo "FAIL: window: clicks on the bar reached the app ($touches touches)" >&2
    exit 1
}

# 3b. The Hub's lists and default mode: with a default mode of 9:21, the app (no mode of its
# own) opens locked to it. Its menu lists the shown entries only: the one size
# "Small" (500x700), Keep this size, then Cinema (21:9) and 9:21 (9:16 is hidden):
# Use default at y=122, Cinema at y=255. Choosing Cinema stores it as the app's own mode;
# Use default then goes back to 9:21 and removes it. Escape waits for the Activity that
# change restarts: sent during the restart, it would reach the one going away.
cat > "$root/presets.steps" << EOF
wait-log "^D/Size: " 30000
wait 300
click 300 20
wait-log "size menu open"
wait 300
screenshot $root/menu-presets.png
click 200 255
wait-log "^I/droiduin: window 0: size mode ratio:21:9$"
wait 300
click 300 20
wait-log "size menu open"
wait 300
click 200 122
wait-log "^I/droiduin: window 0: size mode ratio:9:21 .default.$"
wait 1000
key Escape
wait-exit 30000
EOF
prefix presets '[default]\nwindow_mode = "ratio:9:21"\n\n[window_sizes]\n"500x700" = "show Small"\n"450x800" = "hide Phone"\n\n[window_ratios]\n"21:9" = "show Cinema"\n"9:16" = "hide"\n"9:21" = "show"\n'
props=-J-Dinteractive.window=1 run presets always
want presets '^I/droiduin: window 0: size mode ratio:9:21 (default), lock Ratio(Ratio { w: 9, h: 21 })$'
want presets '^I/droiduin: window 0: size menu Mode(Ratio(21, 9))$'
want presets '^I/droiduin: window 0: size menu UseDefault$'
grep -q '^window = ' "$root/presets/prefix/data/system/permissions.toml" && {
    echo "FAIL: presets: Use default left the app's own mode stored" >&2
    exit 1
}

# 3c. Input from its menu: the app starts with Touch input on; Mouse, then a click is a mouse
# (SOURCE_MOUSE 0x2002); Touch, then a click is a finger (SOURCE_TOUCHSCREEN 0x1002, tool
# finger, no buttons).
cat > "$root/touch.steps" << EOF
wait-log "^D/Size: 420x860 dp" 30000
wait 300
click 322 20
wait-log "input menu open"
wait 300
screenshot $root/menu-touch.png
click 200 86
wait-log "input menu TouchInput.false.$"
wait 300
click 210 450
wait-log "^D/Events: touch action=1 source=0x2002 "
wait 300
click 322 20
wait-log "input menu open"
wait 300
click 200 118
wait-log "input menu TouchInput.true.$"
wait 300
click 210 450
wait-log "^D/Events: touch action=1 source=0x1002 tool=1 buttons=0$"
wait 300
key Escape
wait-exit 30000
EOF
prefix touch '[app."com.example.interactive"]\ntouch_input = "true"\n'
props="-J-Dinteractive.window=1 -J-Dinteractive.events=1" run touch always
# Nothing before Mouse reached the app; after it, the click was a mouse.
first=$(grep -m1 '^D/Events: touch action=0 ' "$root/touch.log" || true)
case $first in *source=0x2002*) ;; *)
    echo "FAIL: touch: after Mouse, the click was not a mouse: $first" >&2
    exit 1
    ;;
esac
grep -q '^touch_input = "true"$' "$root/touch/prefix/data/system/permissions.toml" || {
    echo "FAIL: touch: Touch from the menu was not stored" >&2
    exit 1
}

# 3d. Back after a size from the menu, with -Dinteractive.kill: its onDestroy ends the
# process. 9:16 is at y=351 in the default menu.
cat > "$root/again.steps" << EOF
wait-log "^D/Size: 420x860 dp" 30000
wait 300
click 300 20
wait-log "size menu open"
wait 300
click 200 351
wait-log "^I/droiduin: process com.example.interactive .pid [0-9]*. exited with 137$"
wait-log "^D/Size: 420x747 dp" 30000
wait 300
key Escape
wait-exit 30000
EOF
prefix again
props="-J-Dinteractive.window=1 -J-Dinteractive.kill=1" run again always WAYLAND_DEBUG=client
want again '^I/Launcher: Restarting com.example.interactive/.MainActivity at the window.s new size$'
starts=$(grep -c '^I/droiduin: process com.example.interactive started' "$root/again.log")
[ "$starts" = 2 ] || {
    echo "FAIL: again: the app started $starts times, want 2 (again after the restart)" >&2
    exit 1
}
want again '^I/droiduin: window 0: size mode ratio:9:16, lock Ratio(Ratio { w: 9, h: 16 })$'
# The new process's size hints, in order: min and max its opening size (the 9:16 preset
# fitted to the output, and the bar), then no max after its first frame.
hints=$(awk '/^I\/droiduin: process com.example.interactive started/ { n++ }
    n == 2 && /xdg_toplevel#[0-9]*\.set_(min|max)_size\(/ { sub(/.*\.set_/, ""); print }' \
    "$root/again.log" | tr '\n' ' ')
case $hints in
"min_size(388, 730) max_size(388, 730) "*"max_size(0, 0) "*) ;;
*)
    echo "FAIL: again: the ratio-locked window's hints: $hints" >&2
    exit 1
    ;;
esac

# 4. The title bar setting, without the override: Droiduin's by default, none with the
# desktop's.
for t in droiduin desktop; do
    cat > "$root/setting-$t.steps" << EOF
wait-log "^D/Size: " 30000
key Escape
wait-exit 30000
EOF
    perms=''
    [ $t = droiduin ] || perms='[default]\ntitle_bar = "desktop"\n'
    prefix "setting-$t" "$perms"
    props=-J-Dinteractive.window=1 run "setting-$t" -
done
want setting-droiduin '^D/Size: 420x860 dp'
want setting-desktop '^D/Size: 420x900 dp'
! grep -q 'title bar Droiduin' "$root/setting-desktop.log" || {
    echo "FAIL: setting-desktop: the bar was drawn" >&2
    exit 1
}

# 5. HiDPI: twice the px, Back at its scaled place.
cat > "$root/hidpi.steps" << EOF
wait-log "^D/Back: view dispatcher same=true group=true$" 30000
wait 300
move 40 40
wait 300
screenshot $root/hidpi.png
click 40 40
wait-log "^D/Back: invoked high$"
key Escape
key Escape
wait-exit 30000
EOF
prefix hidpi
scale=2 props=-J-Dinteractive.back=1 run hidpi always

# 6. weston's floating windows, when it is installed.
floating=skipped
if command -v weston > /dev/null; then
    prefix weston
    log=$root/weston.log
    timeout 120 env -u WAYLAND_DISPLAY -u DISPLAY -u DROIDUIN_CAPTION weston -B headless \
        --renderer=pixman --no-config -S "droiduin-test-caption-$$" --width=1600 --height=1100 -- \
        env WAYLAND_DISPLAY="droiduin-test-caption-$$" DROIDUIN_ROOT="$root/weston/prefix" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dinteractive.window=exit "$apk" > "$log" 2>&1 || {
        echo "FAIL: weston run failed; log:" >&2
        cat "$log" >&2
        exit 1
    }
    want weston '^I/droiduin: window 0: title bar Droiduin.s$'
    want weston '^D/Size: 450x800 dp'
    floating=weston
fi

# 7. Full-size app windows over the Activity (as Telegram's photo viewer and story editor).
cover=3050a0
cat > "$root/cover.steps" << EOF
wait-log "^D/Cover: shown" 30000
wait 500
screenshot $root/cover.png
expect-pixel 200 4 #$app 4
expect-pixel 10 200 #$cover 4
click 300 20
wait-log "size menu open"
click 300 20
wait 300
click 100 280
wait-log "^D/Cover: focusable$"
type hi
wait-log "^D/Cover: text hi$"
down 320 280
wait 300
up
wait-log "^D/Cover: removed$"
wait 300
click 20 20
wait-exit 15000
EOF
prefix cover
props=-J-Dinteractive.cover=1 run cover always
want cover '^D/Back: finish$'
cat > "$root/cover-alt.steps" << EOF
wait-log "^D/Cover: shown" 30000
wait 500
click 100 280
wait-log "^D/Cover: focusable$"
type hi
wait-log "^D/Cover: text hi$"
click 100 680
wait-log "^D/Cover: hidden$"
wait 300
screenshot $root/cover-hidden.png
expect-pixel 10 200 #$app 8
click 210 495
wait-log "^D/Input: click 1$"
type x
wait-log "^D/Input: key KEYCODE_X "
click 300 20
wait-log "size menu open"
click 300 20
wait 300
click 398 20
wait-exit 15000
EOF
prefix cover-alt
props=-J-Dinteractive.cover=alt run cover-alt always
cat > "$root/cover-close.steps" << EOF
wait-log "^D/Cover: shown" 30000
wait 500
click 398 20
wait-exit 15000
EOF
prefix cover-close
props=-J-Dinteractive.cover=1 run cover-close always
want cover-close '^I/ActivityTask: Removing the task'
echo "ok: caption (Back from the bar, Alt+Left, the side button and a touchpad swipe, each switchable; moveTaskToBack closes where the compositor cannot minimize; content and input below the bar; size menu modes stored, Rotate; Mouse or Touch input from the menu, live and stored; the Hub's sizes, ratios and default mode in the menu; window buttons; App info; title bar setting; HiDPI; full-size app windows keep the bar, focus, keys and close; floating: $floating)"
