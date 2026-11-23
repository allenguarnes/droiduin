#!/bin/sh
# Builds build/packages.apk and build/ext.apk with SDK build-tools only (no Gradle): the app
# of tests/framework/packages.sh and its plugin (ext/: no launcher activity, a feature and
# meta-data naming its one class, as a manga reader's extension has), which the app carries
# as assets/ext.apk. The plugin is signed (v1, v2, v3) with a test key generated once under
# target/test-keys/; the app is unsigned.
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/ext/classes" "$out/classes" "$out/assets"
"$bt/aapt2" compile --dir ext/res -o "$out/ext/res.zip"
"$bt/aapt2" link -I "$jar" --manifest ext/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 3 --version-name 1.4.3 \
    -o "$out/ext/ext.apk" "$out/ext/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/ext/classes" $(find ext/src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out/ext" $(find "$out/ext/classes" -name '*.class')
(cd "$out/ext" && zip -q ext.apk classes.dex)
keys=../../../target/test-keys
if [ ! -f "$keys/packages-ext.p12" ]; then
    mkdir -p "$keys"
    keytool -genkeypair -keystore "$keys/packages-ext.p12.tmp" -storetype PKCS12 \
        -storepass droiduin -alias ext -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Droiduin Packages Test' > /dev/null 2>&1
    mv "$keys/packages-ext.p12.tmp" "$keys/packages-ext.p12"
fi
"$bt/apksigner" sign --ks "$keys/packages-ext.p12" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/ext.apk" "$out/ext/ext.apk"
cp "$out/ext.apk" "$out/assets/ext.apk"

"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -0 apk -o "$out/packages.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q packages.apk classes.dex)
echo "built $PWD/$out/packages.apk and $PWD/$out/ext.apk"
