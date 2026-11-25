#!/bin/sh
# NewPipe (org.schabi.newpipe, YouTube through NewPipeExtractor), opt-in (not part of
# tests/gate.sh): needs the user's APK (NEWPIPE_APK, default
# target/user-apks/org.schabi.newpipe/base.apk) and, for everything past the install,
# public YouTube pages on the internet (no account; skipped when youtube.com can't be reached).
# Driven with real Wayland input in a headless cage (tools/wl-inject, 420x900, density 1,
# fresh data; screenshots in target/compat/newpipe/):
# - the main screen's default kiosk (Live) lists videos;
# - the drawer's "Gaming trends" kiosk lists videos, and the first opens and plays: its
#   player service starts (androidx.media's caller check reads the platform package
#   "android"), ExoPlayer decodes it with no playback error (its media requests are POSTs
#   in fixed-length mode that YouTube answers with redirects, followed as on Android) and the
#   player shows a picture.
# YouTube retired its Trending page in July 2025: NewPipe's "Trending" kiosk shows "Could not
# parse website" on every platform (the API answers 400), so it is not checked.
# No crash and no NotImplemented member may be logged (droiduin.trace_not_implemented).
#
# usage: tests/compat/newpipe.sh
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
apk=${NEWPIPE_APK:-target/user-apks/org.schabi.newpipe/base.apk}
[ -f "$apk" ] || { echo "skip: no NewPipe APK at $apk (set NEWPIPE_APK)"; exit 0; }
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
curl -sf -o /dev/null --max-time 10 https://www.youtube.com/ \
    || { echo "skip: youtube.com not reachable (network checks)"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject

pkg=org.schabi.newpipe
root=$PWD/target/compat/newpipe
export DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg
mkdir -p "$root"
d=$PWD/target/debug/droiduin
fw=$PWD/target/framework
$d install --framework "$fw" "$apk" > "$root/install.log" 2>&1 || {
    echo "FAIL: installing NewPipe:" >&2
    cat "$root/install.log" >&2
    exit 1
}
$d clear-data "$pkg" > /dev/null
rm -f "$root"/*.log "$root"/*.png "$root"/*.steps

# Coordinates (420x900): the first-run notice's OK (359,563), the toolbar title (210,28; a
# first click there lets the next reach the app), the drawer button (28,28), its "Gaming
# trends" entry (120,425), a kiosk's first video (250,100); the player is the top 236 rows.
cat > "$root/run.steps" << EOF
wait-log "^I/Window: First frame on screen" 180000
wait 12000
click 359 563
wait 3000
screenshot $root/live.png
click 210 28
wait 1000
click 28 28
wait 3000
click 120 425
wait 12000
screenshot $root/gaming.png
click 250 100
wait-log "Creating an asynchronous MediaCodec adapter for track type video" 60000
wait 15000
screenshot $root/player.png
EOF
timeout 600 target/debug/wl-inject --size 420x900 --log "$root/run.log" \
    --script "$root/run.steps" -- \
    env DROIDUIN_HOST=none DROIDUIN_AUDIO=null "DROIDUIN_ROOT=$DROIDUIN_ROOT" \
    "XDG_DATA_HOME=$XDG_DATA_HOME" "$d" run --framework "$fw" -J-Ddroiduin.density=1 \
    -J-Ddroiduin.trace_not_implemented=1 "$pkg" || {
    echo "FAIL: NewPipe run; log: $root/run.log" >&2
    exit 1
}

fail=0
# structure <png> <what> <x> <y> <w> <h> <min>: the rect has at least <min> edges per width.
structure() {
    edges=$(java tests/compat/Compat.java blank "$1" "$3" "$4" "$5" "$6")
    awk "BEGIN { exit !($edges >= $7) }" || {
        echo "FAIL: $2 looks empty ($edges edges per width in $1)" >&2
        fail=1
    }
}
structure "$root/live.png" "Live kiosk list" 0 110 420 790 3
structure "$root/gaming.png" "Gaming trends list" 0 60 420 840 3
structure "$root/player.png" "player picture" 0 0 420 236 1
# The log until cage exits: then the window's surface goes, and ExoPlayer's placeholder
# surface finds no Wayland display for EGL.
sed '/Wayland connection lost/q' "$root/run.log" > "$root/checked.log"
bad="^(\[[^]]*\] )?E/AndroidRuntime|FATAL|NotImplemented|ErrorActivity|E/ACRA"
bad="$bad|E/ExoPlayerImplInternal: Playback error"
if grep -E "$bad" "$root/checked.log" > /dev/null; then
    echo "FAIL: crash, playback error or NotImplemented in $root/run.log:" >&2
    grep -E "$bad" "$root/checked.log" | head -n 5 >&2
    fail=1
fi
[ "$fail" = 0 ] || exit 1
echo "ok: newpipe (screenshots in $root)"
