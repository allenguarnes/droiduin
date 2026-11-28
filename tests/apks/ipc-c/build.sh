#!/bin/sh
# Builds build/ipc-c.apk with SDK build-tools only (no Gradle): the component side of
# tests/framework/ipc.sh's cross-app components (services, receivers, providers, an activity
# with a result), reached by ipc-a through droiduin-system. Signed with the test key "ipc",
# as ipc-b is: ipc-b holds ipc-c's signature permissions.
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
    -o "$out/unsigned.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
"$bt/apksigner" sign --ks "$(test_key ipc)" --ks-pass pass:droiduin \
    --v4-signing-enabled false --out "$out/ipc-c.apk" "$out/unsigned.apk"
echo "built $PWD/$out/ipc-c.apk"
