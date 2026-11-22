#!/bin/sh
# Builds build/system.apk with SDK build-tools only (no Gradle): the app of
# tests/framework/system.sh (process, threads, loaders, AsyncTask, configuration, window,
# system services, users, StrictMode, the crash handler). Unsigned.
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml "$out/res.zip" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/system.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q system.apk classes.dex)
echo "built $PWD/$out/system.apk"
