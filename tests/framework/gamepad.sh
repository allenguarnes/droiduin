#!/bin/sh
# End-to-end game controller test, under tools/wl-inject's headless cage. There is no
# controller on test machines, and a uinput one would reach the desktop session, so the
# controllers are FIFOs in a directory the test hook DROIDUIN_TEST_GAMEPADS stands in for
# /dev/input (each with its caps as <node>.caps text, which stand in for sysfs and the node's
# ioctls), read through the sandbox host as real nodes are. The gamepad test APK logs what it
# gets; the script writes evdev events and waits for each answer in the log:
# - the Xbox pad present at start is listed (sources, ids, controller number, ranges with the
#   Xbox layout's flat, hasKeys); a keyboard-like node beside it never is;
# - BUTTON_A, unhandled, falls back to DPAD_CENTER: the first leaves touch mode, the second
#   clicks the focused Button;
# - axes make one joystick motion per SYN_REPORT, scaled; unhandled, the stick and hat make
#   DPAD_RIGHT (FLAG_FALLBACK) until they return;
# - a DualSense plugged in later is announced to the listener with its own layout (its west
#   button is BUTTON_X) and controller number 2; a held button repeats;
# - unplugging the Xbox pad with L1 held releases it, canceled, then announces the removal;
# - rumble: the Xbox pad (FF_RUMBLE) has vibrators 0 and 1 with amplitude control, the
#   DualSense (no force feedback here) none; a one-shot plays at the default amplitude for its
#   duration then stops, a waveform steps through its on and off steps and repeats until its
#   vibrator cancels it, and unplugging a rumbling pad stops it (the test hook logs the
#   device requests instead of making them);
# - START (handled by the app) finishes it, and the app and cage exit 0.
set -eu
cd "$(dirname "$0")/../.."
ulimit -c 0
# Detailed logs: the natives' game controller lines are diagnostic ones.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/gamepad/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/gamepad
rm -rf "$root" && mkdir -p "$root/dev"
log=$root/app.log
dev=$PWD/$root/dev

# An Xbox 360 pad as xpad reports it, and a keyboard (never to be opened).
cat > "$dev/event0.caps" <<'EOF'
name Microsoft X-Box 360 pad
uniq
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
ff 50 51 58 59 5a 60
EOF
cat > "$dev/event5.caps" <<'EOF'
name Keyboard with a joystick
id 3 1 1 1
key 1 1e 1f 130
abs 0 0 255 0 0 0
EOF
mkfifo "$dev/event0" "$dev/event5"
# Each FIFO stays open read-write here, so the app's reads never see its end until unplugged.
exec 3<> "$dev/event0" 5<> "$dev/event5"

# ev <node> <type> <code> <value>...: writes evdev events (time 0: the reader stamps them).
ev() {
    node=$1
    shift
    python3 -I -c '
import struct, sys
with open(sys.argv[1], "wb") as f:
    a = sys.argv[2:]
    f.write(b"".join(struct.pack("qqHHi", 0, 0, int(a[i]), int(a[i + 1], 0), int(a[i + 2]))
                     for i in range(0, len(a), 3)))
' "$dev/$node" "$@"
}
EV_SYN=0 EV_KEY=1 EV_ABS=3

# await <regex> [count]: waits up to 30 s for a log line (or count of them).
await() {
    n=0
    until c=$(grep -c "$1" "$log" 2> /dev/null); [ "${c:-0}" -ge "${2:-1}" ]; do
        n=$((n + 1))
        if [ "$n" -gt 300 ] || ! kill -0 "$pid" 2> /dev/null; then
            echo "FAIL: no log line matches $1; app log:" >&2
            grep -v '\[INFO\]' "$log" >&2 || true
            exit 1
        fi
        sleep 0.1
    done
}

cat > "$root/steps" <<'EOF'
wait-log "^D/Gamepad: done$" 120000
wait-exit 30000
EOF
DROIDUIN_TEST_GAMEPADS=$dev target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 tests/apks/gamepad/build/gamepad.apk &
pid=$!
# Any failure stops the app run (this script's own child only).
trap 'kill "$pid" 2> /dev/null || true' EXIT

await "^I/Window: First frame on screen"
await "^D/Gamepad: listed$"
x='flat=0.1250 fuzz=0.00049'
await "^D/Gamepad: device 1 name=Microsoft X-Box 360 pad sources=0x1000511 vendor=0x45e product=0x28e number=1 external=true keyboard=1 descriptor=40 hasKeys=\[true, false, false\] ranges=AXIS_X\[-1.000,1.000 $x\] AXIS_Y\[-1.000,1.000 $x\] AXIS_LTRIGGER\[0.000,1.000 flat=0.0000 fuzz=0.00000\] AXIS_BRAKE\[0.000,1.000 flat=0.0000 fuzz=0.00000\] AXIS_Z\[-1.000,1.000 $x\] AXIS_RZ"
await "^D/Gamepad: device 1 .* vibrators=\[0, 1\] amplitude=true$"

# BUTTON_A twice: the first fallback DPAD_CENTER leaves touch mode, the second clicks.
for _ in 1 2; do
    ev event0 $EV_KEY 0x130 1 $EV_SYN 0 0
    ev event0 $EV_KEY 0x130 0 $EV_SYN 0 0
done
await "^D/Gamepad: key down KEYCODE_BUTTON_A device=1 source=0x501 repeat=0 flags=0x0$"
await "^D/Gamepad: key up KEYCODE_BUTTON_A device=1 source=0x501 repeat=0 flags=0x0$"
await "^D/Gamepad: click$"

# Stick right, hat right, left trigger in: one motion; then back to rest.
ev event0 $EV_ABS 0 32767 $EV_ABS 0x10 1 $EV_ABS 2 255 $EV_SYN 0 0
await "^D/Gamepad: motion device=1 x=1.000 y=0.000 z=0.000 rz=0.000 hatx=1.000 haty=0.000 ltrigger=1.000 brake=1.000 rtrigger=0.000 gas=0.000$"
await "^D/Gamepad: key down KEYCODE_DPAD_RIGHT device=1 source=0x1000010 repeat=0 flags=0x400$"
ev event0 $EV_ABS 0 0 $EV_ABS 0x10 0 $EV_ABS 2 0 $EV_SYN 0 0
await "^D/Gamepad: motion device=1 x=0.000 y=0.000 z=0.000 rz=0.000 hatx=0.000 haty=0.000 ltrigger=0.000 brake=0.000"
await "^D/Gamepad: key up KEYCODE_DPAD_RIGHT device=1 source=0x1000010 repeat=0 flags=0x400$"

# A DualSense plugged in: made under another name, then moved in, as udev's node appears.
cat > "$dev/event1.caps" <<'EOF'
name DualSense Wireless Controller
uniq 00:11:22:33:44:55
id 3 54c ce6 8111
key 130 131 133 134 136 137 138 139 13a 13b 13c 13d 13e
abs 0 0 255 0 0 0
abs 1 0 255 0 0 0
abs 2 0 255 0 0 0
abs 3 0 255 0 0 0
abs 4 0 255 0 0 0
abs 5 0 255 0 0 0
abs 10 -1 1 0 0 0
abs 11 -1 1 0 0 0
EOF
mkfifo "$dev/pad1"
exec 4<> "$dev/pad1"
mv "$dev/pad1" "$dev/event1"
await "^D/Gamepad: added 2 name=DualSense Wireless Controller sources=0x1000511 vendor=0x54c product=0xce6 number=2 "
await "^D/Gamepad: added 2 .* vibrators=\[\] amplitude=false$"
ev event1 $EV_KEY 0x134 1 $EV_SYN 0 0
ev event1 $EV_KEY 0x134 0 $EV_SYN 0 0
await "^D/Gamepad: key down KEYCODE_BUTTON_X device=2 source=0x501 repeat=0 flags=0x0$"
# A held button repeats, as keyboard keys do.
ev event1 $EV_KEY 0x136 1 $EV_SYN 0 0
await "^D/Gamepad: key down KEYCODE_BUTTON_L1 device=2 source=0x501 repeat=1 flags=0x80$"
ev event1 $EV_KEY 0x136 0 $EV_SYN 0 0
await "^D/Gamepad: key up KEYCODE_BUTTON_L1 device=2 "

# Rumble. A one-shot at the default amplitude (192 << 8) for 400 ms, then stopped and removed.
r='^I/droiduin: game controller 1 rumble'
ev event0 $EV_KEY 0x13d 1 $EV_SYN 0 0 $EV_KEY 0x13d 0 $EV_SYN 0 0
await "^D/Gamepad: vibrate one-shot$"
await "$r play strong=49152 weak=49152 ms=400$"
await "$r stop$"
await "$r remove$"
# A waveform: 100 ms at 51 (51 << 8), off 50 ms, 300 ms at 255; again from the 100 ms step,
# until Y cancels it.
ev event0 $EV_KEY 0x13e 1 $EV_SYN 0 0 $EV_KEY 0x13e 0 $EV_SYN 0 0
await "^D/Gamepad: vibrate waveform$"
await "$r play strong=13056 weak=13056 ms=100$"
await "$r play strong=65280 weak=65280 ms=300$"
await "$r play strong=13056 weak=13056 ms=100$" 2
ev event0 $EV_KEY 0x134 1 $EV_SYN 0 0 $EV_KEY 0x134 0 $EV_SYN 0 0
await "^D/Gamepad: vibrate cancel$"
await "$r remove$" 2
plays=$(grep -c "$r play" "$log")
sleep 0.5
if [ "$(grep -c "$r play" "$log")" -ne "$plays" ]; then
    echo "FAIL: the waveform played on after its cancel; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2
    exit 1
fi
# The waveform again, unplugged below while it plays: stopped and removed.
ev event0 $EV_KEY 0x13e 1 $EV_SYN 0 0 $EV_KEY 0x13e 0 $EV_SYN 0 0
await "^D/Gamepad: vibrate waveform$" 2
await "$r play strong=13056 weak=13056 ms=100$" 3

# Unplugging the Xbox pad with L1 held.
ev event0 $EV_KEY 0x136 1 $EV_SYN 0 0
await "^D/Gamepad: key down KEYCODE_BUTTON_L1 device=1 source=0x501 repeat=0 flags=0x0$"
exec 3>&-
rm "$dev/event0"
await "^D/Gamepad: key up KEYCODE_BUTTON_L1 device=1 source=0x501 repeat=0 flags=0x20$"
await "^D/Gamepad: removed 1 true$"
await "$r remove$" 3

ev event1 $EV_KEY 0x13b 1 $EV_SYN 0 0
status=0
wait "$pid" || status=$?
exec 4>&- 5>&-
if [ "$status" -ne 0 ]; then
    echo "FAIL: wl-inject exited $status; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
fi
# The keyboard-like node was never opened, nor listed.
if grep -q "Keyboard with a joystick" "$log"; then
    echo "FAIL: a keyboard node reached the app; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2
    exit 1
fi
echo "gamepad: ok"
