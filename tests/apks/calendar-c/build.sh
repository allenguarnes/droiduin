#!/bin/sh
# Builds build/calendar-c.apk and build/calendar-d.apk, the same app as two packages
# (com.example.calendar.c and .d), with SDK build-tools only (no Gradle): the apps of
# tests/framework/private-calendar.sh, one allowed its calendar, the other allowed it
# privately. Each writes a calendar of its own with an event and a reminder, lists what it
# sees, and logs the reminders it gets. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
for app in c d; do
    "$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
        --rename-manifest-package com.example.calendar.$app \
        --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/calendar-$app.apk"
    (cd "$out" && zip -q calendar-$app.apk classes.dex)
done
echo "built $PWD/$out/calendar-c.apk $PWD/$out/calendar-d.apk"
