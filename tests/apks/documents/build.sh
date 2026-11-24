#!/bin/sh
# Builds build/documents.apk with SDK build-tools (no Gradle): an Activity that uses the
# document picker intents, DocumentsContract and androidx DocumentFile (documentfile 1.0.1,
# Apache-2.0, fetched from Google's Maven repository once into target/maven and checked).
# Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

aar=../../../target/maven/documentfile-1.0.1.aar
sum=9c53d24ce55e7836b44e5a85b3f6fa006fdf8742d4a1a80d8d432deea66108d1
if [ ! -f "$aar" ]; then
    mkdir -p "$(dirname "$aar")"
    curl -sSfL -o "$aar.tmp" \
        https://dl.google.com/dl/android/maven2/androidx/documentfile/documentfile/1.0.1/documentfile-1.0.1.aar
    mv "$aar.tmp" "$aar"
fi
echo "$sum  $aar" | sha256sum -c --quiet

rm -rf "$out" && mkdir -p "$out/classes" "$out/lib"
unzip -q -p "$aar" classes.jar > "$out/lib/documentfile.jar"
javac --release 8 -Xlint:-options -cp "$jar:$out/lib/documentfile.jar" -d "$out/classes" \
    $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/documents.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" \
    $(find "$out/classes" -name '*.class') "$out/lib/documentfile.jar"
(cd "$out" && zip -q documents.apk classes.dex)
echo "built $PWD/$out/documents.apk"
