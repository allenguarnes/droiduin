#!/bin/sh
# Word Search (in.playsimple.wordsearch), a Flutter game, opt-in (not part of tests/gate.sh),
# in a headless cage (tools/wl-inject, 450x800, density 1; screenshots in
# target/compat/wordsearch/). Flutter runs Dart on the main thread, through an NDK ALooper
# timerfd on the Java main Looper: without it the game never leaves its splash screen.
# FlutterView asks for unbatched input (View.requestUnbufferedDispatch) on every DOWN.
#
# From fresh data: get past the splash to level 1's privacy dialog (its green Accept button),
# accept it, drag-select the tutorial's first word (W-I-N, diagonal), which must highlight
# it, then close the window: the app must exit with 0.
#
# usage: tests/compat/wordsearch.sh   (WORDSEARCH_APKS: a directory with the base.apk and
# split APKs of in.playsimple.wordsearch; default target/apks/compat/wordsearch)
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
dir=${WORDSEARCH_APKS:-target/apks/compat/wordsearch}
[ -f "$dir/base.apk" ] || { echo "skip: no Word Search APKs in $dir (set WORDSEARCH_APKS)"; exit 0; }
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

pkg=in.playsimple.wordsearch
root=$PWD/target/compat/wordsearch
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
mkdir -p "$root"
d=$PWD/target/debug/droiduin
fw=$PWD/target/framework
$d install --framework "$fw" "$dir"/*.apk > "$root.install.log" 2>&1 || {
    echo "FAIL: installing Word Search:" >&2
    cat "$root.install.log" >&2
    exit 1
}
$d clear-data "$pkg" > /dev/null
rm -f "$root/play.log" "$root"/play-*.png "$root/play.steps"

# The tutorial grid (4x4): W at (103, 460), I at (185, 378), N at (265, 295); the selection
# band between W and I turns #88bfff once the word is found.
cat > "$root/play.steps" << EOF
wait-log "On method call triggered:dartChannelInitialized" 180000
wait 15000
screenshot $root/play-1-welcome.png
expect-pixel 225 485 #34d124 40
click 225 485
wait 4000
screenshot $root/play-2-tutorial.png
drag 103 460 265 295 600
wait 3000
screenshot $root/play-3-word.png
expect-pixel 143 418 #88bfff 30
close-window
wait-exit 30000
EOF
timeout 600 target/debug/wl-inject --size 450x800 --log "$root/play.log" \
    --script "$root/play.steps" -- \
    env DROIDUIN_HOST=none DROIDUIN_AUDIO=null "DROIDUIN_ROOT=$DROIDUIN_ROOT" \
    "XDG_DATA_HOME=$XDG_DATA_HOME" "$d" run --framework "$fw" -J-Ddroiduin.density=1 \
    "$pkg" > "$root/play.out" 2>&1 || {
    echo "FAIL: Word Search; log: $root/play.log, steps: $root/play.out" >&2
    tail -n 3 "$root/play.out" >&2
    exit 1
}
if grep -E "^(\[[^]]*\] )?E/AndroidRuntime|FATAL" "$root/play.log" > /dev/null; then
    echo "FAIL: crash in $root/play.log:" >&2
    grep -E "^(\[[^]]*\] )?E/AndroidRuntime|FATAL" "$root/play.log" | head -n 5 >&2
    exit 1
fi
grep -q "process $pkg (pid [0-9]*) exited with 0$" "$root/play.log" || {
    echo "FAIL: Word Search did not exit cleanly; $root/play.log" >&2
    exit 1
}
echo "ok: wordsearch (screenshots in $root)"
