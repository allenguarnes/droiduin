#!/bin/sh
# Smoke test of the release packages (packaging/container.sh's target/pkg/out), each in a
# clean container (podman, else docker): installs it, has a user run `droiduin doctor`,
# install a small F-Droid app and run it under a headless cage until its first frame is on
# screen (twice: the second run maps the AOT cache the first one left), then uninstalls the
# package and checks that the user's apps and data stay. The containers are privileged: the
# app sandbox can't be set up in a default one (it can't hide /sys there). Not part of the gate: it downloads
# distribution packages and takes minutes. Results and logs: target/pkg-smoke/<case>/.
#   packaging/smoke.sh [ubuntu|debian|arch|tarball|upgrade]...   (default: all)
# ubuntu, debian, arch: the .deb (Ubuntu 24.04, Debian 13) and the Arch package; tarball: the
# tarball in /usr/local on Debian 13; upgrade: the .deb over an older one (a repacked copy
# with an older version and framework), on Ubuntu 24.04, apps and data kept across.
set -eu
cd "$(dirname "$0")/.."
engine=$(command -v podman || command -v docker) || { echo "smoke.sh: needs podman or docker" >&2; exit 1; }
out=$PWD/target/pkg/out
work=$PWD/target/pkg-smoke
[ -f "$out/SHA256SUMS" ] || { echo "smoke.sh: no packages in $out (packaging/container.sh)" >&2; exit 1; }
(cd "$out" && sha256sum -c --quiet SHA256SUMS)
mkdir -p "$work/apk"

# A small app from F-Droid's official repository (its latest suggested version).
pkg=com.darkempire78.opencalculator
apk=$work/apk/app.apk
if [ ! -f "$apk" ]; then
    vc=$(curl -sSfL --retry 3 "https://f-droid.org/api/v1/packages/$pkg" |
        sed -n 's/.*"suggestedVersionCode":\([0-9]*\).*/\1/p')
    curl -sSfL --retry 3 -o "$apk.part" "https://f-droid.org/repo/${pkg}_$vc.apk"
    mv "$apk.part" "$apk"
fi

cases=${*:-ubuntu debian arch tarball upgrade}
failed=
for c in $cases; do
    case $c in
        ubuntu | upgrade) image=docker.io/library/ubuntu:24.04 ;;
        debian | tarball) image=docker.io/library/debian:13 ;;
        arch) image=docker.io/library/archlinux:latest ;;
        *) echo "smoke.sh: unknown case $c" >&2; exit 2 ;;
    esac
    rm -rf "${work:?}/$c" && mkdir -p "$work/$c"
    # Distribution packages stay between runs (one cache per image).
    dist=$(echo "$image" | tr -c 'a-z0-9\n' _)
    mkdir -p "$work/cache/$dist"
    case $image in
        *archlinux*) cache_at=/var/cache/pacman/pkg ;;
        *) cache_at=/var/cache/apt/archives ;;
    esac
    echo "== $c ($image)"
    sec_opt=
    case $(basename "$engine") in
        podman) sec_opt="--security-opt unmask=ALL" ;;
    esac
    # shellcheck disable=SC2086
    if "$engine" run --rm --network host --privileged $sec_opt -e PKG="$pkg" \
        -v "$out:/pkgs:ro" -v "$work/apk:/apks:ro" -v "$PWD/packaging:/smoke:ro" \
        -v "$work/$c:/results" -v "$work/cache/$dist:$cache_at" "$image" sh /smoke/smoke-container.sh "$c" \
        > "$work/$c/container.log" 2>&1; then
        echo "PASS: $c"
    else
        echo "FAIL: $c (log $work/$c/container.log)"
        tail -n 15 "$work/$c/container.log"
        failed="$failed $c"
    fi
    grep '^RESULT' "$work/$c/container.log" || true
done
[ -z "$failed" ] || { echo "smoke.sh: failed:$failed" >&2; exit 1; }
echo "smoke.sh: all passed"
