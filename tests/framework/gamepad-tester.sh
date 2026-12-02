#!/bin/sh
# Light check of the Gamepad Tester app (tests/apks/gamepad-tester) under tools/wl-inject's
# headless cage, with a fake Xbox pad through the test hook DROIDUIN_TEST_GAMEPADS (see
# tests/framework/gamepad.sh): it lists the pad, and in its live view (the default) logs the
# left stick and a held A, consumed (no fallback DPAD keys); the screenshot
# target/framework-tests/gamepad-tester/live.png shows the stick dot moved and A lit.
set -eu
cd "$(dirname "$0")/../.."
ulimit -c 0
export DROIDUIN_HOST=none
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/gamepad-tester/build.sh > /dev/null 2>&1
sh tests/build.sh -p droiduin -p wl-inject

root=$PWD/target/framework-tests/gamepad-tester
rm -rf "$root" && mkdir -p "$root/dev"
log=$root/app.log
dev=$root/dev
cat > "$dev/event0.caps" <<'CAPS'
name Microsoft X-Box 360 pad
id 3 45e 28e 114
key 130 131 133 134 136 137 13a 13b 13c 13d 13e
abs 0 -32768 32767 16 128 0
abs 1 -32768 32767 16 128 0
abs 2 0 255 0 0 0
abs 3 -32768 32767 16 128 0
abs 4 -32768 32767 16 128 0
abs 5 0 255 0 0 0
abs 10 -1 1 0 0 0
abs 11 -1 1 0 0 0
CAPS
mkfifo "$dev/event0"
exec 3<> "$dev/event0"

# ev <type> <code> <value>...: writes evdev events to the pad.
ev() {
    python3 -I -c '
import struct, sys
with open(sys.argv[1], "wb") as f:
    a = sys.argv[2:]
    f.write(b"".join(struct.pack("qqHHi", 0, 0, int(a[i]), int(a[i + 1], 0), int(a[i + 2]))
                     for i in range(0, len(a), 3)))
' "$dev/event0" "$@"
}

t='^D/GamepadTester: '
cat > "$root/steps" <<STEPS
wait-log "${t}motion ACTION_MOVE X=1.000 .*device=" 60000
wait-log "${t}key down KEYCODE_BUTTON_A " 10000
wait 700
screenshot $root/live.png
STEPS
DROIDUIN_TEST_GAMEPADS=$dev target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    tests/apks/gamepad-tester/build/gamepad-tester.apk &
pid=$!
trap 'kill "$pid" 2> /dev/null || true' EXIT

n=0
until grep -q "^I/Window: First frame on screen" "$log" 2> /dev/null; do
    n=$((n + 1))
    if [ "$n" -gt 1200 ] || ! kill -0 "$pid" 2> /dev/null; then
        echo "FAIL: no first frame; app log:" >&2
        cat "$log" >&2 || true
        exit 1
    fi
    sleep 0.1
done
sleep 1
# Left stick fully right, then A held (until the screenshot is taken and the run ends).
ev 3 0 32767 0 0 0
ev 1 0x130 1 0 0 0

status=0
wait "$pid" || status=$?
exec 3>&-
# Consumed in live view: the stick and A make no fallback D-pad keys.
if [ "$status" -ne 0 ] || grep -q "${t}key .*KEYCODE_DPAD_" "$log"; then
    echo "FAIL: wl-inject exited $status, or a fallback reached the tester; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
fi
echo "gamepad-tester: ok ($root/live.png)"
