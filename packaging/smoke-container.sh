#!/bin/sh
# packaging/smoke.sh's part inside a clean container (as root): installs the package the
# case names, then runs packaging/smoke-user.sh as an ordinary user; removes it, and purges a
# .deb. /pkgs holds the
# packages, /apks the app, /results this case's results.
#   sh smoke-container.sh ubuntu|debian|arch|tarball|upgrade
set -eu
c=$1
result() { echo "RESULT $c: $*"; }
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
apt_install() {
    apt_retry install -y -q "$@"
}
# A headless compositor and Mesa's software rendering, as a desktop would have its own.
case $c in
    ubuntu | debian | tarball | upgrade)
        # Keep downloaded packages (smoke.sh caches them between runs).
        rm -f /etc/apt/apt.conf.d/docker-clean
        echo 'Binary::apt::APT::Keep-Downloaded-Packages "true";' > /etc/apt/apt.conf.d/keep
        apt_retry update -q
        apt_install --no-install-recommends cage mesa-utils libegl-mesa0 libgl1-mesa-dri \
            ca-certificates procps
        ;;
    arch)
        pacman-key --init > /dev/null 2>&1
        pacman -Syu --noconfirm --needed cage mesa procps-ng > /dev/null
        ;;
esac
useradd -m tester
chmod 0777 /results

as_user() { # as_user <step>: packaging/smoke-user.sh <step> as the test user
    runuser -u tester -- env -i HOME=/home/tester PATH=/usr/local/bin:/usr/bin:/bin \
        LANG=C.UTF-8 PKG="$PKG" sh /smoke/smoke-user.sh "$@"
}
deb=$(ls /pkgs/droiduin_*_amd64.deb)

case $c in
    ubuntu | debian)
        apt_install "$deb"
        result "installed: $(dpkg-query -W -f '${Version} ${Installed-Size}KB' droiduin)"
        # The AppArmor profile parses (a container can't load it into the kernel).
        apt_install --no-install-recommends apparmor > /dev/null
        apparmor_parser -Q -K /etc/apparmor.d/droiduin || { result "FAIL: AppArmor profile"; exit 1; }
        result "AppArmor profile parses"
        as_user first
        as_user again
        apt-get remove -y -q droiduin > /dev/null
        ;;
    arch)
        # The image leaves out docs (NoExtract), which -Qkk would report missing.
        sed -i '/^NoExtract/d' /etc/pacman.conf
        pacman -U --noconfirm /pkgs/droiduin-*-x86_64.pkg.tar.zst > /dev/null
        result "installed: $(pacman -Q droiduin)"
        # Every file as the package lists it (mode, size, checksum).
        pacman -Qkk droiduin > /results/qkk.txt 2>&1 || { cat /results/qkk.txt; exit 1; }
        as_user first
        as_user again
        pacman -R --noconfirm droiduin > /dev/null
        ;;
    tarball)
        # What a distribution without a package needs, by hand: the .deb's dependencies.
        deps=$(dpkg-deb -f "$deb" Depends | sed 's/([^)]*)//g; s/|[^,]*//g; s/,/ /g')
        recs=$(dpkg-deb -f "$deb" Recommends | sed 's/([^)]*)//g; s/|[^,]*//g; s/,/ /g')
        # shellcheck disable=SC2086 # package names
        apt_install --no-install-recommends $deps
        # shellcheck disable=SC2086
        apt_install --no-install-recommends $recs || true
        apt_install zstd
        tar -xf /pkgs/droiduin-*-x86_64-linux.tar.zst -C /usr/local --strip-components 2
        result "installed: $(cat /usr/local/lib/droiduin/packaged) in /usr/local"
        as_user first
        as_user again
        rm -rf /usr/local/lib/droiduin /usr/local/bin/droiduin /usr/local/bin/droiduin-hub \
            /usr/local/share/applications/droiduin-hub.desktop \
            /usr/local/share/icons/hicolor/scalable/apps/droiduin-hub.svg \
            /usr/local/share/mime/packages/droiduin.xml /usr/local/share/doc/droiduin
        ;;
    upgrade)
        # The same package as an older release: a lower version and another framework.jar,
        # which the user's prefix and the app's AOT cache were made for.
        apt_install --no-install-recommends dpkg-dev > /dev/null
        mkdir -p /tmp/old && dpkg-deb -R "$deb" /tmp/old
        sed -i 's/^Version: .*/Version: 0.0.9-1/' /tmp/old/DEBIAN/control
        touch -d '2026-01-01' /tmp/old/usr/lib/droiduin/system/framework/framework.jar
        dpkg-deb --root-owner-group -b /tmp/old /tmp/droiduin_0.0.9-1_amd64.deb > /dev/null
        apt_install /tmp/droiduin_0.0.9-1_amd64.deb
        result "older: $(dpkg-query -W -f '${Version}' droiduin)"
        as_user first
        as_user again
        apt_install "$deb"
        result "upgraded: $(dpkg-query -W -f '${Version}' droiduin)"
        as_user upgraded
        apt-get remove -y -q droiduin > /dev/null
        ;;
esac
# The package is gone; the user's apps and data stay.
[ ! -e /usr/lib/droiduin ] && [ ! -e /usr/local/lib/droiduin ] || { result "FAIL: files left after removal"; exit 1; }
as_user removed
result "removed; ~/.droiduin kept"
# Purge removes the AppArmor profile's compiled cache (stand-ins: a container can't load it).
case $c in
    ubuntu | debian | upgrade)
        mkdir -p /var/cache/apparmor/smoke.0
        touch /var/cache/apparmor/smoke.0/droiduin /var/cache/apparmor/smoke.0/droiduin-webview
        dpkg --purge droiduin > /dev/null
        [ -z "$(ls -A /var/cache/apparmor/smoke.0)" ] || { result "FAIL: AppArmor cache left after purge"; exit 1; }
        result "purged; AppArmor cache removed"
        ;;
esac
