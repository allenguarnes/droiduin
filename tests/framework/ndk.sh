#!/bin/sh
# End-to-end NDK library test: builds the ndk test APK (tests/apks/ndk; its libndktest.so
# is compiled at test time with clang, linked against the APK's libc++_shared.so) and runs
# it headless in a fresh prefix. The app loads both libraries with System.loadLibrary
# (rewritten by the translator to droiduin.runtime.NativeLoader) and logs what its natives
# return: a Java_ function (short form), overloads bound by long-form names, a method that
# JNI_OnLoad registered after FindClass of an app class, malloc/snprintf/pthread_create/
# __android_log_print, a C++ exception and std::to_string through libc++_shared,
# AAssetManager_open, AndroidBitmap pixels written natively and read in Java, ELF TLS
# (__thread through __tls_get_addr and TLS descriptors) on two threads, getaddrinfo, regex,
# semaphores, an OpenSL ES buffer queue played on the null sink, FileDescriptor.descriptor
# (ART's name for HotSpot's fd) on the main thread and an attached one, and the error for a
# missing library, and libndkexec.so (a bionic executable shipped as a library) started with
# ProcessBuilder (droiduin.runtime.ProcessLauncher runs it through exec-native). Then
# droiduin exec-native runs it directly from the app's library directory. Then two
# SurfaceViews: one filled through ANativeWindow_lock (its center probed), one cleared through the shim's libEGL + GLES 2 (read back). Finally the same app
# runs live in a headless cage (tools/wl-inject, 420x900, density 1) and both surfaces are
# checked on screen. Prints the load and AndroidBitmap lock timings.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Never play sound on the user's audio server.
export DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/ndk/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject

root=target/framework-tests/ndk
rm -rf "$root"
want='D/NdkNative: JNI_OnLoad found MainActivity
D/Ndk: hello from native, java
D/Ndk: twice 42 6
D/Ndk: add 42
I/NdkNative: thread said 42
D/Ndk: libc created=0 thread=42 caught=42 string=12345
D/Ndk: asset hello from an asset (20 bytes) missing=null
D/Ndk: bitmap 1080x1920 stride 4320 format 1 first 336699ff java ff112233 80ff0000
D/Ndk: tls main 6 60 thread 5 9 then 77
D/Ndk: net 127.0.0.1:80 family 2 canon ok
D/Ndk: regex comp 0 nsub 2 exec 0 [4,10) [4,7) [8,10) miss 1
D/Ndk: sem wait 0 timedwait -1 errno 110
D/Ndk: sles played 30 buffers, full queue 7, position >= 150 ms, real time
D/Ndk: descriptor main PK thread PK unmapped fail
D/Ndk: missing true
D/Ndk: process exec argc 3 pb args init 1 env pb status 7'
window='D/Ndk: window 300x200 posted 3 center #c2185b'
gl='D/Ndk: gl read #2e7d32 swapped 1 error 0x0'

log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/ndk/build/ndk.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
# Timings vary; the surface lines come from two callbacks in either order.
got=$(echo "$log" | grep '^[DI]/Ndk' | grep -v 'lock+unlock\|sles 30 buffers in\|Ndk: window\|Ndk: gl' || true)
if [ "$got" != "$want" ] || ! echo "$log" | grep -qxF "$window" || ! echo "$log" | grep -qxF "$gl"
then
    echo "FAIL: unexpected output:" >&2
    echo "$log" >&2
    exit 1
fi
if [ ! -L "$root/data/data/com.example.ndk/lib" ]; then
    echo "FAIL: data/data/com.example.ndk/lib is not a link to the extracted libraries" >&2
    exit 1
fi
if echo "$log" | grep -q 'NotImplemented\|^Exception in thread'; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    echo "$log" >&2
    exit 1
fi

# ---- a bionic executable from the app's native library directory ----
exe=$root/data/data/com.example.ndk/lib/libndkexec.so
status=0
out=$(NDK_EXEC=yes target/debug/droiduin exec-native "$exe" one two 2>&1) || status=$?
if [ "$out" != "exec argc 3 one two init 1 env yes" ] || [ "$status" != 7 ]; then
    echo "FAIL: exec-native: status $status, output: $out" >&2
    exit 1
fi

# ---- live in cage: SurfaceViews at (20,20) and (20,240), 300x200 ----
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Ndk: window" 15000
wait-log "^D/Ndk: gl" 15000
wait 1000
screenshot $root/live.png
expect-pixel 170 120 #c2185b 4
expect-pixel 22 22 #c2185b 4
expect-pixel 170 340 #2e7d32 4
expect-pixel 370 120 #fafafa 4
key Escape
wait-exit 10000
STEPS
live=$root/live.log
target/debug/wl-inject --size 420x900 --log "$live" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dndk.live=1 tests/apks/ndk/build/ndk.apk || {
    echo "FAIL: live run in cage; app log:" >&2
    grep -v '\[INFO\]' "$live" >&2 || true
    exit 1
}
grep -qxF "$gl" "$live" || { echo "FAIL: live GL: $(grep 'Ndk: gl' "$live")" >&2; exit 1; }

echo "$log" | sed -n 's/^I\/droiduin: native /  /p; s/^I\/NdkNative: \(bitmap.*\)/  \1/p'
echo "ok: ndk (headless + live cage: ANativeWindow, EGL/GLES, OpenSL ES, TLS, libc translations)"
