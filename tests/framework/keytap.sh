#!/bin/sh
# End-to-end key mapping test (key-to-tap), under tools/wl-inject's headless cage (420x900,
# density 1, Droiduin's title bar on: the content is 420x860 below the 40 px bar). The keytap
# test APK logs every touch, key and size it gets. No real input device is used: keys come
# from wl-inject, and the game controller is a FIFO in a directory the test hook
# DROIDUIN_TEST_GAMEPADS stands in for /dev/input (as tests/framework/gamepad.sh).
#
# 1. taps: with a stored layout and Key mapping on, a bound key is a finger at its point
#    (DOWN and UP from the touchscreen, tool finger, at the layout's fractions of the
#    content); two held keys are two pointers of one gesture (POINTER_DOWN, POINTER_UP, ids
#    0 and 1); a held key makes one finger however long it repeats; a bound game controller
#    button is a finger too; no bound key ever reaches onKeyDown, an unbound one does, and
#    the mouse still clicks as a mouse.
# 2. editor: "Edit key mapping…" in the title bar's Input menu opens the editor over the app
#    (a held key lights its marker there, and nothing of it reaches the app),
#    which gets no input meanwhile: clicks add markers, keys bind them, a drag moves one,
#    Delete removes the selected one, and Escape saves the layout with the content's ratio and
#    turns Key mapping on (stored in permissions.toml; the window is locked to the ratio). The
#    saved keys then tap their points, and "Show keys while playing" draws them over the app.
# 3. ratio: a layout saved at 1:1 locks the window to it (the content is 420x420,
#    letterboxed in the forced window); the menu's Key mapping off gives the app its own
#    size mode's shape back (420x860) and its keys; turning it on again in the settings file,
#    as the Hub does, locks the running app again without a restart.
# The layout format, the editor's rules and the menu are unit-tested (crates/settings
# keymap, crates/droiduin display/keymap and display/caption/menu).
set -eu
cd "$(dirname "$0")/../.."
ulimit -c 0
# Detailed logs: the steps wait for Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/keytap/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/keytap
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
        -J-Ddroiduin.density=1 "$apk" || {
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

# prefix NAME PERMISSIONS: a fresh prefix with this permissions.toml.
prefix() {
    mkdir -p "$root/$1/prefix/data/system"
    printf '%b' "$2" > "$root/$1/prefix/data/system/permissions.toml"
}

# got NAME: what the app logged in run NAME, without its sizes.
got() {
    grep '^D/KeyTap: ' "$root/$1.log" | sed 's/^D\/KeyTap: //' | grep -v '^size \|^done$' || true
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

# An Xbox 360 pad as xpad reports it; its FIFO stays open here so the app never sees its end.
cat > "$dev/event0.caps" << 'CAPS'
name Microsoft X-Box 360 pad
uniq
id 3 45e 28e 114
key 130 131 133 134 136 137 13a 13b 13c 13d 13e
abs 0 -32768 32767 16 128 0
abs 1 -32768 32767 16 128 0
CAPS
mkfifo "$dev/event0"
exec 3<> "$dev/event0"
# pad.py <code> <value>: one button event (evdev EV_KEY) and its SYN_REPORT.
cat > "$root/pad.py" << PAD
import struct, sys
with open("$dev/event0", "wb") as f:
    f.write(struct.pack("qqHHi", 0, 0, 1, int(sys.argv[1], 0), int(sys.argv[2])))
    f.write(struct.pack("qqHHi", 0, 0, 0, 0, 0))
PAD

t='source=0x1002 buttons=0'

# 1. A stored layout: A at (105,430), S at (315,215), the pad's A button at (210,645).
cat > "$root/taps.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait-log "^I/droiduin: game controller 1: "
wait 300
key a
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 105,430.$"
keydown a
keydown s
wait-log "^D/KeyTap: touch POINTER_DOWN index=1 "
keyup a
keyup s
wait-log "^D/KeyTap: touch UP index=0 $t .id=1 tool=1 315,215.$"
hold s 1500
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 315,215.$"
run python3 -I $root/pad.py 0x130 1
wait-log "^D/KeyTap: touch DOWN index=0 $t .id=0 tool=1 210,645.$"
run python3 -I $root/pad.py 0x130 0
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,645.$"
key b
wait-log "^D/KeyTap: key up KEYCODE_B$"
click 100 140
wait-log "^D/KeyTap: touch UP index=0 source=0x2002 "
key q
wait-exit 30000
STEPS
prefix taps "$app\nkey_mapping = \"true\"\nkey_layout = \"21:43 A@0.25,0.5 S@0.75,0.25 BUTTON_A@0.5,0.75\"\n"
run taps
same taps "touch DOWN index=0 $t [id=0 tool=1 105,430]
touch UP index=0 $t [id=0 tool=1 105,430]
touch DOWN index=0 $t [id=0 tool=1 105,430]
touch POINTER_DOWN index=1 $t [id=0 tool=1 105,430] [id=1 tool=1 315,215]
touch POINTER_UP index=0 $t [id=0 tool=1 105,430] [id=1 tool=1 315,215]
touch UP index=0 $t [id=1 tool=1 315,215]
touch DOWN index=0 $t [id=0 tool=1 315,215]
touch UP index=0 $t [id=0 tool=1 315,215]
touch DOWN index=0 $t [id=0 tool=1 210,645]
touch UP index=0 $t [id=0 tool=1 210,645]
key down KEYCODE_B repeat=0
key up KEYCODE_B
touch DOWN index=0 source=0x2002 buttons=0 [id=0 tool=1 100,100]
touch UP index=0 source=0x2002 buttons=0 [id=0 tool=1 100,100]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"
grep -q '^I/droiduin: window 0: size mode .*, lock Ratio(Ratio { w: 21, h: 43 })$' "$root/taps.log" || {
    echo "FAIL: taps: the window did not open locked to the layout's ratio" >&2
    grep '^I/droiduin: window' "$root/taps.log" >&2
    exit 1
}

# 2. The editor, from the Input menu (its button at (322,20); Edit key mapping… at (200,251),
# Show keys while playing at (200,219)). Content y is the output's less the 40 px bar; the
# pixels checked in the editor are on its toolbar's Done button (Droiduin's orange) and on
# the markers of A at (210,240) and S at (315,640), 15 px above their centers: orange while
# their key is held, the marker's dark disc after. A held with its own marker selected
# binds it again, which changes nothing.
cat > "$root/editor.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait 300
click 322 20
wait-log "input menu open"
wait 300
screenshot $root/menu.png
click 200 251
wait-log "key mapping editor open$"
wait 300
click 105 470
key a
click 315 640
key s
click 210 800
key d
click 210 800
key Delete
drag 105 470 210 240
keydown a
wait 300
expect-pixel 210 225 #f5a63b 8
keyup a
wait 300
expect-pixel 210 225 #16191b 8
keydown s
wait 300
screenshot $root/editor.png
expect-pixel 315 625 #f5a63b 8
expect-pixel 210 225 #16191b 8
expect-pixel 330 80 #f5a63b 8
keyup s
wait 300
expect-pixel 315 625 #16191b 8
key Escape
wait-log "key mapping saved: 21:43 A@0.5,0.2326 S@0.75,0.6977$"
wait-log "^I/droiduin: window 0: lock Ratio.Ratio . w: 21, h: 43 .. .key mapping.$"
wait 300
key a
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,200.$"
key s
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 315,600.$"
click 322 20
wait-log "input menu open"
wait 300
click 200 219
wait-log "input menu KeyHints.true.$"
wait 500
screenshot $root/hints.png
expect-pixel 196 250 #1c3146 8
expect-pixel 100 700 #204060 2
key q
wait-exit 30000
STEPS
prefix editor ''
run editor
# Nothing of the editing reached the app: only the saved keys' taps, then Q.
same editor "touch DOWN index=0 $t [id=0 tool=1 210,200]
touch UP index=0 $t [id=0 tool=1 210,200]
touch DOWN index=0 $t [id=0 tool=1 315,600]
touch UP index=0 $t [id=0 tool=1 315,600]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"
stored editor 'key_mapping = "true"'
stored editor 'key_hints = "true"'
stored editor 'key_layout = "21:43 A@0.5,0.2326 S@0.75,0.6977"'

# 3. The ratio lock: on at launch, off from the Input menu (Key mapping at (200,187)), on again
# from outside as the Hub writes it.
on="$app\nkey_mapping = \"true\"\nkey_layout = \"1:1 A@0.5,0.5\"\n"
cat > "$root/hub.sh" << HUB
printf '%b' '$on' > $root/ratio/prefix/data/system/permissions.toml.new
mv $root/ratio/prefix/data/system/permissions.toml.new $root/ratio/prefix/data/system/permissions.toml
HUB
cat > "$root/ratio.steps" << STEPS
wait-log "^D/KeyTap: size 420x420$" 30000
wait 300
key a
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,210.$"
click 322 20
wait-log "input menu open"
wait 300
click 200 187
wait-log "input menu KeyMapping.false.$"
wait-log "^D/KeyTap: size 420x860$"
wait 300
key a
wait-log "^D/KeyTap: key up KEYCODE_A$"
run sh $root/hub.sh
wait-log "^D/KeyTap: size 420x420$"
wait 300
key a
wait-log "^D/KeyTap: touch UP index=0 $t .id=0 tool=1 210,210.$"
key q
wait-exit 30000
STEPS
prefix ratio "$on"
run ratio
same ratio "touch DOWN index=0 $t [id=0 tool=1 210,210]
touch UP index=0 $t [id=0 tool=1 210,210]
key down KEYCODE_A repeat=0
key up KEYCODE_A
touch DOWN index=0 $t [id=0 tool=1 210,210]
touch UP index=0 $t [id=0 tool=1 210,210]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"
exec 3>&-

echo "ok: keytap (bound keys and a controller button as fingers, two held keys as two pointers, no repeats, unbound keys and the mouse unchanged; the editor adds, binds, moves, deletes and saves, and the app gets no input under it; hints; the window locked to the layout's ratio, off from the menu and on again from the settings file)"
