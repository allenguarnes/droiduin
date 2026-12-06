#!/bin/sh
# Builds build/legacy.apk with SDK build-tools only (no Gradle): an app targeting API 25 whose
# :svc process starts a sticky service of its own (tests/framework/restricted.sh: the
# background limits apply to it only when the user restricted its background activity), and
# whose :prov process has a provider that throws an Error from onCreate, which the app's
# default uncaught exception handler swallows, running the main looper itself
# (tests/framework/procs.sh). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 21 --target-sdk-version 25 --version-code 1 --version-name 1.0 \
    -o "$out/legacy.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q legacy.apk classes.dex)
echo "built $PWD/$out/legacy.apk"
