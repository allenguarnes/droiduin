#!/bin/sh
# Builds build/drawables.apk with SDK build-tools only (no Gradle): the drawable test app of
# tests/framework/drawables.sh. PNGs (density variants, a nine-patch, an icon) are generated
# by GenImages.java into build/res-gen; XML drawables and the layout are in res/. The app
# also uses droiduin.graphics (DisplayList, Debug), so it compiles against framework.jar.
# Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
framework=../../../target/framework/framework.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes" "$out/res-gen"
java GenImages.java "$out/res-gen"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" compile --dir "$out/res-gen" -o "$out/res-gen.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/drawables.apk" "$out/res.zip" "$out/res-gen.zip"
javac --release 8 -Xlint:-options -cp "$jar:$framework" -d "$out/classes" \
    $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --classpath "$framework" --min-api 21 --output "$out" \
    $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q drawables.apk classes.dex)
echo "built $PWD/$out/drawables.apk"
