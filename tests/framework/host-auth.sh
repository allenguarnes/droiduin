#!/bin/sh
# KeyguardManager.createConfirmDeviceCredentialIntent end to end, with the host-auth test APK
# (tests/apks/host-auth) and a fake polkit or fprintd on a private bus (DROIDUIN_AUTH_BUS):
#  1. Without polkit the device is not secure, and there is no intent.
#  2. With it, startActivityForResult asks polkit off the main thread: the app is paused
#     meanwhile, and gets RESULT_OK when the user authenticated, RESULT_CANCELED when they
#     dismissed the prompt or failed, before it resumes. Polkit is asked for Droiduin's own
#     action (packaging/com.droiduin.policy).
#  3. A polkit without that action is asked for org.freedesktop.policykit.exec instead.
#  4. Keystore keys that need user authentication: refused without polkit; with it, one with a
#     validity duration works once the credential is confirmed, and one without only for the
#     operation BiometricPrompt authenticated.
#  5. The package manager has FEATURE_FINGERPRINT with an fprintd that has an enrolled finger,
#     and not without fprintd; asking it never claims the reader.
# HostAuthTest and AuthKeystoreTest (tests/framework/units.sh) cover the managers and the keys
# without a runtime, and crates/droiduin/src/host_auth.rs polkit's and fprintd's answers. Skips
# without dbus-daemon or python3.
set -eu
cd "$(dirname "$0")/../.."
for tool in dbus-daemon python3; do
    command -v $tool > /dev/null || { echo "skip: host-auth (no $tool)"; exit 0; }
done
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
unset WAYLAND_DISPLAY DISPLAY DROIDUIN_AUTH_BUS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/host-auth/build.sh > /dev/null
sh tests/build.sh -p droiduin

t=$PWD/target/framework-tests/host-auth
rm -rf "$t" && mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$t/no-bus"
# A short path of the test's own: socket paths under it must fit in sun_path (the gate
# gives each step its own).
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/dauth.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
bus=$XDG_RUNTIME_DIR/auth-bus
daemon=
polkit=
cleanup() {
    for p in $polkit $daemon; do
        kill "$p" 2> /dev/null || true
        wait "$p" 2> /dev/null || true
    done
    rm -f "$bus"
    [ -z "$rt" ] || rm -rf "$rt"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
fail() {
    echo "FAIL: $*" >&2
    for f in "$t"/*.log; do sed "s|^|  ${f##*/}: |" "$f" >&2; done
    exit 1
}
wait_for() { # wait_for <what> <command...>: up to 10 s
    what=$1
    shift
    i=0
    until "$@" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 100 ] || fail "no $what"
        sleep 0.1
    done
}

# The fake polkit: polkit.py <bus socket> <known|unknown>. Whether it knows Droiduin's action.
# With "finger" it is an fprintd whose reader has an enrolled finger instead, and prints each
# method called.
# The user authenticates at the first prompt, dismisses the second, fails the third and
# authenticates at the fourth, each after a second. Prints "ready", then every check: its action and flags.
cat > "$t/polkit.py" << 'PY'
import os, socket, struct, sys, time

OURS = b"com.droiduin.authenticate"
FAILED = "org.freedesktop.PolicyKit1.Error.Failed"
# authorized, challenge, a detail
PROMPTS = [(1, 0, "x"), (0, 0, "polkit.dismissed"), (0, 0, "x"), (1, 0, "x")]


def pad(b, n):
    return b + bytes(-len(b) % n)


def string(s):
    return struct.pack("<I", len(s)) + s.encode() + b"\0"


def message(kind, serial, fields, signature="", body=b""):
    """fields: (code, type, value); types s, o and u."""
    if signature:
        fields = fields + [(8, "g", signature)]
    header = b""
    for code, kind_of, value in fields:
        header = pad(header, 8) + bytes([code, 1]) + kind_of.encode() + b"\0"
        if kind_of == "g":
            header += bytes([len(value)]) + value.encode() + b"\0"
        else:
            header = pad(header, 4)
            header += struct.pack("<I", value) if kind_of == "u" else string(value)
    start = struct.pack("<cBBBIII", b"l", kind, 1, 1, len(body), serial, len(header))
    return pad(start + header, 8) + body


def receive(stream):
    """The next message: its type, serial, string fields by code, and body."""
    start = stream.read(16)
    if len(start) < 16:
        sys.exit()
    _, kind, _, _, body, serial, length = struct.unpack("<cBBBIII", start)
    header = stream.read(length + -length % 8)
    fields, at = {}, 0
    while at < length:
        at += -at % 8
        code, kind_of = header[at], header[at + 2 : at + 3]
        at += 4
        if kind_of == b"g":
            at += header[at] + 2
        else:
            at += 4
            if kind_of in b"so":
                size = struct.unpack_from("<I", header, at - 4)[0]
                fields[code] = header[at : at + size].decode()
                at += size + 1
    return kind, serial, fields, stream.read(body)


def authorization(authorized, challenge, detail):
    """(bba{ss}) with one detail."""
    entry = pad(string(detail), 4) + string("1")
    return struct.pack("<IIII", authorized, challenge, len(entry), 0) + entry


bus = socket.socket(socket.AF_UNIX)
bus.connect(sys.argv[1])
known = sys.argv[2] == "known"
finger = sys.argv[2] == "finger"
stream = bus.makefile("rb")
bus.sendall(b"\0AUTH EXTERNAL " + str(os.getuid()).encode().hex().encode() + b"\r\n")
assert stream.readline().startswith(b"OK")
bus.sendall(b"BEGIN\r\n")


def driver(serial, member, signature="", body=b""):
    name = "org.freedesktop.DBus"
    fields = [(1, "o", "/org/freedesktop/DBus"), (2, "s", name), (3, "s", member), (6, "s", name)]
    bus.sendall(message(1, serial, fields, signature, body))
    while True:
        kind, _, _, _ = receive(stream)
        if kind in (2, 3):
            assert kind == 2, member
            return


driver(1, "Hello")
name = "net.reactivated.Fprint" if finger else "org.freedesktop.PolicyKit1"
driver(2, "RequestName", "su", pad(string(name), 4) + struct.pack("<I", 0))
print("ready", flush=True)
serial, prompts = 2, iter(PROMPTS)
while True:
    kind, call, fields, body = receive(stream)
    if kind != 1:
        continue
    serial += 1
    to = [(5, "u", call), (6, "s", fields[7])]
    if finger:
        print(fields[3], flush=True)
        if fields[3] == "GetDefaultDevice":
            bus.sendall(message(2, serial, to, "o", string("/reader")))
        elif fields[3] == "ListEnrolledFingers":
            names = string("right-index-finger")
            bus.sendall(message(2, serial, to, "as", struct.pack("<I", len(names)) + names))
        else:
            bus.sendall(message(2, serial, to))
        continue
    if fields[3] != "CheckAuthorization":
        bus.sendall(message(2, serial, to))
        continue
    ours = OURS in body
    # The arguments end with the flags and an empty string.
    flags = struct.unpack("<I", body[-9:-5])[0]
    action = OURS.decode() if ours else "org.freedesktop.policykit.exec"
    assert action.encode() in body
    print(action, flags, flush=True)
    if ours and not known:
        text = string(f"Action {action} is not registered")
        bus.sendall(message(3, serial, to + [(4, "s", FAILED)], "s", text))
        continue
    answer = (0, 1, "x")
    if flags:
        time.sleep(1)
        answer = next(prompts)
    bus.sendall(message(2, serial, to, "(bba{ss})", authorization(*answer)))
PY

d=$PWD/target/debug/droiduin
"$d" install --framework target/framework tests/apks/host-auth/build/host-auth.apk \
    > "$t/install.log" 2>&1 || fail "install"

run() { # run <log>: runs the app to its end; its lines in $got
    timeout 120 "$d" run --framework target/framework -J-Ddroiduin.headless=1 \
        com.example.hostauth > "$t/$1.log" 2>&1 || fail "$1: the app failed"
    got=$(sed -n 's/^D\/HostAuth: //p' "$t/$1.log")
    keys=$(sed -n 's/^D\/HostAuthKeys: //p' "$t/$1.log")
    features=$(sed -n 's/^D\/HostAuthFeatures: //p' "$t/$1.log")
}
check() { # check <name> <want> <got>
    [ "$2" = "$3" ] || fail "$1: want
$2
got
$3"
}

# --- 1. no polkit ---------------------------------------------------------------------------
run insecure
check "without polkit" "secure false
no intent" "$got"
check "keys without polkit" "timed refused IllegalStateException
per use refused IllegalStateException" "$keys"
check "features without fprintd" "fingerprint false listed false" "$features"

# --- 2. and 3. polkit with and without Droiduin's action --------------------------------------
dbus-daemon --config-file=tests/hub/bus.conf --address="unix:path=$bus" --nofork \
    > "$t/bus.log" 2>&1 &
daemon=$!
wait_for "bus" test -S "$bus"
export DROIDUIN_AUTH_BUS="unix:path=$bus"
for policy in known unknown; do
    python3 "$t/polkit.py" "$bus" $policy > "$t/polkit-$policy.log" 2>&1 &
    polkit=$!
    wait_for "fake polkit" grep -q '^ready$' "$t/polkit-$policy.log"
    run $policy
    check "$policy: results" "secure true
resume
pause
main loop runs
result 1 ok data=null main=true
resume
pause
main loop runs
result 2 canceled data=null main=true
resume
pause
main loop runs
result 3 canceled data=null main=true" "$(echo "$got" | sed '/^result 3/q')"
    check "$policy: features" "fingerprint false listed false" "$features"
    check "$policy: keys" "timed created true 60
per use created true 0
timed before UserNotAuthenticatedException
per use before IllegalBlockSizeException < UserNotAuthenticatedException
timed after ok
per use after another authentication IllegalBlockSizeException < UserNotAuthenticatedException
prompt succeeded 1
per use authenticated ok
per use again SignatureException < UserNotAuthenticatedException" "$keys"
    kill $polkit
    wait $polkit 2> /dev/null || true
    polkit=
    case $policy in
    known) want="com.droiduin.authenticate 1" ;;
    unknown) want="org.freedesktop.policykit.exec 1" ;;
    esac
    check "$policy: prompts" "$want
$want
$want
$want" "$(grep ' 1$' "$t/polkit-$policy.log")"
done
if grep -q policykit.exec "$t/polkit-known.log"; then
    fail "the fallback action was checked although polkit knows Droiduin's"
fi

# --- 5. fprintd with an enrolled finger, and no polkit ------------------------------------------
python3 "$t/polkit.py" "$bus" finger > "$t/fprintd.log" 2>&1 &
polkit=$!
wait_for "fake fprintd" grep -q '^ready$' "$t/fprintd.log"
run finger
check "with a finger" "secure false
no intent" "$got"
check "features with a finger" "fingerprint true listed true" "$features"
check "fprintd's calls" "GetDefaultDevice
ListEnrolledFingers
ready" "$(sort -u "$t/fprintd.log")"
echo "ok: host-auth (no credential, authenticated, dismissed, failed, both polkit actions, keys, fingerprint feature)"
