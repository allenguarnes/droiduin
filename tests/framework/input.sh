#!/bin/sh
# End-to-end input test over real Wayland input: runs the interactive test APK
# inside a headless cage through tools/wl-inject (1280x720 output, density 1)
# and checks the app's log: a Button click as the very first input, two more clicks, three
# gap-free taps, typed keys, BackSpace, key repeat from a held key, the Button background
# (resting and hovered) in screenshots, the touch trace of the first click (detailed logs),
# and Escape (BACK) finishing the Activity so the app and cage exit 0 with no message sent to
# the quit Looper.
# A second run checks the clipboard against cage's Wayland selection (see the phase below), a
# third clicks links (ClickableSpan, autoLink URL) with detailed logs off (no touch trace), a
# fourth checks OnBackInvokedCallbacks, a fifth selects non-editable selectable text with the
# mouse and keys and copies it (and checks requestFocusFromTouch leaving touch mode), a sixth
# checks that screen wake locks and keep-screen-on put a Wayland idle inhibitor on the window
# (and partial wake locks don't), a seventh sets the cursor from views' pointer icons, an
# eighth scrolls a row of chips by mouse
# drag and Shift+wheel, a ninth releases a (stand-in) Compose pull-to-refresh after a wheel,
# a tenth (headless) feeds an EditText input method edits, an eleventh switches the
# keyboard's layouts and checks the input method's subtypes follow, and a twelfth checks key
# events across windows (canceled releases on focus loss, down times, dialogs closed by keys),
# a thirteenth checks what Enter does in single- and multi-line text fields, a fourteenth
# touches and hovers a scaled, rotated view, and a fifteenth clicks through a video surface
# placed on top of its window, before and after it goes fullscreen, and a sixteenth checks
# that with the app's Touch input switch on the primary button is a finger, and a seventeenth
# that touch motions are batched per frame with every pointer in each MOVE.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/interactive/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/input
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# The Button is 200x56 dp, centred below the status text: at density 1 its
# bounds are [540,358][740,414] (checked against the view dump below).
cat > "$root/steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
# The very first input, right after the first frame, is a click: it lands (no press is taken
# by window focus or touch-mode entry).
click 640 386
wait-log "^D/Input: click 1$"
# Move the pointer off the Button (and let the click's ripple fade) so the screenshot shows
# the resting background, then hover to see the ripple's hover background (20% of colorControlHighlight, faded in over 80 ms).
move 100 100
wait 800
screenshot target/framework-tests/input/before.png
expect-pixel 560 370 #d5d7d6 8
expect-pixel 100 100 #edecf3 8
move 560 370
wait 300
screenshot target/framework-tests/input/hover.png
expect-pixel 560 370 #cdcece 4
click 640 386
wait-log "^D/Input: click 2$"
click 640 386
wait-log "^D/Input: click 3$"
# Back-to-back taps with no gap between press, release and the next press all land, in order.
down 640 386
up
click 640 386
click 640 386
wait-log "^D/Input: click 6$"
type "hi"
wait-log "^D/Input: key KEYCODE_I "
key BackSpace
wait-log "^D/Input: key KEYCODE_DEL "
hold a 700
wait-log "^D/Input: key KEYCODE_A repeat=[1-9]"
screenshot target/framework-tests/input/after.png
key Escape
wait-exit 30000
EOF

target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Ddroiduin.dump_views=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
}

# check <what> <regex>
check() {
    grep -q "$2" "$log" || {
        echo "FAIL: $1: no line matches $2; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2
        exit 1
    }
}
check "button bounds" '^D/ViewRoot:         android.widget.Button app:id/button \[540,358\]\[740,414\]$'
# The touch trace (detailed logs): where the first click arrived, the root it went to, and the
# Button as the view that took its press and release.
check "touch trace arrival" '^I/Touch: in: pointer press (mouse, button 0x110, tool finger) on window 0 top-level ".*" at 640.0,386.0 -> 640.0,386.0$'
check "touch trace dispatch" '^I/Touch: dispatch: DOWN (mouse, tool finger) to ViewRoot of .* (Activity window) at 640.0,386.0$'
check "touch trace press" '^I/Touch: views: DOWN (mouse, tool finger) handled by android.widget.Button id/button \[540,[0-9]*\]\[740,[0-9]*\]$'
check "touch trace release" '^I/Touch: views: UP (mouse, tool finger) handled by android.widget.Button id/button \[540,[0-9]*\]\[740,[0-9]*\]$'
check "first input click" '^D/Input: click 1$'
check "click 3" '^D/Input: click 3$'
check "0 ms taps" '^D/Input: click 6$'
check "key h" '^D/Input: key KEYCODE_H repeat=0 char=104$'
check "key i" '^D/Input: key KEYCODE_I repeat=0 char=105$'
check "BackSpace" '^D/Input: key KEYCODE_DEL repeat=0 '
check "key a" '^D/Input: key KEYCODE_A repeat=0 char=97$'
check "key repeat" '^D/Input: key KEYCODE_A repeat=[1-9][0-9]* char=97$'
# Exit is clean: nothing is posted to the main Looper after it quit.
if grep -q 'dead thread' "$log"; then
    echo "FAIL: a message was sent to the quit main Looper; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2
    exit 1
fi

repeats=$(grep -c '^D/Input: key KEYCODE_A repeat=[1-9]' "$log")

# Clipboard through cage's Wayland selection: the app (with a focused EditText) copies with
# Ctrl+A, Ctrl+C and wl-inject, as a second client, reads it; then wl-inject sets the
# selection, the app's change listener sees it (getPrimaryClip reads it from wl-inject) and
# Ctrl+V pastes it.
clog=$root/clipboard.log
cat > "$root/clip-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
type "copy me"
wait-log "^D/Clip: text copy me$"
keydown Control_L
key a
key c
keyup Control_L
wait-log "^D/Clip: changed copy me$"
expect-clipboard "copy me"
clipboard-set "from host"
wait-log "^D/Clip: changed from host$"
keydown Control_L
key a
key v
keyup Control_L
wait-log "^D/Clip: text from host$"
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$clog" --script "$root/clip-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.clipboard=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: clipboard phase failed; app log:" >&2
    grep -v '\[INFO\]' "$clog" >&2 || true
    exit 1
}
if grep -q 'dead thread' "$clog"; then
    echo "FAIL: a message was sent to the quit main Looper; app log:" >&2
    grep -v '\[INFO\]' "$clog" >&2
    exit 1
fi
# Links: a press on the ClickableSpan "here" selects it, the release clicks it; a click on the
# autoLink URL, and on the link in selectable text, starts ACTION_VIEW, handed to an opener
# that does nothing (never xdg-open). This phase runs with detailed logs off: its clicks leave
# no touch trace.
llog=$root/links.log
cat > "$root/link-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
screenshot target/framework-tests/input/links.png
click 40 40
wait-log "^D/Links: clicked here sel=0-4$"
click 100 120
wait-log "^I/HostIntents: Opening https://droiduin.test/auto with true$"
click 40 200
wait-log "^I/HostIntents: Opening https://droiduin.test/selectable with true$"
click 1000 40
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$llog" --script "$root/link-steps" -- \
    env -u DROIDUIN_VERBOSE DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.links=1 -J-Ddroiduin.xdg_open=true \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: links phase failed; app log:" >&2
    grep -v '\[INFO\]' "$llog" >&2 || true
    exit 1
}
log=$llog
check "Linkify URL" '^D/Links: linkify true 1 https://example.com/page at 9$'
check "autoLink" '^D/Links: autolink 1 true$'
if grep -q '^I/Touch: \|^I/droiduin: touch: ' "$llog"; then
    echo "FAIL: touch trace lines with detailed logs off; app log:" >&2
    grep -v '\[INFO\]' "$llog" >&2
    exit 1
fi
if [ "$(grep -c '^D/Links: clicked here' "$llog")" != 1 ]; then
    echo "FAIL: a click off the links clicked one; app log:" >&2
    grep -v '\[INFO\]' "$llog" >&2
    exit 1
fi

# Back callbacks: Escape goes to the PRIORITY_OVERLAY callback (an animation callback: started,
# then invoked), then to the default one, each unregistering itself. The Activity opts in to
# back callbacks (enableOnBackInvokedCallback), so the views see the release of a press a
# callback took as canceled and onBackPressed never runs: the third Escape, with no callback of
# the app's left, goes to the Activity's default, which finishes it (Back on the last screen
# closes the window).
blog=$root/back.log
cat > "$root/back-steps" <<'EOF'
wait-log "^D/Back: view dispatcher same=true group=true$" 30000
key Escape
wait-log "^D/Back: invoked high$"
key Escape
wait-log "^D/Back: invoked low$"
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$blog" --script "$root/back-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.back=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: back phase failed; app log:" >&2
    grep -v '\[INFO\]' "$blog" >&2 || true
    exit 1
}
got=$(grep '^D/Back: ' "$blog" | sed 's/^D\/Back: //' | grep -v '^view dispatcher')
want='started high edge=2
invoked high
keyUp canceled=true
invoked low
keyUp canceled=true
finish
keyUp canceled=true'
if [ "$got" != "$want" ]; then
    echo "FAIL: back callbacks: got" >&2
    echo "$got" >&2
    exit 1
fi
# Selectable text ("alpha" on line 1, "beta gamma" on line 2, 60 px): a drag across line 1
# selects "alpha"; a double-click on line 2 selects "beta", Shift+Right twice extends it; Ctrl+A
# selects everything. Each Ctrl+C reaches cage's Wayland selection.
slog=$root/select.log
cat > "$root/select-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
drag 2 30 1200 30
keydown Control_L
key c
keyup Control_L
wait-log "^D/Select: changed alpha$"
expect-clipboard "alpha"
# Past the double-tap timeout since the drag (a quick press too: AOSP's EditorTouchState would
# count the double-click as a triple click, which selects the paragraph).
wait 400
click 10 100
click 10 100
keydown Shift_L
key Right
key Right
keyup Shift_L
keydown Control_L
key c
keyup Control_L
wait-log "^D/Select: changed beta g$"
expect-clipboard "beta g"
keydown Control_L
key a
key c
keyup Control_L
wait-log "^D/Select: changed alpha[|]beta gamma$"
expect-clipboard "alpha\nbeta gamma"
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$slog" --script "$root/select-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.select=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: select phase failed; app log:" >&2
    grep -v '\[INFO\]' "$slog" >&2 || true
    exit 1
}
log=$slog
check "selectable" '^D/Select: selectable false,true focusable=true,true editable=false$'
check "requestFocusFromTouch" '^D/Select: fromTouch touchMode=true,false took=true focused=true listener=true focusables=1 explicit=true$'
# Keeping the screen on: each step (a digit key, see the app's awakeStep) adds or removes the
# window's zwp_idle_inhibitor_v1, which the display layer logs; wl-inject then checks that an
# ext_idle_notifier_v1 timeout of 400 ms does (off) or doesn't (on) fire in cage.
alog=$root/awake.log
cat > "$root/awake-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
expect-idle-inhibit off 400
key 1
wait-log "^D/Awake: step 1$"
expect-idle-inhibit off 400
key 2
wait-log "^I/droiduin: window 0: idle inhibitor created$"
expect-idle-inhibit on 400
key 3
wait-log "^I/droiduin: window 0: idle inhibitor destroyed$"
expect-idle-inhibit off 400
key 4
wait-log "^D/Awake: step 4$"
wait 200
expect-idle-inhibit on 400
key 5
wait-log "^D/Awake: step 5$"
wait 200
expect-idle-inhibit off 400
key 6
wait-log "^D/Awake: step 6$"
wait 200
expect-idle-inhibit on 400
key 7
wait-log "^D/Awake: step 7$"
wait 200
expect-idle-inhibit on 300
wait-log "^D/PowerManager: wake lock test:timeout released" 4000
wait 200
expect-idle-inhibit off 400
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$alog" --script "$root/awake-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.awake=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: awake phase failed; app log:" >&2
    grep -v '\[INFO\]' "$alog" >&2 || true
    exit 1
}
log=$alog
check "wake lock counting" '^D/Awake: counted held=true,false underLocked=true uncounted=false interactive=true levels=truefalse$'
# One inhibitor per keep-awake span: the screen lock, the keep-screen-on view, then the
# window flag handing over to the timed lock (no gap), released by its timeout.
created=$(grep -c '^I/droiduin: window 0: idle inhibitor created$' "$alog")
destroyed=$(grep -c '^I/droiduin: window 0: idle inhibitor destroyed$' "$alog")
if [ "$created" != 3 ] || [ "$destroyed" != 3 ]; then
    echo "FAIL: idle inhibitors created $created, destroyed $destroyed times (want 3, 3)" >&2
    grep -v '\[INFO\]' "$alog" >&2
    exit 1
fi
# Pointer icons: hovering rows of 100 px with a hand Button, a 16x16 magenta bitmap icon (hot
# spot at its top-left: cage draws it right of and below the pointer when screenshots include
# the cursor) and TYPE_NULL, then the empty space below (the arrow), sets the seat's cursor,
# which the display layer logs. cage has no wp_cursor_shape_v1, so the shapes come from the
# XCursor theme; the mapping to shapes is unit-tested in display/cursor.rs.
plog=$root/cursor.log
cat > "$root/cursor-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
cursor on
move 300 50
wait-log "^I/droiduin: cursor pointer$"
move 300 150
wait-log "^I/droiduin: cursor image hot=0,0$"
wait 200
expect-pixel 305 155 #ff00ff 4
move 300 250
wait-log "^I/droiduin: cursor hidden$"
move 300 600
wait-log "^I/droiduin: cursor default$"
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$plog" --script "$root/cursor-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.cursor=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: cursor phase failed; app log:" >&2
    grep -v '\[INFO\]' "$plog" >&2 || true
    exit 1
}
# Mouse drags scroll like touch: a row of 150 px chips in a HorizontalScrollView (100 px tall)
# dragged left with the left button scrolls it without clicking a chip, and the gesture arrives
# from the mouse with a finger tool type and no buttons held, which newer Compose takes for a
# touch (with a button state it takes a mouse, and its scrollables and pagers, such as an image
# gallery's, don't drag; the selectable text phase above checks that drag selection still
# works). A click still clicks, a held press still long-clicks, a right-button gesture keeps
# the mouse tool type and its button, and Shift+wheel scrolls the row sideways (ACTION_SCROLL
# on AXIS_HSCROLL, without Shift in its meta state).
dlog=$root/drag.log
cat > "$root/drag-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
drag 1000 50 400 50 300
wait-log "^D/Drag: up scrollX=[1-9]"
# The row flings on; a press while it moves only stops it.
wait 3000
click 75 50
wait-log "^D/Drag: click Chip [0-9]*$"
down 75 50
wait 1000
up
wait-log "^D/Drag: long Chip [0-9]*$"
click 75 50 right
wait-log "^D/Drag: down tool=3 source=0x2002 buttons=2 compose=mouse$"
keydown Shift_L
scroll 640 50 0 2
keyup Shift_L
wait-log "^D/Drag: wheel "
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$dlog" --script "$root/drag-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.drag=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: drag phase failed; app log:" >&2
    grep -v '\[INFO\]' "$dlog" >&2 || true
    exit 1
}
got=$(grep '^D/Drag: ' "$dlog" | sed 's/^D\/Drag: //; s/scrollX=[1-9][0-9]*/scrollX=N/; s/Chip [0-9]*/Chip/')
want='down tool=1 source=0x2002 buttons=0 compose=touch
up scrollX=N
down tool=1 source=0x2002 buttons=0 compose=touch
up scrollX=N
click Chip
down tool=1 source=0x2002 buttons=0 compose=touch
long Chip
up scrollX=N
down tool=3 source=0x2002 buttons=2 compose=mouse
up scrollX=N
wheel h=2.0 v=0.0 shift=false moved=true'
if [ "$got" != "$want" ]; then
    echo "FAIL: mouse drag scrolling: got" >&2
    echo "$got" >&2
    exit 1
fi
# Pull-to-refresh under the wheel: Compose releases a pull only on a fling, which it skips
# after a wheel, so the display layer ends a still wheel burst with an empty touchpad swipe
# (DOWN, UP) to the Compose view under it. The app's stand-in Compose view (300 px at the top)
# pulls an orange bar on a wheel up or a drag down and releases it on a pan's or a drag's end:
# the bar is not there at rest, shows while the wheel or a mouse drag pulls, and is gone after
# the wheel burst, the release and a touchpad swipe. A wheel over the plain Button below
# doesn't click it: Views never get the empty swipe.
plog=$root/pull.log
cat > "$root/pull-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
move 640 600
wait 300
expect-pixel 640 20 #eeedf4 8
scroll 640 150 0 -3
wait 100
expect-pixel 640 20 #ff4500 8
wait 1000
expect-pixel 640 20 #eeedf4 8
down 640 100
move 640 130
move 640 160
wait 200
expect-pixel 640 20 #ff4500 8
up
wait 300
expect-pixel 640 20 #eeedf4 8
swipe 640 150 -200
wait 300
expect-pixel 640 20 #eeedf4 8
scroll 640 350 0 -3
wait 1000
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$plog" --script "$root/pull-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.pull=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: pull phase failed; app log:" >&2
    grep -v '\[INFO\]' "$plog" >&2 || true
    exit 1
}
got=$(grep '^D/Pull: ' "$plog" | sed 's/^D\/Pull: //')
want='pulled
released by pan
pulled
released by drag
pulled
released by pan'
if [ "$got" != "$want" ]; then
    echo "FAIL: pull-to-refresh release: got" >&2
    echo "$got" >&2
    exit 1
fi
# Keyboard layouts: the input method's subtypes are the keyboard's layouts (xkb groups), the
# current one the active group. wl-inject starts with a us keymap, then uploads us,de and
# locks group 1 (de), as a layout switch shortcut does; each change the app had seen is
# broadcast (ACTION_INPUT_METHOD_CHANGED) and notifies selected_input_method_subtype's
# observers. The language tags come from xkeyboard-config's registry (or the fallback table).
klog=$root/layouts.log
cat > "$root/layout-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Layouts: .* subtypes=\\[us/en-US\\] current=us/en-US " 10000
keymap us,de
wait-log "^D/Layouts: broadcast .* subtypes=\\[us/en-US de/de-DE\\] current=us/en-US "
layout 1
wait-log "^D/Layouts: broadcast .* current=de/de-DE "
wait-log "^D/Layouts: observer .* current=de/de-DE "
layout 0
wait-log "^D/Layouts: observer .* current=us/en-US "
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$klog" --script "$root/layout-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.layouts=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: keyboard layouts phase failed; app log:" >&2
    grep -v '\[INFO\]' "$klog" >&2 || true
    exit 1
}
log=$klog
check "German subtype" '^D/Layouts: broadcast droiduin.ime/.HostInputMethod subtypes=\[us/en-US de/de-DE\] current=de/de-DE name=German ascii=true info=2 setting=true$'
check "US subtype again" '^D/Layouts: observer subtypes=\[us/en-US de/de-DE\] current=us/en-US name=English (US) ascii=true info=2 setting=true$'
# Input methods: cage offers no zwp_text_input_v3, so the app (headless) feeds its focused
# EditText the edits the display layer hands over after converting the protocol's events
# (byte offsets to UTF-16 is unit-tested in display/text_input.rs): preedit as underlined
# composing text, commit replacing it, a cursor inside the preedit, a deletion before the
# selection that first drops the preedit, a surrogate pair, an edit for another window
# (ignored), and a preedit cleared by an empty done.
ilog=$root/ime.log
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dinteractive.ime=1 \
    tests/apks/interactive/build/interactive.apk > "$ilog" 2>&1 || {
    echo "FAIL: ime phase exited nonzero; app log:" >&2
    cat "$ilog" >&2
    exit 1
}
got=$(grep '^D/Ime: ' "$ilog" | sed 's/^D\/Ime: //')
want='served=true active=true editor=true
preedit text=[6e 69] sel=2-2 composing=0-2 underlined=true
preedit2 text=[6e 69 68 61 6f] sel=5-5 composing=0-5 underlined=true
commit text=[4f60 597d] sel=2-2 composing=-1--1 underlined=false
caret text=[4f60 597d 6d 61] sel=3-3 composing=2-4 underlined=true
replace text=[4f60 21] sel=2-2 composing=-1--1 underlined=false
emoji text=[4f60 21 d83d de00] sel=4-4 composing=-1--1 underlined=false
delete text=[4f60 21] sel=2-2 composing=-1--1 underlined=false
other-window text=[4f60 21] sel=2-2 composing=-1--1 underlined=false
clear text=[4f60 21 7a 7a] sel=4-4 composing=2-4 underlined=true
cleared text=[4f60 21] sel=2-2 composing=-1--1 underlined=false'
if [ "$got" != "$want" ]; then
    echo "FAIL: input method edits: got" >&2
    echo "$got" >&2
    exit 1
fi
log=$ilog
check "EditText served" '^D/InputMethodManager: serving android.widget.EditText inputType 0x20001$'
# Keys across windows, as Android's input dispatcher sends them: D pressed in the Activity opens
# a dialog; focus leaves the Activity with D held, so it gets D's release canceled, and the real
# release goes to the dialog, which never saw the press, with the press's down time (AOSP lets
# such a release through). Escape cancels the dialog on its press (AOSP Dialog.onKeyDown), so
# its release reaches the Activity below, with the press's down time and not as Back; so does
# X's release after the second dialog closes on X's press. A last Escape, unhandled, goes on as
# Back, which closes the Activity.
flog=$root/keys.log
cat > "$root/keys-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
keydown d
wait-log "^D/Keys: dialog focus=true$"
wait-log "^D/Keys: activity KEYCODE_D up "
keyup d
wait-log "^D/Keys: dialog KEYCODE_D up "
key Escape
wait-log "^D/Keys: dialog2 focus=true$"
key x
wait-log "^D/Keys: activity KEYCODE_X up "
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$flog" --script "$root/keys-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.keys=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: keys phase failed; app log:" >&2
    grep -v '\[INFO\]' "$flog" >&2 || true
    exit 1
}
got=$(grep '^D/Keys: ' "$flog" | sed 's/^D\/Keys: //' | grep -v ' focus=')
want='activity KEYCODE_D down
activity KEYCODE_D up canceled=true same=true
dialog KEYCODE_D up canceled=false same=true
dialog KEYCODE_ESCAPE down
activity KEYCODE_ESCAPE up canceled=false same=true
dialog canceled
dialog2 KEYCODE_X down
activity KEYCODE_X up canceled=false same=true
activity KEYCODE_ESCAPE down
activity KEYCODE_BACK down
activity KEYCODE_ESCAPE up canceled=false same=true
activity KEYCODE_BACK up canceled=true same=true'
if [ "$got" != "$want" ]; then
    echo "FAIL: keys across windows: got" >&2
    echo "$got" >&2
    exit 1
fi
# Enter in text fields whose input types are set in code (AOSP TextView.setInputType makes
# them single-line unless multi-line text): a password with actionDone gets Enter as its
# editor action listener's call with IME_ACTION_DONE on press and release; a password with
# actionGo and plain text, with no listener, move focus down; multi-line text takes a newline.
# No single-line field gets a newline.
elog=$root/enter.log
cat > "$root/enter-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Enter: done focused$"
type "ab"
wait-log "^D/Enter: done text ab$"
key Return
wait-log "^D/Enter: done action 6 KEYCODE_ENTER up$"
key Tab
wait-log "^D/Enter: go focused$"
type "cd"
wait-log "^D/Enter: go text cd$"
key Return
wait-log "^D/Enter: plain focused$"
type "e"
wait-log "^D/Enter: plain text e$"
key Return
wait-log "^D/Enter: multi focused$"
type "f"
key Return
type "g"
wait-log "^D/Enter: multi text f.ng$"
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$elog" --script "$root/enter-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.enter=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: enter phase failed; app log:" >&2
    grep -v '\[INFO\]' "$elog" >&2 || true
    exit 1
}
got=$(grep '^D/Enter: ' "$elog" | sed 's/^D\/Enter: //')
want='done focused
done text a
done text ab
done action 6 KEYCODE_ENTER down
done action 6 KEYCODE_ENTER up
go focused
go text c
go text cd
plain focused
plain text e
multi focused
multi text f
multi text f\n
multi text f\ng'
if [ "$got" != "$want" ]; then
    echo "FAIL: Enter in text fields: got" >&2
    echo "$got" >&2
    exit 1
fi
# Transformed views: a View scaled 1.5 and rotated 90 degrees about its centre (see
# showTransformed) gets touches and hovers at its on-screen position, mapped through its
# inverse matrix into its own coordinates ((500,380) is its local (187,50)); a click inside
# its untransformed bounds but off its on-screen ones goes to the parent.
xlog=$root/transformed.log
cat > "$root/transformed-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
click 410 250
wait-log "^D/Xform: root click$"
move 500 380
wait-log "^D/Xform: hover 187 50$"
click 500 380
wait-log "^D/Xform: click$"
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$xlog" --script "$root/transformed-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.transformed=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: transformed phase failed; app log:" >&2
    grep -v '\[INFO\]' "$xlog" >&2 || true
    exit 1
}
log=$xlog
check "transformed down" '^D/Xform: down 187 50$'
if [ "$(grep -c '^D/Xform: \(root \)\?click$' "$xlog")" != 2 ]; then
    echo "FAIL: transformed view clicks; app log:" >&2
    grep -v '\[INFO\]' "$xlog" >&2
    exit 1
fi
# A video surface on top of its window (setZOrderOnTop, see FullscreenVideo): as on Android,
# the surface takes no input, so clicks over it reach the window's views at that place (the
# SurfaceView's own listener, the Play Button under it), before and after the player goes
# fullscreen (landscape, system bars hidden).
vlog=$root/video.log
cat > "$root/video-steps" <<'EOF'
wait-log "^D/Fullscreen: surface " 30000
click 200 200
wait-log "^D/Fullscreen: video click$"
click 640 360
wait-log "^D/Fullscreen: play 1$"
click 1220 680
wait-log "^D/Fullscreen: full$"
wait 500
click 640 360
wait-log "^D/Fullscreen: play 2$"
key Escape
wait 500
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$vlog" --script "$root/video-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.fullscreen=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: video surface phase failed; app log:" >&2
    grep -v '\[INFO\]' "$vlog" >&2 || true
    exit 1
}
# Touch input: with the app's switch on (the Hub's "Touch input"), the primary button is a
# finger on the touchscreen: DOWN, MOVE and UP from SOURCE_TOUCHSCREEN (0x1002), tool finger
# (1), no buttons, and neither hovers nor BUTTON_PRESS/RELEASE (generic events: none at all,
# no wheel is used). Off (the first phase) it stays a mouse: its touch trace checks that.
printf '[app."com.example.interactive"]\ntouch_input = "true"\n' \
    >> "$root/prefix/data/system/permissions.toml"
tlog=$root/touch-input.log
cat > "$root/touch-steps" <<'EOF'
wait-log "^I/Window: First frame on screen" 30000
move 100 100
click 640 386
wait-log "^D/Input: click 1$"
drag 300 200 400 250
move 120 120
wait 300
key Escape
wait-exit 30000
EOF
target/debug/wl-inject --log "$tlog" --script "$root/touch-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.events=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: touch input phase failed; app log:" >&2
    grep -v '\[INFO\]' "$tlog" >&2 || true
    exit 1
}
log=$tlog
for action in 0 1 2; do
    check "touch input action $action" "^D/Events: touch action=$action source=0x1002 tool=1 buttons=0$"
done
if grep '^D/Events: ' "$tlog" | grep -qv '^D/Events: touch action=[0-2] source=0x1002 tool=1 buttons=0$'; then
    echo "FAIL: touch input: events other than finger DOWN/MOVE/UP:" >&2
    grep '^D/Events: ' "$tlog" >&2
    exit 1
fi
# Touch batching: cage has no virtual touchscreen, so the app feeds the display bridge's touch
# upcall (MultiTouch). Each Wayland touch frame (motions sharing a time) is one sample with
# every pointer, as Android's touch input mapper sends one MOVE per sync; the samples of one
# app frame are one MOVE with history, and a lift dispatches the waiting batch first.
mlog=$root/multitouch.log
cat > "$root/multitouch-steps" <<'EOF'
wait-log "^D/Touch: done$" 30000
wait-exit 30000
EOF
target/debug/wl-inject --log "$mlog" --script "$root/multitouch-steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dinteractive.multitouch=1 \
    tests/apks/interactive/build/interactive.apk || {
    echo "FAIL: multitouch phase failed; app log:" >&2
    grep -v '\[INFO\]' "$mlog" >&2 || true
    exit 1
}
got=$(grep '^D/Touch: ' "$mlog" | sed 's/^D\/Touch: //')
want='action=0 count=1 history=0 now 0,0
action=5 count=2 history=0 now 0,0 200,0
action=2 count=2 history=1 was 10,2 190,-2 now 20,4 180,-4
action=6 count=2 history=0 now 20,4 180,-4
action=2 count=1 history=2 was 30,4 was 40,4 now 50,4
action=1 count=1 history=0 now 50,4
done'
[ "$got" = "$want" ] || {
    printf 'FAIL: multitouch: got\n%s\nwant\n%s\n' "$got" "$want" >&2
    exit 1
}
echo "ok: input (6 clicks, the first as the first input, typing, BackSpace, $repeats repeats, Escape exit; clipboard both ways; links; back callbacks; selectable text; idle inhibit; drag and Shift+wheel scrolling; pull release after a wheel; input method edits; keyboard layouts as subtypes; keys across windows; Enter in text fields; touch and hover on a scaled, rotated view; clicks through a video surface on top; the primary button as a finger with Touch input on; touch motions batched per frame)"
