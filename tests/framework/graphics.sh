#!/bin/sh
# End-to-end graphics test: tests/framework/graphics/GraphicsTest.java records
# through android.graphics.Canvas under `droiduin exec` with framework.jar,
# renders a PNG through droiduin.graphics.Debug, probes pixels, checks text
# measurement, and prints record/replay/measure timings.
set -eu
cd "$(dirname "$0")/../.."
fw=target/framework
out=target/graphicstest

[ -f "$fw/framework.jar" ] || sh framework/build.sh

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 21 -XDignore.symbol.file -nowarn -cp "$fw/framework.jar" -d "$out/classes" \
    tests/framework/graphics/GraphicsTest.java
cargo build -q --release -p droiduin
target/release/droiduin exec "-J-Djava.class.path=$fw/framework.jar:$out/classes" \
    -J-Djava.awt.headless=true GraphicsTest "$out"
