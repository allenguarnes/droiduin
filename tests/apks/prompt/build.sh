#!/bin/sh
# Builds the dialog-root test app of tests/framework/prompt.sh: build/prompt.apk, whose
# launcher activity is a dialog-themed prompt (PromptActivity) that opens the app's full
# activity (MainActivity) when clicked, and MainActivity, which opens the prompt over itself on
# the A key. Unsigned, no resources.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --min-sdk-version 21 \
    --target-sdk-version 35 --version-code 1 --version-name 1.0 -o "$out/prompt.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q prompt.apk classes.dex)
echo "built $PWD/$out/prompt.apk"
