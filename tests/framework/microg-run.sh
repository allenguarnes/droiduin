#!/bin/sh
# Opt-in end-to-end test of real microG (the release the hub's Components page pins), offline.
# The APKs are never committed: they are looked for in $DROIDUIN_MICROG_APKS (default
# target/microg-dl, as the pinned file names) and the test skips without them; pass --fetch
# to download them from microG's GitHub release (checked against their SHA-256).
#
# microG talks to Google on its own, so everything after the download runs in a new
# network namespace with no interface but a loopback and a dummy link (a default route that
# drops everything, so apps see a network), with the host resolver's sockets
# (systemd-resolved, avahi, nscd) hidden: no route to Google, no name lookups. The test
# checks that before starting anything and fails otherwise. Nothing signs in to Google: the
# only server is tests/framework/google-fake.py on the namespace's loopback. The apps find it
# as a user would point them anywhere: Google's host names resolve to 127.0.0.1 through a test
# DNS server (tests/framework/dns-server.py, also on the loopback) set as the prefix's custom
# DNS server (the hub's Networking page), which Droiduin's resolver asks for every app's
# lookups (an app never reads the host's /etc/hosts); and the fake reaches them as another
# app's server (tests/framework/app-server.sh). They trust it through a test CA made for this
# run in bind-mounted copies of the JDK trust store and the host CA bundle (both mounts exist
# only inside the test's namespace; the product has no test hooks for it). Account secrets
# use the file fallback (never the desktop keyring).
#
# In a fresh prefix: installs GmsCore and the Companion as the Components page does
# (--installer droiduin-component, microG's own certificate), then
# - opens microG's Self-Check in a headless cage (tools/wl-inject) and reads its results from
#   the view dump: signature spoofing, both packages installed with the right signature,
#   the permissions it asks for, battery optimizations (the legacy Services Framework,
#   GsfProxy, isn't part of the release and is reported missing, as on a phone without it;
#   the work profile check fails as for a microG installed as a user app on a phone without a
#   work profile: INTERACT_ACROSS_USERS is a signature permission it doesn't hold);
# - fused location (GoogleLocationManagerService) with microG's location answer Allow and a
#   fake GeoClue (tests/framework/location.sh's) on a private bus: the client (gmsclient's
#   location round) with Allow gets the fake's fix and last location; with Allow privately
#   nothing, though microG holds that fix (microG checks its clients' app ops, which
#   droiduin-system answers: never the user's own data to an app allowed only stand-in data);
#   with microG at Allow privately, both get the stand-in place;
# - location settings (the client asks microG as SettingsClient.checkLocationSettings does):
#   with microG at Allow privately they pass without a dialog; with microG at Allow and no
#   location service, microG's "turn on device location" dialog opens in a headless cage, OK
#   tells why and asks for the hub's Privacy page, microG shows the dialog again, and Back
#   cancels it (the client gets RESULT_CANCELED). Apps never find the user's own hub on PATH;
# - a client app (tests/apks/gmsclient, targeting API 35 with no <queries>, as Instagram:
#   droiduin-system sees microG's packages as force-queryable system packages) speaking
#   Google Play services' binder protocol binds microG's Clearcut logger service (which
#   starts microG in the background through droiduin-system), calls IGmsServiceBroker.getService and gets the API's binder back in
#   IGmsCallbacks.onPostInitComplete, from microG's uid;
# - the same client reads the Gservices provider (content://com.google.android.gsf.gservices):
#   a value stored in microG's gservices database (as check-in would store it) comes back for
#   its prefix, and an unknown prefix gives null, as microG answers.
# - an app with no <queries> (tests/apks/signin, targeting API 35, as Instagram) sees both
#   packages, force-queryable system packages, as Google's client library checks them:
#   enabled, recent enough, Google's certificate through microG's spoofing;
# - sign-in: that client calls AccountManager.addAccount for com.google from
#   its activity; microG's authenticator answers with its LoginActivity, which the client
#   starts across apps into microG's own :ui process (the authenticator response crossing
#   processes), and which exchanges the OAuth token the client passed (as a finished web
#   sign-in leaves it; the WebView part is not covered here) at the fake's auth endpoint:
#   the account lands in droiduin-system's store, the master token in its secrets file, and
#   the client gets the account's name back (it is not visible to the client afterwards);
# - with that account and microG's licensing turned on, a Play licensing client (tests/apks/lvlclient) binds the
#   Companion's ILicensingService across apps and checks its license twice: the Companion
#   gets a token for the account from microG's authenticator (droiduin-system's account
#   manager, caller identity from the broker), asks the fake's checkLicense, and answers
#   LICENSED and NOT_LICENSED with the signed data of each nonce;
# - the Google device check (the hub's switch, `droiduin microg device-check`), off by
#   default: on has microG's own setup service (ProvisionService, started through
#   droiduin-system as microG) turn on device registration, SafetyNet and DroidGuard in
#   microG's settings, read back from its shared preferences, and microG then tries to check
#   in (the request reaches the fake, which has no answer for it: no device is registered);
#   off turns the three off again;
# - push notifications (`droiduin microg push`), off by default: on has microG register this
#   device (the fake answers now) and connect to Google's push server (the fake's). A client
#   registers for push messages as Google's library does and exits; microG then stays
#   connected with no client past the background settle time (shortened here), its alarms
#   sending heartbeats; a message starts the closed client's receiver, which acknowledges it
#   and starts its service, and the client exits again. With microG and droiduin-system
#   ended, the session's start (`droiduin boot-completed`) connects it again. The device
#   check turned on and off meanwhile leaves the registration on; push off closes the
#   connection and turns the registration off;
# - then, its clients gone, microG and the Companion exit (background limits, idle exit).
# Startup and binding times are printed.
set -eu
cd "$(dirname "$0")/../.."

dl=${DROIDUIN_MICROG_APKS:-$PWD/target/microg-dl}
release=https://github.com/microg/GmsCore/releases/download/v0.3.18.252432
gms=com.google.android.gms-252432036.apk
gms_sha=1094fa60ace2367ac52bd08d1bd4f33fa8144ba930e355121b28234b8ebbf382
vending=com.android.vending-84022636.apk
vending_sha=3f1bde2f72bca746fbb53b61a32c2a85fcb026f886ee96d6fe9a05de9a6c6d5b

if [ -z "${DROIDUIN_MICROG_OFFLINE:-}" ]; then
    for f in "$gms:$gms_sha" "$vending:$vending_sha"; do
        apk=$dl/${f%%:*}
        if [ ! -f "$apk" ]; then
            if [ "${1:-}" != "--fetch" ]; then
                echo "skip: microg-run ($apk missing; run with --fetch to download microG)"
                exit 0
            fi
            mkdir -p "$dl"
            curl -sSfL --retry 3 -o "$apk.part" "$release/${f%%:*}"
            mv "$apk.part" "$apk"
        fi
        echo "${f#*:}  $apk" | sha256sum -c --quiet
    done
    # Build before going offline (cargo may fetch crates).
    [ -f target/framework/framework.jar ] || sh framework/build.sh
    [ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
    [ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
    sh tests/apks/gmsclient/build.sh > /dev/null
    sh tests/apks/lvlclient/build.sh > /dev/null
    sh tests/apks/signin/build.sh > /dev/null
    sh tests/apks/pushclient/build.sh > /dev/null 2>&1
    sh tests/build.sh -p droiduin -p system -p wl-inject
    sh tests/build.sh -p dbus-lite --example fake_geoclue
    empty=$PWD/target/framework-tests/microg-run-empty
    mkdir -p "$empty"
    # The fake's names, its certificate from a CA made for this run, and trust stores that
    # add that CA (the JDK's, for the apps' Java TLS; the host bundle, for AndroidCAStore).
    fake=$PWD/target/framework-tests/microg-run-fake
    rm -rf "$fake" && mkdir -p "$fake"
    names="android.googleapis.com play-fe.googleapis.com accounts.google.com www.googleapis.com android.clients.google.com mtalk.google.com"
    # The test DNS server's zone: each name at the loopback.
    echo "$names" | sed 's/\([^ ]*\)/\1=127.0.0.1/g; s/ /,/g' > "$fake/zone"
    openssl req -x509 -newkey rsa:2048 -nodes -keyout "$fake/ca.key" -out "$fake/ca.pem" \
        -days 2 -subj "/CN=Droiduin test CA (microg-run)" \
        -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign 2> /dev/null
    openssl req -newkey rsa:2048 -nodes -keyout "$fake/server.key" -out "$fake/server.csr" \
        -subj "/CN=droiduin-google-fake" 2> /dev/null
    printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\n' \
        "$(echo "$names" | sed 's/\([^ ]*\)/DNS:\1/g; s/ /,/g')" > "$fake/server.ext"
    openssl x509 -req -in "$fake/server.csr" -CA "$fake/ca.pem" -CAkey "$fake/ca.key" \
        -CAcreateserial -days 2 -extfile "$fake/server.ext" -out "$fake/server.pem" 2> /dev/null
    jdk_cacerts=$(realpath "${JAVA_HOME:?}/lib/security/cacerts")
    cp "$jdk_cacerts" "$fake/cacerts" && chmod u+w "$fake/cacerts"
    keytool -importcert -noprompt -storepass changeit -alias droiduin-test-ca \
        -file "$fake/ca.pem" -keystore "$fake/cacerts" > /dev/null 2>&1
    host_bundle=$(realpath /etc/ssl/certs/ca-certificates.crt 2> /dev/null || true)
    if [ -n "$host_bundle" ]; then
        cat "$host_bundle" "$fake/ca.pem" > "$fake/bundle.crt"
    fi
    # Root in a new user namespace to make the network namespace, hide the resolver sockets,
    # mount the trust stores, bring the loopback up and start the fake; then
    # back to this user's ids in a nested one (droiduin's sandbox maps them).
    exec unshare --user --map-root-user --net --mount sh -c '
        for d in /run/systemd/resolve /run/avahi-daemon /run/nscd /var/run/nscd; do
            if [ -d "$d" ]; then mount --bind "$0" "$d"; fi
        done
        mount --bind "$5/cacerts" "$6"
        if [ -n "$7" ]; then mount --bind "$5/bundle.crt" "$7"; fi
        ip link set lo up
        # A default route over a dummy link, so apps see a network (microG checks in only
        # with one); what is sent there is dropped.
        ip link add dummy0 type dummy
        ip addr add 10.99.0.2/24 dev dummy0
        ip link set dummy0 up
        ip route add default via 10.99.0.1 dev dummy0
        python3 -I "$8" "$5/server.pem" "$5/server.key" "$5/requests.log" 2> "$5/server.err" &
        server=$!
        for _ in $(seq 50); do
            grep -q ready "$5/requests.log" 2> /dev/null && break
            sleep 0.1
        done
        unshare --user --map-user="$1" --map-group="$2" \
            env DROIDUIN_MICROG_OFFLINE=1 DROIDUIN_MICROG_APKS="$3" DROIDUIN_GOOGLE_FAKE="$5" \
            sh "$4"
        rc=$?
        kill "$server"
        exit $rc' \
        "$empty" "$(id -u)" "$(id -g)" "$dl" "$0" "$fake" "$jdk_cacerts" "$host_bundle" \
        "$PWD/tests/framework/google-fake.py"
fi

# Offline from here: only a loopback and a dummy interface, and no host name resolves.
if [ "$(awk 'NR > 2 { sub(":", "", $1); print $1 }' /proc/self/net/dev | sort | tr '\n' ' ')" != "dummy0 lo " ]; then
    echo "FAIL: not isolated: network interfaces $(awk 'NR > 2 { print $1 }' /proc/self/net/dev)" >&2
    exit 1
fi
if getent hosts www.google.com > /dev/null 2>&1; then
    echo "FAIL: not isolated: www.google.com resolves" >&2
    exit 1
fi
if ! grep -q '^ready$' "$DROIDUIN_GOOGLE_FAKE/requests.log" 2> /dev/null; then
    echo "FAIL: the fake Google server did not start:" >&2
    cat "$DROIDUIN_GOOGLE_FAKE/server.err" >&2
    exit 1
fi

# Detailed logs: the checks read Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1 DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_KEYRING=file
# Apps the broker starts inherit its environment: never a window on the desktop, never the
# desktop's session bus (its keyring).
unset WAYLAND_DISPLAY DISPLAY DBUS_SESSION_BUS_ADDRESS DROIDUIN_KEYRING_BUS
# Nor the user's own hub, which an app opening a settings page finds on PATH.
PATH=$(printf '%s' "$PATH" | tr ':' '\n' | while read -r dir; do
    [ -x "$dir/droiduin-hub" ] || printf '%s:' "$dir"
done)
export PATH="${PATH%:}"
t=$PWD/target/framework-tests/microg-run
rm -rf "$t" && mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's. A short path (socket
# paths under it, and wl-inject's own runtime dir, must fit in sun_path): the gate's per-step
# dir, else a private one in the user's runtime dir, removed at exit.
cleanup=:
trap 'eval "$cleanup"' EXIT
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    XDG_RUNTIME_DIR=$(mktemp -d "${XDG_RUNTIME_DIR:-/tmp}/droiduin-microg.XXXXXX")
    export XDG_RUNTIME_DIR
    cleanup='rm -rf "$XDG_RUNTIME_DIR"'
fi
# The apps reach the fake as another app's server (the namespace's own services are out of
# their reach).
. tests/framework/app-server.sh
app_server 443
app_server 5228
# Google's names, for the apps: the test DNS server, the prefix's custom DNS server below.
python3 -I -u tests/framework/dns-server.py "$t/dns-ports" "$(cat "$DROIDUIN_GOOGLE_FAKE/zone")" \
    > "$t/dns.log" 2>&1 &
dns=$!
cleanup="kill $dns 2> /dev/null; $cleanup"
for _ in $(seq 100); do
    [ -f "$t/dns-ports" ] && break
    sleep 0.1
done
dns_port=$(sed -n 's/^plain //p' "$t/dns-ports" 2> /dev/null)
if [ -z "$dns_port" ]; then
    echo "FAIL: the test DNS server did not start:" >&2
    cat "$t/dns.log" >&2
    exit 1
fi
fw=$PWD/target/framework
d=target/debug/droiduin
fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}

for apk in "$DROIDUIN_MICROG_APKS/$gms" "$DROIDUIN_MICROG_APKS/$vending"; do
    $d install --installer droiduin-component --framework "$fw" "$apk" > "$t/install.log" 2>&1 || {
        echo "FAIL: installing $apk:" >&2
        cat "$t/install.log" >&2
        exit 1
    }
done
$d install --framework "$fw" tests/apks/gmsclient/build/gmsclient.apk > /dev/null 2>&1
$d install --framework "$fw" tests/apks/lvlclient/build/lvlclient.apk > /dev/null 2>&1
$d install --framework "$fw" tests/apks/signin/build/signin.apk > /dev/null 2>&1
$d install --framework "$fw" tests/apks/pushclient/build/pushclient.apk > /dev/null 2>&1
# microG's licensing setting (off by default), in its default shared preferences, and the
# shortest push heartbeat (1 minute) on every network.
prefs=$t/prefix/data/data/com.google.android.gms/shared_prefs
mkdir -p "$prefs"
cat > "$prefs/com.google.android.gms_preferences.xml" <<PREFS
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="vending_licensing" value="true" />
    <string name="gcm_network_wifi">1</string>
    <string name="gcm_network_other">1</string>
</map>
PREFS

# A fake GeoClue (tests/framework/location.sh's) on a private bus for the fused location
# round, set up before anything runs: the broker and the apps it starts take its address.
# A socket path, not an abstract one: abstract sockets stay in the test's network namespace,
# and the sandbox's bus proxy for microG (which has INTERNET) runs in the app's own.
addr="unix:path=$XDG_RUNTIME_DIR/geoclue-bus"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$t/bus.conf"
dbus-daemon --config-file="$t/bus.conf" --nofork > "$t/bus.log" 2>&1 &
bus=$!
for _ in $(seq 100); do
    dbus-send --bus="$addr" --print-reply --dest=org.freedesktop.DBus /org/freedesktop/DBus \
        org.freedesktop.DBus.GetId > /dev/null 2>&1 && break
    sleep 0.1
done
target/debug/examples/fake_geoclue "$addr" > "$t/geoclue.log" 2>&1 &
geoclue=$!
cleanup="kill $bus $geoclue 2> /dev/null || true; $cleanup"
for _ in $(seq 100); do
    grep -qx ready "$t/geoclue.log" 2> /dev/null && break
    sleep 0.1
done
export DROIDUIN_GEOCLUE_BUS="$addr"
# Location answers Allow for microG and the client, before microG first starts (its
# sandbox lets it reach GeoClue by the answer it starts with).
permissions=$t/prefix/data/system/permissions.toml
printf '[network]\ndns_servers = "127.0.0.1:%s"\n' "$dns_port" >> "$permissions"
printf '[app."com.google.android.gms"]\nlocation = "allow"\n[app."com.example.gmsclient"]\nlocation = "allow"\n' \
    >> "$permissions"
# Self-Check (density 1 at 480x1000: every result fits the first layout's dump).
cat > "$t/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 120000
wait 1000
screenshot $t/selfcheck.png
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 480x1000 --log "$t/selfcheck.log" --script "$t/steps" -- \
    $d run --framework "$fw" -J-Ddroiduin.density=1 -J-Ddroiduin.dump_views=2 \
    com.google.android.gms --component 'org.microg.gms.ui.SelfCheckFragment$AsActivity' || {
    echo "FAIL: wl-inject failed; microG log:" >&2
    grep -v '\[INFO\]' "$t/selfcheck.log" >&2 || true
    exit 1
}
# "<name> <checked|unchecked>" per result, in order.
results=$(awk '
    / app:id\/self_check_name / { sub(/^[^"]*"/, ""); sub(/"$/, ""); name = $0 }
    / app:id\/self_check_result / { print name, ($0 ~ / checked / ? "checked" : "unchecked") }
    ' "$t/selfcheck.log")
check "self-check" "System spoofs signature: checked
microG Services installed: checked
microG Services has correct signature: checked
microG Companion / Play Store installed: checked
microG Companion / Play Store has correct signature: checked
microG Services Framework installed: unchecked
Permission to android.permission.ACCESS_COARSE_LOCATION: checked
Permission to android.permission.ACCESS_FINE_LOCATION: checked
Permission to android.permission.ACCESS_BACKGROUND_LOCATION: checked
Permission to android.permission.READ_EXTERNAL_STORAGE: checked
Permission to android.permission.WRITE_EXTERNAL_STORAGE: checked
Permission to android.permission.GET_ACCOUNTS: checked
Permission to android.permission.POST_NOTIFICATIONS: checked
Permission to android.permission.READ_PHONE_STATE: checked
Permission to android.permission.RECEIVE_SMS: checked
Permission to android.permission.SYSTEM_ALERT_WINDOW: checked
Permission to interact with work profile: unchecked
Battery optimizations ignored: checked" "$results"

# Fused location through microG, with microG's location answer Allow (the fake GeoClue's
# fix stands for the user's own location): the client with Allow gets the fix and its last
# location; with Allow privately it gets nothing, though microG holds that fix, as microG
# checks its client's app op before each delivery (droiduin-system: never the user's own
# data to an app allowed only stand-in data).
fused() { # the client's location lines, with more run options
    timeout 300 $d run --framework "$fw" -J-Ddroiduin.headless=1 -J-Dgmsclient.location=1 "$@" \
        com.example.gmsclient > "$t/fused.log" 2>&1 || {
        echo "FAIL: the fused location client exited nonzero:" >&2
        cat "$t/fused.log" >&2
        exit 1
    }
    cat "$t/fused.log" >> "$t/fused-all.log"
    grep '^D/GmsClient: ' "$t/fused.log" || true
}
check "fused location, Allow" "D/GmsClient: location api com.google.android.gms.location.internal.IGoogleLocationManagerService
D/GmsClient: location fix 48.8584,2.2945
D/GmsClient: location last 48.8584,2.2945
D/GmsClient: done" "$(fused)"
grep -h '^I/GmsClient: first fix' "$t/fused.log" | sed 's/^/  /'
sed -i '/^\[app."com.example.gmsclient"\]$/,/^location/s/"allow"/"private"/' "$permissions"
check "fused location, Allow privately" "D/GmsClient: location api com.google.android.gms.location.internal.IGoogleLocationManagerService
D/GmsClient: location fix none
D/GmsClient: location last none
D/GmsClient: done" "$(fused -J-Dgmsclient.wait=5)"
if ! grep -qx "Set DesktopId=droiduin-com.google.android.gms" "$t/geoclue.log"; then
    echo "FAIL: microG never asked GeoClue for the location:" >&2
    cat "$t/geoclue.log" >&2
    fail=1
fi
# microG at Allow privately: its location is the stand-in place (the prefix's default), which
# its clients get whether they hold Allow or Allow privately. Taking the user's location
# from microG stops it (its sandbox reached GeoClue); the next client starts it again.
sed -i '/^\[app."com.google.android.gms"\]$/,/^location/s/"allow"/"private"/' "$permissions"
gms_lock=$t/prefix/data/data/com.google.android.gms/.droiduin_launch.lock
for _ in $(seq 300); do
    flock -n "$gms_lock" true && break
    sleep 0.1
done
standin="D/GmsClient: location api com.google.android.gms.location.internal.IGoogleLocationManagerService
D/GmsClient: location fix 48.8566,2.3522
D/GmsClient: location last 48.8566,2.3522
D/GmsClient: done"
check "fused location, microG Allow privately, client Allow privately" "$standin" "$(fused)"
sed -i '/^\[app."com.example.gmsclient"\]$/,/^location/s/"private"/"allow"/' "$permissions"
check "fused location, microG Allow privately, client Allow" "$standin" "$(fused)"

# Location settings (SettingsClient.checkLocationSettings, a high-accuracy request): with
# microG at Allow privately its location is on (the stand-in place), so microG answers
# success and shows no dialog, whatever the client's own answer.
settings() { # the client's settings lines, with more run options
    timeout 300 $d run --framework "$fw" -J-Dgmsclient.settings=1 "$@" com.example.gmsclient \
        > "$t/settings.log" 2>&1 || {
        echo "FAIL: the location settings client exited nonzero:" >&2
        cat "$t/settings.log" >&2
        exit 1
    }
    grep '^D/GmsClient: ' "$t/settings.log" || true
}
check "location settings, microG Allow privately" "D/GmsClient: settings status 0 resolution false
D/GmsClient: done" "$(settings -J-Ddroiduin.headless=1)"
# microG at Allow with no location service (GeoClue gone): location is off and microG can't
# turn it on, so it asks for its "turn on device location" dialog, which the client starts
# for a result, in the test's cage. OK starts the location settings, which tell the user why
# (once) and come back at once with nothing changed, so microG shows its dialog again, as on a
# phone whose user leaves location off; Back then cancels it, and the client gets
# RESULT_CANCELED.
kill "$geoclue"
wait "$geoclue" 2> /dev/null || true
sed -i '/^\[app."com.google.android.gms"\]$/,/^location/s/"private"/"allow"/' "$permissions"
$d stop com.google.android.gms > /dev/null 2>&1 || true
for _ in $(seq 300); do
    flock -n "$gms_lock" true && break
    sleep 0.1
done
rt=$XDG_RUNTIME_DIR
cat > "$t/settings-steps" <<STEPS
wait-log "LocationSettingsCheckerActivity onCreate" 120000
wait 3000
screenshot $t/settings-dialog.png
click 410 645
wait 3000
screenshot $t/settings-ok.png
key Escape
wait-exit 60000
STEPS
target/debug/wl-inject --size 480x1000 --log "$t/settings-cage.log" --script "$t/settings-steps" \
    -- sh -c 'tail -n 0 -F "$DROIDUIN_ROOT/log/com.google.android.gms.log" 2> /dev/null &
        tp=$!
        WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
            "$2" run --framework "$3" -J-Dgmsclient.settings=1 com.example.gmsclient
        kill $tp' sh "$rt" "$PWD/$d" "$fw" > /dev/null 2>&1 || {
    echo "FAIL: wl-inject (location settings dialog) failed:" >&2
    cat "$t/settings-cage.log" >&2
    fail=1
}
export XDG_RUNTIME_DIR="$rt"
check "location settings, no location service" "D/GmsClient: settings status 6 resolution true
D/GmsClient: settings resolution result 0
D/GmsClient: done" "$(grep '^D/GmsClient: ' "$t/settings-cage.log" || true)"
# OK: the user told why (no notification server here), and the hub's page asked for (no hub
# here either); then the dialog again (a second window), which Back closed.
check "location settings, OK" "I/droiduin: no location service for com.google.android.gms, the desktop not told: DROIDUIN_HOST=none and no DROIDUIN_NOTIFICATIONS_BUS
[com.google.android.gms:ui] I/HostIntents: No droiduin-hub for android.settings.LOCATION_SOURCE_SETTINGS; ignored
I/droiduin: window 1: closed: hidden
I/droiduin: window 2: closed: hidden" "$(sed -n '/LocationSettingsCheckerActivity onCreate/,$p' \
    "$t/prefix/log/com.google.android.gms.log" | grep -e 'no location service' -e 'HostIntents' \
    -e 'window [0-9]*: closed' || true)"

# A Gservices value, as check-in would store it, in microG's database (its schema, version 3,
# as its gservices DatabaseHelper creates it on first use).
db=$t/prefix/data/data/com.google.android.gms/databases
mkdir -p "$db"
sqlite3 "$db/gservices.db" "
    CREATE TABLE IF NOT EXISTS main (name TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS overrides (name TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS saved_system (name TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS saved_secure (name TEXT PRIMARY KEY, value TEXT);
    PRAGMA user_version = 3;
    INSERT INTO main VALUES ('droiduin:test', '1');"

log=$(timeout 300 $d run --framework "$fw" -J-Ddroiduin.headless=1 com.example.gmsclient 2>&1) || {
    echo "FAIL: the client exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
echo "$log" > "$t/client.log"
check client "D/GmsClient: bind true
D/GmsClient: connected com.google.android.gms/org.microg.gms.clearcut.ClearcutLoggerService
D/GmsClient: broker com.google.android.gms.common.internal.IGmsServiceBroker remote=true
D/GmsClient: clearcut onPostInitComplete 0 com.google.android.gms.clearcut.internal.IClearcutLoggerService from=[com.google.android.gms] remote=true
D/GmsClient: gservices droiduin: [name, value] droiduin:test=1
D/GmsClient: gservices missing: null
D/GmsClient: done" "$(echo "$log" | grep '^D/GmsClient: ' || true)"

# Sign-in: addAccount for com.google starts microG's LoginActivity (its :ui process) with an
# OAuth token, which it exchanges at the fake for the account's master token.
signin=$(timeout 300 $d run --framework "$fw" -J-Ddroiduin.headless=1 com.example.signin 2>&1) || {
    echo "FAIL: the sign-in client exited nonzero:" >&2
    echo "$signin" >&2
    exit 1
}
echo "$signin" > "$t/signin.log"
check sign-in "D/SignIn: com.google.android.gms recent=true enabled=true google=true
D/SignIn: com.android.vending recent=true enabled=true google=true
D/SignIn: added droiduin.test@example.com com.google
D/SignIn: visible 0" "$(echo "$signin" | grep '^D/SignIn: ' || true)"
sys=$t/prefix/data/system_ce/0
check "account store" "account	com.google	droiduin.test@example.com" \
    "$(grep '^account' "$sys/accounts" 2> /dev/null || true)"
if ! grep -q "$(printf 'password\taas_et/droiduin-fake-master-token')" "$sys/accounts.secrets"; then
    echo "FAIL: the master token is not in the secrets file" >&2
    fail=1
fi

# Play licensing through the Companion, its auth token from microG's authenticator.
lvl=$(timeout 300 $d run --framework "$fw" -J-Ddroiduin.headless=1 com.example.lvlclient 2>&1) || {
    echo "FAIL: the licensing client exited nonzero:" >&2
    echo "$lvl" >&2
    exit 1
}
echo "$lvl" > "$t/lvl.log"
check licensing "D/LvlClient: nonce 1001: code 0 signed 0|1001|com.example.lvlclient signature true
D/LvlClient: nonce 2002: code 1 signed 1|2002|com.example.lvlclient signature true" \
    "$(echo "$lvl" | grep '^D/LvlClient: ' || true)"
requests=$(grep -v '^ready$' "$DROIDUIN_GOOGLE_FAKE/requests.log" || true)
for want in "POST android.googleapis.com/auth" "GET play-fe.googleapis.com/fdfe/apps/checkLicense"; do
    if ! echo "$requests" | grep -qx "$want"; then
        echo "FAIL: the fake got no $want; it got:" >&2
        echo "$requests" >&2
        fail=1
    fi
done

# The Google device check: off by default; on and off through microG's own setup service.
device_settings() { # "<key> <value>" of the three settings, sorted
    sed -n 's/.*<boolean name="\(checkin_enable_service\|safetynet_enabled\|droidguard_enabled\)" value="\([a-z]*\)".*/\1 \2/p' \
        "$prefs/com.google.android.gms_preferences.xml" | sort
}
# (droiduin-system may have exited since the last client: one started here starts microG
# with this framework.)
export DROIDUIN_FRAMEWORK="$fw"
check "device check, by default" off "$($d microg device-check 2>&1)"
check "device check on" on "$(timeout 120 $d microg device-check on 2>&1)"
check "device check, turned on" on "$($d microg device-check 2>&1)"
check "microG's settings, device check on" "checkin_enable_service true
droidguard_enabled true
safetynet_enabled true" "$(device_settings)"
# Device registration turned on: microG checks in at once (the fake has no answer for it).
for _ in $(seq 300); do
    grep -qx "POST android.clients.google.com/checkin" "$DROIDUIN_GOOGLE_FAKE/requests.log" && break
    sleep 0.1
done
if ! grep -qx "POST android.clients.google.com/checkin" "$DROIDUIN_GOOGLE_FAKE/requests.log"; then
    echo "FAIL: microG did not try to check in after the device check was turned on" >&2
    fail=1
fi
check "device check off" off "$(timeout 120 $d microg device-check off 2>&1)"
check "microG's settings, device check off" "checkin_enable_service false
droidguard_enabled false
safetynet_enabled false" "$(device_settings)"

# Push notifications, on as a user would turn them on: microG checks in (the fake answers
# now), then logs in to the push server with the device's Android ID.
google=$DROIDUIN_GOOGLE_FAKE/requests.log
wait_google() { # wait_google <line> <count> <seconds>: the fake's log has <line> that often
    for _ in $(seq $(($3 * 10))); do
        [ "$(grep -cx "$1" "$google")" -ge "$2" ] && return
        sleep 0.1
    done
    echo "FAIL: the fake has no $2 x '$1' after $3 s; its log:" >&2
    cat "$google" >&2
    fail=1
}
push_settings() {
    sed -n 's/.*<boolean name="\(checkin_enable_service\|gcm_enable_mcs_service\)" value="\([a-z]*\)".*/\1 \2/p' \
        "$prefs/com.google.android.gms_preferences.xml" | sort
}
settings_toml=$t/prefix/data/system/settings.toml
printf '[droiduin]\nfull_logs_until = "%s"\n[global]\nactivity_manager_constants = "%s"\n' \
    $(($(date +%s) + 3600)) "background_settle_time=2000,max_empty_time_millis=3000" \
    >> "$settings_toml"
client_log=$t/prefix/log/com.example.pushclient.log
client_lock=$t/prefix/data/data/com.example.pushclient/.droiduin_launch.lock
check "push, by default" off "$($d microg push 2>&1)"
: > "$DROIDUIN_GOOGLE_FAKE/checkin"
check "push on" on "$(timeout 120 $d microg push on 2>&1)"
check "push, turned on" on "$($d microg push 2>&1)"
check "microG's settings, push on" "checkin_enable_service true
gcm_enable_mcs_service true" "$(push_settings)"
login="mcs login android-1234567890abcde"
wait_google "$login" 1 60
check "push registration" "D/PushClient: token droiduin-fake-push-token error null" \
    "$(timeout 120 $d run --framework "$fw" -J-Ddroiduin.headless=1 com.example.pushclient 2>&1 \
        | grep '^D/PushClient: ' || true)"
# With no client: two heartbeats, a minute apart, on the first connection.
wait_google "mcs ping" 2 150
check "push connections" 1 "$(grep -cx "$login" "$google")"
push() { # push <text>: sent to the client, which isn't running; its lines about it
    if ! flock -n "$client_lock" true; then
        echo "FAIL: the push client still runs before $1" >&2
        fail=1
    fi
    echo "com.example.pushclient $1" > "$DROIDUIN_GOOGLE_FAKE/push"
    for _ in $(seq 600); do
        grep -q "PushClient: handled $1\$" "$client_log" 2> /dev/null && break
        sleep 0.1
    done
    check "push message $1" "message $1 from 123456789 ordered true
acknowledged true
handled $1" "$(sed -n '/PushClient: message '"$1"' /,$s/.*PushClient: //p' "$client_log")"
    for _ in $(seq 300); do
        flock -n "$client_lock" true && break
        sleep 0.1
    done
}
push one
wait_google "mcs ack" 1 10
# The session ends (droiduin-system and microG's launcher, with its sandbox, go at once) and
# starts again: BOOT_COMPLETED.
for name in droiduin-system droiduin; do
    for pid in $(pgrep -x "$name" || true); do
        if { tr '\0' '\n' < "/proc/$pid/environ"; } 2> /dev/null \
            | grep -qxF "DROIDUIN_ROOT=$t/prefix"; then
            kill -KILL "$pid" 2> /dev/null || true
        fi
    done
done
for _ in $(seq 300); do
    flock -n "$gms_lock" true && break
    sleep 0.1
done
wait_google "mcs closed" 1 10
$d boot-completed
wait_google "$login" 2 90
push two
# The device check keeps the registration both need; push off ends the connection.
timeout 120 $d microg device-check on > /dev/null 2>&1
check "device check off, push on" off "$(timeout 120 $d microg device-check off 2>&1)"
check "push, after the device check" on "$($d microg push 2>&1)"
check "push off" off "$(timeout 120 $d microg push off 2>&1)"
wait_google "mcs closed" 2 30
check "microG's settings, push off" "checkin_enable_service false
gcm_enable_mcs_service false" "$(push_settings)"

# Its clients gone, microG (started in the background for them) and the Companion exit:
# within Android's background settle time (60 s) plus the idle time, had they started
# services of their own.
waited=0
for pkg in com.google.android.gms com.android.vending; do
    lock="$t/prefix/data/data/$pkg/.droiduin_launch.lock"
    while [ -f "$lock" ] && ! flock -n "$lock" true && [ $waited -lt 150 ]; do
        sleep 1
        waited=$((waited + 1))
    done
    if [ -f "$lock" ] && ! flock -n "$lock" true; then
        echo "FAIL: $pkg still runs with no client" >&2
        fail=1
    fi
done
echo "  microG exited ${waited} s after its last client"

if [ $fail != 0 ]; then
    echo "logs: $t/selfcheck.log $t/client.log $t/signin.log $t/lvl.log $t/prefix/log/" >&2
    exit 1
fi
grep -h -e '^I/Launcher: Resumed' "$t/selfcheck.log" | sed 's/^/  /'
echo "$log" | grep -e '^I/GmsClient: ' | sed 's/^/  /'
echo "$signin" | grep -e '^I/SignIn: ' | sed 's/^/  /'
echo "$lvl" | grep -e '^I/LvlClient: ' | sed 's/^/  /'
echo "ok: microg-run (self-check, fused location by grant, location settings, GMS service broker round trip, Gservices provider, sign-in, Play licensing, device check switch, push notifications; offline)"
