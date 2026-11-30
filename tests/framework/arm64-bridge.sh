#!/bin/sh
# End-to-end test of the arm64 bridge (crate::arm64_bridge, bridge/): an app whose only native
# code is an arm64 JNI library (tests/apks/arm64) installs and runs sandboxed in a fresh prefix
# holding the bridge component, and its natives answer through the bridge: short-form Java_
# names (ints, a string through GetStringUTFChars/NewStringUTF and the libc proxy, a byte
# array, an instance method with doubles and a float), a Java method called back through
# CallStaticIntMethod (varargs: the bridge asks for the method's shorty), a method JNI_OnLoad
# registers with RegisterNatives after FindClass of the app's class, a guest thread attaching
# to the VM, and 100000 calls in a loop; signal handlers next to the JVM's (a guest SIGSEGV
# handler that recovers from the library's own fault with siglongjmp stays installed while the
# JVM takes its null-check faults, from Java and from guest callbacks with every signal blocked,
# collects and reaches safepoints; SIGUSR1 and SIGPIPE handlers; the old actions the guest
# sees; a guest SIGSEGV handler calling Java, whose null checks fault into the JVM); the
# system libraries through their proxies to the NDK shim (the guest liblog's messages in our
# log, an AAssetManager read, an ALooper fd callback into guest code, a GLES clear read back on
# a surfaceless EGL context); the process's ABI identity (Build.SUPPORTED_ABIS, the
# ro.product.cpu.abi* properties native code reads, ApplicationInfo.primaryCpuAbi and
# nativeLibraryDir); three launches, as the VM's memory layout differs between them. With the
# component gone, the installed app refuses to start, saying why. Without the developer switch the same prefix refuses
# the install as ever, and with it an app with x86_64 code never has the bridge in its view.
#
# The bridge is an optional component built apart from the normal build (minutes of C++), so
# this skips unless it is built: sh bridge/build.sh && sh bridge/package.sh. Either way the
# bridge's scripts are checked for syntax.
set -eu
unset LD_LIBRARY_PATH
cd "$(dirname "$0")/../.."
for s in bridge/build.sh bridge/package.sh bridge/guest/ndk_sysroot.sh bridge/tools/aosp_headers.sh \
    bridge/tools/ndk_headers.sh bridge/tools/mkpatch.sh bridge/tests/ndktest/build.sh \
    bridge/tests/ndktest/run.sh; do
    sh -n "$s"
done
for p in bridge/tools/bp.py bridge/tools/ndk_forward.py; do
    python3 -I -c 'import ast, sys; ast.parse(open(sys.argv[1]).read())' "$p"
done
bridge=${DROIDUIN_BRIDGE_DIR:-$PWD/target/bridge}
component=$(ls -d "$bridge"/component/*/ 2> /dev/null | tail -n 1)
if [ "$(uname -m)" != x86_64 ] || [ -z "$component" ]; then
    echo "arm64 bridge: scripts ok; SKIP run (bridge not built: sh bridge/build.sh && sh bridge/package.sh)"
    exit 0
fi
ulimit -c 0 # a bridged process reserves tens of GB of address space: never dump it
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
export DROIDUIN_HOST=none
export DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/arm64/build.sh > /dev/null
sh tests/apks/ndk/build.sh > /dev/null
sh tests/build.sh -p droiduin

root=$PWD/target/framework-tests/arm64-bridge
rm -rf "$root"
version=$(basename "$component")
mkdir -p "$root/components/arm64-bridge"
cp -r "$component" "$root/components/arm64-bridge/$version"
echo "$version" > "$root/components/arm64-bridge/current"
apk=tests/apks/arm64/build/arm64.apk
droiduin() {
    env -u WAYLAND_DISPLAY -u DISPLAY DROIDUIN_ROOT="$root" target/debug/droiduin "$@"
}
fail() {
    echo "FAIL: $1" >&2
    [ -z "${2:-}" ] || echo "$2" >&2
    exit 1
}

# ---- without the switch: refused as ever, bridge component or not ----
if out=$(droiduin install --framework target/framework "$apk" 2>&1); then
    fail "an ARM-only app installed without the developer switch" "$out"
fi
echo "$out" | grep -qF 'native code for arm64-v8a only, not x86_64' ||
    fail "the refusal doesn't say why" "$out"

# ---- with it: installs its arm64 libraries and runs through the bridge ----
out=$(DROIDUIN_ARM64_BRIDGE=1 droiduin install --framework target/framework "$apk" 2>&1) ||
    fail "install with the bridge" "$out"
[ -f "$root/data/app/com.example.arm64/lib/libarm64test.so" ] ||
    fail "the arm64 library was not extracted" "$out"
want='D/Arm64: add 42 describe aarch64 code greets java (4)
D/Arm64: checksum 115397260940329 scale 8.0
D/Arm64: callback 42 registered 1099511627779 thread 42
D/Arm64: loop 5000050000
D/Arm64: signals installed 1 recovered 1 jvm 1000 blocked 1000 gc 64 recovered 1 restored 1
D/Arm64: usr1 2 pipe 1 handler java 3
D/Arm64: log true asset hello from assets 18 looper 42 egl 1 pixel 336699ff
D/Arm64: abis arm64-v8a,x86_64 64 arm64-v8a,x86_64 guest arm64-v8a arm64-v8a,x86_64 primary arm64-v8a libdir lib true'
# Three launches: the VM lays its memory out differently in each (the shared base archive,
# recording the app's AOT cache, running from it), and the bridge needs room below 2 GB.
for launch in first recording cached; do
    log=$(DROIDUIN_ARM64_BRIDGE=1 droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 com.example.arm64 2>&1) || fail "$launch run exited nonzero" "$log"
    [ "$(echo "$log" | grep '^D/Arm64: ')" = "$want" ] ||
        fail "natives through the bridge ($launch run)" "$log"
    echo "$log" | grep -qxF 'I/Arm64Guest: guest says hello 42' ||
        fail "the guest liblog's message ($launch run)" "$log"
    if echo "$log" | grep -q 'NotImplemented\|^Exception in thread\|UnsatisfiedLinkError'; then
        fail "framework gaps or uncaught exceptions ($launch run)" "$log"
    fi
done

# ---- the component gone (here: the switch off): the bridged app says why it can't start ----
if log=$(droiduin run --framework target/framework -J-Ddroiduin.headless=1 com.example.arm64 2>&1); then
    fail "the bridged app ran without the bridge" "$log"
fi
echo "$log" | grep -qF 'runs through ARM translation, which is not available' ||
    fail "no clear error without the bridge" "$log"
[ -f "$root/data/app/com.example.arm64/lib/libarm64test.so" ] ||
    fail "the arm64 libraries were removed without the bridge"

# ---- an app with x86_64 code never sees the bridge, switch or not ----
log=$(DROIDUIN_ARM64_BRIDGE=1 droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 \
    tests/apks/ndk/build/ndk.apk 2>&1) || fail "the x86_64 app's run exited nonzero" "$log"
echo "$log" | grep -qxF 'D/Ndk: add 42' || fail "the x86_64 app's natives" "$log"
head -n 1 "$root/data/app/com.example.ndk/lib/.stamp" | grep -q '^abi ' &&
    fail "the x86_64 app's libraries are marked for the bridge"
echo "arm64 bridge ok"
