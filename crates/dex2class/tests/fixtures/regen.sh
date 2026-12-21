#!/bin/sh
# Rebuilds the checked-in dex fixtures from src/. Needs JDK 21+ and Android build-tools.
set -eu
cd "$(dirname "$0")"
D8="${D8:-$HOME/Android/Sdk/build-tools/36.0.0/d8}"
ANDROID_JAR="${ANDROID_JAR:-$HOME/Android/Sdk/platforms/android-37.0/android.jar}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

javac -Xlint:-options --release 8 -d "$tmp/basic" src/basic/*.java
"$D8" --lib "$ANDROID_JAR" --min-api 21 --output "$tmp" $(find "$tmp/basic" -name '*.class')
mv "$tmp/classes.dex" basic.dex

# min-api 26 without desugaring keeps lambdas as invoke-custom and
# MethodHandle.invokeExact as invoke-polymorphic.
javac -Xlint:-options --release 8 -d "$tmp/lambda" src/lambda/*.java
"$D8" --lib "$ANDROID_JAR" --min-api 26 --no-desugaring --output "$tmp" $(find "$tmp/lambda" -name '*.class')
mv "$tmp/classes.dex" lambda.dex

# R8, not d8: renames or removes the `values()` its rules do not keep, as in release APKs.
javac -Xlint:-options --release 8 -d "$tmp/r8enum" src/r8enum/*.java
java -cp "$(dirname "$D8")/lib/d8.jar" com.android.tools.r8.R8 --release --lib "$ANDROID_JAR" \
    --min-api 26 --pg-conf src/r8enum/rules.pro --output "$tmp" $(find "$tmp/r8enum" -name '*.class')
mv "$tmp/classes.dex" r8enum.dex
