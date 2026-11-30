#!/bin/sh
# Builds build/intents.apk, the launch-intent and desktop-integration test app run by
# tests/framework/intents.sh and tests/framework/pin.sh and installed by
# tests/framework/install.sh: a launcher activity with static shortcuts
# (res/xml-v25/shortcuts.xml) that publishes dynamic ones on request, PinActivity that pins
# shortcuts, and a
# singleTop ViewActivity whose VIEW filters (myscheme:, examplescheme://own,
# cctscheme://cct.com.example.intents, text/plain, https:, image/*) become desktop handlers or
# are skipped, and ChoiceActivity, which takes com.example.intents.PICK as ViewActivity does
# (Android's resolver asks which). Also build/other.apk, another app (com.example.other, the same code) taking
# cctscheme://cct.com.example.other links, and build/legacy.apk (com.example.legacypin, the
# same app targeting API 25, for tests/framework/pin.sh). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/intents.apk" "$out/res.zip"
# The same app targeting API 25, whose INSTALL_SHORTCUT broadcasts still count.
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --min-sdk-version 21 \
    --target-sdk-version 25 --rename-manifest-package com.example.legacypin \
    -o "$out/legacy.apk" "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest other/AndroidManifest.xml --min-sdk-version 21 \
    --target-sdk-version 35 -o "$out/other.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" \
    $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q intents.apk classes.dex && zip -q other.apk classes.dex && zip -q legacy.apk classes.dex)
echo "built $PWD/$out/intents.apk"
