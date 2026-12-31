#!/bin/sh
# Opt-in smoke test of droiduin-hub inside a headless cage (tools/wl-inject),
# 1100x700, in a prefix under target/ with host settings off (DROIDUIN_HOST=none).
#
# Run 1: at start, forgets the permissions of a package no longer installed (an older
# uninstall left them); opens a listed package's page and uninstalls it through the confirm
# dialog with its data kept (the CLI rewrites packages.list, forgets its permissions all the
# same, and the hub reloads the list), clicks a control right after a page
# switch (a click that arrives before the next frame must hit the new page),
# turns off "follow host" for the accent color and switches night mode, checking
# the log, the window background (neutral white, then the accent's tint of the dark one)
# and settings.toml, turns Full logs for all apps on and
# off again on the Advanced page, turns the default background activity off and Background
# caching on there, then visits every page (Networking last: its sections then show under it in the sidebar, moving the items
# below).
# Run 2: `droiduin-hub --install` installs tests/apks/hello once its install prompt's
# Install is clicked (the path the file chooser takes once a file is picked; the portal
# chooser itself can't run here).
# Run 2b (after run 2): a copy of hello with Google PairIP's library shows the protection
# notice on its install prompt, and hello's page with a protection record shows it too.
# Screenshots: protected-prompt.png, protected-page.png.
# Run 3: `--install` without a file (the menu) opens the hub, and a second hub
# started with an APK hands it to the running one (single instance) and exits; the
# running one asks, and installs it.
# Run 4: `--page app:com.example.hello` opens hello's page; its "Install other
# apps" switch on, the Samsung Galaxy S24 as its device identity, Don't allow
# for its notifications, Remove for a folder it keeps from the file chooser and 1 GB
# as its memory limit and its own Full logs on (Advanced), then on the Privacy page "Ask each time" for new
# requests and Tokyo as the custom location reach permissions.toml.
# Run 7 (after run 4): on the Windows page, "Remember each app's last size" off,
# Tablet as the default size, the desktop's title bar and the touchpad swipe as Back off;
# under Ratios, 9:16 hidden from the title bar and a custom "Cinema" 21:9 added; Locked ratio
# as the default size mode, then Cinema from its menu; then the ratios' "Restore defaults"
# (confirmed), which leaves the default mode at 21:9 by value. On hello's page, Locked
# ratio, then 16:9: permissions.toml has them, and hello then opens (in cage, which holds it
# at 1100x700) as the runtime reads them: 960x540 dp (the Tablet's long side at 16:9),
# letterboxed to 1100x619.
# Run 8 (after run 7): with hello's own mode and remembered size and a second app's
# remembered size, the Windows page's "Reset all…" (confirmed) clears both apps' window
# settings and leaves the defaults and the apps' other settings.
# Run 6 (after run 2): hello's page offers the languages in its data/app/<pkg>/locales
# (written here: hello has no translations) under Language; Deutsch reaches
# permissions.toml as the app's locales, and the row then says so.
# Run 9 (after run 8): the Speech page, with the helper's test engine offered, no
# speech-dispatcher (a socket path nobody listens on, never the desktop's), the null audio
# sink, and Natural voices downloaded from a stand-in release (three small files with pinned
# SHA-256, DROIDUIN_KOKORO_RELEASE) served by a local HTTP server (python3; the run skips
# without it). Without Natural voices, Speech offers them instead of listing them; "Get
# Natural voices" opens Components at their entry, whose Download installs and verifies them
# and, with no default engine chosen, makes them the default; back on Speech they are listed.
# Then the test voices are made the default, a rate and their voice chosen, Listen (the
# preview plays through the hub to its end), "Manage in Components", Check files, and Remove,
# after which Speech offers them again. Then `--page components:natural` (an app's
# ACTION_INSTALL_TTS_DATA) with an older version (0.9) installed: Update replaces it and
# removes 0.9. settings.toml and the component directory show each. Screenshots:
# speech*.png and components-*.png.
# Run 10 (needs python3 too): `--page components:microg` with a stand-in release
# (DROIDUIN_MICROG_RELEASE: tests/apks/gms's test-signed com.google.android.gms, its key
# pinned with DROIDUIN_MICROG_CERT_PIN) served locally. Download shows the notice first;
# "I understand, download" installs the package with installer droiduin-component (the
# hub's log); Check files finds it intact. Then `--page app:com.google.android.gms`: its
# page offers "Manage in Components" instead of Uninstall, which opens the entry, where
# Remove uninstalls it and forgets the version. While it is installed the sidebar has the
# Google Play services page: "Accounts and settings" on the entry opens it, with the Google
# device check read as off (`droiduin microg device-check`); its switch asks droiduin to
# turn it on, which fails here (the stand-in has no setup service) and is shown as failed
# and off. `--page play-services` opens the page, and Components at microG's entry once
# microG is removed.
# Screenshots: microg*.png, play-services*.png.
# Run 11 (last): an app's calendar stores; see it below.
# Run 5: links, in a prefix of its own: two apps whose desktop entries claim
# examplescheme:, the first the default in mimeapps.list. Make default on the
# second's page writes it to $XDG_CONFIG_HOME/mimeapps.list, and the Links page
# then shows it as the default.
#
# XDG_CONFIG_HOME and XDG_CONFIG_DIRS are under target/ too: the user's
# mimeapps.list is never read or written.
#
# When python3-gi and at-spi2-registryd are available, both runs use a private
# D-Bus session with accessibility on (tests/hub/a11y-bus.py), so the debug build
# checks every frame's accessibility tree for duplicate node ids.
# Skips when cage is missing. Not part of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }

registryd=$(ls /usr/lib/at-spi2-registryd /usr/libexec/at-spi2-registryd 2> /dev/null | head -1) || true
if [ -z "${HUB_SMOKE_SESSION:-}" ] && [ -n "$registryd" ] && command -v dbus-run-session > /dev/null &&
    python3 -c 'from gi.repository import Gio' 2> /dev/null; then
    HUB_SMOKE_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p system -p speech -p wl-inject
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/hello/build.sh > /dev/null
sh tests/apks/gms/build.sh > /dev/null 2>&1

root=$PWD/target/hub-tests/smoke
rm -rf "$root" && mkdir -p "$root/prefix/data/system" "$root/prefix/system"
printf 'org.example.one\t1\t1.0\tOne\t/nonexistent.apk\t1\norg.example.two\t2\t2.0\tTwo\t/nonexistent.apk\t1\n' \
    > "$root/prefix/data/system/packages.list"
mkdir -p "$root/prefix/data/app/org.example.one"
# Answers of both listed packages, and of one uninstalled before uninstalls forgot them
# (One declares nothing, which keeps its page's layout).
for pkg in org.example.one org.example.two org.example.gone; do
    printf '\n[app."%s"]\nlocation = "allow"\n' "$pkg"
    [ $pkg = org.example.one ] || printf 'declared = "location"\n'
done > "$root/prefix/data/system/permissions.toml"
ln -s "$PWD/target/framework" "$root/prefix/system/framework"

# wl-inject drops the inherited session bus; the hub gets the private one only.
mkdir -p "$root/config" "$root/config-dirs"
hub_env="DROIDUIN_HOST=none DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg \
    XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs"
pids=
# Also the speech helper the hub starts for the Speech page (detached; found by its prefix).
trap 'kill $pids 2> /dev/null || true
    for p in $(pgrep -f "droiduin-speech --listen-fd [0-9]* --prefix $root/" || true); do
        kill "$p" 2> /dev/null || true
    done' EXIT
# wait_for FILE PATTERN: waits up to 10 s for a line matching PATTERN in FILE.
wait_for() {
    i=0
    until grep -q "$2" "$1" 2> /dev/null; do
        i=$((i + 1))
        [ $i -lt 200 ] || { echo "FAIL: no '$2' in $1" >&2; exit 1; }
        sleep 0.05
    done
}
if [ -n "${HUB_SMOKE_SESSION:-}" ]; then
    mkdir -p "$root/a11y"
    dbus-daemon --config-file=tests/hub/bus.conf --nofork --print-address=3 3> "$root/a11y/address" &
    pids="$pids $!"
    wait_for "$root/a11y/address" unix:
    a11y_bus=$(head -1 "$root/a11y/address")
    env -u WAYLAND_DISPLAY -u DISPLAY AT_SPI_BUS_ADDRESS="$a11y_bus" "$registryd" > "$root/a11y/registryd.log" 2>&1 &
    pids="$pids $!"
    env -u WAYLAND_DISPLAY -u DISPLAY python3 -I tests/hub/a11y-bus.py "$a11y_bus" > "$root/a11y/bus.log" 2>&1 &
    pids="$pids $!"
    wait_for "$root/a11y/bus.log" ready
    hub_env="$hub_env DBUS_SESSION_BUS_ADDRESS=$DBUS_SESSION_BUS_ADDRESS AT_SPI_BUS_ADDRESS=$a11y_bus"
    echo "accessibility on (private D-Bus session)"
fi

# run_hub NAME [HUB ARGS...]: runs the steps in $root/NAME.steps, logging to $root/NAME.log.
run_hub() {
    name=$1
    shift
    # shellcheck disable=SC2086 # hub_env is a list of assignments
    target/debug/wl-inject --size 1100x700 --log "$root/$name.log" --script "$root/$name.steps" -- \
        env $hub_env target/debug/droiduin-hub "$@" || {
        echo "FAIL: wl-inject failed ($name); hub log:" >&2
        grep -A20 '^hub:\|panicked' "$root/$name.log" >&2 || true
        exit 1
    }
}

# Coordinates: the sidebar items sit 36 px apart from Apps at y=74 (Monitor 110, Privacy
# 146, Passwords & passkeys 182, Networking 218, Links 254, Appearance 290, Speech 362, Advanced
# 398, About 506). Page content is a
# column 696 px wide from x=329, controls at its right edge (x≈1008). The first
# app row is centered at y=240; One (an add-on: no desktop entry in this prefix)
# has its Uninstall… at (963,623) on its page scrolled to its end; the dialog's "Keep app data" is
# at (351,151), its Uninstall at (718,192). The wait lets the closed dialog
# finish fading out (it still takes clicks inside its box meanwhile); the
# Appearance click then follows the page switch with no wait on purpose. On
# Appearance, the theme's Light and Dark are at (934,158) and (982,158), the
# accent's "Match desktop" switch at (883,243). On Advanced, scrolled by 7, the
# Full logs switch is at (989,670), the Default background activity switch at (989,140), the
# Background caching switch at (989,247); scrolled to
# its end, the ARM translation switch (on by default, so the click turns it off) is at
# (989,480) and its component's "Install…", which opens Components at the ARM translation
# entry (listed whether the switch is on or not), is at (972,623). There the
# sidebar lists the page's entries, and About is at y=634.
cat > "$root/ui.steps" << EOF
wait-log "^hub: first frame" 20000
wait 300
click 600 240
wait-log "^hub: app page org.example.one"
wait 500
scroll 700 500 0 40
wait 500
click 963 623
wait 500
click 351 151
click 718 192
wait-log "^hub: packages.list reloaded [(]1 apps[)]" 20000
wait 500
click 82 290
click 934 158
wait-log "^hub: settings saved: .*night_mode: Light"
wait 500
expect-pixel 700 600 #ffffff 8
screenshot $root/appearance.png
click 883 243
wait-log "^hub: settings saved: .*accent: Some[(]4359668[)]"
click 982 158
wait-log "^hub: settings saved: .*night_mode: Dark"
wait 500
expect-pixel 700 600 #060a13 4
click 75 398
wait-log "^hub: page Advanced"
scroll 700 500 0 7
wait 500
click 989 670
wait-log "^hub: full logs for all apps until Some"
wait 700
screenshot $root/advanced-page.png
click 989 670
wait-log "^hub: full logs for all apps until None"
click 989 140
wait-log "^hub: default background activity = false"
click 989 247
wait-log "^hub: background caching = true"
scroll 700 500 0 40
wait 500
screenshot $root/advanced-arm-translation.png
click 989 480
wait-log "^hub: ARM translation = false"
wait 500
click 972 623
wait-log "^hub: components: showing arm"
wait-log "^hub: page Components"
wait 500
click 62 634
wait-log "^hub: page About"
screenshot $root/about.png
click 62 218
wait-log "^hub: page Networking"
wait 500
screenshot $root/networking.png
EOF
run_hub ui
settings=$root/prefix/data/system/settings.toml
for line in 'night_mode = "dark"' 'accent = "#4285F4"' 'background_caching = "on"' \
    'arm_translation = "off"'; do
    grep -qF "$line" "$settings" || { echo "FAIL: settings.toml lacks $line" >&2; exit 1; }
done
grep -qx 'background = "restricted"' "$root/prefix/data/system/permissions.toml" ||
    { echo "FAIL: permissions.toml lacks the background activity default" >&2; exit 1; }
! grep -q full_logs_until "$settings" || { echo "FAIL: full logs still on" >&2; exit 1; }
[ -d "$root/prefix/data/app/org.example.one" ] && { echo "FAIL: app dir not removed" >&2; exit 1; }
grep -q '^hub: forgot the permissions of org.example.gone' "$root/ui.log" ||
    { echo "FAIL: the hub kept an uninstalled package's permissions" >&2; exit 1; }
perms=$root/prefix/data/system/permissions.toml
grep -q 'org\.example\.\(one\|gone\)' "$perms" && {
    echo "FAIL: permissions of uninstalled packages left:" >&2
    cat "$perms" >&2
    exit 1
}
grep -q 'org\.example\.two' "$perms" || { echo "FAIL: an installed package's permissions dropped" >&2; exit 1; }

# The install prompt's Install is at (995,57).
cat > "$root/install.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt: com.example.hello " 30000
wait 300
click 995 57
wait-log "^hub: droiduin install: " 180000
wait-log "^hub: packages.list reloaded [(]2 apps[)]" 20000
wait 300
screenshot $root/installed.png
EOF
run_hub install --install tests/apks/hello/build/hello.apk
grep -q '^hub: droiduin install: done' "$root/install.log" || {
    echo "FAIL: install failed:" >&2
    grep '^hub:' "$root/install.log" >&2
    exit 1
}
# The prompt said what its native code runs as (none: hello is all Java).
grep -q '^hub: install prompt: com\.example\.hello .*, native code Some(Runs(None))' "$root/install.log" || {
    echo "FAIL: the install prompt didn't read hello's native code" >&2
    exit 1
}
grep -q '^com\.example\.hello	' "$root/prefix/data/system/packages.list" || {
    echo "FAIL: hello not in packages.list" >&2
    exit 1
}
# Run 2b: protection notice. A copy of hello with a marker library (an empty
# lib/x86_64/libpairipcore.so) gets the notice on its install prompt (not installed: the
# run ends at the prompt); hello's page shows it from a protection record, removed after
# (its notice would move the page's controls for the runs below). hello's own install
# recorded none.
[ ! -e "$root/prefix/data/app/com.example.hello/protection" ] || {
    echo "FAIL: hello's install recorded a protection library" >&2
    exit 1
}
fixture=$root/protected
mkdir -p "$fixture/lib/x86_64"
: > "$fixture/lib/x86_64/libpairipcore.so"
cp tests/apks/hello/build/hello.apk "$fixture/protected.apk"
(cd "$fixture" && zip -q protected.apk lib/x86_64/libpairipcore.so)
cat > "$root/protected.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: install prompt: com.example.hello .*, protection: Google PairIP$" 30000
wait 500
screenshot $root/protected-prompt.png
EOF
run_hub protected --install "$fixture/protected.apk"
echo "Google PairIP" > "$root/prefix/data/app/com.example.hello/protection"
cat > "$root/protected-page.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: com.example.hello protection: Google PairIP$"
wait 500
screenshot $root/protected-page.png
EOF
run_hub protected-page --page app:com.example.hello
rm "$root/prefix/data/app/com.example.hello/protection"
# Run 6: language. On hello's page scrolled 5 notches, the App language menu
# button is at (940,569); its menu lists System default, Deutsch, Français and 日本語
# downward, Deutsch at (924,629).
printf 'de\nfr\nja\n' > "$root/prefix/data/app/com.example.hello/locales"
cat > "$root/language.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page com.example.hello"
wait 500
scroll 600 400 0 5
wait 500
click 940 569
wait 500
screenshot $root/language-menu.png
click 924 629
wait-log "^hub: com.example.hello locales = de"
wait 300
screenshot $root/language.png
EOF
run_hub language --page app:com.example.hello
grep -qx 'locales = "de"' "$root/prefix/data/system/permissions.toml" || {
    echo "FAIL: permissions.toml lacks the app's language" >&2
    cat "$root/prefix/data/system/permissions.toml" >&2
    exit 1
}
# Run 4: permissions. On hello's page, the "Install other apps" switch is at
# (990,454), the Device identity menu button at (916,669), whose menu opens
# upward to fit, with Samsung Galaxy S24 at (920,646); its only permission (Notifications) has Don't allow at (961,259);
# answering it drops the "Not asked yet" note, so the kept folder's Remove is
# clicked scrolled to the page's end, at (971,210). Scrolled to the end again, the collapsed
# Advanced section's chevron is at (1012,632); opened and scrolled to the end, its Memory
# limit menu is at (935,515), 1 GB at (903,576) (the menu opens downward), and its Full
# logs switch at (989,611). On Privacy, "Ask each time"
# is at (416,239), Tokyo at (878,413).
perms=$root/prefix/data/system/permissions.toml
mkdir -p "$root/Kept"
printf '\n[app."com.example.hello"]\n"%s" = "tree write 1"\n' "$root/Kept" >> "$perms"
cat > "$root/permissions.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page com.example.hello"
wait 500
click 990 454
wait-log "^hub: com.example.hello install packages = true"
click 916 669
wait 500
click 920 646
wait-log "^hub: com.example.hello device = galaxy_s24"
click 961 259
wait-log "^hub: com.example.hello notifications = deny"
scroll 600 400 0 30
wait 500
click 971 210
wait-log "^hub: com.example.hello: removed .*/Kept"
wait 300
click 1012 632
wait 300
scroll 600 400 0 30
wait 500
click 935 515
wait 500
screenshot $root/advanced.png
click 903 576
wait-log "^hub: com.example.hello memory limit = 1024 MB"
wait 500
click 989 611
wait-log "^hub: com.example.hello full logs until Some"
wait 300
screenshot $root/full-logs.png
click 82 146
wait-log "^hub: page Privacy"
wait 300
click 416 239
wait-log "^hub: new requests ask"
click 878 413
wait-log "^hub: custom location .*Tokyo"
wait 300
screenshot $root/privacy.png
EOF
run_hub permissions --page app:com.example.hello
! grep -q Kept "$perms" || { echo "FAIL: the removed folder is still kept" >&2; exit 1; }
for line in 'new_requests = "ask"' 'stand_in_place = "Tokyo"' 'stand_in_location = "35.6812,139.7671"' \
    'notifications = "deny"' 'install_packages = "true"' 'device = "galaxy_s24"' 'max_heap = "1024"' \
    'full_logs_until = "'; do
    grep -qF "$line" "$perms" || { echo "FAIL: permissions.toml lacks $line" >&2; cat "$perms" >&2; exit 1; }
done
# Run 7: window sizes. On Windows, the Remember switch is at (990,508), the default size's
# menu at (926,281) with Tablet at (896,370), "The desktop's" title bar at (951,615).
# Scrolled to the end: the touchpad swipe's switch at (990,622), 9:16's title bar switch at
# (818,48), "Add ratio" at (394,244) opening the name, width and height fields at
# (440,248), (585,248) and (686,248). Back at the top, the default size mode's Locked ratio
# is at (958,400), and once chosen its ratio menu at (377,528), Cinema at (350,673). At the
# end again (five ratios), "Restore defaults…" is at (940,244) and the dialog's Restore
# defaults at (692,212). hello is the only app in the list, at y=240. Its page scrolled
# 12 notches shows the Window section's Locked ratio at (958,454), and once it is chosen, the
# ratio menu under it at (377,467), 16:9 at (350,584).
cat > "$root/windows.steps" << EOF
wait-log "^hub: first frame" 20000
wait 500
click 990 508
wait-log "^hub: remember window sizes = false"
click 926 281
wait 300
click 896 370
wait-log "^hub: default window size = 720x960$"
click 951 615
wait-log "^hub: title bar = desktop"
wait 300
scroll 600 400 0 30
wait 500
click 990 622
wait-log "^hub: back Touchpad swipe right = false"
click 818 48
wait-log "^hub: window ratios = -9:16 9:21 3:4 16:9$"
click 394 244
wait 300
type Cinema
click 585 248
type 21
click 686 248
type 9
key Return
wait-log "^hub: window ratios = -9:16 9:21 3:4 16:9 21:9$"
wait 300
scroll 600 400 0 -30
wait 500
click 958 400
wait-log "^hub: default window mode = ratio:9:16$"
wait 300
click 377 528
wait 300
click 350 673
wait-log "^hub: default window mode = ratio:21:9$"
wait 300
screenshot $root/windows.png
scroll 600 400 0 30
wait 500
screenshot $root/windows-ratios.png
click 940 244
wait 600
click 692 212
wait-log "^hub: window ratios = 9:16 9:21 3:4 16:9$"
click 75 74
wait-log "^hub: page Apps"
wait 300
click 600 240
wait-log "^hub: app page com.example.hello"
wait 500
scroll 600 400 0 12
wait 500
click 958 454
wait-log "^hub: com.example.hello window = ratio:9:16"
wait 500
screenshot $root/app-window-ratio.png
click 377 467
wait 300
click 350 584
wait-log "^hub: com.example.hello window = ratio:16:9"
wait 300
screenshot $root/app-window.png
EOF
run_hub windows --page windows
for line in 'window_size = "720x960"' 'window_remember = "false"' 'window = "ratio:16:9"' \
    'window_mode = "ratio:21:9"' 'title_bar = "desktop"' 'back_swipe = "false"'; do
    grep -qF "$line" "$perms" || { echo "FAIL: permissions.toml lacks $line" >&2; cat "$perms" >&2; exit 1; }
done
# The restored ratios are the defaults again, which the file leaves out.
! grep -q '^\[window_ratios\]' "$perms" || { echo "FAIL: ratios not restored" >&2; cat "$perms" >&2; exit 1; }
# hello as the runtime opens it with those settings, in a cage that holds it at 1100x700.
echo 'wait-log "^I/Window: First frame on screen" 30000' > "$root/hello-window.steps"
target/debug/wl-inject --size 1100x700 --log "$root/hello-window.log" --script "$root/hello-window.steps" -- \
    env DROIDUIN_HOST=none DROIDUIN_ROOT="$root/prefix" XDG_DATA_HOME="$root/xdg" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    tests/apks/hello/build/hello.apk || {
    echo "FAIL: hello with its window settings:" >&2
    grep -v '\[INFO\]' "$root/hello-window.log" >&2 || true
    exit 1
}
for line in 'I/droiduin: window 0: toplevel .* size=960x540 ' \
    'I/droiduin: window 0: size mode ratio:16:9, lock Ratio' \
    'I/droiduin: window 0: letterbox 1100x619 at 0,0 in 1100x700 logical'; do
    grep -q "^$line" "$root/hello-window.log" || {
        echo "FAIL: hello's window: no line matches $line:" >&2
        grep '^I/droiduin: window' "$root/hello-window.log" >&2
        exit 1
    }
done
# Run 8: reset all apps' window settings. Scrolled 3 notches, the "Apps' own settings" row's
# "Reset all…" is at (964,524), the dialog's Reset at (727,258).
echo "500 700 0" > "$root/prefix/data/data/com.example.hello/.droiduin_window"
mkdir -p "$root/prefix/data/data/org.example.two"
echo "600 400 1" > "$root/prefix/data/data/org.example.two/.droiduin_window"
cat > "$root/reset-windows.steps" << EOF
wait-log "^hub: first frame" 20000
wait 500
scroll 600 400 0 3
wait 500
click 964 524
wait 600
screenshot $root/reset-windows.png
click 727 258
wait-log "^hub: reset app windows: Ok"
EOF
run_hub reset-windows --page windows
! grep -q '^window = ' "$perms" || { echo "FAIL: an app's own window mode is left" >&2; cat "$perms" >&2; exit 1; }
for line in 'window_size = "720x960"' 'window_mode = "ratio:21:9"' 'install_packages = "true"'; do
    grep -qF "$line" "$perms" || { echo "FAIL: the reset dropped $line" >&2; cat "$perms" >&2; exit 1; }
done
for pkg in com.example.hello org.example.two; do
    [ ! -e "$root/prefix/data/data/$pkg/.droiduin_window" ] ||
        { echo "FAIL: $pkg still remembers its window size" >&2; exit 1; }
done
# Run 9: speech and Natural voices. On Speech, the test voices' "Make default" is at
# (956,381) once Natural voices are listed (before, the "Get Natural voices" offer's button
# covers (856..1003,383), in the accent's dark primary #adc6ff: the run 1 settings), the rate slider's track from x=752 to 952 at y=601 (802: 1.2), the
# voice menu at (955,540) with fake-tone at (930,601), Natural voices' "Manage in Components"
# at (800,320) (beside their "Make default"); scrolled to the end, Listen is at (970,623). On Components opened at Natural
# voices (scrolled to their entry's top), Download is at (408,278), Update (below the update
# notice) at (408,335); once installed, Check files is at (377,278), Remove at (471,278).
if command -v python3 > /dev/null; then
    release=$root/release
    mkdir -p "$release/files/voices"
    printf 'fake model' > "$release/files/model.onnx"
    printf 'HELLO  HH AH0 L OW1\n' > "$release/files/cmudict.dict"
    printf 'pack' > "$release/files/voices/af_heart.bin"
    python3 -I -u -m http.server 0 --bind 127.0.0.1 --directory "$release/files" > "$release/http.log" 2>&1 &
    pids="$pids $!"
    wait_for "$release/http.log" ' port [0-9]'
    port=$(sed -n 's/.* port \([0-9]*\) .*/\1/p' "$release/http.log" | head -1)
    for f in model.onnx cmudict.dict voices/af_heart.bin; do
        echo "$f $(stat -c %s "$release/files/$f") $(sha256sum "$release/files/$f" | cut -d' ' -f1) http://127.0.0.1:$port/$f"
    done > "$release/release"
    kokoro=$root/prefix/components/speech/kokoro
    cat > "$root/speech.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: speech: engines .fake. default fake" 20000
wait 300
expect-pixel 856 383 #adc6ff 8
screenshot $root/speech.png
click 930 383
wait-log "^hub: components: showing natural"
wait-log "^hub: page Components"
wait 600
screenshot $root/components-natural.png
click 408 278
wait-log "^hub: components: Natural voices installed" 20000
wait-log "^hub: components: Natural voices are now the default"
wait 500
screenshot $root/components-installed.png
click 67 362
wait-log "^hub: speech: engines .kokoro fake. default kokoro" 20000
wait 500
screenshot $root/speech-installed.png
click 956 381
wait-log "^hub: speech: default engine = fake"
click 802 601
wait-log "^hub: speech: rate = 1.2$"
click 955 540
wait 500
click 930 601
wait-log "^hub: speech: voice for fake = fake-tone"
wait 300
screenshot $root/speech-voice.png
scroll 700 400 0 30
wait 400
click 970 623
wait-log "^hub: speech: preview done [(]28000 frames[)]" 20000
scroll 700 400 0 -30
wait 400
click 800 320
wait-log "^hub: speech: get Natural voices"
wait 600
click 377 278
wait-log "^hub: components: All files are intact" 20000
click 471 278
wait-log "^hub: components: Natural voices removed"
wait 500
screenshot $root/components-removed.png
click 67 362
wait 1000
expect-pixel 856 383 #adc6ff 8
screenshot $root/speech-removed.png
EOF
    saved_env=$hub_env
    hub_env="$hub_env DROIDUIN_AUDIO=null DROIDUIN_SPEECH_FAKE_ENGINE=1 \
        DROIDUIN_SPEECHD_SOCKET=$root/no-speechd.sock DROIDUIN_KOKORO_RELEASE=$release/release"
    run_hub speech --page speech
    for line in 'tts_engine = "fake"' 'tts_rate = "1.2"' 'tts_voice_fake = "fake-tone"'; do
        grep -qF "$line" "$settings" || { echo "FAIL: settings.toml lacks $line" >&2; cat "$settings" >&2; exit 1; }
    done
    [ ! -e "$kokoro/current" ] && [ -z "$(find "$kokoro" -mindepth 1 -maxdepth 1 -type d)" ] ||
        { echo "FAIL: Natural voices not removed:" >&2; ls -la "$kokoro" >&2; exit 1; }
    grep -q '^hub: speech: preview .*rate: 1.2' "$root/speech.log" ||
        { echo "FAIL: the preview did not use the stored rate" >&2; exit 1; }
    # Listed without Natural voices before the install and again after the removal.
    [ "$(grep -c '^hub: speech: engines \[fake\] default fake$' "$root/speech.log")" = 2 ] ||
        { echo "FAIL: Speech did not list the engines again after the removal" >&2; exit 1; }
    # An app's ACTION_INSTALL_TTS_DATA (`--page components:natural`) with an older version
    # installed (0.9, damaged: no files): Update installs the new one and removes 0.9 (the
    # page has no rollback); the default engine the user chose stays.
    mkdir -p "$kokoro/0.9"
    echo 0.9 > "$kokoro/current"
    cat > "$root/components-update.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: components: showing natural"
wait 600
screenshot $root/components-update.png
click 408 335
wait-log "^hub: components: removed Natural voices 0.9$" 20000
wait-log "^hub: components: Natural voices installed" 20000
wait 500
screenshot $root/components-updated.png
EOF
    run_hub components-update --page components:natural
    hub_env=$saved_env
    [ "$(cat "$kokoro/current")" != 0.9 ] && [ ! -e "$kokoro/0.9" ] ||
        { echo "FAIL: 0.9 not replaced:" >&2; ls -la "$kokoro" >&2; exit 1; }
    if grep -q 'Natural voices are now the default' "$root/components-update.log"; then
        echo "FAIL: the update replaced the chosen default engine" >&2
        exit 1
    fi
    grep -qF 'tts_engine = "fake"' "$settings" || { echo "FAIL: the default engine changed" >&2; exit 1; }
else
    echo "skip: speech run (no python3 for the local release server)"
fi
# Run 10: microG. Opened at its entry (scrolled to its top), Download is at (410,255); the
# notice then pushes the card down, its "I understand, download" at (453,473); once
# installed, Check files is at (377,255), Remove at (471,255), Accounts and settings at
# (602,255); on the Google Play services page the device check's switch is at (990,441). On
# microG's app page scrolled to its end, "Manage in Components" (instead of Uninstall) is at
# (919,538).
if command -v python3 > /dev/null; then
    release=$root/microg-release
    mkdir -p "$release/files"
    cp tests/apks/gms/build/gms.apk "$release/files/"
    python3 -I -u -m http.server 0 --bind 127.0.0.1 --directory "$release/files" > "$release/http.log" 2>&1 &
    pids="$pids $!"
    wait_for "$release/http.log" ' port [0-9]'
    port=$(sed -n 's/.* port \([0-9]*\) .*/\1/p' "$release/http.log" | head -1)
    f=$release/files/gms.apk
    echo "com.google.android.gms $(stat -c %s "$f") $(sha256sum "$f" | cut -d' ' -f1) http://127.0.0.1:$port/gms.apk" \
        > "$release/release"
    cat > "$root/microg.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: components: showing microg"
wait 800
screenshot $root/microg.png
click 410 255
wait-log "^hub: components: microG notice shown"
wait 600
screenshot $root/microg-notice.png
click 453 473
wait-log "^hub: components: Google Play services .microG. installed" 120000
wait 600
screenshot $root/microg-installed.png
click 377 255
wait-log "^hub: components: All files are intact" 20000
wait 600
click 602 255
wait-log "^hub: components: microG's accounts and settings"
wait-log "^hub: page Google Play services"
wait-log "^hub: device check: off" 20000
wait 800
screenshot $root/play-services.png
click 990 441
wait-log "^hub: device check: turning on"
wait-log "^hub: device check: failed: " 90000
wait 600
screenshot $root/play-services-failed.png
EOF
    cat > "$root/play-services.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: page Google Play services"
wait-log "^hub: device check: off" 20000
EOF
    cat > "$root/play-services-gone.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: components: showing microg"
wait-log "^hub: page Components"
wait 600
screenshot $root/play-services-gone.png
EOF
    cat > "$root/microg-apps.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page com.google.android.gms"
wait 600
scroll 700 400 0 40
wait 600
screenshot $root/microg-app-page.png
click 919 538
wait-log "^hub: apps: manage microg in Components"
wait-log "^hub: components: showing microg"
wait 800
click 471 255
wait-log "^hub: components: Google Play services .microG. removed" 60000
wait 600
screenshot $root/microg-removed.png
EOF
    saved_env=$hub_env
    hub_env="$hub_env DROIDUIN_MICROG_RELEASE=$release/release \
        DROIDUIN_MICROG_CERT_PIN=$(cat tests/apks/gms/build/cert.sha256)"
    run_hub microg --page components:microg
    run_hub play-services --page play-services
    run_hub microg-apps --page app:com.google.android.gms
    run_hub play-services-gone --page play-services
    hub_env=$saved_env
    grep -q '^hub: components: droiduin install --installer droiduin-component .*/com\.google\.android\.gms\.apk$' \
        "$root/microg.log" || { echo "FAIL: microG not installed by the component" >&2; exit 1; }
    ! grep -q '^com\.google\.android\.gms	' "$root/prefix/data/system/packages.list" ||
        { echo "FAIL: microG still installed" >&2; exit 1; }
    microg=$root/prefix/components/microg
    [ ! -e "$microg/current" ] && [ -z "$(ls -A "$microg")" ] ||
        { echo "FAIL: microG's component not removed:" >&2; ls -la "$microg" >&2; exit 1; }
else
    echo "skip: microG run (no python3 for the local release server)"
fi
# Run 3: the menu entry's `--install %f` without a file opens the hub; a second
# droiduin-hub (opening an APK from the file manager) hands its APK to it and exits.
sh tests/apks/intents/build.sh > /dev/null
cat > "$root/again.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: started again: " 30000
wait-log "^hub: install prompt: com.example.intents " 30000
wait 300
click 995 57
wait-log "^hub: droiduin install: " 180000
wait-log "^hub: packages.list reloaded [(]3 apps[)]" 20000
EOF
run_hub again --install &
again=$!
pids="$pids $again"
wait_for "$root/again.log" '^hub: first frame'
# shellcheck disable=SC2086 # hub_env is a list of assignments
out=$(env -u WAYLAND_DISPLAY $hub_env target/debug/droiduin-hub \
    --install tests/apks/intents/build/intents.apk 2>&1) || {
    echo "FAIL: second hub: $out" >&2
    exit 1
}
echo "$out" | grep -q '^hub: already running: ok$' || {
    echo "FAIL: second hub did not hand over: $out" >&2
    exit 1
}
wait "$again"
grep -q '^com\.example\.intents	' "$root/prefix/data/system/packages.list" || {
    echo "FAIL: intents not installed through the running hub" >&2
    exit 1
}
# Run 11: the ARM translation component, from a stand-in archive (a version directory with
# the library Droiduin loads and SHA256SUMS, as bridge/package.sh makes; the run skips
# without zstd): `--page components:arm` opens Components at its entry, where "Install from
# file…" (601,230; DROIDUIN_ARM_COMPONENT_ARCHIVE names the file instead of a file dialog)
# checks and installs it, Check files (856,230) finds it intact and Remove (950,230)
# removes it. Then "Build ARM translation" (422,230) runs `droiduin component build
# arm64-bridge` with a stand-in for the real build (DROIDUIN_ARM_BUILD_STANDIN: it prints a
# line and leaves the archive where package.sh would), which installs it through the same
# checked path and leaves no work files. A stand-in that never ends is cancelled
# (993,269): its process is gone and nothing is installed. An archive with a
# changed file is refused and installs nothing. Then Download (768,278; with a download the
# card has a Download size row, which moves the buttons down) fetches a stand-in published
# archive (DROIDUIN_ARM_COMPONENT_DOWNLOAD: a file with its SHA-256, size and URL, served
# locally; needs python3 too): an archive whose SHA-256 differs is refused, names both hashes
# and leaves nothing; the right one installs, Check files (903,278) finds it intact and
# Remove (366,318) removes it.
if command -v zstd > /dev/null; then
    arm=$root/arm
    mkdir -p "$arm/9.9.0/lib"
    echo stand-in > "$arm/9.9.0/lib/libdroiduin_arm64_bridge.so"
    (cd "$arm/9.9.0" && sha256sum lib/libdroiduin_arm64_bridge.so > SHA256SUMS)
    tar -C "$arm" -cf - 9.9.0 | zstd -q -o "$arm/good.tar.zst"
    echo changed > "$arm/9.9.0/lib/libdroiduin_arm64_bridge.so"
    tar -C "$arm" -cf - 9.9.0 | zstd -q -o "$arm/bad.tar.zst"
    printf '#!/bin/sh\necho stand-in build output\nmkdir -p "$DROIDUIN_BRIDGE_DIR/component"\ncp %s "$DROIDUIN_BRIDGE_DIR/component/"\n' \
        "$arm/good.tar.zst" > "$arm/build.sh"
    printf '#!/bin/sh\necho $$ > %s\necho stand-in build running\nexec sleep 600\n' "$arm/hang.pid" > "$arm/hang.sh"
    cat > "$root/arm-bad.steps" << EOF
wait-log "^hub: components: showing arm" 20000
wait 1200
click 601 230
wait-log "^hub: components: Failed: lib/libdroiduin_arm64_bridge.so: SHA-256 "
EOF
    cat > "$root/arm.steps" << EOF
wait-log "^hub: components: showing arm" 20000
wait 1200
click 601 230
wait-log "^hub: components: ARM translation 9.9.0 installed"
wait 800
screenshot $root/components-arm.png
click 856 230
wait-log "^hub: components: All files are intact"
click 950 230
wait-log "^hub: components: ARM translation removed"
EOF
    cat > "$root/arm-build.steps" << EOF
wait-log "^hub: components: showing arm" 20000
wait 1200
click 422 230
wait-log "^hub: components: ARM translation 9.9.0 installed"
wait 800
click 950 230
wait-log "^hub: components: ARM translation removed"
EOF
    cat > "$root/arm-cancel.steps" << EOF
wait-log "^hub: components: showing arm" 20000
wait 1200
click 422 230
wait-log "^hub: components: building ARM translation"
wait 1500
screenshot $root/components-arm-build.png
click 993 269
wait-log "^hub: components: Build cancelled" 20000
EOF
    saved_env=$hub_env
    hub_env="$saved_env DROIDUIN_ARM_COMPONENT_ARCHIVE=$arm/bad.tar.zst"
    run_hub arm-bad --page components:arm
    [ -z "$(ls "$root/prefix/components/arm64-bridge" 2> /dev/null)" ] ||
        { echo "FAIL: a changed ARM translation archive left files" >&2; exit 1; }
    hub_env="$saved_env DROIDUIN_ARM_COMPONENT_ARCHIVE=$arm/good.tar.zst"
    run_hub arm --page components:arm
    hub_env="$saved_env DROIDUIN_ARM_BUILD_STANDIN=$arm/build.sh"
    run_hub arm-build --page components:arm
    [ ! -e "$root/prefix/components/arm64-bridge/current" ] &&
        [ ! -d "$root/prefix/components/arm64-bridge/9.9.0" ] ||
        { echo "FAIL: the ARM translation component was not removed" >&2; exit 1; }
    [ -z "$(ls "$root/prefix/cache/arm64-bridge-build")" ] ||
        { echo "FAIL: the build left its work files" >&2; exit 1; }
    hub_env="$saved_env DROIDUIN_ARM_BUILD_STANDIN=$arm/hang.sh"
    run_hub arm-cancel --page components:arm
    hub_env=$saved_env
    ! kill -0 "$(cat "$arm/hang.pid")" 2> /dev/null ||
        { echo "FAIL: a cancelled build kept running" >&2; exit 1; }
    [ ! -e "$root/prefix/components/arm64-bridge/current" ] ||
        { echo "FAIL: a cancelled build installed the component" >&2; exit 1; }
    if command -v python3 > /dev/null; then
        mkdir -p "$arm/files"
        cp "$arm/good.tar.zst" "$arm/files/good.tar.zst"
        cp "$arm/good.tar.zst" "$arm/files/changed.tar.zst"
        size=$(stat -c %s "$arm/good.tar.zst")
        # The same size, its last byte changed: only its SHA-256 differs.
        printf x | dd of="$arm/files/changed.tar.zst" bs=1 seek=$((size - 1)) conv=notrunc 2> /dev/null
        ! cmp -s "$arm/files/good.tar.zst" "$arm/files/changed.tar.zst" ||
            { echo "FAIL: the changed stand-in archive is unchanged" >&2; exit 1; }
        python3 -I -u -m http.server 0 --bind 127.0.0.1 --directory "$arm/files" > "$arm/http.log" 2>&1 &
        pids="$pids $!"
        wait_for "$arm/http.log" ' port [0-9]'
        port=$(sed -n 's/.* port \([0-9]*\) .*/\1/p' "$arm/http.log" | head -1)
        good=$(sha256sum "$arm/good.tar.zst" | cut -d' ' -f1)
        echo "$good $size http://127.0.0.1:$port/changed.tar.zst" > "$arm/download-bad"
        echo "$good $size http://127.0.0.1:$port/good.tar.zst" > "$arm/download"
        cat > "$root/arm-download-bad.steps" << EOF
wait-log "^hub: components: showing arm" 20000
wait 1200
click 768 278
wait-log "^hub: components: Failed: changed.tar.zst: SHA-256 [0-9a-f]*, expected $good$" 20000
wait 800
screenshot $root/components-arm-download-failed.png
EOF
        cat > "$root/arm-download.steps" << EOF
wait-log "^hub: components: showing arm" 20000
wait 1200
screenshot $root/components-arm-download.png
click 768 278
wait-log "^hub: components: ARM translation 9.9.0 installed" 20000
wait 800
click 903 278
wait-log "^hub: components: All files are intact"
click 366 318
wait-log "^hub: components: ARM translation removed"
EOF
        hub_env="$saved_env DROIDUIN_ARM_COMPONENT_DOWNLOAD=$arm/download-bad"
        run_hub arm-download-bad --page components:arm
        [ -z "$(ls -A "$root/prefix/components/arm64-bridge")" ] ||
            { echo "FAIL: a refused ARM translation download left files" >&2; exit 1; }
        hub_env="$saved_env DROIDUIN_ARM_COMPONENT_DOWNLOAD=$arm/download"
        run_hub arm-download --page components:arm
        hub_env=$saved_env
        grep -q "^hub: components: downloading ARM translation from http://127.0.0.1:$port/good.tar.zst$" \
            "$root/arm-download.log" || { echo "FAIL: the download didn't start" >&2; exit 1; }
        [ -z "$(ls -A "$root/prefix/components/arm64-bridge")" ] ||
            { echo "FAIL: the downloaded ARM translation was not removed" >&2; exit 1; }
    else
        echo "skip: ARM translation download (no python3 for the local release server)"
    fi
else
    echo "skip: ARM translation component run (no zstd)"
fi
# Run 5: links. On Link B's page scrolled to its end, examplescheme's Make
# default is at (955,221); on the Links page, the Default button of the first
# app's row covers (1003,270), the second's (1003,327).
links=$root/links
mkdir -p "$links/prefix/data/system" "$links/xdg/applications" "$links/config"
for p in A B; do
    id=droiduin-org.example.link$p.desktop
    printf 'org.example.link%s\t1\t1.0\tLink %s\t/nonexistent.apk\t1\n' "$p" "$p" \
        >> "$links/prefix/data/system/packages.list"
    printf '[Desktop Entry]\nType=Application\nName=Link %s\nExec=true --view %%u\nMimeType=x-scheme-handler/examplescheme;\n' \
        "$p" > "$links/xdg/applications/$id"
done
printf '[Added Associations]\ntext/plain=other.desktop;\n\n[Default Applications]\nx-scheme-handler/examplescheme=droiduin-org.example.linkA.desktop\n' \
    > "$links/config/mimeapps.list"
cat > "$root/links.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page org.example.linkB"
wait 500
scroll 600 400 0 30
wait 500
click 955 221
wait-log "^hub: links: examplescheme now opened by Some..droiduin-org.example.linkB.desktop"
click 82 254
wait-log "^hub: page Links"
wait 500
expect-pixel 1003 327 #0a0a0a 8
expect-pixel 1003 270 #ffffff 8
screenshot $root/links.png
EOF
hub_env="$hub_env DROIDUIN_ROOT=$links/prefix XDG_DATA_HOME=$links/xdg XDG_CONFIG_HOME=$links/config"
run_hub links --page app:org.example.linkB
want="[Added Associations]
text/plain=other.desktop;

[Default Applications]
x-scheme-handler/examplescheme=droiduin-org.example.linkB.desktop"
[ "$(cat "$links/config/mimeapps.list")" = "$want" ] || {
    echo "FAIL: mimeapps.list:" >&2
    cat "$links/config/mimeapps.list" >&2
    exit 1
}
# Run 11: an app's calendar stores, in a prefix of its own: org.example.cal, allowed its
# calendar privately, with a private store holding a calendar and two events (its
# droiduin-calendar/calendar.db, made here). Its page offers "Move this app's calendars to
# shared" (counted by `droiduin calendar`), whose Move… is at (973,434); the confirmation's
# Move at (728,189) runs `droiduin calendar move`, which fails here (the stand-in app has no
# APK to run; tests/framework/private-calendar.sh moves real ones) and leaves no moving mark.
cal=$root/calendar
mkdir -p "$cal/prefix/data/system" "$cal/prefix/data/app/org.example.cal" "$cal/prefix/system" \
    "$cal/prefix/data/data/org.example.cal/droiduin-calendar" "$cal/xdg"
printf 'org.example.cal\t1\t1.0\tCal\t/nonexistent.apk\t1\n' > "$cal/prefix/data/system/packages.list"
printf 'droiduin-components 5\nuses\tandroid.permission.READ_CALENDAR\n' \
    > "$cal/prefix/data/app/org.example.cal/components"
printf '[default]\nversion = "2"\n[app."org.example.cal"]\ndeclared = "calendar"\ncalendar = "private"\n' \
    > "$cal/prefix/data/system/permissions.toml"
python3 -I -c 'import sqlite3, sys
db = sqlite3.connect(sys.argv[1])
db.executescript("CREATE TABLE Calendars (_id INTEGER PRIMARY KEY);"
    "CREATE TABLE Events (_id INTEGER PRIMARY KEY, calendar_id INTEGER, deleted INTEGER);"
    "INSERT INTO Calendars VALUES (1); INSERT INTO Events VALUES (1, 1, 0), (2, 1, 0);")
db.commit()' "$cal/prefix/data/data/org.example.cal/droiduin-calendar/calendar.db"
ln -s "$PWD/target/framework" "$cal/prefix/system/framework"
cat > "$root/calendar.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: app page org.example.cal"
wait 2000
screenshot $root/calendar.png
click 973 434
wait 600
screenshot $root/calendar-move.png
click 728 189
wait-log "^hub: moving org.example.cal's calendars .to private: false."
wait-log "^hub: droiduin calendar: failed" 60000
EOF
hub_env="$hub_env DROIDUIN_ROOT=$cal/prefix XDG_DATA_HOME=$cal/xdg"
run_hub calendar --page app:org.example.cal
! grep -q moving_calendars "$cal/prefix/data/system/permissions.toml" ||
    { echo "FAIL: the moving mark stayed" >&2; exit 1; }
echo "ok: hub smoke"
