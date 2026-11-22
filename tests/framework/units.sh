#!/bin/sh
# Pure-logic framework checks that need no natives, window or app: each
# tests/framework/units/*Test.java has a main() that asserts and prints one "ok" line. They
# run on the plain JVM with framework.jar on the class path.
set -eu
cd "$(dirname "$0")/../.."
fw=target/framework
out=target/unittest
[ -f "$fw/framework.jar" ] || sh framework/build.sh
rm -rf "$out" && mkdir -p "$out"
javac --release 21 -nowarn -cp "$fw/framework.jar" -d "$out" tests/framework/units/*.java
for f in tests/framework/units/*Test.java; do
    java -ea -cp "$fw/framework.jar:$out" "$(basename "$f" .java)"
done
