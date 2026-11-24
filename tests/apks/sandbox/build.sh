#!/bin/sh
# Builds build/sandbox.apk with SDK build-tools and clang (no Gradle, no NDK): an Activity
# that probes the sandbox from Java and from lib/x86_64/libsandboxprobe.so (jni/probe.c,
# declared libc and JNI by hand as in tests/apks/ndk, linked against an empty libc stand-in;
# the runtime's shim provides it). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/stubs" "$out/apk/lib/x86_64"
cc="clang --target=x86_64-linux-android24 -fuse-ld=lld -shared -fPIC -nostdlib"
$cc -x c /dev/null -Wl,-soname,libc.so -o "$out/stubs/libc.so"
$cc -O1 -o "$out/apk/lib/x86_64/libsandboxprobe.so" jni/probe.c -L"$out/stubs" -lc

javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/sandbox.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q sandbox.apk classes.dex && cd apk && zip -q ../sandbox.apk lib/x86_64/*.so)
echo "built $PWD/$out/sandbox.apk"
