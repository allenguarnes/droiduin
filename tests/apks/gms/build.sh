#!/bin/sh
# Builds the APKs of tests/framework/microg.sh with SDK build-tools only (no Gradle):
# build/gms.apk, a stand-in for microG's GmsCore (core/: package com.google.android.gms,
# FAKE_PACKAGE_SIGNATURE, Google's certificate as fake-signature meta-data, and an activity
# checking its own signature); build/spoofer.apk (spoofer/: another package asking for the same);
# both signed (v1, v2) with a test key generated once under target/test-keys/, whose certificate
# SHA-256 goes to build/cert.sha256 (the test's DROIDUIN_MICROG_CERT_PIN); and
# build/gmscheck.apk (unsigned), the checking app, which carries gms.apk as an asset.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/core/classes" "$out/classes" "$out/assets"
keys=../../../target/test-keys
if [ ! -f "$keys/gms-test.p12" ]; then
    mkdir -p "$keys"
    keytool -genkeypair -keystore "$keys/gms-test.p12.tmp" -storetype PKCS12 \
        -storepass droiduin -alias gms -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Droiduin GMS Test' > /dev/null 2>&1
    mv "$keys/gms-test.p12.tmp" "$keys/gms-test.p12"
fi
sign() { # sign <in> <out>
    "$bt/apksigner" sign --ks "$keys/gms-test.p12" --ks-pass pass:droiduin \
        --v3-signing-enabled false --v4-signing-enabled false --out "$2" "$1"
}

"$bt/aapt2" compile --dir core/res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest core/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 252432036 \
    --version-name 0.3.18.252432 -o "$out/core/gms.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/core/classes" $(find core/src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out/core" $(find "$out/core/classes" -name '*.class')
(cd "$out/core" && zip -q gms.apk classes.dex)
sign "$out/core/gms.apk" "$out/gms.apk"
"$bt/aapt2" link -I "$jar" --manifest spoofer/AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/spoofer-unsigned.apk" "$out/res.zip"
# Some code (the stand-in's, never run): an APK without classes.dex doesn't install yet.
(cd "$out/core" && zip -q ../spoofer-unsigned.apk classes.dex)
sign "$out/spoofer-unsigned.apk" "$out/spoofer.apk"
"$bt/apksigner" verify --print-certs "$out/gms.apk" |
    sed -n 's/^Signer #1 certificate SHA-256 digest: //p' > "$out/cert.sha256"

cp "$out/gms.apk" "$out/assets/gms.apk"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -0 apk -o "$out/gmscheck.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q gmscheck.apk classes.dex)
echo "built $PWD/$out/gmscheck.apk, $PWD/$out/gms.apk and $PWD/$out/spoofer.apk"
