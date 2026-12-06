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
#     Android's chooser and reaches the opener, also when the app starts that chooser by name
#     (setComponent of what resolveActivity gave, as Business Calendar does). Then
#     examplescheme://own, which reaches its
#     own ViewActivity, never the opener. A VIEW of audio/ogg resolves to ViewActivity, whose
#     filter has the type as a string resource. Then cctscheme links, which another installed app
#     (com.example.other, build/other.apk) claims too, but whose filter takes only
#     cctscheme://cct.com.example.other (as each app's Facebook SDK redirect takes only
#     fbconnect://cct.<its package>): the app's own cctscheme://cct.com.example.intents lists
#     only its ViewActivity (the SDK's check for its browser login) and never reaches the
#     opener; the other app's link resolves to the chooser and reaches the opener. Last,
#     "Open in browser" as NewPipe's, of an https link the app's own filter takes: with a bare
#     http:// selector (it resolves as the selector: to the desktop's browser) and with a chooser (which picks the
#     desktop over the app), it reaches the opener, never the app's ViewActivity;
#  5. links from the desktop, which launches whichever entry claims a link's scheme, as its
#     Exec does (`run --log <pkg> --view <uri>`; the user's xdg-open is never used): the
#     other app's entry with the app's own cctscheme link hands it to the running app; the
#     app's entry with the other app's link starts the other app with it (its log shows
#     ViewActivity got it), and myscheme://quit ends that one; a cctscheme link neither app
#     takes stays with the app (no activity handles it: the window is raised); an
#     examplescheme link no app takes goes to the desktop's other program for the scheme
#     (example-opener.desktop, whose Exec is the opener stand-in);
#  6. `--view myscheme://quit` makes the app finish, and the process ends.
#  7. Settings and Android's resolver: Calendar Storage's app details, started by the name
#     resolveActivity gave (com.android.settings' InstalledAppDetails, as Business Calendar
#     does), open the app's own page in the hub (a preinstalled system package has none), never throwing.
#     Then, in a headless cage (tools/wl-inject), com.example.intents.PICK, which ViewActivity
#     and ChoiceActivity both take: it resolves to Android's resolver, Droiduin's dialog asks
#     which (through the sandbox's host process), and the second row picked with the keyboard
#     starts ChoiceActivity. An intent with no action, type or data resolves to nothing.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/intents/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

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
other_app=
cleanup() {
    [ -z "$app" ] || kill "$app" 2> /dev/null || true
    [ -z "$other_app" ] || kill "$other_app" 2> /dev/null || true
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    [ ! -f "$log" ] || sed 's/^/  app: /' "$log" >&2
    exit 1
}
# wait_for <file> <pattern> [seconds]: up to 30 s (or seconds) for a line matching pattern.
wait_for() {
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le $((${3:-30} * 10)) ] || fail "timed out waiting for '$2' in $1"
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
"$droiduin" install --framework target/framework tests/apks/intents/build/other.apk \
    > "$work/install-other.log" 2>&1 || fail "install other: $(cat "$work/install-other.log")"
# Another program that opens examplescheme: links (the app's own entry claims them too, but
# never counts for its own links).
printf '[Desktop Entry]\nType=Application\nName=Example\nExec=%s %%u\nMimeType=x-scheme-handler/examplescheme;\n' \
    "$work/opener" > "$XDG_DATA_HOME/applications/example-opener.desktop"
# The installed entry runs the prefix's framework.
mkdir -p "$DROIDUIN_ROOT/system"
ln -s "$PWD/target/framework" "$DROIDUIN_ROOT/system/framework"

# --- 1. a launch intent --------------------------------------------------------------------
timeout 120 "$droiduin" run -J-Ddroiduin.headless=1 "-J-Ddroiduin.xdg_open=$work/opener" \
    -J-Ddroiduin.hub=hub "$pkg" --action VIEW \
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
grep -qx "D/Intents: View.onNewIntent pid=$pid data=file:///.*/droiduin/[0-9a-f]*/docs/[0-9]*/note%20one.txt type=text/plain n=-1 s=null text=first line" "$log" ||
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
    [ $i -le 300 ] || fail "dynamic actions not in the entry: $(cat "$entry")"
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
    [ $i -le 300 ] || fail "removed and disabled actions still in the entry: $(actions)"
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
later --component .MainActivity --extra open=examplescheme://y --extra explicit=1
wait_for "$log" '^D/Intents: open examplescheme://y started$'
wait_for "$opened" '^examplescheme://y$'
later --component .MainActivity --extra open=examplescheme://own
wait_for "$log" "^D/Intents: View.onCreate pid=$pid data=examplescheme://own "
grep -qx 'D/Intents: open examplescheme://own resolves to com.example.intents/com.example.intents.ViewActivity' \
    "$log" || fail "examplescheme://own did not resolve to ViewActivity"
# A filter whose mimeType is a string resource (audio/*) takes that type.
later --component .MainActivity --extra type=audio/ogg
wait_for "$log" '^D/Intents: type audio/ogg resolves to '
grep -qx 'D/Intents: type audio/ogg resolves to com.example.intents/com.example.intents.ViewActivity' \
    "$log" || fail "a mimeType from a string resource: $(grep '^D/Intents: type ' "$log")"
# The other installed app claims cctscheme: links too, for its own host only.
grep -qx 'MimeType=x-scheme-handler/cctscheme;x-scheme-handler/myscheme;' \
    "$XDG_DATA_HOME/applications/droiduin-com.example.other.desktop" || fail "other's entry"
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
# "Open in browser" of links the app's own filters take: with a bare http:// selector, and
# with a chooser, they go to the desktop.
mine=https://example.org/feed
later --component .MainActivity --extra "browse=$mine"
wait_for "$log" "^D/Intents: browse $mine started\$"
grep -qx "D/Intents: browse $mine resolves to droiduin.browser" "$log" ||
    fail "the selector did not resolve to the browser"
wait_for "$opened" "^$mine\$"
later --component .MainActivity --extra "choose=$mine?c"
wait_for "$log" "^D/Intents: choose $mine?c started\$"
wait_for "$opened" "^$mine?c\$"
grep -q "^D/Intents: View.onCreate pid=$pid data=$mine" "$log" && fail "$mine reached ViewActivity"
[ "$(cat "$opened")" = "$web
examplescheme://x
examplescheme://y
$theirs
$mine
$mine?c" ] || fail "the opener got: $(cat "$opened")"

# --- 5. links from the desktop --------------------------------------------------------------
# Headless, and off the desktop's session bus: nothing of these runs reaches the desktop.
unset WAYLAND_DISPLAY
export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
other_log=$DROIDUIN_ROOT/log/com.example.other.log
# desktop <pkg> <uri>: what <pkg>'s entry runs when the desktop picks it for <uri>.
desktop() {
    out=$(timeout 30 "$droiduin" run --log "$1" --view "$2" 2>&1) || fail "$1 $2: $out"
}
desktop com.example.other "$own?from=desktop"
echo "$out" | grep -qx "I/droiduin: $own?from=desktop: $pkg opens it, not com.example.other" ||
    fail "$own from the other app's entry: $out"
echo "$out" | grep -qx "I/droiduin: $pkg is running: delivered" || fail "not handed over: $out"
wait_for "$log" "^D/Intents: View.onCreate pid=$pid data=$own?from=desktop "
timeout 120 "$droiduin" run --log "$pkg" --view "$theirs?from=desktop" > "$work/other.out" 2>&1 &
other_app=$!
wait_for "$other_log" "^D/Intents: View.onCreate pid=[0-9]* data=$theirs?from=desktop " 90
grep -qx "I/droiduin: $theirs?from=desktop: com.example.other opens it, not $pkg" \
    "$work/other.out" || fail "$theirs from the app's entry: $(cat "$work/other.out")"
out=$(timeout 30 "$droiduin" run com.example.other --view myscheme://quit 2>&1) ||
    fail "quit other: $out"
wait "$other_app" || fail "the other app exited nonzero: $(cat "$other_log")"
other_app=
nobody=cctscheme://cct.com.example.nobody
later --view "$nobody"
wait_for "$log" "^W/ActivityTask: No activity of $pkg handles "
desktop "$pkg" "examplescheme://x?from=desktop"
echo "$out" | grep -qx "I/droiduin: examplescheme://x?from=desktop: no app opens it, example-opener.desktop does" ||
    fail "examplescheme from the desktop: $out"
wait_for "$opened" '^examplescheme://x?from=desktop$'

# --- 7a. settings by the resolved name (before the quit: the app runs) -----------------------
later --component .MainActivity --extra settings=1
wait_for "$log" '^D/Intents: settings started$'
grep -qx 'D/Intents: settings resolves to com.android.settings/com.android.settings.applications.InstalledAppDetails' \
    "$log" || fail "app details: $(grep '^D/Intents: settings' "$log")"
grep -qx "I/HostIntents: Opening hub page app:$pkg with hub" "$log" ||
    fail "app details did not open the app's page"

# --- 6. quit -------------------------------------------------------------------------------
later --view myscheme://quit
wait "$app" || fail "app exited nonzero"
app=
# x, dyn1 (over Main), examplescheme://own (over the Main that dyn=remove created),
# cctscheme://cct.com.example.intents (over another Main), its link from the desktop (over
# the Main the last open created) and quit (over the Main the settings run created): never a
# second process.
[ "$(grep -c "^D/Intents: View.onCreate pid=$pid " "$log")" = 6 ] || fail "ViewActivity count"
grep -q 'AndroidRuntime' "$log" && fail "app crashed"

# --- 7b. Android's resolver, in a headless cage ---------------------------------------------
cat > "$work/steps" << 'STEPS'
wait-log "^I/SystemDialog: showing .Intents: Complete action using. .*: Intents, Second choice$" 60000
wait 600
key Tab
key Tab
key Return
wait-log "^D/Intents: Choice.onCreate" 60000
close-window
wait-exit 30000
STEPS
target/debug/wl-inject --size 480x800 --log "$work/pick.log" --script "$work/steps" -- \
    "$droiduin" run -J-Ddroiduin.density=1 "$pkg" --component .MainActivity --extra pick=1 \
    > "$work/wl-inject.log" 2>&1 || {
    log=$work/pick.log
    fail "resolver: wl-inject failed: $(cat "$work/wl-inject.log")"
}
grep -qx 'D/Intents: pick resolves to android/com.android.internal.app.ResolverActivity' \
    "$work/pick.log" || fail "PICK did not resolve to the resolver"
grep -qx 'D/Intents: empty intent resolves to null' "$work/pick.log" ||
    fail "an intent with no action, type or data resolved to an activity"
grep -qx 'D/Intents: Choice.onCreate action=com.example.intents.PICK' "$work/pick.log" ||
    fail "ChoiceActivity did not start"
! grep -q '^D/Intents: View.onCreate' "$work/pick.log" || fail "ViewActivity started too"
echo "ok: intents (launch intent, forwarded intents, raise, file URI, dynamic shortcuts, links, links from the desktop, settings, resolver)"
