#!/bin/sh
# Jetpack WindowManager's window extensions (the androidx.window.extensions system library,
# framework/window-extensions), live in a headless cage (tools/wl-inject, 1280x900, density 1,
# Droiduin's title bar on: the app gets 1280x860) with tests/apks/window:
#
# 1. The library is found (vendor API level 7) and a normal window reports no fold.
# 1b. A live resize (cage's output resized, as dragging the window's edge): the main activity
#    handles its size changes (configChanges), so it only hears of them
#    (onConfigurationChanged) and is not created again.
# 2. The size menu's Foldable preview: the window takes the inner screen's size (841x701 dp)
#    and the app restarts at it, as after Android's per-app aspect ratio setting: the main
#    activity is created again with its saved state, nothing retained, and no configuration
#    change; it gets a vertical FoldingFeature across its middle, zero wide, flat. Half-opened
#    is a live change; turned off, the app restarts at the window's size with no fold. The
#    main activity's getResources is its own copy frozen at its creation's size (as
#    Instagram's): each restart makes it at the new size.
# 3. Activity Embedding: a press on the main activity starts the detail one, which its
#    SplitPairRule (600 dp wide or more, half and half) puts beside it: each reports half the
#    window as its window, both resumed, drawn side by side (red | blue), and a press on the
#    detail half reaches the detail activity in its own coordinates.
# 4. The size menu's Phone size (450x800, letterboxed) is too narrow: the split expands, and
#    the app restarts: the detail activity is created again filling the window, the main one
#    stops (created again only when it shows: lazily, as on Android); Automatic brings the
#    window back and the two side by side again, each created again with its saved state.
# 5. Back finishes the detail activity (the last pressed), and the main one fills the window
#    again; Back again ends the app.
# 6. A SplitPlaceholderRule (the app started with placeholder=true): the placeholder starts
#    beside the main activity (red | green); the Phone size dismisses it (the main activity
#    fills the window), Automatic brings it back.
#
# The menu rows (default lists, under the size button at (1162,20)): Automatic at y=58,
# Phone at y=163, Foldable preview at y=488, Half-opened at y=520 (while the preview is on).
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/androidx.window.extensions.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/window/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/window-extensions
rm -rf "$root" && mkdir -p "$root/prefix"
log=$root/app.log
red='#c03030'
blue='#3050c0'
green='#30a050'

cat > "$root/steps" << EOF
wait-log "^D/WinExt: Main resumed$" 60000
wait 500
screenshot $root/normal.png
resize 1100 900
wait-log "^D/WinExt: Main configuration 1100x860 dp$"
resize 1280 900
wait-log "^D/WinExt: Main configuration 1280x860 dp$"
wait 500
click 1162 20
wait-log "size menu open"
wait 300
click 1060 488
wait-log "foldable preview Some.Flat.$"
wait-log "^D/WinExt: Main layout .* folds=1 .* state=1 " 10000
wait 300
screenshot $root/fold.png
wait 500
click 1162 20
wait 500
click 1060 520
wait-log "foldable preview Some.HalfOpened.$"
wait-log "^D/WinExt: Main layout .* folds=1 .* state=2 " 10000
wait 500
click 1162 20
wait 500
click 1060 488
wait-log "foldable preview None$"
wait 1000
click 400 400
wait-log "^D/WinExt: splits=1 shown=true$" 20000
wait 800
screenshot $root/split.png
expect-pixel 300 450 $red 8
expect-pixel 960 450 $blue 8
click 960 450
wait-log "^D/WinExt: Detail touch "
wait 500
click 1162 20
wait 500
click 1060 163
wait-log "^D/WinExt: splits=1 shown=false$" 20000
wait 800
screenshot $root/narrow.png
wait 500
click 1162 20
wait 500
click 1060 58
wait 2000
screenshot $root/wide.png
expect-pixel 300 450 $red 8
expect-pixel 960 450 $blue 8
key Escape
wait-log "^D/WinExt: splits=0$" 20000
wait 1000
screenshot $root/back.png
expect-pixel 960 450 $red 8
key Escape
wait-exit 30000
EOF

target/debug/wl-inject --size 1280x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_CAPTION=always DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 tests/apks/window/build/window.apk || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep 'WinExt\|SplitController\|WindowExtensions\|Exception\|^I/droiduin: window' "$log" >&2 \
        || true
    exit 1
}
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log"; then
    echo "FAIL: framework gaps, uncaught exceptions or panics:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log" >&2
    exit 1
fi

# The app's lines, in order, from the first matching $1 on.
from() {
    grep '^D/WinExt: ' "$log" | sed 's/^D\/WinExt: //' | sed -n "/$1/,\$p"
}

# expect WHAT PATTERN LINES: one of LINES matches PATTERN (grep -E).
expect() {
    printf '%s\n' "$3" | grep -Eq "$2" || {
        printf 'FAIL: %s: no line matches %s in:\n%s\n' "$1" "$2" "$3" >&2
        exit 1
    }
}

all=$(from '.')
expect "extensions" '^extensions level=7$' "$all"
expect "normal window" '^Main layout \[0,0\]\[1280,860\] folds=0$' "$all"
expect "first creation" '^Main created \[0,0\]\[1280,860\] embedded=false #1 state=none retained=none$' "$all"
# 1b. The live resize: configuration changes only, no creation until the size menu's.
live=$(from 'Main configuration 1100x860' | sed '/^Main created/,$d')
expect "live resize" '^Main window \[0,0\]\[1100,860\] view 1100x860$' "$live"
expect "live resize back" '^Main configuration 1280x860 dp$' "$live"
creations=$(printf '%s\n' "$all" | sed '/^Main touch/,$d' | grep -c '^Main created' || true)
[ "$creations" = 3 ] || {
    printf 'FAIL: %s creations of the main activity before the split, want 3 (start, preview on, off):\n%s\n' \
        "$creations" "$all" >&2
    exit 1
}
configs=$(printf '%s\n' "$all" | sed '/^Main touch/,$d' | grep '^Main configuration' || true)
[ "$configs" = "$(printf 'Main configuration 1100x860 dp\nMain configuration 1280x860 dp')" ] || {
    printf 'FAIL: the size menu changed the configuration instead of restarting:\n%s\n' \
        "$configs" >&2
    exit 1
}
fold=$(from 'folds=1')
restarted=$(from 'Main configuration 1280x860')
expect "preview: restarted" '^Main created \[0,0\]\[841,701\] embedded=false #2 state=#1 retained=none$' "$restarted"
expect "preview: own resources" '^Main resources 841x701$' "$restarted"
expect "foldable preview" '^Main layout \[0,0\]\[841,701\] folds=1 fold=\[420,0\]\[420,701\] state=1 type=1$' "$fold"
expect "half-opened" '^Main layout \[0,0\]\[841,701\] folds=1 fold=\[420,0\]\[420,701\] state=2 type=1$' "$fold"
off=$(from 'state=2')
expect "preview off: restarted" '^Main created \[0,0\]\[1280,860\] embedded=false #3 state=#2 retained=none$' "$off"
expect "preview off: own resources" '^Main resources 1280x860$' "$off"
expect "preview off" '^Main layout \[0,0\]\[1280,860\] folds=0$' "$off"
split=$(from 'Main touch')
expect "split: main" '^Main window \[0,0\]\[640,860\] view 640x' "$split"
expect "split: detail" '^Detail created \[640,0\]\[1280,860\] embedded=true #1 state=none retained=none$' "$split"
expect "split: detail view" '^Detail window \[640,0\]\[1280,860\] view 640x' "$split"
expect "split: touch" '^Detail touch 320,' "$split"
narrow=$(from 'Detail touch' | sed '/shown=false/q')
expect "narrow: detail restarts filling" '^Detail created \[0,0\]\[450,800\] embedded=false #2 state=#1 retained=none$' "$narrow"
expect "narrow: main stops" '^Main stopped$' "$narrow"
if printf '%s\n' "$narrow" | grep -q '^Main created'; then
    printf 'FAIL: the hidden main activity was created again before it showed:\n%s\n' \
        "$narrow" >&2
    exit 1
fi
wide=$(from 'shown=false')
expect "wide: detail restarts" '^Detail created \[640,0\]\[1280,860\] embedded=true #3 state=#2 retained=none$' "$wide"
expect "wide again" '^Detail window \[640,0\]\[1280,860\] view 640x' "$wide"
expect "wide: main restarts" '^Main created \[0,0\]\[640,860\] embedded=true #4 state=#3 retained=none$' "$wide"
expect "wide: main resumed" '^Main resumed$' "$wide"
expect "wide: main" '^Main window \[0,0\]\[640,860\] view 640x' "$wide"
back=$(from 'splits=0')
expect "back: main fills" '^Main window \[0,0\]\[1280,860\] view 1280x' "$back"
# Both resumed side by side: the main activity didn't pause when the detail one started.
started=$(from 'Main touch' | sed -n '1,/^Detail resumed$/p')
if printf '%s\n' "$started" | grep -q '^Main paused$'; then
    printf 'FAIL: the main activity paused when the detail one started beside it:\n%s\n' \
        "$started" >&2
    exit 1
fi

# 6. The placeholder.
cat > "$root/placeholder.steps" << EOF
wait-log "^D/WinExt: Placeholder resumed$" 60000
wait 800
screenshot $root/placeholder.png
expect-pixel 300 450 $red 8
expect-pixel 960 450 $green 8
click 1162 20
wait-log "size menu open"
wait 300
click 1060 163
wait-log "^D/WinExt: Placeholder destroyed$" 20000
wait 800
screenshot $root/placeholder-narrow.png
expect-pixel 640 450 $red 8
wait 500
click 1162 20
wait 500
click 1060 58
wait 2500
screenshot $root/placeholder-wide.png
expect-pixel 300 450 $red 8
expect-pixel 960 450 $green 8
click 1258 20
wait-exit 30000
EOF
log=$root/placeholder.log
rm -rf "$root/prefix" && mkdir -p "$root/prefix"
target/debug/wl-inject --size 1280x900 --log "$log" --script "$root/placeholder.steps" -- \
    env DROIDUIN_CAPTION=always DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 tests/apks/window/build/window.apk \
    --component .MainActivity --ez placeholder=true || {
    echo "FAIL: placeholder: wl-inject failed; app log:" >&2
    grep 'WinExt\|SplitController\|Exception\|^I/droiduin: window' "$log" >&2 || true
    exit 1
}
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log"; then
    echo "FAIL: placeholder: framework gaps, uncaught exceptions or panics:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|panicked' "$log" >&2
    exit 1
fi
all=$(from '.')
expect "placeholder" '^Placeholder created \[640,0\]\[1280,860\] embedded=true #1 state=none retained=none$' "$all"
expect "placeholder: main" '^Main window \[0,0\]\[640,860\] view 640x' "$all"
expect "placeholder: main restarts" '^Main created \[0,0\]\[450,800\] embedded=false #2 state=#1 retained=none$' "$all"
again=$(from 'Placeholder destroyed')
expect "placeholder: narrow" '^Main window \[0,0\]\[450,800\] view 450x' "$again"
expect "placeholder: back" '^Placeholder created \[640,0\]\[1280,860\] embedded=true #2 state=none retained=none$' "$again"

echo "ok: window-extensions (extensions found, no fold in a normal window; a live resize only changes the configuration; size menu choices restart the app with saved state, the hidden activity when it shows; the Foldable preview's fold flat and half-opened, activities side by side when wide, one when narrow, back to one; a placeholder beside, dismissed when narrow, back when wide)"
