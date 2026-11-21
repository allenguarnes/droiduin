#!/bin/sh
# Fetches the bundled fonts into target/framework/fonts/ from AOSP at
# android-15.0.0_r36 (all Apache-2.0), mirroring the font files the platform
# ships in its fonts.xml:
#   external/roboto-fonts     Roboto-Regular.ttf, variable (wght, wdth, ital):
#                             sans-serif and sans-serif-condensed
#   frameworks/base/data/fonts DroidSansMono.ttf: monospace
# Each font's NOTICE is copied alongside. serif (Noto Serif, OFL) is not
# bundled; the runtime takes the system serif through fontconfig.
# Files are fetched one by one through gitiles (?format=TEXT, base64), which
# is far smaller than the repositories' archives, and kept until removed.
set -eu
cd "$(dirname "$0")/../.."
tag=android-15.0.0_r36
out=target/framework/fonts

files='
platform/external/roboto-fonts Roboto-Regular.ttf Roboto-Regular.ttf
platform/external/roboto-fonts NOTICE NOTICE.roboto
platform/frameworks/base data/fonts/DroidSansMono.ttf DroidSansMono.ttf
platform/frameworks/base data/fonts/NOTICE NOTICE.droid
'

mkdir -p "$out"
echo "$files" | while read -r project path name; do
    [ -n "$project" ] || continue
    [ -s "$out/$name" ] && continue
    curl -sSfL --retry 5 -o "$out/$name.b64" \
        "https://android.googlesource.com/$project/+/refs/tags/$tag/$path?format=TEXT"
    base64 -d "$out/$name.b64" > "$out/$name.tmp"
    rm "$out/$name.b64"
    mv "$out/$name.tmp" "$out/$name"
done
echo "$out: $(ls "$out" | tr '\n' ' ')"
