#!/bin/sh
# End-to-end resources test: tests/framework/res/ResTest.java runs under
# `droiduin exec` with framework.jar, framework-res.apk and the hello APK, and
# checks values, names, layout parsing, and theme resolution. Expected app and
# framework values are read from `aapt2 dump resources`.
set -eu
cd "$(dirname "$0")/../.."
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
aapt2=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}/aapt2
fw=target/framework
out=target/restest

[ -f "$fw/framework.jar" ] || sh framework/build.sh
[ -f "$fw/framework-res.apk" ] || sh framework/res/build.sh
[ -f tests/apks/hello/build/hello.apk ] || sh tests/apks/hello/build.sh

# `value <apk> <type/name>`: the default-config value line after the resource.
value() {
    "$aapt2" dump resources "$1" | grep -A1 " $2\( \|$\)" | sed -n '2s/^ *() *//p'
}
hello=$(value tests/apks/hello/build/hello.apk string/hello | sed 's/^"//; s/"$//')
blue=$(value "$fw/framework-res.apk" color/holo_blue_light | sed 's/^#/0x/')
# `localized <apk> <type/name> <config>`: the value for one config, unquoted.
localized() {
    "$aapt2" dump resources "$1" | grep -A200 " $2\( \|$\)" | sed -n "s/^ *($3) *\"\(.*\)\"$/\1/p" | head -1
}
cancel_in=$(localized "$fw/framework-res.apk" string/cancel in)
cancel_iw=$(localized "$fw/framework-res.apk" string/cancel iw)
cancel_fr=$(localized "$fw/framework-res.apk" string/cancel fr)

rm -rf "$out" && mkdir -p "$out"
javac --release 21 -cp "$fw/framework.jar" -d "$out" tests/framework/res/ResTest.java
sh tests/build.sh --release -p droiduin
target/release/droiduin exec -J-Ddroiduin.headless=1 "-J-Djava.class.path=$fw/framework.jar:$out" ResTest \
    "$fw/framework-res.apk" tests/apks/hello/build/hello.apk "$hello" "$blue" \
    "$cancel_in" "$cancel_iw" "$cancel_fr"
