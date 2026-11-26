#!/bin/sh
# End-to-end smoke test: javac, then d8 to dex, then `droiduin translate` back
# to JVM classes, then `droiduin exec` runs droiduin.Hello on the host JVM,
# and Hello calls a Rust native.
set -eu
cd "$(dirname "$0")/../.."
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
d8=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}/d8
out=target/smoke

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 8 -Xlint:-options -d "$out/classes" \
    framework/src/droiduin/Native.java tests/dex/droiduin/Hello.java
"$d8" --min-api 21 --output "$out/hello.dex.jar" $(find "$out/classes" -name '*.class')
sh tests/build.sh
target/debug/droiduin translate "$out/hello.dex.jar" "$out/hello.jar"

got=$(target/debug/droiduin exec "-J-Djava.class.path=$out/hello.jar" droiduin.Hello a b)
want="Hello from Rust (args: a b)"
if [ "$got" != "$want" ]; then
    echo "FAIL: got '$got', want '$want'" >&2
    exit 1
fi
echo "ok: $got"
