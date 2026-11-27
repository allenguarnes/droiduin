#!/bin/sh
# Builds build/applinks.apk with SDK build-tools only (no Gradle): the App Links app of
# tests/framework/oauth.sh, signed (v2) with a test key generated once under
# target/test-keys/ (verification checks the signer certificate's SHA-256).
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/unsigned.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
keys=../../../target/test-keys
if [ ! -f "$keys/applinks.p12" ]; then
    mkdir -p "$keys"
    keytool -genkeypair -keystore "$keys/applinks.p12.tmp" -storetype PKCS12 \
        -storepass droiduin -alias applinks -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Droiduin App Links Test' > /dev/null 2>&1
    mv "$keys/applinks.p12.tmp" "$keys/applinks.p12"
fi
"$bt/apksigner" sign --ks "$keys/applinks.p12" --ks-pass pass:droiduin \
    --v1-signing-enabled false --v4-signing-enabled false --out "$out/applinks.apk" \
    "$out/unsigned.apk"
echo "built $PWD/$out/applinks.apk"
