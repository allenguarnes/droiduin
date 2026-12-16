#!/bin/sh
# Droiduin's DNS resolver end to end (crates/droiduin/src/sandbox/net/dns/), with the dns
# probe (tests/apks/dns, which looks names up over and over with the JDK's address cache off
# and logs each change) and test DNS servers on 127.0.0.1 (tests/framework/dns-server.py: a
# plain one, UDP and TCP, and a DNS over TLS one whose certificate, for dot.test, a CA made
# here signs; the CA is trusted for this run only, through SSL_CERT_FILE). The DNS settings
# are written to permissions.toml as the hub writes them (one rename) while the app runs:
#  1. custom DNS server (the plain test server), Private DNS off: names resolve through
#     Droiduin's resolver to the server's answers;
#  2. blocked domains (one name, one with its subdomains): 0.0.0.0 (and ::), live, and the
#     server never sees those names again;
#  3. Private DNS automatic: the test server has no TLS on port 853, so plain DNS goes on;
#  4. Private DNS host name dot.test (with the TLS server's port): answers come from the TLS
#     server, the name checked against its certificate (dot.test's address looked up in
#     plain DNS first); blocked names stay blocked;
#  5. host name bad.test (same server, a certificate for another name): lookups fail, as in
#     Android's strict mode;
#  6. Private DNS off again: plain answers again;
#  6b. an alias: cdn.a.test is a CNAME of edge.tracker.test; blocking *.tracker.test blocks
#     the lookup of cdn.a.test too (the answer's CNAME chain goes through a blocked name);
#  7. network access off (the hub's switch): the app is stopped; launched again (its own UDP
#     sockets, in its namespace, reach the resolver directly), its lookups are refused and
#     the server sees none of them (no DNS tunnel out of an app without network access);
#     given back while it runs, names resolve again.
# An app a VPN app covers using the VPN's DNS servers through the resolver is
# tests/framework/vpn.sh's. The probe's APK lists a provider for the JDK's resolver interface
# whose class it lacks (as Signal's does): lookups ignore it. Nothing leaves the machine. Runs headless with no display, a
# private bus with no service directories and a runtime dir of its own. Skips without
# openssl.
set -eu
cd "$(dirname "$0")/../.."
if ! command -v openssl > /dev/null; then
    echo "skip: dns (no openssl)"
    exit 0
fi
if [ -z "${DNS_SESSION:-}" ] && command -v dbus-run-session > /dev/null; then
    DNS_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$0"
fi
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/dns/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/dns
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-dns.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
[ -n "${DNS_SESSION:-}" ] || export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
d=$PWD/target/debug/droiduin
permissions=$DROIDUIN_ROOT/data/system/permissions.toml
pkg=com.example.dns

server=
app=
cleanup() {
    for p in $app $server; do
        kill "$p" 2> /dev/null || true
    done
    for p in $app $server; do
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

# A test CA and dot.test's certificate.
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 \
    -subj "/CN=Droiduin DNS test CA" -addext basicConstraints=critical,CA:TRUE \
    -addext keyUsage=critical,keyCertSign -keyout "$work/ca-key.pem" -out "$work/ca.pem" \
    2> /dev/null
openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj /CN=dot.test \
    -keyout "$work/key.pem" -out "$work/req.pem" 2> /dev/null
printf 'subjectAltName=DNS:dot.test\nbasicConstraints=CA:FALSE\nextendedKeyUsage=serverAuth\n' \
    > "$work/ext.cnf"
openssl x509 -req -in "$work/req.pem" -CA "$work/ca.pem" -CAkey "$work/ca-key.pem" \
    -CAcreateserial -days 2 -extfile "$work/ext.cnf" -out "$work/cert.pem" 2> /dev/null

plain_zone=a.test=192.0.2.10,ads.test=192.0.2.66,x.wild.test=192.0.2.30
plain_zone=$plain_zone,dot.test=127.0.0.1,bad.test=127.0.0.1
plain_zone=$plain_zone,cdn.a.test\>edge.tracker.test,edge.tracker.test=192.0.2.44
tls_zone=a.test=192.0.2.20,ads.test=192.0.2.67,x.wild.test=192.0.2.31
python3 -I -u tests/framework/dns-server.py "$work/ports" "$plain_zone" \
    "$work/cert.pem" "$work/key.pem" "$tls_zone" > "$work/server.log" 2>&1 &
server=$!
i=0
until [ -f "$work/ports" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no DNS server"
    sleep 0.1
done
plain=$(sed -n 's/^plain //p' "$work/ports")
tls=$(sed -n 's/^tls //p' "$work/ports")

"$d" install --framework target/framework tests/apks/dns/build/dns.apk \
    > "$work/install.log" 2>&1 || fail "install"

# settings <private_dns> <private_dns_host> <block_domains> [network]: the DNS settings, the
# test server as the custom DNS server, and the app's network access (default true), as the
# hub writes them; replaced in one rename.
settings() {
    {
        cat "$permissions"
        printf '\n[network]\nprivate_dns = "%s"\nprivate_dns_host = "%s"\n' "$1" "$2"
        printf 'dns_servers = "127.0.0.1:%s"\nblock_domains = "%s"\n' "$plain" "$3"
        printf '\n[app."%s"]\nnetwork = "%s"\n' "$pkg" "${4:-true}"
    } > "$permissions.new"
    mv "$permissions.new" "$permissions"
}
# launch <log> [names]: starts the probe in the background.
launch() {
    SSL_CERT_FILE=$work/ca.pem "$d" run --framework target/framework -J-Ddroiduin.headless=1 \
        -J-Dsun.net.inetaddr.ttl=0 -J-Dsun.net.inetaddr.negative.ttl=0 "$pkg" \
        --component "$pkg.MainActivity" --extra "names=${2:-a.test,ads.test,x.wild.test}" \
        > "$work/$1" 2>&1 &
    app=$!
    applog=$1
}

# expect <pattern>: up to 60 s for the probe's latest line to match (extended regex).
expect() {
    i=0
    until sed -n 's/^D\/Dns: //p' "$work/$applog" 2> /dev/null | tail -n 1 | grep -Eqx -- "$1"; do
        i=$((i + 1))
        [ $i -le 600 ] || fail "timed out waiting for '$1'"
        kill -0 "$app" 2> /dev/null || fail "the app exited waiting for '$1'"
        sleep 0.1
    done
}

sinkhole='0\.0\.0\.0(,0:0:0:0:0:0:0:0)?'
# 1.
settings off "" ""
launch app.log
expect 'a.test=192.0.2.10 ads.test=192.0.2.66 x.wild.test=192.0.2.30'
grep -q '^plain a.test 1 @' "$work/server.log" || fail "the server saw no query"
# 2.
settings off "" "ads.test, *.wild.test"
expect "a.test=192.0.2.10 ads.test=$sinkhole x.wild.test=$sinkhole"
seen=$(grep -c ' ads.test \| x.wild.test ' "$work/server.log")
sleep 1
[ "$(grep -c ' ads.test \| x.wild.test ' "$work/server.log")" = "$seen" ] ||
    fail "blocked names reached the server"
grep -q 'D/droiduin: DNS: blocked ads.test' "$work/app.log" || fail "no blocked lookup logged"
# 3.
settings automatic "" "ads.test"
expect 'a.test=192.0.2.10 ads.test=0.*x.wild.test=192.0.2.30'
# 4.
settings hostname "dot.test:$tls" "ads.test"
expect "a.test=192.0.2.20 ads.test=$sinkhole x.wild.test=192.0.2.31"
grep -q '^tls sni=dot.test a.test 1 @' "$work/server.log" || fail "no query over TLS"
grep -q '^plain dot.test 1 @' "$work/server.log" || fail "dot.test not looked up"
# 5.
settings hostname "bad.test:$tls" "ads.test"
expect "a.test=UnknownHostException ads.test=$sinkhole x.wild.test=UnknownHostException"
grep -q 'Private DNS: bad.test at 127.0.0.1' "$work/app.log" || fail "no strict failure logged"
# 6.
settings off "bad.test:$tls" ""
expect 'a.test=192.0.2.10 ads.test=192.0.2.66 x.wild.test=192.0.2.30'
# 6b.
kill "$app" && wait "$app" 2> /dev/null || true
launch cname.log cdn.a.test
expect 'cdn.a.test=192.0.2.44'
settings off "" "*.tracker.test"
expect "cdn.a.test=$sinkhole"
grep -q 'DNS: blocked edge.tracker.test (alias of cdn.a.test)' "$work/cname.log" ||
    fail "no blocked alias logged"
# 7.
settings off "" "" false
i=0
while kill -0 "$app" 2> /dev/null; do
    i=$((i + 1))
    [ $i -le 300 ] || fail "the app outlived its network access"
    sleep 0.1
done
wait "$app" 2> /dev/null || true
seen=$(grep -c ' a.test ' "$work/server.log")
launch offline.log
expect 'a.test=UnknownHostException ads.test=UnknownHostException x.wild.test=UnknownHostException'
sleep 1
[ "$(grep -c ' a.test ' "$work/server.log")" = "$seen" ] ||
    fail "an app without network access reached the DNS server"
settings off "" "" true
expect 'a.test=192.0.2.10 ads.test=192.0.2.66 x.wild.test=192.0.2.30'

grep -q 'no DNS resolver' "$work/app.log" && fail "the resolver did not start"
grep -q 'AndroidRuntime' "$work"/*.log && fail "the app crashed"
echo "ok: dns (resolver with a custom server, blocked domains, Private DNS automatic, strict over TLS and its failure, live; none without network access)"
