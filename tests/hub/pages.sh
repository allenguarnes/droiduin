#!/bin/sh
# Opt-in test of droiduin-hub's pages inside a headless cage (tools/wl-inject), in a prefix
# under target/ with host settings off (DROIDUIN_HOST=none) and a private D-Bus session with
# no service activation (tests/hub/bus.conf). The prefix lists four packages (no APKs):
# two apps (desktop entries under its XDG_DATA_HOME), an add-on one of them installed, and
# microG's package as installed by its component; the apps' exit records date their last
# runs (Notes' says it crashed, for its badge in the list and the grid).
#
# Screenshots of every page, light and dark, at 1100x700 (Apps in its grid view too, the
# Monitor page with all apps and with only the running ones), and of two pages in a narrow
# window (720x600), go to target/hub-tests/pages/<theme>-<page>.png (PAGES_SHOTS=DIR puts
# them elsewhere, for before/after comparisons); with an accent color, accent-<theme>-<page>.png.
#
# The hub's own title bar where the compositor leaves decorations to it (cage, like GNOME):
# drawn in both themes (<theme>-title-bar.png) above the page, and its close button closes
# the hub.
#
# Then the Apps page's filter, order and view: each filter lists its packages, "Recently used"
# lists the apps by their last run (never-run packages last, by name), and the grid view and
# the order are kept in settings.toml.
#
# Back navigation: Esc and the mouse's back button leave an app's page for the list; an open
# menu takes the first Esc (closing), and the search field too (emptying).
#
# An app's page copies its name and its package name: their copy buttons, after Back in the
# keyboard focus order, put each on the clipboard.
#
# The Privacy page jumps to a section from the sidebar. The accent color colors the hub in
# both modes, its tint follows a new accent live, until "Use accent color" is turned off. A
# slider shows its value while dragged and writes the setting on release.
#
# Also checks the version: `droiduin-hub --version` says what `droiduin --version` does,
# the workspace version with the short commit after it in a git checkout.
#
# Skips when cage is missing. Not part of tests/gate.sh.
set -eu
self=$(realpath "$0")
cd "$(dirname "$self")/../.."
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
if [ -z "${HUB_PAGES_SESSION:-}" ]; then
    HUB_PAGES_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$self"
fi

sh tests/build.sh -p hub -p droiduin -p speech -p wl-inject

version=$(sed -n 's/^version = "\(.*\)"$/\1/p' Cargo.toml | head -1)
commit=$(git rev-parse --short HEAD 2> /dev/null) && version=$version-$commit
[ "$(target/debug/droiduin --version)" = "droiduin $version" ] ||
    { echo "FAIL: droiduin --version: $(target/debug/droiduin --version), want $version" >&2; exit 1; }
[ "$(target/debug/droiduin-hub --version)" = "droiduin-hub $version" ] ||
    { echo "FAIL: droiduin-hub --version: $(target/debug/droiduin-hub --version)" >&2; exit 1; }

root=$PWD/target/hub-tests/pages
shots=${PAGES_SHOTS:-$root}
rm -rf "$root/prefix" "$root/xdg" "$root/config" "$root/config-dirs" "$root"/*.log "$root"/*.steps
mkdir -p "$root/prefix/data/system" "$root/xdg/applications" "$root/config" "$root/config-dirs" "$shots"
now=$(date +%s)000
{
    printf 'org.example.notes\t3\t2.4.1\tNotes\t/nonexistent.apk\t%s\n' "$now"
    printf 'com.example.atlas\t7\t1.0\tAtlas Maps\t/nonexistent.apk\t%s\n' "$now"
    printf 'com.example.atlas.offline\t1\t1.0\tAtlas offline regions\t/nonexistent.apk\t%s\tcom.example.atlas\n' "$now"
    printf 'com.google.android.gms\t1\t0.3.6\tmicroG Services\t/nonexistent.apk\t%s\tdroiduin-component\n' "$now"
} > "$root/prefix/data/system/packages.list"
for p in org.example.notes com.example.atlas; do
    printf '[Desktop Entry]\nType=Application\nName=%s\nExec=true\n' "$p" \
        > "$root/xdg/applications/droiduin-$p.desktop"
    mkdir -p "$root/prefix/data/data/$p"
done
mkdir -p "$root/xdg/icons/hicolor/48x48/apps"
cp tests/compat/mihon/icon.png "$root/xdg/icons/hicolor/48x48/apps/droiduin-com.example.atlas.png"
# Atlas ran an hour ago, Notes a day ago.
echo 'status 0' > "$root/prefix/data/data/com.example.atlas/.droiduin_exit"
touch -d '1 hour ago' "$root/prefix/data/data/com.example.atlas/.droiduin_exit"
printf 'status 1\nreason java.lang.IllegalStateException: notes: crashing on start\n' \
    > "$root/prefix/data/data/org.example.notes/.droiduin_exit"
touch -d '1 day ago' "$root/prefix/data/data/org.example.notes/.droiduin_exit"
printf '\n[app."org.example.notes"]\nlocation = "allow"\ndeclared = "location camera"\n' \
    > "$root/prefix/data/system/permissions.toml"

hub_env="DROIDUIN_HOST=none DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg \
    XDG_CONFIG_HOME=$root/config XDG_CONFIG_DIRS=$root/config-dirs \
    DBUS_SESSION_BUS_ADDRESS=$DBUS_SESSION_BUS_ADDRESS DROIDUIN_AUDIO=null \
    DROIDUIN_SPEECH_FAKE_ENGINE=1 DROIDUIN_SPEECHD_SOCKET=$root/no-speechd.sock"
# The speech helper the Speech page starts (detached; found by its prefix).
trap 'for p in $(pgrep -f "droiduin-speech --listen-fd [0-9]* --prefix $root/" || true); do
        kill "$p" 2> /dev/null || true
    done' EXIT

# shot NAME SIZE PAGE: opens the hub at PAGE in a SIZE window and saves NAME.png.
shot() {
    cat > "$root/$1.steps" << EOF
wait-log "^hub: first frame" 20000
wait 800
screenshot $shots/$1.png
EOF
    # shellcheck disable=SC2086 # hub_env is a list of assignments
    target/debug/wl-inject --size "$2" --log "$root/$1.log" --script "$root/$1.steps" -- \
        env $hub_env target/debug/droiduin-hub --page "$3" || {
        echo "FAIL: wl-inject failed ($1); hub log:" >&2
        grep -A20 '^hub:\|panicked' "$root/$1.log" >&2 || true
        exit 1
    }
}

settings=$root/prefix/data/system/settings.toml
for theme in light dark; do
    printf '[droiduin]\nnight_mode = "%s"\n' "$theme" > "$settings"
    for page in apps app:org.example.notes app:com.example.atlas.offline monitor privacy networking links \
        appearance windows speech developer components about; do
        shot "$theme-$(echo "$page" | tr : -)" 1100x700 "$page"
    done
    printf '[droiduin]\nnight_mode = "%s"\nhub_apps_view = "grid"\nhub_monitor_rows = "running"\n' \
        "$theme" > "$settings"
    shot "$theme-apps-grid" 1100x700 apps
    shot "$theme-monitor-running" 1100x700 monitor
    # With an accent: Google blue's tint.
    printf '[droiduin]\nnight_mode = "%s"\naccent = "#4285F4"\nhub_apps_view = "grid"\n' \
        "$theme" > "$settings"
    for page in apps app:org.example.notes monitor appearance; do
        shot "accent-$theme-$(echo "$page" | tr : -)" 1100x700 "$page"
    done
done
printf '[droiduin]\nnight_mode = "light"\n' > "$settings"
shot narrow-apps 720x600 apps
shot narrow-privacy 720x600 privacy
# The hub's own title bar, where the compositor leaves decorations to it (cage does, as GNOME;
# wl-inject's DROIDUIN_CAPTION=off hides it elsewhere): its bottom border at y=33 (#e5e5e5
# light, #262626 dark) and the page below it (Apps' highlighted sidebar item at y=108, not
# 74); its close button at (1082,16) closes the window, and the hub exits.
for theme in light:e5e5e5 dark:262626; do
    printf '[droiduin]\nnight_mode = "%s"\n' "${theme%:*}" > "$settings"
    cat > "$root/title-bar.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: own title bar shown$"
wait 800
screenshot $shots/${theme%:*}-title-bar.png
expect-pixel 600 33 #${theme#*:} 8
expect-pixel 100 108 #${theme#*:} 8
click 1082 16
wait-exit 10000
EOF
    # shellcheck disable=SC2086 # hub_env is a list of assignments
    DROIDUIN_CAPTION= target/debug/wl-inject --size 1100x700 --log "$root/title-bar.log" \
        --script "$root/title-bar.steps" -- env $hub_env target/debug/droiduin-hub || {
        echo "FAIL: wl-inject failed (title bar, ${theme%:*}); hub log:" >&2
        grep -A20 '^hub:\|panicked' "$root/title-bar.log" >&2 || true
        exit 1
    }
done
# Coordinates: the filter's All, Apps, Add-ons and Components at (346,178), (388,178),
# (452,178), (540,178); the Sort by menu at (927,178), opening with Recently used at
# (901,267); the list and grid views at (989,178) and (1013,178).
cat > "$root/list.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: apps: listed com.example.atlas com.example.atlas.offline com.google.android.gms org.example.notes$"
wait 500
click 388 178
wait-log "^hub: apps: listed com.example.atlas org.example.notes$"
click 452 178
wait-log "^hub: apps: listed com.example.atlas.offline$"
click 540 178
wait-log "^hub: apps: listed com.google.android.gms$"
click 346 178
wait 300
click 927 178
wait 500
click 901 267
wait-log "^hub: apps: listed com.example.atlas org.example.notes com.example.atlas.offline com.google.android.gms$"
click 1013 178
wait-log "^hub: apps: view = grid$"
wait 500
screenshot $shots/apps-grid.png
EOF
# shellcheck disable=SC2086 # hub_env is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/list.log" --script "$root/list.steps" -- \
    env $hub_env target/debug/droiduin-hub || {
    echo "FAIL: wl-inject failed (list); hub log:" >&2
    grep '^hub:\|panicked' "$root/list.log" >&2 || true
    exit 1
}
for line in 'hub_apps_sort = "recent"' 'hub_apps_view = "grid"'; do
    grep -qF "$line" "$settings" || { echo "FAIL: settings.toml lacks $line" >&2; cat "$settings" >&2; exit 1; }
done
! grep -q hub_apps_filter "$settings" || { echo "FAIL: the default filter is stored" >&2; exit 1; }
# Back navigation, from Notes' page. Coordinates: Atlas Maps' row at (600,240); the search
# field at (600,138); on Atlas Maps' page, scrolled down 6, its App language menu at
# (940,347).
printf '[droiduin]\nnight_mode = "light"\n' > "$settings"
cat > "$root/back.steps" << EOF
wait-log "^hub: first frame" 20000
wait 500
key Escape
wait-log "^hub: back [(]escape[)]$"
wait 300
click 600 240
wait-log "^hub: app page com.example.atlas$"
wait 300
click 600 400 side
wait-log "^hub: back [(]mouse[)]$"
wait 300
click 600 138
type "zzq"
wait-log "^hub: apps: listed $"
key Escape
wait 500
key Escape
wait 300
click 600 240
wait 500
scroll 700 400 0 6
wait 500
click 940 347
wait 500
key Escape
wait 500
key Escape
wait 500
EOF
# shellcheck disable=SC2086 # hub_env is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/back.log" --script "$root/back.steps" -- \
    env $hub_env target/debug/droiduin-hub --page app:org.example.notes || {
    echo "FAIL: wl-inject failed (back); hub log:" >&2
    grep '^hub:\|panicked' "$root/back.log" >&2 || true
    exit 1
}
all="com.example.atlas com.example.atlas.offline com.google.android.gms org.example.notes"
want="hub: app page org.example.notes
hub: app list
hub: back (escape)
hub: apps: listed $all
hub: app page com.example.atlas
hub: app list
hub: back (mouse)
hub: apps: listed 
hub: apps: listed $all
hub: app page com.example.atlas
hub: app list
hub: back (escape)"
got=$(grep '^hub: \(back\|app list\|app page\|apps: listed\)' "$root/back.log")
[ "$got" = "$want" ] || { printf 'FAIL: back navigation:\n%s\n' "$got" >&2; exit 1; }
# Copying from Notes' page: Tab focuses Back, then Copy name, then Copy package name.
cat > "$root/copy.steps" << EOF
wait-log "^hub: first frame" 20000
wait 500
key Tab
key Tab
key Return
expect-clipboard Notes 2000
key Tab
key Return
expect-clipboard org.example.notes 2000
EOF
# shellcheck disable=SC2086 # hub_env is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/copy.log" --script "$root/copy.steps" -- \
    env $hub_env target/debug/droiduin-hub --page app:org.example.notes || {
    echo "FAIL: wl-inject failed (copy); hub log:" >&2
    grep '^hub:\|panicked\|wl-inject' "$root/copy.log" >&2 || true
    exit 1
}
# The Privacy page's sections under it in the sidebar: Device identity, at (95,304) below Monitor, scrolls
# the page to its end and shows as the section in view.
cat > "$root/toc.steps" << EOF
wait-log "^hub: first frame" 20000
wait 500
click 95 304
wait-log "^hub: section Device identity$"
wait 500
screenshot $shots/privacy-toc.png
EOF
# shellcheck disable=SC2086 # hub_env is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/toc.log" --script "$root/toc.steps" -- \
    env $hub_env target/debug/droiduin-hub --page privacy || {
    echo "FAIL: wl-inject failed (toc); hub log:" >&2
    grep '^hub:\|panicked' "$root/toc.log" >&2 || true
    exit 1
}
# The accent color: Google blue's Material 3 primary (light #445e91, dark #adc6ff) colors the
# hub, and its tint the neutral colors, in both modes; a new accent (green, primary #296a48)
# applies live; until "Use accent color" (on Appearance, at (990,604)) is turned off.
printf '[droiduin]\nnight_mode = "dark"\naccent = "#4285F4"\n' > "$settings"
shot accent-dark-developer 1100x700 developer
grep -q '^hub: theme dark, primary #adc6ff$' "$root/accent-dark-developer.log" ||
    { echo "FAIL: no accent in dark mode" >&2; exit 1; }
grep -q '^hub: theme background #060a13, sidebar #050917$' "$root/accent-dark-developer.log" ||
    { echo "FAIL: no accent tint in dark mode" >&2; exit 1; }
printf '[droiduin]\nnight_mode = "light"\naccent = "#4285F4"\n' > "$settings"
cat > "$root/accent.steps" << EOF
wait-log "^hub: first frame" 20000
wait-log "^hub: theme light, primary #445e91$"
wait 500
screenshot $shots/accent-light-appearance.png
wait-log "^hub: theme light, primary #296a48$" 20000
wait 500
screenshot $shots/accent-live-green-appearance.png
click 990 604
wait-log "^hub: theme light, primary neutral$"
wait 500
screenshot $shots/accent-off-appearance.png
EOF
# shellcheck disable=SC2086 # hub_env is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/accent.log" --script "$root/accent.steps" -- \
    env $hub_env target/debug/droiduin-hub --page appearance &
accent=$!
# Once the blue shows, the accent changes (as the desktop's would, through the settings watch).
i=0
until grep -q '^hub: theme light, primary #445e91$' "$root/accent.log" 2> /dev/null; do
    i=$((i + 1))
    [ $i -lt 600 ] || break
    sleep 0.05
done
sleep 1
printf '[droiduin]\nnight_mode = "light"\naccent = "#2EC27E"\n' > "$settings"
wait "$accent" || {
    echo "FAIL: wl-inject failed (accent); hub log:" >&2
    grep '^hub:\|panicked' "$root/accent.log" >&2 || true
    exit 1
}
grep -q '^hub: theme background #[0-9a-f]*, sidebar #[0-9a-f]*$' "$root/accent.log" ||
    { echo "FAIL: no theme background logged" >&2; exit 1; }
grep -qF 'hub_accent = "off"' "$settings" || { echo "FAIL: settings.toml lacks hub_accent" >&2; exit 1; }
# A slider shows its value while dragged (the screenshot, mid-drag: 5.0×) and writes the
# setting once, on release. The Window animation scale's thumb is at (771,212).
printf '[droiduin]\nnight_mode = "light"\n' > "$settings"
cat > "$root/drag.steps" << EOF
wait-log "^hub: first frame" 20000
wait 800
down 771 212
move 800 212
move 830 212
move 850 212
wait 400
screenshot $shots/slider-dragging.png
up
wait-log "^hub: settings saved: .*window_animation_scale: 5.0"
EOF
# shellcheck disable=SC2086 # hub_env is a list of assignments
target/debug/wl-inject --size 1100x700 --log "$root/drag.log" --script "$root/drag.steps" -- \
    env $hub_env target/debug/droiduin-hub --page developer || {
    echo "FAIL: wl-inject failed (drag); hub log:" >&2
    grep '^hub:\|panicked' "$root/drag.log" >&2 || true
    exit 1
}
[ "$(grep -c '^hub: settings saved' "$root/drag.log")" = 1 ] ||
    { echo "FAIL: the slider wrote the setting more than once" >&2; exit 1; }
echo "ok: hub pages ($shots)"
