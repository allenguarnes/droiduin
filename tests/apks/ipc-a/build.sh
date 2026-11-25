#!/bin/sh
# Builds build/ipc-a.apk with SDK build-tools only (no Gradle): the client side of
# tests/framework/ipc.sh, calling ipc-b's AIDL service (../ipc-b/aidl, compiled by the SDK's
# aidl) across apps. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/gen"
"$bt/aidl" --lang=java -I ../ipc-b/aidl -o "$out/gen" $(find ../ipc-b/aidl -name '*.aidl')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/ipc-a.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q ipc-a.apk classes.dex)
echo "built $PWD/$out/ipc-a.apk"
