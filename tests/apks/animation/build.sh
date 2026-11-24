#!/bin/sh
# Builds build/animation.apk with SDK build-tools only (no Gradle): the animation test app of
# tests/framework/animation.sh. Animators, animated vectors, an animated selector, a frame
# animation and a transition are in res/. The app also uses droiduin.view (Frames, the frame
# clock it drives by hand) and droiduin.graphics (DisplayList, Debug), so it compiles against
# framework.jar. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
framework=../../../target/framework/framework.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/animation.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar:$framework" -d "$out/classes" \
    $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$framework" --min-api 24 --output "$out" \
    $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q animation.apk classes.dex)
echo "built $PWD/$out/animation.apk"
