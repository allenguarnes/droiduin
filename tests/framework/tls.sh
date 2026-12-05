#!/bin/sh
# Apps' network stacks negotiate HTTP/2 on the platform TLS, as on Android: the tls test APK
# (tests/apks/tls) asks a local server (tests/framework/tls-server.py, h2 and http/1.1 through
# ALPN, a certificate made here for localhost and handed to the app) for h2 through
#  - the platform's SSLContext ("TLS"): AndroidOpenSSL, Conscrypt's socket class;
#  - android.net.ssl.SSLSockets with SSLParameters ALPN (Android 10+, OkHttp 4/5's path),
#    and its RFC 5705 keying material;
#  - Conscrypt's hidden socket methods, looked up as OkHttp 3's AndroidPlatform does;
#  - a handshake listener on a platform socket, as pinning libraries check the finished
#    session: the event's socket is the app's, and the default hostname verifier is Android's
#    (OkHttp's, matching the certificate's names), not the JDK's (which refuses every host);
#  - HttpsURLConnection, which speaks HTTP/1.1 only (as Android's);
#  - OkHttp 2.7.5 (Android platform when Conscrypt's socket class loads: hidden methods),
#    3.12.0 (AndroidPlatform: hidden methods), 3.12.13 and 3.14.9 (Android10Platform;
#    they fail on a Dalvik VM without Conscrypt's SSLParametersImpl), 4.2.2 (AndroidPlatform
#    through StandardAndroidSocketAdapter: Conscrypt's socket and factory classes), 4.12.0
#    and 5.3.2 (Android10Platform).
# Then plain http: to the same port: the app targets API 35 without a network security config,
# so cleartext traffic is not permitted, and HttpURLConnection and OkHttp 3 to 5 (which ask
# NetworkSecurityPolicy) refuse before connecting, with Android's message. OkHttp 2 has no such
# check (on Android neither): it is the only one whose request reaches the server.
# The server logs each connection's ALPN result and server name. Runs headless with no
# display, a bus that doesn't exist and a runtime dir of its own. Skips when OkHttp can't be
# fetched (tests/apks/tls/build.sh, offline) or without openssl.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
if ! command -v openssl > /dev/null; then
    echo "skip: tls (no openssl)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
status=0
sh tests/apks/tls/build.sh > /dev/null || status=$?
if [ $status = 2 ]; then
    echo "skip: tls (OkHttp jars not fetched)"
    exit 0
fi
[ $status = 0 ] || exit $status
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/tls
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-tls.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus

server=
app=
cleanup() {
    for p in $app $server; do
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

openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 \
    -subj /CN=localhost -addext "subjectAltName=DNS:localhost,IP:127.0.0.1" \
    -keyout "$work/key.pem" -out "$work/cert.pem" 2> /dev/null
cert=$(openssl x509 -in "$work/cert.pem" -outform der | base64 -w 0)
python3 -I tests/framework/tls-server.py "$work/port" "$work/cert.pem" "$work/key.pem" \
    > "$work/server.log" 2>&1 &
server=$!
i=0
until [ -s "$work/port" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no TLS server"
    sleep 0.1
done
# The app reaches the test's server as another app's (the host's own are out of its reach).
. tests/framework/app-server.sh
app_server "$(cat "$work/port")"

timeout 300 target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    tests/apks/tls/build/tls.apk --action com.example.tls.PROBE --extra host=localhost --extra "port=$(cat "$work/port")" \
    --extra "cert=$cert" > "$work/app.log" 2>&1 &
app=$!
i=0
until grep -q '^D/Tls: done$' "$work/app.log" 2> /dev/null; do
    i=$((i + 1))
    [ $i -le 3000 ] || fail "the probe did not finish"
    kill -0 "$app" 2> /dev/null || fail "the app exited before the probe finished"
    sleep 0.1
done
got=$(sed -n '/^D\/Tls: okhttp-2[.0-9]* cleartext /d; s/^D\/Tls: //p' "$work/app.log")
refused='failed java.net.UnknownServiceException: CLEARTEXT communication to localhost not permitted by network security policy'
want="context provider=AndroidOpenSSL socket=com.android.org.conscrypt.PlatformSocket
sslsockets supported=true protocol=h2 keying=16
conscrypt methods=setUseSessionTickets,setHostname,setAlpnProtocols,getAlpnSelectedProtocol protocol=h2
listener socket=same verifier=com.android.okhttp.internal.tls.OkHostnameVerifier localhost=true example.com=false
httpsurlconnection body=proto=http/1.1
okhttp-2.7.5 platform=Android protocol=h2 body=proto=h2
okhttp-3.12.0 platform=AndroidPlatform protocol=h2 body=proto=h2
okhttp-3.12.13 platform=Android10Platform protocol=h2 body=proto=h2
okhttp-3.14.9 platform=Android10Platform protocol=h2 body=proto=h2
okhttp-4.2.2 platform=AndroidPlatform protocol=h2 body=proto=h2
okhttp-4.12.0 platform=Android10Platform protocol=h2 body=proto=h2
okhttp-5.3.2 platform=Android10Platform protocol=h2 body=proto=h2
httpurlconnection cleartext $refused
okhttp-3.12.0 cleartext $refused
okhttp-3.12.13 cleartext $refused
okhttp-3.14.9 cleartext $refused
okhttp-4.2.2 cleartext $refused
okhttp-4.12.0 cleartext $refused
okhttp-5.3.2 cleartext $refused
done"
if [ "$got" != "$want" ]; then
    printf '%s\n' "$want" > "$work/want"
    printf '%s\n' "$got" > "$work/got"
    diff -u "$work/want" "$work/got" >&2 || true
    fail "the stacks negotiated otherwise"
fi
# The server's side: h2 for every stack but HttpsURLConnection and the listener's socket, which
# offer no ALPN; the
# hidden setHostname (Conscrypt, OkHttp 2.7.5, 3.12.0 and 4.2.2) sends "localhost" as the server
# name, which SunJSSE leaves out on its own (no dot).
[ "$(grep -c ' alpn=h2$' "$work/server.log")" = 9 ] || fail "h2 connections"
[ "$(grep -c ' alpn=-$' "$work/server.log")" = 2 ] || fail "connections without ALPN"
[ "$(grep -c '^tls sni=localhost alpn=h2$' "$work/server.log")" -ge 4 ] || fail "server names"
# One cleartext request reached it: OkHttp 2's.
[ "$(grep -c '^tls error .*HTTP_REQUEST' "$work/server.log")" = 1 ] || fail "cleartext requests"
echo "ok: tls (h2 through ALPN on the platform TLS: SSLSockets, Conscrypt's hidden methods, OkHttp 2.7.5/3.12.0/3.12.13/3.14.9/4.2.2/4.12.0/5.3.2; HttpsURLConnection HTTP/1.1; Android's default hostname verifier in handshake listeners; cleartext refused by policy)"
