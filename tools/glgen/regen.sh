#!/bin/sh
# Regenerates the GLES bindings: copies AOSP's GLES Java classes into framework/src and writes
# their JNI stubs to crates/droiduin/src/natives/gl/gles.rs. AOSP files are cached in
# target/aosp. The output is committed; framework/build.sh does not run this.
set -eu
cd "$(dirname "$0")/../.."
tag=android-15.0.0_r36
fetch() { # <project> <path>
    file=target/aosp/$1/$2
    if [ ! -s "$file" ]; then
        mkdir -p "$(dirname "$file")"
        curl -sSfL --retry 5 "https://android.googlesource.com/$1/+/refs/tags/$tag/$2?format=TEXT" \
            | base64 -d > "$file.tmp"
        mv "$file.tmp" "$file"
    fi
}
java=opengl/java/android/opengl
for class in GLES10 GLES10Ext GLES11 GLES11Ext GLES20 GLES30 GLES31 GLES32 GLES31Ext; do
    fetch platform/frameworks/base "$java/$class.java"
    # Derived-file marker before `package`; drop the hidden-API annotation and the static
    # `_nativeClassInit()` call (FindClass at native registration runs <clinit>, before the
    # natives are bound).
    sed -e "/^package /i // Derived from AOSP frameworks/base/$java/$class.java @ $tag" \
        -e '/UnsupportedAppUsage/d' \
        -e '/native private static void _nativeClassInit();/,/^    }$/d' \
        "target/aosp/platform/frameworks/base/$java/$class.java" \
        > "framework/src/android/opengl/$class.java"
done
checks=opengl/tools/glgen/specs/gles11/checks.spec
fetch platform/frameworks/native "$checks"
out=crates/droiduin/src/natives/gl/gles.rs
cargo run -q -p glgen -- "target/aosp/platform/frameworks/base/$java" \
    "target/aosp/platform/frameworks/native/$checks" "$out"
rustfmt --edition 2024 "$out"
