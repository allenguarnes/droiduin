#!/bin/sh
# End-to-end drawable test: builds framework.jar and framework-res.apk (if missing) and the
# drawables test APK, runs it headless with `droiduin run` at density 2, and checks the app's
# log: density selection (an xhdpi variant) and scaling (an mdpi-only PNG), the drawable cache,
# BitmapFactory density handling, <shape>/<selector>/<layer-list>/nine-patch/<bitmap> tiles,
# the theme's Material Button background (ripple > inset > shape, its padding), View
# background state and padding, and pixel probes of everything drawn into a recording canvas,
# replayed to a PNG in the app (Debug.renderPng) and decoded back, including the Button
# default and pressed; and a RenderNode (transform, alpha, outline clip) drawn twice at two
# offsets, then re-recorded alone, then discarded. Prints the app's decode, cache and bitmap
# replay timings.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/drawables/build.sh > /dev/null
cargo build -q

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/drawables
rm -rf "$root" && mkdir -p "$root"
apk=tests/apks/drawables/build/drawables.apk
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 \
    -J-Ddrawables.out="$PWD/$root/render.png" -J-Ddrawables.apk="$PWD/$apk" \
    "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^[DE]/Drawables: ' || true)
want='D/Drawables: dot 8x8 density=320 pixel=ff00ff00
D/Drawables: only_mdpi 10x10 bitmap=10x10
D/Drawables: cache shared state=true bitmap=true distinct=true
D/Drawables: decodeResource scaled=10 density=320 unscaled=5 density=160
D/Drawables: rounded GradientDrawable padding Rect(6, 8 - 10, 12)
D/Drawables: selector stateful=true states=2 current normal=ff0000ff pressed=ffff0000
D/Drawables: layers count=3 strip found=true accent resolved=true
D/Drawables: patch 8x8 padding Rect(2, 2 - 2, 2)
D/Drawables: bitmap pixel00=ffff00ff pixel33=80000000 pixel12=ff00ffff bytes=64
D/Drawables: shapes oval width=40 padding=true[1,2][3,4] paint shape=RoundRectShape mutate=true
D/Drawables: button background RippleDrawable > InsetDrawable > GradientDrawable padding 24,20,24,20 size 240x96
D/Drawables: view selector pressed=ffff0000 released=ff0000ff
D/Drawables: view padding from background 2,8,10,12
D/Drawables: png 500x260
D/Drawables: probe dot = ff00ff00
D/Drawables: probe only_mdpi inside = ff0000ff
D/Drawables: probe only_mdpi outside = ffffffff
D/Drawables: probe rounded corner = ffffffff
D/Drawables: probe rounded stroke = ff0000ff
D/Drawables: probe rounded fill = ff00ff00
D/Drawables: probe selector normal = ff0000ff
D/Drawables: probe selector pressed = ffff0000
D/Drawables: probe layers edge = ffff0000
D/Drawables: probe layers inset = ff00ff00
D/Drawables: probe layers strip matches=true
D/Drawables: probe patch corner = ffff0000
D/Drawables: probe patch fixed row = ffff0000
D/Drawables: probe patch center = ff0000ff
D/Drawables: probe patch far corner = ffff0000
D/Drawables: probe bitmap 0,0 = ffff00ff
D/Drawables: probe bitmap 1,2 = ff00ffff
D/Drawables: probe canvas bitmap drawn = ffff0000
D/Drawables: probe canvas bitmap later = ff00ff00
D/Drawables: probe oval center = ff0000ff
D/Drawables: probe oval corner = ffffffff
D/Drawables: probe paint center = ffff0000
D/Drawables: probe paint corner = ffffffff
D/Drawables: probe tiles 0,0 = ff000000
D/Drawables: probe tiles 1,0 = ffffffff
D/Drawables: probe tiles 1,1 = ff000000
D/Drawables: probe button inset = ffffffff
D/Drawables: button normal=ffd6d7d7 pressed=ffabacac darker=true
D/Drawables: rendernode valid=true accelerated=true ids distinct=true memory=true
D/Drawables: probe node a center = ffff7f7f
D/Drawables: probe node a outline corner = ffffffff
D/Drawables: probe node a scaled away = ffffffff
D/Drawables: probe node b center = ffff7f7f
D/Drawables: probe node re-recorded a center = ff7f7fff
D/Drawables: probe node re-recorded b center = ff7f7fff
D/Drawables: rendernode discarded valid=false
D/Drawables: probe node discarded b center = ffffffff'
if [ "$got" != "$want" ]; then
    echo "FAIL: app log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi

echo "$log" | grep '^I/Drawables: ' | sed 's/^/  /'
echo "ok: drawables ($(echo "$want" | wc -l) checks, render in $root/render.png)"
