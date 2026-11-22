#!/bin/sh
# End-to-end saved-state test over real Wayland: runs the state test APK in a headless cage
# (720x1280 portrait, density 1); the logged config changes are orientation + screen size +
# screen layout (0x580), then density (0x1000), clicks its Button twice, then
#   - resizes within portrait: relayout only, no relaunch;
#   - resizes to landscape: the app has a layout-land, so the Activity is relaunched with
#     its instance state (click count), the EditText's text, the retained object, and the
#     landscape layout;
#   - changes the output scale to 2: a density change relaunches it again at density 2.
set -eu
cd "$(dirname "$0")/../.."
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/state/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject

root=target/framework-tests/state
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

# The Button is 200x56 dp at the top left in both layouts.
cat > "$root/steps" <<'STEPS'
wait-log "^D/State: create saved=false" 30000
click 100 28
wait-log "^D/State: click 1$"
click 100 28
wait-log "^D/State: click 2$"
resize 720 1000
wait 300
resize 1280 720
wait-log "^D/State: create saved=true layout=land"
scale 2
wait-log "^D/State: create saved=true layout=land density=2.0"
key Escape
wait-exit 10000
STEPS

target/debug/wl-inject --size 720x1280 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 tests/apks/state/build/state.apk || {
    echo "FAIL: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$log" >&2 || true
    exit 1
}

got=$(grep -e '^D/State: create' -e '^I/Launcher: Relaunching' "$log" || true)
want='D/State: create saved=false layout=port density=1.0 clicks=0 edit= retained=null
I/Launcher: Relaunching com.example.state/.MainActivity for config changes 0x580
D/State: create saved=true layout=land density=1.0 clicks=2 edit=xx retained=kept2
I/Launcher: Relaunching com.example.state/.MainActivity for config changes 0x1000
D/State: create saved=true layout=land density=2.0 clicks=2 edit=xx retained=kept2'
if [ "$got" != "$want" ]; then
    echo "FAIL: state log differs; want:" >&2
    printf '%s\n' "$want" >&2
    echo "got:" >&2
    printf '%s\n' "$got" >&2
    grep -v '\[INFO\]' "$log" | grep -B2 -A8 'Exception\|NotImplemented' >&2 || true
    exit 1
fi
if grep -q 'NotImplemented\|^Exception in thread' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread' "$log" >&2
    exit 1
fi
echo "ok: state (2 relaunches: layout-land, density; instance + view state restored)"
