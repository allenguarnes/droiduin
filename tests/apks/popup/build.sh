#!/bin/sh
# Builds build/popup.apk, the sub-window test app run by tests/framework/popup.sh:
# buttons that open an AlertDialog, a PopupMenu, a PopupWindow and a Toast, a list with
# context menus, (with -Dpopup.media) a MediaController, (with -Dpopup.actionbar=1) the
# framework action bar, (with
# -Dpopup.prefs) a PreferenceActivity, (with -Dpopup.fixed) a FixedSize-themed dialog and (with
# -Dpopup.dialogactivity) a dialog-themed Activity and (with -Dpopup.translucent) a translucent
# Activity showing a dialog, and (with -Dpopup.cover) a dialog with an Activity started over it.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/popup.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q popup.apk classes.dex)
echo "built $PWD/$out/popup.apk"
