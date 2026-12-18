#!/bin/sh
# Builds build/overlay-client.apk for tests/framework/overlay.sh with SDK build-tools only (no
# Gradle): the client (package test.overlay.client), unsigned, with no resources: it binds the
# services, reads resolveService and the signing certificates, and logs each result. See
# tests/apks/overlay-provider for the component that claims the target's action.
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
    -o "$out/overlay-client.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q overlay-client.apk classes.dex)
echo "built $PWD/$out/overlay-client.apk"
