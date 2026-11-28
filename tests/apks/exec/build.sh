#!/bin/sh
# Builds build/exec.apk with SDK build-tools only (no Gradle): an Activity that runs the
# command in the exec.command system property (space-separated) inside the app's sandbox, as
# the app's own native code would, logs each line it prints as D/Exec and its exit status,
# and finishes. It declares RECORD_AUDIO and CAMERA, so the test's permission answers apply.
# Unsigned.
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
    -o "$out/exec.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q exec.apk classes.dex)
echo "built $PWD/$out/exec.apk"
