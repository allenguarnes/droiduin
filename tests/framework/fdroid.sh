#!/bin/sh
# Opt-in end-to-end test of a real F-Droid app built with AndroidX, AppCompat, Material
# Components and Kotlin: OpenCalc 3.2.0 (com.darkempire78.opencalculator, versionCode 53,
# GPL-3.0, https://github.com/Darkempire78/OpenCalc). The APK is never committed: it is
# looked for at target/apks/opencalc.apk and the test skips without it; pass --fetch to
# download it from f-droid.org (checked against its SHA-256).
#
# Runs the app inside a headless cage through tools/wl-inject (420x900 output, density 1)
# with a fresh prefix and checks: the main screen (display card, key and history handle
# pixels), 12+7=19 typed with real pointer clicks (the app logs each evaluation), a resize
# to 900x600: landscape, so the Activity relaunches with its saved state into the app's
# layout-land (scientific keys left of the digits), keeping 19, and then the overflow menu
# (an AppCompat popup menu: ListPopupWindow over a PopupWindow) opened from the top-right
# button, whose "Clear History" item empties the saved history. Escape (Back) then closes
# the app. History is cleared after the relaunch: the relaunched app re-evaluates the
# restored 19 and, under load, could save it to the history again after an earlier clear.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
apk=target/apks/opencalc.apk
url=https://f-droid.org/repo/com.darkempire78.opencalculator_53.apk
sha=2642613868a8a80f0ce963a4863bc153e7281b97b3bbdf36ca92a99dded7134a
if [ ! -f "$apk" ]; then
    if [ "${1:-}" != "--fetch" ]; then
        echo "skip: fdroid ($apk missing; run with --fetch to download it)"
        exit 0
    fi
    mkdir -p "$(dirname "$apk")"
    curl -sSfL --retry 3 -o "$apk.part" "$url"
    echo "$sha  $apk.part" | sha256sum -c --quiet
    mv "$apk.part" "$apk"
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/fdroid
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# Key centers at 420x900: 1 (58,730), 2 (159,730), + (361,730), 7 (58,504), = (361,843).
# Clicks are 100 ms apart, like a fast human; the pointer then moves off the keys. Taps a
# few ms apart garble the input in the app itself: each key launches a Dispatchers.Default
# coroutine that reads the input field off the main thread, so they race (input.sh checks
# that the framework delivers gap-free taps in order).
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
move 10 450
wait 300
screenshot $root/main.png
expect-pixel 200 150 #dce2f9 6
expect-pixel 30 600 #f1f0f7 6
expect-pixel 200 258 #000000 40
click 58 730
wait 100
click 159 730
wait 100
click 361 730
wait 100
click 58 504
wait 100
click 361 843
wait-log "^Equation BigDecimal : 19$"
move 10 450
wait 300
screenshot $root/result.png
resize 900 600
wait-log "^D/ViewRoot: first measure.layout 900x600" 20000
wait 800
screenshot $root/resized.png
expect-pixel 400 100 #dce2f9 6
expect-pixel 450 243 #000000 40
expect-pixel 392 290 #f1f0f7 6
expect-pixel 172 290 #ffffff 6
click 876 16
wait 1500
screenshot $root/menu.png
expect-pixel 800 140 #eef0ff 6
expect-pixel 722 64 #1d1b20 40
click 766 61
wait 1000
expect-pixel 800 140 #dce2f9 6
key Escape
wait-exit 30000
STEPS

target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Ddroiduin.dump_views=1 "$apk" || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
}

# check <what> <regex>
check() {
    grep -q "$2" "$log" || {
        echo "FAIL: $1: no line matches $2; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2
        exit 1
    }
}
check "launch" '^I/Launcher: Resumed com.darkempire78.opencalculator/.activities.MainActivity'
check "input 12+7" '^Equation BigDecimal : 12+7$'
check "result 19" '^Equation BigDecimal : 19$'
check "relaunch" '^I/Launcher: Relaunching com.darkempire78.opencalculator/.activities.MainActivity'
prefs=$root/prefix/data/data/com.darkempire78.opencalculator/shared_prefs/com.darkempire78.opencalculator_preferences.xml
grep -q 'HISTORY_ELEMENTS">\[\]<' "$prefs" || {
    echo "FAIL: Clear History left the history: $(cat "$prefs")" >&2
    exit 1
}
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
    exit 1
fi
grep -e '^I/Launcher: ' -e '^I/Window: ' "$log" | sed 's/^/  /'
echo "ok: fdroid (OpenCalc main screen, 12+7=19 by pointer, landscape relaunch, overflow menu)"
