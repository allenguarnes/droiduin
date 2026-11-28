#!/bin/sh
# End-to-end saved-state test over real Wayland: runs the state test APK in a headless cage
# (720x1280 portrait, density 1); the logged config changes are orientation (0x80; the size
# changes cross none of the app's size qualifiers), density (0x1000), then screen size +
# screen layout (0x500). It clicks its Button twice, checks a CheckBox,
# Switch, RadioButton and ToggleButton by pointer (probing their drawables), toggles the
# CheckBox with Tab focus and Space (Right finds no view to its right), edits the EditText with keys and the clipboard, then
#   - resizes within portrait: relayout only, no relaunch;
#   - resizes to landscape: the app has a layout-land, so the Activity is relaunched with
#     its instance state (click count), the EditText's text, a ScrollView's position, the
#     retained object, and the landscape layout;
#   - changes the output scale to 2: a density change relaunches it again at density 2;
#   - resizes across the app's values-h700dp bucket (720 -> 690dp high, which also makes the
#     screen layout large instead of xlarge): relaunched again, as Android relaunches a resized
#     window whose size change crosses a resource qualifier; then within it (680dp): relayout
#     only;
#   - presses Back: the app did not opt in to OnBackInvokedCallbacks, so the one it registered
#     is ignored (as on Android) and Back reaches onBackPressed, which finishes it.
# The locale the app set on its own Resources at the start stays through all of them.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/state/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/state
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# The Button is 200x56 dp at the top left in both layouts.
cat > "$root/steps" <<'STEPS'
wait-log "^D/State: create saved=false" 30000
# Input reaches the window once it is on screen (frames are posted as vsync messages).
wait-log "^I/Window: First frame on screen" 30000
click 100 28
wait-log "^D/State: click 1$"
click 100 28
wait-log "^D/State: click 2$"
# CheckBox, Switch, the second RadioButton and the ToggleButton (view bounds from the dump).
click 16 137
click 120 166
click 16 228
click 60 267
move 600 600
wait 800
screenshot target/framework-tests/state/checked.png
expect-pixel 12 133 #475d92 12
expect-pixel 140 166 #455b8f 12
expect-pixel 16 196 #eeedf4 6
expect-pixel 16 228 #475d92 12
expect-pixel 60 284 #475d92 12
# Keyboard: Tab to the CheckBox (Button, EditText, CheckBox), Space unchecks and checks it.
key Tab
key Tab
key Tab
key space
wait-log "^D/State: checked check=false$"
# Nothing lies to the right of the CheckBox: geometric focus search keeps focus on it (tree
# order would move to the Switch).
key Right
key space
wait-log "^D/State: checked check=true$"
# EditText keys: typing, Left, Shift+Home selects, Ctrl+C copies, End, Ctrl+V pastes,
# BackSpace, Home, Delete; then Ctrl+A and typing replace everything with "xx" again.
click 100 98
type "ab"
key Left
keydown Shift_L
key Home
keyup Shift_L
keydown Control_L
key c
keyup Control_L
key End
keydown Control_L
key v
keyup Control_L
key BackSpace
key Home
key Delete
wait-log "^D/State: text xabxx sel=0,0$"
keydown Control_L
key a
keyup Control_L
type "xx"
wait-log "^D/State: text xx sel=2,2$"
resize 720 1000
wait 300
resize 1280 720
wait-log "^D/State: create saved=true layout=land"
scale 2
wait-log "^D/State: create saved=true layout=land density=2.0"
resize 1280 690
wait-log "^I/Launcher: Relaunching .* 0x500$"
wait 1500
resize 1280 680
wait 500
key Escape
wait-log "^D/State: onBackPressed$"
wait-exit 30000
STEPS

target/debug/wl-inject --size 720x1280 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 tests/apks/state/build/state.apk || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
}

got=$(grep -e '^D/State: create' -e '^I/Launcher: Relaunching' "$log" || true)
want='D/State: create saved=false layout=port density=1.0 locale=fr-FR clicks=0 edit= retained=null check=false switch=false toggle=false radio=r1
I/Launcher: Relaunching com.example.state/.MainActivity for config changes 0x80
D/State: create saved=true layout=land density=1.0 locale=fr-FR clicks=2 edit=xx retained=kept2 check=true switch=true toggle=true radio=r2
I/Launcher: Relaunching com.example.state/.MainActivity for config changes 0x1000
D/State: create saved=true layout=land density=2.0 locale=fr-FR clicks=2 edit=xx retained=kept2 check=true switch=true toggle=true radio=r2
I/Launcher: Relaunching com.example.state/.MainActivity for config changes 0x500
D/State: create saved=true layout=land density=2.0 locale=fr-FR clicks=2 edit=xx retained=kept2 check=true switch=true toggle=true radio=r2'
if [ "$got" != "$want" ]; then
    echo "FAIL: state log differs; want:" >&2
    printf '%s\n' "$want" >&2
    echo "got:" >&2
    printf '%s\n' "$got" >&2
    grep -v '\[INFO\]' "$log" | grep -B2 -A8 'Exception\|NotImplemented' >&2 || true
    exit 1
fi
# The ScrollView's own saved state (AOSP ScrollView.SavedState) puts it back at 50 px at its
# first layout after the landscape relaunch. (The density relaunch is relaunched again before
# its first layout, so, as AOSP's ScrollView, it saves the unapplied position as 0.)
got=$(grep '^D/State: scroll' "$log" | head -2 || true)
want='D/State: scroll set 50
D/State: scroll restored 50 density=1.0'
if [ "$got" != "$want" ]; then
    echo "FAIL: ScrollView position; want:" >&2
    printf '%s\n' "$want" >&2
    echo "got:" >&2
    printf '%s\n' "$got" >&2
    exit 1
fi
if grep -q '^D/State: back callback' "$log"; then
    echo "FAIL: an OnBackInvokedCallback of an app that did not opt in took Back" >&2
    exit 1
fi
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
    exit 1
fi
echo "ok: state (compound buttons by pointer and Space; EditText keys and clipboard; 3 relaunches: layout-land, density, size bucket; instance + view state (ScrollView position too) restored; Back skips callbacks of apps not opted in)"
