#!/bin/sh
# Builds build/renderscale.apk, the app tests/framework/renderscale.sh runs at each render
# scale: a layout in dp with a SurfaceView, two tap targets and a corner marker, which logs
# its display metrics.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 30 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/renderscale.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 30 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q renderscale.apk classes.dex)
echo "built $PWD/$out/renderscale.apk"
