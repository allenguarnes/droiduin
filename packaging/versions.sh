# Pinned inputs of a release build (sourced by packaging/*.sh). Bump them here only.
# shellcheck shell=sh disable=SC2034
DROIDUIN_VERSION=0.1.0
# The Debian/Arch package release of this version.
PKG_RELEASE=1
RUST_VERSION=1.100.1
# Eclipse Temurin JDK 25 (https://adoptium.net), jlink'd into the bundled runtime.
TEMURIN_RELEASE=jdk-25.0.5.1+2
TEMURIN_URL=https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz
TEMURIN_SHA256=760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0
TEMURIN_SOURCE_URL=https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk-sources_25.0.5.1_2.tar.gz
# Android SDK command-line tools, for sdkmanager "build-tools;36.0.0" (aapt2).
CMDLINE_TOOLS_URL=https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip
CMDLINE_TOOLS_SHA256=0877a1d048fe4a24efe2eff536ca4223f7adeb58648bb81909d33c446918cfa8
BUILD_TOOLS=36.0.0
# Clang/LLVM for ARM translation's component (bridge/): its pinned libc++ needs Clang 21 or
# later, newer than Ubuntu 24.04 has. From apt.llvm.org's llvm-toolchain-noble-<major> (the
# newest <major>.x build there), its signing key pinned by SHA-256.
LLVM_MAJOR=23
LLVM_APT_KEY_URL=https://apt.llvm.org/llvm-snapshot.gpg.key
LLVM_APT_KEY_SHA256=8b2a587ffd672c4687e7581dad4b2f6c1bb2ad6b480cd9771ba2ff48e0b8c75d
