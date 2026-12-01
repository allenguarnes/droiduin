#!/bin/sh
# Builds build/gl.apk, the SurfaceView/GLES test app run by tests/framework/gl.sh:
# a SurfaceView drawn with lockCanvas from a thread and a GLSurfaceView (GLES 2 + GLUtils), an
# on-top SurfaceView larger than its parent, TextureViews (EGL14 and lockCanvas) and a HARDWARE
# bitmap. Compiles
# against framework.jar too for droiduin's frame copy (timed by the app).
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build
framework=../../../target/framework/framework.jar

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/gl.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar:$framework" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$framework" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q gl.apk classes.dex)
echo "built $PWD/$out/gl.apk"
