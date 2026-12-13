#!/bin/sh
# End-to-end Credential Manager: the fixture provider (tests/apks/credential-provider,
# "Fixture Keys") answers the fixture app (tests/apks/credential-client, "Fixture Shop",
# signed with the test key "credentials"), both sandboxed, in a fresh prefix, in a headless
# cage (tools/wl-inject, 480x800, density 1), on a private D-Bus:
# - no provider enabled: getCredential fails with TYPE_NO_CREDENTIAL;
# - the provider's app asks to be enabled (Settings.ACTION_CREDENTIAL_PROVIDER with its
#   package): Droiduin's dialog (droiduin system-dialog, outside its sandbox) asks, OK enables
#   it as the primary in the prefix's settings.toml, the app gets RESULT_OK and sees its
#   service enabled; it stops under the dialog (Settings' full-screen page on Android) and
#   gets the result after onRestart/onStart, before onResume;
# - the app asks for a password or a passkey five times; each time the provider gets the
#   app's real package and signing certificate digest, and Droiduin's selector (the system
#   dialog) shows its entries: alice's password, bob's (behind the entry's unlock screen),
#   the passkey (with the request's challenge, which tells the selectors apart), "Unlock
#   Fixture Keys" (whose activity adds carol, and the selector shows again); the picks come
#   back as the provider's responses; Escape in the fifth cancels (TYPE_USER_CANCELED); the
#   app pauses (not stops) under each request's selector and resumes when it ends;
# - the provider's locked vault, shaped as Bitwarden's (a translucent trampoline activity
#   that starts the vault's own screen for a result, a master password prompt on top, the
#   screen recreating itself once unlocked), asked as ChatGPT asks (prepareGetCredential, the
#   prepared response's queries, which the app's CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS
#   permission allows, then the prepared handle), in three runs, each from a cold, locked
#   provider: the prepared response reports the unlock entry and no passkey; picking "Unlock
#   vault" and confirming the prompt brings the selector back with the vault's passkeys, whose
#   pick (confirmed again) answers with the assertion; a passkey whose activity answers with
#   an exception gives the app that exception; closing the vault's window instead of
#   unlocking gives TYPE_USER_CANCELED; the provider's process stopped under the selector
#   gives TYPE_UNKNOWN on the pick: the app always gets an answer;
# - the app creates a passkey: the selector offers the provider's create entry, whose
#   activity gets the full request and answers with the registration response;
# - the app clears its credential state: the provider hears it;
# - the provider disabled (as in the Hub): getCredential fails with TYPE_NO_CREDENTIAL and
#   the provider is never bound.
# The provider is set up as Bitwarden's: its service's manifest name (which the settings
# hold) is an old class name its AppComponentFactory instantiates as another class, and its
# Application takes 4 s to start, longer than AOSP's 3 s per provider call: a cold start must
# still answer. That start is checked on the cold starts of a request (get) and a prepared
# request (the first vault run), the two ways an app asks; the other runs start it at once
# (its quick-start file), and each cold start must still answer.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_KEYRING=file DROIDUIN_VERBOSE=1
# Apps the broker starts inherit its environment: never a window on the desktop, never the
# desktop's session bus.
unset WAYLAND_DISPLAY DISPLAY DBUS_SESSION_BUS_ADDRESS DROIDUIN_KEYRING_BUS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/credential-provider/build.sh > /dev/null
sh tests/apks/credential-client/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

t=$PWD/target/framework-tests/credentials
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
pids=
cleanup() {
    for p in $pids; do kill "$p" 2> /dev/null || true; done
    if [ -n "${own_rt:-}" ]; then rm -rf "$own_rt"; fi
}
trap cleanup EXIT
# The broker's socket and the sandbox's run dirs: never the desktop's. A short path (socket
# paths under it, and wl-inject's own runtime dir, must fit in sun_path): the gate's per-step
# dir, else a private one in the user's runtime dir, removed at exit.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt=$(mktemp -d "${XDG_RUNTIME_DIR:-/tmp}/droiduin-creds.XXXXXX")
    export XDG_RUNTIME_DIR="$own_rt"
fi
rt=$XDG_RUNTIME_DIR
# A private session bus with no service directories: nothing can be activated on it.
sed 's|<listen>unix:tmpdir=/tmp</listen>|<listen>unix:path='"$rt"'/bus</listen>|' \
    tests/hub/bus.conf > "$t/bus.conf"
dbus-daemon --config-file="$t/bus.conf" --nofork > "$t/bus.log" 2>&1 &
pids="$pids $!"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$rt/bus"

d=target/debug/droiduin
client_apk=tests/apks/credential-client/build/credential-client.apk
$d install --framework target/framework tests/apks/credential-provider/build/credential-provider.apk > /dev/null 2>&1
$d install --framework target/framework "$client_apk" > /dev/null 2>&1
mkdir -p "$DROIDUIN_ROOT/data/system"
# Full logs from the processes the broker starts (the provider's lines).
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
plog=$DROIDUIN_ROOT/log/com.example.credentials.provider.log
# The client's signing certificate, as the provider should see it (apksigner's digest).
digest=$("${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/${BUILD_TOOLS:-36.0.0}/apksigner" \
    verify --print-certs "$client_apk" 2> /dev/null |
    sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | tr a-f A-F)
caller="com.example.credentials.client sha256 $digest origin null"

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
# cage <name> <steps> <run args...>: runs droiduin in a headless cage with the steps, the
# provider's log followed into the same log (wait-log sees both), until the app exits.
cage() {
    name=$1
    steps=$2
    shift 2
    target/debug/wl-inject --size 480x800 --log "$t/$name.log" --script "$steps" -- \
        sh -c 'tail -n 0 -F "$1" 2> /dev/null &
            tp=$!
            rt=$2 d=$3
            shift 3
            WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$rt" \
                "$d" run --framework target/framework -J-Ddroiduin.density=1 "$@"
            sleep 1
            kill $tp' \
        sh "$plog" "$rt" "$PWD/$d" "$@" || {
        echo "FAIL: $name: wl-inject failed; log:" >&2
        grep -v '\[INFO\]' "$t/$name.log" >&2 || true
        fail=1
    }
    # The provider's process (started for this cage) would draw on that cage's display.
    $d stop com.example.credentials.provider > /dev/null 2>&1 || true
}
mkdir -p "$DROIDUIN_ROOT/log"
touch "$plog"
# quick on|off: the provider's next cold starts are quick, or take its 4 s.
quick_start=$DROIDUIN_ROOT/data/data/com.example.credentials.provider/files/quick-start
quick() {
    if [ "$1" = on ]; then
        mkdir -p "${quick_start%/*}" && touch "$quick_start"
    else
        rm -f "$quick_start"
    fi
}
quick on
client=com.example.credentials.client
no_credential="D/Shop: error android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL: No credentials available on this device."

# 1. No provider enabled.
cat > "$t/steps-none" << 'STEPS'
wait-log "^D/Shop: error" 60000
wait-exit 30000
STEPS
cage none "$t/steps-none" $client
check "no provider" "D/Shop: asking 1
$no_credential" "$(grep '^D/Shop: ' "$t/none.log")"

# 2. The provider asks to be enabled; OK in Droiduin's dialog.
cat > "$t/steps-enable" << 'STEPS'
wait-log "^I/SystemDialog: showing .Fixture Keys: passwords & passkeys." 60000
wait 600
key Tab
key Return
wait-log "^D/Keys: enable result" 30000
wait-exit 30000
STEPS
cage enable "$t/steps-enable" com.example.credentials.provider
quick off
# As under Settings' full-screen page: the app stops while the dialog is up, then restarts
# and gets its result before onResume.
check "provider enabled" "D/Keys: started
D/Keys: enabled false
D/Keys: start
D/Keys: resume
D/Keys: pause
D/Keys: stop
D/Keys: restart
D/Keys: start
D/Keys: enable result -1 enabled true
D/Keys: resume
D/Keys: pause
D/Keys: stop" "$(grep '^D/Keys: ' "$t/enable.log")"
check "setting" 'credential_service = "com.example.credentials.provider/com.example.credentials.provider.legacy.PasskeyService"
credential_service_primary = "com.example.credentials.provider/com.example.credentials.provider.legacy.PasskeyService"' \
    "$(grep '^credential_service' "$DROIDUIN_ROOT/data/system/settings.toml" | sort)"

# 3. Five requests: alice's password, the passkey, bob's (its unlock screen), carol (after
# the provider's unlock), then cancel. Rows: alice, bob, passkey, Unlock, Cancel; after the
# unlock alice, bob, passkey, carol, Cancel. Tab focuses the first row, Down the next.
cat > "$t/steps-get" << 'STEPS'
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*ask1" 60000
wait 600
screenshot SHOT
key Tab
key Return
wait-log "^D/Shop: got password alice" 30000
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*ask2" 30000
wait 600
key Tab
key Down
key Down
key Return
wait-log "^D/Shop: got androidx" 30000
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*ask3" 30000
wait 600
key Tab
key Down
key Return
wait-log "^D/Shop: got password bob" 30000
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*ask4" 30000
wait 600
key Tab
key Down
key Down
key Down
key Return
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*carol" 30000
wait 600
key Tab
key Down
key Down
key Down
key Return
wait-log "^D/Shop: got password carol" 30000
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*ask5" 30000
wait 600
key Escape
wait-log "^D/Shop: error" 30000
wait-exit 30000
STEPS
sed -i "s|SHOT|$t/selector.png|" "$t/steps-get"
cage get "$t/steps-get" $client
check "get: the app" "D/Shop: asking 1
D/Shop: got password alice alice-pass
D/Shop: asking 2
D/Shop: got androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL {\"id\":\"cred-1\",\"type\":\"public-key\",\"response\":{}}
D/Shop: asking 3
D/Shop: got password bob bob-pass
D/Shop: asking 4
D/Shop: got password carol carol-pass
D/Shop: asking 5
D/Shop: error android.credentials.GetCredentialException.TYPE_USER_CANCELED: User cancelled the selector" \
    "$(grep '^D/Shop: ' "$t/get.log")"
options="[android.credentials.TYPE_PASSWORD_CREDENTIAL, androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL]"
check "get: the provider" "D/Keys: started slowly
D/Keys: begin get from $caller options $options
D/Keys: entry password for $caller option android.credentials.TYPE_PASSWORD_CREDENTIAL json null
D/Keys: begin get from $caller options $options
D/Keys: entry passkey for $caller option androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL json {\"challenge\":\"ask2\",\"rpId\":\"example.com\"}
D/Keys: begin get from $caller options $options
[com.example.credentials.provider:ui] D/Keys: entry locked for $caller option android.credentials.TYPE_PASSWORD_CREDENTIAL json null
D/Keys: begin get from $caller options $options
D/Keys: unlock for $caller
D/Keys: entry password for $caller option android.credentials.TYPE_PASSWORD_CREDENTIAL json null
D/Keys: begin get from $caller options $options" \
    "$(grep -E '^(\[com\.example\.credentials\.provider:ui\] )?D/Keys: ' "$t/get.log")"
# Under the selector, as under AOSP's bottom-sheet activity: paused (not stopped) once per
# request, the unlock and its second showing included, resumed when the request ends.
check "get: the app's lifecycle" "start resume pause resume pause resume pause resume \
pause resume pause resume pause stop" \
    "$(grep '^D/ShopLife: ' "$t/get.log" | sed 's/^D\/ShopLife: //' | tr '\n' ' ' | sed 's/ $//')"
check "get: the selector" \
    'I/SystemDialog: showing "Fixture Shop: sign-in" (Choose a saved sign-in for Fixture Shop): alice · Password · Fixture Keys, bob · Password · Fixture Keys, alice@example · ask1 · Passkey · Fixture Keys, Unlock Fixture Keys · Fixture Keys, Cancel' \
    "$(grep -m1 '^I/SystemDialog: showing' "$t/get.log")"

# 4. The locked vault: sign in, a passkey that fails, the vault's window closed.
unlock='wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*Unlock vault" 60000
wait 600
key Tab
key Return
wait-log "^D/Keys: vault screen unlock" 30000
wait 800'
confirm='click 240 400
wait-log "^D/Keys: vault verify" 30000
wait 800
click 240 400'
pick='wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*vault@example" 30000
wait 600
key Tab'
printf '%s\n' "$unlock" "$confirm" "$pick" 'key Return' \
    'wait-log "^D/Keys: vault screen passkey" 30000' 'wait 800' "$confirm" \
    'wait-log "^D/Shop: vault (got|error)" 30000' 'wait-exit 30000' > "$t/steps-vault"
cage vault "$t/steps-vault" $client --component $client.VaultActivity
quick on
prepared="D/Shop: vault prepared: passkeys false passwords false unlock true remote false"
check "vault: the app" "$prepared
D/Shop: vault got {\"id\":\"vault-1\",\"type\":\"public-key\",\"response\":{}}" \
    "$(grep '^D/Shop: ' "$t/vault.log")"
check "vault: the provider" "D/Keys: started slowly
D/Keys: begin get for the vault, locked
D/Keys: vault trampoline unlock
D/Keys: vault screen unlock
D/Keys: vault verify
D/Keys: vault screen unlock
D/Keys: vault screen recreated
D/Keys: vault unlocked for $caller
D/Keys: vault trampoline result -1
D/Keys: vault trampoline passkey
D/Keys: vault screen passkey
D/Keys: vault verify
D/Keys: vault passkey for $caller json {\"challenge\":\"vault\",\"rpId\":\"vault.example\"}
D/Keys: vault trampoline result -1" "$(grep '^D/Keys: ' "$t/vault.log")"
check "vault: the selector, unlocked" \
    'I/SystemDialog: showing "Fixture Shop: sign-in" (Choose a saved sign-in for Fixture Shop): vault@example · Passkey · Fixture Keys, broken@example · Passkey · Fixture Keys, Cancel' \
    "$(grep '^I/SystemDialog: showing.*vault@example' "$t/vault.log")"

printf '%s\n' "$unlock" "$confirm" "$pick" 'key Down' 'key Return' \
    'wait-log "^D/Shop: vault (got|error)" 30000' 'wait-exit 30000' > "$t/steps-vault-error"
cage vault-error "$t/steps-vault-error" $client --component $client.VaultActivity
check "vault: a passkey that fails" "$prepared
D/Shop: vault error android.credentials.GetCredentialException.TYPE_UNKNOWN: The vault's passkey is broken" \
    "$(grep '^D/Shop: ' "$t/vault-error.log")"

printf '%s\n' "$unlock" 'close-window' \
    'wait-log "^D/Shop: vault (got|error)" 30000' 'wait-exit 30000' > "$t/steps-vault-close"
cage vault-close "$t/steps-vault-close" $client --component $client.VaultActivity
check "vault: its window closed" "$prepared
D/Shop: vault error android.credentials.GetCredentialException.TYPE_USER_CANCELED: null" \
    "$(grep '^D/Shop: ' "$t/vault-close.log")"

# The provider's process goes while the selector shows its entry: the pick still answers.
printf '%s\n' 'wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in.*Unlock vault" 60000' \
    "run $PWD/$d stop com.example.credentials.provider" 'wait 1500' 'key Tab' 'key Return' \
    'wait-log "^D/Shop: vault (got|error)" 30000' 'wait-exit 30000' > "$t/steps-vault-gone"
cage vault-gone "$t/steps-vault-gone" $client --component $client.VaultActivity
check "vault: the provider gone" "$prepared
D/Shop: vault error android.credentials.GetCredentialException.TYPE_UNKNOWN: The provider went away" \
    "$(grep '^D/Shop: ' "$t/vault-gone.log")"

# 5. Create a passkey.
cat > "$t/steps-create" << 'STEPS'
wait-log "^I/SystemDialog: showing .Fixture Shop: sign-in" 60000
wait 600
key Tab
key Return
wait-log "^D/Shop: create" 30000
wait-exit 30000
STEPS
cage create "$t/steps-create" $client --component $client.CreateActivity
check "create: the app" 'D/Shop: created {"id":"cred-1","type":"public-key"}' \
    "$(grep '^D/Shop: ' "$t/create.log")"
check "create: the provider" "D/Keys: started
D/Keys: begin create androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL from $caller
D/Keys: create androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL for $caller json {\"challenge\":\"bmV3\",\"rp\":{\"id\":\"example.com\"},\"user\":{\"name\":\"alice@example\"}}" \
    "$(grep '^D/Keys: ' "$t/create.log")"
check "create: the selector" \
    'I/SystemDialog: showing "Fixture Shop: sign-in" (Create passkey to sign in to Fixture Shop?): alice@example · Fixture Keys, Cancel' \
    "$(grep -m1 '^I/SystemDialog: showing' "$t/create.log")"

# 6. Clear the credential state.
cat > "$t/steps-clear" << 'STEPS'
wait-log "^D/Shop: clear" 60000
wait-exit 30000
STEPS
cage clear "$t/steps-clear" $client --component $client.ClearActivity
check "clear" "D/Keys: started
D/Keys: clear from $caller
D/Shop: cleared" "$(grep -e '^D/Keys: ' -e '^D/Shop: ' "$t/clear.log")"

# 7. The provider disabled (the Hub's switch): nothing binds it any more.
sed -i '/^credential_service/d' "$DROIDUIN_ROOT/data/system/settings.toml"
cage disabled "$t/steps-none" $client
check "disabled provider" "D/Shop: asking 1
$no_credential" "$(grep '^D/Shop: ' "$t/disabled.log")"
check "disabled provider: never bound" "" \
    "$(grep -e '^D/Keys: ' -e 'I/CredentialProvider' "$t/disabled.log" || true)"

if [ "$fail" -ne 0 ]; then
    echo "credentials: FAILED" >&2
    exit 1
fi
echo "credentials: ok"
