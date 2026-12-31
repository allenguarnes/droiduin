#!/bin/sh
# End-to-end test of the arm64 bridge (crate::arm64_bridge, bridge/): an app whose only native
# code is an arm64 JNI library (tests/apks/arm64) installs and runs sandboxed in a fresh prefix
# holding the bridge component, and its natives answer through the bridge: short-form Java_
# names (ints, a string through GetStringUTFChars/NewStringUTF and the libc proxy, a byte
# array, an instance method with doubles and a float), a Java method called back through
# CallStaticIntMethod (varargs: the bridge asks for the method's shorty), a method JNI_OnLoad
# registers with RegisterNatives after FindClass of the app's class (and one a dependency's
# JNI_OnLoad registers when the app loads it by name later), a guest thread attaching
# to the VM, and 100000 calls in a loop; C++ exceptions thrown in guest code after a call into
# Java and caught there by type and by a catch-all (libc++_shared); guest code ending the
# process (abort, _exit, exit with a failure status) named in the log with its library; guest
# threads calling Java while the VM exits, and a call of a method whose lookup failed; signal handlers next to the JVM's (a guest SIGSEGV
# handler that recovers from the library's own fault with siglongjmp stays installed while the
# JVM takes its null-check faults, from Java and from guest callbacks with every signal blocked,
# collects and reaches safepoints; a trap hook: a call into memory that is not executable, sent
# on by the guest's SIGSEGV handler, and one on an undefined instruction (SIGILL, ILL_ILLOPC at
# its pc) sent on by a SIGILL handler; SIGUSR1 and SIGPIPE handlers; the old actions the guest
# sees; a guest SIGSEGV handler calling Java, whose null checks fault into the JVM); the
# system libraries through their proxies to the NDK shim (the guest liblog's messages in our
# log, an AAssetManager read, an ALooper fd callback into guest code, a GLES clear read back on
# a surfaceless EGL context); the process's ABI identity, as ART's native bridge makes it
# (Build.CPU_ABI arm64-v8a and os.arch aarch64), with arm64-v8a alone in Build.SUPPORTED_ABIS,
# SUPPORTED_64_BIT_ABIS and the ro.product.cpu.abi and abilist native code reads;
# ApplicationInfo.primaryCpuAbi arm64-v8a and
# nativeLibraryDir lib/arm64, where its libraries are); three launches, as the VM's memory layout differs between them. ARM
# translation is on by default, and turned off as the Hub does, in the prefix's settings;
# DROIDUIN_ARM64_BRIDGE=0 turns it off too. Off (and so with the component gone), the installed app refuses to start,
# saying why, and the same prefix refuses the install, pointing at the Hub's Components page; on, an app with
# x86_64 code never has the bridge in its view, and its process lists x86_64 first.
# Then the install plans for an app with code for both ABIs (tests/apks/hybrid): x86_64
# libraries run natively and the arm64-only one through the bridge, in one process, with the
# device's ABI list (x86_64,arm64-v8a); an x86_64 library that needs an ARM-only one makes the
# whole arm64 set run through the bridge, listing arm64-v8a alone;
# with neither set complete the install is refused.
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
sh tests/apks/hybrid/build.sh > /dev/null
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

# ---- every name the proxy libraries ask the host for resolves, except the listed known gaps ----
# (bridge/proxy-gaps.txt): the host functions (NULL thunk) and variables of each proxy's
# trampoline table; libc and libm are our own proxies (glibc_host/proxy_libc).
api=$bridge/src/frameworks/libs/native_bridge_support/android_api
mkdir -p target/framework-tests
for lib in $(sed -n 's/^libberberis_proxy_\(.*\)_glibc$/\1/p' bridge/tools/targets.txt); do
    case $lib in libc | libm) continue ;; esac
    awk -v lib="$lib.so" '/kKnownVariables\[\]/ { v = 1 }
        /^\{"/ && (v || /\(NULL\)\},$/) { split($0, f, "\""); print lib "\t" f[2] }' \
        "$api/$lib/proxy/trampolines_arm64_to_x86_64-inl.h"
done > target/framework-tests/arm64-proxied.tsv
DROIDUIN_PROXIED=$PWD/target/framework-tests/arm64-proxied.tsv cargo test -q -p droiduin --bin droiduin \
    arm64_bridge::tests::proxied_names_resolve -- --ignored > target/framework-tests/arm64-proxied.log 2>&1 ||
    fail "the proxied names without a host function changed" "$(cat target/framework-tests/arm64-proxied.log)"

# ---- off, as the Hub's switch sets it: refused, bridge component or not, pointing at the Hub ----
mkdir -p "$root/data/system"
printf '[droiduin]\narm_translation = "off"\n' > "$root/data/system/settings.toml"
if out=$(droiduin install --framework target/framework "$apk" 2>&1); then
    fail "an ARM-only app installed with ARM translation off" "$out"
fi
echo "$out" | grep -qF 'native code for arm64-v8a only, not x86_64' ||
    fail "the refusal doesn't say why" "$out"
echo "$out" | grep -qF 'install ARM translation in the Hub (Components → ARM translation; its switch is in Advanced)' ||
    fail "the refusal doesn't point at the Hub's Components page" "$out"
if out=$(droiduin install --framework target/framework tests/apks/hybrid/build/hybrid.apk 2>&1); then
    fail "an app with incomplete x86_64 code installed with ARM translation off" "$out"
fi
echo "$out" | grep -qF 'it lacks libharm.so, which the app has for arm64-v8a; the app needs ARM translation: install it in the Hub' ||
    fail "the incomplete app's refusal" "$out"

# ---- on (the default): installs its arm64 libraries and runs through the bridge ----
rm "$root/data/system/settings.toml"
out=$(droiduin install --framework target/framework "$apk" 2>&1) ||
    fail "install with the bridge" "$out"
[ -f "$root/data/app/com.example.arm64/lib/arm64/libarm64test.so" ] ||
    fail "the arm64 library was not extracted" "$out"
want='D/Arm64: add 42 describe aarch64 code greets java (4)
D/Arm64: checksum 115397260940329 scale 8.0
D/Arm64: callback 42 registered 1099511627779 thread 42 dep 7
D/Arm64: loop 5000050000
D/Arm64: signals installed 1 recovered 1 jvm 1000 blocked 1000 gc 64 recovered 1 trap 43 ill 43 restored 1
D/Arm64: usr1 2 pipe 1 handler java 3
D/Arm64: log true asset hello from assets 18 looper 42 egl 1 pixel 336699ff
D/Arm64: exceptions boom 42 any
D/Arm64: abi arm64-v8a arch aarch64 abis arm64-v8a 64 arm64-v8a guest arm64-v8a arm64-v8a raw 1 primary arm64-v8a libdir arm64 true'
# Three launches: the VM lays its memory out differently in each (the shared base archive,
# recording the app's AOT cache, running from it), and the bridge needs room below 2 GB.
# The cached run uses all of its cache: its heap sits above the bridge's window at the
# creation too (arm64_bridge::HEAP_BASE), so the archived heap needs no rewrite of its
# compressed pointers, and the archived module graph and linked classes are used.
for launch in first recording cached; do
    xlog=
    [ $launch != cached ] || xlog=-J-Xlog:aot=info
    log=$(droiduin run --framework target/framework $xlog \
        -J-Ddroiduin.headless=1 com.example.arm64 2>&1) || fail "$launch run exited nonzero" "$log"
    if [ $launch = cached ]; then
        echo "$log" | grep -q '^I/droiduin: JVM start .* (AOT cache[,)]' ||
            fail "the cached run did not map its cache" "$log"
        echo "$log" | grep -q 'initial full module graph: enabled' &&
            echo "$log" | grep -q 'Using AOT-linked classes: true' ||
            fail "the cached run dropped part of its cache" "$log"
        if echo "$log" | grep -q 'quick relocation not possible'; then
            fail "the cached run rewrote its archived heap (compressed pointers differ)" "$log"
        fi
    fi
    [ "$(echo "$log" | grep '^D/Arm64: ')" = "$want" ] ||
        fail "natives through the bridge ($launch run)" "$log"
    echo "$log" | grep -qxF 'I/Arm64Guest: guest says hello 42' ||
        fail "the guest liblog's message ($launch run)" "$log"
    if echo "$log" | grep -q 'NotImplemented\|^Exception in thread\|UnsatisfiedLinkError'; then
        fail "framework gaps or uncaught exceptions ($launch run)" "$log"
    fi
done

# ---- guest code ending the process is named in the log, with the library that did it ----
for end in '0 abort()' '1 _exit(7)' '2 exit(9)'; do
    if log=$(droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        -J-Darm64.end=${end%% *} com.example.arm64 2>&1); then
        fail "guest ${end#* }: the run exited with 0" "$log"
    fi
    echo "$log" | grep -qF "E/droiduin: process ended by ${end#* } at libarm64cxx.so+0x" ||
        fail "guest ${end#* } is not named in the log" "$log"
done

# ---- guest threads calling Java while the VM exits don't abort the process (JVMTI no longer
# names their methods then); a race, so several exits ----
for launch in 1 2 3 4 5; do
    log=$(droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        -J-Darm64.calls=exit com.example.arm64 2>&1) || fail "exit with guest callers: exited nonzero" "$log"
    echo "$log" | grep -qxF 'D/Arm64: exiting with 4 callers' &&
        echo "$log" | grep -q '^I/droiduin: process com.example.arm64 .* exited with 0$' ||
        fail "exit with guest callers" "$log"
done

# ---- a guest calling the method of a failed lookup aborts, as on ART, naming the lookup ----
if log=$(droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    -J-Darm64.calls=missing com.example.arm64 2>&1); then
    fail "a call of no method: the run exited with 0" "$log"
fi
echo "$log" | grep -q '^E/droiduin: arm64 code calls jmethodID 0x0, no method' &&
    echo "$log" | grep -q 'java.lang.NoSuchMethodError: .*missing' ||
    fail "a call of no method is not explained in the log" "$log"

# ---- turned off (the override; the same as the component gone): the bridged app says why
# it can't start, and keeps its libraries ----
if log=$(DROIDUIN_ARM64_BRIDGE=0 droiduin run --framework target/framework -J-Ddroiduin.headless=1 com.example.arm64 2>&1); then
    fail "the bridged app ran without the bridge" "$log"
fi
echo "$log" | grep -qF 'runs through ARM translation, which is not available' ||
    fail "no clear error without the bridge" "$log"
[ -f "$root/data/app/com.example.arm64/lib/arm64/libarm64test.so" ] ||
    fail "the arm64 libraries were removed without the bridge"

# ---- an app with x86_64 code never sees the bridge, on or not ----
# Not while ndk.sh checks that its run of this app dumps no core: this one does, on purpose.
exec 8> target/.ndk-dumps.lock
flock 8
log=$(droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 \
    tests/apks/ndk/build/ndk.apk 2>&1) || fail "the x86_64 app's run exited nonzero" "$log"
flock -u 8
echo "$log" | grep -qxF 'D/Ndk: add 42' || fail "the x86_64 app's natives" "$log"
head -n 1 "$root/data/app/com.example.ndk/lib/.stamp" | grep -q '^abi ' &&
    fail "the x86_64 app's libraries are marked for the bridge"

# ---- hybrid: x86_64 libraries natively, the arm64-only one (and the arm64 library it
# needs) through the bridge; the process is the device's (x86_64 first). "primary" is its
# ro.product.cpu.abi too: ManifestInfo takes the own app's primaryCpuAbi from Build.CPU_ABI,
# which reads that property unless the launcher set droiduin.app_abi (ARM-only apps) ----
hybrid() { # hybrid <apk>: installs it and prints its log line
    out=$(droiduin install --framework target/framework "tests/apks/hybrid/build/$1" 2>&1) ||
        fail "install $1" "$out"
    log=$(droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.hybrid 2>&1) || fail "$1: run exited nonzero" "$log"
    if echo "$log" | grep -q 'NotImplemented\|^Exception in thread\|UnsatisfiedLinkError'; then
        fail "$1: framework gaps or uncaught exceptions" "$log"
    fi
    echo "$log" | grep '^D/Hybrid: '
}
libs() { (cd "$root/data/app/com.example.hybrid/lib" && find . -name '*.so' | sort | tr '\n' ' '); }
got=$(hybrid hybrid.apk)
[ "$got" = 'D/Hybrid: hx x86_64 harm aarch64 abis x86_64,arm64-v8a primary x86_64' ] ||
    fail "hybrid: x86_64 natively, arm64 through the bridge, ro.product.cpu.abi x86_64" "$got"
[ "$(libs)" = './arm64/libharm.so ./arm64/libshared.so ./x86_64/libhx.so ./x86_64/libshared.so ' ] ||
    fail "hybrid: the libraries extracted" "$(libs)"
[ "$(head -n 1 "$root/data/app/com.example.hybrid/lib/.stamp")" = 'abi x86_64+arm64-v8a' ] ||
    fail "hybrid: the stamp"
# Off: it doesn't start either, and its libraries stay.
if log=$(DROIDUIN_ARM64_BRIDGE=0 droiduin run --framework target/framework -J-Ddroiduin.headless=1 com.example.hybrid 2>&1); then
    fail "the hybrid app ran without the bridge" "$log"
fi
[ -f "$root/data/app/com.example.hybrid/lib/arm64/libharm.so" ] ||
    fail "the hybrid app's arm64 libraries were removed without the bridge"
# An x86_64 library needing one that is ARM's only: the whole arm64 set, bridged.
got=$(hybrid hybrid-cross.apk)
[ "$got" = 'D/Hybrid: hx aarch64 harm aarch64 abis arm64-v8a primary arm64-v8a' ] ||
    fail "cross-ABI dependency: all through the bridge" "$got"
[ "$(libs)" = './arm64/libharm.so ./arm64/libhx.so ./arm64/libshared.so ' ] ||
    fail "cross-ABI dependency: the libraries extracted" "$(libs)"
# Neither set complete: refused, and the installed app stays as it was.
if out=$(droiduin install --framework target/framework tests/apks/hybrid/build/hybrid-refused.apk 2>&1); then
    fail "an app with neither ABI complete installed" "$out"
fi
echo "$out" | grep -qF "can't be split between them: libhx.so (x86_64) needs libharm.so, which the app has for arm64-v8a only" ||
    fail "the refusal of a cross-ABI dependency" "$out"
echo "arm64 bridge ok"
