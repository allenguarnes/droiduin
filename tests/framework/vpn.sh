#!/bin/sh
# Android VPN apps (VpnService) scoped to Droiduin's apps, with the vpn test APK
# (tests/apks/vpn) under four packages: two VPN apps (com.example.vpn, com.example.vpn2) whose
# TestVpn answers its own packets (address 10.9.0.2, route 10.9.9.0/24, DNS 10.9.9.53, search
# domain vpn.test: DNS for echo.vpn.test, UDP echo and TCP handshakes to 10.9.9.7) and two
# clients (com.example.vpnclient, com.example.vpnclient2) that probe their network. Nothing
# leaves the machine: the tunnel's traffic stays in the VPN app, and an uncovered client only
# connects a UDP socket (which sends nothing) to see its path.
#  1. Without consent, VpnService.prepare returns the confirmation intent; headless, the
#     consent dialog can't show and the result is "cancelled". In a headless cage
#     (tools/wl-inject), Droiduin's dialog (droiduin system-dialog, outside the app) shows; OK
#     stores the consent (vpn = "true" in permissions.toml), the app (paused under the
#     dialog) gets RESULT_OK, then resumes, and its VPN comes up; closing the app takes the
#     VPN down.
#  2. With consent, the VPN app prepares at once and establishes; the Builder's rules hold (host bits in a route,
#     unknown apps, allowed and disallowed lists exclusive); protect() succeeds and its own
#     sockets stay off the tunnel.
#  3. A covered client resolves through the VPN's DNS server (Droiduin's resolver asks it
#     through the tunnel) and search domain, echoes UDP (also from an unconnected socket
#     that sent to the resolver first, which the tunnel's routes still take) and connects
#     over TCP through the
#     tunnel; it sees tun0 and a VPN network (TRANSPORT_VPN, no NOT_VPN). The disallowed client sees none of it.
#     The user's IP block rules hold inside the tunnel too: with a rule for 10.9.9.7 over
#     TCP, the covered client's connection fails as no route to the host, and its UDP echo
#     still goes through.
#  4. One VPN at a time: the second VPN app's establish revokes the first (onRevoke), and now
#     covers the client the first one left out.
#  5. Taking the consent back (the hub's switch) revokes the running VPN; the clients are
#     uncovered again.
# Runs headless with no display, a bus that doesn't exist and a runtime dir of its own; the
# VPN's namespace is an unprivileged one of Droiduin's (no host network changes). Skips
# without /dev/net/tun or unprivileged user namespaces.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
if [ ! -c /dev/net/tun ] || ! unshare -Urn true 2> /dev/null; then
    echo "skip: vpn (no /dev/net/tun or no unprivileged user namespaces)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/vpn/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

work=$PWD/target/framework-tests/vpn
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-vpn.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
d=$PWD/target/debug/droiduin
apks=tests/apks/vpn/build
permissions=$DROIDUIN_ROOT/data/system/permissions.toml

vpn=
vpn2=
probe=
cleanup() {
    for p in $vpn $vpn2 $probe; do
        kill "$p" 2> /dev/null || true
    done
    for p in $vpn $vpn2 $probe; do
        wait "$p" 2> /dev/null || true
    done
    [ -z "$rt" ] || rm -rf "$rt"
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    for f in "$work"/*.log; do
        [ -f "$f" ] && sed "s|^|  ${f##*/}: |" "$f" >&2
    done
    exit 1
}
wait_for() { # wait_for <log> <pattern>: up to 60 s for a line matching pattern
    i=0
    until grep -q -- "$2" "$work/$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 600 ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}
has() { # has <log> <line>: the log has exactly this line
    grep -qxF -- "$2" "$work/$1" || fail "$1: want '$2'"
}

# start <package> <log> [extras]: starts the VPN app in the background; its pid in $started.
start() {
    package=$1 log=$2
    shift 2
    "$d" run --framework target/framework -J-Ddroiduin.headless=1 "$package" \
        --action com.example.vpn.START "$@" > "$work/$log" 2>&1 &
    started=$!
}

# probe <package> <log> [covered]: runs the client's probe until it logs "done".
probe() {
    extra=
    [ "${3:-}" != covered ] || extra="--extra covered=1"
    # shellcheck disable=SC2086 # $extra is two words or none
    timeout 120 "$d" run --framework target/framework -J-Ddroiduin.headless=1 "$1" \
        --action com.example.vpn.PROBE $extra > "$work/$2" 2>&1 &
    probe=$!
    wait_for "$2" '^D/Net: done$'
    kill "$probe" 2> /dev/null || true
    wait "$probe" 2> /dev/null || true
    probe=
}

# consent <package> <true|false>: the user's VPN consent, as the dialog or the hub stores it
# (a later table for the app overrides earlier keys); replaced in one rename, as the hub does.
consent() {
    { cat "$permissions" && printf '\n[app."%s"]\nvpn = "%s"\n' "$1" "$2"; } > "$permissions.new"
    mv "$permissions.new" "$permissions"
}

for apk in vpn vpn2 client client2; do
    "$d" install --framework target/framework "$apks/$apk.apk" > "$work/install-$apk.log" 2>&1 ||
        fail "install $apk"
done

# --- 1. no consent: the confirmation intent, cancelled headless ---------------------------
start com.example.vpn no-consent.log
vpn=$started
wait_for no-consent.log '^D/Vpn: consent '
has no-consent.log "D/Vpn: prepare com.android.vpndialogs/.ConfirmDialog"
has no-consent.log "D/Vpn: consent cancelled"
kill "$vpn" && wait "$vpn" 2> /dev/null || true
vpn=
# Keys: Tab moves to the first button (OK); Enter presses it.
cat > "$work/steps" << 'STEPS'
wait-log "^I/SystemDialog: showing .VPN test: VPN. .*: OK, Cancel" 60000
wait 600
key Tab
key Return
wait-log "^D/Vpn: protect " 60000
close-window
wait-exit 30000
STEPS
target/debug/wl-inject --size 480x800 --log "$work/dialog.log" --script "$work/steps" -- \
    "$d" run --framework target/framework -J-Ddroiduin.density=1 com.example.vpn \
    --action com.example.vpn.START > "$work/wl-inject.log" 2>&1 || fail "dialog: wl-inject failed"
has dialog.log "D/Vpn: consent ok"
# Under the dialog, as under Android's ConfirmDialog activity: paused, not stopped; the
# result comes before it resumes.
got=$(grep -e '^D/Vpn: \(resume\|pause\|stop\|consent\)' "$work/dialog.log" | head -n 4 | tr '\n' ' ')
[ "$got" = "D/Vpn: resume D/Vpn: pause D/Vpn: consent ok D/Vpn: resume " ] ||
    fail "dialog: the caller's lifecycle: $got"
has dialog.log "D/Vpn: established"
grep -qx 'vpn = "true"' "$permissions" || fail "the consent was not stored"
i=0
while [ -e "$DROIDUIN_ROOT/vpn.sock" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "the VPN outlived its app"
    sleep 0.1
done

# --- 2. with consent: established, the Builder's rules, protect -------------------------
consent com.example.vpn2 true
start com.example.vpn vpn.log --extra disallow=com.example.vpnclient2
vpn=$started
wait_for vpn.log '^D/Vpn: protect '
has vpn.log "D/Vpn: prepare granted"
has vpn.log "D/Vpn: rule: route with host bits refused"
has vpn.log "D/Vpn: rule: unknown app refused"
has vpn.log "D/Vpn: rule: allowed and disallowed exclusive"
has vpn.log "D/Vpn: established"
has vpn.log "D/Vpn: protect true, own socket tunnel=false"

# --- 3. a covered client and a disallowed one -------------------------------------------
covered() { # covered <log>: the probe went through the tunnel
    has "$1" "D/Net: resolv vpn=true"
    has "$1" "D/Net: transport vpn=true not_vpn=false"
    has "$1" "D/Net: tun0=true"
    has "$1" "D/Net: udp tunnel=true"
    has "$1" "D/Net: udp echo ping"
    has "$1" "D/Net: udp unconnected echo ping2"
    has "$1" "D/Net: dns echo.vpn.test=10.9.9.7"
    has "$1" "D/Net: dns echo=10.9.9.7"
    has "$1" "D/Net: tcp connected"
}
uncovered() { # uncovered <log>: the probe saw no VPN
    has "$1" "D/Net: resolv vpn=false"
    has "$1" "D/Net: transport vpn=false not_vpn=true"
    has "$1" "D/Net: tun0=false"
    has "$1" "D/Net: udp tunnel=false"
}
probe com.example.vpnclient client.log covered
covered client.log
has vpn.log "D/Vpn: answered udp echo"
has vpn.log "D/Vpn: answered tcp syn"
grep -q "^D/Vpn: answered dns echo.vpn.test type 1$" "$work/vpn.log" || fail "no DNS query in the tunnel"
probe com.example.vpnclient2 client2.log
uncovered client2.log
# A block rule for every app, as the hub's Networking page stores it.
{ cat "$permissions" && printf '\n[network]\nblock = "10.9.9.7 tcp"\n'; } > "$permissions.new"
mv "$permissions.new" "$permissions"
probe com.example.vpnclient client-blocked.log covered
has client-blocked.log "D/Net: udp echo ping"
grep -q '^D/Net: tcp failed java.net.NoRouteToHostException' "$work/client-blocked.log" ||
    fail "the block rule did not hold in the tunnel"
{ cat "$permissions" && printf '\n[network]\nblock = ""\n'; } > "$permissions.new"
mv "$permissions.new" "$permissions"

# --- 4. one VPN at a time ---------------------------------------------------------------
start com.example.vpn2 vpn2.log
vpn2=$started
wait_for vpn2.log '^D/Vpn: protect '
has vpn2.log "D/Vpn: established"
wait_for vpn.log '^D/Vpn: revoked$'
probe com.example.vpnclient2 client2-vpn2.log covered
covered client2-vpn2.log

# --- 5. consent taken back --------------------------------------------------------------
consent com.example.vpn2 false
wait_for vpn2.log '^D/Vpn: revoked$'
probe com.example.vpnclient client-after.log
uncovered client-after.log

grep -q 'AndroidRuntime' "$work"/*.log && fail "an app crashed"
echo "ok: vpn (consent, Builder rules, protect, covered and disallowed apps, DNS, UDP, TCP, one VPN at a time, revocation)"
