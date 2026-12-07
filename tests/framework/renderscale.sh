#!/bin/sh
# End-to-end test of the render scale ("Render resolution") and of an app's own display
# settings: runs the renderscale test APK in a headless cage through tools/wl-inject
# (1280x720 output at scale 1, where cage maximizes the window) at render scale 1, 1.5 and 2.
# Every run must show the same picture and take the same input, while the app sees more
# pixels:
# - DisplayMetrics, the window's bounds and the display's mode grow with the render scale
#   (1280x720 px at 160 dpi, 1920x1080 at 240, 2560x1440 at 320) and the dp size stays
#   1280x720;
# - cage's screenshot (the output's own 1280x720 px) has the SurfaceView's orange at
#   (40,40)-(240,160), the tap targets below it and the corner marker at the same places;
# - a click at the same screen position hits the same view (and reaches it at that
#   position times the render scale, in the app's px).
# Where the value comes from, in order: DROIDUIN_RENDER_SCALE, the app's own render_scale
# (permissions.toml), the droiduin.render_scale setting. An app's own density_factor wins
# over the setting too.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/renderscale/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject
apk=tests/apks/renderscale/build/renderscale.apk

root=target/framework-tests/renderscale
rm -rf "$root" && mkdir -p "$root"
prefix=$root/prefix
DROIDUIN_ROOT="$prefix" target/debug/droiduin install --framework target/framework "$apk" \
    > /dev/null
system=$prefix/data/system

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}

# picture NAME: the steps of a run that checks the picture and the taps, in screen px.
picture() {
    cat > "$root/$1.steps" <<EOF2
wait-log "^D/RenderScale: surface " 30000
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/RenderScale: metrics "
move 600 600
wait 500
screenshot $root/$1.png
# The SurfaceView, inside and just outside two of its corners.
expect-pixel 44 44 #ff9800 4
expect-pixel 236 156 #ff9800 4
expect-pixel 36 36 #fafafa 4
expect-pixel 244 164 #fafafa 4
# The marker in the window's corner: the window is as large as before.
expect-pixel 1270 710 #e53935 4
expect-pixel 1236 676 #fafafa 4
expect-pixel 140 240 #1565c0 4
click 140 240
wait-log "^D/RenderScale: tap first at "
wait 300
expect-pixel 140 240 #43a047 4
expect-pixel 140 360 #1565c0 4
click 140 360
wait-log "^D/RenderScale: tap second at "
key Escape
wait-exit 30000
EOF2
}

# run NAME [VAR=value...]: the app with these variables, under the steps of NAME.
run() {
    name=$1
    shift
    log=$root/$name.log
    target/debug/wl-inject --size 1280x720 --log "$log" --script "$root/$name.steps" -- \
        env DROIDUIN_ROOT="$prefix" "$@" target/debug/droiduin run --framework target/framework \
        "$apk" || fail "wl-inject failed ($name)" "$log"
    ! grep -q 'wp_viewporter' "$log" || fail "$name: the compositor can't scale buffers" "$log"
}

# sees NAME METRICS SURFACE FIRST SECOND: what the app logged in run NAME.
sees() {
    log=$root/$1.log
    grep -qxF "D/RenderScale: metrics $2" "$log" || fail "$1: metrics are not $2" "$log"
    grep -qxF "D/RenderScale: surface $3 px" "$log" || fail "$1: surface is not $3" "$log"
    grep -qxF "D/RenderScale: tap first at $4 px" "$log" || fail "$1: first tap not at $4" "$log"
    grep -qxF "D/RenderScale: tap second at $5 px" "$log" ||
        fail "$1: second tap not at $5" "$log"
}

one="1280x720 px, 160 dpi, density 1.0, 1280x720 dp, window 1280x720 px, mode 1280x720"
half="1920x1080 px, 240 dpi, density 1.5, 1280x720 dp, window 1920x1080 px, mode 1920x1080"
two="2560x1440 px, 320 dpi, density 2.0, 1280x720 dp, window 2560x1440 px, mode 2560x1440"

# Nothing set: the window's own resolution.
picture plain
run plain
sees plain "$one" 200x120 140,240 140,360

# The override, and an invalid one, which is ignored.
picture env
run env DROIDUIN_RENDER_SCALE=1.5
sees env "$half" 300x180 210,360 210,540
picture invalid
run invalid DROIDUIN_RENDER_SCALE=sharp
sees invalid "$one" 200x120 140,240 140,360

# The setting.
mkdir -p "$system"
printf '[droiduin]\nrender_scale = "2"\n' > "$system/settings.toml"
picture setting
run setting
sees setting "$two" 400x240 280,480 280,720

# The app's own value wins over the setting, and the override over both.
printf '[app."com.example.renderscale"]\nrender_scale = "1.5"\n' > "$system/permissions.toml"
picture app
run app
sees app "$half" 300x180 210,360 210,540
picture override
run override DROIDUIN_RENDER_SCALE=1
sees override "$one" 200x120 140,240 140,360

# The app's own Display size wins over the setting too (0.5 there): 200 dpi, and 300 with
# its render scale, in a window of the same 1024x576 dp.
printf '[droiduin]\ndensity_factor = "0.5"\n' > "$system/settings.toml"
printf '[app."com.example.renderscale"]\ndensity_factor = "1.25"\nrender_scale = "1.5"\n' \
    > "$system/permissions.toml"
cat > "$root/factor.steps" <<'EOF2'
wait-log "^D/RenderScale: metrics " 30000
key Escape
wait-exit 30000
EOF2
run factor
grep -qxF "D/RenderScale: metrics 1920x1080 px, 300 dpi, density 1.875, 1024x576 dp, window 1920x1080 px, mode 1920x1080" \
    "$root/factor.log" || fail "the app's own density factor" "$root/factor.log"
cp "$root/factor.steps" "$root/factor1.steps"
run factor1 DROIDUIN_RENDER_SCALE=1
grep -qxF "D/RenderScale: metrics 1280x720 px, 200 dpi, density 1.25, 1024x576 dp, window 1280x720 px, mode 1280x720" \
    "$root/factor1.log" || fail "the app's own density factor at render scale 1" "$root/factor1.log"

echo "ok: renderscale (1x, 1.5x and 2x: 1280x720, 1920x1080 and 2560x1440 px at 160, 240 and 320 dpi in the same 1280x720 dp window; the same picture, SurfaceView place and tap targets on screen; override > app's own > setting, for the density factor too)"
