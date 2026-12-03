#!/bin/sh
# Packages a staged Droiduin (packaging/build.sh, packaging/stage.sh) three ways:
#   droiduin_<v>_amd64.deb (dpkg-deb), droiduin-<v>-<r>-x86_64.pkg.tar.zst (pacman's format,
#   written directly: .PKGINFO, .BUILDINFO, .MTREE) and droiduin-<v>-x86_64-linux.tar.zst
#   (the /usr tree, for /usr/local or anywhere else).
# Dependencies come from packaging/deps: every library the binaries link (ELF NEEDED) must be
# provided by the package itself, by the C library, or by a line there, or packaging fails.
#   packaging/package.sh <stage-dir> <out-dir>
set -eu
cd "$(dirname "$0")/.."
. packaging/versions.sh
stage=$(cd "$1" && pwd)
mkdir -p "$2"
out=$(cd "$2" && pwd)
work=$(dirname "$stage")/formats
rm -rf "$work"
mkdir -p "$work"
die() { echo "package.sh: $*" >&2; exit 1; }
v=$DROIDUIN_VERSION
lib=$stage/usr/lib/droiduin

# --- Dependencies ------------------------------------------------------------------------
# ELF files of the package and the libraries they link.
find "$stage" -type f | while read -r f; do
    if [ "$(head -c 4 "$f" | od -An -c | tr -d ' ')" = '177ELF' ]; then echo "$f"; fi
done > "$work/elf"
provided=$(xargs -r -n 1 basename < "$work/elf" | sort -u)
needed=$(xargs -r objdump -p < "$work/elf" | sed -n 's/^ *NEEDED *//p' | sort -u)
deps_of() { # deps_of <column: 2 deb, 3 arch> <kind: req|opt>
    grep -v '^#' packaging/deps | awk -v c="$1" -v k="$2" 'NF >= 4 && $4 == k { print $c }' |
        sort -u
}
deb_field() { # deb_field <kind>: the Debian field's text (a|b alternatives, pkg>=v minimums)
    deps_of 2 "$1" | sed 's/|/ | /g; s/>=\([^ |]*\)/ (>= \1)/g' | paste -sd, | sed 's/,/, /g'
}
for so in $needed; do
    case $so in
        # The C library: every system has it (the baseline glibc is checked separately).
        libc.so.6 | libm.so.6 | libdl.so.2 | libpthread.so.0 | librt.so.1 | ld-linux-x86-64.so.2) continue ;;
    esac
    echo "$provided" | grep -qx "$so" && continue
    grep -v '^#' packaging/deps | awk -v s="$so" '$1 == s { f = 1 } END { exit !f }' ||
        die "$so is linked but not in packaging/deps"
done
# Each linked library's package, plus the libraries loaded at run time (dlopen) that a
# desktop always needs (EGL, GLES), and the optional ones.
deb_req=$(deb_field req)
deb_rec=$(deb_field opt)
arch_req=$(deps_of 3 req)
# "<package>: <what for>", one per package.
arch_opt=$(grep -v '^#' packaging/deps | awk 'NF >= 5 && $4 == "opt" { p = $3; $1 = $2 = $3 = $4 = ""; sub(/^ +/, ""); print p ": " $0 }' | sort -u -t: -k1,1)

size_kb=$(du -sk "$stage/usr" | cut -f1)
size_b=$(du -sb "$stage/usr" | cut -f1)
desc_short="Run Android apps on Linux as native Wayland apps"
desc_long="Droiduin translates Android apps to Java bytecode when they are installed and
runs them as ordinary desktop programs: their own windows, app menu entries and
taskbar icons, with no Android system or virtual machine in between."

with_marker() { # with_marker <tree> <kind>: a copy of the stage marked as installed by <kind>
    mkdir -p "$1"
    cp -a "$stage/." "$1/"
    printf '%s\n' "$2" > "$1/usr/lib/droiduin/packaged"
}

# --- Debian / Ubuntu ---------------------------------------------------------------------
deb=$work/deb
with_marker "$deb" deb
mkdir -p "$deb/DEBIAN"
# Debian's place for the license summary.
{
    echo "Format: https://www.debian.org/doc/packaging-manuals/copyright-format/1.0/"
    echo "Upstream-Name: Droiduin"
    echo "Source: https://github.com/allenguarnes/droiduin"
    echo
    echo "Files: *"
    echo "Copyright: 2026 The Droiduin Authors"
    echo "License: Apache-2.0"
    echo " See /usr/share/doc/droiduin/LICENSE and NOTICE (Android Open Source Project parts)."
    echo
    echo "Files: usr/lib/droiduin/jre/*"
    echo "Copyright: Oracle and/or its affiliates, and the Eclipse Temurin project"
    echo "License: GPL-2.0-only WITH Classpath-exception-2.0"
    echo " See /usr/lib/droiduin/jre/legal/ and /usr/lib/droiduin/jre/SOURCE (source code)."
    echo
    echo "Files: usr/lib/droiduin/bin/* usr/lib/droiduin/system/*"
    echo "Copyright: the authors named in /usr/share/doc/droiduin/THIRD-PARTY-NOTICES"
    echo "License: various (Apache-2.0, MIT, BSD, OFL, Unicode and others)"
    echo " See /usr/share/doc/droiduin/THIRD-PARTY-NOTICES: the Rust crates in the binaries, Skia"
    echo " and the libraries in its prebuilt binary, fonts, hyphenation patterns, AOSP code and data."
} > "$deb/usr/share/doc/droiduin/copyright"
cat > "$deb/DEBIAN/control" <<EOF
Package: droiduin
Version: $v-$PKG_RELEASE
Architecture: amd64
Maintainer: Droiduin <https://github.com/allenguarnes/droiduin/issues>
Installed-Size: $size_kb
Depends: $deb_req
Recommends: $deb_rec
Section: utils
Priority: optional
Homepage: https://github.com/allenguarnes/droiduin
Description: $desc_short
$(echo "$desc_long" | sed 's/^/ /')
EOF
# The sandbox's user namespaces, where AppArmor restricts them: the profile is loaded at
# install (as dh_apparmor does), unloaded at removal, and its compiled cache (named after the
# file and, by some parser versions, after each profile) deleted at purge. The scripts touch
# nothing else; the users' data (~/.droiduin) is never theirs to touch.
mkdir -p "$deb/etc/apparmor.d"
cp packaging/apparmor-droiduin "$deb/etc/apparmor.d/droiduin"
echo /etc/apparmor.d/droiduin > "$deb/DEBIAN/conffiles"
cat > "$deb/DEBIAN/postinst" <<'EOS'
#!/bin/sh
set -e
if [ "$1" = configure ] && command -v apparmor_parser > /dev/null &&
    [ -d /sys/kernel/security/apparmor ]; then
    apparmor_parser -r -T -W /etc/apparmor.d/droiduin || true
fi
EOS
cat > "$deb/DEBIAN/prerm" <<'EOS'
#!/bin/sh
set -e
if [ "$1" = remove ] && command -v apparmor_parser > /dev/null &&
    [ -d /sys/kernel/security/apparmor ]; then
    apparmor_parser -R /etc/apparmor.d/droiduin 2> /dev/null || true
fi
EOS
cat > "$deb/DEBIAN/postrm" <<'EOS'
#!/bin/sh
set -e
if [ "$1" = purge ]; then
    for p in droiduin droiduin-webview; do
        rm -f /var/cache/apparmor/*/"$p" "/var/cache/apparmor/$p" || true
    done
fi
EOS
chmod 0755 "$deb/DEBIAN/postinst" "$deb/DEBIAN/prerm" "$deb/DEBIAN/postrm"
dpkg-deb --root-owner-group -Zxz --build "$deb" "$out/droiduin_${v}_amd64.deb" > /dev/null

# --- Arch Linux --------------------------------------------------------------------------
arch=$work/arch
with_marker "$arch" arch
mkdir -p "$arch/usr/share/licenses/droiduin"
cp LICENSE NOTICE "$arch/usr/share/doc/droiduin/THIRD-PARTY-NOTICES" "$arch/usr/share/licenses/droiduin/"
now=$(date +%s)
{
    echo "pkgname = droiduin"
    echo "pkgbase = droiduin"
    echo "pkgver = $v-$PKG_RELEASE"
    echo "pkgdesc = $desc_short"
    echo "url = https://github.com/allenguarnes/droiduin"
    echo "builddate = $now"
    echo "packager = Droiduin release build"
    echo "size = $(du -sb "$arch/usr" | cut -f1)"
    echo "arch = x86_64"
    echo "license = Apache-2.0"
    echo "license = GPL-2.0-only WITH Classpath-exception-2.0"
    for d in $arch_req; do echo "depend = $d"; done
    echo "$arch_opt" | while read -r line; do [ -n "$line" ] && echo "optdepend = $line"; done
} > "$arch/.PKGINFO"
{
    echo "format = 2"
    echo "pkgname = droiduin"
    echo "pkgbase = droiduin"
    echo "pkgver = $v-$PKG_RELEASE"
    echo "pkgarch = x86_64"
    echo "builddate = $now"
    echo "packager = Droiduin release build"
    echo "builddir = /build"
    echo "startdir = /build"
    echo "buildenv = !distcc"
    echo "options = !strip"
} > "$arch/.BUILDINFO"
(
    cd "$arch"
    # As makepkg writes it: metadata of every file, for `pacman -Qkk`.
    LANG=C bsdtar -czf .MTREE --format=mtree --uid 0 --gid 0 \
        --options='!all,use-set,type,uid,gid,mode,time,size,sha256,link' \
        .PKGINFO .BUILDINFO usr
    LANG=C bsdtar -cf - --uid 0 --gid 0 --uname root --gname root \
        .MTREE .PKGINFO .BUILDINFO usr | zstd -q -T0 -19 -o "$out/droiduin-$v-$PKG_RELEASE-x86_64.pkg.tar.zst"
)

# --- Tarball -----------------------------------------------------------------------------
tarball=$work/tarball/droiduin-$v
with_marker "$tarball" tarball
cp packaging/tarball-README "$tarball/README"
(
    cd "$work/tarball"
    tar --owner=0 --group=0 --numeric-owner -cf - "droiduin-$v" |
        zstd -q -T0 -19 -o "$out/droiduin-$v-x86_64-linux.tar.zst"
)
echo "package.sh: Depends: $deb_req"
echo "package.sh: Recommends: $deb_rec"
echo "package.sh: Arch depends: $(echo $arch_req)"
echo "package.sh: unpacked size $(( size_b / 1048576 )) MiB"
