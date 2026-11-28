#!/bin/sh
# Builds build/ipc-b.apk with SDK build-tools only (no Gradle): the service side of
# tests/framework/ipc.sh, an AIDL service (aidl/, compiled by the SDK's aidl) it registers
# with droiduin-system for ipc-a. Signed with the test key "ipc", as ipc-c is (whose signature
# permission it requests).
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/gen"
"$bt/aidl" --lang=java -I aidl -o "$out/gen" $(find aidl -name '*.aidl')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/unsigned.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
"$bt/apksigner" sign --ks "$(test_key ipc)" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/ipc-b.apk" "$out/unsigned.apk"
echo "built $PWD/$out/ipc-b.apk"
