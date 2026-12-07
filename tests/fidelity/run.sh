#!/bin/sh
# Visual fidelity against a reference Android 15 emulator (opt-in, not part of the gate).
#
#   tests/fidelity/run.sh [--case WxH@dpi]... [--side android|droiduin|both|compare]
#                         [--renderer raster|vulkan|gl] APP... | all
#
# Runs each app on the reference emulator (tests/fidelity/emulator.sh: one AVD per case,
# started if needed and stopped after its case when this script started it) and
# on Droiduin (under tools/wl-inject's headless cage, a test prefix under target/, in a network
# namespace of its own: offline like the emulator; the WebView's CEF component from
# target/cef-cache when cached, or DROIDUIN_FIDELITY_CEF), at the same size and density, takes the snapshots
# its step script names on both sides and compares them
# (Compare.java). Reports go to target/fidelity/report/<case>/<app>/, the corpus index to
# target/fidelity/report/index.html and the gaps by class to target/fidelity/report/gaps.tsv.
#
# APP is a test APK (a directory name in tests/apks, built with its build.sh), <group>/<package>
# or user/<package> (APKs under $DROIDUIN_FIDELITY_INPUT, default target/fidelity-input:
# <group>/<package>_<version>.apk for any group, e.g. compat/ or fdroid/;
# user/<package>/{base,split*}.apk), or a path to an APK. "all" is the test APKs listed in
# tests/fidelity/corpus.txt plus every app of every group and every user app.
#
# Steps: tests/fidelity/steps/<app>.steps when present (the app name with / as -), else
# "wait 3000" and "capture main". One per line, coordinates in dp:
#   wait MS | tap X Y | tap-id ID | tap-text TEXT | swipe X1 Y1 X2 Y2 [MS] |
#   key back|enter|tab | text STRING | capture NAME |
#   activity CLASS (first line only: start that activity, not the launcher's)
# tap-id and tap-text tap the center of the topmost window's first node with that resource id
# (entry name) or text/description, found in a fresh dump on each side.
#
# The cases default to tests/fidelity/env.sh's CASES (540x960@200 and 720x1280@320).
# Each run starts the app with no data on both sides: pm clear / droiduin clear-data, and
# shared storage emptied (on the emulator everything apps wrote there, the app's own
# Android/{data,media,obb} dirs; on Droiduin the app's private storage and own dirs). The
# emulator gives the app the special access Droiduin gives every app (all files, exact
# alarms, full-screen notifications, overlays, system settings, no battery optimization).
# --side runs one side only, reusing the other's earlier snapshots (e.g. after a framework
# change, --side droiduin); compare only compares the snapshots taken before.
# DROIDUIN_FIDELITY_PREFIX names another Droiduin test prefix (under target/), for running
# several Droiduin sides at once.
#
# --renderer picks Droiduin's renderer (default raster: Skia on the CPU into wl_shm, as cage
# renders with pixman and takes no dmabufs). vulkan and gl run cage's headless output on its
# GLES renderer, which takes dmabufs, so Droiduin presents with its GPU renderer
# (DROIDUIN_RENDERER); the run fails if Droiduin fell back to another one. (Not cage's Vulkan
# renderer: it blends translucent surfaces in linear light, so shadows around popups and
# dialogs come out lighter than SurfaceFlinger or pixman show them.) Their reports go to
# target/fidelity/report-<renderer>/; with --side droiduin or compare, the Android snapshots
# come from target/fidelity/report/ when the renderer's report has none.
set -eu
cd "$(dirname "$0")/../.."
. tests/fidelity/env.sh
INPUT=${DROIDUIN_FIDELITY_INPUT:-$PWD/target/fidelity-input}
REPORT=$FID/report
cases=
side=both
renderer=raster
apps=
while [ $# -gt 0 ]; do
    case $1 in
        --case) cases="$cases $2"; shift 2 ;;
        --side) side=$2; shift 2 ;;
        --renderer)
            case $2 in raster | vulkan | gl) renderer=$2 ;; *) echo "bad --renderer $2 (raster, vulkan or gl)" >&2; exit 2 ;; esac
            shift 2 ;;
        -h | --help) sed -n '2,/^set -eu/p' "$0" | sed '$d; s/^# \{0,1\}//'; exit 0 ;;
        all)
            apps="$apps $(grep -v '^#' tests/fidelity/corpus.txt | tr '\n' ' ')"
            for f in "$INPUT"/*/*.apk; do
                [ -f "$f" ] || continue
                g=${f%/*}
                apps="$apps ${g##*/}/$(basename "$f" .apk | sed 's/_[0-9]*$//')"
            done
            for d in "$INPUT"/user/*/; do
                p=$(basename "$d")
                case $p in com.google.android.gms | com.android.vending) ;; *) [ -f "$d/base.apk" ] && apps="$apps user/$p" ;; esac
            done
            shift ;;
        *) apps="$apps $1"; shift ;;
    esac
done
[ -n "$apps" ] || { sed -n '2,/^set -eu/p' "$0" | sed '$d; s/^# \{0,1\}//' >&2; exit 2; }
cases=${cases:-$CASES}
# The Android snapshots for a GPU renderer's report, when it has none of its own.
ANDROID_REPORT=$REPORT
[ "$renderer" = raster ] || REPORT=$FID/report-$renderer
mkdir -p "$REPORT"
# cage's renderer: pixman takes no dmabufs (Droiduin presents with raster); GLES takes them,
# for either GPU renderer, and blends in sRGB as SurfaceFlinger does.
cage_renderer=pixman
[ "$renderer" = raster ] || cage_renderer=gles2

export JAVA_HOME=${JAVA_HOME:-$HOME/.jdks/temurin-25}
export PATH="$JAVA_HOME/bin:$PATH"
BT=${ANDROID_BUILD_TOOLS:-$HOME/Android/Sdk/build-tools/36.0.0}

# ---- shared setup -------------------------------------------------------------------------

# The WebView's CEF component when one is cached (tests/framework/webview.sh --fetch puts one
# in target/cef-cache; DROIDUIN_FIDELITY_CEF names another component directory): the
# emulator has Android's WebView, and without CEF a WebView is an empty placeholder.
cef=
if [ "$side" = both ] || [ "$side" = droiduin ]; then
    cef=${DROIDUIN_FIDELITY_CEF:-$(ls -d target/cef-cache/component/*/ 2> /dev/null | head -1)}
    [ -n "$cef" ] && [ -f "$cef/libcef.so" ] || cef=
    [ -f target/framework/framework.jar ] || sh framework/build.sh
    [ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
    [ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
    sh tests/build.sh -p droiduin -p wl-inject ${cef:+-p webview}
fi
if [ "$side" = both ] || [ "$side" = android ]; then
    [ -f "$FID/debug.keystore" ] || keytool -genkeypair -keystore "$FID/debug.keystore" \
        -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 \
        -validity 10000 -dname CN=fidelity > /dev/null 2>&1
fi

# Droiduin's side: one test prefix for the corpus, a private bus and runtime dir (never
# the desktop's), the same settings as the emulator.
prefix=${DROIDUIN_FIDELITY_PREFIX:-$FID/prefix}
case $prefix in "$PWD"/target/*) ;; *) echo "the prefix must be under target/" >&2; exit 2 ;; esac
mkdir -p "$prefix/data/system" "$FID/xdg-data"
cat > "$prefix/data/system/settings.toml" <<EOF
[system]
font_scale = "1.0"
time_12_24 = "24"

[global]
window_animation_scale = "0"
transition_animation_scale = "0"
animator_duration_scale = "0"

[droiduin]
night_mode = "light"
accent = "#$ACCENT"
locale = "en-US"
EOF
pids=
rt=
started=
cleanup() {
    for p in $pids; do kill "$p" 2> /dev/null || true; done
    [ -z "$started" ] || sh tests/fidelity/emulator.sh stop "$started"
    [ -z "$rt" ] || rm -rf "$rt"
}
trap cleanup EXIT
trap 'exit 130' INT TERM
# Writes to wl-inject's FIFO after the app (and wl-inject) ended fail instead of killing us.
trap '' PIPE
if [ "$side" = both ] || [ "$side" = droiduin ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/dfid.XXXXXX")
    sed 's|<listen>.*</listen>|<listen>unix:path='"$rt"'/bus</listen>|' tests/hub/bus.conf > "$rt/bus.conf"
    dbus-daemon --config-file="$rt/bus.conf" --nofork > "$FID/bus.log" 2>&1 &
    pids="$pids $!"
    i=0
    while [ ! -S "$rt/bus" ] && [ $i -lt 50 ]; do sleep 0.1; i=$((i + 1)); done
fi
droiduin() {
    env -u WAYLAND_DISPLAY -u DISPLAY DROIDUIN_HOST=none DROIDUIN_ROOT="$prefix" \
        XDG_DATA_HOME="$FID/xdg-data" XDG_RUNTIME_DIR="$rt" \
        DBUS_SESSION_BUS_ADDRESS="unix:path=$rt/bus" target/debug/droiduin "$@"
}

# microG (when the input has it) for the apps that want Google Play services: the emulator
# has Google's own.
if [ "$side" = both ] || [ "$side" = droiduin ]; then
    for g in com.google.android.gms com.android.vending; do
        if [ -f "$INPUT/user/$g/base.apk" ] && [ ! -f "$prefix.installed-$g" ]; then
            droiduin install --installer droiduin-component --framework target/framework \
                "$INPUT"/user/$g/*.apk > "$FID/microg-install.log" 2>&1 &&
                touch "$prefix.installed-$g"
        fi
    done
fi

if [ -n "$cef" ]; then
    cef=$(cd "$cef" && pwd)
    target/debug/droiduin-webview --check "$cef" > /dev/null
    mkdir -p "$prefix/components/cef"
    ln -sfn "$cef" "$prefix/components/cef/${cef##*/}"
    echo "${cef##*/}" > "$prefix/components/cef/current"
fi

# ---- per app ----------------------------------------------------------------------------

# resolve <app>: sets name, apks (base first), steps, activity (a step file's activity line, or
# the launcher activity when launcher=1)
resolve() {
    name=$(echo "$1" | tr '/' '-')
    launcher=
    case $1 in
        *+*)
            # A page of an app: its own steps file (APP+PAGE.steps), usually an activity line.
            resolve "${1%%+*}" || return 1
            name=$(echo "$1" | tr '/' '-')
            steps=tests/fidelity/steps/$name.steps
            [ -f "$steps" ] || { echo "$1: no $steps" >&2; return 1; }
            if head -1 "$steps" | grep -q '^activity '; then
                activity=$(head -1 "$steps" | cut -d' ' -f2)
                launcher=
            fi
            return 0 ;;
    esac
    case $1 in
        user/*)
            d=$INPUT/user/${1#user/}
            apks="$d/base.apk $(ls "$d"/*.apk | grep -v '/base\.apk$' | tr '\n' ' ')" ;;
        *.apk)
            apks=$1; name=$(basename "$1" .apk) ;;
        */*)
            # A group of downloaded APKs (compat/, fdroid/, ...): <group>/<package>.
            apks=$(ls "$INPUT/$1"_*.apk 2> /dev/null | head -1) ;;
        *)
            # Once per run, and never while another run builds it.
            # The APK is copied out under the lock: another run's build deletes build/.
            apks=$FID/apks/$1.apk
            case " $built " in *" $1 "*) ;; *)
                mkdir -p "$FID/apks"
                (
                    flock 9
                    sh "tests/apks/$1/build.sh" > "$FID/build-$name.log" 2>&1 &&
                        cp "$(ls tests/apks/"$1"/build/*.apk | head -1)" "$apks.tmp" && mv "$apks.tmp" "$apks"
                ) 9> "$FID/build-$name.lock" || {
                    echo "$1: build failed, see $FID/build-$name.log" >&2; return 1; }
                built="$built $1" ;;
            esac ;;
    esac
    [ -n "$apks" ] || { echo "$1: no APK" >&2; return 1; }
    base=${apks%% *}
    badging=$("$BT/aapt2" dump badging "$base" 2> /dev/null)
    pkg=$(echo "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    activity=$(echo "$badging" | sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p" | head -1)
    launcher=1
    steps=tests/fidelity/steps/$name.steps
    [ -f "$steps" ] || steps=
    if [ -n "$steps" ] && head -1 "$steps" | grep -q '^activity '; then
        activity=$(head -1 "$steps" | cut -d' ' -f2)
        launcher=
    fi
    # No activity: a launcher <activity-alias> (aapt2 leaves those out); each side resolves it.
    [ -n "$pkg" ] || { echo "$1: no package" >&2; return 1; }
}

# The steps without comments, blank lines and the activity line.
step_lines() {
    if [ -n "$steps" ]; then
        grep -v '^[[:space:]]*\(#\|$\|activity \)' "$steps"
    else
        printf 'wait 3000\ncapture main\n'
    fi
}

# px <dp>: at the current case's density.
px() { awk -v v="$1" -v d="$dpi" 'BEGIN { printf "%d", v * d / 160 + 0.5 }'; }

# a11y_dump <file>: uiautomator's dump of the screen, or no file when it fails (it waits for the
# app to go idle, which an app updating every second, such as a clock, never does). The old
# dump goes first: it is another app's.
a11y_dump() {
    rm -f "$1"
    adb shell "rm -f /data/local/tmp/fid.xml; uiautomator dump /data/local/tmp/fid.xml" > /dev/null 2>&1 || true
    adb exec-out cat /data/local/tmp/fid.xml > "$1.tmp" 2> /dev/null || true
    if grep -q '^<?xml' "$1.tmp" 2> /dev/null; then mv "$1.tmp" "$1"; else rm -f "$1.tmp"; fi
}

android_side() { # android_side <out>
    out=$1
    display=$(adb shell cmd display get-displays | sed -n 's/^Display id \([0-9]*\): DisplayInfo{"Overlay #1".*/\1/p')
    sfid=$(adb shell dumpsys SurfaceFlinger --displays | grep -B1 'name="Overlay #1"' | sed -n 's/^Virtual Display \([0-9]*\).*/\1/p')
    [ -n "$display" ] && [ -n "$sfid" ] || { echo "no overlay display on the emulator" >&2; return 1; }
    installed=$FID/installed-$AVD-$pkg
    if [ "$(adb shell pm path "$pkg" 2> /dev/null | head -1)" = "" ] \
        || [ "$(cat "$installed" 2> /dev/null)" != "$apks" ] || [ "$base" -nt "$installed" ]; then
        # Another copy of the app (the compat and the user one): no downgrade or signature clash.
        adb uninstall "$pkg" > /dev/null 2>&1 || true
        signed=
        for a in $apks; do
            if "$BT/apksigner" verify "$a" > /dev/null 2>&1; then
                signed="$signed $a"
            else
                mkdir -p "$FID/signed"
                s=$FID/signed/$name-$(basename "$a")
                "$BT/apksigner" sign --ks "$FID/debug.keystore" --ks-pass pass:android --out "$s" "$a" 2> /dev/null
                signed="$signed $s"
            fi
        done
        # shellcheck disable=SC2086
        adb install-multiple -r -g $signed > "$out/android-install.log" 2>&1 || {
            echo "android install failed:" >&2; cat "$out/android-install.log" >&2; return 1; }
        echo "$apks" > "$installed"
    fi
    # Activities other apps left on the display (permission prompts, settings panels) go.
    for other in $(adb shell dumpsys activity top | sed -n "s|^  ACTIVITY \([^/]*\)/.*displayId=$display(.*|\1|p" | sort -u); do
        adb shell am force-stop "$other" < /dev/null
    done
    adb shell "am force-stop $pkg; pm clear $pkg" > /dev/null
    # Shared storage as on a fresh device: the standard folders empty, nothing else, and no
    # app-specific dirs of this app (pm clear leaves files apps wrote to shared storage).
    adb shell "cd /sdcard && for f in * .[!.]*; do
            case \$f in
                Alarms|Audiobooks|DCIM|Documents|Download|Movies|Music|Notifications|Pictures|Podcasts|Recordings|Ringtones)
                    rm -rf \"\$f\"/* \"\$f\"/.[!.]* ;;
                Android|'*'|'.[!.]*') ;;
                *) rm -rf \"\$f\" ;;
            esac
        done
        rm -rf Android/data/$pkg Android/media/$pkg Android/obb/$pkg" < /dev/null || true
    # Every runtime permission it asks for (after pm clear, which revokes them), as Droiduin's
    # test prefix answers "allow" (apps below API 33 get the notification prompt otherwise).
    adb shell "dumpsys package $pkg | sed -n '/requested permissions:/,/install permissions:/p' |
        grep -o 'android\.permission\.[A-Z_]*' | sort -u |
        while read p; do pm grant $pkg \$p 2> /dev/null; done
        pm grant $pkg android.permission.POST_NOTIFICATIONS 2> /dev/null" < /dev/null || true
    # The special app access Droiduin gives every app that asks (all files, exact alarms,
    # full-screen notifications, overlays, system settings; no battery optimization), so the
    # emulator doesn't show the prompts apps open when it's missing.
    adb shell "dumpsys package $pkg | sed -n '/requested permissions:/,/install permissions:/p' |
        grep -o 'android\.permission\.[A-Z_]*' | sort -u | sed 's/^android\.permission\.//' |
        while read p; do
            case \$p in
                MANAGE_EXTERNAL_STORAGE|SCHEDULE_EXACT_ALARM|USE_FULL_SCREEN_INTENT|SYSTEM_ALERT_WINDOW|WRITE_SETTINGS)
                    appops set $pkg \$p allow ;;
            esac
        done
        dumpsys deviceidle whitelist +$pkg > /dev/null" < /dev/null || true
    component=$pkg/$activity
    if [ -z "$activity" ]; then
        component=$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$pkg" | tail -1 | tr -d '\r')
    fi
    # The launcher activity starts as a launcher starts it, with the MAIN action and LAUNCHER
    # category (apps switch on getAction()), as Droiduin's own launch does; `am start -n`
    # alone sends no action. adb shell joins the words into a device shell command line:
    # quote the component ($).
    adb shell am start -W --display "$display" ${launcher:+-a android.intent.action.MAIN -c android.intent.category.LAUNCHER} \
        -n "'$component'" > "$out/android-start.log" 2>&1
    step_lines > "$out/steps"
    while read -r cmd rest <&3; do
        # shellcheck disable=SC2086
        set -- $rest
        case $cmd in
            wait) sleep "$(awk -v v="$1" 'BEGIN { print v / 1000 }')" ;;
            tap) adb shell input -d "$display" tap "$(px "$1")" "$(px "$2")" ;;
            tap-id | tap-text)
                a11y_dump "$out/find.xml"
                xy=$(java tests/fidelity/Compare.java find "$out/find.xml" "${cmd#tap-}" "$rest") &&
                    adb shell input -d "$display" tap $xy ;;
            swipe) adb shell input -d "$display" swipe "$(px "$1")" "$(px "$2")" "$(px "$3")" "$(px "$4")" "${5:-300}" ;;
            key) adb shell input -d "$display" keyevent "$(echo "$1" | tr a-z A-Z)" ;;
            text) adb shell input -d "$display" text "$(echo "$rest" | sed 's/ /%s/g')" ;;
            capture)
                adb exec-out screencap -p -d "$sfid" > "$out/$1.android.png"
                adb shell dumpsys activity top | awk -v d="displayId=$display(" -v p="ACTIVITY $pkg/" '
                    /^  ACTIVITY / { on = index($0, d) > 0 && index($0, p) > 0 }
                    on && /View Hierarchy:/ { v = 1; next }
                    on && v && /^      / { print; next }
                    v { v = 0 }' > "$out/$1.android.views.txt"
                a11y_dump "$out/$1.android.a11y.xml"
                ;;
            *) echo "unknown step: $cmd" >&2 ;;
        esac
    done 3< "$out/steps"
    adb shell am force-stop "$pkg"
}

droiduin_side() { # droiduin_side <out>
    out=$1
    if [ "$(cat "$prefix.installed-$pkg" 2> /dev/null)" != "$apks" ] || [ "$base" -nt "$prefix.installed-$pkg" ]; then
        droiduin uninstall "$pkg" > /dev/null 2>&1 || true
        # shellcheck disable=SC2086
        droiduin install --framework target/framework $apks > "$out/droiduin-install.log" 2>&1 || {
            echo "droiduin install failed:" >&2; tail -20 "$out/droiduin-install.log" >&2; return 1; }
        echo "$apks" > "$prefix.installed-$pkg"
    fi
    droiduin clear-data "$pkg" > /dev/null 2>&1 || true
    # clear-data keeps shared storage: the app's private storage and own dirs go too.
    rm -rf "$prefix/data/media/private/$pkg" "$prefix/data/media/0/Android/data/$pkg" \
        "$prefix/data/media/0/Android/media/$pkg" "$prefix/data/media/0/Android/obb/$pkg"
    # The launcher activity: Droiduin's own launch (MAIN, LAUNCHER), as the Android side's.
    start=
    [ -n "$launcher" ] || start=$activity
    dump=$out/dump
    rm -rf "$dump" && mkdir -p "$dump"
    density=$(awk -v d="$dpi" 'BEGIN { print d / 160 }')
    # wl-inject takes the steps live from a FIFO: taps on views need a dump first.
    fifo=$out/steps.fifo
    rm -f "$fifo" && mkfifo "$fifo"
    env -u WAYLAND_DISPLAY -u DISPLAY DROIDUIN_HOST=none DROIDUIN_ROOT="$prefix" \
        XDG_DATA_HOME="$FID/xdg-data" XDG_RUNTIME_DIR="$rt" \
        DBUS_SESSION_BUS_ADDRESS="unix:path=$rt/bus" DROIDUIN_DENSITY_FACTOR="$density" \
        DROIDUIN_VERBOSE=1 DROIDUIN_RENDERER="$renderer" \
        unshare --user --map-current-user --net \
        target/debug/wl-inject --size "${w}x${h}" --renderer "$cage_renderer" \
        --log "$out/droiduin.log" --script - -- \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.ui_dump="$dump" \
        "$pkg" ${start:+--component "$start"} < "$fifo" > "$out/wl-inject.log" 2>&1 &
    inject=$!
    exec 4> "$fifo"
    rc=0
    # until_file <file> <seconds>: waits for it while wl-inject runs.
    until_file() {
        n=0
        while [ ! -f "$1" ]; do
            kill -0 "$inject" 2> /dev/null || return 1
            n=$((n + 1))
            [ $n -lt $(($2 * 10)) ] || return 1
            sleep 0.1
        done
    }
    # dump <name>: asks the app for a dump and waits for it.
    dump() {
        echo "run sh -c \"echo $1 > $dump/request\"" >&4
        until_file "$dump/$1.a11y.xml" 30
    }
    n=0
    until grep -q '^I/Window: First frame on screen' "$out/droiduin.log" 2> /dev/null; do
        n=$((n + 1))
        if [ $n -gt 3000 ] || ! kill -0 "$inject" 2> /dev/null; then rc=1; break; fi
        sleep 0.1
    done
    step_lines > "$out/steps"
    [ $rc != 0 ] || while read -r cmd rest <&3; do
        # shellcheck disable=SC2086
        set -- $rest
        case $cmd in
            wait) echo "wait $1" >&4 ;;
            tap) echo "click $(px "$1") $(px "$2")" >&4 ;;
            tap-id | tap-text)
                f=_find$n; n=$((n + 1))
                dump "$f" && xy=$(java tests/fidelity/Compare.java find "$dump/$f.a11y.xml" "${cmd#tap-}" "$rest") &&
                    echo "click $xy" >&4 || echo "$cmd $rest: not found on Droiduin" >&2 ;;
            swipe) echo "drag $(px "$1") $(px "$2") $(px "$3") $(px "$4") ${5:-300}" >&4 ;;
            key)
                case $1 in back) k=Escape ;; enter) k=Return ;; tab) k=Tab ;; *) k=$1 ;; esac
                echo "key $k" >&4 ;;
            text) echo "type \"$rest\"" >&4 ;;
            capture)
                echo "screenshot $out/$1.droiduin.png" >&4
                dump "$1" || { rc=1; break; } ;;
        esac
    done 3< "$out/steps"
    exec 4>&-
    wait "$inject" || true
    rm -f "$fifo" "$dump"/_find*
    for f in "$dump"/*.views.txt "$dump"/*.a11y.xml; do
        [ -f "$f" ] || continue
        b=$(basename "$f")
        mv "$f" "$out/${b%%.*}.droiduin.${b#*.}"
    done
    [ $rc = 0 ] || { echo "droiduin run failed ($rc), see $out/wl-inject.log and $out/droiduin.log" >&2; return 1; }
    # A GPU renderer that failed hands over to the next one: then the snapshots aren't its.
    # (Failures once cage has gone, at the end, don't count.)
    if [ "$renderer" != raster ]; then
        kind=Vulkan; [ "$renderer" = gl ] && kind=Gl
        if ! grep -q "^I/droiduin: renderer $kind on" "$out/droiduin.log" ||
            sed '/Wayland connection lost/q' "$out/droiduin.log" | grep -q '^W/droiduin: render failed'; then
            echo "droiduin did not present with $renderer, see $out/droiduin.log" >&2
            return 1
        fi
    fi
}

built=
failed=
for c in $cases; do
    case " $CASES " in *" $c "*) ;; *) echo "case $c is not one of $CASES" >&2; exit 2 ;; esac
    use_case "$c"
    w=$(case_w "$c"); h=$(case_h "$c"); dpi=$(case_dpi "$c")
    for app in $apps; do
        # (Re)started when not running: SwiftShader emulators sometimes die after a few dozen apps.
        if { [ "$side" = both ] || [ "$side" = android ]; } && ! sh tests/fidelity/emulator.sh status "$c" > /dev/null; then
            sh tests/fidelity/emulator.sh stop "$c"
            sh tests/fidelity/emulator.sh start "$c" > /dev/null
            [ -n "$started" ] || started=$c
        fi
        resolve "$app" || { failed="$failed $app@$c"; continue; }
        out=$REPORT/$c/$name
        mkdir -p "$out"
        echo "== $app ($pkg) at $c"
        ok=1
        if [ "$side" = both ] || [ "$side" = android ]; then
            rm -f "$out"/*.android.*
            android_side "$out" || ok=
        fi
        if [ "$side" = both ] || [ "$side" = droiduin ]; then
            rm -f "$out"/*.droiduin.*
            droiduin_side "$out" || ok=
        fi
        if [ "$REPORT" != "$ANDROID_REPORT" ] && ! ls "$out"/*.android.png > /dev/null 2>&1; then
            for f in "$ANDROID_REPORT/$c/$name"/*.android.*; do
                [ -f "$f" ] && cp "$f" "$out/"
            done
        fi
        for s in "$out"/*.android.png; do
            [ -f "$s" ] || continue
            snap=$(basename "$s" .android.png)
            java tests/fidelity/Compare.java snapshot "$out" "$snap" "$name $snap $c" || ok=
        done
        [ -n "$ok" ] || failed="$failed $app@$c"
    done
    if [ -n "$started" ]; then
        sh tests/fidelity/emulator.sh stop "$started"
        started=
    fi
done
java tests/fidelity/Compare.java index "$REPORT" > /dev/null
echo "report: $REPORT/index.html"
[ -z "$failed" ] || { echo "failed:$failed" >&2; exit 1; }
