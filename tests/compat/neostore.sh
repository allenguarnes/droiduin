#!/bin/sh
# Neo Store (com.machiav3lli.fdroid, an F-Droid client) launch, opt-in like the survey. Its
# Application.onCreate calls its own R8-reshaped copy of LSPosed's HiddenApiBypass, whose
# real body writes ART offsets through sun.misc.Unsafe; the translator must stub it. Checks
# that the app draws a first frame that isn't blank and logs no FATAL exception. The app
# may try to sync its repositories over the network; the checks don't depend on it.
#
# NEOSTORE_NETWORK=1 adds the network step, driven with real Wayland input in a headless cage
# (tools/wl-inject, 420x900, density 1; screenshots in target/compat/neostore/): the
# onboarding with only the F-Droid repository enabled and its sync; then, with the "Install
# other apps" switch on, the main button on an app's page updates Editor (installed one
# version behind, from f-droid.org) and installs Diary, both through PackageInstaller
# sessions, and packages.list names Neo Store as their installer. Needs f-droid.org (no
# account) and takes a few minutes, most of it the index sync.
#
# The APK isn't redistributable from here: put it at target/user-apks/neostore/base.apk
# (or name it in NEOSTORE_APK); skips when it is absent.
#
# usage: tests/compat/neostore.sh   (NEOSTORE_NETWORK=1 for the network step)
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
. tests/compat/lib.sh
apk=${NEOSTORE_APK:-target/user-apks/neostore/base.apk}
[ -f "$apk" ] || { echo "skip: $apk absent"; exit 0; }
compat_setup
pkg=com.machiav3lli.fdroid
dir=target/compat/neostore
log=$dir/run.log

fail() {
    echo "FAIL: $1" >&2
    tail -n 60 "$log" >&2
    exit 1
}

install_app "$apk" "$dir"
[ -f "$DROIDUIN_ROOT/data/app/$pkg/classes.jar" ] || { tail -n 20 "$dir/install.log" >&2; exit 1; }
snap=$PWD/$dir/snapshot.png
timeout -k 5 120 "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 \
    "-J-Ddroiduin.snapshot=$snap" "$pkg" > "$log" 2>&1 || true
! grep -q 'FATAL EXCEPTION\|^Exception in thread "main"' "$log" \
    || fail "crashed: $(first_failure "$log")"
[ -f "$snap" ] || fail "no first frame"
edges=$(java tests/compat/Compat.java blank "$snap")
awk "BEGIN { exit !($edges >= 1) }" || fail "first frame is blank"
echo "ok: neostore (first frame drawn, $edges edge lines)"

[ "${NEOSTORE_NETWORK:-}" = 1 ] || exit 0
command -v cage > /dev/null || { echo "skip: network step needs cage"; exit 0; }
sh tests/build.sh -p wl-inject
root=$PWD/$dir
editor=org.billthefarmer.editor
diary=org.billthefarmer.diary

# neo <name> [intent...]: runs Neo Store in the cage with the steps in $root/<name>.steps,
# its output in $root/<name>.log; fails on a crash or a NotImplemented member.
neo() {
    name=$1
    shift
    log=$dir/$name.log
    timeout 900 target/debug/wl-inject --size 420x900 --log "$log" \
        --script "$root/$name.steps" -- \
        env DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_VERBOSE=1 \
        "DROIDUIN_ROOT=$DROIDUIN_ROOT" "XDG_DATA_HOME=$XDG_DATA_HOME" "$droiduin" run \
        --framework "$fw" -J-Ddroiduin.density=1 -J-Ddroiduin.trace_not_implemented=1 \
        "$pkg" "$@" > "$dir/$name.steps.log" 2>&1 || fail "$name: $(tail -n 1 "$dir/$name.steps.log")"
    ! grep -q 'FATAL EXCEPTION\|NotImplemented' "$log" \
        || fail "$name: $(grep -m1 'FATAL EXCEPTION\|NotImplemented' "$log")"
}

# installer_of <package>: its version code and installer in packages.list.
installer_of() {
    awk -F'\t' -v p="$1" '$1 == p { print $2, $7 }' "$DROIDUIN_ROOT/data/system/packages.list"
}

# Onboarding (420x900): Next (210,863) to the repositories page, IzzyOnDroid's switch off
# (370,323), which moves it to the disabled list and the Guardian Project's switch up to the
# same place, that one off too, "Sync and start" (310,863). Editor isn't
# installed yet, so the sync's automatic updates leave it to the button.
cat > "$root/sync.steps" << EOF2
wait-log "^I/Window: First frame on screen" 180000
wait 4000
click 210 863
wait 3000
click 370 323
wait 1500
click 370 323
wait 1500
screenshot $root/repositories.png
click 310 863
wait-log "^I/BatchSyncWorker: Batch sync complete: 1 succeeded" 600000
wait 3000
EOF2
neo sync

# Editor one version behind the repository's latest (f-droid.org lists newest first).
versions=$(curl -sSf --retry 3 "https://f-droid.org/api/v1/packages/$editor" |
    grep -o '"versionCode":[0-9]*' | cut -d: -f2)
latest=$(echo "$versions" | sed -n 1p)
old=$(echo "$versions" | sed -n 2p)
[ -n "$old" ] || fail "f-droid.org lists no older $editor"
curl -sSfL --retry 3 -o "$root/editor_$old.apk" "https://f-droid.org/repo/${editor}_$old.apk"
"$droiduin" install --framework "$fw" "$root/editor_$old.apk" > "$dir/editor.install.log" 2>&1 \
    || { log=$dir/editor.install.log; fail "installing $editor $old"; }
printf '\n[app."%s"]\ninstall_packages = "true"\n' "$pkg" \
    >> "$DROIDUIN_ROOT/data/system/permissions.toml"

# The app's page: its main button (Update, or Install) at (240,230).
for app in $editor $diary; do
    cat > "$root/$app.steps" << EOF2
wait-log "^I/Window: First frame on screen" 180000
wait 8000
screenshot $root/$app.page.png
click 240 230
wait-log "^I/PackageInstaller: Session [0-9]* installed $app" 180000
wait 3000
screenshot $root/$app.done.png
EOF2
    neo "$app" --view "market://details?id=$app"
done
set -- $(installer_of $editor)
[ "${1:-}" = "$latest" ] && [ "${2:-}" = "$pkg" ] \
    || fail "$editor not updated to $latest by $pkg: ${*:-not installed}"
set -- $(installer_of $diary)
[ "${2:-}" = "$pkg" ] || fail "$diary not installed by $pkg: ${*:-not installed}"
echo "ok: neostore network (updated $editor $old -> $latest, installed $diary)"
