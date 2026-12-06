#!/bin/sh
# Builds a Droiduin release in an ubuntu:24.04 container (glibc 2.39, the oldest supported
# base) after packaging/deps.sh: the Rust binaries, the Hub, the framework, its resources and
# fonts, and a jlink'd Java runtime, staged once under /usr/lib/droiduin and packaged as
#   target/pkg/out/droiduin_<v>_amd64.deb                 Ubuntu 24.04+, Debian 13+
#   target/pkg/out/droiduin-<v>-<r>-x86_64.pkg.tar.zst    Arch Linux
#   target/pkg/out/droiduin-<v>-x86_64-linux.tar.zst      other distributions (manual install)
# with ARM translation's component archive, which the Hub downloads from the release:
#   target/pkg/out/droiduin-arm64-bridge-<bridge version, `+` as `_`>-x86_64.tar.zst (+ .sha256)
# and target/pkg/out/SHA256SUMS of them all.
# Run from a checkout: packaging/container.sh runs it in podman or docker on a desktop; the
# release workflow (.github/workflows/release.yml) runs it in its ubuntu:24.04 job.
#   packaging/build.sh
set -eu
cd "$(dirname "$0")/.."
. packaging/versions.sh

opt=/opt/droiduin-build
export JAVA_HOME=${JAVA_HOME:-$opt/jdk}
export ANDROID_HOME=${ANDROID_HOME:-$opt/android-sdk}
export RUSTUP_HOME=${RUSTUP_HOME:-$opt/rustup} CARGO_HOME=${CARGO_HOME:-$opt/cargo}
export PATH="$JAVA_HOME/bin:$CARGO_HOME/bin:$PATH"
die() { echo "packaging/build.sh: $*" >&2; exit 1; }
[ -x "$JAVA_HOME/bin/jlink" ] || die "no JDK at $JAVA_HOME: run packaging/deps.sh first"
[ "$(cargo metadata --no-deps --format-version 1 | sed -n 's/.*"name":"droiduin","version":"\([^"]*\)".*/\1/p')" = "$DROIDUIN_VERSION" ] ||
    die "crates/droiduin's version is not $DROIDUIN_VERSION (packaging/versions.sh)"

out=target/pkg
stage=$out/stage
lib=$stage/usr/lib/droiduin
rm -rf "$stage" "$out/out"
mkdir -p "$lib/bin" "$lib/system" "$out/out"

# 0. ARM translation's component (bridge/build.sh and package.sh, with deps.sh's Clang; its
# pinned sources are downloaded into target/bridge). The release file's name has `_` for the
# version's `+` (GitHub renames release files with special characters). The Hub carries its
# SHA-256, size and name (DROIDUIN_ARM_COMPONENT): its Download fetches it from this release
# and checks it.
llvm=/usr/lib/llvm-$LLVM_MAJOR/bin
[ -x "$llvm/clang" ] || die "no Clang $LLVM_MAJOR at $llvm: run packaging/deps.sh first"
PATH="$llvm:$PATH" JOBS=${JOBS:-$(nproc)} sh bridge/build.sh
PATH="$llvm:$PATH" sh bridge/package.sh
bridge_version=$(sed -n 's/^VERSION=//p' bridge/package.sh)
arm=target/bridge/component/droiduin-arm64-bridge-$bridge_version-x86_64.tar.zst
arm_file=$(basename "$arm" | tr + _)
arm_component="$(cut -d' ' -f1 "$arm.sha256") $(stat -c %s "$arm") $arm_file"

# 1. Binaries. One build per checkout at a time is install.sh's rule too.
export DROIDUIN_BUILD_LOCK=1
cargo build --locked --release -p droiduin -p webview -p speech -p system
DROIDUIN_ARM_COMPONENT=$arm_component cargo build --locked --profile hub -p hub
for b in droiduin droiduin-webview droiduin-speech droiduin-system; do
    install -m 0755 "target/release/$b" "$lib/bin/$b"
done
install -m 0755 target/hub/droiduin-hub "$lib/bin/droiduin-hub"
# Symbols stay (panic backtraces name functions); only debug info goes.
strip --strip-debug "$lib"/bin/*

# 2. Framework, system resources, fonts (they download AOSP sources into target/).
sh framework/build.sh
AAPT2="$ANDROID_HOME/build-tools/$BUILD_TOOLS/aapt2" sh framework/res/build.sh
sh framework/fonts/build.sh
[ -f target/framework/fonts/hyphen-data/hyph-en-us.hyb ] ||
    die "fonts: no hyphenation patterns (python3 missing?)"
cp -R target/framework "$lib/system/framework"
# Build leftovers: only what `droiduin setup` installs from target/framework ships.
( cd "$lib/system/framework" && find . -mindepth 1 -maxdepth 1 \
    ! -name '*.jar' ! -name framework-res.apk ! -name aot-base.classlist \
    ! -name fonts ! -name priv-app -exec rm -rf {} + )
# ARM translation's build scripts and sources (`droiduin component build arm64-bridge`).
cp -R bridge "$lib/system/bridge"

# 3. The Java runtime: the modules the framework and apps use (packaging/jre-modules), without
# AWT's X11 toolkit, splash screen and sound libraries (apps never load them; they would pull
# in X11 and ALSA), and uncompressed (the classes load faster; the packages compress them).
modules=$(grep -v '^#' packaging/jre-modules | tr -s ' \n' ',' | sed 's/^,//; s/,$//')
needed=$(jdeps --multi-release 25 --ignore-missing-deps --print-module-deps -q \
    "$lib"/system/framework/*.jar "$lib"/system/framework/priv-app/*.jar)
for m in $(echo "$needed" | tr ',' ' '); do
    echo ",$modules," | grep -q ",$m," || die "the framework needs module $m: add it to packaging/jre-modules"
done
jlink --add-modules "$modules" --strip-debug --no-header-files --no-man-pages \
    --exclude-files='**/libawt_xawt.so,**/libsplashscreen.so,**/libjsound.so,**/libjawt.so' \
    --output "$lib/jre"
cp "$JAVA_HOME/NOTICE" "$lib/jre/NOTICE" 2>/dev/null || true
cat > "$lib/jre/SOURCE" <<EOF
This Java runtime is a jlink image of Eclipse Temurin $TEMURIN_RELEASE (https://adoptium.net),
licensed under the GNU General Public License, version 2, with the Classpath Exception
(legal/java.base/LICENSE). Its source code:
$TEMURIN_SOURCE_URL
EOF

# 4. The rest of the system files, the binaries' glibc check, and the packages.
sh packaging/stage.sh "$stage"
sh packaging/check-glibc.sh "$lib"
sh packaging/package.sh "$stage" "$out/out"
cp "$arm" "$out/out/$arm_file"
( cd "$out/out" && sha256sum -- "$arm_file" > "$arm_file.sha256" )
( cd "$out/out" && sha256sum -- * > SHA256SUMS && cat SHA256SUMS )
du -sh "$lib/jre" "$lib" "$out"/out/*
