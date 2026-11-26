#!/bin/sh
# Builds build/activities.apk, the activity-stack test app run by
# tests/framework/activities.sh: three Activities that start each other (explicit, for a
# result, implicit, singleTop, CLEAR_TOP, Back) and log every lifecycle step, plus Java
# resources at the APK root (java-res/) read through the class loader, and calls to Android
# libcore's sun.misc Base64 classes, and res/ (TranslucentActivity's theme). Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/activities.apk" "$out/res.zip"
# stubs/: compile-time stand-ins for Android libcore classes the JDK lacks (sun.misc's
# BASE64Encoder/Decoder), kept out of the dex as android.jar is.
javac --release 8 -Xlint:-options -d "$out/stubs" $(find stubs -name '*.java')
javac --release 8 -Xlint:-options -cp "$jar:$out/stubs" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$out/stubs" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q activities.apk classes.dex)
(cd java-res && zip -qr ../"$out"/activities.apk .)
echo "built $PWD/$out/activities.apk"
