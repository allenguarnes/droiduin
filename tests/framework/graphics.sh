#!/bin/sh
# End-to-end graphics test: tests/framework/graphics/GraphicsTest.java records
# through android.graphics.Canvas under `droiduin exec` with framework.jar,
# renders a PNG through droiduin.graphics.Debug, probes pixels, checks text
# measurement, checks that drop shadows (shadow layers, render-effect shadows, Compose's shape
# and graphics-layer shadows) follow the drawing's alpha and spread past unclipped nodes, and
# prints record/replay/measure timings. GraphicsApiTest.java then checks the
# API around the core canvas (regions, extra draws, text and fill paths, bitmap pixels and
# configs, Camera, Movie, glyph-level text (TextRunShaper, drawGlyphs, MeasuredText,
# Font.getGlyphBounds and getMetrics, text advances under scale X, skew, fake bold, linear
# text, subpixel positioning and HINTING_OFF against AOSP's rule),
# decodes into an existing bitmap (BitmapFactory and BitmapRegionDecoder inBitmap, AOSP's sizes
# for inSampleSize, RGB_565), AnimatedImageDrawable frames, ImageDecoder EXIF orientation,
# decoded color spaces (a Display P3 PNG kept in P3, read and drawn as sRGB), PdfDocument,
# ColorStateListDrawable) on bitmap canvases. RenderScriptTest.java checks RenderScript's CPU
# driver (allocations, intrinsic kernel pixels, compiled scripts refused) and times its blur.
# BitmapGcTest.java churns 1.5 GB of bitmaps under the app VM's GC flags and checks their
# native pixels stay bounded (a collection is requested as they grow).
set -eu
cd "$(dirname "$0")/../.."
fw=target/framework
out=target/graphicstest

[ -f "$fw/framework.jar" ] || sh framework/build.sh

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 21 -XDignore.symbol.file -nowarn -cp "$fw/framework.jar" -d "$out/classes" \
    tests/framework/graphics/GraphicsTest.java tests/framework/graphics/GraphicsApiTest.java \
    tests/framework/graphics/RenderScriptTest.java tests/framework/graphics/BitmapGcTest.java
sh tests/build.sh --release -p droiduin
target/release/droiduin exec "-J-Djava.class.path=$fw/framework.jar:$out/classes" \
    -J-Djava.awt.headless=true GraphicsTest "$out"
target/release/droiduin exec "-J-Djava.class.path=$fw/framework.jar:$out/classes" \
    -J-Djava.awt.headless=true -J-Dgraphics.fixtures="$PWD/tests/framework/graphics" \
    "-J-Ddroiduin.fonts=$fw/fonts" GraphicsApiTest
target/release/droiduin exec "-J-Djava.class.path=$fw/framework.jar:$out/classes" \
    -J-Djava.awt.headless=true RenderScriptTest
target/release/droiduin exec "-J-Djava.class.path=$fw/framework.jar:$out/classes" \
    -J-Djava.awt.headless=true -J-Xmx512m -J-XX:+ExplicitGCInvokesConcurrent BitmapGcTest
