#!/bin/sh
# Builds build/contacts-c.apk and build/contacts-d.apk, the same app as two packages
# (com.example.contacts.c and .d), with SDK build-tools only (no Gradle): the apps of
# tests/framework/private-contacts.sh, one allowed its contacts and call log, the other
# allowed them privately. Each writes a contact of its own with a photo in a group of its
# own, and a call, then lists what it sees. Unsigned.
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
        --rename-manifest-package com.example.contacts.$app \
        --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/contacts-$app.apk"
    (cd "$out" && zip -q contacts-$app.apk classes.dex)
done
echo "built $PWD/$out/contacts-c.apk $PWD/$out/contacts-d.apk"
