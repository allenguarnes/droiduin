#!/bin/sh
# Builds build/dexload.apk with SDK build-tools only (no Gradle): an Activity that loads a
# second dex at runtime. The plugin (plugin/, compiled against the app's classes) is
# dexed on its own and put in the APK's assets twice: as plugin.dex, and as plugin.jar
# with a resource (plugin/hello.txt). The launcher activity (entry/) is dexed on its own
# too, as assets/entry.dex: the app's component factory creates it from there. min-api 24
# keeps the static interface method the plugin calls on the app's Greeter (no
# desugaring). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/plugin/classes" "$out/plugin/plugin" \
    "$out/assets" "$out/entry/classes"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
javac --release 8 -Xlint:-options -cp "$jar:$out/classes" -d "$out/plugin/classes" \
    $(find plugin -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out/plugin" \
    $(find "$out/plugin/classes" -name '*.class')
javac --release 8 -Xlint:-options -cp "$jar:$out/classes" -d "$out/entry/classes" \
    $(find entry -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out/entry" \
    $(find "$out/entry/classes" -name '*.class')
cp "$out/entry/classes.dex" "$out/assets/entry.dex"
echo "hello from the plugin jar" > "$out/plugin/plugin/hello.txt"
cp "$out/plugin/classes.dex" "$out/assets/plugin.dex"
(cd "$out/plugin" && zip -q ../assets/plugin.jar classes.dex plugin/hello.txt)
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -o "$out/dexload.apk"
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q dexload.apk classes.dex)
echo "built $PWD/$out/dexload.apk"
