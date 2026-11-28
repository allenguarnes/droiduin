#!/bin/sh
# The app's network security config (android.security.net.config, AOSP's) end to end, with
# local servers on 127.0.0.1 only: plain HTTP (python's http.server) and HTTPS
# (tests/framework/tls-server.py, with a certificate for localhost and 127.0.0.1 issued by a
# test CA made here). The netpolicy test APK (tests/apks/netpolicy, built with that CA and
# its pins) targets API 35 and its config permits cleartext to localhost only, trusts the
# test CA besides the system's, and pins localhost to the CA's key and 127.0.0.1 to a key no
# certificate has. Through HttpURLConnection:
#  - http://127.0.0.1 is refused before connecting (targetSdk 28+: no cleartext by default),
#    with Android's UnknownServiceException; http://localhost goes through;
#  - https://localhost is trusted through the config's CA (the default SSLContext follows
#    the config) and its pin matches; https://127.0.0.1 fails the pin check.
# The variant without a config and with android:usesCleartextTraffic="true" may send cleartext
# anywhere, and trusts the system CAs only. Runs headless with no display, a bus that doesn't
# exist and a runtime dir of its own. Skips without openssl.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
if ! command -v openssl > /dev/null; then
    echo "skip: netpolicy (no openssl)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/netpolicy
rm -rf "$work" && mkdir -p "$work/certs" "$work/www"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-net.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus

http=
https=
app=
cleanup() {
    for p in $app $http $https; do
        kill "$p" 2> /dev/null || true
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

# The test CA, the server's certificate it issues, and the pins: the CA's key, and a key no
# certificate uses.
c=$work/certs
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 \
    -subj "/CN=Droiduin Test CA" -addext "basicConstraints=critical,CA:TRUE" \
    -addext "keyUsage=critical,keyCertSign" -keyout "$c/ca-key.pem" -out "$c/ca.pem" 2> /dev/null
openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj /CN=localhost \
    -keyout "$c/key.pem" -out "$c/server.csr" 2> /dev/null
printf 'subjectAltName=DNS:localhost,IP:127.0.0.1\nextendedKeyUsage=serverAuth\n' > "$c/ext"
openssl x509 -req -in "$c/server.csr" -CA "$c/ca.pem" -CAkey "$c/ca-key.pem" \
    -CAcreateserial -days 2 -extfile "$c/ext" -out "$c/cert.pem" 2> /dev/null
pin() {
    openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64
}
openssl x509 -in "$c/ca.pem" -pubkey -noout | pin > "$c/pin-ca"
openssl genpkey -algorithm ec -pkeyopt ec_paramgen_curve:P-256 2> /dev/null |
    openssl pkey -pubout | pin > "$c/pin-wrong"
sh tests/apks/netpolicy/build.sh "$c" > /dev/null

python3 -I -u -m http.server 0 --bind 127.0.0.1 --directory "$work/www" \
    > "$work/http.log" 2>&1 &
http=$!
python3 -I tests/framework/tls-server.py "$work/https-port" "$c/cert.pem" "$c/key.pem" \
    > "$work/https.log" 2>&1 &
https=$!
i=0
until [ -s "$work/https-port" ] && grep -q ' port [0-9]' "$work/http.log"; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no servers"
    sleep 0.1
done
http_port=$(sed -n 's/.* port \([0-9]*\) .*/\1/p' "$work/http.log" | head -n 1)
https_port=$(cat "$work/https-port")
# The app reaches the test's servers as other apps' (the host's own are out of its reach).
. tests/framework/app-server.sh
app_server "$http_port"
app_server "$https_port"

# probe <apk> <log>: runs the probe headless until it logs "done"; its lines in $got.
probe() {
    timeout 120 target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 "$1" --action com.example.netpolicy.PROBE \
        --extra "http=$http_port" --extra "https=$https_port" > "$work/$2" 2>&1 &
    app=$!
    i=0
    until grep -q '^D/Net: done$' "$work/$2" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le 1200 ] || fail "the probe did not finish ($2)"
        kill -0 "$app" 2> /dev/null || fail "the app exited before the probe finished ($2)"
        sleep 0.1
    done
    wait "$app" || true
    app=
    got=$(sed -n 's/^D\/Net: //p' "$work/$2")
}

# check <name> <line>: the probe logged exactly this line.
check() {
    printf '%s\n' "$got" | grep -qxF -- "$2" || fail "$1: want '$2'"
}

listing='code=200 body=<!DOCTYPE HTML>'
probe tests/apks/netpolicy/build/netpolicy.apk app.log
check "policy" "policy all=false localhost=true 127.0.0.1=false"
check "cleartext by default" "http 127.0.0.1 failed java.net.UnknownServiceException: CLEARTEXT communication to 127.0.0.1 not permitted by network security policy"
check "cleartext permitted by domain" "http localhost $listing"
check "config trust anchors and matching pin" "https localhost code=200 body=proto=http/1.1"
printf '%s\n' "$got" | grep -q '^https 127\.0\.0\.1 failed javax\.net\.ssl\.SSLHandshakeException: .*Pin verification failed' ||
    fail "a pin no certificate matches"
# The refused request never reached the server: one request, localhost's.
[ "$(grep -c '"GET / HTTP/1.1" 200' "$work/http.log")" = 1 ] || fail "cleartext requests"

probe tests/apks/netpolicy/build/netpolicy-cleartext.apk cleartext.log
check "usesCleartextTraffic policy" "policy all=true localhost=true 127.0.0.1=true"
check "usesCleartextTraffic" "http 127.0.0.1 $listing"
printf '%s\n' "$got" | grep -q '^https localhost failed javax\.net\.ssl\.SSLHandshakeException: ' ||
    fail "the test CA trusted without a config"
echo "ok: netpolicy (cleartext refused by default and permitted per domain, config trust anchors, pins; usesCleartextTraffic)"
