#!/bin/sh
# Moon+ Reader Pro (com.flyersoft.moonreaderp, an e-book reader), opt-in and offline: the
# user's APK and splits under target/ (not distributed), installed into a test prefix with
# storage "Allow privately" (the app's own /sdcard), run headless in cage (tools/wl-inject,
# 540x960, density 1; screenshots in target/compat/moonreader/). From fresh data the app
# copies its bundled sample book (Alice's Adventures in Wonderland, an EPUB) and its cover
# out on first run; the test closes the drawer and checks the Recent list draws the cover
# (Fresco decoding into a pooled bitmap), then opens the book (its NCX names an external DTD,
# which must not be fetched), dismisses the first-run tap-zone tips (a Gallery), turns a
# page, and checks the page shows text. Fails on a crash or any NotImplemented member hit.
#
# usage: tests/compat/moonreader.sh   (MOONREADER_APKS: a directory with base.apk and the
# split_config.*.apk files; default target/user-apks/moonreaderp)
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
apks=${MOONREADER_APKS:-target/user-apks/moonreaderp}
[ -f "$apks/base.apk" ] || { echo "skip: no Moon+ Reader APKs in $apks (set MOONREADER_APKS)"; exit 0; }
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

pkg=com.flyersoft.moonreaderp
root=$PWD/target/compat/moonreader
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
d=$PWD/target/debug/droiduin
fw=$PWD/target/framework
mkdir -p "$root/home"
$d install --framework "$fw" "$apks/base.apk" "$apks"/split_config.*.apk \
    > "$root/install.log" 2>&1 || {
    echo "FAIL: installing Moon+ Reader:" >&2
    cat "$root/install.log" >&2
    exit 1
}
$d clear-data "$pkg" > /dev/null
rm -rf "$root/prefix/data/media/private/$pkg" "$root"/*.png "$root/run.log"
mkdir -p "$root/prefix/data/system"
printf '[app."%s"]\nstorage = "private"\n' "$pkg" > "$root/prefix/data/system/permissions.toml"

# Coordinates (540x960): outside the first-run drawer (450,500), the Recent list's first
# cover (70,220), the reader's page-down zone (480,700).
cat > "$root/run.steps" << EOF
wait-log "^I/Window: First frame on screen" 180000
wait 8000
click 450 500
wait 6000
screenshot $root/shelf.png
click 70 220
wait-log "^I/MR2: .loadFile:.*Alice_en.epub" 60000
wait 8000
screenshot $root/tips.png
click 270 300
wait 3000
click 480 700
wait 4000
screenshot $root/page.png
EOF
timeout 600 target/debug/wl-inject --size 540x960 --log "$root/run.log" \
    --script "$root/run.steps" -- \
    env "HOME=$root/home" DROIDUIN_HOST=none DROIDUIN_AUDIO=null \
    "DROIDUIN_ROOT=$DROIDUIN_ROOT" "XDG_DATA_HOME=$XDG_DATA_HOME" \
    "$d" run --framework "$fw" -J-Ddroiduin.density=1 \
    -J-Ddroiduin.trace_not_implemented=1 "$pkg" || {
    echo "FAIL: Moon+ Reader run; log: $root/run.log" >&2
    exit 1
}

fail=0
# Edge density (Compat blank): a drawn cover or a page of text scores far above an empty
# rect (0 to a few).
cover=$(java tests/compat/Compat.java blank "$root/shelf.png" 20 145 100 140)
text=$(java tests/compat/Compat.java blank "$root/page.png" 40 120 460 300)
awk "BEGIN { exit !($cover > 40) }" || { echo "FAIL: no cover on the shelf ($cover)" >&2; fail=1; }
awk "BEGIN { exit !($text > 40) }" || { echo "FAIL: no text on the page ($text)" >&2; fail=1; }
if grep -E "FATAL EXCEPTION|^W/NotImplemented|####ERROR####" "$root/run.log"; then
    echo "FAIL: a crash, an app error or a framework gap (above)" >&2
    fail=1
fi
[ "$fail" = 0 ] || exit 1
echo "ok: moonreader (cover $cover, page $text; screenshots in $root)"
