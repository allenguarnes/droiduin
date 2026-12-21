#!/bin/sh
# Builds build/surfacecontrol.apk, the SurfaceControl test app run by
# tests/framework/surfacecontrol.sh: layers under a SurfaceView's SurfaceControl and the
# window's root, drawn through Surface(SurfaceControl) with lockCanvas and EGL, changed by
# transactions; LifecycleActivity, SurfaceView lifecycle checks; HideActivity, surfaces hidden
# without being destroyed; and LayersActivity, native layers (ASurfaceControl), whose code
# (lib/x86_64/liblayers.so) is built without an NDK as xproc-surface's is.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes" "$out/stubs" "$out/apk/lib/x86_64"
cc="clang --target=x86_64-linux-android29 -fuse-ld=lld -shared -fPIC -nostdlib"
for lib in c log android nativewindow EGL GLESv2; do
    $cc -x c /dev/null -Wl,-soname,lib$lib.so -o "$out/stubs/lib$lib.so"
done
$cc -O1 -ffreestanding -o "$out/apk/lib/x86_64/liblayers.so" jni/layers.c \
    -L"$out/stubs" -lc -llog -landroid -lnativewindow -lEGL -lGLESv2
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 29 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/surfacecontrol.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 29 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q surfacecontrol.apk classes.dex && cd apk && zip -q ../surfacecontrol.apk lib/x86_64/*.so)
echo "built $PWD/$out/surfacecontrol.apk"
