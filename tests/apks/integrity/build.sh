#!/bin/sh
# Builds build/integrity.apk for tests/framework/play-integrity.sh with SDK build-tools only
# (no Gradle): the client (package com.example.integrity) speaking Play Integrity's express
# binder protocol. aidl/ is its own copy of the two AIDL interfaces (derived from microG,
# headers inside), compiled to Java stubs by the SDK's aidl. res/raw/token_pubkey.der pins
# the component token key's public key; refresh it after a component key change with:
#   keytool -exportcert -keystore <component>/keys/token-signing.p12 -storepass droiduin \
#       -alias token | openssl x509 -inform der -pubkey -noout \
#     | openssl pkey -pubin -outform der > res/raw/token_pubkey.der
# The APK is signed with the core test key (target/test-keys/overlay.p12, the
# overlay-provider signer): the component hashes the caller's signing certificate into the
# token, and an unsigned package has no certificate hash to mint against.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/gen"
"$bt/aidl" --lang=java -p "${jar%/*}/framework.aidl" -I aidl -o "$out/gen" \
    aidl/com/google/android/play/core/integrity/protocol/IExpressIntegrityService.aidl \
    aidl/com/google/android/play/core/integrity/protocol/IExpressIntegrityServiceCallback.aidl
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/unsigned.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
"$bt/apksigner" sign --ks "$(test_key overlay)" --ks-pass pass:droiduin \
    --v3-signing-enabled false --v4-signing-enabled false \
    --out "$out/integrity.apk" "$out/unsigned.apk"
echo "built $PWD/$out/integrity.apk"
