#!/bin/sh
# Builds three APKs of one app (com.example.hybrid) whose native code is split between ABIs,
# for ARM translation's install plans (tests/framework/arm64-bridge.sh):
#   build/hybrid.apk          libhx.so and libshared.so for x86_64 and arm64-v8a, libharm.so
#                             for arm64-v8a only: x86_64's run natively, libharm.so and the
#                             arm64 libshared.so it needs through the bridge
#   build/hybrid-cross.apk    the same, but the x86_64 libhx.so needs libharm.so, which is
#                             ARM's only: the whole arm64 set runs through the bridge
#   build/hybrid-refused.apk  that, plus an x86_64-only library: neither set is complete
# The arm64 libraries are built as tests/apks/arm64's (bridge/build.sh must have run), the
# x86_64 ones as tests/apks/ndk's (clang, no NDK). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
root=$(cd ../../.. && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/stubs" "$out/apk/lib/arm64-v8a" "$out/apk/lib/x86_64" "$out/cross"
G=${DROIDUIN_BRIDGE_DIR:-$root/target/bridge}
. "$root/bridge/guest/ndk_sysroot.sh"
jni=$G/src/libnativehelper/include_jni
arm="$CC_NDK -O2 -fPIC -shared -I$jni"
x86="clang --target=x86_64-linux-android24 -fuse-ld=lld -shared -fPIC -nostdlib -ffreestanding -O2 -I$jni"
a=$out/apk/lib/arm64-v8a
x=$out/apk/lib/x86_64
$arm -Wl,-soname,libshared.so -o "$a/libshared.so" jni/shared.c
$arm -DNAME=x86Arch -o "$a/libhx.so" jni/natives.c "$a/libshared.so"
$arm -DNAME=armArch -o "$a/libharm.so" jni/natives.c "$a/libshared.so"
$x86 -Wl,-soname,libshared.so -o "$x/libshared.so" jni/shared.c
$x86 -DNAME=x86Arch -o "$x/libhx.so" jni/natives.c "$x/libshared.so"
# The cross variant's libhx.so: linked to a stand-in libharm.so that is not packaged.
$x86 -x c /dev/null -Wl,-soname,libharm.so -o "$out/stubs/libharm.so"
$x86 -DNAME=x86Arch -o "$out/cross/libhx.so" jni/natives.c "$x/libshared.so" \
    -Wl,--no-as-needed "$out/stubs/libharm.so"

javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/hybrid.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q hybrid.apk classes.dex && cd apk && zip -q ../hybrid.apk lib/*/*.so)
cp "$out/hybrid.apk" "$out/hybrid-cross.apk"
cp "$out/cross/libhx.so" "$x/libhx.so"
(cd "$out/apk" && zip -q ../hybrid-cross.apk lib/x86_64/libhx.so)
cp "$out/hybrid-cross.apk" "$out/hybrid-refused.apk"
cp "$x/libshared.so" "$x/libonly.so"
(cd "$out/apk" && zip -q ../hybrid-refused.apk lib/x86_64/libonly.so)
echo "built $PWD/$out/hybrid.apk"
