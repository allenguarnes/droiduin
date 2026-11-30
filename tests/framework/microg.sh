#!/bin/sh
# End-to-end test of microG's package rules (tests/apks/gms), in a fresh prefix:
# - `droiduin install` refuses com.google.android.gms without the Components page's installer
#   (droiduin-component), refuses it with that installer when the signer isn't microG's
#   certificate, and refuses that installer for any other package;
# - with the test key as the pinned certificate (DROIDUIN_MICROG_CERT_PIN, as the hub's
#   Components page installs microG), the stand-in GmsCore installs; an app checking for
#   Google Play services as Google's client library does gets SUCCESS (Google's certificate
#   in signatures, signingInfo and hasSigningCertificate; no installer shown), while another
#   package requesting FAKE_PACKAGE_SIGNATURE (installed normally; it has no code, which
#   installs with an empty translation) shows its own; GmsCore sees
#   Google's certificate for itself, by name and by uid;
# - the same package recorded without the component's installer (as a tampered or older
#   packages.list would have it), or with another certificate pinned, shows its own
#   certificate and the check fails with SERVICE_INVALID;
# - an app's PackageInstaller session with a package named com.google.android.gms fails.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/gms/build.sh > /dev/null 2>&1
sh tests/build.sh -p droiduin

t=$PWD/target/framework-tests/microg
b=tests/apks/gms/build
rm -rf "$t" && mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
# The framework `install` and `run` use without --framework.
mkdir -p "$t/prefix/system"
ln -s "$PWD/target/framework" "$t/prefix/system/framework"
d="target/debug/droiduin"
pin=$(cat "$b/cert.sha256")
list="$t/prefix/data/system/packages.list"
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
install() { # install [--installer <pkg>] <apk>: the error line, or "ok"
    out=$($d install "$@" 2>&1) && echo ok ||
        echo "$out" | tail -1
}
# run <package> <tag> [args...]: the app's lines with that tag.
run() {
    pkg=$1 tag=$2
    shift 2
    log=$(timeout 300 $d run -J-Ddroiduin.headless=1 "$pkg" "$@" 2>&1) || {
        echo "FAIL: droiduin run $pkg exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" >> "$t/run.log"
    echo "$log" | grep "^[DE]/$tag: " || true
}

check "plain install refused" \
    "droiduin: com.google.android.gms is reserved for Google Play services (microG): get it on Droiduin Hub's Components page" \
    "$(install $b/gms.apk)"
check "another installer refused" \
    "droiduin: com.google.android.gms is reserved for Google Play services (microG): get it on Droiduin Hub's Components page" \
    "$(install --installer com.example.store $b/gms.apk)"
check "not microG's certificate" \
    "droiduin: com.google.android.gms is not signed with microG's certificate (signers: $pin)" \
    "$(install --installer droiduin-component $b/gms.apk)"
check "component installer for another package" \
    "droiduin: com.example.spoofer: installer droiduin-component is only for Google Play services (microG)" \
    "$(install --installer droiduin-component $b/spoofer.apk)"
# Only what every prefix has: Droiduin's preinstalled Calendar and Contacts Storage.
check "nothing installed" "$(printf 'com.android.providers.calendar\tdroiduin-preinstalled\ncom.android.providers.contacts\tdroiduin-preinstalled')" \
    "$(cut -f1,7 "$list" 2> /dev/null || true)"

export DROIDUIN_MICROG_CERT_PIN="$pin"
check "component install" ok "$(install --installer droiduin-component $b/gms.apk)"
check "spoofer install" ok "$(install $b/spoofer.apk)"
# Without code (android:hasCode="false", no classes.dex): an empty translation.
# (A zip of no entries is its 22-byte end record.)
check "spoofer translation" 22 "$(stat -c %s "$t/prefix/data/app/com.example.spoofer/classes.jar")"
check "spoofer jar" yes "$([ -f "$t/prefix/data/app/com.example.spoofer/classes.jar.stamp" ] && echo yes)"
check "gmscheck install" ok "$(install $b/gmscheck.apk)"
check "installer recorded" droiduin-component "$(grep '^com\.google\.android\.gms	' "$list" | cut -f7)"

check spoofed "D/GmsCheck: com.google.android.gms signatures=[google] signers=[google] multiple=false has=true installer=null
D/GmsCheck: com.example.spoofer signatures=[other] signers=[other] multiple=false has=false installer=null
D/GmsCheck: checkSignatures -3
D/GmsCheck: availability 0" "$(run com.example.gmscheck GmsCheck)"
check self "D/GmsSelf: self signer=google byName=true byUid=true" \
    "$(run com.google.android.gms GmsSelf)"

not_spoofed="D/GmsCheck: com.google.android.gms signatures=[other] signers=[other] multiple=false has=false installer=null
D/GmsCheck: com.example.spoofer signatures=[other] signers=[other] multiple=false has=false installer=null
D/GmsCheck: checkSignatures 0
D/GmsCheck: availability 9"
check "another certificate pinned" "$not_spoofed" \
    "$(DROIDUIN_MICROG_CERT_PIN=0000000000000000000000000000000000000000000000000000000000000000 \
        run com.example.gmscheck GmsCheck)"
cp "$list" "$t/packages.list.saved"
sed -i 's/^\(com\.google\.android\.gms	.*\)	droiduin-component	/\1		/' "$list"
check "installer column edited" "" "$(grep '^com\.google\.android\.gms	' "$list" | cut -f7)"
check "not from the component" "$not_spoofed" "$(run com.example.gmscheck GmsCheck)"
cp "$t/packages.list.saved" "$list"

printf '[app."com.example.gmscheck"]\ninstall_packages = "true"\n' >> "$t/prefix/data/system/permissions.toml"
check session "D/GmsCheck: session status 1 com.google.android.gms is reserved for Google Play services (microG): get it on Droiduin Hub's Components page" \
    "$(run com.example.gmscheck GmsCheck --component com.example.gmscheck.MainActivity --extra step=session | sed 's/droiduin install: //')"

[ $fail = 0 ] || exit 1
echo "ok: microg"
