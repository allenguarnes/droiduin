#!/bin/sh
# Record an edit to src/ as patches/NNNN-name.patch. Usage (from target/berberis):
#   tools/mkpatch.sh name "one-line reason" file... -- edit-command
# Copies each file, runs the edit command in src/, writes the diff with a Reason: header.
set -eu
B=$(cd "$(dirname "$0")/.." && pwd); name=$1; reason=$2; shift 2
files=""; while [ "$1" != -- ]; do files="$files $1"; shift; done; shift
n=$(ls "$B/patches" 2>/dev/null | grep -c '\.patch$' || true); n=$(printf %04d $((n + 1)))
for f in $files; do cp "$B/src/$f" "$B/src/$f.orig"; done
(cd "$B/src" && sh -c "$*")
out="$B/patches/$n-$name.patch"; printf 'Reason: %s\n\n' "$reason" > "$out"
for f in $files; do (cd "$B/src" && diff -u --label "a/$f" --label "b/$f" "$f.orig" "$f" >> "$out" || true); rm "$B/src/$f.orig"; done
echo "wrote $out ($(grep -c '^[-+][^-+]' "$out") changed lines)"
