#!/bin/sh
# Launch intents and the single app process, headless, with the intents test APK installed
# into a prefix and XDG data home under target/ (never the user's ~/.droiduin or
# ~/.local/share):
#  1. `run --action VIEW --data myscheme://x --extra s=hello` starts ViewActivity (resolved
#     by its intent filter) with that data and extra;
#  2. later runs of the running app hand their intent to it and exit (no second app
#     process: the app's pid stays the same, and the later runs never start a JVM):
#     `--view myscheme://y --ei n=5` reaches ViewActivity.onNewIntent (singleTop); a run
#     without an intent raises the window, with the launcher's XDG_ACTIVATION_TOKEN; a host
#     file path becomes a file:// URI typed by its extension (of the file as the sandbox
#     passes it in), which the app reads;
#  3. dynamic shortcuts: the app publishes two (MainActivity, extra dyn=set), and the
#     desktop entry gets them as actions after the static ones; `run --shortcut dyn1`
#     delivers that shortcut's intent (a new ViewActivity over MainActivity); removing one and disabling the static compose
#     shortcut drops both actions;
#  4. links: the app opens market://details?id=..., which no desktop program claims: it
#     resolves to nothing, startActivity throws ActivityNotFoundException and the app's https
#     fallback reaches the desktop opener (a stand-in script, `droiduin.xdg_open`, through
#     the sandbox's host process). Then examplescheme://x, which its filters don't take (they
#     take only examplescheme://own) but another desktop entry claims: it resolves to
#     Android's chooser and reaches the opener. Then examplescheme://own, which reaches its
#     own ViewActivity, never the opener. Then cctscheme links, which another installed app's
#     desktop entry claims too, but whose filter takes only cctscheme://cct.com.example.other
#     (as each app's Facebook SDK redirect takes only fbconnect://cct.<its package>): the
#     app's own cctscheme://cct.com.example.intents lists only its ViewActivity (the SDK's
#     check for its browser login) and never reaches the opener; the other app's link
#     resolves to the chooser and reaches the opener;
#  5. `--view myscheme://quit` makes the app finish, and the process ends.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/intents/build.sh > /dev/null
cargo build -q -p droiduin

work=$PWD/target/framework-tests/intents
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
# The desktop's applications and defaults are the test's own: none but what it writes.
XDG_DATA_DIRS=$work/data-dirs
XDG_CONFIG_HOME=$work/config
XDG_CONFIG_DIRS=$work/config-dirs
export DROIDUIN_ROOT XDG_DATA_HOME XDG_DATA_DIRS XDG_CONFIG_HOME XDG_CONFIG_DIRS
droiduin=$PWD/target/debug/droiduin
pkg=com.example.intents
entry=$XDG_DATA_HOME/applications/droiduin-$pkg.desktop
log=$work/app.log
# The desktop opener's stand-in: records what it was asked to open.
opened=$work/opened
printf '#!/bin/sh\nprintf "%%s\\n" "$*" >> %s\n' "$opened" > "$work/opener"
chmod +x "$work/opener"

app=
cleanup() {
    [ -z "$app" ] || kill "$app" 2> /dev/null || true
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    [ ! -f "$log" ] || sed 's/^/  app: /' "$log" >&2
    exit 1
}
# wait_for <file> <pattern>: up to 30 s for a line matching pattern.
wait_for() {
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 300 ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}
# later <args>: a later run of the app; it must hand its intent over and exit.
later() {
    out=$(timeout 30 "$droiduin" run "$pkg" "$@" 2>&1) || fail "run $*: $out"
    echo "$out" | grep -q "^I/droiduin: $pkg is running: delivered$" ||
        fail "run $* did not hand over: $out"
    ! echo "$out" | grep -q 'JVM start' || fail "run $* started a JVM: $out"
}

"$droiduin" install --framework target/framework tests/apks/intents/build/intents.apk \
    > "$work/install.log" 2>&1 || fail "install: $(cat "$work/install.log")"
# Another program that opens examplescheme: links (the app's own entry claims them too, but
# never counts for its own links).
printf '[Desktop Entry]\nType=Application\nName=Example\nExec=true %%u\nMimeType=x-scheme-handler/examplescheme;\n' \
    > "$XDG_DATA_HOME/applications/example-opener.desktop"
# The installed entry runs the prefix's framework.
mkdir -p "$DROIDUIN_ROOT/system"
ln -s "$PWD/target/framework" "$DROIDUIN_ROOT/system/framework"

# --- 1. a launch intent --------------------------------------------------------------------
timeout 120 "$droiduin" run -J-Ddroiduin.headless=1 "-J-Ddroiduin.xdg_open=$work/opener" \
    "$pkg" --action VIEW \
    --data myscheme://x --extra s=hello > "$log" 2>&1 &
app=$!
wait_for "$log" '^D/Intents: View.onCreate'
pid=$(sed -n 's/^D\/Intents: View.onCreate pid=\([0-9]*\) .*/\1/p' "$log")
grep -qx "D/Intents: View.onCreate pid=$pid data=myscheme://x type=null n=-1 s=hello" "$log" ||
    fail "ViewActivity did not get the intent"

# --- 2. later runs -------------------------------------------------------------------------
later --view myscheme://y --ei n=5
wait_for "$log" '^D/Intents: View.onNewIntent'
grep -qx "D/Intents: View.onNewIntent pid=$pid data=myscheme://y type=null n=5 s=null" "$log" ||
    fail "onNewIntent did not get the intent in the same process"

XDG_ACTIVATION_TOKEN=tok-raise later
wait_for "$log" '^I/Launcher: Launched again: raising the window$'
wait_for "$log" '^I/ActivityTask: activation token tok-raise$'

printf 'first line\nsecond\n' > "$work/note one.txt"
later --view "$work/note one.txt"
wait_for "$log" 'text=first line$'
# The sandbox passes the file in alone, under its per-run dir.
grep -qx "D/Intents: View.onNewIntent pid=$pid data=file:///.*/droiduin/com.example.intents/docs/[0-9]*/note%20one.txt type=text/plain n=-1 s=null text=first line" "$log" ||
    fail "the file URI did not arrive typed: $(grep 'text=' "$log")"

# --- 3. dynamic shortcuts ------------------------------------------------------------------
actions() {
    sed -n 's/^Actions=//p' "$entry"
}
[ "$(actions)" = 'compose;new-20note;' ] || fail "static actions: $(actions)"
later --component .MainActivity --extra dyn=set
wait_for "$log" '^D/Intents: dynamic set 2$'
i=0
until [ "$(actions)" = 'compose;new-20note;dyn1;dyn2;' ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "dynamic actions not in the entry: $(cat "$entry")"
    sleep 0.1
done
grep -qx "Exec=env DROIDUIN_ROOT=$DROIDUIN_ROOT $droiduin run --log $pkg --shortcut dyn1" "$entry" ||
    fail "dyn1 action: $(cat "$entry")"
grep -qx 'Name=Dynamic two' "$entry" || fail "dyn2 label: $(cat "$entry")"
if command -v desktop-file-validate > /dev/null; then
    desktop-file-validate "$entry" || fail "desktop-file-validate"
fi

later --shortcut dyn1
wait_for "$log" 'data=myscheme://dyn1 '
# MainActivity is on top: a new ViewActivity (singleTop only reuses the top one).
grep -qx "D/Intents: View.onCreate pid=$pid data=myscheme://dyn1 type=null n=1 s=Dynamic one" "$log" ||
    fail "shortcut intent: $(grep dyn1 "$log")"

later --component .MainActivity --extra dyn=remove
wait_for "$log" '^D/Intents: dynamic removed 1$'
i=0
until [ "$(actions)" = 'new-20note;dyn1;' ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "removed and disabled actions still in the entry: $(actions)"
    sleep 0.1
done
grep -q '^\[Desktop Action compose\]' "$entry" && fail "disabled compose group still there"

# --- 4. links -------------------------------------------------------------------------------
market='market://details?id=com.example.intents'
web='https://play.google.com/store/apps/details?id=com.example.intents'
later --component .MainActivity --extra "open=$market" --extra "fallback=$web"
wait_for "$log" "^D/Intents: open $web started as the fallback$"
grep -qx "D/Intents: open $market resolves to null" "$log" || fail "$market resolved"
grep -qx "D/Intents: open $market not found" "$log" || fail "$market did not fail"
grep -qx 'I/HostIntents: No desktop program opens market://details' "$log" ||
    fail "market lookup"
wait_for "$opened" "^$web\$"
later --component .MainActivity --extra open=examplescheme://x
wait_for "$log" '^D/Intents: open examplescheme://x started$'
grep -qx 'D/Intents: open examplescheme://x resolves to android/com.android.internal.app.ResolverActivity' \
    "$log" || fail "examplescheme://x did not resolve to the chooser"
wait_for "$opened" '^examplescheme://x$'
later --component .MainActivity --extra open=examplescheme://own
wait_for "$log" "^D/Intents: View.onCreate pid=$pid data=examplescheme://own "
grep -qx 'D/Intents: open examplescheme://own resolves to com.example.intents/com.example.intents.ViewActivity' \
    "$log" || fail "examplescheme://own did not resolve to ViewActivity"
# Another installed app claiming cctscheme: links, for its own host only.
other=$DROIDUIN_ROOT/data/app/com.example.other
mkdir -p "$other"
cp tests/apks/intents/build/other.apk "$other/base.apk"
printf '[Desktop Entry]\nType=Application\nName=Other\nExec=true %%u\nMimeType=x-scheme-handler/cctscheme;\n' \
    > "$XDG_DATA_HOME/applications/droiduin-com.example.other.desktop"
own=cctscheme://cct.com.example.intents
later --component .MainActivity --extra "open=$own?state=1"
wait_for "$log" "^D/Intents: View.onCreate pid=$pid data=$own?state=1 "
grep -qx "D/Intents: open $own?state=1 queries com.example.intents/com.example.intents.ViewActivity" \
    "$log" || fail "$own: $(grep "open $own" "$log")"
grep -qx "I/HostIntents: No desktop program opens $own" "$log" || fail "$own lookup"
theirs=cctscheme://cct.com.example.other
later --component .MainActivity --extra "open=$theirs"
wait_for "$log" "^D/Intents: open $theirs started\$"
grep -qx "D/Intents: open $theirs resolves to android/com.android.internal.app.ResolverActivity" \
    "$log" || fail "$theirs did not resolve to the chooser"
wait_for "$opened" "^$theirs\$"
[ "$(cat "$opened")" = "$web
examplescheme://x
$theirs" ] || fail "the opener got: $(cat "$opened")"

# --- 5. quit -------------------------------------------------------------------------------
later --view myscheme://quit
wait "$app" || fail "app exited nonzero"
app=
# x, dyn1 (over Main), examplescheme://own (over the Main that dyn=remove created),
# cctscheme://cct.com.example.intents (over another Main) and quit (over the Main the last
# open created): never a second process.
[ "$(grep -c "^D/Intents: View.onCreate pid=$pid " "$log")" = 5 ] || fail "ViewActivity count"
grep -q 'AndroidRuntime' "$log" && fail "app crashed"
echo "ok: intents (launch intent, forwarded intents, raise, file URI, dynamic shortcuts, links)"
