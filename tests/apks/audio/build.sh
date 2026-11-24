#!/bin/sh
# Builds build/audio.apk, the android.media test app run by tests/framework/audio.sh. Its
# sounds are the encoded fixtures in assets/ (see regen-fixtures.sh); sine.ogg doubles as the
# raw resource R.raw.beep. FLAC is stored uncompressed so it has an asset descriptor.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes" "$out/res/raw"
cp assets/sine.ogg "$out/res/raw/beep.ogg"
"$bt/aapt2" compile --dir "$out/res" -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" -A assets -0 flac \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/audio.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q audio.apk classes.dex)
echo "built $PWD/$out/audio.apk"
