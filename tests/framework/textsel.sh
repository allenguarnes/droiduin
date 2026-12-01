#!/bin/sh
# End-to-end test of text selection and action modes with the textsel test APK, in a headless
# cage through tools/wl-inject (1280x720, density 1). A compositor without touch input can't
# press like a finger, so the app sends its own window touchscreen events for the touch-only
# gestures when the script presses F keys (see the app); clicks, drags and the clipboard are
# real Wayland input. In order:
# 1. A tap at the end of the EditText (touch) places the cursor and shows the insertion handle
#    (a popup window), with no toolbar; a tap on the handle starts the insertion action mode:
#    the floating toolbar offers Paste (the clipboard holds text the compositor set), and a
#    click on Paste pastes it.
# 2. A long press on "beta" (touch) selects the word and shows both selection handles and the
#    floating toolbar (Copy, Share, Select all: the text is selectable, not editable); a click
#    on Copy puts "beta" on the clipboard, which reaches the compositor's selection.
# 3. A mouse drag selects "alpha" with no handles and no toolbar (AOSP: a mouse selects
#    without the touch UI); a right click on the selection opens the text context menu, whose
#    Copy copies it. A right click on a dark-themed view in the light Activity opens a dark
#    menu with light text (the popup takes the view's theme, as AOSP's DecorView does).
# 4. A primary action mode (a Button) shows the decor action bar's contextual bar in place of
#    the action bar; Escape (Back) finishes it. A long press on a row of a
#    CHOICE_MODE_MULTIPLE_MODAL ListView (touch) starts its modal mode in the same bar.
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
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/textsel/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/textsel
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# Layout (checked below): the selectable text [16,80][1264,134] ("alpha" at x 16..113, "beta"
# at 131..213), the EditText [16,134][1264,209], the Primary Button [16,209][1264,257], the
# list [16,257][1264,403], the dark-themed text [16,403][1264,457]. The floating toolbar's items and the context menu's are where the app logs them
# (checked).
cat > "$root/steps" <<'EOF'
wait-log "^D/TextSel: ready" 30000
clipboard-set "pasted"
wait 300
key F2
wait-log "^D/TextSel: tap handle InsertionHandleView shown=true" 5000
screenshot target/framework-tests/textsel/insertion.png
# The insertion handle (accent teardrop) under the cursor at the end of "hello world".
expect-pixel 214 215 #008577 8
key F3
wait-log "^D/TextSel: handle toolbar " 5000
wait 300
screenshot target/framework-tests/textsel/paste.png
click 174 112
wait-log "^D/TextSel: edit text hello worldpasted$" 5000
key F1
wait-log "^D/TextSel: longpress toolbar " 5000
wait 300
screenshot target/framework-tests/textsel/selection.png
# The highlight behind "beta", the start handle below it and the toolbar's panel.
expect-pixel 160 85 #96cbc6 8
expect-pixel 113 147 #008577 8
expect-pixel 80 30 #e2e2e9 8
click 95 48
wait-log "^D/TextSel: clip beta$" 5000
expect-clipboard "beta"
drag 20 110 108 110
wait 700
key F4
wait-log "^D/TextSel: state selectable=0-5 " 5000
wait 300
click 60 110 right
wait-log "^D/TextSel: blur window " 5000
wait 300
screenshot target/framework-tests/textsel/menu.png
click 170 287
wait-log "^D/TextSel: clip alpha$" 5000
expect-clipboard "alpha"
click 60 431 right
wait-log "^D/TextSel: dark window " 5000
wait 300
screenshot target/framework-tests/textsel/menu-dark.png
# The dark view's menu: the dark theme's popup background (the light Activity's is #fafafa).
expect-pixel 240 540 #303030 4
key Escape
wait 500
click 640 233
wait-log "^D/TextSel: mode started type=0 " 5000
wait 600
key F4
wait-log "^D/TextSel: state contextbar shown=true " 5000
screenshot target/framework-tests/textsel/primary.png
key Escape
wait-log "^D/TextSel: primary destroyed$" 5000
wait 800
key F5
wait-log "^D/TextSel: modal contextbar " 5000
key Escape
wait-log "^D/TextSel: modal destroyed$" 5000
wait 800
key Escape
wait-exit 30000
EOF

target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 tests/apks/textsel/build/textsel.apk || {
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
# no <what> <regex>
no() {
    if grep -q "$2" "$log"; then
        echo "FAIL: $1: a line matches $2; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2
        exit 1
    fi
}
check "layout" '^D/TextSel: ready selectable=\[16,80\]\[1264,134\] edit=\[16,134\]\[1264,209\] primary=\[16,209\]\[1264,257\] list=\[16,257\]\[1264,403\] dark=\[16,403\]\[1264,457\]$'
# 1. Insertion: the cursor at the end, a handle and no toolbar; a tap on the handle: Paste.
check "tap cursor" '^D/TextSel: tap selectable=[0-9]*-[0-9]* edit=11-11$'
no "toolbar after a tap" '^D/TextSel: tap toolbar'
check "insertion toolbar" '^D/TextSel: handle toolbar \[Paste@177,112, Select all@244,112\]$'
# 2. Long press: "beta", two handles, Copy Share Select all.
check "long press word" '^D/TextSel: longpress selectable=6-10 '
check "floating toolbar" '^D/TextSel: longpress toolbar \[Copy@96,48, Share@152,48, Select all@219,48\]$'
check "start handle" '^D/TextSel: longpress handle SelectionHandleView shown=true at \[90,134\]\[134,174\]$'
check "end handle" '^D/TextSel: longpress handle SelectionHandleView shown=true at \[190,134\]\[234,174\]$'
check "floating mode" '^D/TextSel: mode started type=1 com.android.internal.view.FloatingActionMode$'
# 3. Mouse: a drag selects with no handles or toolbar; a right click opens the context menu.
no "mouse handles" '^D/TextSel: state handle'
no "mouse toolbar" '^D/TextSel: state toolbar'
check "context menu" '^D/TextSel: blur window \[Undo@[0-9,]*, Redo@[0-9,]*, Cut@[0-9,]*, Copy@170,287, Paste@[0-9,]*, Paste as plain text@[0-9,]*, Select all@[0-9,]*, Share@[0-9,]*, Autofill@[0-9,]*\]$'
# Its colors all come from the view's theme (AOSP DecorView shows the popup with the view's
# context): dark text in the light Activity's menu, light text in the dark view's.
check "light menu text" '^D/TextSel: blur item color #de000000$'
check "dark menu" '^D/TextSel: dark window \[Undo@[0-9,]*, .*Autofill@[0-9,]*\]$'
check "dark menu text" '^D/TextSel: dark item color #ffffffff$'
# 4. Primary modes in the decor's contextual bar.
check "primary mode" '^D/TextSel: mode started type=0 com.android.internal.app.WindowDecorActionBar\$ActionModeImpl$'
check "contextual bar" '^D/TextSel: state contextbar shown=true \[Picked@[0-9,]*, Delete@[0-9,]*\]$'
check "modal mode" '^D/TextSel: modal created type=0$'
check "modal checked" '^D/TextSel: modal checked 1 true$'
check "modal bar" '^D/TextSel: modal contextbar shown=true \[Share@[0-9,]*, 1 selected@[0-9,]*\]$'
no "crash" 'FATAL EXCEPTION'

echo "ok: textsel (insertion handle and Paste, long-press selection with handles and the floating toolbar, Copy to the host clipboard, mouse drag and context menu, dark view's dark context menu, primary and modal action modes)"
