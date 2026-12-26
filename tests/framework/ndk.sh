#!/bin/sh
# End-to-end NDK library test: builds the ndk test APK (tests/apks/ndk; its libndktest.so
# is compiled at test time with clang, linked against the APK's libc++_shared.so) and runs
# it headless in a fresh prefix. The app loads both libraries with System.loadLibrary
# (rewritten by the translator to droiduin.runtime.NativeLoader) and logs what its natives
# return: a Java_ function (short form), overloads bound by long-form names, a method that
# JNI_OnLoad registered after FindClass of an app class (with ART's "!" fast-JNI marker; it
# returns GetVersion, JNI_VERSION_1_6 as on ART), malloc/snprintf/pthread_create/
# __android_log_print, a C++ exception and std::to_string through libc++_shared, a trap
# hook on host libc (a privileged first byte its SIGSEGV handler redirects, as Meta's are)
# and one on the runtime's dlopen shim called with every signal blocked (SIGSEGV stays
# deliverable, as ART's sigchain keeps it) and then in a child forked as Meta's ForkJail
# does (raw clone, every signal reset to SIG_DFL by raw syscall: the hook still works, a real
# fault still kills the child), HotSpot's deoptimization traps (SIGILL in JIT code, hundreds
# while a MutableCallSite is retargeted) never reaching the app's own SIGILL handler,
# AAssetManager_open, ByteBuffer.allocateDirect's buffer (direct and array-backed as on ART:
# written natively through GetDirectBufferAddress from another thread, via a slice and a
# float view, read through array(), its address unchanged across collections; as native code
# sees them, ART's answers for every view of it, NewDirectByteBuffer's and a heap buffer: the
# address of a slice's start, a capacity in the view's elements, and isDirect() through
# CallBooleanMethod/V/A true, as Conscrypt checks before reading the address; probed by a
# RegisterNatives native on two threads; the per-record cost printed), strings in ART's UTF-8
# (a supplementary character as one 4-byte sequence out of GetStringUTFChars, GetStringUTFLength
# and GetStringUTFRegion and into NewStringUTF), AndroidBitmap pixels written natively and read in Java, a Java
# HardwareBuffer written natively through AHardwareBuffer_lock and read back through
# Bitmap.wrapHardwareBuffer, a native YUV AHardwareBuffer's planes and its Java object,
# AHardwareBuffers as EGLImages on a surfaceless GLES 3 context (cleared through a texture FBO
# and a renderbuffer FBO and read under a CPU lock; written under a lock and sampled), an
# ASurfaceTexture over a Java SurfaceTexture (a CPU frame posted through its producer window,
# latched into an external texture and sampled through the transform matrix: its bottom row
# comes out at the bottom; attaching or detaching twice refused), ELF TLS
# (__thread through __tls_get_addr and TLS descriptors) on two threads, getaddrinfo, regex,
# semaphores, an ALooper native code prepared on a thread before it ran a Java Looper (its fd
# callback, poked from a native thread, runs from Looper.loop on that thread), an AImageReader (PRIVATE,
# as Chromium's video path makes it) whose window's Java Surface MediaCodec renders a VP8 frame
# into and whose window takes CPU frames (the listener called for each, the images' hardware
# buffers sampled as EGLImages, a third image refused until one is deleted), an A-law decode through libmediandk's AMediaCodec (an unknown type refused; its input and buffer formats, parameters) and
# again in async mode (callbacks on the codec's thread; its name, the latency key), the font
# for a Latin run through AFontMatcher and the ASystemFontIterator set, AImageDecoder on a
# PNG (header, a full decode, a short buffer refused, scaled and cropped), bionic's
# pthread_cleanup_push/pop (pthread_exit runs them), android_setsocknetwork, the documented
# failures of AImageReader and ASurfaceControl, a @CriticalNative method JNI_OnLoad registers
# after a FindClass that, as on ART, leaves the class uninitialized,
# an OpenSL ES buffer queue played on the null sink, an OpenSL ES recorder (voice
# communication preset; "Allow privately" by default, so 200 ms of silence delivered in
# real time, then again with the microphone denied: creation fails), an OpenMAX AL engine
# (libOpenMAXAL: OpenSL ES's engine, shared with slCreateEngine; an output mix, a media
# player refused), AAudio (libaaudio: a
# low-latency output fed by a data callback that stops by its result, with its state
# transitions, fixed blocks, positions and timestamps; an output fed by blocking writes,
# primed before start, paused and flushed; an input read with blocking reads, silence in
# real time, its open failing with the microphone denied; the callback timings are logged),
# FileDescriptor.descriptor
# (ART's name for HotSpot's fd) on the main thread and an attached one, FindClass with an
# exception pending (finds the class, the exception stays), a native thread with a 32 KiB
# stack attaching to the VM (ART attaches on any stack; HotSpot needs about 100 KiB, so
# small stacks are raised), native and Java logs
# while descriptor 2 is a pipe (as gomobile's runtime sets it: the log is not stderr), Go's
# inittls in a library exporting x_cgo_init (a pthread key's value found within 384 words of
# the thread pointer on two threads, with 40 other keys taken first), a library importing
# libc's unwinder (_Unwind_*, the host's libgcc_s: a backtrace through its own frames, an
# exception raised with no handler), a JNI_OnLoad only in a library's dependency (ART's
# dlsym on the library searches its dependencies: loading the library runs it, a first
# loadLibrary of the dependency runs it again, a second load of either does not), a library
# Java loads after native code dlopened one that needs it (its natives are bound by the
# loadLibrary, not before), the error for a missing library, JNI 21's IsVirtualThread, a native exit handler (run on an attached thread at System.exit, not after
# SIGTERM), a native fault in the JVM's code reported by the JVM (summary in the log, error file), one in the
# app's library (the report names it and its function, and is kept in the logs); then, installed
# in a prefix of its own with droiduin-system, a service in a process of its own (:crashy) whose
# native code crashes when its client calls it: the client gets DeadObjectException and goes on,
# the process restarts once and, crashing again within AOSP's MIN_CRASH_INTERVAL, is a bad
# process (its binding dies, a broadcast to its receiver doesn't start it) until a launch of the
# app binds it again; each crash is one log line naming its signal and report, no core dump is
# made, and a crash of that process, which showed nothing, is not the app's (its exit record
# says 0 though it ended last); and libndkexec.so (a bionic executable shipped as a library) started with
# ProcessBuilder (droiduin.runtime.ProcessLauncher runs it through exec-native) with the
# folder of a library it needs (unzipped from the APK's assets) in LD_LIBRARY_PATH, which
# neither the host's loader nor the program sees under that name. Then droiduin exec-native
# runs it directly from the app's library directory, the folder in DROIDUIN_LD_LIBRARY_PATH. Then two
# SurfaceViews: one filled through ANativeWindow_lock (RGBA, then a YV12 frame as software
# video players post; its center probed), one cleared through the shim's libEGL + GLES 2 (read back),
# then a 1x1 pbuffer flushed by a context without a config where the display offers one (as
# TikTok's AnimaX draws). Finally the same app runs live in a headless cage (tools/wl-inject,
# 420x900, density 1) on Mesa's software EGL (LIBGL_ALWAYS_SOFTWARE), whose Wayland platform
# crashes on that flush unless the shim hides EGL_KHR_no_config_context, and both surfaces are
# checked on screen. Then the app's android.app.NativeActivity (jni/native_app.c with
# jni/gles_app.c: an app thread on its own ALooper, EGL on the native window, frames from
# AChoreographer) runs in the cage: its lifecycle, window and input-queue callbacks are
# logged, the clear color is probed before and after a click that toggles it, the logged
# motion coordinates and a key are checked, and an Escape the app leaves unhandled comes
# back as Back, which finishes it. Its window surface is sRGB where EGL has
# EGL_KHR_gl_colorspace (as Unity makes it in linear color space): the first frame's center,
# read back, must be the sRGB encoding of the linear clear color. The same runs again on a
# GPU cage (--renderer gles2), where the GPU driver's own Wayland platform presents it (NVIDIA's
# egl-wayland2 leaves the frame unencoded, dark; skipped without a render node or a GPU
# cage). Last, its Vulkan variant (VulkanActivity,
# jni/vulkan_app.c: VK_KHR_android_surface on Wayland) does the same on a GPU cage
# (--renderer gles2), after logging the Vulkan features the device reports (level 0 or 1, the
# API version as Android encodes it, compute), with an implicit Vulkan layer of the host's
# (a manifest whose library doesn't exist) that the loader must leave out; skipped without a
# render node, Vulkan headers, a GPU cage or a Vulkan device that presents. Prints the load, AndroidBitmap, 1080p AHardwareBuffer lock and direct buffer timings.
# The libraries are checked in Android's layout (lib/x86_64/ of the app dir, the data dir's lib
# linked to it), and an install's from before it (straight in lib/) moves there at its next run.
set -eu
# The exec-native lines expect the runtime started without one.
unset LD_LIBRARY_PATH
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Never play sound on the user's audio server.
export DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/ndk/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

root=target/framework-tests/ndk
rm -rf "$root"
want='D/NdkNative: JNI_OnLoad found MainActivity
D/NdkNative: auxv hwcap kernel 1 hwcap2 kernel 1 absent 0 enoent 1 execfn /system/bin/app_process64
D/Ndk: hello from native, java
D/Ndk: twice 42 6
D/Ndk: add 42
I/NdkNative: thread said 42
D/Ndk: libc created=0 thread=42 caught=42 string=12345
D/Ndk: trap hooked 995 after 5 dlopen=1 segv=0 usr1=1 jail=42 1011
D/Ndk: jit traps seen=true app=0
D/Ndk: asset hello from an asset (20 bytes) missing=null
D/Ndk: bitmap 1080x1920 stride 4320 format 1 first 336699ff java ff112233 80ff0000
D/Ndk: hardwareBuffer 4x2 format 1 stride 4 unlock 0 fence -1 wrap ff112233 config=HARDWARE mutable=false closed=true yuv=6x4/35 depth=false
D/Ndk: hardwareBufferGl ext=1 fbo=8cd5 gpu 336699ff 336699ff rb ff0000ff cpu 00ff00ff 0000ffff destroyed=1 err=0
D/Ndk: surfaceTexture window 64x32 posted 0 attach 0 again -38 update 0 timestamp ok matrix -1 1 bottom 0000ffff top ff0000ff detach 0 again -38 err 0
D/Ndk: tls main 6 60 thread 5 9 then 77
D/Ndk: net 127.0.0.1:80 family 2 canon ok
D/Ndk: regex comp 0 nsub 2 exec 0 [4,10) [4,7) [8,10) miss 1
D/Ndk: sem wait 0 timedwait -1 errno 110
D/Ndk: adopted looper ran 1 on its thread 1
D/Ndk: media configure 0 start 0 decoded 320 bytes eos 1 format 8000,1 changed 1 first 8 stop 0 input 8000 buffer 8000 params 0
D/Ndk: media async name 0 c2.droiduin.g711.alaw.decoder set 0 configure 0 start 0 wait 0 decoded 320 eos 1 formats 1 key latency
D/Ndk: image reader codec 64x48/22 fence -1 buffer 0 calls 1 c2185bff | posted 0 32x16/22 fence -1 buffer 0 calls 2 336699ff | full acquire -30002 | freed 32x16/22 fence -1 buffer 0 calls 3 112233ff | err 0
D/Ndk: fonts match Roboto-Regular.ttf weight 700 italic 0 run 3 readable 1 system 1
D/Ndk: image decoder bad -9 create 0 4x2 image/png format 1 stride 16 decode 0 112233ff 445566ff short -5 scale 0 crop 0 decode 0 445566ff animated 0
D/Ndk: direct buffer aligned 1 capacity 64 56 16 slice +8 floats +0 heap null -1 | aligned 1 capacity 64 56 16 slice +8 floats +0 heap null -1 unmoved | direct true true true true heap false array true length 64 offset true bytes 1234 slice 9 9 8 float 2.5 get 3
D/Ndk: direct views 1 +0 1 ttt | 64 +0 64 ttt | 4096 +0 4096 ttt | 16709 +0 16709 ttt | 1048576 +0 1048576 ttt | views +0 16709 ttt, +100 900 ttt, +0 16709 ttt, +0 16709 ttt, +100 900 ttt, +110 890 ttt, +8 496 ttt, +8 496 ttt, +8 248 ttt, +8 124 ttt, +8 248 ttt, +8 124 ttt, +100 225 ttt, null -1 fff | other thread same | made there +0 16709 ttt, +5 16704 ttt | native +0 64 ttt, +4 60 ttt, +0 64 ttt, +4 15 ttt
D/Ndk: strings chars 61f09f9880c3a9c080eda0bd7a length 13 region f09f9880c3a9 past the end thrown new U+1F600
D/Ndk: bionic cleanup 13 net 0 multi 0 bad -1 reason -9 errno 9 image -10002 surface null delay 0
D/Ndk: Critical initialized
D/Ndk: critical 7654321
D/Ndk: sles played 30 buffers, full queue 7, position >= 150 ms, real time
D/Ndk: sles record recorded 20 buffers, preset 4, late config 1, state 1, silence, real time
D/Ndk: omxal engine early 1 realize 0 again 1 state 2 get 0 shared 1 0 mix 0 0 player 12 null profiles 0 interfaces 3 extension 0 ANDROID_SDK_LEVEL_35 null 1 after 0
D/Ndk: aaudio callback start 0 states 2 4 9 10, shared 1, frames 24000 read 24000, fixed blocks 1, timestamps advance, stop in callback AAUDIO_ERROR_INVALID_STATE, real time; write primed 3528 of buffer 3528, wrote 13230, states 6 8 10, written 16758 all read, real time
D/Ndk: aaudio record read 3200 frames 3200, silence, session 1, pause AAUDIO_ERROR_UNIMPLEMENTED, timestamp 0 >= read, state 10, real time
D/Ndk: descriptor main PK thread PK unmapped fail, pending kept
D/Ndk: small stack attach 0
I/Ndk: native log while stderr is a pipe
D/Ndk: java log while stderr is a pipe
D/Ndk: stderr pipe got [stderr text]
D/Ndk: go tls found 1 thread 1
D/Ndk: unwind backtrace level3 level2 level1 raise 5 cleanup 1
D/Ndk: dependency JNI_OnLoad 1 1 2 2
D/Ndk: dlopened first true unbound then 7
D/Ndk: missing true
D/Ndk: process exec argc 3 pb args init 1 env pb dep found ld unset execfn argv0 status 7'
window='D/Ndk: window 300x200 posted 3 yv12 stride 160 center #c2185b'
gl='D/Ndk: gl read #2e7d32 swapped 1 error 0x0 pbuffer flushed 1'

log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/ndk/build/ndk.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
# Timings vary; the surface lines come from two callbacks in either order.
got=$(echo "$log" | grep '^[DI]/Ndk' | grep -v 'lock+unlock\|direct timing\|hardware buffer 1920x1080\|sles 30 buffers in\|sles record 20 buffers in\|aaudio timing\|Ndk: window\|Ndk: gl' || true)
if [ "$got" != "$want" ] || ! echo "$log" | grep -qxF "$window" || ! echo "$log" | grep -qxF "$gl"
then
    echo "FAIL: unexpected output:" >&2
    echo "$log" >&2
    exit 1
fi
# Android's layout: lib/<isa>/ in the app dir, the data dir's lib a link to it.
app=$root/data/app/com.example.ndk
if [ "$(readlink "$root/data/data/com.example.ndk/lib")" != ../../app/com.example.ndk/lib/x86_64 ] ||
    [ ! -f "$app/lib/x86_64/libndktest.so" ] || [ -e "$app/lib/libndktest.so" ]; then
    echo "FAIL: the libraries are not in data/app/com.example.ndk/lib/x86_64, linked from the data dir:" >&2
    ls -lR "$app/lib" "$root/data/data/com.example.ndk/lib" >&2
    exit 1
fi
# An install from before that layout (libraries straight in lib/, the link to lib/) moves
# into it at its next run, the same files (no extraction).
mv "$app/lib/x86_64/"* "$app/lib/" && rmdir "$app/lib/x86_64"
ln -sfn ../../app/com.example.ndk/lib "$root/data/data/com.example.ndk/lib"
inode=$(stat -c %i "$app/lib/libndktest.so")
if echo "$log" | grep -q 'NotImplemented\|^Exception in thread'; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    echo "$log" >&2
    exit 1
fi

# ---- the OpenSL ES recorder with the microphone denied ----
printf '[app."com.example.ndk"]\nmicrophone = "deny"\n' > "$root/data/system/permissions.toml"
denied=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dndk.record=1 tests/apks/ndk/build/ndk.apk 2>&1) || true
if ! echo "$denied" | grep -qxF 'D/Ndk: sles record create 11' ||
    ! echo "$denied" | grep -qxF 'D/Ndk: aaudio open -896'; then
    echo "FAIL: OpenSL ES recorder or AAudio input without the microphone permission:" >&2
    echo "$denied" >&2
    exit 1
fi
if [ "$(readlink "$root/data/data/com.example.ndk/lib")" != ../../app/com.example.ndk/lib/x86_64 ] ||
    [ "$(stat -c %i "$app/lib/x86_64/libndktest.so" 2>/dev/null)" != "$inode" ] ||
    [ -n "$(find "$app/lib" -maxdepth 1 -name '*.so')" ] || [ -e "$app/.lib.migrate" ]; then
    echo "FAIL: the old flat library layout was not moved into lib/x86_64:" >&2
    ls -lRi "$app/lib" "$root/data/data/com.example.ndk/lib" >&2
    exit 1
fi
# ---- native exit handlers: run on an attached thread at System.exit, never after a signal ----
status=0
out=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dndk.exit=1 tests/apks/ndk/build/ndk.apk 2>&1) || status=$?
# The app's own System.exit(3): the process's status, but the app's exit is clean (0).
if [ "$status" != 0 ] || ! echo "$out" | grep -q '^I/droiduin: process .* exited with 3$' ||
    ! echo "$out" | grep -qxF 'D/Ndk: exit handler arg 7 env 0' ||
    ! echo "$out" | grep -qxF 'D/Ndk: virtual thread 0'; then
    echo "FAIL: exit handler at System.exit: status $status, output:" >&2
    echo "$out" >&2
    exit 1
fi
status=0
out=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dndk.exit=term tests/apks/ndk/build/ndk.apk 2>&1) || status=$?
if [ "$status" != 143 ] || echo "$out" | grep -q 'exit handler'; then
    echo "FAIL: exit handler after SIGTERM: status $status, output:" >&2
    echo "$out" >&2
    exit 1
fi
# ---- a native fault in the JVM's code: the JVM reports it (no core file; the error file in
# the app's own data dir, the one part of the prefix its sandbox shows) ----
hs_err=$PWD/$root/data/data/com.example.ndk/hs_err.log
rm -f "$hs_err"
status=0
out=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dndk.exit=crash -J-XX:-CreateCoredumpOnCrash \
    -J-XX:ErrorFile="$hs_err" tests/apks/ndk/build/ndk.apk 2>&1) || status=$?
if [ "$status" = 0 ] || [ "$status" = 139 ] ||
    ! echo "$out" | grep -q '^# Problematic frame:' || ! grep -q 'jni_GetMethodID' "$hs_err"; then
    echo "FAIL: crash report for a native fault: status $status, output:" >&2
    echo "$out" >&2
    exit 1
fi
# ---- a native fault in the app's own library: the JVM's report names the library and the
# function (its dladdr is ours), and lands in the logs, private ----
report=$root/log/com.example.ndk.crash.txt
rm -f "$report"
status=0
out=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dndk.exit=fault -J-XX:-CreateCoredumpOnCrash \
    tests/apks/ndk/build/ndk.apk 2>&1) || status=$?
if [ "$status" = 0 ] || [ "$status" = 139 ] ||
    ! echo "$out" | grep -q '^# C  \[libndktest\.so+0x[0-9a-f]*\]  ndk_fault+0x' ||
    ! echo "$out" | grep -qx "I/droiduin: crash report: $PWD/$report" ||
    ! grep -q '^C  \[libndktest\.so+0x[0-9a-f]*\]  ndk_fault+0x' "$report" ||
    [ "$(stat -c %a "$report")" != 600 ] ||
    [ -n "$(find "$root/data/data/com.example.ndk" -name '.droiduin_hs_err*')" ]; then
    echo "FAIL: crash report for a fault in an app library: status $status, output:" >&2
    echo "$out" >&2
    exit 1
fi

# ---- a service process whose native code crashes, as Google Play services' :unstable may:
# the client gets DeadObjectException and keeps running, the process restarts once, then is a
# bad process (its binding dies, a broadcast doesn't start it) until a launch of the app binds
# it again; each crash is one log line naming the report, and no core dump anywhere ----
ulimit -c 0
ct=$PWD/target/framework-tests/ndk-crashy
croot=$ct/prefix
rm -rf "$ct"
mkdir -p "$ct/home"
# Its own runtime dir (the broker's socket), short; and nothing of the desktop session.
crt=/run/user/$(id -u)/ndk-crashy.$$
mkdir -m 700 "$crt"
crun=
trap '[ -z "$crun" ] || kill "$crun" 2> /dev/null || true; rm -rf "$crt"' EXIT
cenv() {
    env -u WAYLAND_DISPLAY -u DISPLAY -u AT_SPI_BUS_ADDRESS -u XDG_ACTIVATION_TOKEN \
        HOME="$ct/home" XDG_DATA_HOME="$ct/xdg" XDG_RUNTIME_DIR="$crt" \
        DBUS_SESSION_BUS_ADDRESS="unix:path=$ct/no-bus" DBUS_SYSTEM_BUS_ADDRESS="unix:path=$ct/no-bus" \
        DROIDUIN_ROOT="$croot" "$@"
}
since=$(date +%s)
cenv target/debug/droiduin install --framework target/framework tests/apks/ndk/build/ndk.apk > /dev/null 2>&1
clog=$ct/run.log
cenv timeout 180 target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    -J-Dndk.crashy=1 com.example.ndk > "$clog" 2>&1 &
crun=$!
for _ in $(seq 1200); do
    grep -q 'D/Ndk: crashy \(waiting for the user\|failed\)' "$clog" && break
    sleep 0.1
done
# The user launches the app again.
cenv timeout 60 target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    -J-Dndk.crashy=1 com.example.ndk --component .MainActivity > "$ct/launch.log" 2>&1 || true
status=0
wait "$crun" || status=$?
crun=
# The broker started for the app exits once no app is connected; its log is complete then.
for _ in $(seq 40); do
    broker=
    for p in $(pgrep -x droiduin-system || true); do
        if tr '\0' '\n' < "/proc/$p/environ" 2> /dev/null | grep -qx "DROIDUIN_ROOT=$croot"; then
            broker=$p
        fi
    done
    [ -n "$broker" ] || break
    sleep 0.5
done
cfail() {
    echo "FAIL: crashing service process: $1; app log:" >&2
    cat "$clog" >&2
    echo "droiduin-system log:" >&2
    cat "$croot/log/droiduin-system.log" >&2 2> /dev/null || true
    [ -z "$broker" ] || kill "$broker" 2> /dev/null || true
    exit 1
}
[ -z "$broker" ] || cfail "droiduin-system ($broker) still runs with no app connected"
[ "$status" = 0 ] || cfail "run exit status $status"
grep -qxF 'I/droiduin: com.example.ndk is running: delivered' "$ct/launch.log" ||
    cfail "the second launch was not delivered: $(cat "$ct/launch.log")"
want='D/Ndk: crashy connected
D/Ndk: crashy ping answered 42
D/Ndk: crashy crash DeadObjectException
D/Ndk: crashy disconnected
D/Ndk: crashy connected
D/Ndk: crashy crash DeadObjectException
D/Ndk: crashy disconnected
D/Ndk: crashy binding died
D/Ndk: crashy waiting for the user
D/Ndk: crashy launched
D/Ndk: crashy connected
D/Ndk: crashy ping answered 42
D/Ndk: crashy crash when gone returned'
[ "$(grep '^D/Ndk: crashy ' "$clog")" = "$want" ] || cfail "the client's steps"
# The broadcast reached :crashy's receiver once: after the launch, not while it was bad.
[ "$(grep -c 'D/Ndk: crashy receiver in com.example.ndk:crashy$' "$clog")" = 1 ] &&
    [ "$(grep -n 'D/Ndk: crashy receiver in' "$clog" | cut -d: -f1)" -gt \
        "$(grep -n '^D/Ndk: crashy launched$' "$clog" | cut -d: -f1)" ] ||
    cfail "the broadcast to the bad process's receiver"
# Three crashes, each one line naming the signal and the report, no core dump; the app's
# exit is clean though the crashed process ended last (nothing of it was shown).
reports=$croot/data/data/com.example.ndk
[ "$(grep -c "^E/droiduin: process com\.example\.ndk:crashy (pid [0-9]*) crashed: SIGSEGV (0xb); JVM error report: $reports/\.droiduin_hs_err\.[0-9]*\.log$" "$clog")" = 3 ] ||
    cfail "a crash line per crash"
[ "$(grep -c 'CreateCoredumpOnCrash turned off, no core file dumped' "$clog")" = 3 ] ||
    cfail "core dumps not turned off"
[ "$(grep -c '^I/droiduin: process com\.example\.ndk:crashy (pid [0-9]*) exited with 1$' "$clog")" = 3 ] &&
    grep '^I/droiduin: process .* exited with' "$clog" | tail -n 1 | grep -q ':crashy (pid' ||
    cfail "the crashed process's exits"
[ "$(head -n 1 "$reports/.droiduin_exit")" = "status 0" ] || cfail "the app's exit: $(cat "$reports/.droiduin_exit")"
[ -f "$croot/log/com.example.ndk.crash.txt" ] && [ -z "$(find "$reports" -name '.droiduin_hs_err*')" ] ||
    cfail "the last crash report kept in the logs, none left in the data dir"
# systemd-coredump's records since the install (its MESSAGE_ID), of this test's processes only:
# other tests crash droiduin on purpose meanwhile. The app's processes wipe their environment
# and are logged by their PIDs in the sandbox, so they are told by binary and process name; the
# rest (launcher, sandbox host, droiduin-system) by the prefix in their environment.
dumps() {
    journalctl -q --no-pager -a -o cat --since "@$since" \
        MESSAGE_ID=fc2e22bc6ee647b6b90729ab34a250b1 "$@" 2> /dev/null
}
if command -v journalctl > /dev/null; then
    dumped=$(
        dumps --output-fields=COREDUMP_CMDLINE COREDUMP_EXE="$PWD/target/debug/droiduin" |
            grep -a '^com\.example\.ndk' || true
        dumps --output-fields=COREDUMP_CMDLINE COREDUMP_EXE=/system/bin/app_process64 |
            grep -a '^com\.example\.ndk' || true
        dumps --output-fields=COREDUMP_ENVIRON | grep -axF "DROIDUIN_ROOT=$croot" || true
    )
    [ -z "$dumped" ] || cfail "a core dump (see coredumpctl): $dumped"
fi
syslog=$croot/log/droiduin-system.log
k=com.example.ndk/com.example.ndk:crashy
want="W/droiduin-system: $k crashed
W/droiduin-system: Process $k has crashed too many times (crashed quickly): its services stay down and background starts are refused until it is started on request
W/droiduin-system: $k not started: it is a bad process
I/droiduin-system: $k started on request: no longer a bad process
W/droiduin-system: $k crashed"
[ "$(grep -e 'crashed' -e 'bad process' "$syslog")" = "$want" ] || cfail "droiduin-system's crash records"
rm -rf "$crt"
trap - EXIT

# ---- a bionic executable from the app's native library directory ----
exe=$root/data/data/com.example.ndk/lib/libndkexec.so
status=0
ldpath=$root/data/data/com.example.ndk/files/ldpath
out=$(NDK_EXEC=yes DROIDUIN_LD_LIBRARY_PATH=/nowhere::$ldpath target/debug/droiduin exec-native \
    "$exe" one two 2>&1) || status=$?
if [ "$out" != "exec argc 3 one two init 1 env yes dep found ld unset execfn argv0" ] || [ "$status" != 7 ]; then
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
wait-exit 30000
STEPS
live=$root/live.log
target/debug/wl-inject --size 420x900 --log "$live" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root" LIBGL_ALWAYS_SOFTWARE=1 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dndk.live=1 tests/apks/ndk/build/ndk.apk || {
    echo "FAIL: live run in cage; app log:" >&2
    grep -v '\[INFO\]' "$live" >&2 || true
    exit 1
}
grep -qxF "$gl" "$live" || { echo "FAIL: live GL: $(grep 'Ndk: gl' "$live")" >&2; exit 1; }

# ---- NativeActivity in cage: lifecycle, EGL frames, touch, keys, Back ----
# The sample's lines are matched wherever they start: the Vulkan run's loader debug output
# (VK_LOADER_DEBUG) comes in several writes per line, so a line another thread logs meanwhile
# (seen: "lifecycle focus 1" while the app thread created its instance) can land after the
# first part of a loader line.
# native_steps <log line the app reaches when it ends>
native_steps() {
    cat <<STEPS
wait-log "I/NativeSample: (frames 3|vulkan .* failed)" 30000
wait 500
expect-pixel 210 450 #1565c0 4
click 210 450
wait-log "I/NativeSample: motion action=1" 5000
wait 500
screenshot $root/native.png
expect-pixel 210 450 #ef6c00 4
key a
wait-log "I/NativeSample: key action=1 code=29\$" 5000
key Escape
$1
STEPS
}
native_want='I/NativeSample: created sdk 35 density 160 files ok saved 0
I/NativeSample: lifecycle start
I/NativeSample: lifecycle resume
I/NativeSample: input queue attached
I/NativeSample: window created 420x900
I/NativeSample: lifecycle focus 1
I/NativeSample: vsync timelines 1 deadline after
I/NativeSample: frames 3 window 420x900 time ok
I/NativeSample: motion action=0 x=210 y=450 pointers=1 time ok
I/NativeSample: motion action=1 x=210 y=450 pointers=1 time ok
I/NativeSample: key action=0 code=29
I/NativeSample: key action=1 code=29
I/NativeSample: key action=0 code=111
I/NativeSample: key action=1 code=111
I/NativeSample: key action=0 code=4 fallback
I/NativeSample: key action=1 code=4 fallback
I/NativeSample: back: finishing
I/NativeSample: lifecycle pause
I/NativeSample: lifecycle stop
I/NativeSample: window destroyed
I/NativeSample: input queue detached
I/NativeSample: lifecycle destroy'
# check_native <log> <what>: the sample's lines (window and input-queue callbacks may come
# in either order relative to focus and vsync), and no framework gaps.
check_native() {
    got=$(grep -o 'I/NativeSample: .*' "$1" | grep -v '^I/NativeSample: \(vulkan swapchain\|gles srgb\)' | sort)
    if [ "$got" != "$(echo "$native_want" | sort)" ] || grep -q 'NotImplemented\|^Exception in thread' "$1"; then
        echo "FAIL: $2: unexpected output:" >&2
        grep -v '\[INFO\]' "$1" >&2 || true
        exit 1
    fi
}
native_steps "wait-exit 30000" > "$root/native-steps"
native=$root/native.log
target/debug/wl-inject --size 420x900 --log "$native" --script "$root/native-steps" -- \
    env DROIDUIN_ROOT="$root" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dndk.native=1 tests/apks/ndk/build/ndk.apk || {
    echo "FAIL: NativeActivity in cage; app log:" >&2
    grep -v '\[INFO\]' "$native" >&2 || true
    exit 1
}
check_native "$native" "NativeActivity"
# check_srgb <log> <what>: an sRGB window surface's frame was stored sRGB-encoded (or the
# display has no EGL_KHR_gl_colorspace).
check_srgb() {
    if ! grep -qE 'I/NativeSample: gles srgb (ok|unsupported)$' "$1"; then
        echo "FAIL: $2: sRGB window surface not encoded: $(grep -o 'I/NativeSample: gles srgb.*' "$1")" >&2
        grep '^[EW]/droiduin\|app EGL display' "$1" >&2 || true
        exit 1
    fi
}
check_srgb "$native" "NativeActivity"

# ---- the GLES NativeActivity again on a GPU cage: the host driver's sRGB window surface ----
# The cage renders with GLES, so the app's EGL presents through the GPU driver's Wayland
# platform (NVIDIA's egl-wayland2 1.0.2 leaves an sRGB window surface's frames unencoded,
# dark; Droiduin makes NVIDIA's driver use egl-wayland where both are installed).
gpugl=$root/gpu-gles.log
if ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    gpugl_result="skip: NativeActivity on a GPU cage (no render node)"
else
    native_steps "wait-exit 30000" > "$root/gpu-gles-steps"
    if target/debug/wl-inject --renderer gles2 --size 420x900 --log "$gpugl" \
        --script "$root/gpu-gles-steps" -- env DROIDUIN_ROOT="$root" target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 -J-Dndk.native=1 \
        tests/apks/ndk/build/ndk.apk; then
        check_native "$gpugl" "NativeActivity on a GPU cage"
        check_srgb "$gpugl" "NativeActivity on a GPU cage"
        gpugl_result="ok: NativeActivity on a GPU cage ($(grep -o 'gles srgb [a-z]*' "$gpugl" | tail -1))"
    elif ! grep -q 'I/NativeSample' "$gpugl"; then
        gpugl_result="skip: NativeActivity on a GPU cage (GPU cage did not start; see $gpugl)"
    else
        check_srgb "$gpugl" "NativeActivity on a GPU cage"
        echo "FAIL: NativeActivity on a GPU cage; app log:" >&2
        grep -v '\[INFO\]' "$gpugl" >&2 || true
        exit 1
    fi
fi

# ---- its Vulkan variant on a GPU cage ----
# The run must end by itself with status 0 (cage exits with the app's status, which
# wait-exit checks). A skip still fails if the app died by a signal other than the SIGTERM
# that ends a run early: the supervisor logs each process's wait status as 128 + signal.
vulkan=$root/vulkan.log
if [ ! -f tests/apks/ndk/build/apk/lib/x86_64/libnativevulkan.so ]; then
    vulkan_result="skip: NativeActivity on Vulkan (no Vulkan headers)"
elif ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    vulkan_result="skip: NativeActivity on Vulkan (no render node)"
else
    native_steps "wait-exit 30000" > "$root/vulkan-steps"
    # An implicit layer of the host's (in the app's data dir, which the sandbox shows), whose
    # library doesn't exist: the loader must leave it out, never try to load it.
    layers=$root/data/data/com.example.ndk/files/layers
    mkdir -p "$layers"
    printf '{"file_format_version":"1.0.0","layer":{"name":"VK_LAYER_DROIDUIN_test_host",%s}}\n' \
        '"type":"GLOBAL","library_path":"/nonexistent/libdroiduin_test_layer.so","api_version":"1.3.0","implementation_version":"1","description":"test","disable_environment":{"DISABLE_DROIDUIN_TEST_LAYER":"1"}' \
        > "$layers/host.json"
    if target/debug/wl-inject --renderer gles2 --size 420x900 --log "$vulkan" \
        --script "$root/vulkan-steps" -- env DROIDUIN_ROOT="$root" \
        VK_ADD_IMPLICIT_LAYER_PATH=/data/user/0/com.example.ndk/files/layers VK_LOADER_DEBUG=layer \
        target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 -J-Dndk.vulkan=1 \
        tests/apks/ndk/build/ndk.apk; then
        check_native "$vulkan" "NativeActivity on Vulkan"
        if grep -q 'libdroiduin_test_layer' "$vulkan" ||
            ! grep -qi 'Layer "VK_LAYER_DROIDUIN_test_host" forced disabled' "$vulkan"; then
            echo "FAIL: NativeActivity on Vulkan: the host's implicit layer was not left out:" >&2
            grep 'VK_LAYER_DROIDUIN_test_host\|libdroiduin_test_layer' "$vulkan" >&2 || true
            exit 1
        fi
        grep -qE 'I/VulkanFeatures: level=[01] version=0x40[1-9a-f]000 compute=(0|-1) has=true,false$' \
            "$vulkan" || {
            echo "FAIL: NativeActivity on Vulkan: Vulkan features not reported as on Android:" >&2
            grep '^I/VulkanFeatures' "$vulkan" >&2 || true
            exit 1
        }
        vulkan_result="ok: NativeActivity on Vulkan (GPU cage: $(sed -n 's/.*I\/NativeSample: vulkan //p' "$vulkan"); features $(sed -n 's/.*I\/VulkanFeatures: //p' "$vulkan"))"
    elif grep -E '^I/droiduin: process .* exited with (129|13[0-9]|14[0-24-9]|1[5-9][0-9])$' "$vulkan" >&2; then
        echo "FAIL: NativeActivity on Vulkan: the app died by a signal; app log:" >&2
        grep -v '\[INFO\]' "$vulkan" >&2 || true
        exit 1
    elif grep -q 'I/NativeSample: vulkan .* failed' "$vulkan"; then
        vulkan_result="skip: NativeActivity on Vulkan ($(grep -m1 -o 'I/NativeSample: vulkan .* failed.*' "$vulkan" | cut -d' ' -f2-))"
    elif ! grep -q 'I/NativeSample' "$vulkan"; then
        vulkan_result="skip: NativeActivity on Vulkan (GPU cage did not start; see $vulkan)"
    else
        echo "FAIL: NativeActivity on Vulkan; app log:" >&2
        grep -v '\[INFO\]' "$vulkan" >&2 || true
        exit 1
    fi
fi

echo "$log" | sed -n 's/^I\/droiduin: native /  /p; s/^I\/NdkNative: \(bitmap.*\|hardware buffer.*\)/  \1/p; s/^D\/Ndk: \(direct timing.*\)/  \1/p'
echo "ok: ndk (headless + live cage: ANativeWindow, EGL/GLES, OpenSL ES, TLS, libc translations)"
echo "ok: ndk NativeActivity (cage: lifecycle, ALooper, AInputQueue, AChoreographer, EGL)"
echo "$gpugl_result"
echo "$vulkan_result"
