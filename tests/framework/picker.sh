#!/bin/sh
# End-to-end picture picks (ACTION_PICK) with tests/apks/picker-a (asks for a picture, then
# reads what came back) and picker-b (a gallery: its picker answers with a picture of its own
# provider, which is not exported), headless and sandboxed, with a fake xdg-desktop-portal
# FileChooser (crates/dbus-lite/examples/fake_file_chooser) on a private D-Bus bus
# (tests/hub/bus.conf) that DROIDUIN_PORTAL_BUS names, and a runtime dir of the test's own
# (the broker's socket). Checks:
# - an implicit ACTION_PICK of image/* opens the desktop's chooser with that filter, also
#   when no installed app handles it, and video/* by its MediaStore collection as data; the
#   caller gets RESULT_OK and reads the picked file;
# - with picker-b installed, the implicit pick still opens the desktop's chooser (the
#   default);
# - with picker-b chosen to pick (droiduin.picker_app, the Hub's setting), the implicit pick
#   goes to picker-b's picker and the caller reads its picture; with an app chosen that is not
#   installed, to the desktop's chooser;
# - picker-b's picker started by name, in another app: the caller gets its result and reads
#   the picture through the result's URI grant (picker-b's process has exited by then, and
#   its provider is started for the read).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/picker-a/build.sh > /dev/null
sh tests/apks/picker-b/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system
sh tests/build.sh -p dbus-lite --example fake_file_chooser

t=$PWD/target/framework-tests/picker
rm -rf "$t"
h=$t/home
mkdir -p "$h/Pictures" "$h/Movies"
printf '\211PNG a cat' > "$h/Pictures/cat.png"
printf 'ftyp a clip' > "$h/Movies/clip.mp4"
answers=$t/answers
: > "$answers"
# A short path of the test's own: socket paths under it must fit in sun_path (the gate
# gives each step its own).
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/dpick.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
bus=$XDG_RUNTIME_DIR/picker-bus
dbus-daemon --config-file=tests/hub/bus.conf --address="unix:path=$bus" --nofork \
    > /dev/null 2>&1 &
daemon=$!
fake=
trap 'kill $daemon $fake 2>/dev/null || true; rm -f "$bus"; [ -z "$rt" ] || rm -rf "$rt"' EXIT
for _ in $(seq 50); do [ -S "$bus" ] && break; sleep 0.1; done
target/debug/examples/fake_file_chooser "unix:path=$bus" "$answers" > "$t/portal.log" &
fake=$!
for _ in $(seq 50); do grep -q ready "$t/portal.log" 2>/dev/null && break; sleep 0.1; done

export HOME="$h" XDG_DATA_HOME="$t/xdg-data" DROIDUIN_ROOT="$t/prefix"
export DROIDUIN_PORTAL_BUS="unix:path=$bus" DBUS_SESSION_BUS_ADDRESS="unix:path=$bus"
unset XDG_CONFIG_HOME
d=target/debug/droiduin
$d install --framework target/framework tests/apks/picker-a/build/picker-a.apk > /dev/null 2>&1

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
# pick <name> <extra>...: runs picker-a once, prints its PickerA line
pick() {
    name=$1
    shift
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.picker.a --component com.example.picker.a.MainActivity "$@" \
        > "$t/run-$name.log" 2>&1 || {
        echo "FAIL: droiduin run ($name) exited nonzero:" >&2
        cat "$t/run-$name.log" >&2
        exit 1
    }
    grep '^D/PickerA: ' "$t/run-$name.log" | sed 's/^D\/PickerA: //' || true
}
portal() { tail -n 1 "$t/portal.log"; }
shared=$DROIDUIN_ROOT/data/media/private/com.example.picker.a

echo "$h/Pictures/cat.png" > "$answers"
check "image, no app for it" "result code=-1 scheme=content type=image/png read=10 bytes .PNG a cat" \
    "$(pick image --extra 'type=image/*')"
check "image: portal call" "OpenFile title=Open file multiple=false directory=false \
filters=image/* folder=$shared" "$(portal)"

echo "$h/Movies/clip.mp4" > "$answers"
check "video by its collection" "result code=-1 scheme=content type=video/mp4 read=11 bytes ftyp a clip" \
    "$(pick video --extra data=content://media/external/video/media)"
check "video: portal call" "OpenFile title=Open file multiple=false directory=false \
filters=video/* folder=$shared" "$(portal)"

$d install --framework target/framework tests/apks/picker-b/build/picker-b.apk > /dev/null 2>&1
echo "$h/Pictures/cat.png" > "$answers"
calls=$(grep -c '^OpenFile' "$t/portal.log")
check "image, a gallery installed" "result code=-1 scheme=content type=image/png read=10 bytes .PNG a cat" \
    "$(pick gallery --extra 'type=image/*')"
check "image, a gallery installed: the chooser" "$((calls + 1))" \
    "$(grep -c '^OpenFile' "$t/portal.log")"

# The user chose picker-b to pick for apps, then an app that is not installed.
settings=$DROIDUIN_ROOT/data/system/settings.toml
printf '[droiduin]\npicker_app = "com.example.picker.b"\n' > "$settings"
calls=$(grep -c '^OpenFile' "$t/portal.log")
check "image, the gallery chosen" \
    "result code=-1 scheme=content type=image/png read=16 bytes .PNG picked by B" \
    "$(pick chosen --extra 'type=image/*')"
check "image, the gallery chosen: its picker" \
    "I/DocumentPicker: com.example.picker.b picks for android.intent.action.PICK" \
    "$(grep -o 'I/DocumentPicker: .* picks for .*' "$t/run-chosen.log")"
check "image, the gallery chosen: no chooser" "$calls" "$(grep -c '^OpenFile' "$t/portal.log")"
printf '[droiduin]\npicker_app = "com.example.absent"\n' > "$settings"
echo "$h/Pictures/cat.png" > "$answers"
check "image, the chosen app absent" "result code=-1 scheme=content type=image/png read=10 bytes .PNG a cat" \
    "$(pick absent --extra 'type=image/*')"
check "image, the chosen app absent: the chooser" "$((calls + 1))" \
    "$(grep -c '^OpenFile' "$t/portal.log")"
rm "$settings"

check "the gallery's picker by name" \
    "result code=-1 scheme=content type=image/png read=16 bytes .PNG picked by B" \
    "$(pick named --extra 'type=image/*' \
        --extra component=com.example.picker.b/.PickActivity)"

[ "$fail" = 0 ] && echo "picker: all checks passed"
exit "$fail"
