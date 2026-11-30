#!/bin/sh
# arm64 guest sysroot for the static instruction tests: musl (MIT), linux uapi headers and
# libc++/libunwind/compiler-rt (Apache-2.0 WITH LLVM-exception) from Alpine v3.22 aarch64
# packages, unpacked under $W/insn/sysroot only. Defines CC_A64/CXX_A64 for static builds.
# Source it with W set to the bridge work directory (target/bridge).
SYSROOT=${W:?}/insn/sysroot
D=$W/dl/alpine
if [ ! -f "$SYSROOT/.done" ]; then
  rm -rf "$SYSROOT"; mkdir -p "$SYSROOT" "$D"
  while read -r pkg sha; do
    f=$D/$pkg.apk
    [ -f "$f" ] || curl -fsSL "https://dl-cdn.alpinelinux.org/alpine/v3.22/main/aarch64/$pkg.apk" -o "$f"
    echo "$sha  $f" | sha256sum -c --quiet || exit 1
    tar -xzf "$f" -C "$SYSROOT" --exclude='.*' 2>/dev/null
  done <<EOF
musl-dev-1.2.5-r13 9d100736f645f15c01da723c9bafd8a843ae847ef4334aa4c0f53405dcfa4dff
libc++-static-20.1.8-r0 94a120bddd1b8e82aaf075f187de0a335bfcbaf21cb4bc659d9f59a4f7c1fdaf
libc++-dev-20.1.8-r0 cc8122215fd85ddc1a700fd0e93359c37763a5375efbe6f5c31b13bddc8602a4
compiler-rt-20.1.8-r0 9dd65d86b36b824202b4d5e6eec3da7b922f74adee585a6824c659669c8a6875
llvm-libunwind-static-20.1.8-r0 db006b241d3b889cb5e83cff0e3280696e0a96315573fc591064a8bfb8660f2d
zlib-static-1.4-r0 7b229b84708116c36942e9df6674d3cf5bef4380f678022e62d58ca8813dd362
zlib-dev-1.4-r0 45fe9891c03d02d8ba155d15ff6da9d92aa2bcef045fbd085ed913c334145086
linux-headers-6.14.2-r0 08bc7264055d4ceca249e21f47875ccd7ae2dc7eaf49e235a83b1059e06d9089
EOF
  touch "$SYSROOT/.done"
fi
RT=$SYSROOT/usr/lib/llvm20/lib/clang/20/lib/aarch64-alpine-linux-musl
A64="--target=aarch64-linux-musl --sysroot=$SYSROOT -static -fuse-ld=lld -nostdlib -rtlib=compiler-rt"
A64_LINK_C="$SYSROOT/usr/lib/crt1.o $SYSROOT/usr/lib/crti.o $RT/clang_rt.crtbegin-aarch64.o"
A64_LINK_END="-L$SYSROOT/usr/lib -Wl,--start-group -lc $RT/libclang_rt.builtins-aarch64.a -Wl,--end-group $RT/clang_rt.crtend-aarch64.o $SYSROOT/usr/lib/crtn.o"
CC_A64="clang $A64"
CXX_A64="clang++ $A64 -nostdinc++ -isystem $SYSROOT/usr/include/c++/v1"
CXX_A64_LIBS="-lc++ -lc++abi -lunwind"
