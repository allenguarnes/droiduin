#!/bin/sh
# Builds build/gamepad-tester.apk (tests/framework/gamepad-tester.sh) with SDK build-tools only
# (no Gradle), signed with a test key so the same APK also installs on a phone, to compare.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 31 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/unsigned.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 31 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
"$bt/apksigner" sign --ks "$(test_key gamepad-tester)" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/gamepad-tester.apk" "$out/unsigned.apk"
echo "built $PWD/$out/gamepad-tester.apk"
