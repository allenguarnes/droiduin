#!/bin/sh
# Opt-in smoke test of droiduin-hub inside a headless cage (tools/wl-inject),
# 1100x700: uninstalls a listed package through the confirm dialog (the CLI
# rewrites packages.list and the hub reloads it), visits every page, and
# switches night mode to light and back to dark, checking the hub's log and
# the window background. Skips when cage is missing. Not part of tests/gate.sh.
set -eu
cd "$(dirname "$0")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
cargo build -q -p hub -p droiduin -p wl-inject

root=$PWD/target/hub-tests/smoke
rm -rf "$root" && mkdir -p "$root/prefix/data/system"
printf 'org.example.one\t1\t1.0\tOne\t/nonexistent.apk\t1\norg.example.two\t2\t2.0\tTwo\t/nonexistent.apk\t1\n' \
    > "$root/prefix/data/system/packages.list"
mkdir -p "$root/prefix/data/app/org.example.one"

# Coordinates: rows are 66 px tall from y=61 (no icons in this prefix); the
# sidebar items sit at y=74/110/146/182.
cat > "$root/steps" <<EOF2
wait-log "^hub: first frame" 20000
wait 300
click 1058 94
wait 500
click 351 151
click 718 192
wait-log "^hub: packages.list reloaded [(]1 apps[)]" 20000
click 82 110
wait-log "^hub: page Appearance"
wait 400
screenshot $root/appearance.png
click 420 98
wait-log "^hub: settings saved: .*night_mode: Light"
wait 500
expect-pixel 700 600 #ffffff 8
click 490 98
wait-log "^hub: settings saved: .*night_mode: Dark"
wait 500
expect-pixel 700 600 #0a0a0a 8
click 75 146
wait-log "^hub: page Developer"
click 62 182
wait-log "^hub: page About"
screenshot $root/about.png
EOF2

target/debug/wl-inject --size 1100x700 --log "$root/hub.log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" XDG_DATA_HOME="$root/xdg" target/debug/droiduin-hub || {
    echo "FAIL: wl-inject failed; hub log:" >&2
    grep '^hub:' "$root/hub.log" >&2 || true
    exit 1
}
grep -q 'night_mode = "dark"' "$root/prefix/data/system/settings.toml" || {
    echo "FAIL: settings.toml does not hold night_mode = dark" >&2
    exit 1
}
[ -d "$root/prefix/data/app/org.example.one" ] && { echo "FAIL: app dir not removed" >&2; exit 1; }
echo "ok: hub smoke"
