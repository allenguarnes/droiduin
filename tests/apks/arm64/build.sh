#!/bin/sh
# Builds build/arm64.apk: an Activity whose natives live in lib/arm64-v8a/libarm64test.so only
# (no x86_64 library), for the arm64 bridge. The library is built with clang against the
# NDK-style arm64 sysroot of the bridge's work directory (bridge/guest/ndk_sysroot.sh: bionic
# headers and the guest libc from pinned AOSP sources, no NDK download), so bridge/build.sh
# must have run. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
root=$(cd ../../.. && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/apk/lib/arm64-v8a"
G=${DROIDUIN_BRIDGE_DIR:-$root/target/bridge}
. "$root/bridge/guest/ndk_sysroot.sh"
# jni.h: AOSP libnativehelper's, as the bridge build fetched it.
$CC_NDK -O2 -fPIC -shared -I"$G/src/libnativehelper/include_jni" \
    -o "$out/apk/lib/arm64-v8a/libarm64test.so" jni/arm64test.c
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/arm64.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q arm64.apk classes.dex && cd apk && zip -q ../arm64.apk lib/arm64-v8a/*.so)
echo "built $PWD/$out/arm64.apk"
