#!/bin/sh
# Builds build/xproc-surface.apk with SDK build-tools and clang (no Gradle, no NDK needed): an
# Activity with a SurfaceView that parcels its Surface to a service in a process of its own
# (:gpu), whose native code (lib/x86_64/libxproc.so) draws into it through ANativeWindow and
# EGL. Without an NDK there are no bionic headers or libraries, so jni/xproc.c declares what
# it uses and links against empty stand-ins with bionic's sonames; the runtime's shim provides
# them. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/stubs" "$out/apk/lib/x86_64"
cc="clang --target=x86_64-linux-android24 -fuse-ld=lld -shared -fPIC -nostdlib"
for lib in c log android EGL GLESv2; do
    $cc -x c /dev/null -Wl,-soname,lib$lib.so -o "$out/stubs/lib$lib.so"
done
$cc -O1 -ffreestanding -o "$out/apk/lib/x86_64/libxproc.so" jni/xproc.c \
    -L"$out/stubs" -lc -llog -landroid -lEGL -lGLESv2

javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/xproc-surface.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q xproc-surface.apk classes.dex && cd apk && zip -q ../xproc-surface.apk lib/x86_64/*.so)
echo "built $PWD/$out/xproc-surface.apk"
