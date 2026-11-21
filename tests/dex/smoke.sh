#!/bin/sh
# Phase 0 smoke test: droiduin creates the host JVM, runs droiduin.Hello, and
# Hello calls a Rust native. Also dexes the classes with d8: hello.dex.jar is
# the input for dex2class.
set -eu
cd "$(dirname "$0")/../.."
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
d8=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}/d8
out=target/smoke

rm -rf "$out" && mkdir -p "$out/classes"
javac --release 8 -Xlint:-options -d "$out/classes" \
    framework/src/droiduin/Native.java tests/dex/droiduin/Hello.java
"$d8" --min-api 21 --output "$out/hello.dex.jar" $(find "$out/classes" -name '*.class')
cargo build -q

got=$(target/debug/droiduin exec "-J-Djava.class.path=$out/classes" droiduin.Hello a b)
want="Hello from Rust (args: a b)"
if [ "$got" != "$want" ]; then
    echo "FAIL: got '$got', want '$want'" >&2
    exit 1
fi
echo "ok: $got"
