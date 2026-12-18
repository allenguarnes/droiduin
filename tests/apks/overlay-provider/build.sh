#!/bin/sh
# Builds the component of tests/framework/overlay.sh with SDK build-tools only (no Gradle):
# 1.0/apps/overlay-provider.apk, from overlay-provider/ (package test.overlay.provider: an
# exported service for both actions its droiduin.overlay meta-data claims, signed with one test
# key, with FAKE_PACKAGE_SIGNATURE and Google's certificate as its fake-signature meta-data),
# and build/play-integrity.tar.zst: the component archive of that version with its SHA256SUMS,
# as `droiduin component install play-integrity` and the hub's Components page take it
# (bridge/package.sh makes the ARM translation one the same way).
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build
version=1.0

rm -rf "$out" && mkdir -p "$out/gen" "$out/classes" "$out/$version/apps"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --java "$out/gen" \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/unsigned.apk" "$out/res.zip"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src "$out/gen" -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q unsigned.apk classes.dex)
# One signer only: the component's signature rule (framework's PackageSigners.component) takes
# a package with a single certificate and no signing history.
"$bt/apksigner" sign --ks "$(test_key overlay)" --ks-pass pass:droiduin \
    --v3-signing-enabled false --v4-signing-enabled false \
    --out "$out/$version/apps/overlay-provider.apk" "$out/unsigned.apk"
(cd "$out/$version" && find . -type f ! -name SHA256SUMS | LC_ALL=C sort | sed 's|^\./||' |
    xargs sha256sum > SHA256SUMS)
tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner -C "$out" -cf - "$version" |
    zstd -q -f -o "$out/play-integrity.tar.zst"
echo "built $PWD/$out/$version/apps/overlay-provider.apk and $PWD/$out/play-integrity.tar.zst"
