#!/bin/sh
# Builds build/dns.apk with SDK build-tools only (no Gradle) for
# tests/framework/dns.sh. Targets API 35. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/dns.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 24 --output "$out" $(find "$out/classes" -name '*.class')
# A provider entry for the JDK's resolver interface whose class is gone, as Signal ships one
# (dnsjava's, shrunk away): lookups must not read it.
mkdir -p "$out/res/META-INF/services"
echo org.xbill.DNS.spi.DnsjavaInetAddressResolverProvider \
    > "$out/res/META-INF/services/java.net.spi.InetAddressResolverProvider"
(cd "$out" && zip -q dns.apk classes.dex && cd res && zip -q ../dns.apk META-INF/services/*)
echo "built $PWD/$out/dns.apk"
