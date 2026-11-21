#!/bin/sh
# Builds target/framework/framework.jar: handwritten framework/src plus the
# android.* stubs apigen generates into framework/gen from AOSP current.txt.
set -eu
cd "$(dirname "$0")/.."
tag=android-15.0.0_r36
api=target/aosp/current.txt
out=target/framework
start=$(date +%s%N)

if [ ! -s "$api" ]; then
    mkdir -p "$(dirname "$api")"
    curl -sSfL "https://android.googlesource.com/platform/frameworks/base/+/refs/tags/$tag/core/api/current.txt?format=TEXT" \
        | base64 -d > "$api.tmp"
    mv "$api.tmp" "$api"
fi

cargo run -q -p apigen --release -- gen "$api" framework/src framework/gen

rm -rf "$out" && mkdir -p "$out/classes"
find framework/src framework/gen -name '*.java' > "$out/sources.txt"
javac --release 21 -encoding UTF-8 -implicit:none -Xmaxerrs 100000 \
    -d "$out/classes" "@$out/sources.txt"
jar --create --file "$out/framework.jar" -C "$out/classes" .

ms=$(( ($(date +%s%N) - start) / 1000000 ))
echo "$out/framework.jar: $(stat -c %s "$out/framework.jar") bytes, ${ms} ms"
