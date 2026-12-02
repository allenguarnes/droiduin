#!/bin/sh
# Builds the release packages on a desktop, in an ubuntu:24.04 container (podman, else
# docker), as the release workflow does: the checkout's tracked files are copied to
# target/pkg-src (its target/ is kept between runs), packaging/deps.sh and
# packaging/build.sh run there, and the packages land in target/pkg/out.
# Downloads and the build tools stay in target/pkg-cache for the next run.
#   packaging/container.sh [--jobs N]
set -eu
cd "$(dirname "$0")/.."
jobs=$(( $(nproc) / 2 ))
case ${1:-} in
    --jobs) jobs=$2 ;;
    '') ;;
    *) echo "usage: packaging/container.sh [--jobs N]" >&2; exit 2 ;;
esac
engine=$(command -v podman || command -v docker) || {
    echo "packaging/container.sh: needs podman or docker" >&2
    exit 1
}
root=$PWD
src=$root/target/pkg-src
cache=$root/target/pkg-cache
mkdir -p "$src" "$cache/dl" "$cache/opt" "$cache/apt"
# The tracked and new (not ignored) files as they are in the working tree.
git ls-files -z -co --exclude-standard | rsync -a --delete-missing-args --from0 --files-from=- ./ "$src/"
git ls-files -z --deleted | (cd "$src" && xargs -0r rm -f)

"$engine" run --rm --network host --cpus "$jobs" \
    -e CARGO_BUILD_JOBS="$jobs" -e JOBS="$jobs" -e RUSTC_WRAPPER= -e CARGO_HTTP_MULTIPLEXING=false \
    -v "$src:/src" -v "$cache/dl:/var/cache/droiduin-pkg" -v "$cache/opt:/opt/droiduin-build" \
    -v "$cache/apt:/var/cache/apt/archives" \
    -w /src docker.io/library/ubuntu:24.04 \
    sh -c 'rm -f /etc/apt/apt.conf.d/docker-clean && sh packaging/deps.sh && sh packaging/build.sh'
rm -rf target/pkg/out
mkdir -p target/pkg
cp -R "$src/target/pkg/out" target/pkg/out
ls -l target/pkg/out
