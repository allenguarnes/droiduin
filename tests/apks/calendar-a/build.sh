#!/bin/sh
# Builds build/calendar-a.apk with SDK build-tools only (no Gradle): the writer side of
# tests/framework/calendar.sh: creates a local calendar as its sync adapter, a recurring event
# and a reminder in Calendar Storage, and logs the reminder broadcast that wakes it later.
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
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/calendar-a.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q calendar-a.apk classes.dex)
echo "built $PWD/$out/calendar-a.apk"
