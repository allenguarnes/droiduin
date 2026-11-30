#!/bin/sh
# Builds the dynamic arm64 Android test programs against the NDK-style sysroot
# (../../guest/ndk_sysroot.sh), into the bridge work directory's ndktest/.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd); B=$(dirname "$(dirname "$HERE")")
G=${DROIDUIN_BRIDGE_DIR:-$(dirname "$B")/target/bridge}; . "$B/guest/ndk_sysroot.sh"
O=$G/ndktest; mkdir -p "$O"
$CC_NDK -O2 "$HERE/hello.c" -o "$O/hello"
$CC_NDK -O2 "$HERE/pexit.c" -o "$O/pexit"
$CXX_NDK -std=c++20 -O2 -fPIC -shared "$HERE/plugin.cc" -o "$O/libndkplugin.so"
$CXX_NDK -std=c++20 -O2 "$HERE/ndktest.cc" -o "$O/ndktest"
$CXX_NDK -std=c++20 -O2 "$HERE/stress.cc" -o "$O/stress"
cp "$NDK_LIBCXX_SHARED" "$O/libc++_shared.so"   # an app ships it in its lib/arm64-v8a
echo "built $O"
