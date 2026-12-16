#!/bin/sh
# Builds build/host.apk and build/client.apk with SDK build-tools only (no Gradle), for
# tests/framework/restricted.sh: the host (com.example.restricted, no activity) has an exported
# provider, and its Application starts a service of its own with startService and
# startForegroundService as it is created; the client's activity queries that provider, which
# wakes the host in the background. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out"
for app in host client; do
    mkdir -p "$out/$app/classes"
    "$bt/aapt2" link -I "$jar" --manifest "$app/AndroidManifest.xml" \
        --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/$app.apk"
    javac --release 8 -Xlint:-options -cp "$jar" -d "$out/$app/classes" \
        $(find "$app/src" -name '*.java')
    "$bt/d8" --lib "$jar" --min-api 21 --output "$out/$app" \
        $(find "$out/$app/classes" -name '*.class')
    (cd "$out/$app" && zip -q ../$app.apk classes.dex)
done
echo "built $PWD/$out/host.apk $PWD/$out/client.apk"
