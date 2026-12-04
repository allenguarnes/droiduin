#!/bin/sh
# Builds target/framework/framework-res.apk (Android system resources,
# package 0x01) from AOSP frameworks/base/core/res at android-15.0.0_r36.
#
# Mirrors the framework-res module in core/res/Android.bp: the source tree is
# downloaded once as a gitiles archive and cached under target/aosp/, compiled
# with aapt2 in parallel, then linked as package 0x01. Public resource IDs come
# from res/values/public-final.xml and public-staging.xml, which aapt2 honors
# when linking (<public> and <staging-public-group> entries).
#
# framework/res/overlay is Droiduin's device overlay, applied as a product's
# static overlay (PRODUCT_PACKAGE_OVERLAYS) is: its values replace AOSP's
# (aapt2 link -R), e.g. zero status and navigation bar heights, as a desktop
# window has neither bar.
#
# Environment: AAPT2 (default: $ANDROID_HOME/build-tools/36.0.0/aapt2, with
# ANDROID_HOME defaulting to ~/Android/Sdk), JOBS (default: nproc).

set -eu

TAG=android-15.0.0_r36
URL="https://android.googlesource.com/platform/frameworks/base/+archive/refs/tags/$TAG/core/res.tar.gz"
# Platform version this tree ships: manifest uses-sdk and version fields.
SDK_INT=35
SDK_NAME=15
# aconfig flags referenced by android:featureFlag in res/. Soong passes the
# release configuration's values; these are the Android 15 release values
# (read-only; matches the API 35 SDK's system_app_widget_*_radius). aapt2 compile rejects any flag missing here, so a new tag fails
# loudly.
FEATURE_FLAGS=android.appwidget.flags.use_smaller_app_widget_system_radius:ro=false

die() {
    echo "framework/res/build.sh: $*" >&2
    exit 1
}

need() {
    command -v "$1" >/dev/null 2>&1 || die "'$1' not found on PATH"
}

need curl
need tar
need unzip
need xargs
need sed
need paste

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
AAPT2=${AAPT2:-$SDK/build-tools/36.0.0/aapt2}
[ -x "$AAPT2" ] || die "aapt2 not found at $AAPT2 (set AAPT2 or ANDROID_HOME)"
JOBS=${JOBS:-$(nproc 2>/dev/null || echo 4)}

CACHE=$ROOT/target/aosp/$TAG
ARCHIVE=$CACHE/core-res.tar.gz
SRC=$CACHE/core-res
OUT_DIR=$ROOT/target/framework
WORK=$OUT_DIR/work
OUT=$OUT_DIR/framework-res.apk

# ---------------------------------------------------------------- sources

if [ ! -f "$ARCHIVE" ]; then
    mkdir -p "$CACHE"
    echo "downloading core/res @ $TAG"
    curl -fsSL --retry 5 --retry-all-errors --connect-timeout 20 -o "$ARCHIVE.part" "$URL" || die "download failed: $URL"
    mv "$ARCHIVE.part" "$ARCHIVE"
fi

if [ ! -f "$SRC/.extracted" ]; then
    rm -rf "$SRC"
    mkdir -p "$SRC"
    tar -xzf "$ARCHIVE" -C "$SRC" || die "cannot extract $ARCHIVE (delete it to re-download)"
    : >"$SRC/.extracted"
fi

for f in AndroidManifest.xml res/values/public-final.xml res/values/public-staging.xml \
    RemoteThemeColorsAndroidManifest.xml remote_color_resources_res/values/colors.xml; do
    [ -f "$SRC/$f" ] || die "missing $f in $SRC (delete $CACHE to re-download)"
done

rm -rf "$WORK"
mkdir -p "$WORK/flat-res" "$WORK/flat-zip" "$WORK/flat-overlay" "$WORK/remote" "$WORK/zip-res/raw" \
    "$WORK/zip-res/values"

# ---------------------------------------------------- remote color resources
# Android.bp builds res/raw/remote_views_color_resources.arsc from
# remote_color_resources_res (a tiny standalone APK) and adds it, with
# remote_color_resources_res/symbols.xml, as a resource zip.

"$AAPT2" compile -o "$WORK/remote" \
    "$SRC/remote_color_resources_res/values/public.xml" \
    "$SRC/remote_color_resources_res/values/colors.xml"
"$AAPT2" link -o "$WORK/remote/remote.apk" \
    --manifest "$SRC/RemoteThemeColorsAndroidManifest.xml" "$WORK"/remote/*.flat
unzip -p "$WORK/remote/remote.apk" resources.arsc \
    >"$WORK/zip-res/raw/remote_views_color_resources.arsc"
cp "$SRC/remote_color_resources_res/symbols.xml" "$WORK/zip-res/values/symbols.xml"

# ---------------------------------------------------------------- compile
# One aapt2 process per small batch of files, JOBS at a time. --no-crunch skips
# re-encoding plain PNGs (default_wallpaper.png alone takes 16 s single-threaded;
# the apk grows by 0.1%); nine-patches are still processed. The resource zip
# is compiled into its own directory: its values/symbols.xml would otherwise
# overwrite the flat file of res/values/symbols.xml.

compile() { # <res dir> <flat dir>
    find "$1" -type f ! -name '.*' -print0 |
        xargs -0 -P "$JOBS" -n 16 "$AAPT2" compile --no-crunch --feature-flags "$FEATURE_FLAGS" -o "$2" ||
        die "aapt2 compile failed for $1"
}
compile "$SRC/res" "$WORK/flat-res"
compile "$WORK/zip-res" "$WORK/flat-zip"
compile "$ROOT/framework/res/overlay" "$WORK/flat-overlay"

find "$WORK/flat-res" "$WORK/flat-zip" -name '*.flat' | sort >"$WORK/inputs.txt"
# The device overlay, last: -R gives its values precedence over the inputs'.
OVERLAYS=$(find "$WORK/flat-overlay" -name '*.flat' | sort | sed 's/^/-R /' | paste -sd' ' -)

# ---------------------------------------------------------------- link
# Flags from Android.bp (framework-res aaptflags) plus the module-level ones:
#   -x                       package id 0x01 (the platform package)
#   --private-symbols ...    non-public symbols belong to com.android.internal.R
#                            (affects only R.java, which is not generated here)
#   --no-auto-version        the platform itself needs no style/layout versioning
#   --auto-add-overlay       as in Android.bp
#   -R                       the device overlay (see above)
#   --enable-sparse-encoding sparse type chunks, as on device
#   --feature-flags          FEATURE_FLAGS plus the manifest flags (see above)
#   --min/target-sdk-version, --version-code/-name: platform SDK values
#   -A assets                the module's default asset dir
# No -c/--preferred-density: device builds filter configs per product
# (PRODUCT_AAPT_CONFIG); we keep every configuration. No --product: aapt2
# keeps the "default" product variant, as Soong's default characteristics do.

# AndroidManifest.xml guards many elements with android:featureFlag, and link
# rejects any flag it is not told about. Those flags are declared without a
# value ("name="), so aapt2 keeps the elements and their featureFlag attribute
# for the package parser to evaluate, instead of us guessing release values.
MANIFEST_FLAGS=$(grep -o 'android:featureFlag="[^"]*"' "$SRC/AndroidManifest.xml" |
    sed 's/.*="!*//; s/"$/=/' | sort -u | paste -sd, -)
LINK_FLAGS=$FEATURE_FLAGS${MANIFEST_FLAGS:+,$MANIFEST_FLAGS}

mkdir -p "$OUT_DIR"
"$AAPT2" link -o "$OUT.tmp" \
    --manifest "$SRC/AndroidManifest.xml" \
    -x \
    --private-symbols com.android.internal \
    --no-auto-version \
    --auto-add-overlay \
    --enable-sparse-encoding \
    --feature-flags "$LINK_FLAGS" \
    --min-sdk-version "$SDK_INT" --target-sdk-version "$SDK_INT" \
    --version-code "$SDK_INT" --version-name "$SDK_NAME" \
    -A "$SRC/assets" \
    "@$WORK/inputs.txt" \
    $OVERLAYS ||
    die "aapt2 link failed"
mv "$OUT.tmp" "$OUT"
echo "wrote $OUT"

# ------------------------------------------------------ preinstalled packages
# Calendar Storage (framework/calendar-provider) and Contacts Storage
# (framework/contacts-provider): AOSP's CalendarProvider and ContactsProvider packages with
# Droiduin's manifests, linked against the framework-res just built. They have no dex: their code
# is the jar beside each APK (priv-app/<Name>.jar), which framework/build.sh builds. Every prefix
# gets them preinstalled (crates/droiduin/src/preinstalled.rs).
for entry in calendar-provider:CalendarProvider contacts-provider:ContactsProvider; do
    PKG_SRC=$ROOT/framework/${entry%%:*}
    PKG_WORK=$WORK/${entry%%:*}
    PKG_OUT=$OUT_DIR/priv-app/${entry#*:}.apk
    rm -rf "$PKG_WORK"
    mkdir -p "$PKG_WORK/flat" "$(dirname "$PKG_OUT")"
    compile "$PKG_SRC/res" "$PKG_WORK/flat"
    "$AAPT2" link -o "$PKG_OUT.tmp" \
        --manifest "$PKG_SRC/AndroidManifest.xml" \
        -I "$OUT" \
        --min-sdk-version "$SDK_INT" --target-sdk-version "$SDK_INT" \
        --version-code "$SDK_INT" --version-name "$SDK_NAME" \
        "$PKG_WORK"/flat/*.flat ||
        die "aapt2 link failed for $PKG_SRC"
    mv "$PKG_OUT.tmp" "$PKG_OUT"
    echo "wrote $PKG_OUT"
done
