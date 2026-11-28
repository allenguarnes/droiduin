#!/bin/sh
# Builds build/netpolicy.apk and build/netpolicy-cleartext.apk with SDK build-tools only (no
# Gradle) for tests/framework/netpolicy.sh: usage build.sh <dir> where <dir> holds the test
# CA (ca.pem) and the pins to put in the config (pin-ca, pin-wrong: base64 SHA-256), made by
# the test. netpolicy.apk has the network security config (res/xml, the CA as res/raw);
# netpolicy-cleartext.apk (package com.example.netpolicy.cleartext) has none and sets
# android:usesCleartextTraffic. Both target API 35. Unsigned.
set -eu
certs=$(cd "$1" && pwd)
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/res/xml" "$out/res/raw" "$out/classes"
cp "$certs/ca.pem" "$out/res/raw/test_ca.pem"
sed -e "s|PIN_CA|$(cat "$certs/pin-ca")|" -e "s|PIN_WRONG|$(cat "$certs/pin-wrong")|" \
    res/xml/network_security_config.xml > "$out/res/xml/network_security_config.xml"
"$bt/aapt2" compile --dir "$out/res" -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/netpolicy.apk" "$out/res.zip"
sed -e 's|package="com.example.netpolicy"|package="com.example.netpolicy.cleartext"|' \
    -e 's|android:networkSecurityConfig="@xml/network_security_config"|android:usesCleartextTraffic="true"|' \
    -e 's|android:name=".MainActivity"|android:name="com.example.netpolicy.MainActivity"|' \
    AndroidManifest.xml > "$out/AndroidManifest-cleartext.xml"
"$bt/aapt2" link -I "$jar" --manifest "$out/AndroidManifest-cleartext.xml" \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/netpolicy-cleartext.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q netpolicy.apk classes.dex && zip -q netpolicy-cleartext.apk classes.dex)
echo "built $PWD/$out/netpolicy.apk $PWD/$out/netpolicy-cleartext.apk"
