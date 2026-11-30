#!/bin/sh
# arm64 Android (bionic) sysroot for building dynamic NDK-style test programs, without the NDK
# download (Android SDK license). Laid out like the NDK's sysroot so that plain
#   clang --target=aarch64-linux-android37 --sysroot=... -resource-dir=...
# works. Everything comes from AOSP git at the commits the guest libraries were built from
# (dl/prebuilts/SOURCES.json), fetched over gitiles:
#   - headers: bionic libc/include + kernel uapi headers (BSD / GPL-2.0-with-syscall-note headers,
#     the same ones the NDK ships);
#   - crtbegin/crtend objects: compiled here from bionic libc/arch-common/bionic;
#   - C++: the NDK's own libc++ (libc++_shared.so, headers), libunwind.a and compiler-rt builtins
#     as checked into AOSP prebuilts/clang/host/linux-x86 clang-r584948b (Apache-2.0 WITH
#     LLVM-exception, "built by NDK r29");
#   - libc.so/libm.so/libdl.so/liblog.so to link against: Digitalis' guest libraries.
# Source it with G set to the bridge work directory (target/bridge). Defines CC_NDK and
# CXX_NDK. Nothing is installed outside $G/ndk and $G/dl.
G=${G:?set G to the bridge work directory (target/bridge)}
NDK=$G/ndk
D=$G/dl/aosp-ndk
BIONIC=06356e41c5ed7b12220b24c05ba4fdb873b126a7       # platform/bionic
CLANG=29182889399818f97baa65ea238c80e8117981eb        # platform/prebuilts/clang/host/linux-x86
CLANG_DIR=clang-r584948b
API=37
GUEST_LIBS=$G/guest_system/system/lib64/arm64   # unpacked by ../build.sh
GS=https://android.googlesource.com/platform
NDK_CURL="curl -fsSL --retry 6 --retry-delay 3 --retry-all-errors"

ndk_tree() { # project commit path content-sha256 : extract a directory archive, verify its contents
  d=$D/$(echo "$3" | tr / _)
  if [ ! -d "$d" ]; then  # extract beside it and rename, so an interrupted fetch is never used
    mkdir -p "$d.tmp"
    $NDK_CURL "$GS/$1/+archive/$2/$3.tar.gz" -o "$d.tar.gz" && tar -xzf "$d.tar.gz" -C "$d.tmp" || return 1
    mv "$d.tmp" "$d"
  fi
  # gitiles archives are not byte-stable, so pin the extracted contents instead
  h=$(cd "$d" && find . -type f | LC_ALL=C sort | xargs sha256sum | sha256sum | cut -d' ' -f1)
  [ "$h" = "$4" ] || { echo "ndk_sysroot: content hash mismatch for $3: $h" >&2; return 1; }
}
ndk_file() { # project commit path sha256
  f=$D/$(echo "$3" | tr / _)
  if [ ! -f "$f" ]; then  # gitiles throttles bursts: retry, and only keep a file that verifies
    mkdir -p "$D"
    $NDK_CURL "$GS/$1/+/$2/$3?format=TEXT" -o "$f.b64" && base64 -d "$f.b64" > "$f.tmp" || return 1
    echo "$4  $f.tmp" | sha256sum -c --quiet || return 1
    mv "$f.tmp" "$f"
  fi
  echo "$4  $f" | sha256sum -c --quiet || return 1
}

[ -f "$GUEST_LIBS/libc.so" ] || { echo "ndk_sysroot: run build.sh first (guest_system missing)" >&2; return 1 2>/dev/null || exit 1; }
if [ ! -f "$NDK/.done" ]; then
  mkdir -p "$D"
  ndk_tree bionic $BIONIC libc/include b81751f2be226dd92e8fdcf6f5ff18275130bc06912a2337753f5022b8d8fafc &&
  ndk_tree bionic $BIONIC libc/kernel/uapi 3e9d406c43f10124b3410d7d4d983b2712acba6096d706b00d05f42e601125ca &&
  ndk_tree bionic $BIONIC libc/kernel/android/uapi 5da921c92b03408e48e598f3d229c59b79cd402c0f7b9f1a2a039148bc40ee6a &&
  ndk_tree bionic $BIONIC libc/arch-common/bionic 9a448d76beb01ba18ba42de8f3ef683b596600017e0644c00da385dbc79f578f &&
  ndk_tree bionic $BIONIC libc/private 5208854d1badee2d708a2b555a8687975d5c1247cb77b27546855895d5373256 &&
  ndk_file bionic $BIONIC libc/bionic/libc_init_common.h 94200be423da928a44cb59ea1cce71eddca3b43421565bf24f67a41e7bf6f543 &&
  ndk_tree prebuilts/clang/host/linux-x86 $CLANG $CLANG_DIR/include/c++/v1 23b1a0145cb37cdc4f39c46eb0be3264732dc51adbae2030d347027e95ddaf4c &&
  ndk_file prebuilts/clang/host/linux-x86 $CLANG $CLANG_DIR/android_libc++/ndk/aarch64/include/c++/v1/__config_site 155023bfbc86f9f021ea5705822e52f13d6fca5d80ff1cce12ae279287b694c6 &&
  ndk_file prebuilts/clang/host/linux-x86 $CLANG $CLANG_DIR/android_libc++/ndk/aarch64/lib/libc++_shared.so 60382b9a9dd56064a27a5dc0fd12326f6e834e1bfae5df606ebc90fbe8455459 &&
  ndk_file prebuilts/clang/host/linux-x86 $CLANG $CLANG_DIR/runtimes_ndk_cxx/aarch64/libunwind.a b24d66e5a6871fc843ced3176c8e7305684ef80e56c496b2ddd92a182abcb86f &&
  ndk_file prebuilts/clang/host/linux-x86 $CLANG $CLANG_DIR/runtimes_ndk_cxx/libclang_rt.builtins-aarch64-android.a 1184a30e94d6aaa4c122e7eaf363861a61cf7a013f86e1b093b66027bbb9f2e5 &&
  ndk_file prebuilts/clang/host/linux-x86 $CLANG $CLANG_DIR/NOTICE f96f763beb66a7ba7a667647fc64c0226ace875e590c831fdd9579ec1c1d91e1 || { echo "ndk_sysroot: fetch failed" >&2; return 1 2>/dev/null || exit 1; }

  T=aarch64-linux-android
  INC=$NDK/sysroot/usr/include; LIB=$NDK/sysroot/usr/lib/$T
  mkdir -p "$INC/$T" "$LIB/$API" "$NDK/resource/lib/linux" "$NDK/obj"
  cp -r "$D/libc_include/." "$INC/"
  for d in linux asm-generic drm mtd rdma scsi sound video xen misc; do
    [ -d "$D/libc_kernel_uapi/$d" ] && cp -r "$D/libc_kernel_uapi/$d" "$INC/"; done
  mkdir -p "$INC/$T/asm"; cp -r "$D/libc_kernel_uapi/asm-arm64/asm/." "$INC/$T/asm/"
  cp -r "$D/libc_kernel_android_uapi/." "$INC/"
  mkdir -p "$INC/c++/v1"; cp -r "$D/${CLANG_DIR}_include_c++_v1/." "$INC/c++/v1/"
  # the generic tree has a dangling per-target symlink here
  cp --remove-destination "$D/${CLANG_DIR}_android_libc++_ndk_aarch64_include_c++_v1___config_site" "$INC/c++/v1/__config_site"

  # C runtime objects, as bionic's Android.bp builds them (crtbegin + crtbrand, crtend).
  CRT=$D/libc_arch-common_bionic
  CRTCC="clang --target=$T$API -O2 -fPIC -fno-stack-protector -DPLATFORM_SDK_VERSION=$API -D__ANDROID_API__=$API -isystem $INC -isystem $INC/$T -I$NDK/crtinc -I$NDK/crtinc/libc/arch-common/bionic -Wno-everything"
  # crtbegin.c includes "../../bionic/libc_init_common.h" and <private/...>: give it bionic's layout
  mkdir -p "$NDK/crtinc/libc/arch-common" "$NDK/crtinc/libc/bionic"
  mkdir -p "$NDK/crtinc/libc/arch-common/bionic" "$NDK/crtinc/private"
  cp -r "$CRT/." "$NDK/crtinc/libc/arch-common/bionic/"; cp -r "$D/libc_private/." "$NDK/crtinc/private/"
  cp "$D/libc_bionic_libc_init_common.h" "$NDK/crtinc/libc/bionic/libc_init_common.h"
  CRT=$NDK/crtinc/libc/arch-common/bionic
  for s in crtbegin.c crtbegin_so.c crtbrand.S crtend.S crtend_so.S; do
    $CRTCC -c "$CRT/$s" -o "$NDK/obj/$s.o" || { echo "ndk_sysroot: crt build failed" >&2; return 1 2>/dev/null || exit 1; }; done
  ld.lld -r "$NDK/obj/crtbegin.c.o" "$NDK/obj/crtbrand.S.o" -o "$LIB/$API/crtbegin_dynamic.o"
  ld.lld -r "$NDK/obj/crtbegin_so.c.o" "$NDK/obj/crtbrand.S.o" -o "$LIB/$API/crtbegin_so.o"
  cp "$NDK/obj/crtend.S.o" "$LIB/$API/crtend_android.o"; cp "$NDK/obj/crtend_so.S.o" "$LIB/$API/crtend_so.o"

  for l in libc libm libdl liblog; do cp "$GUEST_LIBS/$l.so" "$LIB/$API/$l.so"; done
  cp "$D/${CLANG_DIR}_android_libc++_ndk_aarch64_lib_libc++_shared.so" "$LIB/libc++_shared.so"
  echo 'INPUT(-lc++_shared)' > "$LIB/libc++.so"   # as in the NDK: -lc++ means libc++_shared.so
  cp "$D/${CLANG_DIR}_runtimes_ndk_cxx_aarch64_libunwind.a" "$LIB/libunwind.a"
  # Resource dir: the host clang's own headers plus the Android compiler-rt builtins it lacks.
  ln -sfn "$(clang -print-resource-dir)/include" "$NDK/resource/include"
  cp "$D/${CLANG_DIR}_runtimes_ndk_cxx_libclang_rt.builtins-aarch64-android.a" "$NDK/resource/lib/linux/libclang_rt.builtins-aarch64-android.a"
  cp "$D/${CLANG_DIR}_NOTICE" "$NDK/NOTICE.clang-prebuilts"
  touch "$NDK/.done"
fi
NDK_FLAGS="--target=aarch64-linux-android$API --sysroot=$NDK/sysroot -resource-dir=$NDK/resource -fuse-ld=lld"
CC_NDK="clang $NDK_FLAGS"
CXX_NDK="clang++ $NDK_FLAGS"
NDK_LIBCXX_SHARED=$NDK/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so
