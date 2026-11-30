#!/bin/sh
# End-to-end private contacts and call logs (droiduin.app.PrivateStores, framework/
# contacts-provider's PrivateStore): an app allowed its contacts and call log ("Allow") uses
# Contacts Storage, the store allowed apps share; one allowed them privately ("Allow
# privately") stores of its own, run in its process over databases in its data dir. Two
# copies of tests/apks/contacts-c, com.example.contacts.c (Allow) and .d (Allow privately), in
# a fresh prefix:
# - lean: both installed, allowed privately by default, they get no Contacts Storage;
# - migration: permissions.toml as Droiduin's version 2 wrote it, where c's contacts and call
#   log "private" meant the shared store, reads as Allow (written back as version 3), which
#   brings Contacts Storage at c's start; d's answers, given after, are a real Allow privately;
# - each writes a contact with a photo in a group of its own, and a call; each sees only its
#   own (other apps can't reach d's stores, nor d the shared ones); d's databases and photo
#   are in d's data dir; `droiduin contacts|call-log` count each app's data in each store;
# - switching d to Allow shows it the shared stores (c's data), and back its own again:
#   nothing moved;
# - `droiduin contacts move` moves exactly d's contact (with its photo, at full size, and its
#   group) to the shared store and back, `droiduin call-log move` the whole call log (calls
#   have no owner), with counts;
# - uninstalling d removes its private stores with its data.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/ContactsProvider.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/ContactsProvider.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/contacts-c/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/private-contacts
rm -rf "$t"
mkdir -p "$t"
export XDG_DATA_HOME="$t/xdg-data"
export DROIDUIN_ROOT="$t/prefix"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own). A short path: socket paths under it must fit in sun_path.
own_rt=""
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt="$PWD/target/pcon-rt"
    export XDG_RUNTIME_DIR="$own_rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
trap '[ -z "$own_rt" ] || rm -rf "$own_rt"' EXIT
d="target/debug/droiduin"
fw=target/framework
c=com.example.contacts.c
dd=com.example.contacts.d
fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}
storages() {
    cut -f1,7 "$DROIDUIN_ROOT/data/system/packages.list" 2> /dev/null | grep '^com.android.providers' || true
}
perms=$DROIDUIN_ROOT/data/system/permissions.toml
# answer <package> allow|private: the user's contacts and call log answers for it (as the hub
# writes them).
answer() {
    sed -i "/^\[app.\"$1\"\]/,/^\[/ { /^contacts = /d; /^call_log = /d }" "$perms"
    sed -i "/^\[app.\"$1\"\]/a contacts = \"$2\"\ncall_log = \"$2\"" "$perms"
}
# app <package> <name> [run options]: runs it headless to its end, its log in $t/<name>.log;
# prints its lines.
app() {
    pkg=$1 name=$2
    shift 2
    timeout 120 $d run --framework $fw -J-Ddroiduin.headless=1 "$pkg" \
        --component com.example.contacts.c.MainActivity "$@" \
        > "$t/$name.log" 2>&1 || {
        echo "FAIL: $name exited nonzero:" >&2
        cat "$t/$name.log" >&2
        exit 1
    }
    grep '^D/ConC: ' "$t/$name.log" | grep -v '^D/ConC: done'
}
# counts <package>: its contacts' and its call log's counts in each store.
counts() {
    $d contacts "$1"
    $d call-log "$1"
}

# Lean: apps allowed their contacts privately (the default for new requests) need no
# Contacts Storage.
$d install --framework $fw tests/apks/contacts-c/build/contacts-d.apk > /dev/null 2>&1
$d install --framework $fw tests/apks/contacts-c/build/contacts-c.apk > /dev/null 2>&1
check "private only: no storage" "" "$(storages)"
# The file as Droiduin's version 2 left it: c allowed its contacts and call log
# "privately", which then meant the shared store.
printf '[default]\nversion = "2"\n[app."%s"]\ndeclared = "contacts call_log"\ncontacts = "private"\ncall_log = "private"\n[app."%s"]\ndeclared = "contacts call_log"\n' \
    $c $dd > "$perms"

check "d writes" "D/ConC: wrote contact=true call=true" "$(app $dd d-write --extra mode=write)"
check "c writes" "D/ConC: wrote contact=true call=true" "$(app $c c-write --extra mode=write)"
# c's start found it allowed, which brought Contacts Storage, and wrote the version.
check "migrated" 'version = "3"
contacts = "allow"
call_log = "allow"
contacts = "private"
call_log = "private"' "$(grep -e '^version' -e '^contacts' -e '^call_log' "$perms")"
check "allowed: storage" "com.android.providers.contacts	droiduin-preinstalled" "$(storages)"
check "c sees its own" "D/ConC: sees contacts=Contact c:256 groups=Group c calls=5550101" \
    "$(app $c c-list)"
check "d sees its own" "D/ConC: sees contacts=Contact d:256 groups=Group d calls=5550102" \
    "$(app $dd d-list)"
own=$DROIDUIN_ROOT/data/data/$dd
check "d's stores in its data dir" "contacts2.db profile.db calllog.db photo no" \
    "$(for f in contacts2.db profile.db calllog.db; do [ -s "$own/droiduin-contacts/$f" ] && printf '%s ' $f; done)$(
        [ -n "$(find "$own/droiduin-contacts/photos" -type f 2> /dev/null)" ] && printf 'photo ')$(
        [ -e "$own/databases/contacts2.db" ] && echo yes || echo no)"
check "counts" "shared 1 1
private 0 0
shared 1
private 0
shared 0 0
private 1 1
shared 1
private 1" "$(counts $c; counts $dd)"

# Switching stores moves nothing: allowed, d sees the shared stores; privately, its own again.
answer $dd allow
check "d allowed: shared" "D/ConC: sees contacts=Contact c:256 groups=Group c calls=5550101" \
    "$(app $dd d-allowed)"
answer $dd private
check "d private again" "D/ConC: sees contacts=Contact d:256 groups=Group d calls=5550102" \
    "$(app $dd d-private)"

# Move d's contacts and call log to the shared stores: c sees them; c's stay.
check "move contacts to shared" \
    "Moved 1 contact with 1 photo and 1 group to the app's shared contacts storage" \
    "$($d contacts move --framework $fw $dd shared 2> "$t/move-shared.err")"
check "move calls to shared" "Moved 1 call to the app's shared call log" \
    "$($d call-log move --framework $fw $dd shared 2> "$t/move-calls-shared.err")"
check "moved counts" "shared 1 1
private 0 0
shared 2
private 0" "$(counts $dd)"
check "c sees d's" \
    "D/ConC: sees contacts=Contact c:256,Contact d:256 groups=Group c,Group d calls=5550101,5550102" \
    "$(app $c c-after-move)"
check "d private: empty" "D/ConC: sees contacts= groups= calls=" "$(app $dd d-empty)"
check "moving mark gone" "" "$(grep '^moving' "$perms" || true)"

# And back to its private stores: exactly d's contact goes, and the whole call log.
check "move contacts to private" \
    "Moved 1 contact with 1 photo and 1 group to the app's private contacts" \
    "$($d contacts move --framework $fw $dd private 2> "$t/move-private.err")"
check "move calls to private" "Moved 2 calls to the app's private call log" \
    "$($d call-log move --framework $fw $dd private 2> "$t/move-calls-private.err")"
check "moved back counts" "shared 0 0
private 1 1
shared 0
private 2
shared 1 1" "$(counts $dd; $d contacts $c | head -1)"
check "c sees its own contact" "D/ConC: sees contacts=Contact c:256 groups=Group c calls=" \
    "$(app $c c-end)"
check "d private: back" \
    "D/ConC: sees contacts=Contact d:256 groups=Group d calls=5550101,5550102" "$(app $dd d-end)"
check "nothing to move" "Nothing to move: $dd has no contacts there" \
    "$($d contacts move --framework $fw $dd private 2>&1)"

# Uninstalled, d's private stores go with its data.
$d uninstall $dd < /dev/null > /dev/null 2>&1
check "d's stores gone" "" "$(ls -d "$own" 2> /dev/null)"

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log "$t"/*.err "$DROIDUIN_ROOT"/log/*.log*; do
        echo "--- $f" >&2
        grep -e ConC -e Contacts -e CallLog -e PrivateStores -e StoreMove -e droiduin-system \
            -e Exception -e '^W/' -e '^E/' "$f" | head -60 >&2 || true
    done
    exit 1
fi
echo "private-contacts: all checks passed"
