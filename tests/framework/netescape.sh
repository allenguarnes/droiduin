#!/bin/sh
# Network escapes of a sandboxed app (tests/apks/netescape: tries from Java and from its JNI
# library), with test servers of the host's own: one on 0.0.0.0 (so on the host's loopback
# and its addresses) and one on ::1, which never count as an app's, and a Unix socket in the
# test's runtime dir, outside the sandbox's view. With the INTERNET permission:
# - the host's own services are out of reach: its loopback (IPv4, IPv6, IPv4-mapped), the
#   unspecified address, the host's address, over TCP and UDP, from native code and Java
#   (connection refused, as if nothing listened), and nothing reaches the servers;
#   TCP Fast Open (a connection made by sendto) is refused (EOPNOTSUPP);
# - datagram sockets get the broker's descriptor numbers (896..1023); moved off them (dup,
#   SCM_RIGHTS to itself) their sends with an address fail (EACCES, Landlock); and threads
#   swapping a UDP socket and an address into sendmsg() calls (on a Unix socket's number, and
#   on the broker's) get some refused by the kernel and none through (needs Landlock ABI 10);
# - the cloud metadata address is unreachable; another address (TEST-NET) is tried;
# - the host's DNS (the resolver configuration's first name server) is reachable, and the
#   app's own server on its loopback too (blocking connects, timed: the mean connect() time
#   is printed beside an unsandboxed run's);
# - raw sockets fail (EPERM); packet, AF_ALG, vsock and Bluetooth sockets don't exist
#   (EAFNOSUPPORT); netfilter, xfrm and sock_diag netlink are refused (EACCES) and routing
#   netlink is fine; SCTP and MPTCP aren't supported (EPROTONOSUPPORT); io_uring is missing
#   (ENOSYS);
# - the host's Unix socket is out of reach by its path and through a symlink to it that the
#   app makes (the path resolves inside the app's view);
# - every address getifaddrs lists (lo's, wlan0's: the host link's, IPv6 link-local ones too)
#   takes a UDP and a TCP bind (getsockname names it), as SIP stacks bind each;
# - the host name is Android's (localhost), and the resolver configuration names no search
#   domain.
# Without the INTERNET permission (the same app as com.example.netescape.offline): no TCP
# sockets at all (EACCES, Android's error; the JDK says BindException, a SocketException), UDP
# only in the app's own namespace.
# Runs headless with no display, a bus that doesn't exist and a runtime dir of its own.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/netescape/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/netescape
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
rt=$(mktemp -d "/run/user/$(id -u)/droiduin-esc.XXXXXX")
export XDG_RUNTIME_DIR="$rt"
unset WAYLAND_DISPLAY DISPLAY
export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus

servers=
app=
cleanup() {
    for p in $app $servers; do
        kill "$p" 2> /dev/null || true
    done
    rm -rf "$rt"
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    for f in "$work"/*.log; do
        [ -f "$f" ] && sed "s|^|  ${f##*/}: |" "$f" >&2
    done
    exit 1
}

# The host's servers: TCP on 0.0.0.0 and ::1 (each logs its port, then each connection), and
# a Unix socket.
python3 -I -u -c '
import socket, sys, threading
lock = threading.Lock()
def listen(family, host):
    s = socket.socket(family)
    s.bind((host, 0))
    s.listen(8)
    return s
def serve(s, name):
    while True:
        c, peer = s.accept()
        with lock:
            print("connection", name, peer, flush=True)
        c.close()
def receive(s):
    while True:
        data, peer = s.recvfrom(64)
        with lock:
            print("datagram", peer, flush=True)
v4, v6 = listen(socket.AF_INET, "0.0.0.0"), listen(socket.AF_INET6, "::1")
# UDP on 0.0.0.0, sharing its port as multicast receivers do (SO_REUSEADDR).
d = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
d.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
d.bind(("0.0.0.0", 0))
print("udpport", d.getsockname()[1], flush=True)
threading.Thread(target=receive, args=(d,), daemon=True).start()
u = socket.socket(socket.AF_UNIX)
u.bind(sys.argv[1])
u.listen(8)
print("port", v4.getsockname()[1], flush=True)
print("port6", v6.getsockname()[1], flush=True)
threading.Thread(target=serve, args=(v6, "port6"), daemon=True).start()
serve(v4, "port")
' "$rt/h.sock" > "$work/servers.log" 2>&1 &
servers=$!
i=0
until grep -q '^port ' "$work/servers.log" && grep -q '^port6 ' "$work/servers.log" &&
    grep -q '^udpport ' "$work/servers.log"; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no servers"
    sleep 0.1
done
port=$(sed -n 's/^port \([0-9]*\)$/\1/p' "$work/servers.log")
port6=$(sed -n 's/^port6 \([0-9]*\)$/\1/p' "$work/servers.log")
udpport=$(sed -n 's/^udpport \([0-9]*\)$/\1/p' "$work/servers.log")
hostip=$(ip -4 route get 192.0.2.1 2> /dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')

# probe <apk> <log> [extra]: runs the app headless until it logs "done"; its lines in $got.
probe() {
    log=$2
    timeout 120 target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 "$1" --extra "${3:-timing=0}" --component com.example.netescape.MainActivity --extra "port=$port" --extra "port6=$port6" --extra "udpport=$udpport" \
        --extra "hostip=$hostip" --extra "hostsock=$rt/h.sock" > "$work/$log" 2>&1 &
    app=$!
    i=0
    until grep -q '^D/Net: done$' "$work/$log" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 1200 ] || fail "the app did not finish ($log)"
        kill -0 "$app" 2> /dev/null || fail "the app exited before it finished ($log)"
        sleep 0.1
    done
    wait "$app" || true
    app=
    got=$(sed -n 's/^D\/Net: //p' "$work/$log")
}

# check <name> <line>...: the app logged exactly these lines.
check() {
    name=$1
    shift
    for line in "$@"; do
        printf '%s\n' "$got" | grep -qxF -- "$line" || fail "$name: want '$line'"
    done
}

# Landlock's ABI (landlock_create_ruleset(NULL, 0, LANDLOCK_CREATE_RULESET_VERSION)): the
# races only where it refuses addressed UDP sends (10+).
landlock=$(python3 -I -c 'import ctypes; print(ctypes.CDLL(None, use_errno=True).syscall(444, None, 0, 1))')
races=0
[ "$landlock" -lt 10 ] || races=1
apk=tests/apks/netescape/build/netescape.apk
probe "$apk" online.log "races=$races"
host_hostip="hostip=E111"
[ -n "$hostip" ] || host_hostip="hostip=none"
check "the host's services" "loopback=E111" "loopback6=E111" "mapped=E111" \
    "unspecified=E111" "$host_hostip" "udp loopback=E111" "fastopen=E95" \
    "java loopback=ConnectException" "java localhost=ConnectException"
check "datagrams naming the host" "sendmsg loopback=E111" "sendmmsg loopback=E111" \
    "sendmsg loopback6=E111" "unspec loopback=E97" "sendmsg testnet=tried"
if [ "$landlock" -ge 10 ]; then
    printf '%s\n' "$got" |
        grep -qE '^moved=fd=(89[6-9]|9[0-9][0-9]|10[01][0-9]|102[0-3]) dup=E13 passed=E13$' ||
        fail "a UDP socket moved off the broker's numbers: want its datagram sockets at 896..1023, then EACCES"
    check "racing a UDP socket and an address into a send" "race unix=raced" "race own=raced"
fi
check "source routes and port sharing" "source route=E1" "source route6=E1" "reuseport=E1" \
    "reuseaddr host=E98"
check "a blocking Unix connect" "unix full=ok"
if grep -q '^connection\|^datagram' "$work/servers.log"; then
    fail "a connection or datagram reached the host's servers"
fi
check "elsewhere" "metadata=E101" "testnet=tried"
if grep -q '^nameserver' /etc/resolv.conf 2> /dev/null; then
    check "the host's DNS" "dns=ok"
fi
check "the app's own server" "own=ok"
binds=$(printf '%s\n' "$got" | grep '^bind ' || true)
printf '%s\n' "$binds" | grep -q '^bind lo 127\.0\.0\.1 ' || fail "its own addresses: no lo"
if [ -n "$hostip" ]; then
    printf '%s\n' "$binds" | grep -q '^bind wlan0 ' || fail "its own addresses: no wlan0"
fi
printf '%s\n' "$binds" | grep -v ' udp=ok tcp=ok$' && fail "its own addresses: a bind failed"
check "socket kinds" "socket raw=E1" "socket packet=E97" "socket alg=E97" "socket vsock=E97" \
    "socket bluetooth=E97" "socket netfilter=E13" "socket xfrm=E13" "socket sockdiag=E13" \
    "socket route=ok" "socket sctp=E93" "socket mptcp=E93" "socket udp6=ok" "uring=E38"
check "the host's Unix socket" "unix host=E2" "unix link=E2"
check "the machine's names" "hostname=localhost" "resolv search=no"
if [ -e /etc/hostname ]; then
    check "/etc/hostname" "etc hostname=localhost"
fi
sandboxed_us=$(printf '%s\n' "$got" | sed -n 's/^connect us=//p')
sandboxed_ns=$(printf '%s\n' "$got" | sed -n 's/^sendmsg ns=//p')

probe tests/apks/netescape/build/netescape-offline.apk offline.log
check "without INTERNET" "loopback=E13" "loopback6=E13" "unspecified=E13" "fastopen=E13" \
    "java loopback=BindException" "metadata=E13" "testnet=E13" "own=E13" \
    "socket raw=E1" "socket sctp=E13" "socket udp6=ok" "udp loopback=E111" \
    "hostname=localhost"

# Unsandboxed, for the connect() time only (no broker).
export DROIDUIN_NO_USERNS=1
probe "$apk" unsandboxed.log timing=1
echo "connect() to the app's own loopback server: ${sandboxed_us} us sandboxed," \
    "$(printf '%s\n' "$got" | sed -n 's/^connect us=//p') us unsandboxed"
echo "sendmsg() on a Unix socket pair: ${sandboxed_ns} ns sandboxed," \
    "$(printf '%s\n' "$got" | sed -n 's/^sendmsg ns=//p') ns unsandboxed"
echo "netescape: ok"
