#!/bin/sh
# AArch64 build check, a gate step: `cargo check` of the workspace, and of its tests, for
# aarch64-unknown-linux-gnu, so the tree stays ARM64-clean while x86_64 is the platform
# Droiduin supports. With --test, also runs droiduin's `ndk::` unit tests under
# qemu-aarch64-static.
#
# C code that build scripts compile for the target, and the test link, use clang with a
# Debian trixie arm64 sysroot (glibc and the host libraries droiduin links), downloaded once
# from a pinned snapshot.debian.org date, hashes checked, into target/aarch64-sysroot.
# Needs rustup's aarch64-unknown-linux-gnu target (skipped without it), clang, curl, ar and
# xz; --test also lld and qemu-aarch64-static.
#
# usage: tests/aarch64.sh [--test]
set -eu
cd "$(dirname "$0")/.."
triple=aarch64-unknown-linux-gnu
if [ ! -d "$(rustc --print sysroot)/lib/rustlib/$triple" ]; then
    echo "skip: Rust target $triple not installed (rustup target add $triple)"
    exit 0
fi
run_tests=
case ${1:-} in
--test) run_tests=1 ;;
'') ;;
*)
    echo "usage: tests/aarch64.sh [--test]" >&2
    exit 2
    ;;
esac

root=$PWD/target/aarch64-sysroot
snapshot=https://snapshot.debian.org/archive/debian/20261101T000000Z
if [ ! -f "$root/.complete" ]; then
    rm -rf "$root"
    mkdir -p "$root/debs"
    while read -r path sha256; do
        deb=$root/debs/${path##*/}
        curl -sSfL --retry 3 -o "$deb" "$snapshot/$path"
        echo "$sha256  $deb" | sha256sum -c --quiet
        ar p "$deb" data.tar.xz | tar -xJ -C "$root"
    done << 'EOF'
pool/main/g/gcc-14/libatomic1_14.2.0-19_arm64.deb 7ccff90234484bf21ae5ecb79d25b6a84b2f4038f65dd139085b2e3a937cd8dc
pool/main/b/brotli/libbrotli1_1.1.0-2+b7_arm64.deb 10270398c4842e71c72b4081fa1761728b3225d6c8dce7c58d5baafe58a5e18f
pool/main/b/bzip2/libbz2-1.0_1.0.8-6_arm64.deb 3537fe4fc577a60c8a9568873cd577db7ebc135eb8bb1825f18caf8972d9d2f2
pool/main/g/glibc/libc6_2.41-12+deb13u4_arm64.deb 8784eda966b189c777a384dac5ce009e8fc9b52d006926c5a013e7fa8aa688cc
pool/main/g/glibc/libc6-dev_2.41-12+deb13u4_arm64.deb 71e373cb5e9da975b02fb4af555929cb1977560e2dd8245de4eb8a7b03677a08
pool/main/libx/libxcrypt/libcrypt-dev_4.4.38-1_arm64.deb eec6d4658495cdb8ce505cad91e0918edb8086677f280f3851c07ccd70543054
pool/main/libx/libxcrypt/libcrypt1_4.4.38-1_arm64.deb b9aaa808aa3812b3de3e54eb5dfb16762c1779db032604abef2354c02fdc29b8
pool/main/libg/libglvnd/libegl1_1.7.0-1+b2_arm64.deb b663ad1777df7ed8e320f897bbf678c2baef67f5458fe4a43195ac9b444c7afb
pool/main/e/expat/libexpat1_2.8.3-1~deb13u1_arm64.deb c3248c4beb721c8290e6e34527ae56b1fc965aa6a14982ca602df4458ef0854e
pool/main/libf/libffi/libffi8_3.4.8-2_arm64.deb d84a783b818f2386627604e64b793eb4ac5bb9ea1ba321a194a1c9c82fe09a01
pool/main/f/fontconfig/libfontconfig1_2.15.0-2.3_arm64.deb 872781cf62926b68c34a4302a3caae334ff8d4d83a2b2477f8fb454460aadc99
pool/main/f/freetype/libfreetype6_2.13.3+dfsg-1+deb13u1_arm64.deb 0c426e83f1af816b9a4df9056fd2238463d1cd07969ee640965da9fb6ecaf107
pool/main/g/gcc-14/libgcc-14-dev_14.2.0-19_arm64.deb 64b8ebc7182a69aa9525df6eab5e7eb849b947e350d821549f8a8a3e9b19e5ba
pool/main/g/gcc-14/libgcc-s1_14.2.0-19_arm64.deb 1108bc87879833d6d9a145f22a4a15cddb34e065b4b5f4b97bee586adbac2851
pool/main/libg/libglvnd/libgl1_1.7.0-1+b2_arm64.deb 7943f99962aa3316515760bf44e66f0c15a3c813ad750b784b43e319fa2e6003
pool/main/libg/libglvnd/libgles2_1.7.0-1+b2_arm64.deb c727fa1746ed3e343d1a2917932363d71e961eacca0443a1e2296587e03c47fb
pool/main/libg/libglvnd/libglvnd0_1.7.0-1+b2_arm64.deb 29ec7b8cf1c9a47055de643eb0a1921854e762b4789a7f3bc3b0dea498fd4da9
pool/main/libg/libglvnd/libglx0_1.7.0-1+b2_arm64.deb 0245aafaac5e68ca9511f23c5bebf010327e63c65790c03dbb80bf14d485956d
pool/main/p/pipewire/libpipewire-0.3-0t64_1.4.2-1_arm64.deb f25ab475f09ab5ec952f13a2d6b7a870dd5eb8c7806664baf8be9bdee3ae995b
pool/main/libp/libpng1.6/libpng16-16t64_1.6.48-1+deb13u5_arm64.deb 11096ad43504ca24e8044bcc89e922d932a2812ff25568613b28d22235190ba5
pool/main/g/gcc-14/libstdc++6_14.2.0-19_arm64.deb 6669b0c52a2e7c6af9adfdabce3ff6e286065cdfbc7b85280862b5f799daebee
pool/main/w/wayland/libwayland-client0_1.23.1-3_arm64.deb 8abdc649e46470548c545f827e16f52e1bc16d05d4a3794e6dedb2d74ce58c9a
pool/main/w/wayland/libwayland-egl1_1.23.1-3_arm64.deb fe01fb2f3c5d5b54784563d9826fa505fab61dc30333d71343352bddd3812b18
pool/main/libx/libx11/libx11-6_1.8.12-1_arm64.deb 646f2d3f2165c8eebceb7f4aaca31e97a818bb11a045964833a9f764b738bac2
pool/main/libx/libxau/libxau6_1.0.11-1_arm64.deb ac1061728670f4626adaa1288953a0e6fb801c9cae72ee1c3231e63e2609d23a
pool/main/libx/libxcb/libxcb1_1.17.0-2+b1_arm64.deb d0178198e80ed4cacdececabe2c112ec88c7a9258cc11a55b8e267ab14a90d82
pool/main/libx/libxdmcp/libxdmcp6_1.1.5-1_arm64.deb e10bbb0802181992ecf091e9425171850eee16068729c109214ba4924f81fb52
pool/main/libx/libxkbcommon/libxkbcommon0_1.7.0-2_arm64.deb 866888d3cfeb32388dd88a2615c4f78ebf8dd7b272821a83494cba260d8fa7d1
pool/main/l/linux/linux-libc-dev_6.12.107-1_all.deb dc68dd53c7356598d005866da0d19d7bd33af2a62971aced624cdf04492902b4
pool/main/z/zlib/zlib1g_1.3.dfsg+really1.3.1-1+b1_arm64.deb 209aa5cf671e97b9eb0410844fa6df4cae2e75b0c72e7802ab6c8ece13e6ddef
EOF
    # Merged /usr (libc.so's linker script and the program interpreter name /lib paths), and
    # the unversioned names of the libraries droiduin links (the -dev packages' symlinks).
    ln -s usr/lib "$root/lib"
    for l in libstdc++.so.6 libfreetype.so.6 libfontconfig.so.1 libEGL.so.1 libGL.so.1 libGLESv2.so.2 \
        libwayland-egl.so.1 libwayland-client.so.0 libxkbcommon.so.0 libpipewire-0.3.so.0; do
        ln -s "$l" "$root/usr/lib/aarch64-linux-gnu/${l%.so.*}.so"
    done
    rm -r "$root/debs"
    touch "$root/.complete"
fi

export CC_aarch64_unknown_linux_gnu="clang --target=aarch64-linux-gnu --sysroot=$root"
export CXX_aarch64_unknown_linux_gnu="clang++ --target=aarch64-linux-gnu --sysroot=$root"
# The target again: bindgen's macro fallback (libspa-sys) leaves it out.
export BINDGEN_EXTRA_CLANG_ARGS_aarch64_unknown_linux_gnu="--target=aarch64-linux-gnu --sysroot=$root"
# The host's .pc files: their headers (PipeWire, fontconfig) are the same on both
# architectures, and their -l flags find the sysroot's libraries.
export PKG_CONFIG_ALLOW_CROSS=1

cargo check -q --workspace --target $triple
cargo check -q --workspace --target $triple --tests
[ -n "$run_tests" ] || exit 0

ulimit -c 0
# The linker (named clang: rustc picks its flags by the name): clang for the sysroot,
# without the host's `-L /usr/lib` that pkg-config hands out (lld would take x86_64
# libraries from it).
cat > "$root/clang" << EOF
#!/bin/sh
pending=
for a do
    shift
    if [ -n "\$pending" ]; then
        pending=
        [ "\$a" = /usr/lib ] || set -- "\$@" -L "\$a"
    elif [ "\$a" = -L ]; then
        pending=1
    else
        set -- "\$@" "\$a"
    fi
done
exec clang --target=aarch64-linux-gnu --sysroot=$root -fuse-ld=lld "\$@"
EOF
chmod +x "$root/clang"
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_LINKER="$root/clang"
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_RUNNER="qemu-aarch64-static -L $root"
cargo test -q -p droiduin --bin droiduin --target $triple -- ndk::
