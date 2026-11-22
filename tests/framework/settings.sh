#!/bin/sh
# Settings end to end, with the host desktop mocked out (DROIDUIN_HOST=none): a temp prefix
# whose settings.toml sets night mode dark, accent #3366cc, font scale 1.3 and a 24-hour
# clock. The settings test APK (Theme.DeviceDefault.DayNight) logs what it sees:
#   1. headless snapshot: night uiMode, fontScale 1.3, system_accent1_500 equal to
#      settings::Palette's (from the settings dump example), Settings.System.TIME_12_24,
#      System writes allowed and Global writes denied; the snapshot's corner is dark.
#   2. live: while the app runs, the script switches the store to light with accent
#      #cc3366; the Activity relaunches for uiMode + assets (0x80000200) with the light
#      background and the new palette, and the Secure.ui_night_mode observer fires.
set -eu
cd "$(dirname "$0")/../.."
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/settings/build.sh > /dev/null
cargo build -q -p droiduin -p settings --example dump

root=target/framework-tests/settings
rm -rf "$root" && mkdir -p "$root/prefix/data/system"
store=$root/prefix/data/system/settings.toml
apk=tests/apks/settings/build/settings.apk
export DROIDUIN_HOST=none DROIDUIN_ROOT="$root/prefix"

settings() { # night accent
    cat > "$store.tmp" <<EOF
[system]
font_scale = "1.3"
time_12_24 = "24"

[droiduin]
night_mode = "$1"
accent = "$2"
EOF
    mv "$store.tmp" "$store"
}

# The palette's system_accent1_500 for the store's accent, as settings computes it.
accent500() {
    target/debug/examples/dump | awk '$1 == "system_accent1_500" { print "#ff" substr($2, 2) }'
}

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '^\[' "$2" >&2 || true
    exit 1
}

# 1. Startup values and the dark snapshot.
settings dark '#3366cc'
dark_accent=$(accent500)
log=$root/snapshot.log
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    "-J-Ddroiduin.snapshot=$PWD/$root/dark.png" "$apk" > "$log" 2>&1 || fail "run failed" "$log"
want="D/Settings: create night=true fontScale=1.3 locales=en-US accent1_500=$dark_accent"
grep -q "^$want .* time_12_24=24 is24=true ui_night_mode=2$" "$log" \
    || fail "want '$want ... time_12_24=24 is24=true ui_night_mode=2'" "$log"
grep -q '^D/Settings: put system=true read=7$' "$log" || fail "System put" "$log"
grep -q '^D/Settings: put global denied$' "$log" || fail "Global put not denied" "$log"
grep -q 'droiduin_test = "7"' "$store" || fail "System put not in the store" "$log"
cat > "$root/Corner.java" <<'EOF'
public class Corner {
    public static void main(String[] a) throws Exception {
        int p = javax.imageio.ImageIO.read(new java.io.File(a[0])).getRGB(2, 2);
        int lum = ((p >> 16) & 0xff) + ((p >> 8) & 0xff) + (p & 0xff);
        System.out.printf("#%08x %s%n", p, lum < 3 * 64 ? "dark" : "light");
    }
}
EOF
corner=$(java "$root/Corner.java" "$root/dark.png")
case $corner in *dark) ;; *) fail "snapshot corner is $corner, want dark" "$log" ;; esac

# 2. Live change: night -> light, accent -> #cc3366.
log=$root/live.log
settings dark '#3366cc'
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$apk" \
    > "$log" 2>&1 &
pid=$!
trap 'kill $pid 2> /dev/null || true' EXIT
wait_log() { # pattern
    i=0
    while ! grep -q "$1" "$log"; do
        i=$((i + 1))
        [ $i -lt 300 ] || fail "timed out waiting for '$1'" "$log"
        kill -0 $pid 2> /dev/null || fail "app exited waiting for '$1'" "$log"
        sleep 0.1
    done
}
wait_log '^I/Launcher: Resumed'
settings light '#cc3366'
light_accent=$(accent500)
[ "$light_accent" != "$dark_accent" ] || fail "test accents give the same palette" "$log"
wait_log '^D/Settings: create night=false'
wait_log '^D/Settings: changed content://settings/secure/ui_night_mode$'
kill $pid
trap - EXIT
wait $pid 2> /dev/null || true

grep -q '^I/Launcher: Relaunching com.example.settings/.MainActivity for config changes 0x80000200$' \
    "$log" || fail "no relaunch for uiMode + assets" "$log"
light=$(grep '^D/Settings: create night=false' "$log")
case $light in
    *"accent1_500=$light_accent "*"bg=#ffe"*|*"accent1_500=$light_accent "*"bg=#fff"*) ;;
    *) fail "after the change: '$light', want accent1_500=$light_accent and a light bg" "$log" ;;
esac
if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$root"/*.log; then
    fail "framework gaps or uncaught exceptions" "$log"
fi
echo "ok: settings (night, fontScale, Material You accent, TIME_12_24, writes; live relaunch to light + new palette, observer)"
