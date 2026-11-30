#!/bin/sh
# End-to-end account manager (droiduin-system's, crates/system/src/broker/am/accounts) with a
# test authenticator app (tests/apks/accounts-auth, account type com.example.accounts) and a
# client app (tests/apks/accounts-client), in a fresh prefix, secrets in the 0600 file
# fallback (DROIDUIN_KEYRING=file: never the desktop's keyring or session bus):
# - the authenticator reflects as microG's DroidGuard does: into a core class's private field
#   (AndroidKeyStore's KeyStore.keyStoreSpi; Android has no module encapsulation) and the hidden
#   ServiceManager.sCache, whose entries getService answers;
# - the authenticator's owner adds ada explicitly (a second add and another type refused),
#   reads its password, user data and a token it cached; the authenticator is found by type
#   from the install-time component index (its type a string resource); then adds carol from
#   its own activity through its authenticator, whose activity runs in another of its
#   processes (the authenticator response crossing between the app's processes); and gets
#   the result of an activity of another of its processes it started for one;
# - the owner lists ada for the client although the client doesn't see it (AOSP
#   getAccountsByTypeForPackage includes user-managed hidden accounts; microG's account
#   provider answers Google's apps this way), and the client gets none of the owner's type
#   asking for another package;
# - the client sees no account of the type (not visible to it), may not read ada's password
#   or remove it; adds one through the authenticator, whose KEY_INTENT activity the client
#   starts across apps and which adds bob visible to the client: the result carries the
#   caller uid the authenticator was given (the client's, from the broker);
# - getAuthToken of another app's authenticator (no customTokens, another signer): Droiduin's
#   "grant credentials" dialog (droiduin system-dialog, outside the client's sandbox) asks
#   first, once per token type of the account (AOSP GrantCredentialsPermissionActivity); the
#   user allows each (in a headless cage, tools/wl-inject), and later requests of a granted
#   type don't ask again;
# - getAuthToken: the authenticator gets the client's real uid, package and pid even though
#   the client put forged KEY_CALLER_UID/KEY_ANDROID_PACKAGE_NAME into its options; the token
#   is cached (no second call) until invalidated; a token the user must sign in for comes
#   back as the authenticator's intent, which nothing opens (no activity passed), and with
#   notifyAuthFailure the authenticator's process posts the "Sign-in error" notification;
# - a token the user must grant first, asked as microG asks for Aurora Store's (an exported
#   redirect activity starting a PendingIntent of an unexported consent activity for its
#   result, both in another process of the authenticator's): without an activity the client
#   starts the intent for its result and asks again once the user allowed, and gets the
#   token; with an activity the consent activity's answer completes the first request;
# - features (hasFeatures, getAccountsByTypeAndFeatures), removeAccount refused to a
#   non-owner, the accounts listener and LOGIN_ACCOUNTS_CHANGED broadcast reach the client;
# - the account chooser (newChooseAccountIntent), in a headless cage (tools/wl-inject):
#   Droiduin's dialog in a process of its own outside the client's sandbox (droiduin
#   system-dialog, started by the sandbox host) offers the client the type's three accounts,
#   ada and carol among them although hidden from it (the user may make them visible, as
#   AOSP's chooser), and "Add account"; a click on ada returns it and makes it visible to the
#   client, paused (not stopped) under the dialog and resumed after the result, as under
#   AOSP's dialog activity. The chooser's broker calls, made by the client itself, are
#   refused (nothing offered, ada stays hidden);
# - the store: metadata in data/system_ce/0/accounts (0600, no secrets; never in
#   data/system, which sandboxes see), secrets in
#   data/system_ce/0/accounts.secrets (0600);
# - droiduin accounts (the hub's view) lists all three and removes carol as the system;
# - the owner removes bob through the authenticator (removal allowed) and ada explicitly
#   (carol is gone already).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_KEYRING=file
# Apps the broker starts inherit its environment: never a window on the desktop, never the
# desktop's session bus.
unset WAYLAND_DISPLAY DISPLAY DBUS_SESSION_BUS_ADDRESS DROIDUIN_KEYRING_BUS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/accounts-auth/build.sh > /dev/null
sh tests/apks/accounts-client/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject

t=$PWD/target/framework-tests/accounts
rm -rf "$t"
mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The broker's socket and the sandbox's run dirs: never the desktop's. A short path (socket
# paths under it, and wl-inject's own runtime dir, must fit in sun_path): the gate's per-step
# dir, else a private one in the user's runtime dir, removed at exit.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    XDG_RUNTIME_DIR=$(mktemp -d "${XDG_RUNTIME_DIR:-/tmp}/droiduin-accounts.XXXXXX")
    export XDG_RUNTIME_DIR
    trap 'rm -rf "$XDG_RUNTIME_DIR"' EXIT
fi
d="target/debug/droiduin"
# ada, the chooser's first item: Droiduin's dialog (320 dp wide, its title, the "For <app>"
# hint, then five 48 dp buttons) centered in a 480x800 screen, density 1.
chooser_ada="240 334"
$d install --framework target/framework tests/apks/accounts-auth/build/accounts-auth.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/accounts-client/build/accounts-client.apk > /dev/null 2>&1
# Full logs from the processes the broker starts (the authenticator's info lines).
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"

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
# run <log> <package> [args]: the app's lines (tag AccountsAuth or AccountsClient).
run() {
    log=$1
    shift
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 "$@" \
        > "$t/$log.log" 2>&1 || {
        echo "FAIL: $* exited nonzero:" >&2
        cat "$t/$log.log" >&2
        exit 1
    }
}

run setup com.example.accounts.auth

# The client, in a headless cage (tools/wl-inject): a runtime dir of its own, so a second
# broker serves the prefix beside the first; each builds on the store as the other wrote it
# (`droiduin accounts` below lists the client's account, whichever broker answers). The client's
# tokens: the user allows each token type once (Tab, Enter: Allow).
: > "$t/steps-client"
for type in scope interactive consent-retry consent-activity; do
    cat >> "$t/steps-client" <<STEPS
wait-log "^I/SystemDialog: showing .Accounts Client: account access. .Allow Accounts Client to access your account bob .$type...: Allow, Don.t allow" 180000
wait 600
key Tab
key Return
STEPS
done
echo "wait-exit 120000" >> "$t/steps-client"
target/debug/wl-inject --size 480x800 --log "$t/client.log" --script "$t/steps-client" -- \
    $d run --framework target/framework -J-Ddroiduin.density=1 com.example.accounts.client || {
    echo "FAIL: client: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$t/client.log" >&2 || true
    exit 1
}
check setup "D/AccountsAuth: reflection keyStoreSpi true sCache true
D/AccountsAuth: added true again false foreign type false
D/AccountsAuth: password secret data v token cached-ada
D/AccountsAuth: authenticator com.example.accounts.auth custom false label true
D/AccountsAuth: accounts 1 visibility client 4 listed for client 1
D/AccountsAuth: addAccount com.example.accounts from com.example.accounts.auth
D/AccountsAuth: in-app added carol accounts 2
D/AccountsAuth: in-app consent 3 result -1 retry true" \
    "$(grep -e '^D/AccountsAuth: ' -e '^E/' "$t/setup.log")"

check "grant dialogs, one per token type" 4 "$(grep -c '^I/SystemDialog: showing .Accounts Client: account access' "$t/client.log")"
check client "D/AccountsClient: visible before 0 all 0
D/AccountsClient: password denied
D/AccountsClient: remove denied
D/AccountsClient: added bob com.example.accounts caller uid mine true
D/AccountsClient: visible after [Account {name=bob, type=com.example.accounts}] listed for auth 0
D/AccountsClient: token tok1 uid mine true package com.example.accounts.client pid set true
D/AccountsClient: token cached true
D/AccountsClient: token after invalidate tok2
D/AccountsClient: interactive intent true token null notifying intent true
D/AccountsClient: features f1 true by f2 0
D/AccountsClient: consent intent true result -1 retry token granted-consent-retry
D/AccountsClient: consent with activity token granted-consent-activity intent false
D/AccountsClient: removeAccount denied
D/AccountsClient: heard bob true broadcasts true" \
    "$(grep -e '^D/AccountsClient: ' -e '^E/AccountsClient' "$t/client.log")"

# The chooser asks (one dialog item per account, then "Add account"), in a window.
cat > "$t/steps" <<STEPS
wait-log "^I/droiduin: choosing an account among 3" 60000
wait-log "^I/SystemDialog: showing .Accounts Client: choose an account. .Choose an account.: ada, carol, bob, Add account, Cancel" 30000
wait 600
screenshot $t/chooser.png
click $chooser_ada
wait-log "^D/AccountsClient: picked " 30000
wait-exit 30000
STEPS
target/debug/wl-inject --size 480x800 --log "$t/chooser.log" --script "$t/steps" -- \
    env DROIDUIN_VERBOSE=1 $d run --framework target/framework -J-Ddroiduin.density=1 \
    com.example.accounts.client --component com.example.accounts.client.ChooseActivity || {
    echo "FAIL: chooser: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$t/chooser.log" >&2 || true
    exit 1
}
# Under the chooser, as under AOSP's dialog activity: paused, not stopped; the pick comes
# before onResume.
check chooser "D/AccountsClient: ada visible before false
D/AccountsClient: direct choosable 0 chosen 0 ada visible false
D/AccountsClient: start
D/AccountsClient: resume
D/AccountsClient: pause
D/AccountsClient: picked -1 ada ada visible true
D/AccountsClient: resume
D/AccountsClient: pause
D/AccountsClient: stop" \
    "$(grep -e '^D/AccountsClient: ' -e '^E/AccountsClient' "$t/chooser.log")"

# getAuthToken answered with an intent: nothing opened it (no activity was passed); with
# notifyAuthFailure the authenticator's process posted the sign-in notification.
authlog() { cat "$DROIDUIN_ROOT/log/com.example.accounts.auth.log"* 2> /dev/null; }
check "authenticator activity starts (bob's add only)" 1 "$(authlog | grep -c 'AuthActivity added')"
check "sign-in notification" "I/AccountSessions: Sign-in notification for an account of com.example.accounts (asked by com.example.accounts.client)" \
    "$(authlog | grep -o 'I/AccountSessions: Sign-in notification.*')"

sys="$DROIDUIN_ROOT/data/system_ce/0"
check "store modes" "600 600" "$(stat -c %a "$sys/accounts" "$sys/accounts.secrets" | tr '\n' ' ' | sed 's/ $//')"
if ls "$DROIDUIN_ROOT/data/system" | grep -q accounts; then
    echo "FAIL: account files in data/system, which every sandbox sees" >&2
    fail=1
fi
if grep -q -e secret -e 'tok[0-9]' "$sys/accounts"; then
    echo "FAIL: secrets in the account metadata file" >&2
    fail=1
fi
if ! grep -q "$(printf 'password\tsecret')" "$sys/accounts.secrets"; then
    echo "FAIL: ada's password not in the secrets file" >&2
    fail=1
fi

# The host's own view (droiduin accounts, the hub's Accounts rows): every account, and one
# removed as the system.
check "accounts list" "com.example.accounts	ada
com.example.accounts	carol
com.example.accounts	bob" "$($d accounts 2>&1)"
$d accounts remove com.example.accounts carol || fail=1

# The authenticator's process the client's requests started exits once idle; the next run
# must start a new one (a running one would take it as a launch message).
lock="$DROIDUIN_ROOT/data/data/com.example.accounts.auth/.droiduin_launch.lock"
for _ in $(seq 60); do
    flock -n "$lock" true && break
    sleep 0.5
done
run remove com.example.accounts.auth --component com.example.accounts.auth.RemoveActivity
check remove "D/AccountsAuth: removed bob true left 1
D/AccountsAuth: removed ada true carol false left 0" \
    "$(grep -e '^D/AccountsAuth: ' -e '^E/' "$t/remove.log")"

[ "$fail" = 0 ] || exit 1
echo "accounts: ok"
