#!/bin/sh
# Builds the starting-window test apps of tests/framework/starting.sh, one activity that
# sleeps a second in onCreate: build/starting.apk, themed with a colored windowBackground, and
# build/splash.apk (package com.example.splash), themed with the Android 12 splash screen
# attributes (background and icon), and build/layers.apk (com.example.layers), whose window
# background is a launch screen layer-list (a color, the icon centered). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/gen"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
# link MANIFEST ARGS...
link() {
    manifest=$1
    shift
    "$bt/aapt2" link -I "$jar" --manifest "$manifest" --java "$out/gen" \
        --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        "$@" "$out/res.zip"
}
link AndroidManifest.xml -o "$out/starting.apk"
for v in splash:Splash layers:Layers; do
    sed "s/@style\/Theme.Slow/@style\/Theme.${v#*:}/" AndroidManifest.xml > "$out/${v%:*}.xml"
    link "$out/${v%:*}.xml" --rename-manifest-package "com.example.${v%:*}" \
        -o "$out/${v%:*}.apk"
done
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
for apk in starting splash layers; do (cd "$out" && zip -q $apk.apk classes.dex); done
echo "built $PWD/$out/starting.apk, splash.apk, layers.apk"
