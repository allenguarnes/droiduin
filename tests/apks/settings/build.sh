#!/bin/sh
# Builds build/settings.apk, the settings test app run by tests/framework/settings.sh: a
# Theme.DeviceDefault.DayNight Activity that logs what it reads from Configuration,
# Resources and android.provider.Settings, with a string in English, German and French and
# a localeConfig naming those three (per-app languages, LocaleManager). Run it with
# `droiduin run --framework target/framework tests/apks/settings/build/settings.apk`.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" "$out/res.zip" \
    --min-sdk-version 31 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/settings.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 31 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q settings.apk classes.dex)
echo "built $PWD/$out/settings.apk"
