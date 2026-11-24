#!/bin/sh
# Builds build/system.apk with SDK build-tools only (no Gradle): the app of
# tests/framework/system.sh (process, threads, loaders, AsyncTask, configuration, window,
# system services, users, StrictMode, the crash handler; app core members in AppCore, with
# assets/loader.arsc for a ResourcesLoader). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
link() {
    "$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml "$out/res.zip" \
        --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
        -o "$out/system.apk" "$@"
}
# assets/loader.arsc: loader-res compiled with the app's resource ids, for a ResourcesLoader.
link --emit-ids "$out/ids.txt"
"$bt/aapt2" compile --dir loader-res -o "$out/loader.zip"
printf '<manifest package="com.example.system"/>\n' > "$out/LoaderManifest.xml"
"$bt/aapt2" link -I "$jar" --manifest "$out/LoaderManifest.xml" "$out/loader.zip" \
    --stable-ids "$out/ids.txt" -o "$out/loader.apk"
mkdir -p "$out/assets"
unzip -p "$out/loader.apk" resources.arsc > "$out/assets/loader.arsc"
link --stable-ids "$out/ids.txt" -A "$out/assets"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q system.apk classes.dex)
echo "built $PWD/$out/system.apk"
