#!/bin/sh
# Builds build/widgets.apk with SDK build-tools only (no Gradle): the kitchen sink of the
# standard widget set that tests/fidelity compares against the reference emulator (text
# styles, buttons and inputs, bars and menus, dialogs, toasts, lists, layouts, drawables and
# elevation, light and dark Material/DeviceDefault themes). Plain android.* only, so it runs
# unchanged on a real device. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/widgets.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q widgets.apk classes.dex)
echo "built $PWD/$out/widgets.apk"
