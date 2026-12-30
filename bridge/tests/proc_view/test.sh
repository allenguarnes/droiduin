#!/bin/sh
# Builds and runs the guest /proc view's host test; needs only a C++20 compiler.
#   sh bridge/tests/proc_view/test.sh     CXX=g++ to choose it, SANITIZE=1 for ASan and UBSan
set -eu
T=$(cd "$(dirname "$0")" && pwd)
S=$T/../../glibc_host/kernel_api
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
mkdir -p "$W/berberis/kernel_api"
cp "$S/guest_proc_view.h" "$W/berberis/kernel_api/"
"${CXX:-clang++}" -std=c++20 -g -O1 -Wall -Wextra -Werror ${SANITIZE:+-fsanitize=address,undefined} \
  -I"$W" "$S/guest_proc_view.cc" "$T/guest_proc_view_test.cc" -o "$W/test"
"$W/test"
