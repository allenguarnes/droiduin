#!/bin/sh
# Builds two APKs with SDK build-tools only (no Gradle) from one source: build/location.apk
# (com.example.location, fine and coarse location) and build/location-coarse.apk
# (com.example.location.coarse, coarse only). Each logs its providers, takes one location
# update and its current location. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
coarse='<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />'
fine='<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />'
for variant in location location-coarse; do
    case $variant in
        location) perms="$coarse$fine" package=com.example.location ;;
        *) perms=$coarse package=com.example.location.coarse ;;
    esac
    sed "s|<!--PERMISSIONS-->|$perms|" AndroidManifest.xml > "$out/$variant.xml"
    "$bt/aapt2" link -I "$jar" --manifest "$out/$variant.xml" \
        --rename-manifest-package "$package" \
        --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/$variant.apk"
    (cd "$out" && zip -q "$variant.apk" classes.dex)
    echo "built $PWD/$out/$variant.apk"
done
