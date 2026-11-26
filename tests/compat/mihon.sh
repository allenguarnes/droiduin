#!/bin/sh
# Mihon (manga reader) and its source extensions, end to end, offline and opt-in (not part
# of tests/gate.sh): a local extension store on 127.0.0.1 (repo.json, index.min.json and
# apk/source.apk: tests/apks/packages' Mihon source, the store's signing key fingerprint
# its signer's; icon/<pkg>.png, covers/ and pages/ from tests/compat/mihon/) and Mihon
# driven with real Wayland input in a headless cage (tools/wl-inject, 420x900, density 1;
# screenshots in target/compat/mihon/).
# - Run 1: the mihon://extension-store link opens "Add extension store"; Add, then Browse >
#   Extensions lists the store's extension with the store's icon; Install downloads it and
#   commits a PackageInstaller session, which waits for the user (the app has no "install
#   unknown apps" access); the test turns the access on as the hub's switch does, and the
#   session installs the extension, which Mihon lists as installed (trusted: the store's key).
# - Run 2: Browse > Sources lists the extension's source; opening it loads its Popular page
#   from the extension's code: one manga per cover (PNG, JPEG, WebP; the URLs reach the
#   source through droiduin.test.covers), each cover drawn in the grid. Then the first manga's
#   page (details and one chapter from the source) and the chapter in the reader (paged, right
#   to left: Mihon's default): its two pages (a JPEG, and a PNG several times the screen's
#   size; droiduin.test.pages) drawn, turned with a tap, the arrow keys and the wheel, and
#   back to the manga page.
# - Run 3: the same chapter in the long strip (webtoon) reader: both pages drawn, scrolled with
#   the wheel, and back.
# NotImplemented members are logged (droiduin.trace_not_implemented), as image loaders swallow
# errors; runs 2 and 3 fail on any of them or a crash.
# Mihon's install (and its translation) is kept between runs; its data, the store and the
# extension are not.
#
# usage: tests/compat/mihon.sh   (MIHON_APK: default ~/Downloads/mihon-v0.21.3.apk)
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
apk=${MIHON_APK:-$HOME/Downloads/mihon-v0.21.3.apk}
[ -f "$apk" ] || { echo "skip: no Mihon APK at $apk (set MIHON_APK)"; exit 0; }
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/packages/build.sh > /dev/null 2>&1
sh tests/build.sh -p droiduin -p system -p wl-inject

pkg=app.mihon
ext=org.droiduin.test.source
root=$PWD/target/compat/mihon
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
mkdir -p "$root"
d=$PWD/target/debug/droiduin
fw=$PWD/target/framework
$d install --framework "$fw" "$apk" > "$root.install.log" 2>&1 || {
    echo "FAIL: installing Mihon:" >&2
    cat "$root.install.log" >&2
    exit 1
}
$d uninstall "$ext" > /dev/null 2>&1 || true
$d clear-data "$pkg" > /dev/null
rm -rf "$root/www" "$root"/*.log "$root"/*.png "$root"/*.steps "$root/port" \
    "$root/prefix/data/system/permissions.toml"
# Past onboarding, as after a first launch.
mkdir -p "$root/prefix/data/data/$pkg/shared_prefs" "$root/www/apk"
cat > "$root/prefix/data/data/$pkg/shared_prefs/${pkg}_preferences.xml" << 'EOF2'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <int name="__APP_STATE_last_version_code" value="39" />
    <boolean name="__APP_STATE_onboarding_complete" value="true" />
</map>
EOF2

source=tests/apks/packages/build/source.apk
cp "$source" "$root/www/apk/source.apk"
mkdir -p "$root/www/covers" "$root/www/icon" "$root/www/pages"
cp tests/compat/mihon/cover.png tests/compat/mihon/cover.jpg tests/compat/mihon/cover.webp \
    "$root/www/covers/"
cp tests/compat/mihon/page1.jpg tests/compat/mihon/page2.png "$root/www/pages/"
cp tests/compat/mihon/icon.png "$root/www/icon/$ext.png"
fingerprint=$("$HOME/Android/Sdk/build-tools/${BUILD_TOOLS:-36.0.0}/apksigner" verify \
    --print-certs "$source" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
printf '{"meta":{"name":"Droiduin Test","shortName":"droiduin","website":"http://127.0.0.1","signingKeyFingerprint":"%s"}}\n' \
    "$fingerprint" > "$root/www/repo.json"
printf '[{"name":"Tachiyomi: Droiduin Test","pkg":"%s","apk":"source.apk","lang":"en","code":1,"version":"1.4.1","nsfw":0,"sources":[{"name":"Droiduin Test","lang":"en","id":"4931033236047654400","baseUrl":"http://127.0.0.1"}]}]\n' \
    "$ext" > "$root/www/index.min.json"

cat > "$root/server.py" << 'EOF2'
import functools, http.server, sys
log = open(sys.argv[2], "a", buffering=1)
class Handler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, fmt, *args):
        log.write((fmt % args) + "\n")
server = http.server.HTTPServer(("127.0.0.1", 0), functools.partial(Handler, directory=sys.argv[1]))
print(server.server_address[1], flush=True)
server.serve_forever()
EOF2
pids=
trap 'kill $pids 2> /dev/null || true' EXIT
python3 -I "$root/server.py" "$root/www" "$root/server.log" > "$root/port" &
pids="$pids $!"
i=0
until [ -s "$root/port" ]; do
    i=$((i + 1))
    [ $i -lt 100 ] || { echo "FAIL: no store server" >&2; exit 1; }
    sleep 0.05
done
base=http://127.0.0.1:$(cat "$root/port")
store=$base/index.min.json

# mihon <name> [run args...]: runs Mihon in the cage with the steps in $root/<name>.steps,
# with the JVM options in $jvm (no spaces).
jvm=
mihon() {
    name=$1
    shift
    timeout 900 target/debug/wl-inject --size 420x900 --log "$root/$name.log" \
        --script "$root/$name.steps" -- \
        env DROIDUIN_HOST=none DROIDUIN_AUDIO=null "DROIDUIN_ROOT=$DROIDUIN_ROOT" \
        "XDG_DATA_HOME=$XDG_DATA_HOME" "$d" run --framework "$fw" -J-Ddroiduin.density=1 \
        $jvm "$pkg" "$@" || {
        echo "FAIL: Mihon run $name; log: $root/$name.log" >&2
        exit 1
    }
}

# Coordinates (420x900): the dialog's Add (366,526), the toolbar's back arrow (28,32), Browse
# in the navigation bar (292,860), the Extensions tab (209,88), the first extension's install
# button (380,263), the first source (125,188), the first manga in its grid (74,180), the first
# chapter on a manga page (100,435). In the reader, the first tap (centre) dismisses the
# tap-zone guide and shows the menu, the second hides it; the left third turns to the next page.
cat > "$root/install.steps" << EOF2
wait-log "^I/Window: First frame on screen" 180000
wait 8000
screenshot $root/add-store.png
click 366 526
wait 5000
click 28 32
wait 4000
click 292 860
wait 3000
click 209 88
wait 6000
screenshot $root/available.png
expect-pixel 40 262 #c040c0 20
click 380 263
wait-log "^I/PackageInstaller: Session .* waits for the user" 60000
wait 2000
screenshot $root/installing.png
wait-log "^I/PackageInstaller: Session .* installed $ext" 300000
wait 8000
screenshot $root/installed.png
EOF2
# The hub's switch, once the session waits.
(
    until grep -q "waits for the user" "$root/install.log" 2> /dev/null; do sleep 0.5; done
    sleep 2
    printf '\n[app."%s"]\ninstall_packages = "true"\n' "$pkg" >> "$root/prefix/data/system/permissions.toml"
) &
pids="$pids $!"
mihon install --view "mihon://extension-store?url=$store"

cat > "$root/source.steps" << EOF2
wait-log "^I/Window: First frame on screen" 180000
wait 6000
click 292 860
wait 4000
screenshot $root/sources.png
click 125 188
wait-log "^D/DroiduinTestSource: popular page 1" 60000
wait 3000
screenshot $root/popular.png
expect-pixel 74 180 #d03030 20
expect-pixel 210 180 #30a040 20
expect-pixel 346 180 #3050d0 20
click 74 180
wait-log "^D/DroiduinTestSource: manga update .* chapters=true" 60000
wait 4000
screenshot $root/manga.png
click 100 435
wait-log "^D/DroiduinTestSource: page list 2" 60000
wait 5000
click 210 450
wait 1500
click 210 450
wait 2000
screenshot $root/reader.png
expect-pixel 210 300 #e08020 20
expect-pixel 210 620 #2080e0 20
click 60 450
wait 2500
screenshot $root/reader-page2.png
expect-pixel 210 300 #20a070 20
expect-pixel 210 620 #a02060 20
key Right
wait 2500
expect-pixel 210 300 #e08020 20
scroll 210 450 0 3
wait 2500
expect-pixel 210 300 #20a070 20
key Escape
wait 4000
screenshot $root/reader-back.png
expect-pixel 66 150 #d03030 24
EOF2
jvm="-J-Ddroiduin.trace_not_implemented=1 -J-Ddroiduin.test.covers=$base/covers/cover.png,$base/covers/cover.jpg,$base/covers/cover.webp -J-Ddroiduin.test.pages=$base/pages/page1.jpg,$base/pages/page2.png"
mihon source

# Run 3: the same chapter in the long strip (webtoon) reader, Mihon's default reading mode
# set as its settings screen sets it. The page list is fetched again (the cache is cleared).
prefs=$root/prefix/data/data/$pkg/shared_prefs/${pkg}_preferences.xml
sed -i 's|^</map>|    <int name="pref_default_reading_mode_key" value="4" />\n</map>|' "$prefs"
rm -rf "$root/prefix/data/data/$pkg/cache"
cat > "$root/webtoon.steps" << EOF2
wait-log "^I/Window: First frame on screen" 180000
wait 6000
click 292 860
wait 4000
click 125 188
wait-log "^D/DroiduinTestSource: popular page 1" 60000
wait 3000
click 74 180
wait 5000
click 100 435
wait-log "^D/DroiduinTestSource: page list 2" 60000
wait 5000
click 210 450
wait 1500
click 210 450
wait 2000
screenshot $root/webtoon.png
expect-pixel 210 100 #e08020 20
expect-pixel 210 450 #2080e0 20
expect-pixel 210 800 #20a070 20
scroll 210 450 0 5
wait 2500
screenshot $root/webtoon-scrolled.png
expect-pixel 210 450 #20a070 20
expect-pixel 210 700 #a02060 20
key Escape
wait 4000
expect-pixel 66 150 #d03030 24
EOF2
mihon webtoon

fail=0
for want in "GET /apk/source.apk" ; do
    grep -q "$want" "$root/server.log" || { echo "FAIL: the store never served $want" >&2; fail=1; }
done
grep -q "^$ext	" "$root/prefix/data/system/packages.list" || {
    echo "FAIL: $ext not installed" >&2
    fail=1
}
[ "$(awk -F'\t' -v p="$ext" '$1 == p { print $7 }' "$root/prefix/data/system/packages.list")" = "$pkg" ] || {
    echo "FAIL: $ext not installed by $pkg" >&2
    fail=1
}
grep -q "^I/droiduin: dex load .* cached" "$root/source.log" || {
    echo "FAIL: the extension's code was not loaded from the cache in run 2" >&2
    fail=1
}
for run in source webtoon; do
    if grep -E "FATAL EXCEPTION|^W/NotImplemented" "$root/$run.log"; then
        echo "FAIL: a crash or framework gap in run $run (above)" >&2
        fail=1
    fi
done
[ "$fail" = 0 ] || exit 1
echo "ok: mihon (screenshots in $root)"
