#!/bin/sh
# Builds the APKs of tests/framework/sharedlibs.sh with SDK build-tools only (no Gradle), one
# code base in four manifests: build/<variant>.apk is package com.example.sharedlibs.<variant>.
# - uses: <uses-library> org.apache.http.legacy (optional) and an optional library we lack;
# - none: no <uses-library>, targetSdk 35;
# - legacy: no <uses-library>, targetSdk 27 (Android had the library on the boot class path);
# - missing: a required library we lack.
# The code compiles against target/framework/org.apache.http.legacy.jar (framework/build.sh).
# Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
lib=../../../target/framework/org.apache.http.legacy.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 8 -Xlint:-options -cp "$jar:$lib" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$lib" --min-api 21 --output "$out" \
    $(find "$out/classes" -name '*.class')
apache='<uses-library android:name="org.apache.http.legacy" android:required="false" />'
for variant in uses:35 none:35 legacy:27 missing:35; do
    name=${variant%:*}
    case $name in
        uses) libs="$apache <uses-library android:name=\"com.example.optional\" android:required=\"false\" />" ;;
        missing) libs='<uses-library android:name="com.example.missing" />' ;;
        *) libs= ;;
    esac
    sed -e "s|PACKAGE|com.example.sharedlibs.$name|" -e "s|LIBRARIES|$libs|" \
        AndroidManifest.xml > "$out/AndroidManifest.xml"
    "$bt/aapt2" link -I "$jar" --manifest "$out/AndroidManifest.xml" \
        --min-sdk-version 21 --target-sdk-version "${variant#*:}" --version-code 1 \
        --version-name 1.0 -o "$out/$name.apk"
    (cd "$out" && zip -q "$name.apk" classes.dex)
done
echo "built $PWD/$out/*.apk"
