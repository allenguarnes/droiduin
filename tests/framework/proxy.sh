#!/bin/sh
# The hub's proxy settings end to end (crates/settings/src/proxy.rs), written to
# permissions.toml as the hub writes them (one rename), with a test SOCKS5 server and a test
# HTTP proxy on 127.0.0.1 (tests/framework/proxy-server.py: they play the destinations; nothing
# leaves the machine) and the probe app tests/apks/proxy:
#  1. HTTP proxy (Manual, bypass "bypass.test"): getDefaultProxy, the network's
#     LinkProperties, the http.proxy* properties and Proxy.getDefaultHost/Port report it;
#     HttpURLConnection fetches http://example.test/ through it, and http://bypass.test/
#     directly (the proxy never sees it). The proxy is on the host's loopback, which apps
#     otherwise can't reach.
#  2. Changed while the app runs (another port, no bypass): the sticky PROXY_CHANGE broadcast
#     reaches it, with the new ProxyInfo, and the APIs report the new proxy.
#  3. Removed, and the SOCKS proxy on with a login: the broadcast says none; a raw TCP
#     connection to 192.0.2.1:7 (TEST-NET-1), with and without a connect timeout, goes
#     through the SOCKS server (which logs the CONNECT and the user) and reads its greeting.
#     A datagram to 192.0.2.1:9 is refused (UDP the proxy can't carry), and sent once
#     "Block traffic the proxy can't carry" is off.
#  3b. Another process of the app (tests/apks/netescape's native probe) writes into the
#     socket while the broker runs the handshake (the proxy answers a second late): the
#     write fails (the app's socket isn't the proxy connection yet) and the connection is
#     made.
#  4. A wrong password (the login file changed while the app runs): connections fail
#     (ConnectException) and nothing reaches a destination.
#  5. With /dev/net/tun: an Android VPN app (tests/apks/vpn) covering a client: the VPN app's
#     own TCP connection goes through the SOCKS proxy; the client's connection inside the
#     tunnel doesn't (the proxy never sees 10.9.9.7).
# Runs headless with no display, a private bus with no service directories and a runtime dir
# of its own.
set -eu
cd "$(dirname "$0")/../.."
if [ -z "${PROXY_SESSION:-}" ] && command -v dbus-run-session > /dev/null; then
    PROXY_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$0"
fi
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/proxy/build.sh > /dev/null
sh tests/apks/netescape/build.sh > /dev/null
vpn_ok=
if [ -c /dev/net/tun ] && unshare -Urn true 2> /dev/null; then
    vpn_ok=1
    sh tests/apks/vpn/build.sh > /dev/null
fi
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/proxy
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-px.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
[ -n "${PROXY_SESSION:-}" ] || export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
d=$PWD/target/debug/droiduin
system=$DROIDUIN_ROOT/data/system
permissions=$system/permissions.toml
pkg=com.example.proxy

servers=
app=
vpn=
probe=
cleanup() {
    for p in $app $vpn $probe $servers; do
        kill "$p" 2> /dev/null || true
    done
    for p in $app $vpn $probe $servers; do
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

python3 -I -u tests/framework/proxy-server.py "$work/ports" me secret > "$work/servers.log" 2>&1 &
servers=$!
i=0
until [ -f "$work/ports" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no proxy servers"
    sleep 0.1
done
socks=$(sed -n 's/^socks //p' "$work/ports")
http=$(sed -n 's/^http //p' "$work/ports")
slow=$(sed -n 's/^slow //p' "$work/ports")

"$d" install --framework target/framework tests/apks/proxy/build/proxy.apk \
    > "$work/install.log" 2>&1 || fail "install"

# network <lines>: the [network] settings, as the hub writes them (a later table's keys
# override earlier ones'; "" for an unset key); replaced in one rename.
network() {
    { cat "$permissions" && printf '\n[network]\n%s\n' "$1"; } > "$permissions.new"
    mv "$permissions.new" "$permissions"
}
# login <user> <password>: the SOCKS login file as the hub writes it (0600, one rename).
login() {
    (umask 077 && printf 'user = "%s"\npassword = "%s"\n' "$1" "$2" > "$system/socks_login.new")
    mv "$system/socks_login.new" "$system/socks_login"
}

# --- 1. HTTP proxy --------------------------------------------------------------------------
network "http_proxy = \"127.0.0.1:$http\"
http_proxy_bypass = \"bypass.test\""
"$d" run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" \
    --component "$pkg.MainActivity" \
    --extra http=http://example.test/a,http://bypass.test/b > "$work/http.log" 2>&1 &
app=$!
wait_for http.log '^D/Proxy: broadcast '
wait_for http.log '^D/Proxy: http http://bypass.test/b '
has http.log "D/Proxy: default 127.0.0.1:$http [bypass.test]"
has http.log "D/Proxy: link 127.0.0.1:$http [bypass.test]"
has http.log "D/Proxy: props 127.0.0.1:$http bypass.test"
has http.log "D/Proxy: legacy 127.0.0.1:$http"
has http.log "D/Proxy: http http://example.test/a 200 proxied http://example.test/a"
has http.log "D/Proxy: broadcast 127.0.0.1:$http [bypass.test]"
grep -q '^D/Proxy: http http://bypass.test/b failed ' "$work/http.log" ||
    fail "the bypassed host was fetched"
grep -q 'bypass.test' "$work/servers.log" && fail "the proxy saw the bypassed host"

# --- 2. changed while the app runs ----------------------------------------------------------
network "http_proxy = \"localhost:$http\"
http_proxy_bypass = \"\""
wait_for http.log "^D/Proxy: broadcast localhost:$http \[\]$"
wait_for http.log "^D/Proxy: props localhost:$http $"
has http.log "D/Proxy: default localhost:$http []"
has http.log "D/Proxy: link localhost:$http []"
kill "$app" && wait "$app" 2> /dev/null || true
app=

# --- 3. SOCKS5 with a login, no HTTP proxy --------------------------------------------------
login me secret
network "http_proxy = \"\"
socks_proxy = \"127.0.0.1:$socks\""
"$d" run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" \
    --component "$pkg.MainActivity" --extra tcp=192.0.2.1:7 --extra udp=192.0.2.1:9 \
    > "$work/socks.log" 2>&1 &
app=$!
wait_for socks.log '^D/Proxy: tcp='
wait_for socks.log '^D/Proxy: broadcast none$'
has socks.log "D/Proxy: default none"
has socks.log "D/Proxy: props null:null null"
has socks.log "D/Proxy: tcp=hello 192.0.2.1:7 plain=hello 192.0.2.1:7"
grep -q '^socks connect 192.0.2.1:7 user=me$' "$work/servers.log" || fail "no CONNECT logged"
# UDP, which SOCKS5's CONNECT can't carry: refused while the proxy is set (the default), sent
# once the user lets it go around the proxy.
wait_for socks.log '^D/Proxy: udp='
grep -q '^D/Proxy: udp=sent$' "$work/socks.log" && fail "UDP went around the SOCKS proxy"
network "block_unproxied = \"false\""
wait_for socks.log '^D/Proxy: udp=sent$'
network "block_unproxied = \"true\""
wait_for socks.log '^D/Proxy: udp=SocketException$'

# --- 3b. another process of the app writes into the socket during the handshake -----------
"$d" install --framework target/framework tests/apks/netescape/build/netescape.apk \
    > "$work/install-netescape.log" 2>&1 || fail "install netescape"
network "socks_proxy = \"127.0.0.1:$slow\""
timeout 120 "$d" run --framework target/framework -J-Ddroiduin.headless=1 com.example.netescape \
    --component com.example.netescape.MainActivity --extra socksrace=192.0.2.1:7 \
    > "$work/race.log" 2>&1 || true
grep -q '^D/Net: socks race=connect=ok inject=E' "$work/race.log" ||
    fail "a write reached the SOCKS handshake, or the connection failed"
grep -q '^socks injected' "$work/servers.log" && fail "the proxy got bytes inside its handshake"
network "socks_proxy = \"127.0.0.1:$socks\""

# --- 4. a wrong password --------------------------------------------------------------------
login me wrong
wait_for socks.log '^D/Proxy: tcp=ConnectException plain=ConnectException$'
grep -q '^socks auth failed me$' "$work/servers.log" || fail "no failed login logged"
kill "$app" && wait "$app" 2> /dev/null || true
app=
login me secret

# --- 5. a VPN app's own connection, and a covered app's tunnel ------------------------------
if [ -n "$vpn_ok" ]; then
    apks=tests/apks/vpn/build
    for apk in vpn client; do
        "$d" install --framework target/framework "$apks/$apk.apk" \
            > "$work/install-$apk.log" 2>&1 || fail "install $apk"
    done
    { cat "$permissions" && printf '\n[app."com.example.vpn"]\nvpn = "true"\n'; } > "$permissions.new"
    mv "$permissions.new" "$permissions"
    "$d" run --framework target/framework -J-Ddroiduin.headless=1 com.example.vpn \
        --action com.example.vpn.START --extra connect=192.0.2.2:9 > "$work/vpn.log" 2>&1 &
    vpn=$!
    wait_for vpn.log '^D/Vpn: own tcp '
    has vpn.log "D/Vpn: established"
    has vpn.log "D/Vpn: own tcp hello 192.0.2.2:9"
    timeout 120 "$d" run --framework target/framework -J-Ddroiduin.headless=1 com.example.vpnclient \
        --action com.example.vpn.PROBE --extra covered=1 > "$work/client.log" 2>&1 &
    probe=$!
    wait_for client.log '^D/Net: done$'
    kill "$probe" 2> /dev/null || true
    wait "$probe" 2> /dev/null || true
    probe=
    has client.log "D/Net: tcp connected"
    has vpn.log "D/Vpn: answered tcp syn"
    grep -q '10\.9\.9\.' "$work/servers.log" && fail "the proxy saw the tunnel's traffic"
    vpn_note=", a VPN app's own connection proxied, the tunnel not"
else
    vpn_note=" (VPN part skipped: no /dev/net/tun or no unprivileged user namespaces)"
fi

grep -q 'AndroidRuntime' "$work"/*.log && fail "an app crashed"
echo "ok: proxy (HTTP proxy APIs, properties, bypass and live change; SOCKS5 with a login for blocking and non-blocking connects, a wrong password fails$vpn_note)"
