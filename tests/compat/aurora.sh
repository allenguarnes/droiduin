#!/bin/sh
# Aurora Store (a Google Play client), offline and opt-in (not part of tests/gate.sh), driven
# with real Wayland input in a headless cage (tools/wl-inject, 420x900, density 1; screenshots
# in target/compat/aurora/). Its startup reads an R8-obfuscated HiddenApiBypass, which the
# translator recognizes by shape (its class initializer would reach sun.misc.Unsafe).
# - Run 1, fresh data: the onboarding's Welcome page, Next to its Permissions page (whose
#   app-links row asks DomainVerificationManager), Finish. Aurora then restarts itself through
#   ProcessPhoenix, whose activity runs in another process on Android; here it shares the
#   app's process and ends it, so the run stops at "Finishing onboarding".
# - Run 2: past onboarding (seeded: Aurora saves its onboarding settings on a background
#   thread that the restart races), the login screen (Google and Anonymous buttons).
# No run touches the network. Both must log no crash and no NotImplemented member
# (droiduin.trace_not_implemented).
#
# usage: tests/compat/aurora.sh   (AURORA_APK: default ~/Downloads/com.aurora.store_76.apk)
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
apk=${AURORA_APK:-$HOME/Downloads/com.aurora.store_76.apk}
[ -f "$apk" ] || { echo "skip: no Aurora Store APK at $apk (set AURORA_APK)"; exit 0; }
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject

pkg=com.aurora.store
root=$PWD/target/compat/aurora
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
mkdir -p "$root"
d=$PWD/target/debug/droiduin
fw=$PWD/target/framework
$d install --framework "$fw" "$apk" > "$root.install.log" 2>&1 || {
    echo "FAIL: installing Aurora Store:" >&2
    cat "$root.install.log" >&2
    exit 1
}
$d clear-data "$pkg" > /dev/null
rm -f "$root"/*.log "$root"/*.png "$root"/*.steps

# aurora <name>: runs Aurora in the cage with the steps in $root/<name>.steps.
aurora() {
    timeout 600 target/debug/wl-inject --size 420x900 --log "$root/$1.log" \
        --script "$root/$1.steps" -- \
        env DROIDUIN_HOST=none DROIDUIN_AUDIO=null "DROIDUIN_ROOT=$DROIDUIN_ROOT" \
        "XDG_DATA_HOME=$XDG_DATA_HOME" "$d" run --framework "$fw" -J-Ddroiduin.density=1 \
        -J-Ddroiduin.trace_not_implemented=1 "$pkg"
}

# Coordinates (420x900): the pager's dots (208,32) and (220,32), Next/Finish (312,863), the
# login screen's Google button (140,590).
cat > "$root/onboarding.steps" << EOF
wait-log "^I/Window: First frame on screen" 180000
wait 6000
screenshot $root/welcome.png
expect-pixel 208 32 #475d92 20
click 312 863
wait 4000
screenshot $root/permissions.png
expect-pixel 220 32 #475d92 20
expect-pixel 205 32 #c5c6d0 20
click 312 863
wait-log "Finishing onboarding" 30000
EOF
# The app ending itself (ProcessPhoenix) may end the run early: judged by the log instead.
aurora onboarding || true
grep -q "Finishing onboarding" "$root/onboarding.log" || {
    echo "FAIL: onboarding did not finish; log: $root/onboarding.log" >&2
    exit 1
}

prefs=$root/prefix/data/data/$pkg/shared_prefs
mkdir -p "$prefs"
cat > "$prefs/${pkg}_preferences.xml" << 'EOF'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="PREFERENCE_INTRO" value="true" />
</map>
EOF
cat > "$root/login.steps" << EOF
wait-log "^I/Window: First frame on screen" 180000
wait 8000
screenshot $root/login.png
expect-pixel 140 590 #475d92 20
EOF
aurora login || {
    echo "FAIL: Aurora run login; log: $root/login.log" >&2
    exit 1
}

fail=0
for log in "$root/onboarding.log" "$root/login.log"; do
    if grep -E "^E/AndroidRuntime|FATAL|NotImplemented" "$log" > /dev/null; then
        echo "FAIL: crash or NotImplemented in $log:" >&2
        grep -E "^E/AndroidRuntime|FATAL|NotImplemented" "$log" | head -n 5 >&2
        fail=1
    fi
done
[ "$fail" = 0 ] || exit 1
echo "ok: aurora (screenshots in $root)"
