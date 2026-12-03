#!/bin/sh
# End-to-end key mapping test of the joystick and mouse-look. The keytap test APK logs every
# touch, key, controller motion and size it gets. No real input device is used: keys come
# from wl-inject (or KWin's fake input), and the game controller is a FIFO in a directory
# the test hook DROIDUIN_TEST_GAMEPADS stands in for /dev/input (as
# tests/framework/gamepad.sh).
#
# Under tools/wl-inject's headless cage (420x900, density 1, Droiduin's title bar on: the
# content is 420x860 below the 40 px bar):
# 1. stick: with a stored layout and Key mapping on, the joystick's keys drag one finger
#    from its center (DOWN there, then MOVEs of the same pointer to center + radius x
#    direction: straight, a diagonal as long, back), lifted by the last key up; a tap key
#    held meanwhile is a second pointer; a held key repeats nothing. The finger's first
#    move comes at least 30 ms after its DOWN (a frame of its own), and it glides: no move
#    jumps farther than a third of the radius. The controller's stick drags the finger in
#    proportion past a dead zone and lifts it at rest (rest noise inside the dead zone), a
#    stick springing back from the ring lifts it there, and the app sees that stick at rest
#    while the other stick still moves for it. A direction of the D-pad hat bound as its
#    D-pad key is a finger; an unbound one stays the app's.
# 2. twin: two joysticks are two fingers, each by its own keys, down together; a joystick
#    with its controller stick's y axis inverted goes down for a push up.
# 3. padlook: the controller stick the look has drags the look's finger from the anchor
#    while it is pushed, at the look's speed (a full push: the content's shorter side a
#    second, times the sensitivity) and the other way along an inverted axis, starts over
#    at the anchor out of reach, and lifts the finger at rest; the app sees that stick at
#    rest.
# 4. editor: the Joystick button adds the joystick, a drag moves it, a drag of its ring
#    sizes it, four keys bind its directions and a pushed stick drives it; the Look
#    button adds the look, a key is its toggle and + raises its sensitivity; a click on
#    the selected marker binds the mouse button; the Joystick button again adds a second
#    joystick, and the options under it give it the free controller stick and invert its
#    y axis. The editor shows the input live meanwhile: a held direction key and a pushed
#    controller stick move the joystick's knob. Escape saves it all, the size menu's Rotate does nothing while the layout
#    locks the window, and both saved joysticks work.
# In a headless KWin (cage has no pointer constraints; skipped without kwin_wayland), driven
# by tools/wl-inject's kwin-input:
# 5. look: the toggle key locks the pointer; relative motion drags a finger from the anchor
#    (by the sensitivity); a motion out of reach lifts it and puts it down on the anchor
#    again, as does the first motion after a pause; a bound mouse button and a bound key are
#    further pointers meanwhile, a button bound to a macro plays it, and an unbound button
#    is nobody's; a button the app held when mouse-look started still gets its release
#    there; the toggle key lifts the
#    finger and frees the mouse, which clicks as a mouse again; Ctrl+Shift+Esc ends it too
#    (never reaching the app), and so does the window losing the keyboard.
# 6. trylook: in the editor with nothing selected, the look's key locks the pointer to try
#    mouse look out; the mouse's motion and its bound button reach the app with nothing;
#    the key again, or the editor's end, frees the pointer; nothing is bound by it.
# The layout format, the finger's geometry, the re-centering rules and the editor are
# unit-tested (crates/settings keymap, crates/droiduin display/keymap).
#
# Isolation of the KWin part: as tests/framework/pointer-capture.sh (KWin's own runtime dir,
# private bus, HOME and XDG dirs under target/, no system bus).
set -eu
cd "$(dirname "$0")/../.."
ulimit -c 0
# Detailed logs: the steps wait for Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
unset DISPLAY
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/keytap/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/keystick
rm -rf "$root" && mkdir -p "$root/dev"
apk=tests/apks/keytap/build/keytap.apk
dev=$PWD/$root/dev
app='[app."com.example.keytap"]'

# run NAME: runs the APK in prefix $root/NAME with the steps in $root/NAME.steps.
run() {
    log=$root/$1.log
    DROIDUIN_TEST_GAMEPADS=$dev target/debug/wl-inject --size 420x900 --log "$log" \
        --script "$root/$1.steps" -- env DROIDUIN_CAPTION=always \
        DROIDUIN_ROOT="$root/$1/prefix" target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.density=1 -J-Dkeytap.timing=1 -J-Dkeytap.history=1 "$apk" || {
        echo "FAIL: $1: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    }
    gaps "$1" "$log"
}

# gaps NAME LOG: fails on framework gaps, uncaught exceptions or panics in LOG.
gaps() {
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$2"; then
        echo "FAIL: $1: framework gaps, uncaught exceptions or panics:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$2" >&2
        exit 1
    fi
}

# prefix NAME PERMISSIONS: a fresh prefix with this permissions.toml.
prefix() {
    mkdir -p "$root/$1/prefix/data/system"
    printf '%b' "$2" > "$root/$1/prefix/data/system/permissions.toml"
}

# got NAME: what the app logged in run NAME, without its sizes, its touches' times, where
# the mouse clicked (in KWin that depends on its decoration), and the MOVEs a joystick's
# finger glides through (by the clock) before the last of each run of MOVEs.
got() {
    grep '^D/KeyTap: ' "$root/$1.log" | sed -e 's/^D\/KeyTap: //' -e 's/ t=[0-9]*$//' \
        -e 's/\(source=0x2002 buttons=0 .id=0 tool=1\) [0-9]*,[0-9]*/\1 at the pointer/' |
        grep -v '^size \|^done$\|^path ' |
        awk '/^touch MOVE / { held = $0; next }
            { if (held != "") print held; held = ""; print }
            END { if (held != "") print held }' || true
}

# same NAME WANT: the app of run NAME logged exactly WANT.
same() {
    if [ "$(got "$1")" != "$2" ]; then
        echo "FAIL: $1: the app saw:" >&2
        got "$1" >&2
        echo "wanted:" >&2
        echo "$2" >&2
        exit 1
    fi
}

# stored NAME LINE: run NAME's permissions.toml has LINE.
stored() {
    grep -qxF "$2" "$root/$1/prefix/data/system/permissions.toml" || {
        echo "FAIL: $1: permissions.toml has no line $2:" >&2
        cat "$root/$1/prefix/data/system/permissions.toml" >&2
        exit 1
    }
}

# An Xbox 360 pad as xpad reports it (sticks, and the D-pad as a hat); its FIFO stays open
# here so the app never sees its end.
cat > "$dev/event0.caps" << 'CAPS'
name Microsoft X-Box 360 pad
uniq
id 3 45e 28e 114
key 130 131 133 134 136 137 13a 13b 13c 13d 13e
abs 0 -32768 32767 16 128 0
abs 1 -32768 32767 16 128 0
abs 3 -32768 32767 16 128 0
abs 4 -32768 32767 16 128 0
abs 10 -1 1 0 0 0
abs 11 -1 1 0 0 0
CAPS
mkfifo "$dev/event0"
exec 3<> "$dev/event0"
# pad.py <axis> <value>...: axis events (evdev EV_ABS) and their SYN_REPORT; a "." between
# them ends a report there too, for several reports at once.
cat > "$root/pad.py" << PAD
import struct, sys
a = sys.argv[1:]
syn = struct.pack("qqHHi", 0, 0, 0, 0, 0)
with open("$dev/event0", "wb") as f:
    i = 0
    while i < len(a):
        if a[i] == ".":
            f.write(syn)
            i += 1
            continue
        f.write(struct.pack("qqHHi", 0, 0, 3, int(a[i], 0), int(a[i + 1])))
        i += 2
    f.write(syn)
PAD
pad="run python3 -I $root/pad.py"
ABS_X=0 ABS_Y=1 ABS_RX=3 ABS_RY=4 ABS_HAT0X=0x10 ABS_HAT0Y=0x11

t='source=0x1002 buttons=0'

# 1. A stored layout: the joystick at (210,430) with a radius of 105 px (a quarter of the
# content's shorter side), on W, A, S, D and the left stick; E at (105,645); the hat's up at
# (210,215).
cat > "$root/stick.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait-log "^I/droiduin: game controller 1: "
wait 300
keydown w
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 210,325. t=[0-9]+$"
keydown d
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 284,356. t=[0-9]+$"
keyup w
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 315,430. t=[0-9]+$"
key e
wait-log "^D/KeyTap: touch POINTER_UP index=1 "
keyup d
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 315,430. t=[0-9]+$"
hold s 1500
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,535. t=[0-9]+$"
$pad $ABS_X 20000
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 267,430. t=[0-9]+$"
$pad $ABS_Y -10000
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 269,401. t=[0-9]+$"
$pad $ABS_RX 32767
wait-log "^D/KeyTap: joystick X=0.00 Y=0.00 Z=1.00 "
$pad $ABS_X 3000 $ABS_Y -2500
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 269,401. t=[0-9]+$"
$pad $ABS_RX 0
wait 300
$pad $ABS_X -32768 $ABS_Y 0
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 105,430. t=[0-9]+$"
$pad $ABS_X -21000 . $ABS_X -10000 . $ABS_X 0
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 105,430. t=[0-9]+$"
$pad $ABS_HAT0Y -1
wait-log "^D/KeyTap: touch DOWN index=0 $t .id=0 tool=1 210,215. t=[0-9]+$"
$pad $ABS_HAT0Y 0
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,215. t=[0-9]+$"
$pad $ABS_HAT0X -1
wait-log "^D/KeyTap: joystick X=0.00 Y=0.00 Z=0.00 HAT=-1,0$"
$pad $ABS_HAT0X 0
wait 300
key q
wait-exit 30000
STEPS
prefix stick "$app\nkey_mapping = \"true\"\nkey_layout = \"21:43 E@0.25,0.75 DPAD_UP@0.5,0.25 STICK:W,A,S,D,PAD_LEFT@0.5,0.5,0.25\"\n"
run stick
same stick "touch DOWN index=0 $t [id=0 tool=1 210,430]
touch MOVE index=0 $t [id=0 tool=1 315,430]
touch POINTER_DOWN index=1 $t [id=0 tool=1 315,430] [id=1 tool=1 105,645]
touch POINTER_UP index=1 $t [id=0 tool=1 315,430] [id=1 tool=1 105,645]
touch UP index=0 $t [id=0 tool=1 315,430]
touch DOWN index=0 $t [id=0 tool=1 210,430]
touch MOVE index=0 $t [id=0 tool=1 210,535]
touch UP index=0 $t [id=0 tool=1 210,535]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch DOWN index=0 $t [id=0 tool=1 210,430]
touch MOVE index=0 $t [id=0 tool=1 267,430]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch MOVE index=0 $t [id=0 tool=1 269,401]
joystick X=0.00 Y=0.00 Z=1.00 HAT=0,0
joystick X=0.00 Y=0.00 Z=1.00 HAT=0,0
touch UP index=0 $t [id=0 tool=1 269,401]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch DOWN index=0 $t [id=0 tool=1 210,430]
touch MOVE index=0 $t [id=0 tool=1 105,430]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch UP index=0 $t [id=0 tool=1 105,430]
touch DOWN index=0 $t [id=0 tool=1 210,215]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch UP index=0 $t [id=0 tool=1 210,215]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
joystick X=0.00 Y=0.00 Z=0.00 HAT=-1,0
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"

# The joystick's finger goes down alone: each first MOVE comes at least 30 ms after its DOWN
# (the keys' and the stick's).
grep '^D/KeyTap: touch \(DOWN\|MOVE\|UP\) index=0 .*id=0 tool=1 [0-9,]*\] t=' "$root/stick.log" |
    awk '/ DOWN / { down = $NF; sub(/t=/, "", down); next }
        / MOVE / && down != "" { t = $NF; sub(/t=/, "", t); n++
            if (t - down < 30) { print "FAIL: stick: first MOVE " t - down " ms after its DOWN" > "/dev/stderr"; bad = 1 } }
        { down = "" }
        END { if (n != 4) { print "FAIL: stick: " n " first MOVEs timed, wanted 4" > "/dev/stderr"; bad = 1 }; exit bad }'

# It never jumps: from its DOWN, each of its points (a MOVE's historical samples too) is at
# most a third of the radius (35 px) from the last.
grep '^D/KeyTap: touch [A-Z_]* .*\[id=0 tool=1 \|^D/KeyTap: path \[id=0 ' "$root/stick.log" |
    sed -e 's/^D\/KeyTap: touch \([A-Z_]*\) .*\[id=0 tool=1 \([0-9]*\),\([0-9]*\)\].*/\1 \2 \3/' \
        -e 's/^D\/KeyTap: path \[id=0 \([0-9]*\),\([0-9]*\)\].*/path \1 \2/' |
    awk '$1 != "DOWN" && (($2 - x) ^ 2 + ($3 - y) ^ 2) > 36 ^ 2 {
            print "FAIL: stick: the finger jumped from " x "," y " to " $2 "," $3 > "/dev/stderr"; bad = 1 }
        { x = $2; y = $3 } END { exit bad }'

# 2. Two joysticks, 84 px in radius: at (105,645) on W, A, S, D and the left stick with its
# y axis inverted, and at (315,645) on I, J, K, L.
cat > "$root/twin.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait-log "^I/droiduin: game controller 1: "
wait 300
keydown w
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 105,561. t=[0-9]+$"
keydown i
wait-log "^D/KeyTap: touch MOVE index=[01] $t .id=0 tool=1 105,561. .id=1 tool=1 315,561. t=[0-9]+$"
keyup w
wait-log "^D/KeyTap: touch POINTER_UP index=0 "
keyup i
wait-log "^D/KeyTap: touch UP index=0 $t .id=1 tool=1 315,561. t=[0-9]+$"
$pad $ABS_Y -32768
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 105,729. t=[0-9]+$"
$pad $ABS_Y 0
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 105,729. t=[0-9]+$"
wait 300
key q
wait-exit 30000
STEPS
prefix twin "$app\nkey_mapping = \"true\"\nkey_layout = \"21:43 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.25,0.75,0.2 STICK:I,J,K,L@0.75,0.75,0.2\"\n"
run twin
same twin "touch DOWN index=0 $t [id=0 tool=1 105,645]
touch MOVE index=0 $t [id=0 tool=1 105,561]
touch POINTER_DOWN index=1 $t [id=0 tool=1 105,561] [id=1 tool=1 315,645]
touch MOVE index=0 $t [id=0 tool=1 105,561] [id=1 tool=1 315,561]
touch POINTER_UP index=0 $t [id=0 tool=1 105,561] [id=1 tool=1 315,561]
touch UP index=0 $t [id=1 tool=1 315,561]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch DOWN index=0 $t [id=0 tool=1 105,645]
touch MOVE index=0 $t [id=0 tool=1 105,729]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch UP index=0 $t [id=0 tool=1 105,729]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"

# 3. The look by the right stick: anchored at (210,430) with 105 px of reach, twice as fast
# (840 px a second for a full push), its x direction inverted.
cat > "$root/padlook.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait-log "^I/droiduin: game controller 1: "
wait 300
$pad $ABS_RX 32767
wait 700
$pad $ABS_RX 0
wait-log "^D/KeyTap: joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0$"
wait 300
$pad $ABS_X 32767
wait-log "^D/KeyTap: joystick X=1.00 Y=0.00 Z=0.00 HAT=0,0$"
$pad $ABS_X 0
wait 300
key q
wait-exit 30000
STEPS
prefix padlook "$app\nkey_mapping = \"true\"\nkey_layout = \"21:43 LOOK:-,2,PAD_RIGHT,INVERT_X@0.5,0.5,0.25\"\n"
run padlook
# The app never saw the right stick move (Z), and the left one stayed its own.
if grep '^D/KeyTap: joystick ' "$root/padlook.log" | grep -qv ' Z=0\.00 '; then
    echo "FAIL: padlook: the app saw the look's stick:" >&2
    got padlook >&2
    exit 1
fi
# Strokes of one finger from the anchor: each a DOWN there, MOVEs leftward along y=430 no
# farther than the reach, and an UP; their travel together is the stick's speed.
grep '^D/KeyTap: touch ' "$root/padlook.log" |
    sed -e 's/^.*touch \([A-Z_]*\) index=\([0-9]*\) .*\[id=0 tool=1 \([0-9]*\),\([0-9]*\)\] t=\([0-9]*\)$/\1 \2 \3 \4 \5/' |
    awk 'function bad(why) { print "FAIL: padlook: " why ": " $0 > "/dev/stderr"; failed = 1 }
        NF != 5 || $2 != 0 { bad("not the one finger"); next }
        $1 == "DOWN" { if (down || $3 != 210 || $4 != 430) bad("a DOWN off the anchor")
            down = 1; x = 210; if (!strokes++) first = $5; next }
        $1 == "MOVE" { if (!down || $4 != 430 || $3 >= x || $3 < 105) bad("a MOVE off its path")
            x = $3; next }
        $1 == "UP" { if (!down || $3 != x || $4 != 430) bad("an UP off its finger")
            down = 0; travel += 210 - x; last = $5; next }
        { bad("an unexpected touch") }
        END { if (down) { print "FAIL: padlook: the finger never lifted" > "/dev/stderr"; failed = 1 }
            ms = last - first; speed = ms > 0 ? travel * 1000 / ms : 0
            if (strokes < 3 || speed < 250 || speed > 900) {
                print "FAIL: padlook: " strokes " strokes, " travel " px in " ms " ms (wanted 3 or more, at about 840 px a second)" > "/dev/stderr"
                failed = 1 }
            exit failed }' || { got padlook >&2; exit 1; }

# 4. The editor, from the Input menu (its button at (322,20); Edit key mapping… at
# (200,251)); Rotate is in the size menu (its button at (280,20)) at (200,529). Content y is
# the output's less the 40 px bar: the toolbar's Joystick button is at (63,82) and Look at
# (119,82); the new joystick is at (105,685) with a ring 50 px out, and mouse-look's anchor
# at (294,427) with its + at (324,467). The second joystick takes the place the first
# left, at (105,685), on W, A, S and D; of the options under it its controller stick is at
# (42,748) and Invert Y at (169,748). The editor shows the input live: with the first
# joystick at (210,470), 105 px in radius, its Up key held puts its orange knob up, over
# (210,420), and its controller stick pushed right puts it right, over (283,492); at rest
# both are the ring's dark fill.
cat > "$root/editor.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait-log "^I/droiduin: game controller 1: "
wait 300
click 322 20
wait-log "input menu open"
wait 300
click 200 251
wait-log "key mapping editor open$"
wait 300
click 63 82
drag 105 685 210 470
drag 260 470 315 470
key Up
key Left
key Down
key Right
keydown Up
wait 300
expect-pixel 210 420 #f5a63b 8
keyup Up
wait 300
expect-pixel 210 420 #131e28 8
click 210 470
$pad $ABS_RX 32767
wait 300
screenshot $root/editor-pushed.png
expect-pixel 283 492 #f5a63b 8
$pad $ABS_RX 0
wait 300
expect-pixel 283 492 #131e28 8
click 119 82
key l
click 294 427
click 324 467
click 105 250
click 105 250
click 63 82
click 42 748
click 169 748
wait 300
screenshot $root/editor.png
key Escape
wait-log "key mapping saved: 21:43 MOUSE_LEFT@0.25,0.2442 STICK:DPAD_UP,DPAD_LEFT,DPAD_DOWN,DPAD_RIGHT,PAD_RIGHT@0.5,0.5,0.25 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.25,0.75,0.12 LOOK:L,1.1@0.7,0.45,0.25$"
wait-log "^I/droiduin: window 0: lock Ratio.Ratio . w: 21, h: 43 .. .key mapping.$"
wait 300
click 280 20
wait-log "size menu open"
wait 300
screenshot $root/menu.png
click 200 529
wait 300
hold Up 300
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,325. t=[0-9]+$"
$pad $ABS_RX 32767
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 315,430. t=[0-9]+$"
$pad $ABS_RX 0
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 315,430. t=[0-9]+$"
$pad $ABS_Y 32767
wait-log "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 105,595. t=[0-9]+$"
$pad $ABS_Y 0
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 105,595. t=[0-9]+$"
key q
wait-exit 30000
STEPS
prefix editor ''
run editor
# Nothing of the editing reached the app: only the saved joysticks' fingers, then Q.
same editor "touch DOWN index=0 $t [id=0 tool=1 210,430]
touch MOVE index=0 $t [id=0 tool=1 210,325]
touch UP index=0 $t [id=0 tool=1 210,325]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch DOWN index=0 $t [id=0 tool=1 210,430]
touch MOVE index=0 $t [id=0 tool=1 315,430]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch UP index=0 $t [id=0 tool=1 315,430]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch DOWN index=0 $t [id=0 tool=1 105,645]
touch MOVE index=0 $t [id=0 tool=1 105,595]
joystick X=0.00 Y=0.00 Z=0.00 HAT=0,0
touch UP index=0 $t [id=0 tool=1 105,595]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"
stored editor 'key_mapping = "true"'
stored editor 'key_layout = "21:43 MOUSE_LEFT@0.25,0.2442 STICK:DPAD_UP,DPAD_LEFT,DPAD_DOWN,DPAD_RIGHT,PAD_RIGHT@0.5,0.5,0.25 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.25,0.75,0.12 LOOK:L,1.1@0.7,0.45,0.25"'
if grep -q 'size menu Rotate\|(rotate)' "$root/editor.log"; then
    echo "FAIL: editor: Rotate turned a window its key mapping locks:" >&2
    grep '^I/droiduin: window' "$root/editor.log" >&2
    exit 1
fi
exec 3>&-

# 5. Mouse-look, in a headless KWin.
if ! command -v kwin_wayland > /dev/null || ! command -v qdbus6 > /dev/null; then
    echo "ok: keystick (the joystick by keys and by a controller's stick, the hat as keys, two joysticks at once, an inverted stick, the look by a controller's stick, the editor's joysticks, their options and mouse-look; mouse-look itself skipped: no kwin_wayland or qdbus6)"
    exit 0
fi
# KWin's virtual output takes shm buffers.
export DROIDUIN_RENDERER=raster DROIDUIN_CAPTION=off
k=$PWD/$root/kwin
mkdir -p "$k/home" "$k/config" "$k/data" "$k/cache" "$k/state"
rt=/run/user/$(id -u)/droiduin-ks.$$
mkdir -m 700 "$rt"
bus_out=$(dbus-daemon --config-file=tests/hub/bus.conf --print-address=1 --print-pid=1 --fork)
bus=$(echo "$bus_out" | sed -n 1p)
buspid=$(echo "$bus_out" | sed -n 2p)
kpid=""
ipid=""
apid=""
cleanup() {
    exec 4>&- 2> /dev/null || true
    for p in $apid $ipid $kpid; do kill "$p" 2> /dev/null || true; done
    for p in $apid $ipid $kpid; do wait "$p" 2> /dev/null || true; done
    kill "$buspid" 2> /dev/null || true
    rm -rf "$rt"
}
trap cleanup EXIT
env -i PATH="$PATH" HOME="$k/home" XDG_CONFIG_HOME="$k/config" \
    XDG_DATA_HOME="$k/data" XDG_CACHE_HOME="$k/cache" XDG_STATE_HOME="$k/state" \
    XDG_RUNTIME_DIR="$rt" DBUS_SESSION_BUS_ADDRESS="$bus" \
    DBUS_SYSTEM_BUS_ADDRESS=unix:path=/nonexistent KWIN_COMPOSE=Q \
    KWIN_WAYLAND_NO_PERMISSION_CHECKS=1 \
    timeout 600 kwin_wayland --virtual --no-lockscreen --no-global-shortcuts --socket wl \
    --width 1280 --height 900 > "$k/kwin.log" 2>&1 &
kpid=$!
for _ in $(seq 100); do [ -S "$rt/wl" ] && break; sleep 0.1; done
[ -S "$rt/wl" ] || { echo "FAIL: KWin did not start:" >&2; cat "$k/kwin.log" >&2; exit 1; }

log=$root/look.log
fail() {
    echo "FAIL: look: $1; the app saw:" >&2
    grep '^D/KeyTap: ' "$log" >&2
    grep '^I/droiduin: window\|^E/' "$log" | tail -20 >&2
    exit 1
}
# wait_for <file> <regex>: up to 60 s.
wait_for() {
    for _ in $(seq 600); do grep -q "$2" "$1" 2> /dev/null && return 0; sleep 0.1; done
    fail "no line $2 in $1"
}
# wait_count <regex> <n>: until the app's log has <n> lines matching, up to 10 s.
wait_count() {
    for _ in $(seq 100); do [ "$(grep -c "$1" "$log" || true)" = "$2" ] && return 0; sleep 0.1; done
    fail "wanted $2 lines of $1"
}
# The input device first, so the app's seat has a pointer and a keyboard from the start.
mkfifo "$k/input"
target/debug/kwin-input "$rt/wl" < "$k/input" > "$k/input.log" 2>&1 &
ipid=$!
exec 4> "$k/input"
wait_for "$k/input.log" '^ready$'
send() { printf '%s\n' "$@" >&4; }
# key <evdev code>: a press and release.
key() { send "key $1 1" "key $1 0" "wait 50"; }
KEY_ESC=1 KEY_Q=16 KEY_E=18 KEY_LEFTCTRL=29 KEY_GRAVE=41 KEY_LEFTSHIFT=42
BTN_LEFT=272 BTN_RIGHT=273 BTN_MIDDLE=274
# kwin <name> <script>: runs a KWin script on the app's window (`w`).
kwin() {
    printf 'for (const w of workspace.windowList()) if (w.normalWindow) { %s }\n' "$2" \
        > "$k/$1.js"
    qdbus6 --bus "$bus" org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript \
        "$k/$1.js" "$1" > /dev/null
    qdbus6 --bus "$bus" org.kde.KWin /Scripting org.kde.kwin.Scripting.start > /dev/null
}

# A square layout: mouse-look anchored on the center, twice the mouse's travel, with a
# quarter of the side as its reach; the left button and E are fingers, and the middle button
# plays a macro of one tap.
prefix look "$app\nkey_mapping = \"true\"\nkey_layout = \"1:1 MOUSE_LEFT@0.25,0.75 E@0.75,0.75 LOOK:GRAVE,2@0.5,0.5,0.25 MACRO:MOUSE_MIDDLE@tap(0.25,0.25,50)\"\n"
XDG_RUNTIME_DIR="$rt" WAYLAND_DISPLAY=wl DBUS_SESSION_BUS_ADDRESS="$bus" \
    DROIDUIN_ROOT="$root/look/prefix" timeout 300 target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 "$apk" > "$log" 2>&1 &
apid=$!
wait_for "$log" '^D/KeyTap: size '
size=$(sed -n 's/^D\/KeyTap: size \([0-9]*\)x\([0-9]*\)$/\1 \2/p' "$log" | tail -1)
w=${size% *}
[ "$w" = "${size#* }" ] && [ $((w % 8)) = 0 ] || fail "the content is $size, not a square of whole eighths"
# The anchor, the reach, and the fingers' points.
c=$((w / 2)) r=$((w / 4)) q=$((w / 4)) tq=$((w * 3 / 4))
# KWin centers the window on the 1280x900 output: the pointer goes onto it.
send "abs 640 450" "wait 300"

# A mouse button held as mouse-look starts was the app's press: its release is the app's
# too, though the pointer is mouse-look's by then.
send "button $BTN_LEFT 1"
wait_for "$log" '^D/KeyTap: touch DOWN index=0 source=0x2002 '
key $KEY_GRAVE
wait_for "$log" '^I/droiduin: window 0: mouse look on$'
send "button $BTN_LEFT 0"
wait_for "$log" '^D/KeyTap: touch UP index=0 source=0x2002 '
# 10 right and 5 up, twice over.
send "rel 10 -5"
wait_for "$log" "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 $((c + 20)),$((c - 10)).$"
# The left button is a finger at its point; the right one is bound to nothing.
send "button $BTN_LEFT 1" "button $BTN_LEFT 0" "button $BTN_RIGHT 1" "button $BTN_RIGHT 0"
wait_for "$log" '^D/KeyTap: touch POINTER_UP index=1 '
key $KEY_E
wait_count '^D/KeyTap: touch POINTER_UP index=1 ' 2
# The middle button plays its macro: a tap, lifted by itself.
send "button $BTN_MIDDLE 1" "button $BTN_MIDDLE 0"
wait_count '^D/KeyTap: touch POINTER_UP index=1 ' 3
# Out of reach (the reach less 10 px more to the right): from the anchor again.
send "rel $(((r - 10) / 2)) 0"
wait_for "$log" "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 $((c + r - 10)),$c.$"
# A pause, and the next motion starts from the anchor too.
send "wait 500" "rel 0 4"
wait_for "$log" "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 $c,$((c + 8)).$"
# The toggle key again: the finger lifts, and the mouse is a mouse.
key $KEY_GRAVE
wait_for "$log" '^I/droiduin: window 0: mouse look off$'
send "rel 7 7" "wait 200" "button $BTN_LEFT 1" "button $BTN_LEFT 0"
wait_count '^D/KeyTap: touch UP index=0 source=0x2002 ' 2
# Ctrl+Shift+Esc ends it; the Esc is not the app's (its modifiers are, as any are).
key $KEY_GRAVE
wait_count '^I/droiduin: window 0: mouse look on$' 2
send "rel 5 0"
wait_count "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 $((c + 10)),$c.$" 1
send "key $KEY_LEFTCTRL 1" "key $KEY_LEFTSHIFT 1" "key $KEY_ESC 1" "key $KEY_ESC 0" \
    "key $KEY_LEFTSHIFT 0" "key $KEY_LEFTCTRL 0"
wait_count '^I/droiduin: window 0: mouse look off$' 2
# The window losing the keyboard ends it.
key $KEY_GRAVE
wait_count '^I/droiduin: window 0: mouse look on$' 3
send "rel 0 -5"
wait_count "^D/KeyTap: touch MOVE index=0 $t .id=0 tool=1 $c,$((c - 10)).$" 1
kwin minimize 'w.minimized = true;'
wait_count '^I/droiduin: window 0: mouse look off$' 3
kwin restore 'w.minimized = false; workspace.activeWindow = w;'
wait_for "$log" '^I/droiduin: window 0: visible$'
# Back with the keyboard, it is not on again unasked.
send "abs 640 450" "wait 300" "rel 3 3" "wait 300"
key $KEY_Q
wait_for "$log" '^D/KeyTap: done$'
for _ in $(seq 100); do kill -0 "$apid" 2> /dev/null || break; sleep 0.1; done
gaps look "$log"
m="touch MOVE index=0 $t"
same look "touch DOWN index=0 source=0x2002 buttons=0 [id=0 tool=1 at the pointer]
touch UP index=0 source=0x2002 buttons=0 [id=0 tool=1 at the pointer]
touch DOWN index=0 $t [id=0 tool=1 $c,$c]
$m [id=0 tool=1 $((c + 20)),$((c - 10))]
touch POINTER_DOWN index=1 $t [id=0 tool=1 $((c + 20)),$((c - 10))] [id=1 tool=1 $q,$tq]
touch POINTER_UP index=1 $t [id=0 tool=1 $((c + 20)),$((c - 10))] [id=1 tool=1 $q,$tq]
touch POINTER_DOWN index=1 $t [id=0 tool=1 $((c + 20)),$((c - 10))] [id=1 tool=1 $tq,$tq]
touch POINTER_UP index=1 $t [id=0 tool=1 $((c + 20)),$((c - 10))] [id=1 tool=1 $tq,$tq]
touch POINTER_DOWN index=1 $t [id=0 tool=1 $((c + 20)),$((c - 10))] [id=1 tool=1 $q,$q]
touch POINTER_UP index=1 $t [id=0 tool=1 $((c + 20)),$((c - 10))] [id=1 tool=1 $q,$q]
touch UP index=0 $t [id=0 tool=1 $((c + 20)),$((c - 10))]
touch DOWN index=0 $t [id=0 tool=1 $c,$c]
$m [id=0 tool=1 $((c + r - 10)),$c]
touch UP index=0 $t [id=0 tool=1 $((c + r - 10)),$c]
touch DOWN index=0 $t [id=0 tool=1 $c,$c]
$m [id=0 tool=1 $c,$((c + 8))]
touch UP index=0 $t [id=0 tool=1 $c,$((c + 8))]
touch DOWN index=0 source=0x2002 buttons=0 [id=0 tool=1 at the pointer]
touch UP index=0 source=0x2002 buttons=0 [id=0 tool=1 at the pointer]
touch DOWN index=0 $t [id=0 tool=1 $c,$c]
$m [id=0 tool=1 $((c + 10)),$c]
key down KEYCODE_CTRL_LEFT repeat=0
key down KEYCODE_SHIFT_LEFT repeat=0
touch UP index=0 $t [id=0 tool=1 $((c + 10)),$c]
key up KEYCODE_SHIFT_LEFT
key up KEYCODE_CTRL_LEFT
touch DOWN index=0 $t [id=0 tool=1 $c,$c]
$m [id=0 tool=1 $c,$((c - 10))]
touch UP index=0 $t [id=0 tool=1 $c,$((c - 10))]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"

# 6. Mouse look tried out over the editor, with Droiduin's title bar for its Input menu
# (the button 98 px from the window's right edge; Edit key mapping… 60 px left of it, at
# y 251). KWin's script puts the window at (100,100).
log=$root/trylook.log
prefix trylook "$app\nkey_mapping = \"true\"\nkey_layout = \"1:1 MOUSE_LEFT@0.25,0.75 E@0.75,0.75 LOOK:GRAVE,2@0.5,0.5,0.25\"\n"
XDG_RUNTIME_DIR="$rt" WAYLAND_DISPLAY=wl DBUS_SESSION_BUS_ADDRESS="$bus" \
    DROIDUIN_CAPTION=always DROIDUIN_ROOT="$root/trylook/prefix" timeout 300 \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 "$apk" \
    > "$log" 2>&1 &
apid=$!
wait_for "$log" '^D/KeyTap: size '
w=$(sed -n 's/^D\/KeyTap: size \([0-9]*\)x.*/\1/p' "$log" | tail -1)
kwin place 'w.frameGeometry = {x: 100, y: 100, width: w.width, height: w.height};'
sleep 1
send "abs $((100 + w - 98)) 120" "wait 200" "button $BTN_LEFT 1" "button $BTN_LEFT 0"
wait_for "$log" 'input menu open'
sleep 0.5
send "abs $((100 + w - 158)) 351" "wait 200" "button $BTN_LEFT 1" "button $BTN_LEFT 0"
wait_for "$log" 'key mapping editor open$'
send "abs $((100 + w / 2)) $((140 + w / 4))" "wait 300"
# The look's key with nothing selected: the pointer locks, and the mouse and its bound
# button are the editor's to show.
key $KEY_GRAVE
wait_for "$log" '^I/droiduin: window 0: mouse look on$'
send "rel 10 -5" "wait 100" "button $BTN_LEFT 1" "wait 100" "button $BTN_LEFT 0" "wait 300"
key $KEY_GRAVE
wait_for "$log" '^I/droiduin: window 0: mouse look off$'
# On again, and the editor's end ends it.
key $KEY_GRAVE
wait_count '^I/droiduin: window 0: mouse look on$' 2
key $KEY_ESC
wait_for "$log" 'key mapping saved: 1:1 MOUSE_LEFT@0.25,0.75 E@0.75,0.75 LOOK:GRAVE,2@0.5,0.5,0.25$'
wait_count '^I/droiduin: window 0: mouse look off$' 2
send "wait 300"
key $KEY_Q
wait_for "$log" '^D/KeyTap: done$'
for _ in $(seq 100); do kill -0 "$apid" 2> /dev/null || break; sleep 0.1; done
gaps trylook "$log"
# Nothing of it reached the app, and nothing was bound.
same trylook "key down KEYCODE_Q repeat=0
key up KEYCODE_Q"

echo "ok: keystick (the joystick by keys, eight directions and a tap beside it, and by a controller's stick, at rest for the app; the hat as keys; two joysticks are two fingers, and an inverted stick pushes the other way; the look's controller stick drags its finger at its speed, starts over out of reach and lifts at rest; the editor adds, moves, sizes and binds the joystick and mouse-look and a mouse button, adds a second joystick and sets its controller stick and inverted axis, Rotate off under the lock; mouse-look locks the pointer, drags from the anchor, starts over out of reach and after a pause, taps bound buttons and keys, plays a button's macro, leaves a held button's release to the app, and ends by its key, Ctrl+Shift+Esc and focus loss; tried out over the editor it locks the pointer and reaches the app with nothing)"
