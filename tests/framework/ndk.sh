#!/bin/sh
# End-to-end NDK library test: builds the ndk test APK (tests/apks/ndk; its libndktest.so
# is compiled at test time with clang, linked against the APK's libc++_shared.so) and runs
# it headless in a fresh prefix. The app loads both libraries with System.loadLibrary
# (rewritten by the translator to droiduin.runtime.NativeLoader) and logs what its natives
# return: a Java_ function (short form), overloads bound by long-form names, a method that
# JNI_OnLoad registered after FindClass of an app class, malloc/snprintf/pthread_create/
# __android_log_print, a C++ exception and std::to_string through libc++_shared,
# AAssetManager_open, and the error for a missing library. Prints the load timing.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/ndk/build.sh > /dev/null
cargo build -q

root=target/framework-tests/ndk
rm -rf "$root"
want='D/NdkNative: JNI_OnLoad found MainActivity
D/Ndk: hello from native, java
D/Ndk: twice 42 6
D/Ndk: add 42
I/NdkNative: thread said 42
D/Ndk: libc created=0 thread=42 caught=42 string=12345
D/Ndk: asset hello from an asset (20 bytes) missing=null
D/Ndk: missing true'

log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/ndk/build/ndk.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
got=$(echo "$log" | grep '^[DI]/Ndk' || true)
if [ "$got" != "$want" ]; then
    echo "FAIL: unexpected output:" >&2
    echo "$log" >&2
    exit 1
fi
if [ ! -L "$root/data/data/com.example.ndk/lib" ]; then
    echo "FAIL: data/data/com.example.ndk/lib is not a link to the extracted libraries" >&2
    exit 1
fi
echo "$log" | sed -n 's/^I\/droiduin: native /  /p'
echo "ok: ndk"
