#!/bin/sh
# Builds build/{vpn,vpn2,client,client2}.apk with SDK build-tools only (no Gradle) for
# tests/framework/vpn.sh: one app (AndroidManifest.xml) under the packages com.example.vpn,
# com.example.vpn2 (two VPN apps), com.example.vpnclient and com.example.vpnclient2 (two
# clients). All target API 35. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
for name in vpn vpn2 client client2; do
    case $name in
    vpn) package=com.example.vpn ;;
    vpn2) package=com.example.vpn2 ;;
    client) package=com.example.vpnclient ;;
    client2) package=com.example.vpnclient2 ;;
    esac
    sed "s|package=\"com.example.vpn\"|package=\"$package\"|" AndroidManifest.xml \
        > "$out/AndroidManifest-$name.xml"
    "$bt/aapt2" link -I "$jar" --manifest "$out/AndroidManifest-$name.xml" \
        --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/$name.apk"
    (cd "$out" && zip -q "$name.apk" classes.dex)
done
echo "built $PWD/$out/vpn.apk $PWD/$out/vpn2.apk $PWD/$out/client.apk $PWD/$out/client2.apk"
