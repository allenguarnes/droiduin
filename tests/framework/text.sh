#!/bin/sh
# End-to-end text test: tests/framework/text/TextTest.java shapes, measures, lays out
# (StaticLayout, BoringLayout, spans) and draws text through android.graphics and android.text
# under `droiduin exec` with framework.jar and the bundled fonts, renders PNGs through
# droiduin.graphics.Debug, probes pixels, and prints measure/layout/record/replay timings.
set -eu
cd "$(dirname "$0")/../.."
fw=target/framework
out=target/texttest

[ -f "$fw/framework.jar" ] || sh framework/build.sh
[ -f "$fw/fonts/Roboto-Regular.ttf" ] || sh framework/fonts/build.sh

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 21 -XDignore.symbol.file -nowarn -cp "$fw/framework.jar" -d "$out/classes" \
    tests/framework/text/TextTest.java
sh tests/build.sh --release -p droiduin
# Emoji pixel checks need a color emoji font on the host.
color_emoji=false
fc-list ':color=true' family 2>/dev/null | grep -q . && color_emoji=true
target/release/droiduin exec "-J-Djava.class.path=$fw/framework.jar:$out/classes" \
    -J-Djava.awt.headless=true "-J-Ddroiduin.test.colorEmoji=$color_emoji" "-J-Ddroiduin.fonts=$fw/fonts" TextTest "$out"
