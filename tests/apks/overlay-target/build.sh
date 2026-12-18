#!/bin/sh
# Builds build/overlay-target.apk for tests/framework/overlay.sh with SDK build-tools only (no
# Gradle): the overlaid app (package test.overlay.target), one exported service for the three
# actions its test binds, unsigned, with no resources. See tests/apks/overlay-provider for the
# component that claims one of them.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/overlay-target.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q overlay-target.apk classes.dex)
echo "built $PWD/$out/overlay-target.apk"
