#!/bin/sh
# End-to-end package test: installs the packages test app (tests/apks/packages) and an
# unrelated one (dexload) into a fresh prefix, then runs the app headless once per step:
# - refused (sandboxed, no "install unknown apps" access): getPackageArchiveInfo of its
#   plugin APK (meta-data, features, label, signers), the host refusing an install that goes
#   around the session, and a session commit that reports STATUS_PENDING_USER_ACTION with
#   the confirmation intent, then STATUS_FAILURE_ABORTED once the app abandons it;
# - install (sandboxed, with the access, twice: the second run sees the plugin from launch):
#   the commit installs the plugin (no desktop entry), PACKAGE_ADDED arrives, the plugin is
#   visible with its installer, found by feature among the installed packages, its class
#   loads (from its install-time jar) through PathClassLoader and createPackageContext, and
#   the unrelated app stays invisible;
# - uninstall (DROIDUIN_NO_USERNS=1: the in-process path): PackageInstaller.uninstall.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/packages/build.sh > /dev/null
sh tests/apks/dexload/build.sh > /dev/null
cargo build -q -p droiduin

t=$PWD/target/framework-tests/packages
pkg=com.example.packages
ext=com.example.packages.ext
rm -rf "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
d="target/debug/droiduin"
$d install --framework target/framework tests/apks/packages/build/packages.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/dexload/build/dexload.apk > /dev/null 2>&1

fail=0
# step <name>: runs the app's step, prints its lines.
step() {
    log=$(timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" \
        --component "$pkg.MainActivity" --extra "step=$1" 2>&1) || {
        echo "FAIL: droiduin run ($1) exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" >> "$t/$1.log"
    echo "$log" | grep -e '^D/Packages: ' -e '^E/Packages: ' -e '^I/droiduin: dex load' \
        | sed -e 's/ [0-9]* us$//' -e "s|$t|<t>|" || true
}
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}

check refused "D/Packages: archive $ext 1.4.3 code=3 class=.Hello nsfw=0 features=[$pkg.extension]
D/Packages: archive paths source=true public=true lib=null label=Packages Test: Hello icon=true
D/Packages: archive signing scheme=one signers=1 signatures=1 same=true
D/Packages: before visible=false canInstall=false
D/Packages: bypass refused=true
D/Packages: session names=[ext.apk] info=true
D/Packages: status -1 confirm=android.content.pm.action.CONFIRM_INSTALL session=true
D/Packages: status 3 after=false sessions=0" "$(step refused)"

printf '[app."%s"]\ninstall_packages = "true"\n' "$pkg" >> "$t/prefix/data/system/permissions.toml"
installed="D/Packages: canInstall=true
D/Packages: session names=[ext.apk] info=true
D/Packages: status 0 $ext session=true
D/Packages: event android.intent.action.PACKAGE_ADDED package:$ext
D/Packages: installed $ext 1.4.3 label=Packages Test: Hello installer=$pkg lib=true sameSigner=true
D/Packages: extensions [$ext:.Hello] unrelated=false
I/droiduin: dex load <t>/prefix/data/app/$ext/classes.jar installed,
D/Packages: load hello app from the extension
I/droiduin: dex load <t>/prefix/data/app/$ext/classes.jar installed,
D/Packages: context $ext hello app from the extension label=Packages Test: Hello
D/Packages: context withoutIgnoreSecurity=SecurityException unrelated=NameNotFound"
check install "$installed" "$(step install)"
check "plugin files" "base.apk classes.jar classes.jar.stamp installer signatures $pkg" \
    "$(ls "$t/prefix/data/app/$ext" | tr '\n' ' ')$(cat "$t/prefix/data/app/$ext/installer")"
check "no desktop entry" "" "$(ls "$t/xdg-data/applications" | grep "$ext" || true)"
check "not runnable" "droiduin: $ext: no launcher activity: it is not an app" \
    "$($d run "$ext" 2>&1 || true)"
check "install again" "$installed" "$(step install)"

DROIDUIN_NO_USERNS=1 check uninstall "D/Packages: before visible=true
D/Packages: uninstall 0 event=android.intent.action.PACKAGE_REMOVED package:$ext after=false" \
    "$(DROIDUIN_NO_USERNS=1 step uninstall)"
check "uninstalled" "" "$(grep "^$ext	" "$t/prefix/data/system/packages.list" || true)"

[ "$fail" = 0 ] || exit 1
echo "ok: packages"
