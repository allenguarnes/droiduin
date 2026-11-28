#!/bin/sh
# Builds the reference emulator's framework overlay: target/fidelity/overlay/r36-overlay.apk.
#
#   tests/fidelity/overlay/build.sh REF_FRAMEWORK_RES_APK
#
# Every API 35 emulator image's framework-res is android-15.0.0_r1's; Droiduin's (and current
# phones') is android-15.0.0_r36's, whose DeviceDefault themes moved to Material 3 surface
# colors (and a few styles and layouts changed). This runtime resource overlay gives the
# emulator r36's values: gen.py diffs AOSP core/res at both tags and writes r36's definition
# of every changed name (no strings) against the emulator's own framework-res.apk
# (REF_FRAMEWORK_RES_APK, pulled from the device); what it can't carry is listed in
# target/fidelity/overlay/report.txt. The overlay is signed with AOSP's public platform test
# key, which the emulator's test-keys image trusts for overlays of the platform package.
# It also carries Droiduin's device overlay (framework/res/overlay), as framework/res/build.sh
# applies it to Droiduin's framework-res.
#
# Downloads (once, under target/aosp/ and target/fidelity/keys/): core/res at both tags, as
# framework/res/build.sh does, and the platform test key.
set -eu
cd "$(dirname "$0")/../../.."
ROOT=$PWD
REF=${1:?usage: tests/fidelity/overlay/build.sh REF_FRAMEWORK_RES_APK}
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/36.0.0
OUT=$ROOT/target/fidelity/overlay
KEYS=$ROOT/target/fidelity/keys
GITILES=https://android.googlesource.com/platform

core_res() { # <tag>: the extracted core/res tree
    dir=$ROOT/target/aosp/$1
    if [ ! -f "$dir/core-res/.extracted" ]; then
        mkdir -p "$dir/core-res"
        [ -f "$dir/core-res.tar.gz" ] ||
            curl -fsSL -o "$dir/core-res.tar.gz" "$GITILES/frameworks/base/+archive/refs/tags/$1/core/res.tar.gz"
        tar -xzf "$dir/core-res.tar.gz" -C "$dir/core-res"
        : > "$dir/core-res/.extracted"
    fi
    echo "$dir/core-res"
}
R1=$(core_res android-15.0.0_r1)
R36=$(core_res android-15.0.0_r36)

mkdir -p "$KEYS"
for f in platform.pk8 platform.x509.pem; do
    [ -f "$KEYS/$f" ] ||
        curl -fsSL "$GITILES/build/+/refs/tags/android-15.0.0_r36/target/product/security/$f?format=TEXT" |
        base64 -d > "$KEYS/$f"
done

rm -rf "$OUT"
mkdir -p "$OUT/flat"
"$BT/aapt2" dump resources "$REF" > "$OUT/ref-resources.txt"
python3 -I tests/fidelity/overlay/gen.py "$R1/res" "$R36/res" "$OUT/ref-resources.txt" "$OUT/res" "$OUT/report.txt"
# Droiduin's device overlay too (framework/res/overlay: no status or navigation bar), so apps
# that read the bar heights by name see the same values on both sides. r1 and r36 agree on
# those names, so gen.py never writes them.
for f in framework/res/overlay/*/*.xml; do
    q=$(basename "$(dirname "$f")")
    mkdir -p "$OUT/res/$q"
    cp "$f" "$OUT/res/$q/droiduin_device_$(basename "$f")"
done
cat > "$OUT/AndroidManifest.xml" << 'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="droiduin.fidelity.r36" android:versionCode="1">
    <overlay android:targetPackage="android" />
    <application android:hasCode="false" />
</manifest>
EOF
find "$OUT/res" -type f -print0 | xargs -0 "$BT/aapt2" compile -o "$OUT/flat"
"$BT/aapt2" link -o "$OUT/unsigned.apk" --manifest "$OUT/AndroidManifest.xml" -I "$REF" \
    --min-sdk-version 35 --target-sdk-version 35 --no-auto-version "$OUT"/flat/*.flat
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" \
    --out "$OUT/r36-overlay.apk" "$OUT/aligned.apk"
rm "$OUT/unsigned.apk" "$OUT/aligned.apk"
echo "$OUT/r36-overlay.apk"
