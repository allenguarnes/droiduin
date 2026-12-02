#!/bin/sh
# End-to-end key mapping test of the gestures: swipes, the pinch and macros. The keytap test
# APK logs every touch (with its time here), key, wheel turn and size it gets. No real input
# device is used: keys, the wheel and the pointer come from wl-inject.
#
# Under tools/wl-inject's headless cage (420x900, density 1, Droiduin's title bar on: the
# content is 420x860 below the 40 px bar):
# 1. play: with a stored layout and Key mapping on,
#    - a swipe's key is one finger going down on A, moving along the line to B and lifting
#      there when its time is up, whatever the key does meanwhile; held (and repeating), it
#      swipes once; beside a held tap key it is a second pointer;
#    - a pinch key held is two fingers either side of the center, as far from it as each
#      other (DOWN, POINTER_DOWN), spreading or closing at a steady speed, resting at the
#      end of the way and lifting when the key comes up (POINTER_UP, UP); Ctrl and the wheel
#      move them a notch at a time and they lift when the wheel rests, while the wheel alone
#      still scrolls the app;
#    - a macro's key plays its steps in order with its waits, once: a second press while it
#      plays is ignored, and one after it ended plays it again.
# 2. editor: the Swipe button and a drag draw a swipe, + lengthens it and a key binds it;
#    the Pinch button adds the pinch and two keys bind it; the Macro button records clicks
#    and a drag with their timing, Undo takes back a step, Stop ends it and a key binds it.
#    Nothing of it reaches the app. Escape saves it all, and the saved swipe plays.
# 3. hints: "Show keys while playing" draws every kind of control over the app: a tap, the
#    joystick, mouse-look's anchor, a swipe, the pinch and a macro (pixel checks).
# The format, the fingers' timing and geometry and the editor's rules are unit-tested
# (crates/settings keymap, crates/droiduin display/keymap). The mouse-look parts (a mouse
# button as a gesture's trigger) need a pointer lock: tests/framework/keystick.sh.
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

root=target/framework-tests/keygesture
rm -rf "$root" && mkdir -p "$root"
apk=tests/apks/keytap/build/keytap.apk
app='[app."com.example.keytap"]'

# run NAME: runs the APK in prefix $root/NAME with the steps in $root/NAME.steps.
run() {
    log=$root/$1.log
    target/debug/wl-inject --size 420x900 --log "$log" \
        --script "$root/$1.steps" -- env DROIDUIN_CAPTION=always \
        DROIDUIN_ROOT="$root/$1/prefix" target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.density=1 -J-Dkeytap.timing=1 "$apk" || {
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

# outline NAME: got NAME without the fingers' moves and the events' times: which fingers
# went down and up, where, in what order.
outline() {
    got "$1" | grep -v '^touch MOVE ' | sed 's/ t=[0-9]*$//'
}

# same NAME WANT: the outline of run NAME is exactly WANT.
same() {
    if [ "$(outline "$1")" != "$2" ]; then
        echo "FAIL: $1: the app saw:" >&2
        outline "$1" >&2
        echo "wanted:" >&2
        echo "$2" >&2
        exit 1
    fi
}

t='source=0x1002 buttons=0'

# 1. A stored layout: E taps (105,645); J swipes from (210,645) up to (210,215) in 150 ms;
# the pinch is around (210,430) with a radius of 105 px (its fingers 42 to 105 px either
# side), on Z and X and Ctrl+wheel; M plays a tap at (105,215) for 60 ms, 200 ms later a
# swipe from (105,430) to (315,430) in 100 ms, and 100 ms later a tap at (315,215) for 40 ms.
macro='tap(0.25,0.25,60);wait(200);swipe(0.25,0.5,0.75,0.5,100);wait(100);tap(0.75,0.25,40)'
cat > "$root/play.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait 300
key j
wait 400
keydown e
hold j 1500
wait 200
keyup e
wait 200
hold z 500
wait 200
hold x 500
wait 200
keydown Control_L
scroll 210 400 0 -1
wait 50
scroll 210 400 0 -1
wait 500
scroll 210 400 0 1
wait 500
keyup Control_L
scroll 210 400 0 -1
wait 300
key m
wait 150
key m
wait 700
key m
wait 800
key q
wait-exit 30000
STEPS
prefix play "$app\nkey_mapping = \"true\"\nkey_layout = \"21:43 E@0.25,0.75 SWIPE:J@0.5,0.75,0.5,0.25,150 PINCH:Z,X,CTRL_WHEEL@0.5,0.5,0.25 MACRO:M@$macro\"\n"
run play
p0='[id=0 tool=1'
p1='[id=1 tool=1'
play_macro="touch DOWN index=0 $t $p0 105,215]
touch UP index=0 $t $p0 105,215]
touch DOWN index=0 $t $p0 105,430]
touch UP index=0 $t $p0 315,430]
touch DOWN index=0 $t $p0 315,215]
touch UP index=0 $t $p0 315,215]"
same play "touch DOWN index=0 $t $p0 210,645]
touch UP index=0 $t $p0 210,215]
touch DOWN index=0 $t $p0 105,645]
touch POINTER_DOWN index=1 $t $p0 105,645] $p1 210,645]
touch POINTER_UP index=1 $t $p0 105,645] $p1 210,215]
touch UP index=0 $t $p0 105,645]
touch DOWN index=0 $t $p0 168,430]
touch POINTER_DOWN index=1 $t $p0 168,430] $p1 252,430]
touch POINTER_UP index=1 $t $p0 105,430] $p1 315,430]
touch UP index=0 $t $p0 105,430]
touch DOWN index=0 $t $p0 105,430]
touch POINTER_DOWN index=1 $t $p0 105,430] $p1 315,430]
touch POINTER_UP index=1 $t $p0 168,430] $p1 252,430]
touch UP index=0 $t $p0 168,430]
key down KEYCODE_CTRL_LEFT repeat=0
touch DOWN index=0 $t $p0 168,430]
touch POINTER_DOWN index=1 $t $p0 168,430] $p1 252,430]
touch POINTER_UP index=1 $t $p0 143,430] $p1 277,430]
touch UP index=0 $t $p0 143,430]
touch DOWN index=0 $t $p0 105,430]
touch POINTER_DOWN index=1 $t $p0 105,430] $p1 315,430]
touch POINTER_UP index=1 $t $p0 118,430] $p1 302,430]
touch UP index=0 $t $p0 118,430]
key up KEYCODE_CTRL_LEFT
scroll 1
$play_macro
$play_macro
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"
# The moves and the timing.
got play > "$root/play.txt"
python3 -I - "$root/play.txt" << 'CHECK' || exit 1
import re, sys

events = []
for line in open(sys.argv[1]):
    m = re.match(r"touch (\w+) index=(\d) \S+ \S+ (.*) t=(\d+)$", line)
    if m:
        points = [(int(x), int(y)) for x, y in re.findall(r" (\d+),(\d+)\]", " " + m[3])]
        events.append((m[1], points, int(m[4])))

def fail(why):
    sys.exit("FAIL: play: " + why)

# The gestures: from each DOWN to its UP.
gestures, at = [], None
for i, (action, _, _) in enumerate(events):
    if action == "DOWN":
        at = i
    elif action == "UP":
        gestures.append(events[at:i + 1])
if len(gestures) != 12:
    fail("%d gestures, not 12" % len(gestures))

def took(g):
    return g[-1][2] - g[0][2]

def within(what, ms, least, most):
    if not least <= ms <= most:
        fail("%s took %d ms, not %d..%d" % (what, ms, least, most))

# The swipe: straight up the line, never back, a move every frame or so, in its 150 ms.
swipe = gestures[0]
moves = [p[0] for a, p, _ in swipe if a == "MOVE"]
if len(moves) < 6:
    fail("the swipe had %d moves" % len(moves))
if any(x != 210 for x, _ in moves) or [y for _, y in moves] != sorted((y for _, y in moves), reverse=True):
    fail("the swipe left its line: %s" % moves)
gaps = [b[2] - a[2] for a, b in zip(swipe, swipe[1:-1])]
if max(gaps) > 40:
    fail("the swipe stood still for %d ms" % max(gaps))
within("the swipe", took(swipe), 150, 175)
# Held with a tap beside it: one swipe, as long.
both = gestures[1]
swiped = [e for e in both if len(e[1]) == 2]
within("the swipe beside a tap", swiped[-1][2] - swiped[0][2], 150, 175)

# The pinch: the two fingers as far from the center as each other once both have moved,
# spreading (or closing) all the way, never back.
def spans(g):
    out = []
    for action, points, _ in g:
        if len(points) == 2:
            (x0, y0), (x1, y1) = points
            if y0 != 430 or y1 != 430:
                fail("a pinch finger left the line: %s" % points)
            out.append((210 - x0, x1 - 210))
    return out

for n, wider in ((2, True), (3, False), (4, True), (5, False)):
    s = spans(gestures[n])
    # Each finger moves by itself: every other event has them symmetric (within a rounded
    # px).
    if sum(1 for a, b in s if abs(a - b) <= 1) < len(s) // 2:
        fail("pinch %d is lopsided: %s" % (n, s))
    widths = [a + b for a, b in s]
    if widths != sorted(widths, reverse=not wider):
        fail("pinch %d went back: %s" % (n, widths))
# Z held 500 ms: the whole way (63 px a side) in 300 ms, then at rest.
z = [e for e in gestures[2] if e[0] == "MOVE"]
within("the pinch's way", z[-1][2] - gestures[2][0][2], 290, 360)
within("the held pinch", took(gestures[2]), 480, 600)
# Two notches of the wheel 50 ms apart, lifted 200 ms after the second.
within("the wheel's pinch", took(gestures[4]), 230, 330)

# The macro, both times: 60 ms tap, 200 ms wait, 100 ms swipe, 100 ms wait, 40 ms tap.
for n in (6, 9):
    tap, swipe, last = gestures[n:n + 3]
    start = tap[0][2]
    for what, got, want in (
        ("tap", took(tap), 60),
        ("swipe start", swipe[0][2] - start, 260),
        ("swipe", took(swipe), 100),
        ("second tap start", last[0][2] - start, 460),
        ("second tap", took(last), 40),
    ):
        within("the macro's " + what, got, want, want + 25)
    line = [p[0] for a, p, _ in swipe if a == "MOVE"]
    if len(line) < 4 or any(y != 430 for _, y in line) or [x for x, _ in line] != sorted(x for x, _ in line):
        fail("the macro's swipe left its line: %s" % line)
# The press 150 ms into the first run started nothing: the second run began after the first
# ended (500 ms long), by the third press 850 ms after the first.
within("the second run's start", gestures[9][0][2] - gestures[6][0][2], 800, 1100)
CHECK
grep -q '^I/droiduin: window 0: M still plays: ignored$' "$root/play.log" || {
    echo "FAIL: play: the press while the macro played was not ignored" >&2
    exit 1
}

# 2. The editor, from the menu (its button at (300,20); Edit key mapping… at (200,685)).
# Content y is the output's less the 40 px bar. The buttons down the right edge: Done (and
# Stop) at (372,68), Joystick (and Undo) at (356,106), Swipe at (356,178), Pinch at
# (356,214), Macro at (356,250). The swipe is drawn from (210,700) to (210,300); its + is
# at (240,740). The macro: a click at (105,255), a drag from (105,470) to (315,470), a click
# at (315,255) that Undo takes back.
cat > "$root/editor.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait 300
click 300 20
wait-log "size menu open"
wait 300
click 200 685
wait-log "key mapping editor open$"
wait 300
click 356 178
drag 210 700 210 300
click 240 740
key j
click 356 214
key z
key x
click 356 250
wait 200
click 105 255
wait 300
drag 105 470 315 470 300
wait 200
click 315 255
wait 200
screenshot $root/recording.png
click 356 106
click 372 68
wait 200
screenshot $root/editor.png
key m
key Escape
wait-log "key mapping saved: 21:43 SWIPE:J@0.5,0.7674,0.5,0.3023,175 PINCH:Z,X,CTRL_WHEEL@0.5,0.5,0.3 MACRO:M@tap.0.25,0.25,[0-9]*.;wait.[0-9]*.;swipe.0.25,0.5,0.75,0.5,[0-9]*.$"
wait-log "^I/droiduin: window 0: lock Ratio.Ratio . w: 21, h: 43 .. .key mapping.$"
wait 300
key j
wait 500
key q
wait-exit 30000
STEPS
prefix editor ''
run editor
# Nothing of the editing reached the app: only the saved swipe, then Q.
same editor "touch DOWN index=0 $t $p0 210,660]
touch UP index=0 $t $p0 210,260]
key down KEYCODE_Q repeat=0
key up KEYCODE_Q"
grep -qxF 'key_mapping = "true"' "$root/editor/prefix/data/system/permissions.toml" || {
    echo "FAIL: editor: the mapping is not on in permissions.toml" >&2
    exit 1
}
# The recorded timing: the drag took about its 300 ms, 300 ms after the first click.
saved=$(sed -n 's/^key_layout = "\(.*\)"$/\1/p' "$root/editor/prefix/data/system/permissions.toml")
python3 -I - "$saved" << 'CHECK' || exit 1
import re, sys
m = re.search(r"MACRO:M@tap\(0\.25,0\.25,(\d+)\);wait\((\d+)\);swipe\(0\.25,0\.5,0\.75,0\.5,(\d+)\)$", sys.argv[1])
if not m:
    sys.exit("FAIL: editor: the stored macro is not the recorded one: " + sys.argv[1])
tap, wait, swipe = map(int, m.groups())
if not (20 <= tap <= 200 and 280 <= wait <= 500 and 280 <= swipe <= 450):
    sys.exit("FAIL: editor: the macro's timing is not the recording's: tap %d, wait %d, swipe %d" % (tap, wait, swipe))
CHECK

# 3. Hints over the running app (#204060): every kind of control, each checked on a pixel
# of its own: the tap's disc (E, at (105,147) of the output), the joystick's disc (around
# (105,685)), the anchor's disc ((315,685)), the swipe's line (up from (315,255)), the
# pinch's disc ((210,470)) and the macro's square (around (105,362): its corner, where a
# disc has nothing); and the app untouched beside them.
cat > "$root/hints.steps" << STEPS
wait-log "^D/KeyTap: size 420x860$" 30000
wait 500
screenshot $root/hints.png
expect-pixel 91 158 #1d344b 8
expect-pixel 60 640 #1e3a55 8
expect-pixel 315 668 #1d344b 8
expect-pixel 315 180 #8496a7 24
expect-pixel 210 452 #1d344b 8
expect-pixel 87 345 #1d344b 8
expect-pixel 380 300 #204060 2
key q
wait-exit 30000
STEPS
prefix hints "$app\nkey_mapping = \"true\"\nkey_hints = \"true\"\nkey_layout = \"21:43 E@0.25,0.125 STICK:W,A,S,D@0.25,0.75,0.2 LOOK:GRAVE,1@0.75,0.75,0.2 SWIPE:J@0.75,0.25,0.75,0.0625,150 PINCH:Z,X,WHEEL@0.5,0.5,0.2 MACRO:M@tap(0.25,0.375,50)\"\n"
run hints

echo "ok: keygesture (a swipe from A to B in its time, once per press, beside a tap; the pinch's two fingers by its keys and by Ctrl+wheel, the plain wheel still the app's; a macro's steps in order with its waits, once per press, a press meanwhile ignored; the editor draws a swipe, adds the pinch, records a macro with its timing, undoes a step and saves; hints for every kind of control)"
