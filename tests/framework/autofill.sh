#!/bin/sh
# End-to-end Android autofill: the fixture service (tests/apks/autofill-provider, "Fixture
# Vault") fills the fixture login form (tests/apks/autofill-login), both sandboxed, in a
# fresh prefix, in a headless cage (tools/wl-inject, 480x800, density 1), on a private D-Bus:
# - no service chosen: the form's autofill is off and nothing is requested;
# - the service's app asks to be the autofill service (Settings.ACTION_REQUEST_SET_AUTOFILL_
#   SERVICE): Droiduin's dialog (droiduin system-dialog, outside its sandbox) asks, OK sets
#   Settings.Secure autofill_service in the prefix's settings.toml, the app gets RESULT_OK and
#   sees its service enabled; as under Android's full-screen Settings picker, the app stops
#   while the dialog is up (it goes to the background) and starts again after, the result
#   coming before onResume, so its check on coming to the foreground (as Bitwarden's) finds
#   autofill on;
# - the form's username field gets focus: the service gets a fill request from the form's
#   real package and activity, without the password the user typed (none yet), and its
#   datasets show in the picker, a window of the service's process (the form hears
#   EVENT_INPUT_SHOWN); a click on alice fills both fields;
# - the password field entered shows the picker again; bob needs the service's unlock
#   activity, which gets the structure and client state, and its dataset fills both fields;
# - the user changes the password and signs in (the activity finishes): the save prompt
#   (the service's process) asks, Save gives the service a save request with the values
#   entered, the client state and the datasets picked, and the prompt goes;
# - LockedActivity: the whole response is behind the unlock: the picker offers "Unlock
#   vault", the unlock's response then offers carol, who fills the form; leaving with the
#   dataset's values unchanged asks nothing;
# - VirtualActivity, the form as Jetpack Compose reports it (ChatGPT's login): the fields are
#   virtual children of one view, entered with notifyViewEntered(view, virtualId, rect); the
#   request finds them, the picker shows, alice fills both through autofill(SparseArray);
# - render scale 2: a service process started in the background lays its picker out at the
#   display's density (twice the px), and alice still fills the form.
# The service is set up as Bitwarden's: its manifest name (which the setting holds) is an old
# class name its AppComponentFactory instantiates as another class.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_KEYRING=file DROIDUIN_VERBOSE=1
# Apps the broker starts inherit its environment: never a window on the desktop, never the
# desktop's session bus.
unset WAYLAND_DISPLAY DISPLAY DBUS_SESSION_BUS_ADDRESS DROIDUIN_KEYRING_BUS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/autofill-provider/build.sh > /dev/null
sh tests/apks/autofill-login/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

t=$PWD/target/framework-tests/autofill
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
pids=
cleanup() {
    for p in $pids; do kill "$p" 2> /dev/null || true; done
    if [ -n "${own_rt:-}" ]; then rm -rf "$own_rt"; fi
}
trap cleanup EXIT
# The broker's socket and the sandbox's run dirs: never the desktop's. A short path (socket
# paths under it, and wl-inject's own runtime dir, must fit in sun_path): the gate's per-step
# dir, else a private one in the user's runtime dir, removed at exit.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt=$(mktemp -d "${XDG_RUNTIME_DIR:-/tmp}/droiduin-autofill.XXXXXX")
    export XDG_RUNTIME_DIR="$own_rt"
fi
rt=$XDG_RUNTIME_DIR
# A private session bus with no service directories: nothing can be activated on it.
sed 's|<listen>unix:tmpdir=/tmp</listen>|<listen>unix:path='"$rt"'/bus</listen>|' \
    tests/hub/bus.conf > "$t/bus.conf"
dbus-daemon --config-file="$t/bus.conf" --nofork > "$t/bus.log" 2>&1 &
pids="$pids $!"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$rt/bus"

d=target/debug/droiduin
$d install --framework target/framework tests/apks/autofill-provider/build/autofill-provider.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/autofill-login/build/autofill-login.apk > /dev/null 2>&1
mkdir -p "$DROIDUIN_ROOT/data/system"
# Full logs from the processes the broker starts (the service's lines).
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
plog=$DROIDUIN_ROOT/log/com.example.autofill.provider.log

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
# cage <name> <steps> <run args...>: runs droiduin in a headless cage with the steps, the
# service's log followed into the same log (wait-log sees both), until the app exits and, when
# STAY_FOR is set, the service's log has a line matching it.
cage() {
    name=$1
    steps=$2
    shift 2
    target/debug/wl-inject --size 480x800 --log "$t/$name.log" --script "$steps" -- \
        sh -c 'tail -n 0 -F "$1" 2> /dev/null &
            tp=$!
            log=$1 stay=$2 rt=$3 d=$4
            shift 4
            WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$rt" \
                "$d" run --framework target/framework -J-Ddroiduin.density=1 "$@"
            i=0
            while [ -n "$stay" ] && ! grep -q -- "$stay" "$log" 2> /dev/null && [ $i -lt 300 ]; do
                sleep 0.1
                i=$((i + 1))
            done
            [ -z "$stay" ] || sleep 3
            kill $tp' \
        sh "$plog" "${STAY_FOR:-}" "$rt" "$PWD/$d" "$@" || {
        echo "FAIL: $name: wl-inject failed; log:" >&2
        grep -v '\[INFO\]' "$t/$name.log" >&2 || true
        fail=1
    }
}
mkdir -p "$DROIDUIN_ROOT/log"
touch "$plog"

# The form's fields at density 1: username [0,200][400,248], password [0,248][400,296], Sign
# in [0,296][400,344] (the window's top 56 px are under its caption bar). The picker (48 px
# rows) and the save prompt are desktop windows of the service's process, which cage
# maximizes over the output (a desktop's compositor floats them at their own size).
username="200 224"
password="200 272"
sign_in="200 320"
row1="240 24"
row2="240 72"
save="411 216"

# 1. No service chosen: no autofill.
cat > "$t/steps-off" << 'STEPS'
wait-log "^D/Login: autofill enabled false" 60000
wait 1000
key Escape
wait-exit 30000
STEPS
cage off "$t/steps-off" com.example.autofill.login
check "no service: off" "D/Login: autofill enabled false" \
    "$(grep -e '^D/Login: autofill' "$t/off.log")"
check "no service: no session" "" \
    "$(grep -e 'AutofillManager' -e 'AfProvider' "$t/off.log" || true)"

# 2. The service asks to be chosen; OK in Droiduin's dialog.
cat > "$t/steps-choose" << 'STEPS'
wait-log "^I/SystemDialog: showing .Fixture Vault: autofill." 60000
wait 600
key Tab
key Return
wait-log "^D/AfProvider: set service result" 30000
wait-exit 30000
STEPS
cage choose "$t/steps-choose" com.example.autofill.provider
check "service chosen" "D/AfProvider: supported true enabled false
D/AfProvider: foreground: autofill off
D/AfProvider: start
D/AfProvider: resume
D/AfProvider: pause
D/AfProvider: background
D/AfProvider: stop
D/AfProvider: restart
D/AfProvider: foreground: autofill on
D/AfProvider: start
D/AfProvider: set service result -1 enabled true component ComponentInfo{com.example.autofill.provider/com.example.autofill.provider.legacy.VaultService}
D/AfProvider: resume
D/AfProvider: pause
D/AfProvider: background
D/AfProvider: stop" \
    "$(grep '^D/AfProvider: ' "$t/choose.log")"
check "setting" 'autofill_service = "com.example.autofill.provider/com.example.autofill.provider.legacy.VaultService"' \
    "$(grep '^autofill_service' "$DROIDUIN_ROOT/data/system/settings.toml")"

# 3. Fill alice, then bob behind the unlock, then change the password and save.
cat > "$t/steps-fill" << STEPS
wait-log "^I/Window: First frame on screen" 60000
click $username
wait-log "^D/AfProvider: fill request from com.example.autofill.login/.LoginActivity" 60000
wait-log "^D/Login: autofill event username shown" 20000
wait 800
screenshot $t/picker.png
click $row1
wait-log "^D/Login: password=alice-pass" 20000
# The picker's window goes; a move gives the app's window the pointer again.
wait 1000
move 460 600
wait 200
click $password
wait-log "^D/Login: autofill event password shown" 20000
wait 800
click $row2
wait-log "^D/AfProvider: unlock dataset" 20000
wait-log "^D/Login: password=bob-pass" 20000
wait 1000
move 460 600
wait 200
key x
wait-log "^D/Login: password=bob-passx" 20000
click $sign_in
wait-log "^I/SaveUi: Showing the save prompt" 20000
wait 800
screenshot $t/save.png
click $save
wait-log "^D/AfProvider: save from" 20000
wait 1500
screenshot $t/saved.png
# The prompt went with the answer (the app had finished: nothing is left on screen).
expect-pixel $save #000000 0
STEPS
STAY_FOR="^D/AfProvider: save from" cage fill "$t/steps-fill" com.example.autofill.login
check "fill: requests, unlock, save" "D/AfProvider: connected
D/AfProvider: fill request from com.example.autofill.login/.LoginActivity username true password true contexts 1 state null typed password visible false
D/AfProvider: unlock dataset for com.example.autofill.login state yes
D/AfProvider: save from com.example.autofill.login username bob password bob-passx state yes datasets [alice, bob]" \
    "$(grep -e '^D/AfProvider: \(connected\|fill\|unlock\|save\)' "$t/fill.log")"
check "fill: the form" "D/Login: autofill enabled true
D/Login: focus username true
D/Login: autofill event username shown
D/Login: autofill event username hidden
D/Login: username=alice
D/Login: password=alice-pass
D/Login: focus username false
D/Login: focus password true
D/Login: autofill event password shown
D/Login: autofill event password hidden
D/Login: username=bob
D/Login: password=bob-pass
D/Login: password=bob-passx
D/Login: sign in" "$(grep -e '^D/Login: ' "$t/fill.log")"
# (Its height follows the fonts' metrics.)
check "fill: the save prompt" \
    "I/SaveUi: Showing the save prompt: Save password and username to Fixture Vault?" \
    "$(grep -e '^I/SaveUi: Showing' "$t/fill.log" | sed 's/ in [0-9]*x[0-9]* px//')"

# The service's process (started for phase 3's cage) would draw on that cage's display.
$d stop com.example.autofill.provider > /dev/null 2>&1 || true

# 4. The whole response behind the unlock; the app's own text in the password field (not from
# its resources) stays out of the request; leaving with carol's values as filled asks no save.
cat > "$t/steps-locked" << STEPS
wait-log "^I/Window: First frame on screen" 60000
click $username
wait-log "^D/AfProvider: fill request from com.example.autofill.login/.LockedActivity" 60000
wait-log "^D/Login: autofill event username shown" 20000
wait 800
click $row1
wait-log "^D/AfProvider: unlock response" 20000
wait-log "^I/AutofillSession: Authenticated: a new response" 20000
wait 1500
click $row1
wait-log "^D/Login: password=carol-pass" 20000
wait 1000
move 460 600
wait 200
click $sign_in
wait-log "^I/AutofillSession: Not saving" 20000
STEPS
STAY_FOR="^I/AutofillSession: Not saving" cage locked "$t/steps-locked" \
    com.example.autofill.login --component com.example.autofill.login.LockedActivity
check "locked: requests and unlock" "D/AfProvider: fill request from com.example.autofill.login/.LockedActivity username true password true contexts 1 state null typed password visible false
D/AfProvider: unlock response for com.example.autofill.login state yes" \
    "$(grep -e '^D/AfProvider: \(fill\|unlock\|save\)' "$t/locked.log")"
check "locked: filled, nothing to save" "D/Login: username=carol
D/Login: password=carol-pass
I/AutofillSession: Not saving: nothing changed" \
    "$(grep -e '^D/Login: username=c' -e '^D/Login: password=c' -e '^I/AutofillSession: Not saving' \
        "$t/locked.log")"

$d stop com.example.autofill.provider > /dev/null 2>&1 || true

# 5. Compose-style virtual fields: same geometry as the form.
cat > "$t/steps-virtual" << STEPS
wait-log "^I/Window: First frame on screen" 60000
click $username
wait-log "^D/AfProvider: fill request from com.example.autofill.login/.VirtualActivity" 60000
wait-log "^D/Login: autofill event username shown" 20000
wait 800
screenshot $t/virtual-picker.png
click $row1
wait-log "^D/Login: password=alice-pass" 20000
wait 1000
move 460 600
wait 200
click $sign_in
wait-log "^I/AutofillSession: Not saving" 20000
STEPS
STAY_FOR="^I/AutofillSession: Not saving" cage virtual "$t/steps-virtual" \
    com.example.autofill.login --component com.example.autofill.login.VirtualActivity
check "virtual: the request" "D/AfProvider: fill request from com.example.autofill.login/.VirtualActivity username true password true contexts 1 state null typed password visible false" \
    "$(grep -e '^D/AfProvider: \(fill\|unlock\|save\)' "$t/virtual.log")"
check "virtual: the form" "D/Login: autofill enabled true
D/Login: focus username true
D/Login: autofill event username shown
D/Login: autofill event username hidden
D/Login: username=alice
D/Login: password=alice-pass
D/Login: sign in" "$(grep -e '^D/Login: ' "$t/virtual.log")"

# 6. Render scale 2 (both apps; the form's dp, so its clicks, stay): a fresh service process,
# started in the background without any window of its own, lays the picker out at the
# display's density, twice phase 3's px, not at its process's 160 dpi default.
$d stop com.example.autofill.provider > /dev/null 2>&1 || true
sed -i 's/^\[droiduin\]$/[droiduin]\nrender_scale = "2"/' "$DROIDUIN_ROOT/data/system/settings.toml"
cat > "$t/steps-scaled" << STEPS
wait-log "^I/Window: First frame on screen" 60000
click $username
wait-log "^D/Login: autofill event username shown" 60000
wait 800
screenshot $t/scaled-picker.png
click $row1
wait-log "^D/Login: password=alice-pass" 20000
wait 1000
move 460 600
wait 200
click $sign_in
wait-log "^I/AutofillSession: Not saving" 20000
STEPS
STAY_FOR="^I/AutofillSession: Not saving" cage scaled "$t/steps-scaled" com.example.autofill.login
size() { sed -n 's/^I\/FillUi: Showing 2 datasets in \([0-9]*x[0-9]*\) px.*/\1/p' "$1" | head -n 1; }
s1=$(size "$t/fill.log")
w1=${s1%x*}
h1=${s1#*x}
check "scaled: picker twice the px of density 1 ($s1)" "$((w1 * 2))x$((h1 * 2))" \
    "$(size "$t/scaled.log")"
check "scaled: the form" "D/Login: username=alice
D/Login: password=alice-pass" \
    "$(grep -e '^D/Login: username=' -e '^D/Login: password=' "$t/scaled.log")"

if [ "$fail" -ne 0 ]; then
    echo "autofill: FAILED" >&2
    exit 1
fi
echo "autofill: ok"
