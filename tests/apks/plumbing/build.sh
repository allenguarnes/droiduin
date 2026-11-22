#!/bin/sh
# Builds build/plumbing.apk with SDK build-tools only (no Gradle): one Activity that
# exercises app startup plumbing (default preferences, array resources, in-process
# broadcasts, storage paths, override configurations, transitions, job scheduling, system
# services, assets, raw resources, fonts from assets) and logs the results. The font asset
# is the bundled Droid Sans Mono (framework/fonts/build.sh), copied at build time; .bin
# assets are stored uncompressed (openFd).
# Unsigned.
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
fonts=../../../target/framework/fonts
[ -f "$fonts/DroidSansMono.ttf" ] || sh ../../../framework/fonts/build.sh > /dev/null
cp -r assets "$out/assets"
mkdir -p "$out/assets/fonts" && cp "$fonts/DroidSansMono.ttf" "$out/assets/fonts/mono.ttf"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A "$out/assets" -0 bin -o "$out/plumbing.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q plumbing.apk classes.dex)
echo "built $PWD/$out/plumbing.apk"
