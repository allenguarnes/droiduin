#!/bin/sh
# Tests tools/fetch.sh's source fallback offline, with file:// sources under target/: an
# unreachable original falls back to the mirror, a wrong file is never kept, and with no good
# source the fetch fails and leaves nothing.   sh bridge/tests/fetch.sh
set -eu
B=$(cd "$(dirname "$0")/.." && pwd)
T=$(dirname "$B")/target/bridge-fetch-test.$$
rm -rf "$T"; mkdir -p "$T"
trap 'rm -rf "$T"' EXIT
. "$B/tools/fetch.sh"
fail() { echo "FAIL: $*" >&2; exit 1; }

echo good > "$T/good"; echo other > "$T/other"
sum=$(sha256sum "$T/good" | cut -d' ' -f1)
fetch "$T/a" "$sum" "file://$T/missing" "file://$T/good" 2> /dev/null || fail "no fallback to the mirror"
cmp -s "$T/a" "$T/good" || fail "fetched the wrong file"
fetch "$T/b" "$sum" "file://$T/other" "file://$T/good" 2> /dev/null || fail "a wrong file stopped the fallback"
cmp -s "$T/b" "$T/good" || fail "kept a file with the wrong SHA-256"
if fetch "$T/c" "$sum" "file://$T/missing" "file://$T/other" 2> /dev/null; then fail "fetch without a good source"; fi
[ ! -e "$T/c" ] && [ ! -e "$T/c.tmp" ] || fail "a failed fetch left a file"
fetch "$T/a" "$sum" "file://$T/missing" || fail "a fetched file was not reused"

git init -q "$T/repo"
git -C "$T/repo" -c user.name=t -c user.email=t@t commit -q --allow-empty -m pinned
git -C "$T/repo" config uploadpack.allowAnySHA1InWant true
c=$(git -C "$T/repo" rev-parse HEAD)
git init -q --bare "$T/empty.git"
git_commit "$T/g.git" "$c" "file://$T/nowhere" "file://$T/empty.git" "file://$T/repo" 2> /dev/null ||
  fail "no fallback to the mirror's commit"
git -C "$T/g.git" cat-file -e "$c^{commit}" || fail "commit not fetched"
if git_commit "$T/h.git" "$c" "file://$T/empty.git" 2> /dev/null; then fail "commit without a source"; fi
echo "fetch fallback ok"
