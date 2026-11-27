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
# Runs sandboxed (the host process calls the portal) and unsandboxed. Skips without
# dbus-daemon.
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
sh tests/build.sh -p droiduin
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

python3 -I tests/framework/oauth-server.py "$work/port" > "$work/server.log" 2>&1 &
server_pid=$!
i=0
until [ -s "$work/port" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no sign-in server"
    sleep 0.1
done
port=$(cat "$work/port")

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
echo "ok: oauth (browser lookup, links to the browser through the portal, sign-in redirect back; sandboxed and unsandboxed)"
