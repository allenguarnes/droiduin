#!/bin/sh
# Fails when an ELF file under <dir> needs a newer glibc than the baseline (Ubuntu 24.04's
# 2.39), or a newer libstdc++ than its GCC 14 (GLIBCXX_3.4.33, CXXABI_1.3.15).
#   packaging/check-glibc.sh <dir>
set -eu
max() { sort -t. -k1,1n -k2,2n -k3,3n | tail -1; }
over=0
for f in $(find "$1" -type f); do
    [ "$(head -c 4 "$f" | od -An -c | tr -d ' ')" = '177ELF' ] || continue
    syms=$(objdump -T "$f" 2>/dev/null) || continue
    for spec in GLIBC_:2.39 GLIBCXX_:3.4.33 CXXABI_:1.3.15; do
        tag=${spec%%:*} limit=${spec#*:}
        top=$(echo "$syms" | grep -o "${tag}[0-9][0-9.]*" | sed "s/^$tag//" | max)
        [ -n "$top" ] || continue
        if [ "$(printf '%s\n%s\n' "$top" "$limit" | max)" != "$limit" ]; then
            echo "check-glibc: $f needs $tag$top (baseline $tag$limit)" >&2
            over=1
        fi
    done
done
[ "$over" = 0 ] || exit 1
echo "check-glibc: every binary runs on glibc 2.39"
