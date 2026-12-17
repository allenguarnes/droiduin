#!/bin/sh
# End-to-end drawable test: builds framework.jar and framework-res.apk (if missing) and the
# drawables test APK, runs it headless with `droiduin run` at density 2, and checks the app's
# log: density selection (an xhdpi variant) and scaling (an mdpi-only PNG), the drawable cache,
# BitmapFactory density handling (and inSampleSize before it for a resource; null, never an
# exception, for an unknown id, null Resources, a non-image resource or a bad path), ImageDecoder
# resource sources (decoded twice, not scaled up, a nine-patch), a grayscale PNG as an ALPHA_8
# mask, tinted, <shape>/<selector>/<layer-list>/nine-patch/<bitmap> tiles
# (a shape color naming a theme attribute the theme doesn't set reads as unset; an oval with no
# fill color takes its tint's color, from a color list of theme attributes, pressed too), the theme's
# Material Button background (ripple > inset > shape, its padding), View background state
# and padding, and pixel probes of everything drawn into a recording canvas, replayed to a PNG
# in the app (Debug.renderPng) and decoded back, including the Button unpressed (its pressed
# ripple is in the animation test); and a RenderNode (transform, alpha, outline clip) drawn
# twice at two offsets, then re-recorded alone, then discarded; an adaptive icon cut to
# framework-res's config_icon_mask (a rounded square, not a circle). Then resource-free graphics checks
# (Canvases.java): regions, xfermodes, Matrix math (SkMatrix results), a Canvas drawing into a
# bitmap (matrix and clip across flushes, immutable bitmap rejected, asShared; not hardware
# accelerated, drawDoubleRoundRect, a draw filter clearing anti-aliasing, concat(Matrix44); batched draws, exact clips
# across reads, a worker thread), long colors and color spaces (a long paint color, a drawn
# shadow layer), Path.op, Path.isConvex, a gradient of long colors, text on a path, ColorMatrix (concat order, rotate, YUV, its filter's pixels); level drawables from XML (<rotate>, <clip>, <scale>, <level-list>)
# drawn at several levels and probed (Levels.java). New Canvas/Bitmap/Paint/Path/Matrix/Color checks go in
# Canvases.java; drawable, resource and RenderNode checks in MainActivity. Prints the app's
# decode, cache, bitmap replay and canvas batch timings.
# offsets, then re-recorded alone, then discarded; view trees drawn the same way: custom child
# drawing order and Z order (pixels and tap hit-testing), clip to a round-rect outline, a
# frame rounding whatever setBackground gets (setBackgroundColor goes through it: a pill),
# foreground gravity (a color without intrinsic height under fill_horizontal|top), foreground
# tint and foregroundInsidePadding (framework screen_simple's content frame keeps its
# foreground inside the padding), view overlays (a drawable and a view above a group's
# children, a plain view's drawable, clear), and
# elevation shadows (darker below the card than above it; shadow colors), render node
# shadows only inside Canvas.enableZ, and a view blurred by a RenderEffect. Prints the cost of
# ten elevated cards. Prints the app's decode, cache and bitmap
# replay timings.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/drawables/build.sh > /dev/null
sh tests/build.sh

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/drawables
# The renders go to a folder of their own, named on the command line (drawables.dir, which
# the app doesn't read) so the sandbox shows the app the whole folder: it writes more renders
# beside render.png. The sandbox shows no folder that holds the prefix.
rm -rf "$root" && mkdir -p "$root/out"
apk=tests/apks/drawables/build/drawables.apk
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 -J-Ddrawables.dir="$PWD/$root/out" \
    -J-Ddrawables.out="$PWD/$root/out/render.png" -J-Ddrawables.apk="$PWD/$apk" \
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
D/Drawables: decodeResource sampled=4x4 density=320 out=2 unscaled=2 density=160 pixel=ff0000ff
D/Drawables: decode failures unknown=null nullRes=null color=null xml=null nullPath=null missing=null inBitmap=Problem decoding into existing bitmap
D/Drawables: ImageDecoder only_mdpi 5x5 density=160 again=5x5 patch NinePatchDrawable 8x8 padding Rect(2, 2 - 2, 2)
D/Drawables: alpha mask ALPHA_8 16x16 tinted=00000000,ff0000ff color image=ARGB_8888 ImageDecoder=ALPHA_8 00000000,ff000000
D/Drawables: rounded GradientDrawable padding Rect(6, 8 - 10, 12)
D/Drawables: unsetAttr GradientDrawable color=null
D/Drawables: selector stateful=true states=2 current normal=ff0000ff pressed=ffff0000
D/Drawables: layers count=3 strip found=true accent resolved=true
D/Drawables: patch 8x8 padding Rect(2, 2 - 2, 2)
D/Drawables: built patch chunk=true 8x8 padding Rect(1, 2 - 3, 4)
D/Drawables: bitmap pixel00=ffff00ff pixel33=80000000 pixel12=ff00ffff bytes=64
D/Drawables: extractAlpha ALPHA_8 80000000,ff000000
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
D/Drawables: dashed rounded stroke dashes on the top edge=4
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
D/Drawables: probe tinted bare oval center = ff1ed760
D/Drawables: probe tinted bare oval corner = ffffffff
D/Drawables: probe tinted bare oval pressed = ff0000ff
D/Drawables: probe button inset = ffffffff
D/Drawables: probe button normal = ffd6d7d7
D/Drawables: rendernode valid=true accelerated=true ids distinct=true memory=true
D/Drawables: probe node a center = ffff7f7f
D/Drawables: probe node a outline corner = ffffffff
D/Drawables: probe node a scaled away = ffffffff
D/Drawables: probe node b center = ffff7f7f
D/Drawables: probe node re-recorded a center = ff7f7fff
D/Drawables: probe node re-recorded b center = ff7f7fff
D/Drawables: rendernode discarded valid=false
D/Drawables: probe node discarded b center = ffffffff
D/Drawables: adaptive icon mask=[0.0,0.0][100.0,100.0] layer=[-25,-25][125,125] corner=00000000 near corner=ff7f0080 edge=ff7f0080
D/Drawables: graphics region=[5,5][10,10] xfermode=true
D/Drawables: matrix FILL=[2,0,0,0,4,0,0,0,1] START=[2,0,0,0,2,0,0,0,1] CENTER=[2,0,0,0,2,50,0,0,1] END=[2,0,0,0,2,100,0,0,1] empty=falsetrue poly2=[0,-2,0,2,0,0,0,0,1] poly3=[2,1,1,0,3,1,0,0,1] poly4=truetruefalse poly5=IllegalArgument inv=true[0.5,0,-5,0,0.25,-5,0,0,1] mapRect=true[-20.0,0.0][0.0,10.0] skew=false[0.0,0.0][20.0,10.0] sincos=[0,-1,10,1,0,0,0,0,1] vec=1.0,0.0 eq=truetrue stays=false
D/Drawables: canvas empty=0x0 size=4x4 pixels ff0000ff ffff0000 ffff0000 ff0000ff ffffff00 ff0000ff ffffff00 small=ff0000ff immutable=IllegalState shared=true,true,false,ffff0000
D/Drawables: canvas gaps accelerated=false doubleRoundRect=ffff0000,0,0 drawFilter aa=true filtered=false kept=true matrix44=ffff0000,0 mirrored=0,-1,20
D/Drawables: canvas batch many=ff000000,ff0001f3 clip=ffffffff,ffffffff,ffff0000 inSave=ffffffff,ff0000ff after=ffffffff,ffffffff,ff00ff00 gen pending=true flushed=true worker=ff123456,ff123456 errors=0
D/Drawables: colors srgb=true red=0.2 argb=ff336699 p3=Display P3,false,true p3red=ffff0000 valueOf=7 convert=Color(0.91748047, 0.20031738, 0.1385498, 1.0, Display P3) linear=0.2140 paint=ffff0000,true,true shadow=1.0,8.0,ff0000ff drawn=ffff0000,e70000ff,0 cleared=0.0
D/Drawables: pathOp intersect=true[2.0,2.0][4.0,4.0] difference=[0.0,0.0][4.0,4.0] union=[0.0,0.0][6.0,6.0] empty=true xor=[0.0,0.0][6.0,6.0] pixels ff00ff00 0 ff00ff00
D/Drawables: pathShapes convex=true,false,false longGradient=fffc0003,ff0300fc textOnPath=true,false,LEFT
D/Drawables: colorMatrix post=2.0,10.0 pre=2.0,20.0 rotate=1,-1 yuvRoundTrip=true equals=true pixels ff363636 ff008000 ff00ffff get=true
D/Drawables: levels rotate from=0.0 to=180.0 pivot=0.5,0.5 rel=true,true 0=rb 5000=rb 10000=br
D/Drawables: levels clip ClipDrawable 0=00 5000=g0 10000=gg
D/Drawables: levels scale ScaleDrawable 0=00 5000=g0 10000=gg
D/Drawables: levels list LevelListDrawable 0=r 3=g 7=0 15=b 21=0 built=rb0 current=true
D/Drawables: overlay same=true moved=true invalidations=2 callback=true
D/Drawables: probe order reversed = ffff0000
D/Drawables: probe order z = ff00ff00
D/Drawables: order tap reversed=red z=green
D/Drawables: probe outline clip corner = ffffffff
D/Drawables: probe outline clip center = ff0000ff
D/Drawables: probe pill path corner = ffffffff
D/Drawables: probe pill path center = ffff0169
D/Drawables: probe pill node corner = ffffffff
D/Drawables: probe pill node center = ffff0169
D/Drawables: probe foreground top gravity = ff0000ff
D/Drawables: probe foreground fill = ffffffff
D/Drawables: probe foreground tint = ff00ff00
D/Drawables: probe foreground in padding false = ffff0000
D/Drawables: probe foreground in padding true = ffffffff
D/Drawables: probe overlay drawable = ffff0000
D/Drawables: probe overlay view = ff00ff00
D/Drawables: probe overlay on view = ffff0000
D/Drawables: probe overlay view content = ffffff00
D/Drawables: probe overlay cleared = ff0000ff
D/Drawables: shadow below darker=true above shaded=true far clear=true card=ffffffff gray=true
D/Drawables: shadow colored red=true
D/Drawables: node shadow accelerated=true outside z=ffffffff in z darker=true
D/Drawables: effect blur spread=true far clear=true'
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
echo "ok: drawables ($(echo "$want" | wc -l) checks, render in $root/out/render.png)"
