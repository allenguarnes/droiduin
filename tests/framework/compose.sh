#!/bin/sh
# Opt-in end-to-end test of two Jetpack Compose apps from the compat survey (APKs from
# tests/compat/apps.tsv, cached in target/apks/compat/ by tests/compat/survey.sh; this test
# never fetches them and skips the apps it does not find):
#   com.kaajjo.libresudoku 22   (LibreSudoku, GPL-3.0, https://github.com/kaajjo/LibreSudoku)
#   com.dessalines.rankmyfavs 45 (Rank My Favs, AGPL-3.0, https://github.com/dessalines/rank-my-favs)
#
# Each app is installed into a fresh prefix and run headless with a snapshot: the first frame
# must be drawn, not >= 99% one color, without framework gaps or uncaught exceptions. (The
# survey's bound is 98%, but LibreSudoku's first frame is a sparse home screen, 98.7% its
# background, drawn before its settings load and it switches to the welcome screen.) Then
# LibreSudoku runs live in a headless cage through tools/wl-inject (420x900, density 1): the
# welcome screen (Start button, sudoku grid lines), Start (a click) to the home screen with
# its navigation bar, Play to the game's quick tour dialog, "Got it" to the game (its number
# pad; the game may resume or stay paused, the board then blurred by a RenderEffect under a
# resume button casting a render node shadow, depending on timing), Back home, the Statistics tab, whose
# second chip row scrolls sideways under the mouse wheel, then More > Folders, the overflow
# menu (a popup window) and "Create a folder" (a dialog window), where "Abc" typed on the
# keyboard lands in the focused text field, Cancel, and Back through Folders, More,
# Statistics and Home to exit. Prints the
# apps' first-frame and main-thread frame times (traverse + Compose recomposition + draw
# record + submit).
#
# rankmyfavs is known to fail inside composition until the translator initializes a new
# instance whose constructor R8 replaced by Object.<init> without running the class's own
# constructor (a ClassCastException to String in navigation setup); the test reports that
# failure as known and skips the app's live run.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
apks=target/apks/compat
sudoku=$apks/com.kaajjo.libresudoku_22.apk
rank=$apks/com.dessalines.rankmyfavs_45.apk
if [ ! -f "$sudoku" ] && [ ! -f "$rank" ]; then
    echo "skip: compose (no APKs in $apks; tests/compat/survey.sh fetches them)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject

root=target/framework-tests/compose
rm -rf "$root" && mkdir -p "$root"

fail() {
    echo "FAIL: $1; log $2:" >&2
    grep -v '\[INFO\]' "$2" | tail -n 60 >&2
    exit 1
}

# gaps <log>: framework gaps and uncaught exceptions (an app's own handler included).
gaps() {
    grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|GlobalExceptionHandler' "$1"
}

# headless <name> <apk> <pkg>: install into a fresh prefix and check the snapshot.
headless() {
    dir=$root/$1
    mkdir -p "$dir"
    DROIDUIN_ROOT=$dir/prefix target/debug/droiduin install --framework target/framework "$2" \
        > "$dir/install.log" 2>&1 || fail "$1 install" "$dir/install.log"
    rm -f "$dir/snapshot.png"
    set +e
    DROIDUIN_ROOT=$dir/prefix XDG_DATA_HOME=$dir/xdg timeout -k 5 90 target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.headless=1 \
        "-J-Ddroiduin.snapshot=$PWD/$dir/snapshot.png" "$3" > "$dir/headless.log" 2>&1
    set -e
    if [ "$1" = rankmyfavs ] && grep -q 'ClassCastException: class [a-z0-9]* cannot be cast to class java.lang.String' "$dir/headless.log"; then
        echo "  known: rankmyfavs fails in composition (translator: R8-inlined constructor)"
        return 1
    fi
    [ -f "$dir/snapshot.png" ] || fail "$1 drew no frame" "$dir/headless.log"
    frac=$(java tests/compat/Compat.java blank "$dir/snapshot.png")
    awk "BEGIN { exit !($frac < 0.99) }" || fail "$1 snapshot is $frac one color" "$dir/headless.log"
    ! gaps "$dir/headless.log" || fail "$1 framework gaps or uncaught exceptions" "$dir/headless.log"
    echo "  $1 snapshot ok ($frac one color): $dir/snapshot.png"
    return 0
}

# live <name> <pkg> <steps>: run in a cage with the prefix of the headless run, data cleared.
live() {
    dir=$root/$1
    rm -rf "$dir/prefix/data/data/$2" "$dir/xdg"
    target/debug/wl-inject --size 420x900 --log "$dir/live.log" --script "$3" -- \
        env DROIDUIN_ROOT="$dir/prefix" XDG_DATA_HOME="$dir/xdg" target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 "$2" \
        || fail "$1 live run" "$dir/live.log"
    ! gaps "$dir/live.log" || fail "$1 framework gaps or uncaught exceptions" "$dir/live.log"
    grep -e '^I/Window: ' "$dir/live.log" | sed "s/^/  $1: /"
}

if [ -f "$sudoku" ] && headless libresudoku "$sudoku" com.kaajjo.libresudoku; then
    d=$root/libresudoku
    cat > "$d/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 60000
wait 2500
screenshot $d/welcome.png
expect-pixel 190 639 #475d92 12
expect-pixel 16 400 #b9b7c0 24
click 209 639
wait 2500
screenshot $d/home.png
expect-pixel 120 880 #eeedf4 6
expect-pixel 185 847 #dce2f9 6
expect-pixel 190 647 #55699a 12
click 209 647
wait 3000
expect-pixel 209 606 #dce2f9 12
click 209 606
wait 1500
screenshot $d/game.png
expect-pixel 33 556 #1d1b20 60
key Escape
wait 2000
screenshot $d/back.png
click 66 860
wait 2000
expect-pixel 74 136 #e0dfe5 10
scroll 200 136 3 0
wait 1500
screenshot $d/scrolled.png
expect-pixel 418 136 #e0dfe5 10
click 351 860
wait 2000
click 88 216
wait 2000
click 392 32
wait 1500
screenshot $d/menu.png
expect-pixel 300 136 #eeedf4 8
click 355 136
wait 1500
type Abc
wait 1000
screenshot $d/typed.png
expect-pixel 88 462 #333339 40
expect-pixel 130 462 #e8e7ef 8
click 248 538
wait 1500
key Escape
wait 1500
key Escape
wait 1500
key Escape
wait 1500
key Escape
wait-exit 10000
STEPS
    live libresudoku com.kaajjo.libresudoku "$d/steps"
fi

if [ -f "$rank" ]; then
    headless rankmyfavs "$rank" com.dessalines.rankmyfavs || true
fi
echo "ok: compose (LibreSudoku snapshot, welcome, Start click, game, tab, wheel scroll, popup, dialog typing)"
