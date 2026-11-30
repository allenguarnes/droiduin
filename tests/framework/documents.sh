#!/bin/sh
# End-to-end document picker test: builds the documents test APK (tests/apks/documents:
# picker intents, DocumentsContract and androidx DocumentFile) and runs it headless, sandboxed,
# with a fake HOME under target/ and a fake xdg-desktop-portal FileChooser
# (crates/dbus-lite/examples/fake_file_chooser) on a private D-Bus bus (tests/hub/bus.conf:
# no service activation) that DROIDUIN_PORTAL_BUS names. Each pick comes from the fake's
# answers file; every picked path lies in the fake home, which the sandbox hides. Checks:
# - OPEN_DOCUMENT returns a readable URI with its name, size and type (the portal got the
#   MIME filters); the caller stops under the chooser, as under DocumentsUI, and restarts
#   with its result before onResume (also when cancelled); GET_CONTENT with
#   EXTRA_ALLOW_MULTIPLE returns ClipData, read-only;
# - CREATE_DOCUMENT (suggested name) writes a file that lands on the host;
# - OPEN_DOCUMENT_TREE returns a tree; DocumentFile lists, creates a folder and a file,
#   writes, renames and deletes, with the results on the host; the tree's parent, a host
#   file, a `..` id and a link out of the tree are refused;
# - the kept tree works after a relaunch (bound in again), and after the app releases it,
#   not, and the grant is gone from permissions.toml;
# - the chooser opens (current_folder) in what the app sees as shared storage when it holds
#   no grant, then in its kept tree, and in EXTRA_INITIAL_URI's folder when it holds a grant
#   for it;
# - document ids are `:<host path>`: the tree's display path, computed as UniFile does (what
#   Mihon shows), is the host path, and its name the folder's; a URI with an id of the earlier
#   form (`host:<path>`, with a trailing slash) still works;
# - the app declares a picker of its own for GET_CONTENT and OPEN_DOCUMENT (as Google Drive
#   does): implicit picks still resolve to and open the desktop's chooser, and only a
#   GET_CONTENT for the app's package opens its own;
# - a cancelled picker gives RESULT_CANCELED; a headless run without the fake shows nothing;
# - Full access runs use the same picker.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_VERBOSE=1
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/documents/build.sh > /dev/null
sh tests/build.sh -p droiduin
sh tests/build.sh -p dbus-lite --example fake_file_chooser

t=$PWD/target/framework-tests/documents
apk=$PWD/tests/apks/documents/build/documents.apk
pkg=com.example.documents
rm -rf "$t"
h=$t/home
mkdir -p "$h/Docs" "$h/Saved" "$h/Library"
printf alpha > "$h/Docs/a.txt"
printf beta > "$h/Docs/b.txt"
printf s3cret > "$h/secret.txt"
printf old > "$h/Library/old.txt"
ln -s "$h/secret.txt" "$h/Library/escape"
answers=$t/answers
: > "$answers"
rt=${XDG_RUNTIME_DIR:?}/droiduin-documents-test-$$
mkdir -m 700 "$rt"
bus=$rt/bus

dbus-daemon --config-file=tests/hub/bus.conf --address="unix:path=$bus" --nofork \
    > /dev/null 2>&1 &
daemon=$!
fake=
trap 'kill $daemon $fake 2>/dev/null || true; rm -rf "$rt"' EXIT
for _ in $(seq 50); do [ -S "$bus" ] && break; sleep 0.1; done
target/debug/examples/fake_file_chooser "unix:path=$bus" "$answers" > "$t/portal.log" &
fake=$!
for _ in $(seq 50); do grep -q ready "$t/portal.log" 2>/dev/null && break; sleep 0.1; done

root=$t/prefix
export HOME="$h" XDG_DATA_HOME="$t/xdg-data" DROIDUIN_ROOT="$root"
export DROIDUIN_PORTAL_BUS="unix:path=$bus"
unset XDG_CONFIG_HOME
perms=$root/data/system/permissions.toml
mkdir -p "$root/data/system"

fail=0
# run_app <name> <extra>... -- runs one step, prints its Documents lines
run_app() {
    name=$1
    shift
    log=$(target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        "$apk" --component $pkg.MainActivity --extra "secret=$h/secret.txt" "$@" 2>&1) || {
        echo "FAIL: droiduin run ($name) exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" > "$t/run-$name.log"
    echo "$log" | grep '^D/Documents: ' | sed 's/^D\/Documents: //' || true
}
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}
portal() { tail -n 1 "$t/portal.log"; }
tab=$(printf '\t')

echo "$h/Docs/a.txt" > "$answers"
check "open" "resolves=android
open code=-1 name=a.txt size=5 type=text/plain text=alpha" "$(run_app open --extra step=open)"
shared=$root/data/media/private/$pkg
check "open: portal call" "OpenFile title=Open file multiple=false directory=false \
filters=text/plain,image/png folder=$shared" "$(portal)"
grep -q 'sandboxed in' "$t/run-open.log" || { echo "FAIL: open did not run sandboxed" >&2; fail=1; }
# As under DocumentsUI, a full-screen activity: the caller pauses and stops while the chooser
# is up, then restarts and gets its result before it resumes.
check "open: caller's lifecycle" "start resume pause stop restart start result -1" \
    "$(grep '^D/DocumentsLife: ' "$t/run-open.log" | sed 's/^D\/DocumentsLife: //' | head -n 7 \
        | tr '\n' ' ' | sed 's/ $//')"

echo "$h/Docs/a.txt$tab$h/Docs/b.txt" > "$answers"
check "multiple" "resolves=android
multiple code=-1 data=null clip=2 texts=alpha,beta write=refused" \
    "$(run_app multiple --extra step=multiple)"
check "multiple: read only" alpha "$(cat "$h/Docs/a.txt")"
check "multiple: portal call" "OpenFile title=Open files multiple=true directory=false \
filters=text/plain folder=$shared" "$(portal)"

echo "$h/Saved" > "$answers"
check "create" "resolves=android
create code=-1 name=saved.txt text=written" "$(run_app create --extra step=create)"
check "create: portal call" "SaveFile title=Save file name=saved.txt filters=text/plain \
folder=$shared" "$(portal)"
check "create: on the host" written "$(cat "$h/Saved/saved.txt" 2>&1)"

echo "$h/Library" > "$answers"
got=$(run_app tree --extra step=tree)
tree=$(echo "$got" | sed -n 's/^tree uri=//p')
check "tree" "resolves=android
tree uri=$tree
tree isTree=true persistable=true
tree kept=1
tree root dir=true canWrite=true list=old.txt
tree name=Library path=$h/Library
tree create dir=true file=note.txt len=5 modified=true canWrite=true exists=true
tree rename=true name=renamed.txt delete=true oldExists=false list=sub sub=renamed.txt
tree outside parent=refused secret=refused dotdot=refused link=refused" "$got"
check "tree: portal call" "OpenFile title=Choose folder multiple=false directory=true \
filters= folder=$shared" "$(portal)"
check "tree: on the host" "escape sub
hello" "$(ls "$h/Library" | tr '\n' ' ' | sed 's/ $//'; echo; cat "$h/Library/sub/renamed.txt")"
grep -q "^\"$h/Library\" = \"tree write " "$perms" ||
    { echo "FAIL: the kept tree is not in permissions.toml" >&2; fail=1; }

# Where the chooser opens now: the kept tree, or EXTRA_INITIAL_URI's folder when granted.
id=${tree##*/tree/}
docs=content://com.android.externalstorage.documents/document
echo cancel > "$answers"
run_app initial-kept --extra step=initial --extra "initial=$docs/$(echo "$id" |
    sed 's/Library$/Docs/')" > /dev/null
check "start: the kept tree, not an initial URI without a grant" "folder=$h/Library" \
    "$(portal | sed 's/.* folder=/folder=/')"
echo cancel > "$answers"
run_app initial --extra step=initial --extra "initial=$docs/${id}%2Fsub" > /dev/null
check "start: the initial URI's folder" "folder=$h/Library/sub" \
    "$(portal | sed 's/.* folder=/folder=/')"

# The earlier id form, as an app saved it (Mihon's storage folder): `host:`, trailing slash.
legacy=$(echo "$tree" | sed 's|/tree/%3A|/tree/host%3A|')%2F
check "earlier ids" "legacy name=Library list=sub text=hello" \
    "$(run_app legacy --extra step=legacy --extra "tree=$legacy")"

check "kept after a relaunch" "kept n=1
kept read=true write=true list=sub text=hello
released now=0" "$(run_app kept --extra step=kept --extra release=1)"
grep -q "Library" "$perms" &&
    { echo "FAIL: the released tree is still in permissions.toml" >&2; fail=1; }
check "released" "released n=0 list=refused" \
    "$(run_app released --extra step=released --extra "tree=$tree")"

calls=$(grep -c '^[OS]' "$t/portal.log")
check "own picker for the package" "resolves=com.example.documents
own picker android.intent.action.GET_CONTENT
own code=0 data=null" "$(run_app own --extra step=own)"
check "own picker: no portal call" "$calls" "$(grep -c '^[OS]' "$t/portal.log")"

echo cancel > "$answers"
check "cancel" "resolves=android
cancel code=0 data=null" "$(run_app cancel --extra step=cancel)"
check "cancel: caller's lifecycle" "start resume pause stop restart start result 0" \
    "$(grep '^D/DocumentsLife: ' "$t/run-cancel.log" | sed 's/^D\/DocumentsLife: //' | head -n 7 \
        | tr '\n' ' ' | sed 's/ $//')"

calls=$(grep -c '^[OS]' "$t/portal.log")
check "headless without a portal" "resolves=android
open code=0 data=null" "$(DROIDUIN_PORTAL_BUS= run_app headless --extra step=open)"
check "headless without a portal: no call" "$calls" "$(grep -c '^[OS]' "$t/portal.log")"

# Full access: the same picker, the host paths as they are.
printf '[app."%s"]\nfull_access = "true"\n' "$pkg" > "$perms"
rm -rf "$h/Library/sub"
printf old > "$h/Library/old.txt"
echo "$h/Library" > "$answers"
got=$(run_app full --extra step=tree)
tree=$(echo "$got" | sed -n 's/^tree uri=//p')
check "Full access tree" "resolves=android
tree uri=$tree
tree isTree=true persistable=true
tree kept=1
tree root dir=true canWrite=true list=old.txt
tree name=Library path=$h/Library
tree create dir=true file=note.txt len=5 modified=true canWrite=true exists=true
tree rename=true name=renamed.txt delete=true oldExists=false list=sub sub=renamed.txt
tree outside parent=refused secret=refused dotdot=refused link=refused" "$got"
grep -q 'sandboxed in' "$t/run-full.log" && { echo "FAIL: Full access ran sandboxed" >&2; fail=1; }
check "Full access: kept after a relaunch" "kept n=1
kept read=true write=true list=sub text=hello" "$(run_app full-kept --extra step=kept)"

[ $fail = 0 ] && echo "documents: all checks passed"
exit $fail
