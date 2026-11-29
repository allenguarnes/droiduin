#!/bin/sh
# Builds build/credential-client.apk with SDK build-tools only (no Gradle): the app that asks
# Credential Manager for passwords and passkeys in tests/framework/credentials.sh. Signed with
# the test key "credentials": the provider sees that certificate as the caller's.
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
    --min-sdk-version 34 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/unsigned.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 34 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
"$bt/apksigner" sign --ks "$(test_key credentials)" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/credential-client.apk" "$out/unsigned.apk"
echo "built $PWD/$out/credential-client.apk"
