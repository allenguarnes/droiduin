#!/bin/sh
# Builds build/netescape.apk (with the INTERNET permission) and build/netescape-offline.apk
# (without, package com.example.netescape.offline) with SDK build-tools and clang (no Gradle,
# no NDK): an Activity whose native library (jni/escape.c, libc and JNI declared by hand as in
# tests/apks/sandbox, linked against an empty libc stand-in; the runtime's shim provides it)
# tries the network escapes tests/framework/netescape.sh checks. Unsigned.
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
$cc -O1 -o "$out/apk/lib/x86_64/libescape.so" jni/escape.c -L"$out/stubs" -lc

javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
for variant in netescape netescape-offline; do
    manifest=AndroidManifest.xml
    [ "$variant" = netescape ] || manifest=AndroidManifest-offline.xml
    "$bt/aapt2" link -I "$jar" --manifest "$manifest" \
        --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/$variant.apk"
    (cd "$out" && zip -q "$variant.apk" classes.dex && cd apk &&
        zip -q "../$variant.apk" lib/x86_64/*.so)
done
echo "built $PWD/$out/netescape.apk"
