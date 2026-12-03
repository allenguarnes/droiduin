#!/bin/sh
# Opt-in test of an app's Open by default section in the hub (inside a headless cage,
# tools/wl-inject, 1100x700), with the oauth and applinks test APKs installed in a prefix
# under target/ and host settings off (DROIDUIN_HOST=none). As tests/framework/oauth.sh, a
# local server stands in for the applinks domains' sites (DROIDUIN_ASSETLINKS_URL):
# links.test names the app's certificate, other.test another one, down.test answers 503, so
# the install leaves them verified, unverified and pending. The OAuth app starts out chosen
# for other.test (link_hosts).
#
# Hub run: `--page app:com.example.applinks` shows the domains (links.test verified,
# other.test opening in OAuth); choosing other.test for App Links takes it from OAuth
# (permissions.toml). down.test's site then answers: "Check again" verifies it
# (its domains file) and the page shows it verified. Screenshots: open-by-default*.png.
# Then droiduin-system routes links the OAuth app opens (as oauth.sh, the browser a stand-in
# behind a fake OpenURI portal): https://other.test/item/1 opens in App Links. In a second
# hub run, "Open supported links" off (open_links = "false"): https://links.test/item/2 goes
# to the browser, though the app runs, its domain verified.
#
# The hub gets a private D-Bus session with no service activation (tests/hub/bus.conf); the
# apps get none but the portal's bus, on a runtime dir of the test's. Skips when cage or
# dbus-daemon is missing. Not part of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
export DROIDUIN_VERBOSE=1 DROIDUIN_HOST=none DROIDUIN_AUDIO=null
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
command -v dbus-daemon > /dev/null || { echo "skip: no dbus-daemon"; exit 0; }
if [ -z "${HUB_LINKS_SESSION:-}" ]; then
    HUB_LINKS_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p system -p wl-inject
sh tests/build.sh -p dbus-lite --example fake_open_uri_portal
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/oauth/build.sh > /dev/null
sh tests/apks/applinks/build.sh > /dev/null 2>&1

root=$PWD/target/hub-tests/open-by-default
rm -rf "$root" && mkdir -p "$root/config" "$root/config-dirs" "$root/data-dirs" "$root/links"
DROIDUIN_ROOT=$root/prefix
XDG_DATA_HOME=$root/xdg
XDG_DATA_DIRS=$root/data-dirs
XDG_CONFIG_HOME=$root/config
XDG_CONFIG_DIRS=$root/config-dirs
export DROIDUIN_ROOT XDG_DATA_HOME XDG_DATA_DIRS XDG_CONFIG_HOME XDG_CONFIG_DIRS
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path:
# socket paths under it must fit in sun_path.
rt=$(mktemp -d "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/droiduin-obd.XXXXXX")
export XDG_RUNTIME_DIR="$rt"
droiduin=$PWD/target/debug/droiduin
perms=$DROIDUIN_ROOT/data/system/permissions.toml
domains=$DROIDUIN_ROOT/data/app/com.example.applinks/domains

pids=
app=
cleanup() {
    for p in $app $pids; do
        kill "$p" 2> /dev/null || true
    done
    rm -rf "$rt"
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    for f in "$root"/*.log; do
        [ -f "$f" ] && tail -40 "$f" | sed "s|^|  ${f##*/}: |" >&2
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

# The domains' sites (tests/framework/oauth-server.py), for the installs and the checks.
python3 -I tests/framework/oauth-server.py "$root/port" "$root/links" > "$root/server.log" 2>&1 &
pids="$pids $!"
wait_for "$root/port" . 10
export DROIDUIN_ASSETLINKS_URL="http://127.0.0.1:$(cat "$root/port")/assetlinks/{host}"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
fp=$("$sdk/build-tools/${BUILD_TOOLS:-36.0.0}/apksigner" verify --print-certs \
    tests/apks/applinks/build/applinks.apk 2> /dev/null | sed -n 's/.*SHA-256 digest: //p')
[ -n "$fp" ] || fail "no certificate digest of the applinks APK"
# statement <file> <sha256 hex>: a statement list delegating link handling to applinks.
statement() {
    python3 -I -c '
import json, sys
fp = ":".join(sys.argv[2][i:i + 2] for i in range(0, len(sys.argv[2]), 2)).upper()
json.dump([{"relation": ["delegate_permission/common.handle_all_urls"],
            "target": {"namespace": "android_app", "package_name": "com.example.applinks",
                       "sha256_cert_fingerprints": [fp]}}], open(sys.argv[1], "w"))' "$1" "$2"
}
statement "$root/links/links.test.json" "$fp"
statement "$root/links/other.test.json" "$(printf '%064d' 0)"
: > "$root/links/down.test.down"

"$droiduin" install --framework target/framework tests/apks/oauth/build/oauth.apk \
    > "$root/install.log" 2>&1 || fail "oauth install"
"$droiduin" install --framework target/framework tests/apks/applinks/build/applinks.apk \
    >> "$root/install.log" 2>&1 || fail "applinks install"
mkdir -p "$DROIDUIN_ROOT/system"
ln -s "$PWD/target/framework" "$DROIDUIN_ROOT/system/framework"
states() { cut -f 1,2 "$domains" | sed 1d | tr '\t\n' ' ;'; }
[ "$(states)" = "links.test verified;other.test unverified;down.test pending;" ] ||
    fail "domain states after the install: $(states)"
printf '[app."com.example.oauth"]\nlink_hosts = "other.test"\n' > "$perms"
# Full logs for the app the broker starts (`run --log`).
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"

# run_hub NAME: runs the steps in $root/NAME.steps on applinks' page, logging to
# $root/NAME.log. wl-inject drops the inherited session bus; the hub gets the private one.
run_hub() {
    target/debug/wl-inject --size 1100x700 --log "$root/$1.log" --script "$root/$1.steps" -- \
        env DBUS_SESSION_BUS_ADDRESS="$DBUS_SESSION_BUS_ADDRESS" target/debug/droiduin-hub \
        --page app:com.example.applinks || fail "wl-inject failed ($1)"
}

# down.test's site answers from now on; the domains file still says pending until a check.
rm "$root/links/down.test.down"
statement "$root/links/down.test.json" "$fp"

# Coordinates: applinks' page scrolled to its end shows Open by default with its switch at
# (989,14), other.test's checkbox at (884,160) and Check again at (948,306): Storage and
# data (with its Architecture row) follows it.
cat > "$root/choose.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page com.example.applinks"
wait 500
scroll 700 400 0 20
wait 500
screenshot $root/open-by-default.png
click 884 160
wait-log "^hub: com.example.applinks link host other.test = true .taken from ..com.example.oauth...$"
wait 300
screenshot $root/open-by-default-chosen.png
click 948 306
wait-log "^hub: droiduin verify-links: done" 30000
wait 500
scroll 700 400 0 20
wait 500
screenshot $root/open-by-default-checked.png
EOF
run_hub choose
python3 -I -c '
import sys, tomllib
apps = tomllib.load(open(sys.argv[1], "rb"))["app"]
assert apps["com.example.applinks"]["link_hosts"] == "other.test", apps
assert "link_hosts" not in apps.get("com.example.oauth", {}), apps
' "$perms" || fail "permissions.toml after the choice: $(cat "$perms")"
[ "$(states)" = "links.test verified;other.test unverified;down.test verified;" ] ||
    fail "domain states after Check again: $(states)"

# The desktop's browser behind a fake OpenURI portal on a private bus (no activation): it
# only records the links it gets.
browsed=$root/browsed
: > "$browsed"
printf '#!/bin/sh\nprintf "%%s\\n" "$1" >> "%s"\n' "$browsed" > "$root/browser"
chmod +x "$root/browser"
addr="unix:abstract=droiduin-obd-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$root/portal-bus.conf"
dbus-daemon --config-file="$root/portal-bus.conf" --nofork > /dev/null 2>&1 &
pids="$pids $!"
sleep 0.3
target/debug/examples/fake_open_uri_portal "$addr" "$root/browser" > "$root/portal.log" 2>&1 &
pids="$pids $!"
wait_for "$root/portal.log" '^ready$' 5

applog=$DROIDUIN_ROOT/log/com.example.applinks.log
opened=0
# open_link <url> app|browser: the OAuth app opens <url> as an app opens a link it was sent;
# droiduin-system must route it to App Links or the browser.
open_link() {
    log=$root/open-${1##*/}.log
    env -u WAYLAND_DISPLAY DBUS_SESSION_BUS_ADDRESS="unix:path=$root/no-bus" \
        DROIDUIN_PORTAL_BUS="$addr" timeout 120 "$droiduin" run -J-Ddroiduin.headless=1 \
        com.example.oauth --action com.example.oauth.OPEN --extra "url=$1" > "$log" 2>&1 &
    app=$!
    wait "$app" || fail "opening $1: the app exited nonzero"
    app=
    grep -q "^D/OAuth: opened $1\$" "$log" || fail "opening $1: not opened"
    case $2 in
        app)
            opened=$((opened + 1))
            i=0
            until [ "$(cat "$applog"* 2> /dev/null | grep -c '^I/AppLinks: opened ')" -ge $opened ]; do
                i=$((i + 1))
                [ $i -le 600 ] || fail "$1 did not open in App Links"
                sleep 0.1
            done
            cat "$applog"* | grep -q "^I/AppLinks: opened $1 states " ||
                fail "App Links opened something else than $1"
            ;;
        browser) wait_for "$browsed" "^$1\$" 30 ;;
    esac
}
open_link https://other.test/item/1 app
cat "$applog"* | grep -qF 'states {down.test=2, links.test=2, other.test=1} allowed=true' ||
    fail "App Links' own domain states: $(grep '^I/AppLinks' "$applog"*)"

cat > "$root/off.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page com.example.applinks"
wait 500
scroll 700 400 0 20
wait 500
click 989 14
wait-log "^hub: com.example.applinks open supported links = false"
wait 300
screenshot $root/open-by-default-off.png
EOF
run_hub off
grep -q '^open_links = "false"$' "$perms" || fail "open_links: $(cat "$perms")"
open_link https://links.test/item/2 browser
[ "$(cat "$applog"* | grep -c '^I/AppLinks: opened ')" = 1 ] ||
    fail "App Links opened other links: $(cat "$applog"* | grep '^I/AppLinks')"
echo "ok: open by default (a domain chosen in the hub, taken from another app; Check again verifies it; links routed by the choice and the switch)"
