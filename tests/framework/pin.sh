#!/bin/sh
# Pinned shortcuts ("Add to home screen") with the intents test APK (PinActivity), in a prefix
# and XDG data home under target/ (never the user's ~/.droiduin or ~/.local/share):
#  1. in a headless cage (tools/wl-inject), the app sees pinning supported (widgets not) and
#     asks to pin pin1 (an icon resource) with a result intent: Droiduin's dialog, in a
#     process of its own outside the app's sandbox (droiduin system-dialog, started by the
#     sandbox host), shows it; Add writes droiduin-<pkg>.shortcut.pin1.desktop and its icons
#     (48 to 512 px), then the app gets its result intent and sees pin1 pinned; the app
#     pauses (not stops) under each dialog, as under the launcher's confirmation activity,
#     and resumes when it is answered. Its legacy
#     INSTALL_SHORTCUT broadcast is ignored (it targets API 35; Android 8+ ignores it from
#     apps targeting 26 or higher); pin2 is cancelled and gets no entry. The same app
#     targeting API 25 (build/legacy.apk, com.example.legacypin) sends the broadcast (a
#     bitmap icon), which asks the same way and is added, then pins pin1 too;
#  2. `droiduin pinned-shortcuts` lists each app's; the entry's Exec (`run --shortcut pin1`)
#     hands the shortcut's intent to the running app;
#  3. updateShortcuts renames pin1 and changes its icon: the entry and icons follow;
#  4. disableShortcuts hides pin1's entry (NoDisplay), it no longer launches, and the app
#     sees it pinned but disabled;
#  5. `pinned-shortcuts <pkg> remove` (the hub's Remove) drops the legacy one with its icons,
#     uninstalling the API 25 app drops its pin1; clearing the app's data drops its pin1.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_VERBOSE=1
# Apps the broker starts inherit its environment: never a window on the desktop, never the
# desktop's session bus.
unset WAYLAND_DISPLAY DISPLAY DBUS_SESSION_BUS_ADDRESS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/intents/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

t=$PWD/target/framework-tests/pin
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg"
# The sandbox's run dirs: never the desktop's. A short path (wl-inject's runtime dir must fit
# in sun_path): the gate's per-step dir, else a private one in the user's runtime dir.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    XDG_RUNTIME_DIR=$(mktemp -d "${XDG_RUNTIME_DIR:-/tmp}/droiduin-pin.XXXXXX")
    export XDG_RUNTIME_DIR
    trap 'rm -rf "$XDG_RUNTIME_DIR"' EXIT
fi
d=$PWD/target/debug/droiduin
pkg=com.example.intents
old=com.example.legacypin
apps=$XDG_DATA_HOME/applications
icons=$XDG_DATA_HOME/icons/hicolor
log=$t/app.log

app=
fail() {
    echo "FAIL: $*" >&2
    [ ! -f "$log" ] || sed 's/^/  app: /' "$log" >&2
    [ -z "$app" ] || kill "$app" 2> /dev/null || true
    exit 1
}
wait_for() { # wait_for <file> <pattern>: up to 30 s for a line matching pattern
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 300 ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}
later() { # later <args>: a later run of the app, handing its intent over
    out=$(timeout 30 "$d" run "$pkg" "$@" 2>&1) || fail "run $*: $out"
    echo "$out" | grep -q "^I/droiduin: $pkg is running: delivered$" ||
        fail "run $* did not hand over: $out"
}

$d install --framework target/framework tests/apks/intents/build/intents.apk \
    > "$t/install.log" 2>&1 || fail "install: $(cat "$t/install.log")"
$d install --framework target/framework tests/apks/intents/build/legacy.apk \
    > "$t/install-legacy.log" 2>&1 || fail "install legacy: $(cat "$t/install-legacy.log")"
# The entries run the prefix's framework.
mkdir -p "$DROIDUIN_ROOT/system"
ln -s "$PWD/target/framework" "$DROIDUIN_ROOT/system/framework"

# --- 1. pin in the dialog ---------------------------------------------------------------
# Keys: Tab moves to the first button (Add), Tab again to Cancel; Enter presses it.
cat > "$t/steps" << 'STEPS'
wait-log "^I/SystemDialog: showing .Intents: add to app menu. .Add Pinned one to your app menu..: Add, Cancel" 60000
wait 600
screenshot SHOT
key Tab
key Return
wait-log "^D/Intents: pin result " 30000
wait-log "^I/SystemDialog: showing .Intents: add to app menu. .Add Pinned two to your app menu..: Add, Cancel" 30000
wait 600
key Tab
key Tab
key Return
wait-log "^I/ShortcutManager: Shortcut pin2 not pinned" 30000
close-window
wait-exit 30000
STEPS
sed -i "s|SHOT|$t/dialog.png|" "$t/steps"
target/debug/wl-inject --size 480x800 --log "$t/dialog.log" --script "$t/steps" -- \
    $d run --framework target/framework -J-Ddroiduin.density=1 \
    "$pkg" --component .PinActivity --extra step=pin || {
    echo "FAIL: dialog: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$t/dialog.log" >&2 || true
    exit 1
}
want="D/Intents: pin supported true widget false
D/Intents: pin requested true
D/Intents: pin result pinned [pin1:Pinned one]
D/Intents: pin2 requested true"
got=$(grep '^D/Intents: ' "$t/dialog.log")
[ "$got" = "$want" ] || fail "dialog run: $(printf 'want:\n%s\ngot:\n%s' "$want" "$got")"
# Under each dialog, as under the launcher's confirmation activity: paused, not stopped;
# resumed when answered (then the result intent comes through onNewIntent).
want="resume pause resume pause new intent resume pause resume"
got=$(grep '^D/PinLife: ' "$t/dialog.log" | sed 's/^D\/PinLife: //' | head -n 8 | tr '\n' ' ' |
    sed 's/ $//')
[ "$got" = "$want" ] || fail "dialog run lifecycle: want '$want', got '$got'"
grep -qx "W/ShortcutManager: INSTALL_SHORTCUT ignored: the app targets API 35" "$t/dialog.log" ||
    fail "the API 35 app's INSTALL_SHORTCUT was not ignored"
[ -z "$(find "$apps" -name "droiduin-$pkg.shortcut.legacy*")" ] ||
    fail "the API 35 app's INSTALL_SHORTCUT got an entry"

# The API 25 app: its broadcast counts.
cat > "$t/steps-legacy" << 'STEPS'
wait-log "^I/SystemDialog: showing .Intents: add to app menu. .Add Legacy one to your app menu..: Add, Cancel" 60000
wait 600
key Tab
key Return
wait-log "^D/Intents: legacy pinned " 30000
wait-log "^I/SystemDialog: showing .Intents: add to app menu. .Add Pinned one to your app menu..: Add, Cancel" 30000
wait 600
key Tab
key Return
wait-log "^I/ShortcutManager: Shortcut pin1 pinned" 30000
close-window
wait-exit 30000
STEPS
target/debug/wl-inject --size 480x800 --log "$t/legacy.log" --script "$t/steps-legacy" -- \
    $d run --framework target/framework -J-Ddroiduin.density=1 \
    "$old" --component com.example.intents.PinActivity --extra step=legacy || {
    echo "FAIL: legacy: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$t/legacy.log" >&2 || true
    exit 1
}
legacy=$(sed -n 's/^D\/Intents: legacy pinned .*\(legacy-[0-9a-f]*\):Legacy one.*/\1/p' "$t/legacy.log")
[ -n "$legacy" ] || fail "no legacy id: $(grep '^D/Intents' "$t/legacy.log")"
# Its file name: the id's "-" as -2D (shortcuts::action_id).
legacy_name=legacy-2D${legacy#legacy-}
[ -f "$apps/droiduin-$old.shortcut.$legacy_name.desktop" ] || fail "no legacy entry: $(ls "$apps")"
[ -f "$apps/droiduin-$old.shortcut.pin1.desktop" ] || fail "no legacy app pin1 entry"

entry=$apps/droiduin-$pkg.shortcut.pin1.desktop
[ -f "$entry" ] || fail "no pin1 entry: $(ls "$apps")"
[ ! -e "$apps/droiduin-$pkg.shortcut.pin2.desktop" ] || fail "cancelled pin2 has an entry"
grep -qx 'Name=Pinned one' "$entry" || fail "pin1 name: $(cat "$entry")"
grep -qx "Exec=env DROIDUIN_ROOT=$DROIDUIN_ROOT $d run --log $pkg --shortcut pin1" "$entry" ||
    fail "pin1 exec: $(cat "$entry")"
grep -qx "Icon=droiduin-$pkg.shortcut.pin1" "$entry" || fail "pin1 icon: $(cat "$entry")"
grep -qx "StartupWMClass=droiduin-$pkg" "$entry" || fail "pin1 wm class: $(cat "$entry")"
for size in 48 96 192 512; do
    for name in "$pkg.shortcut.pin1" "$old.shortcut.$legacy_name"; do
        png=$icons/${size}x$size/apps/droiduin-$name.png
        [ "$(head -c 4 "$png" 2> /dev/null | od -An -c | tr -d ' ')" = '211PNG' ] ||
            fail "no $size px icon for $name"
    done
done
if command -v desktop-file-validate > /dev/null; then
    desktop-file-validate "$entry" || fail "desktop-file-validate"
fi
# The staged icons are gone once copied.
[ ! -e "$DROIDUIN_ROOT/data/data/$pkg/.droiduin_shortcut_icons/pin1" ] || fail "staged icons left"

# --- 2. listed, and launched ------------------------------------------------------------
[ "$($d pinned-shortcuts $pkg)" = "$(printf 'pin1\tPinned one\tdroiduin-%s.shortcut.pin1' "$pkg")" ] ||
    fail "pinned-shortcuts: $($d pinned-shortcuts $pkg)"
# Its pin1 has no icon: the entry shows the app's.
[ "$($d pinned-shortcuts $old)" = "$(printf '%s\tLegacy one\tdroiduin-%s.shortcut.%s\npin1\tPinned one\tdroiduin-%s' \
    "$legacy" "$old" "$legacy_name" "$old")" ] ||
    fail "pinned-shortcuts of the API 25 app: $($d pinned-shortcuts $old)"
timeout 120 "$d" run -J-Ddroiduin.headless=1 "$pkg" --component .PinActivity \
    --extra step=start > "$log" 2>&1 &
app=$!
wait_for "$log" '^D/Intents: pin step start$'
later --shortcut pin1
wait_for "$log" 'data=myscheme://pin1 '

# --- 3. update ----------------------------------------------------------------------------
before=$(md5sum < "$icons/48x48/apps/droiduin-$pkg.shortcut.pin1.png")
later --component .PinActivity --extra step=update
wait_for "$log" '^D/Intents: updated '
wait_for "$entry" '^Name=Pinned renamed$'
i=0
while [ "$(md5sum < "$icons/48x48/apps/droiduin-$pkg.shortcut.pin1.png")" = "$before" ]; do
    i=$((i + 1))
    [ $i -le 300 ] || fail "pin1's icon did not change"
    sleep 0.1
done
grep -qx "D/Intents: updated \[pin1:Pinned renamed\]" "$log" ||
    fail "updated: $(grep updated "$log")"

# --- 4. disable ---------------------------------------------------------------------------
later --component .PinActivity --extra step=disable
wait_for "$log" '^D/Intents: disabled '
grep -qx "D/Intents: disabled \[pin1:Pinned renamed:disabled\]" "$log" ||
    fail "disabled: $(grep disabled "$log")"
wait_for "$entry" '^NoDisplay=true$'
if out=$(timeout 30 "$d" run "$pkg" --shortcut pin1 2>&1); then
    fail "disabled pin1 still launches: $out"
fi
$d stop "$pkg" > /dev/null 2>&1 || true
wait "$app" 2> /dev/null || true
app=
grep -q 'AndroidRuntime' "$log" "$t/dialog.log" "$t/legacy.log" && fail "app crashed"

# --- 5. remove, uninstall, clear data -----------------------------------------------------
$d pinned-shortcuts $old remove "$legacy" || fail "remove"
[ ! -e "$apps/droiduin-$old.shortcut.$legacy_name.desktop" ] || fail "legacy entry left"
[ ! -e "$icons/48x48/apps/droiduin-$old.shortcut.$legacy_name.png" ] || fail "legacy icon left"
[ "$($d pinned-shortcuts $old)" = "$(printf 'pin1\tPinned one\tdroiduin-%s' "$old")" ] ||
    fail "pinned-shortcuts after remove: $($d pinned-shortcuts $old)"
$d uninstall "$old" > /dev/null || fail "uninstall"
[ ! -e "$apps/droiduin-$old.shortcut.pin1.desktop" ] || fail "pin1 entry left after uninstall"
[ -z "$(find "$icons" -name "droiduin-$old.*")" ] || fail "icons left after uninstall"
$d clear-data "$pkg" > /dev/null || fail "clear-data"
[ ! -e "$entry" ] || fail "pin1 entry left after clear-data"
# (The static shortcuts' action icons stay with the app's own entry.)
[ -z "$(find "$icons" -name "droiduin-$pkg.shortcut.pin1.png")" ] || fail "pin1 icons left after clear-data"
[ -f "$apps/droiduin-$pkg.desktop" ] || fail "clear-data removed the app's own entry"
[ -z "$($d pinned-shortcuts $pkg)" ] || fail "pinned after clear-data: $($d pinned-shortcuts $pkg)"
$d uninstall "$pkg" > /dev/null || fail "uninstall"
echo "ok: pin (dialog: add, cancel; legacy broadcast ignored at API 35, added at API 25; launch, update, disable, remove, uninstall, clear data)"
