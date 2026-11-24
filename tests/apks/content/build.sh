#!/bin/sh
# Builds build/content.apk with SDK build-tools only (no Gradle): the app of
# tests/framework/content.sh (preferences, resources, storage, assets, fonts, intents,
# permissions, content providers, broadcasts). The font asset
# is the bundled Droid Sans Mono (framework/fonts/build.sh), copied at build time; .bin
# assets are stored uncompressed (openFd).
# Signed (v1, v2, v3) with a test key generated once under target/test-keys/.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
fonts=../../../target/framework/fonts
[ -f "$fonts/DroidSansMono.ttf" ] || sh ../../../framework/fonts/build.sh > /dev/null
cp -r assets "$out/assets"
mkdir -p "$out/assets/fonts" && cp "$fonts/DroidSansMono.ttf" "$out/assets/fonts/mono.ttf"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -0 bin -o "$out/content.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q content.apk classes.dex)
keys=../../../target/test-keys
if [ ! -f "$keys/content.p12" ]; then
    mkdir -p "$keys"
    keytool -genkeypair -keystore "$keys/content.p12.tmp" -storetype PKCS12 \
        -storepass droiduin -alias content -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Droiduin Content Test' > /dev/null 2>&1
    mv "$keys/content.p12.tmp" "$keys/content.p12"
fi
"$bt/apksigner" sign --ks "$keys/content.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/content-signed.apk" "$out/content.apk"
mv "$out/content-signed.apk" "$out/content.apk"
echo "built $PWD/$out/content.apk"
