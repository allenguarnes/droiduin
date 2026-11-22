#!/bin/sh
# Regenerates the fake CEF minimal distribution the component install tests extract
# (crates/hub/src/components/install.rs): the layout of a real one in a few bytes.
set -eu
cd "$(dirname "$0")"
top=cef_binary_158.1.0+gtest+chromium-158.0.0.1_linux64_minimal
work=$(mktemp -d "$PWD/.regen.XXXXXX")
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/$top/Release" "$work/$top/Resources/locales" "$work/$top/include"
echo "not really libcef" > "$work/$top/Release/libcef.so"
chmod 755 "$work/$top/Release/libcef.so"
echo icu > "$work/$top/Resources/icudtl.dat"
echo pak > "$work/$top/Resources/locales/en-US.pak"
echo '#define CEF_VERSION "158.1.0+gtest+chromium-158.0.0.1"' > "$work/$top/include/cef_version.h"
echo readme > "$work/$top/README.txt"
tar -C "$work" --owner=0 --group=0 --numeric-owner --mtime=@0 --sort=name -cjf "$top.tar.bz2" "$top"
