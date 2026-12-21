#!/bin/sh
# Builds build/ndk.apk with SDK build-tools and clang (no Gradle, no NDK needed): an
# Activity whose natives live in lib/x86_64/libndktest.so, an android.app.NativeActivity of
# lib/x86_64/libnativeactivity.so, and its Vulkan variant (libnativevulkan.so); a service whose native code
# crashes on request, with a receiver, in a process of its own (:crashy). Without an NDK there are no
# bionic headers or libraries, so jni/ndktest.cpp declares what it uses and links against
# empty stand-ins with bionic's sonames (libc.so, liblog.so, libandroid.so); the runtime's
# shim provides them. libc++_shared.so comes from $LIBCXX_SHARED, else an installed NDK,
# else the MjPdfReader compat APK (fetched into target/apks/compat, checked by SHA-256).
# Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
root=$(cd ../../.. && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes" "$out/stubs" "$out/apk/lib/x86_64"

libcxx=${LIBCXX_SHARED:-}
if [ -z "$libcxx" ]; then
    libcxx=$(ls "$sdk"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so 2>/dev/null | tail -n 1 || true)
fi
if [ -z "$libcxx" ]; then
    pkg=com.gitlab.mudlej.MjPdfReader_5804
    apk=$root/target/apks/compat/$pkg.apk
    if [ ! -f "$apk" ]; then
        mkdir -p "$(dirname "$apk")"
        curl -sSfL --retry 3 -o "$apk.part" "https://f-droid.org/repo/$pkg.apk"
        echo "026d0a38638f2680f75f30b40720eb9fa71e823f6e3d6b4812aff313a9fdaf98  $apk.part" |
            sha256sum -c --quiet
        mv "$apk.part" "$apk"
    fi
    unzip -q -o -j "$apk" lib/x86_64/libc++_shared.so -d "$out/stubs/cxx"
    libcxx=$out/stubs/cxx/libc++_shared.so
fi
cp "$libcxx" "$out/apk/lib/x86_64/libc++_shared.so"

cc="clang --target=x86_64-linux-android24 -fuse-ld=lld -shared -fPIC -nostdlib"
for lib in log android jnigraphics EGL GLESv2 OpenSLES OpenMAXAL aaudio mediandk; do
    $cc -x c /dev/null -Wl,-soname,lib$lib.so -o "$out/stubs/lib$lib.so"
done
# An executable's link needs its libc imports defined (a library's may stay undefined).
echo 'void __libc_init(void) {} void printf(void) {} void getenv(void) {} void getauxval(void) {} void strcmp(void) {}' |
    $cc -x c - -Wl,-soname,libc.so -o "$out/stubs/libc.so"
# ELF TLS (no emulated TLS): general dynamic in ndktest.cpp, TLS descriptors in tlsdesc.c.
clang --target=x86_64-linux-android24 -fPIC -c -fno-emulated-tls -mtls-dialect=gnu2 -O1 -o "$out/tlsdesc.o" jni/tlsdesc.c
$cc -nostdlib++ -O1 -fexceptions -fno-emulated-tls -o "$out/apk/lib/x86_64/libndktest.so" \
    jni/ndktest.cpp jni/aaudio.c jni/openmaxal.c "$out/tlsdesc.o" -L"$out/stubs" -lc -llog -landroid \
    -ljnigraphics -lEGL -lGLESv2 -lOpenSLES -lOpenMAXAL -laaudio -lmediandk "$out/apk/lib/x86_64/libc++_shared.so"
# The NativeActivities' libraries (android.app.lib_name): the glue with the EGL renderer,
# and with the Vulkan one when the host has Vulkan headers ($VULKAN_INCLUDE, default
# /usr/include; they are platform-independent), against freestanding C headers.
$cc -O1 -o "$out/apk/lib/x86_64/libgotls.so" jni/gotls.c -L"$out/stubs" -lc
# Imports libc's unwinder (_Unwind_*): nothing links one in, as in Rust's libraries.
$cc -O1 -o "$out/apk/lib/x86_64/libunwindtest.so" jni/unwind.c -L"$out/stubs" -lc
# JNI_OnLoad in a dependency only (RingRTC's libringrtc.so and libringrtc_rffi.so).
$cc -O1 -DONLOAD_DEP -Wl,-soname,libonloaddep.so -o "$out/apk/lib/x86_64/libonloaddep.so" jni/onload.c
$cc -O1 -o "$out/apk/lib/x86_64/libonloadroot.so" jni/onload.c "$out/apk/lib/x86_64/libonloaddep.so"
# A library whose dependency Java loads after native code dlopened it (Firefox's libxul.so).
$cc -O1 -DDLOPEN_DEP -Wl,-soname,libdlopendep.so -o "$out/apk/lib/x86_64/libdlopendep.so" jni/dlopened.c
$cc -O1 -o "$out/apk/lib/x86_64/libdlopenroot.so" jni/dlopened.c "$out/apk/lib/x86_64/libdlopendep.so"
$cc -O1 -o "$out/apk/lib/x86_64/libnativeactivity.so" jni/native_app.c jni/gles_app.c \
    -L"$out/stubs" -lc -llog -landroid -lEGL -lGLESv2
vkinc=${VULKAN_INCLUDE:-/usr/include}
if [ -f "$vkinc/vulkan/vulkan_core.h" ]; then
    mkdir -p "$out/vkinc"
    ln -s "$vkinc/vulkan" "$vkinc/vk_video" "$out/vkinc/"
    $cc -x c /dev/null -Wl,-soname,libvulkan.so -o "$out/stubs/libvulkan.so"
    $cc -O1 -ffreestanding -nostdinc -isystem "$(clang -print-resource-dir)/include" \
        -isystem "$out/vkinc" -o "$out/apk/lib/x86_64/libnativevulkan.so" jni/native_app.c \
        jni/vulkan_app.c -L"$out/stubs" -lc -llog -landroid -lvulkan
fi
# A bionic executable packaged as a library, as apps ship helper programs, and a library it
# needs that the app ships as an asset (unzipped at run time into a folder named in
# LD_LIBRARY_PATH).
mkdir -p "$out/apk/assets"
echo 'const char *execdep(void) { return "found"; }' |
    $cc -x c - -Wl,-soname,libexecdep.so -o "$out/apk/assets/libexecdep.so"
clang --target=x86_64-linux-android24 -fuse-ld=lld -fPIE -pie -nostdlib -O1 \
    -o "$out/apk/lib/x86_64/libndkexec.so" jni/ndkexec.c -L"$out/stubs" -lc \
    "$out/apk/assets/libexecdep.so"

javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 24 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -A assets -o "$out/ndk.apk"
# invoke-polymorphic (MethodHandle.invokeExact, JitTraps) needs API 26 dex.
"$bt/d8" --lib "$jar" --min-api 26 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q ndk.apk classes.dex && cd apk && zip -q ../ndk.apk lib/x86_64/*.so assets/libexecdep.so)
echo "built $PWD/$out/ndk.apk"
