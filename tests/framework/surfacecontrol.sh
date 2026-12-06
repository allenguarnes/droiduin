#!/bin/sh
# End-to-end test of SurfaceControl layers with the surfacecontrol test APK, live inside a
# headless cage through tools/wl-inject (420x900, density 1). A SurfaceView at (20,20)
# 300x200 is blue (#1565c0); layer A (red #e53935, lockCanvas on Surface(SurfaceControl)) is
# under the view's SurfaceControl at window (40,40) 100x100; layer B (green #43a047, EGL,
# drawn while offscreen) is reparented under it at window (80,80) 100x100 with a higher z;
# layer C (orange #ff9800) is under the window's root SurfaceControl at (300,400) 80x80, above
# the window. Each Space applies one transaction (see the app's MainActivity):
# 1. A above B, A cropped to its left half (window x 40..90), C moved to (300,500) at half
#    alpha (blended over the window where the compositor has wp_alpha_modifier_v1).
# 2. B hidden; A reparented to the window's root (window (20,20), still cropped) above the
#    window; C opaque.
# 3. A and C reparented to null and released: gone; B released while parented: stays hidden.
# Headless first: the same transactions run (no display), and nothing throws; then the
# SurfaceView lifecycle checks (LifecycleActivity, headless): AOSP's callback contract through
# visibility flips, detach and reattach, a recycling list, stop/start and recreate() with a
# pooled view, each surfaceCreated doing new Surface(getSurfaceControl()).
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/surfacecontrol/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject
apk=tests/apks/surfacecontrol/build/surfacecontrol.apk

root=target/framework-tests/surfacecontrol
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}

# ---- headless: the API runs without a display ----
headless=$root/headless.log
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" > "$headless" 2>&1 &
pid=$!
i=0
while ! grep -q '^D/Sc: step 0 applied' "$headless"; do
    i=$((i + 1))
    if [ $i -gt 300 ] || ! kill -0 $pid 2> /dev/null; then
        kill $pid 2> /dev/null || true
        fail "headless run did not apply its layers" "$headless"
    fi
    sleep 0.1
done
kill $pid 2> /dev/null || true
wait $pid 2> /dev/null || true
grep -q '^D/Sc: offscreen control valid true, view control before creation null$' \
    "$headless" || fail "SurfaceControl before the view's surface" "$headless"
grep -q '^D/Sc: layers built: egl true, surfaces true true true$' "$headless" ||
    fail "headless layers" "$headless"

# ---- SurfaceView lifecycle contract (headless) ----
life=$root/lifecycle.log
DROIDUIN_ROOT="$root/prefix" timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 "$apk" --component .LifecycleActivity \
    > "$life" 2>&1 || true
if grep -q '^E/ScLife: VIOLATION' "$life" ||
    ! grep -q '^D/ScLife: done: .* violations 0$' "$life"; then
    fail "SurfaceView lifecycle contract" "$life"
fi

# ---- live in cage ----
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Sc: step 0 applied" 15000
wait 1000
screenshot $root/built.png
expect-pixel 250 180 #1565c0 4
expect-pixel 50 50 #e53935 4
expect-pixel 150 150 #43a047 4
expect-pixel 100 100 #43a047 4
expect-pixel 340 440 #ff9800 4
expect-pixel 400 700 #fafafa 4
expect-pixel 10 10 #fafafa 4
key space
wait-log "^D/Sc: step 1 applied"
wait 1000
screenshot $root/step1.png
expect-pixel 80 100 #e53935 4
expect-pixel 100 100 #43a047 4
expect-pixel 120 60 #1565c0 4
expect-pixel 50 50 #e53935 4
expect-pixel 340 440 #fafafa 4
key space
wait-log "^D/Sc: step 2 applied"
wait 1000
screenshot $root/step2.png
expect-pixel 30 110 #e53935 4
expect-pixel 100 60 #1565c0 4
expect-pixel 150 150 #1565c0 4
expect-pixel 340 540 #ff9800 4
key space
wait-log "^D/Sc: step 3 applied"
wait-log "^D/Sc: released: valid false false false"
wait 1000
screenshot $root/step3.png
expect-pixel 30 110 #1565c0 4
expect-pixel 150 150 #1565c0 4
expect-pixel 340 540 #fafafa 4
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" || fail "wl-inject failed" "$log"

# Half alpha: blended over the window's #fafafa, or opaque (logged) without the protocol.
alpha="blended"
if grep -q '^I/droiduin: layer alpha shows opaque' "$log"; then
    alpha="opaque (no wp_alpha_modifier_v1)"
    want='#ff9800'
else
    want='#fcc97d'
fi
cat > "$root/Probe.java" <<'EOF'
public class Probe {
    public static void main(String[] a) throws Exception {
        java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.File(a[0]));
        int got = img.getRGB(Integer.parseInt(a[1]), Integer.parseInt(a[2]));
        int want = Integer.parseInt(a[3].substring(1), 16);
        for (int s = 0; s < 24; s += 8) {
            if (Math.abs((got >> s & 0xff) - (want >> s & 0xff)) > 6) {
                System.err.printf("FAIL: (%s,%s) is #%06x, want %s%n", a[1], a[2],
                        got & 0xffffff, a[3]);
                System.exit(1);
            }
        }
    }
}
EOF
java "$root/Probe.java" "$root/step1.png" 340 540 "$want" || fail "half alpha layer" "$log"
cat "$headless" "$life" >> "$log"

if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
    exit 1
fi
echo "ok: surfacecontrol (layers under a SurfaceView and the window root: lockCanvas + EGL" \
    "producers, position, z order, crop, visibility, reparent, release; alpha $alpha;" \
    "SurfaceView lifecycle contract)"
