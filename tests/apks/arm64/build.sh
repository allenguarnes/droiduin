#!/bin/sh
# Builds build/arm64.apk: an Activity whose natives live in lib/arm64-v8a/libarm64test.so only
# and the libarm64dep.so it needs, and libarm64cxx.so (C++, with the NDK's libc++_shared.so; no
# x86_64 library), for the arm64 bridge. The libraries are built with clang against the
# NDK-style arm64 sysroot of the bridge's work directory (bridge/guest/ndk_sysroot.sh: bionic
# headers and the guest libc from pinned AOSP sources, no NDK download), so bridge/build.sh
# must have run. It links against the guest's system libraries as an app does (liblog, libandroid,
# libEGL, libGLESv2). Unsigned.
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
sys=$G/guest_system/system/lib64/arm64
$CC_NDK -O2 -fPIC -shared -I"$G/src/libnativehelper/include_jni" -Wl,-soname,libarm64dep.so \
    -o "$out/apk/lib/arm64-v8a/libarm64dep.so" jni/arm64dep.c
$CC_NDK -O2 -fPIC -shared -I"$G/src/libnativehelper/include_jni" \
    -o "$out/apk/lib/arm64-v8a/libarm64test.so" jni/arm64test.c \
    "$sys/liblog.so" "$sys/libandroid.so" "$sys/libEGL.so" "$sys/libGLESv2.so" \
    "$out/apk/lib/arm64-v8a/libarm64dep.so"
$CXX_NDK -std=c++20 -O2 -fPIC -shared -I"$G/src/libnativehelper/include_jni" \
    -o "$out/apk/lib/arm64-v8a/libarm64cxx.so" jni/arm64cxx.cc
cp "$NDK_LIBCXX_SHARED" "$out/apk/lib/arm64-v8a/libc++_shared.so" # as an app ships it
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A assets -o "$out/arm64.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q arm64.apk classes.dex && cd apk && zip -q ../arm64.apk lib/arm64-v8a/*.so)
echo "built $PWD/$out/arm64.apk"
