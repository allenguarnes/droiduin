#!/bin/sh
# Builds build/window.apk, the Jetpack WindowManager test app run by
# tests/framework/window-extensions.sh: it reaches the androidx.window.extensions system
# library as androidx.window does (WindowExtensionsProvider, a SplitPairRule pairing its two
# activities, window layout info listeners) and logs what it gets. Compiled against the
# library Droiduin ships (target/framework, built by framework/build.sh), which, as on a
# device, is not in the APK. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
ext=../../../target/framework/androidx.window.extensions.jar
# The annotations its interfaces carry (javac needs them to read the type annotations).
stubs=../../../target/framework/androidx.window.extensions.compile-only
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/window.apk"
javac --release 17 -nowarn -cp "$jar:$ext:$stubs" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$ext" --min-api 24 --output "$out" \
    $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q window.apk classes.dex)
echo "built $PWD/$out/window.apk"
