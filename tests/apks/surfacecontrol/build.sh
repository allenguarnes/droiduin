#!/bin/sh
# Builds build/surfacecontrol.apk, the SurfaceControl test app run by
# tests/framework/surfacecontrol.sh: layers under a SurfaceView's SurfaceControl and the
# window's root, drawn through Surface(SurfaceControl) with lockCanvas and EGL, changed by
# transactions; LifecycleActivity, SurfaceView lifecycle checks; and HideActivity, surfaces
# hidden without being destroyed.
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
    --min-sdk-version 29 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/surfacecontrol.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 29 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q surfacecontrol.apk classes.dex)
echo "built $PWD/$out/surfacecontrol.apk"
