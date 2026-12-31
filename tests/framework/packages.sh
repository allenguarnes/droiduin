#!/bin/sh
# End-to-end package test: installs the packages test app (tests/apks/packages) and an
# unrelated one (dexload) into a fresh prefix, then runs the app headless once per step:
# - platform (in the refused step): the platform package "android", a system package of the
#   system uid (which the desktop's browser and input method, droiduin.browser and
#   droiduin.ime, share) with one platform certificate that matches only itself (this app
#   is unsigned: SIGNATURE_SECOND_NOT_SIGNED);
# - checksums (in the refused step): requestChecksums of the app's own APK gives the SHA-256
#   and MD5 of the installed file, off the main thread, and refuses an unknown package;
# - refused (sandboxed, no "install unknown apps" access): getPackageArchiveInfo of its
#   plugin APK (meta-data, features, label, signers), the host refusing an install that goes
#   around the session, and a session commit that reports STATUS_PENDING_USER_ACTION with
#   the confirmation intent, then STATUS_FAILURE_ABORTED once the app abandons it;
# - install (sandboxed, with the access, twice: the second run sees the plugin from launch):
#   the first commit asks the user (Droiduin's install dialog, outside the sandbox, in a
#   headless cage through tools/wl-inject: the plugin's name, from the app) and installs the
#   plugin once allowed (no desktop entry), the second, an update of the plugin the app
#   installed, installs without asking (headless: no dialog could show); PACKAGE_ADDED arrives, the plugin is
#   visible with its installer, found by feature among the installed packages, its class
#   loads through PathClassLoader (translated again for the app's loader, then cached: its
#   install-time jar missed its host's class, which that loader may have) and
#   createPackageContext (whose package manager finds the app it runs in; from its install-time jar all the same, as other apps load microG's
#   code, with the shared library it uses), and the unrelated app stays invisible; the installer is recorded in packages.list (an older
#   version's installer file in the app dir moves there on the next install);
# - reinstall (sandboxed, in a cage): in one run, the plugin uninstalled, then installed again
#   through a session (a first install again: the user allows it), visible with its resources (the sandbox host binds its new app dir in);
# - abis: a session of the split app with native code for arm64-v8a only reports
#   STATUS_FAILURE_INCOMPATIBLE (INSTALL_FAILED_NO_MATCHING_ABIS), as the CLI refuses it, and
#   so does one whose x86_64 split lacks a library its arm64-v8a split has (incomplete: it
#   needs ARM translation);
# - split APKs (tests/apks/packages/split): `install` refuses sets that don't belong together
#   (no base, two bases, a split twice, another version code, another signer) or whose
#   x86_64 native code is incomplete (a library its arm64-v8a split has, or, with no ARM
#   split, one its code loads; `inspect` shows the comparison), unless the user allows it
#   (--allow-missing-native); a complete set installs; a session of
#   the base and its splits installs them (over the base alone, which the app installed: an
#   update, so the user isn't asked), and the app reads a string only its xxhdpi split
#   has, sees its German split's locale and runs its feature split's code; the same through
#   the CLI with splits added to an installed base, and a base alone dropping them; the
#   launcher activity is the feature split's (as Chromium's): the package manager reports
#   it with its split, its component index has it, and the app has a desktop entry only
#   while that split is installed (an add-on without it); the installing app gets the split
#   app's launch intent, and starting it launches that app;
# - isolated splits (tests/apks/packages/isolated): a jar and a class loader per split, a child
#   of the loader of the split it uses; split contexts, components and PathClassLoaders over
#   a split's APK use them; an older translation is redone;
# - bundles (.apkm, .apks, .xapk zips of the split app with ABI splits): the CLI installs the
#   splits for this device, refuses an arm64-only one, one whose arm64-v8a split has a
#   library its x86_64 split lacks (not installed, but read) and an encrypted one, and puts an
#   .xapk's OBB file in the app's OBB dir;
# - uninstall (DROIDUIN_NO_USERNS=1: the in-process path): PackageInstaller.uninstall;
# - delete (live, inside a headless cage through tools/wl-inject; the plugin installed again):
#   ACTION_DELETE for the app itself shows "Not allowed" (it didn't install itself), OK gives
#   RESULT_FIRST_USER; ACTION_UNINSTALL_PACKAGE for the plugin asks, Cancel gives
#   RESULT_CANCELED and keeps it; ACTION_DELETE again, OK uninstalls it (through the sandbox
#   host): RESULT_OK with EXTRA_INSTALL_RESULT 1 and PACKAGE_REMOVED. The app pauses (not
#   stops) under each dialog, as under UninstallerActivity, and gets each result before
#   onResume.
# - view (in a cage): ACTION_VIEW and ACTION_INSTALL_PACKAGE of APKs (Android's package
#   installer); then a self-update in a prefix of its own (see the steps below).
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/packages/build.sh > /dev/null
sh tests/apks/dexload/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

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
        | sed -e 's/ [0-9]* us$//' -e 's/ cold, .*/ cold/' -e "s|$t|<t>|" \
            -e 's|dex2class/v[0-9]*/[0-9a-f]*\.jar|dex2class/<key>.jar|' || true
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

# allowed_step <name>: step <name> in a headless cage (tools/wl-inject), where the user
# allows the one install the app asks for (Tab, Enter: Install).
allowed_step() {
    cat > "$t/steps-$1" <<'STEPS'
wait-log "^I/SystemDialog: showing .* install app. .Do you want to install " 120000
wait 600
key Tab
key Return
wait-exit 120000
STEPS
    target/debug/wl-inject --size 480x800 --log "$t/$1.ui.log" --script "$t/steps-$1" -- \
        $d run --framework target/framework "$pkg" --component "$pkg.MainActivity" \
        --extra "step=$1" > "$t/$1.wl.log" 2>&1 || {
        echo "FAIL: $1: wl-inject failed:" >&2
        cat "$t/$1.wl.log" >&2
        grep -v '\[INFO\]' "$t/$1.ui.log" >&2 || true
        exit 1
    }
    cat "$t/$1.ui.log" >> "$t/$1.log"
    grep -e '^D/Packages: ' -e '^E/Packages: ' -e '^I/droiduin: dex load' "$t/$1.ui.log" \
        | sed -e 's/ [0-9]* us$//' -e 's/ cold, .*/ cold/' -e "s|$t|<t>|" \
            -e 's|dex2class/v[0-9]*/[0-9a-f]*\.jar|dex2class/<key>.jar|' || true
}

check refused "D/Packages: platform android sdk=true release=true system=true uid=1000 packageUid=1000 label=Android System
D/Packages: platform signatures=1 same=true self=0 app=-2 byUid=-2 forUid=[android, droiduin.browser, droiduin.ime]
D/Packages: checksums null:2:$(md5sum "$t/prefix/data/app/$pkg/base.apk" | cut -d' ' -f1) null:8:$(sha256sum "$t/prefix/data/app/$pkg/base.apk" | cut -d' ' -f1) installer=null main=false unknown=NameNotFound
D/Packages: archive $ext 1.4.3 code=3 class=.Hello nsfw=0 features=[$pkg.extension]
D/Packages: archive paths source=true public=true lib=null label=Packages Test: Hello icon=true
D/Packages: archive signing scheme=one signers=1 signatures=1 same=true
D/Packages: before visible=false canInstall=false
D/Packages: bypass refused=true
D/Packages: session names=[ext.apk] info=true
D/Packages: status -1 confirm=android.content.pm.action.CONFIRM_INSTALL session=true
D/Packages: status 3 after=false sessions=0" "$(step refused)"

printf '[app."%s"]\ninstall_packages = "true"\n' "$pkg" >> "$t/prefix/data/system/permissions.toml"
# installed <cold|cached,>: the install step's lines, the PathClassLoader's translation
# made or found.
installed() {
    echo "D/Packages: canInstall=true
D/Packages: session names=[ext.apk] info=true
D/Packages: status 0 $ext session=true
D/Packages: event android.intent.action.PACKAGE_ADDED package:$ext
D/Packages: installed $ext 1.4.3 label=Packages Test: Hello installer=$pkg lib=true sameSigner=true
D/Packages: extensions [$ext:.Hello] unrelated=false
I/droiduin: dex load /data/user/0/$pkg/code_cache/dex2class/<key>.jar $1
D/Packages: load hello app from the extension
I/droiduin: dex load /data/app/$ext/classes.jar installed,
D/Packages: context $ext hello app from the extension label=Packages Test: Hello http=HTTP/1.1 host=com.example.packages
D/Packages: context withoutIgnoreSecurity=SecurityException unrelated=NameNotFound"
}
check install "$(installed cold)" "$(allowed_step install)"
check "install dialog" 'I/SystemDialog: showing "Packages: install app" (Do you want to install Packages Test: Hello?): Install, Cancel' \
    "$(grep '^I/SystemDialog: showing' "$t/install.ui.log")"
# The installer is recorded in packages.list, which every sandbox reads, not in the plugin's
# app dir (which may not be bound in yet when the app looks).
list="$t/prefix/data/system/packages.list"
check "plugin files" "base.apk classes.jar classes.jar.lock classes.jar.partial classes.jar.stamp components locales signatures installer=$pkg" \
    "$(ls "$t/prefix/data/app/$ext" | tr '\n' ' ')installer=$(grep "^$ext	" "$list" | cut -f7)"
check "no desktop entry" "" "$(ls "$t/xdg-data/applications" | grep "$ext" || true)"
check "not runnable" "droiduin: $ext: no launcher activity: it is not an app" \
    "$($d run "$ext" 2>&1 || true)"
check "install again" "$(installed cached,)" "$(step install)"
# As an older version left it: no installer column, an installer file in the app dir. The
# next install (here the user's, through the CLI) moves it into packages.list.
sed -i "s/^\($ext	.*\)	$pkg\$/\1/" "$list"
printf '%s\n' "$pkg" > "$t/prefix/data/app/$ext/installer"
$d install --framework target/framework tests/apks/packages/build/ext.apk > /dev/null 2>&1
check "legacy installer moved" "installer=$pkg file=" \
    "installer=$(grep "^$ext	" "$list" | cut -f7) file=$(ls "$t/prefix/data/app/$ext" | grep -x installer || true)"
check reinstall "D/Packages: reinstall before visible=true
D/Packages: reinstall uninstall 0 after=false
D/Packages: session names=[ext.apk] info=true
D/Packages: reinstall status 0 INSTALL_SUCCEEDED
D/Packages: reinstall installed 1.4.3 label=Packages Test: Hello res=Packages Test: Hello class=.Hello" \
    "$(allowed_step reinstall)"
check "reinstall: bound in" "" "$(grep -e 'not bound in' -e 'not shown to' -e FATAL \
    "$t/reinstall.log" || true)"
no_abi="native code for arm64-v8a only, not x86_64 (this device's ABI): look for an x86_64 or universal download, or install ARM translation in the Hub (Components → ARM translation; its switch is in Advanced)"
incomplete="native code incomplete for this PC (x86_64, this device's ABI): it lacks libextra.so, which the app has for arm64-v8a; the app needs ARM translation: install it in the Hub (Components → ARM translation; its switch is in Advanced), then install again"
check abis "D/Packages: abis status 7 INSTALL_FAILED_NO_MATCHING_ABIS: $no_abi installed=false
D/Packages: abis incomplete status 7 INSTALL_FAILED_NO_MATCHING_ABIS: $incomplete installed=false" \
    "$(step abis)"

# Split APKs. The CLI refuses a set that does not belong together and installs nothing.
split=com.example.packages.split
b=tests/apks/packages/build
s=$b/assets/split
refuse() { # refuse <name> <error> <apk>...
    name=$1 want=$2
    shift 2
    check "split refuses $name" "droiduin: $want" \
        "$($d install --framework target/framework "$@" 2>&1 | tail -n 1)"
}
refuse "no base" "no base APK, and $split is not installed" "$s/split_config.de.apk"
refuse "two bases" "$s/base.apk: a second base APK" "$s/base.apk" "$s/base.apk"
refuse "a split twice" "$s/split_feature.apk: split feature given twice" \
    "$s/base.apk" "$s/split_feature.apk" "$s/split_feature.apk"
refuse "another version" "$b/split-feature-v3.apk: version code 3, the base has 2" \
    "$s/base.apk" "$b/split-feature-v3.apk"
refuse "another signer" "$b/split-unsigned-de.apk: signed differently than the base APK" \
    "$s/base.apk" "$b/split-unsigned-de.apk"
refuse "arm64-v8a only" "$no_abi" "$s/base.apk" "$b/abi/split_config.arm64_v8a.apk"
refuse "incomplete" "$incomplete; --allow-missing-native installs it anyway" \
    "$s/base.apk" "$b/abi/split_config.x86_64.apk" "$b/abi-extra/split_config.arm64_v8a.apk"
refuse "code loads missing" "native code incomplete for this PC (x86_64, this device's ABI): it lacks libsplitnative.so, which the app's code loads; this x86_64 build of the app is incomplete, so install its ARM (arm64-v8a) build with ARM translation installed (Hub: Components → ARM translation; its switch is in Advanced): an arm64-v8a or universal file, or from a store set to an ARM-only device profile; --allow-missing-native installs it anyway" \
    "$s/base.apk" "$b/abi/split_config.x86_64.apk" "$b/split-native.apk"
check "inspect incomplete" "native-libs arm64-v8a libbundle.so libextra.so
native-libs x86_64 libbundle.so
native-missing libextra.so
refused $incomplete" \
    "$($d inspect "$s/base.apk" "$b/abi/split_config.x86_64.apk" \
        "$b/abi-extra/split_config.arm64_v8a.apk" 2>&1 | grep -e ^native -e ^refused)"
check "inspect code loads" "native-libs x86_64 libbundle.so
native-loads libsplitnative.so
native-missing libsplitnative.so" \
    "$($d inspect "$s/base.apk" "$b/abi/split_config.x86_64.apk" "$b/split-native.apk" \
        2>&1 | grep ^native)"
check "split refused: nothing installed" "" "$(ls "$t/prefix/data/app" | grep split || true)"

# A session of the base and its splits; the app then reads a string only its xxhdpi split
# has, sees its German split's locale and runs its feature split's code. The base alone is
# there already, recorded as installed by the app (as an earlier session would have left it):
# the session is an update, which doesn't ask the user.
$d install --framework target/framework "$s/base.apk" > /dev/null 2>&1
awk -F '\t' -v OFS='\t' -v p="$split" -v i="$pkg" '$1 == p { $7 = i } 1' "$list" > "$list.new"
mv "$list.new" "$list"
check "split session" "D/Packages: split session names=[base.apk, split_config.de.apk, split_config.xxhdpi.apk, split_feature.apk]
D/Packages: split status 0 $split INSTALL_SUCCEEDED
D/Packages: split installed 2.0 splits=[config.de, config.xxhdpi, feature] sources=3
D/Packages: split launch $split/.feature.FeatureActivity" \
    "$(step splits)"
check "split launched" 1 "$(grep -c "Headless: not running .* run --log $split\$" "$t/splits.log")"
split_files() {
    ls "$t/prefix/data/app/$split" | grep apk | tr '\n' ' '
}
split_run() {
    timeout 300 $d run --framework target/framework -J-Ddroiduin.headless=1 "$split" 2>&1 \
        | tee -a "$t/split.log" | grep -e '^D/Split: ' -e '^E/Split: ' || true
}
split_ran="D/Split: density from the xxhdpi split de=true
D/Split: feature feature code, base tag Split
D/Split: splits [config.de, config.xxhdpi, feature] [split_config.de.apk, split_config.xxhdpi.apk, split_feature.apk] public=true info=[config.de, config.xxhdpi, feature] revisions=3
D/Split: base manifest label=Packages Test: Split version=2
D/Split: activity .feature.FeatureActivity split=feature"
all_splits="base.apk split_config.de.apk split_config.xxhdpi.apk split_feature.apk "
check "split files (session)" "$all_splits" "$(split_files)"
check "split run (session)" "$split_ran" "$(split_run)"

# The CLI: a base and one split, then splits alone join them (same version code); then the
# base alone replaces them all.
$d uninstall "$split" > /dev/null
split_app() { # whether the split app has a desktop entry, and its index the feature's activity
    printf '%s %s' \
        "$(test -f "$XDG_DATA_HOME/applications/droiduin-$split.desktop" && echo entry || echo none)" \
        "$(grep -c "^activity	$split.feature.FeatureActivity	" \
            "$t/prefix/data/app/$split/components")"
}
$d install --framework target/framework "$s/split_config.xxhdpi.apk" "$s/base.apk" > /dev/null 2>&1
check "split files (base + 1)" "base.apk split_config.xxhdpi.apk " "$(split_files)"
check "split app (base + 1: an add-on)" "none 0" "$(split_app)"
$d install --framework target/framework "$s/split_feature.apk" "$s/split_config.de.apk" \
    > /dev/null 2>&1
check "split files (splits added)" "$all_splits" "$(split_files)"
check "split app (feature split added)" "entry 1" "$(split_app)"
check "split run (CLI)" "$split_ran" "$(split_run)"
$d install --framework target/framework "$s/base.apk" > /dev/null 2>&1
check "split files (base alone)" "base.apk " "$(split_files)"
check "split app (base alone)" "none 0" "$(split_app)"
$d uninstall "$split" > /dev/null
# Native code: x86_64 as complete as arm64-v8a installs; an incomplete set installs when the
# user allows it.
$d install --framework target/framework "$s/base.apk" "$b/abi/split_config.x86_64.apk" \
    "$b/abi/split_config.arm64_v8a.apk" > /dev/null 2>&1
check "split files (complete native code)" "base.apk split_config.arm64_v8a.apk split_config.x86_64.apk " \
    "$(split_files)"
$d uninstall "$split" > /dev/null
$d install --allow-missing-native --framework target/framework "$s/base.apk" \
    "$b/abi/split_config.x86_64.apk" "$b/split-native.apk" > /dev/null 2>&1
check "split files (missing native allowed)" "base.apk split_config.x86_64.apk split_native.apk " \
    "$(split_files)"
$d uninstall "$split" > /dev/null

# Isolated splits (tests/apks/packages/isolated): each split's code is translated into a jar of
# its own and loads through a class loader of its own, the child of the loader of the split it
# uses, else of the base's; split contexts have those loaders, the application gives its base
# context a split's loader (as Chromium does), and a PathClassLoader over an installed split's
# APK takes its install-time jar. An install translated before (one jar for all) is translated
# again by the next run.
iso=com.example.packages.isolated
ib=$b/isolated
$d install --framework target/framework "$ib/base.apk" "$ib/split_a.apk" "$ib/split_b.apk" \
    > /dev/null 2>&1
iso_jars() {
    ls "$t/prefix/data/app/$iso" | grep '\.jar$' | tr '\n' ' '
}
iso_run() {
    timeout 300 $d run --verbose --framework target/framework -J-Ddroiduin.headless=1 "$iso" \
        > "$t/isolated.log" 2>&1 || true
    grep -e '^D/Isolated: ' -e '^E/Isolated: ' "$t/isolated.log"
    grep -c "dex load /data/app/$iso/split_b.jar installed" "$t/isolated.log"
}
iso_ran="D/Isolated: app loader replaced=true
D/Isolated: loaders b=true a=true base=true context=true app=true cached=true path=true null=true
D/Isolated: classes a sees Isolated base sees a=false a sees b=false
D/Isolated: missing split NameNotFoundException
D/Isolated: own loader over split b: loaded=true distinct=true isolated=true
1"
check "isolated jars" "classes.jar split_a.jar split_b.jar " "$(iso_jars)"
check "isolated run" "$iso_ran" "$(iso_run)"
sed -i '/^isolated$/d' "$t/prefix/data/app/$iso/classes.jar.stamp"
rm "$t/prefix/data/app/$iso/split_a.jar" "$t/prefix/data/app/$iso/split_b.jar"
check "isolated run (older translation)" "$iso_ran" "$(iso_run)"
check "isolated jars (translated again)" "classes.jar split_a.jar split_b.jar " "$(iso_jars)"
$d uninstall "$iso" > /dev/null

# Bundles: an .apkm installs the split for this device's ABI (x86_64) and every other split; a
# bundletool .apks (splits/, standalones/ skipped) the same; an .xapk with arm64-v8a code only
# is refused before anything is installed; an .xapk's OBB file goes to the app's OBB dir in
# data/media/0 (whatever its storage permission) and goes with the app; an
# APK that is not a zip (an older, encrypted .apkm) is refused. The extracted APKs are removed.
bd=$t/bundles
a=$b/abi
mkdir -p "$bd/apkm" "$bd/apks/splits" "$bd/apks/standalones" "$bd/arm" "$bd/extra" \
    "$bd/xapk/Android/obb/$split" "$bd/old"
cp "$s"/*.apk "$a"/*.apk "$bd/apkm/"
echo '{}' > "$bd/apkm/info.json"
cp "$s/base.apk" "$bd/apks/splits/base-master.apk"
cp "$a/split_config.x86_64.apk" "$bd/apks/splits/base-x86_64.apk"
cp "$a/split_config.arm64_v8a.apk" "$bd/apks/splits/base-arm64_v8a.apk"
cp "$s/base.apk" "$bd/apks/standalones/standalone-x86_64.apk"
: > "$bd/apks/toc.pb"
cp "$s/base.apk" "$bd/extra/base.apk"
cp "$a/split_config.x86_64.apk" "$bd/extra/split_config.x86_64.apk"
cp "$b/abi-extra/split_config.arm64_v8a.apk" "$bd/extra/split_config.arm64_v8a.apk"
cp "$s/base.apk" "$bd/arm/$split.apk"
cp "$a/split_config.arm64_v8a.apk" "$bd/arm/config.arm64_v8a.apk"
cp "$s/base.apk" "$bd/xapk/$split.apk"
cp "$a/split_config.x86_64.apk" "$bd/xapk/config.x86_64.apk"
echo expansion > "$bd/xapk/Android/obb/$split/main.2.$split.obb"
echo '{}' | tee "$bd/arm/manifest.json" > "$bd/xapk/manifest.json"
echo 'not a zip' > "$bd/old/base.apk"
for z in apkm:app.apkm apks:app.apks arm:arm.xapk xapk:app.xapk old:old.apkm extra:extra.apkm; do
    (cd "$bd/${z%%:*}" && zip -qr "../${z#*:}" .)
done
bundle() { # bundle <file>: installs it, prints the last output line
    $d install --framework target/framework "$bd/$1" 2>&1 | tail -n 1
}
check "apkm" "Installed $split 2.0 (Packages Test: Split), icon: monogram, splits: config.de config.x86_64 config.xxhdpi feature" \
    "$(bundle app.apkm)"
check "apkm files" "base.apk split_config.de.apk split_config.x86_64.apk split_config.xxhdpi.apk split_feature.apk " \
    "$(split_files)"
check "apkm libraries" "libbundle.so" "$(ls "$t/prefix/data/app/$split/lib/x86_64")"
$d uninstall "$split" > /dev/null
check "apks" "base.apk split_config.x86_64.apk " "$(bundle app.apks > /dev/null; split_files)"
$d uninstall "$split" > /dev/null
check "arm-only xapk" "droiduin: $bd/arm.xapk: $no_abi" \
    "$(bundle arm.xapk)"
check "incomplete apkm" "droiduin: $incomplete; --allow-missing-native installs it anyway" \
    "$(bundle extra.apkm)"
check "arm-only xapk: nothing installed" "" "$(ls "$t/prefix/data/app" | grep split || true)"
obb=$t/prefix/data/media/0/Android/obb/$split
check "xapk" "Expansion files main.2.$split.obb in $obb" "$(bundle app.xapk)"
check "xapk files" "base.apk split_config.x86_64.apk " "$(split_files)"
check "xapk obb" expansion "$(cat "$obb/main.2.$split.obb")"
$d uninstall "$split" > /dev/null
check "xapk obb uninstalled" "" "$(ls -d "$obb" 2>/dev/null || true)"
check "encrypted apkm" "droiduin: $bd/old.apkm: base.apk is not an APK (encrypted? older .apkm files are: download it again)" \
    "$(bundle old.apkm)"
check "bundles cleaned up" "" "$(ls -A "$t/prefix/data/app" | grep bundle || true)"

DROIDUIN_NO_USERNS=1 check uninstall "D/Packages: before visible=true
D/Packages: uninstall 0 event=android.intent.action.PACKAGE_REMOVED package:$ext after=false" \
    "$(DROIDUIN_NO_USERNS=1 step uninstall)"
check "uninstalled" "" "$(grep "^$ext	" "$t/prefix/data/system/packages.list" || true)"

check "install for delete" "$(installed cached,)" "$(allowed_step install)"
# The 420x900 output at density 1: the confirmation's Cancel at (282,500) and OK at
# (348,500); "Not allowed"'s OK at (359,510).
cat > "$t/delete.steps" <<STEPS
wait-log "^W/Uninstaller: Not uninstalling $pkg: $pkg did not install it" 60000
wait 1000
click 359 510
wait-log "^I/Uninstaller: Asking to uninstall $ext"
wait 1000
click 282 500
wait-log "^I/Uninstaller: Uninstall $ext: cancelled"
wait-log "^I/Uninstaller: Asking to uninstall $ext"
wait 1000
click 348 500
wait-log "^D/Packages: delete event"
wait-exit
STEPS
timeout -k 10 300 target/debug/wl-inject --size 420x900 --log "$t/delete.log" \
    --script "$t/delete.steps" -- env DROIDUIN_ROOT="$t/prefix" $d run \
    --framework target/framework -J-Ddroiduin.density=1 "$pkg" --component "$pkg.MainActivity" \
    --extra step=delete > "$t/delete.inject.log" 2>&1 || {
    echo "FAIL: delete (wl-inject):" >&2
    cat "$t/delete.inject.log" "$t/delete.log" >&2
    exit 1
}
check delete "D/Packages: delete self 1 1 result=null
D/Packages: delete cancel 2 0 result=null after=true
D/Packages: delete ok 3 -1 result=1
D/Packages: delete event=android.intent.action.PACKAGE_REMOVED package:$ext after=false" \
    "$(grep '^D/Packages: delete' "$t/delete.log")"
# Under each dialog, as under UninstallerActivity: paused, not stopped; the result before
# onResume.
check "delete: lifecycle" \
    "resume pause result 1 resume pause result 2 resume pause result 3 resume" \
    "$(grep '^D/PackagesLife: ' "$t/delete.log" | sed 's/^D\/PackagesLife: //' | head -n 10 |
        tr '\n' ' ' | sed 's/ $//')"
check "delete: uninstalled" "" "$(grep "^$ext	" "$t/prefix/data/system/packages.list" || true)"

# Install intents (Android's package installer): ACTION_VIEW of the plugin's APK through the
# app's own provider resolves to the package installer, asks (the user installs) and returns
# RESULT_OK with INSTALL_SUCCEEDED; ACTION_INSTALL_PACKAGE of the plugin signed by someone
# else is refused without asking: RESULT_FIRST_USER, INSTALL_FAILED_UPDATE_INCOMPATIBLE; a
# file: URI resolves to nothing and startActivity throws FileUriExposedException (API 24+).
check view "D/Packages: view resolves com.android.packageinstaller/.InstallStart
D/Packages: view install 4 -1 result=1
D/Packages: view event=android.intent.action.PACKAGE_ADDED package:$ext installed=true
D/Packages: view other signer 5 1 result=-7
D/Packages: view file resolves=false start=android.os.FileUriExposedException" "$(allowed_step view)"
check "view dialog" 'I/SystemDialog: showing "Packages: install app" (Do you want to install Packages Test: Hello?): Install, Cancel' \
    "$(grep '^I/SystemDialog: showing' "$t/view.ui.log")"

# A self-update, as an app's updater does it: the app (signed, installed by the user, in a
# prefix of its own) opens a newer version of itself with ACTION_VIEW; the user confirms the
# update; once it is in place the app ends (as Android kills a replaced package), its data
# kept.
s=$t/self
mkdir -p "$s"
DROIDUIN_ROOT="$s/prefix" XDG_DATA_HOME="$s/xdg-data" $d install --framework target/framework \
    tests/apks/packages/build/packages-signed-1.apk > /dev/null 2>&1
printf '[app."%s"]\ninstall_packages = "true"\n' "$pkg" >> "$s/prefix/data/system/permissions.toml"
mkdir -p "$s/prefix/data/data/$pkg/files"
cp tests/apks/packages/build/packages-signed-2.apk "$s/prefix/data/data/$pkg/files/update.apk"
cat > "$s/steps" <<'STEPS'
wait-log "^I/SystemDialog: showing .* install app. .Do you want to install an update to " 120000
wait 600
key Tab
key Return
wait-exit 120000
STEPS
timeout -k 10 300 target/debug/wl-inject --size 480x800 --log "$s/ui.log" --script "$s/steps" \
    -- env DROIDUIN_ROOT="$s/prefix" XDG_DATA_HOME="$s/xdg-data" $d run \
    --framework target/framework "$pkg" --component "$pkg.MainActivity" \
    --extra step=self-update > "$s/wl.log" 2>&1 || true
# Ended by the update (SIGTERM, as `droiduin stop`), not by its own end of the step.
grep -q '^I/droiduin: stopping the app' "$s/ui.log" || {
    echo "FAIL: self-update: the app was not ended:" >&2
    cat "$s/wl.log" "$s/ui.log" >&2
    exit 1
}
check "self-update" "D/Packages: self-update version 1" \
    "$(grep '^D/Packages: self-update' "$s/ui.log")"
check "self-update dialog" 'I/SystemDialog: showing "Packages: install app" (Do you want to install an update to Packages? Your existing data will not be lost.): Install, Cancel' \
    "$(grep '^I/SystemDialog: showing' "$s/ui.log")"
# Its last exit is the requested stop's (SIGTERM, 143: not a crash), with no crash reason.
check "self-update: last exit" "status 143" \
    "$(grep -e '^status' -e '^reason' "$s/prefix/data/data/$pkg/.droiduin_exit")"
check "self-updated" "version=2 marker=1" \
    "version=$(grep "^$pkg	" "$s/prefix/data/system/packages.list" | cut -f2) marker=$(cat "$s/prefix/data/data/$pkg/files/marker")"

[ "$fail" = 0 ] || exit 1
echo "ok: packages"
