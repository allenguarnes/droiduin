#!/bin/sh
# Builds build/codec.apk, the MediaCodec/MediaExtractor test app run by
# tests/framework/codec.sh, with the media fixtures in <assets-dir> (generated at test time by
# that script) stored uncompressed so they have asset descriptors.
# usage: build.sh <assets-dir>
set -eu
assets=$(realpath "$1")
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml -A "$assets" \
    -0 m4a -0 aac -0 ogg -0 mp4 -0 webm \
    --min-sdk-version 23 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/codec.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 23 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q codec.apk classes.dex)
echo "built $PWD/$out/codec.apk"
