#!/bin/sh
# Makes the arm64 bridge Component from a finished build (build.sh): the directory Droiduin
# uses as components/arm64-bridge/<version>/ and its archive for publishing.
#   sh bridge/package.sh        -> $W/component/<version>/ and
#                                  $W/component/droiduin-arm64-bridge-<version>-x86_64.tar.zst (+ .sha256)
# Contents:
#   lib/      the host runtime (x86_64, glibc): libberberis_arm64.so, its proxy libraries (libc,
#             libm, and the NDK libraries Droiduin's NDK shim serves, libvulkan among them, with
#             their forwarding library libdroiduin_ndk_forward.so), and Droiduin's entry library
#             libdroiduin_arm64_bridge.so, without debug info
#   system/   the guest's arm64 bionic system, shown at /system in a bridged app's sandbox
#             (bin/arm64, lib64/arm64, etc/ld.config.arm64.txt): Digitalis' prebuilts for the
#             pinned commit, less the 7 libraries its CI takes from an Android image
#   LICENSE, NOTICE, MANIFEST.txt, SOURCES.json    licenses and where every part comes from
#   SHA256SUMS    every other file's SHA-256 (sha256sum's format), which the Hub checks when
#                 it installs the archive (Components: Install from file) and on "Check files"
# The archive is made with sorted names and fixed times and owners, so equal contents give an
# equal archive; the host libraries themselves are not bit-reproducible across compilers.
set -eu
B=$(cd "$(dirname "$0")" && pwd)
W=${DROIDUIN_BRIDGE_DIR:-$(dirname "$B")/target/bridge}
# Bump with every change to what the component contains (build.sh's pins, patches/, glibc_host/).
VERSION=0.4.4+digitalis.5d66dd11
OUT=$W/out; GSYS=$W/guest_system
[ -f "$OUT/lib/libdroiduin_arm64_bridge.so" ] && [ -f "$GSYS/.done" ] || { echo "package: run bridge/build.sh first" >&2; exit 1; }
C=$W/component; D=$C/$VERSION
rm -rf "$D"; mkdir -p "$D/lib"
for l in libberberis_arm64 libdroiduin_arm64_bridge libdroiduin_ndk_forward $(cd "$OUT/lib" && ls libberberis_proxy_*.so | sed 's/\.so$//'); do
  llvm-strip --strip-debug -o "$D/lib/$l.so" "$OUT/lib/$l.so"; done
# A library asking for an executable stack is refused by dlopen in glibc 2.41 and later.
for f in "$D"/lib/*.so; do
  if llvm-readelf -lW "$f" | grep -q 'GNU_STACK.*RWE'; then echo "package: $f asks for an executable stack" >&2; exit 1; fi
done
cp -r "$GSYS/system" "$D/system"
cp "$GSYS/LICENSE" "$GSYS/MANIFEST.txt" "$GSYS/SOURCES.json" "$D/"
cat > "$D/NOTICE" <<'NOTICE'
Droiduin arm64 bridge

lib/: built by Droiduin (bridge/build.sh) from
- Berberis, Android's binary translator, as maintained by the Digitalis project
  (DigitalisX64/platform_frameworks_libs_binary_translation), and AOSP's
  native_bridge_support, libbase and liblog. Copyright The Android Open Source Project and
  the Digitalis authors. Apache License 2.0 (LICENSE).
- Droiduin's glibc host layer. Copyright The Droiduin Authors. Apache License 2.0.
- libc++ and libc++abi (LLVM Project), linked statically. Apache License 2.0 with LLVM
  Exceptions.
- {fmt}. Copyright Victor Zverovich and {fmt} contributors. MIT License.
- The Vulkan proxy's type descriptions, generated from the Khronos Vulkan registry (vk.xml,
  as AOSP's external/vulkan-headers has it). Copyright The Khronos Group Inc. Apache
  License 2.0 or MIT License.

system/: the guest libraries of the Digitalis project's prebuilts (MANIFEST.txt,
SOURCES.json), built from the Android Open Source Project. Apache License 2.0 and the
licenses of the AOSP projects named in SOURCES.json.
NOTICE
(cd "$D" && find . -type f ! -name SHA256SUMS | LC_ALL=C sort | sed 's|^\./||' | xargs sha256sum > SHA256SUMS)
A=$C/droiduin-arm64-bridge-$VERSION-x86_64.tar.zst
tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner -C "$C" -cf - "$VERSION" | zstd -q -19 -T0 -f -o "$A"
(cd "$C" && sha256sum "$(basename "$A")" > "$(basename "$A").sha256")
echo "component $D"
echo "archive   $A ($(du -h "$A" | cut -f1), sha256 $(cut -d' ' -f1 "$A.sha256"))"
