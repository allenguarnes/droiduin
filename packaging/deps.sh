#!/bin/sh
# Installs what a release build needs into a fresh ubuntu:24.04 container (run as root):
# Ubuntu's build packages, Rust (rustup), Eclipse Temurin JDK 25 and the Android SDK
# build-tools (aapt2), all at the versions packaging/versions.sh pins. Downloads are
# checked against their pinned SHA-256 and kept in $PKG_CACHE (default /var/cache/droiduin-pkg)
# for the next run. Tools go to /opt/droiduin-build; packaging/build.sh finds them there.
#   packaging/deps.sh
set -eu
here=$(cd "$(dirname "$0")" && pwd)
. "$here/versions.sh"
cache=${PKG_CACHE:-/var/cache/droiduin-pkg}
opt=/opt/droiduin-build
mkdir -p "$cache" "$opt"

export DEBIAN_FRONTEND=noninteractive
apt_opts="-o Acquire::Retries=5 -o Acquire::http::Timeout=30 -o Acquire::ForceIPv4=true"
# A stalled download (seen in rootless containers) ends after 5 minutes and is tried again.
apt_retry() {
    for _ in 1 2 3 4 5; do
        # shellcheck disable=SC2086 # options without spaces
        DEBIAN_FRONTEND=noninteractive timeout 300 apt-get $apt_opts "$@" && return 0
        echo "apt-get $1: trying again" >&2
        dpkg --configure -a > /dev/null 2>&1 || true
    done
    return 1
}
apt_retry update -q
# Compilers and pkg-config, libclang for pipewire's bindgen, the headers of the libraries
# the binaries link (PipeWire, Wayland, xkbcommon, fontconfig/FreeType for Skia and GPUI),
# Python 3 (hyphenation patterns), the packaging tools (dpkg-deb, bsdtar for the Arch
# package's .MTREE, zstd), FFmpeg's headers for the struct layout test, and make and patch
# for ARM translation's build (its Clang comes from apt.llvm.org, below).
apt_retry install -y -q --no-install-recommends \
    build-essential clang libclang-dev make patch pkg-config ca-certificates curl git unzip \
    zstd xz-utils python3 file binutils dpkg-dev libarchive-tools \
    libpipewire-0.3-dev libwayland-dev libxkbcommon-dev libfontconfig-dev libfreetype-dev \
    libegl-dev libgl-dev libgles-dev libvulkan-dev libx11-dev libx11-xcb-dev libxcb1-dev \
    libavcodec-dev libavformat-dev libavutil-dev

fetch() { # fetch <url> <sha256> <file>: into the cache, checked
    if [ ! -f "$cache/$3" ] || ! echo "$2  $cache/$3" | sha256sum -c --status; then
        curl -fsSL --retry 5 --retry-all-errors --connect-timeout 20 --speed-time 30 --speed-limit 1000 -o "$cache/$3.part" "$1"
        echo "$2  $cache/$3.part" | sha256sum -c --quiet
        mv "$cache/$3.part" "$cache/$3"
    fi
}

# Clang and LLVM's tools for ARM translation's component (packaging/build.sh puts
# /usr/lib/llvm-$LLVM_MAJOR/bin first on its PATH): apt.llvm.org's, signed with its key.
if [ ! -x "/usr/lib/llvm-$LLVM_MAJOR/bin/clang" ]; then
    fetch "$LLVM_APT_KEY_URL" "$LLVM_APT_KEY_SHA256" apt.llvm.org.asc
    mkdir -p /etc/apt/keyrings
    cp "$cache/apt.llvm.org.asc" /etc/apt/keyrings/apt.llvm.org.asc
    echo "deb [signed-by=/etc/apt/keyrings/apt.llvm.org.asc] https://apt.llvm.org/noble/ llvm-toolchain-noble-$LLVM_MAJOR main" \
        > /etc/apt/sources.list.d/apt.llvm.org.list
    apt_retry update -q
    apt_retry install -y -q --no-install-recommends "clang-$LLVM_MAJOR" "llvm-$LLVM_MAJOR"
fi

# JDK 25 (javac, jar, jlink, and the runtime the build itself runs).
if [ ! -x "$opt/jdk/bin/javac" ]; then
    fetch "$TEMURIN_URL" "$TEMURIN_SHA256" temurin.tar.gz
    rm -rf "$opt/jdk" && mkdir "$opt/jdk"
    tar -xzf "$cache/temurin.tar.gz" -C "$opt/jdk" --strip-components 1
fi

# aapt2 through the SDK's sdkmanager.
if [ ! -x "$opt/android-sdk/build-tools/$BUILD_TOOLS/aapt2" ]; then
    fetch "$CMDLINE_TOOLS_URL" "$CMDLINE_TOOLS_SHA256" cmdline-tools.zip
    rm -rf "$opt/android-sdk/cmdline-tools"
    mkdir -p "$opt/android-sdk/cmdline-tools"
    unzip -q "$cache/cmdline-tools.zip" -d "$opt/android-sdk/cmdline-tools"
    mv "$opt/android-sdk/cmdline-tools/cmdline-tools" "$opt/android-sdk/cmdline-tools/latest"
    sdkmanager="$opt/android-sdk/cmdline-tools/latest/bin/sdkmanager"
    yes | JAVA_HOME="$opt/jdk" "$sdkmanager" --sdk_root="$opt/android-sdk" --licenses > /dev/null
    JAVA_HOME="$opt/jdk" "$sdkmanager" --sdk_root="$opt/android-sdk" "build-tools;$BUILD_TOOLS" > /dev/null
fi

# Rust, the pinned toolchain only.
if [ ! -x "$opt/cargo/bin/cargo" ]; then
    curl -fsSL --retry 5 --retry-all-errors --connect-timeout 20 --speed-time 30 --speed-limit 1000 -o "$cache/rustup-init" \
        https://static.rust-lang.org/rustup/dist/x86_64-unknown-linux-gnu/rustup-init
    chmod +x "$cache/rustup-init"
    RUSTUP_HOME="$opt/rustup" CARGO_HOME="$opt/cargo" "$cache/rustup-init" -y -q \
        --no-modify-path --profile minimal --default-toolchain "$RUST_VERSION"
fi
echo "deps: JDK $("$opt/jdk/bin/java" -version 2>&1 | head -1), $("$opt/cargo/bin/rustc" --version 2>/dev/null || RUSTUP_HOME="$opt/rustup" "$opt/cargo/bin/rustc" --version)"
