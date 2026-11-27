#!/bin/sh
# A browser sign-in as AppAuth (Tasks.org) does it, headless, with the oauth test APK
# (tests/apks/oauth) installed into a prefix and XDG data home under target/, and a fake
# desktop: a private dbus-daemon (tests/hub/bus.conf: no service activation) with the fake
# xdg-desktop-portal OpenURI (crates/dbus-lite/examples/fake_open_uri_portal.rs), whose
# "browser" is a stand-in script (never a real browser), and a sign-in server on 127.0.0.1
# (tests/framework/oauth-server.py). The app
#  1. finds the desktop's browser: the default for VIEW http:, the one full browser of
#     queryIntentActivities(GET_RESOLVED_FILTER) (VIEW, BROWSABLE, http and https), with a
#     signature, no Custom Tabs service (binding it fails), and https links resolve to it;
#  2. opens a link at the browser's activity by name: it reaches the portal;
#  3. opens the sign-in page as a Custom Tabs intent for the browser's package: the portal
#     gets it and the stand-in browser fetches it; the server redirects to
#     com.example.oauth:/oauth2redirect?code=..., which the browser hands to the desktop, which
#     runs the Exec of the app's entry (it claims x-scheme-handler/com.example.oauth): the
#     running app gets the redirect (RedirectActivity), which reaches the singleTask
#     AuthActivity through onNewIntent with the code and state, and the app ends.
# Runs sandboxed (the host process calls the portal) and unsandboxed.
#
# Then App Links, sandboxed: the applinks test APK (tests/apks/applinks, signed) claims https
# links of links.test, other.test and down.test in an autoVerify filter; the sign-in server
# stands in for their sites (DROIDUIN_ASSETLINKS_URL points the verifier at it): links.test's
# statement names the app's certificate, other.test's another one, down.test answers 503.
# The install verifies the first, refuses the second, and leaves the third pending. The oauth
# app's OpenActivity then opens links as an app opens links it was sent, and droiduin-system
# (on a runtime dir of the test's) routes them:
#  1. https://links.test/item/1: in the app (started in the background), which reports
#     links.test verified, the others not, link handling allowed;
#  2. https://other.test/item/2 (unverified): in the browser, through the portal;
#  3. https://down.test/item/3 once its check is due again (its next check moved to the past)
#     and its site answers: still the browser, while the broker has droiduin verify-links
#     check it in the background; the next link, https://down.test/item/4, opens in the app;
#  4. the user chose the app for other.test (link_hosts): https://other.test/item/5 opens in
#     it; with "Open supported links" off (open_links = "false"), https://links.test/item/6
#     goes to the browser.
# Skips without dbus-daemon.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
if ! command -v dbus-daemon > /dev/null; then
    echo "skip: oauth (no dbus-daemon)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/oauth/build.sh > /dev/null
sh tests/apks/applinks/build.sh > /dev/null 2>&1
sh tests/build.sh -p droiduin -p system
sh tests/build.sh -p dbus-lite --example fake_open_uri_portal

work=$PWD/target/framework-tests/oauth
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
# The desktop's applications and defaults are the test's own: none but what it writes.
XDG_DATA_DIRS=$work/data-dirs
XDG_CONFIG_HOME=$work/config
XDG_CONFIG_DIRS=$work/config-dirs
export DROIDUIN_ROOT XDG_DATA_HOME XDG_DATA_DIRS XDG_CONFIG_HOME XDG_CONFIG_DIRS
# droiduin-system's socket and the sandbox's run dirs: never the desktop's (the gate gives
# each step its own). A short path, as the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/droiduin-oauth.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
# Off the desktop's session bus: only the test's portal bus is reachable.
unset WAYLAND_DISPLAY
export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
droiduin=$PWD/target/debug/droiduin
pkg=com.example.oauth
entry=$XDG_DATA_HOME/applications/droiduin-$pkg.desktop

bus_pid=
portal_pid=
server_pid=
app=
cleanup() {
    for p in $app $portal_pid $server_pid $bus_pid; do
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
# wait_for <file> <pattern> [seconds]: up to 60 s (or seconds) for a line matching pattern.
wait_for() {
    i=0
    until grep -q -- "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -le $((${3:-60} * 10)) ] || fail "timed out waiting for '$2' in $1"
        sleep 0.1
    done
}

"$droiduin" install --framework target/framework tests/apks/oauth/build/oauth.apk \
    > "$work/install.log" 2>&1 || fail "install"
grep -q '^MimeType=.*x-scheme-handler/com\.example\.oauth;' "$entry" ||
    fail "the entry claims no com.example.oauth links: $(cat "$entry")"
mkdir -p "$DROIDUIN_ROOT/system"
ln -s "$PWD/target/framework" "$DROIDUIN_ROOT/system/framework"

mkdir -p "$work/links"
python3 -I tests/framework/oauth-server.py "$work/port" "$work/links" > "$work/server.log" 2>&1 &
server_pid=$!
i=0
until [ -s "$work/port" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no sign-in server"
    sleep 0.1
done
port=$(cat "$work/port")
# The App Links sites (below), for installs and droiduin-system, which the sign-in runs
# already start.
export DROIDUIN_ASSETLINKS_URL="http://127.0.0.1:$port/assetlinks/{host}"

# The desktop's browser: records each link; fetches the sign-in server's pages and hands
# their redirect to the desktop, which runs the Exec of the entry claiming its scheme.
browsed=$work/browsed
cat > "$work/browser" << EOF
#!/bin/sh
printf '%s\n' "\$1" >> "$browsed"
case \$1 in
    http://127.0.0.1:$port/*) ;;
    *) exit 0 ;;
esac
location=\$(python3 -I -c '
import http.client, sys, urllib.parse
url = urllib.parse.urlsplit(sys.argv[1])
c = http.client.HTTPConnection(url.netloc)
c.request("GET", url.path + "?" + url.query)
print(c.getresponse().getheader("Location"))' "\$1")
exec=\$(sed -n 's/^Exec=//p' "$entry" | head -1)
eval "\$(printf '%s\n' "\$exec" | sed 's|%u|"\$location"|')" >> "$work/redirect.log" 2>&1
EOF
chmod +x "$work/browser"

# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-oauth-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$work/bus.conf"
dbus-daemon --config-file="$work/bus.conf" --nofork > /dev/null 2>&1 &
bus_pid=$!
sleep 0.3
target/debug/examples/fake_open_uri_portal "$addr" "$work/browser" > "$work/portal.log" 2>&1 &
portal_pid=$!
wait_for "$work/portal.log" '^ready$' 5

auth=http://127.0.0.1:$port/authorize
redirect='com.example.oauth:/oauth2redirect?code=c0de-42&state=s7a7e'
for mode in sandboxed unsandboxed; do
    log=$work/$mode.log
    : > "$browsed"
    case $mode in
        sandboxed) set -- ;;
        unsandboxed) set -- DROIDUIN_NO_USERNS=1 ;;
    esac
    env "$@" DROIDUIN_PORTAL_BUS="$addr" timeout 120 "$droiduin" run \
        -J-Ddroiduin.headless=1 "$pkg" --action com.example.oauth.SIGN_IN \
        --extra "auth=$auth" > "$log" 2>&1 &
    app=$!
    wait "$app" || fail "$mode: the app exited nonzero"
    app=
    got=$(sed -n 's/^D\/OAuth: //p' "$log" | sed 's/ version=.*//')
    want="default=droiduin.browser
browser=droiduin.browser/droiduin.browser.BrowserActivity full=true label=Browser
signatures=1
customtabs=false
https=1 first=droiduin.browser
bind=false
sign-in page opened
redirect $redirect
auth new intent $redirect
code=c0de-42 state=ok"
    if [ "$got" != "$want" ]; then
        printf '%s\n' "$want" > "$work/$mode.want"
        printf '%s\n' "$got" > "$work/$mode.got"
        diff -u "$work/$mode.want" "$work/$mode.got" >&2 || true
        fail "$mode: the sign-in differs"
    fi
    want_browsed="https://example.org/by-name
$auth?redirect_uri=com.example.oauth%3A%2Foauth2redirect&state=s7a7e"
    [ "$(cat "$browsed")" = "$want_browsed" ] ||
        fail "$mode: the browser opened: $(cat "$browsed")"
    grep -q 'AndroidRuntime' "$log" && fail "$mode: the app crashed"
done
[ "$(grep -c '^OpenURI ' "$work/portal.log")" = 4 ] || fail "portal calls"
[ "$(grep -c '^authorize state=s7a7e$' "$work/server.log")" = 2 ] || fail "sign-in requests"

# App Links.
links=$work/links
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
fp=$("$sdk/build-tools/${BUILD_TOOLS:-36.0.0}/apksigner" verify --print-certs \
    tests/apks/applinks/build/applinks.apk 2> /dev/null | sed -n 's/.*SHA-256 digest: //p')
[ -n "$fp" ] || fail "no certificate digest of the applinks APK"
# statement <file> <sha256 hex>: a statement list delegating link handling to the app (the
# digest written as Android's tools do, upper case with colons), after an unrelated one.
statement() {
    python3 -I -c '
import json, sys
fp = ":".join(sys.argv[2][i:i + 2] for i in range(0, len(sys.argv[2]), 2)).upper()
target = {"namespace": "android_app", "package_name": "com.example.applinks",
          "sha256_cert_fingerprints": [fp]}
json.dump([{"relation": ["delegate_permission/common.get_login_creds"], "target": target},
           {"relation": ["delegate_permission/common.handle_all_urls"], "target": target}],
          open(sys.argv[1], "w"))' "$1" "$2"
}
statement "$links/links.test.json" "$fp"
statement "$links/other.test.json" "$(printf '%064d' 0)"
: > "$links/down.test.down"
"$droiduin" install --framework target/framework tests/apks/applinks/build/applinks.apk \
    > "$work/applinks-install.log" 2>&1 || fail "applinks install"
grep -qx 'Opens links of links.test' "$work/applinks-install.log" ||
    fail "the install verified no links.test: $(cat "$work/applinks-install.log")"
domains=$DROIDUIN_ROOT/data/app/com.example.applinks/domains
states() { cut -f 1,2 "$domains" | sed 1d | tr '\t\n' ' ;'; }
[ "$(states)" = "links.test verified;other.test unverified;down.test pending;" ] ||
    fail "domain states after the install: $(states)"
# Full logs for the app the broker starts (`run --log`), as the hub's switch sets them.
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
applog=$DROIDUIN_ROOT/log/com.example.applinks.log
opened=0
# open_link <url> app|browser: the oauth app opens <url>; it must reach the app or the
# browser.
open_link() {
    log=$work/open-${1##*/}.log
    env DROIDUIN_PORTAL_BUS="$addr" timeout 120 "$droiduin" run \
        -J-Ddroiduin.headless=1 "$pkg" --action com.example.oauth.OPEN --extra "url=$1" \
        > "$log" 2>&1 &
    app=$!
    wait "$app" || fail "opening $1: the app exited nonzero"
    app=
    grep -q "^D/OAuth: opened $1\$" "$log" || fail "opening $1: not opened"
    case $2 in
        app)
            opened=$((opened + 1))
            # The app's log is rotated at each run: count its runs' lines in all of them.
            i=0
            until [ "$(cat "$applog"* 2> /dev/null | grep -c '^I/AppLinks: opened ')" -ge $opened ]; do
                i=$((i + 1))
                [ $i -le 600 ] || fail "$1 did not open in the app"
                sleep 0.1
            done
            cat "$applog"* | grep -q "^I/AppLinks: opened $1 states " ||
                fail "the app opened something else than $1"
            ;;
        browser)
            wait_for "$browsed" "^$1\$" 30
            ;;
    esac
}
: > "$browsed"
open_link https://links.test/item/1 app
cat "$applog"* | grep -qF 'states {down.test=0, links.test=2, other.test=0} allowed=true' ||
    fail "the app's own domain states: $(grep '^I/AppLinks' "$applog"*)"
open_link https://other.test/item/2 browser
# down.test answers now, and its check is due (as ten minutes after the install).
rm "$links/down.test.down"
statement "$links/down.test.json" "$fp"
sed -i 's/^\(down\.test\tpending\t\).*/\10/' "$domains"
open_link https://down.test/item/3 browser
wait_for "$domains" "$(printf '^down\\.test\tverified\t')" 60
open_link https://down.test/item/4 app
printf '[app."com.example.applinks"]\nlink_hosts = "other.test"\n' \
    > "$DROIDUIN_ROOT/data/system/permissions.toml"
open_link https://other.test/item/5 app
printf '[app."com.example.applinks"]\nopen_links = "false"\n' \
    > "$DROIDUIN_ROOT/data/system/permissions.toml"
open_link https://links.test/item/6 browser
[ "$(cat "$applog"* | grep -c '^I/AppLinks: opened ')" = 3 ] ||
    fail "the app opened other links: $(cat "$applog"* | grep '^I/AppLinks')"
[ "$(wc -l < "$browsed")" = 3 ] || fail "the browser opened: $(cat "$browsed")"
[ "$(grep -c '^assetlinks down.test 200$' "$work/server.log")" = 1 ] ||
    fail "down.test's check: $(grep '^assetlinks' "$work/server.log")"
echo "ok: oauth (browser lookup, links to the browser through the portal, sign-in redirect back; sandboxed and unsandboxed; App Links verified at install and later, opened in the app or the browser)"
