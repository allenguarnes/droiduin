# Downloads with fallback sources (sourced by build.sh; tests/fetch.sh tests it). Each source
# is tried in turn until one gives the pinned content: a file's sha256, or a git commit (its id
# pins its content). The first source is the original, the next ones mirrors.

fetch() { # dest sha256 url...
  d=$1 s=$2; shift 2
  [ -f "$d" ] && echo "$s  $d" | sha256sum -c --status && return
  mkdir -p "$(dirname "$d")"
  for u; do
    if curl -fsSL --retry 2 "$u" -o "$d.tmp" && echo "$s  $d.tmp" | sha256sum -c --status; then
      mv "$d.tmp" "$d"; return
    fi
    echo "fetch: $u: not available or not the pinned file" >&2
  done
  rm -f "$d.tmp"
  echo "fetch: no source has $(basename "$d") with SHA-256 $s" >&2; return 1
}

git_commit() { # bare-repo commit url...: fetches the commit into the repo
  g=$1 c=$2; shift 2
  [ -d "$g" ] || git init -q --bare "$g"
  git -C "$g" cat-file -e "$c^{commit}" 2> /dev/null && return
  for u; do
    git -C "$g" fetch -q --depth 1 "$u" "$c" 2> /dev/null && return
    echo "fetch: $u: no commit $c there" >&2
  done
  echo "fetch: no source has commit $c" >&2; return 1
}
