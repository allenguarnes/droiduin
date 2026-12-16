#!/bin/sh
# Settings end to end, with the host desktop mocked out (DROIDUIN_HOST=none): a temp prefix
# whose settings.toml sets night mode dark, accent #3366cc, font scale 1.3 and a 24-hour
# clock. The settings test APK (Theme.DeviceDefault.DayNight) logs what it sees:
#   1. headless snapshot: night uiMode, fontScale 1.3, system_accent1_500 equal to
#      settings::Palette's (from the settings dump example), Settings.System.TIME_12_24,
#      System writes allowed and Global writes denied; the snapshot's corner is dark. A
#      locale-only Resources.updateConfiguration (as YouTube sets its language) keeps night
#      mode and font scale, UiModeManager says MODE_NIGHT_YES, and the Activity setting its
#      own Resources to not-night (as YouTube does) leaves the application's night. The
#      desktop's input method (droiduin.ime) as apps see it: Settings.Secure's default and
#      enabled input method and subtype keys (read-only), InputMethodManager's lists, current
#      info and en_US keyboard subtype, queryIntentServices(android.view.InputMethod) with
#      BIND_INPUT_METHOD and android.view.im meta-data; binding it fails.
#   2. live: while the app runs, the script switches the store to light with accent
#      #cc3366; the Activity relaunches for uiMode + assets (0x80000200) with the light
#      background and the new palette, and the Secure.ui_night_mode observer fires.
#   3. per-app languages (LocaleManager): the app (values-de, values-fr, a localeConfig of
#      en/de/fr) reads its LocaleConfig, is refused another package's languages (unknown:
#      IllegalArgument; com.example.hello, installed here but not by it: Security), sets and
#      removes an override LocaleConfig, then sets German: the Activity relaunches for
#      locale + layout direction (0x2004) with de,en-US and the German string, and gets
#      ACTION_LOCALE_CHANGED. permissions.toml keeps it, the next launch starts in German,
#      and an edit of the file as the hub makes it switches the running app to French.
#      `run` recorded the supported languages for the hub (data/app/<pkg>/locales).
#   4. the app's own Theme (night_mode in permissions.toml) over a light store: it starts
#      dark, and taking it back while it runs relaunches the Activity light (uiMode alone,
#      0x200) and fires the Secure.ui_night_mode observer.
set -eu
cd "$(dirname "$0")/../.."
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/settings/build.sh > /dev/null
sh tests/build.sh -p droiduin
sh tests/build.sh -p settings --example dump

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
grep -q '^D/Settings: partial update night=true fontScale=1.3 manager=2 activity=false app=true$' "$log" \
    || fail "night mode lost: a locale-only Resources.updateConfiguration, or the Activity's own" "$log"
grep -q '^D/Settings: put system=true read=7$' "$log" || fail "System put" "$log"
grep -q '^D/Settings: put global denied$' "$log" || fail "Global put not denied" "$log"
grep -q 'droiduin_test = "7"' "$store" || fail "System put not in the store" "$log"
want='D/Settings: ime default=droiduin.ime/.HostInputMethod enabled=droiduin.ime/.HostInputMethod history=true write=denied
D/Settings: ime list=1 enabled=droiduin.ime/.HostInputMethod current=droiduin.ime/.HostInputMethod droiduin.ime droiduin.ime.HostInputMethod label=Desktop keyboard settings=null subtypes=1 enabledSubtypes=1 subtype=en_US/en-US/keyboard ascii=true setting=true
D/Settings: ime query=1 droiduin.ime/droiduin.ime.HostInputMethod permission=android.permission.BIND_INPUT_METHOD meta=true app=Desktop keyboard system=true bind=false'
got=$(grep '^D/Settings: ime' "$log")
[ "$got" = "$want" ] || fail "input method: got
$got
want
$want" "$log"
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
grep -q '^D/Settings: partial update night=false fontScale=1.3 manager=1 activity=false app=false$' "$log" \
    || fail "after the change, the API's night mode is not light" "$log"
light=$(grep '^D/Settings: create night=false' "$log")
case $light in
    *"accent1_500=$light_accent "*"bg=#ffe"*|*"accent1_500=$light_accent "*"bg=#fff"*) ;;
    *) fail "after the change: '$light', want accent1_500=$light_accent and a light bg" "$log" ;;
esac
# 3. Per-app languages.
export XDG_DATA_HOME="$PWD/$root/xdg-data" XDG_CONFIG_HOME="$PWD/$root/xdg-config"
sh tests/apks/hello/build.sh > /dev/null
log=$root/install.log
target/debug/droiduin install --framework target/framework tests/apks/hello/build/hello.apk \
    > "$log" 2>&1 || fail "installing hello" "$log"
perms=$root/prefix/data/system/permissions.toml
log=$root/locales.log
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    -J-Dsettings.locales=set "$apk" > "$log" 2>&1 &
pid=$!
trap 'kill $pid 2> /dev/null || true' EXIT
wait_log '^D/Settings: locale broadcast'
kill $pid
wait $pid 2> /dev/null || true
want='D/Settings: locale app= own= config=en-US default=en-US system=en-US hello=Hello supported=de/en/fr,0,en
D/Settings: locale missing=IllegalArgument other=Security override=de/fr,de/fr,de/en/fr removed=null
D/Settings: locale set app=de
I/Launcher: Relaunching com.example.settings/.MainActivity for config changes 0x2004
D/Settings: locale app=de own=de config=de,en-US default=de,en-US system=en-US hello=Hallo supported=de/en/fr,0,en
D/Settings: locale broadcast com.example.settings de'
got=$(grep '^D/Settings: locale\|^I/Launcher: Relaunching' "$log")
[ "$got" = "$want" ] || fail "per-app languages: got
$got
want
$want" "$log"
grep -q '^locales = "de"$' "$perms" || fail "the app's languages are not in $perms" "$log"
supported=$(tr '\n' ' ' < "$root/prefix/data/app/com.example.settings/locales")
[ "$supported" = "de en fr " ] || fail "supported languages for the hub: '$supported'" "$log"

log=$root/locales-restart.log
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    -J-Dsettings.locales=1 "$apk" > "$log" 2>&1 &
pid=$!
wait_log '^D/Settings: locale app=de own=de config=de,en-US .* hello=Hallo '
sed 's/^locales = "de"$/locales = "fr"/' "$perms" > "$perms.tmp"
mv "$perms.tmp" "$perms"
wait_log '^D/Settings: locale app=fr own=fr config=fr,en-US .* hello=Bonjour '
kill $pid
trap - EXIT
wait $pid 2> /dev/null || true
grep -q '^I/Launcher: Relaunching com.example.settings/.MainActivity for config changes 0x2004$' \
    "$log" || fail "no relaunch for the hub's language change" "$log"

# 4. The app's own Theme.
theme() { # night mode, or empty for the store's
    sed '/^night_mode = /d' "$perms" > "$perms.tmp"
    [ -z "$1" ] || sed -i 's/^\[app\."com\.example\.settings"\]$/&\nnight_mode = "'"$1"'"/' \
        "$perms.tmp"
    mv "$perms.tmp" "$perms"
}
theme dark
grep -q '^night_mode = "dark"$' "$perms" || fail "no table of the app in $perms" "$log"
log=$root/theme.log
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$apk"     > "$log" 2>&1 &
pid=$!
trap 'kill $pid 2> /dev/null || true' EXIT
wait_log '^D/Settings: create night=true .* ui_night_mode=2$'
wait_log '^I/Launcher: Resumed'
theme ''
wait_log '^D/Settings: create night=false .* ui_night_mode=1$'
wait_log '^D/Settings: changed content://settings/secure/ui_night_mode$'
kill $pid
trap - EXIT
wait $pid 2> /dev/null || true
grep -q '^I/Launcher: Relaunching com.example.settings/.MainActivity for config changes 0x200$'     "$log" || fail "no relaunch for the app's own theme" "$log"

if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$root"/*.log; then
    fail "framework gaps or uncaught exceptions" "$log"
fi
echo "ok: settings (night, fontScale, Material You accent, TIME_12_24, writes; live relaunch to light + new palette, observer; per-app languages and theme; input method)"
