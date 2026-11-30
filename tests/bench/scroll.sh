#!/bin/sh
# Scroll and screen-transition benchmark (not part of the gate). Each app runs live in a headless cage
# through tools/wl-inject (release build, density 1), is brought to a scrolling list, then measured
# over segments bounded by F12 marks (the framework swallows F12 while
# -Ddroiduin.framestats is set):
#   first: the first pass of the gesture pattern (cold: interpreted code, first binds);
#   drag: left-button drags up and down the list, each released into a fling (they reach the
#         app with a finger tool type, so Compose lists follow them as touch);
#   drag500: the same drags at 500 motion events a second (a gaming mouse; drag is 60);
#   swipe: touchpad scrolls (finger axis events at 120 Hz, then an axis stop);
#   wheel: bursts of mouse-wheel notches 16 ms apart.
# Transition apps (*-nav) instead open a screen and go back (Escape) repeatedly, one F12-bounded
# segment each: the first open/back pair is cold (open1/back1), the rest pooled (open/back).
# Animation apps (layers*) measure one F12-bounded segment (anim) of an animation the app runs
# by itself.
# --hide instead measures the cost of hiding the window and showing it again (gesture apps): after
# warm-up drags (first) and measured ones (drag), three cycles of the compositor's output off for
# 10 s, on, and the measured drags again, segments bounded by the framework's own marks where
# the window's Activities stop and restart: hidden (hide to show: seg cpu is the main thread's
# hiding work), show (show to 2 s later: first ms is the first frame presented) and after (the
# drags after showing, against drag).
# Prints per segment: main-thread ms per frame (input dispatch + animation + layout + record +
# submit), render-thread replay+present ms (and its phases: buffer acquire, draw, flush +
# present), frame-to-frame intervals and missed frames, main thread allocation, and the GC
# log's pause total.
#
#   tests/bench/scroll.sh [--renderer pixman|gles2] [--hidpi] [--cold] [--jfr] [--debug] [--hide] [app...]
#
# JFLAGS adds launcher options to every launch (e.g. JFLAGS=-J-XX:+UseZGC to compare VM flags).
# Each app first launches until its AOT cache exists (what every launch after the first sees);
# --cold measures the first launch of a fresh prefix instead (no cache, recording it).
# Prints the launch-to-first-frame time of the measured launch.
# --hidpi runs at output scale 2 (840x1800 px, density 2, the same 420x900 dp layout) instead of
# 420x900 px at density 1.
# Apps: lists (tests/apks/lists), views-scroll and views-list (tests/bench/scrollapp),
# fossify-files, fossify-settings, libresudoku, readyou, newpipe, gallery (Fossify Gallery),
# telegram (sideways, its intro pager); transitions files-nav (open a folder),
# settings-nav (the settings activity), readyou-nav (search); animations layers (four
# hardware-layered pages of 25 rows sliding and fading, tests/bench/scrollapp), layers-sw
# (software layers) and layers-none (no layers) (APKs from
# target/apks/compat/, see tests/compat/survey.sh; missing ones are skipped). --renderer gles2
# runs cage on the GPU, where droiduin picks Vulkan. --jfr also records a JFR profile
# (target/bench/scroll/<app>/frames.txt.jfr, dumped at the last mark). Outputs under target/bench/scroll/<app>/.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
renderer=pixman
jfr=
cold=
hidpi=
hide=
profile=release
while [ $# -gt 0 ]; do
    case $1 in
        --renderer) renderer=$2; shift 2 ;;
        --jfr) jfr=1; shift ;;
        --cold) cold=1; shift ;;
        --debug) profile=debug; shift ;;
        --hidpi) hidpi=1; shift ;;
        --hide) hide=1; shift ;;
        *) break ;;
    esac
done
apps=${*:-lists views-scroll views-list fossify-files libresudoku readyou}
apks=target/apks/compat
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
if [ "$profile" = release ]; then
    sh tests/build.sh --release -p droiduin -p wl-inject
else
    sh tests/build.sh -p droiduin -p wl-inject
fi
bin=target/$profile
base=target/bench/scroll
mkdir -p "$base"
export XDG_DATA_HOME=$PWD/$base/xdg

# gestures <x> <top> <bottom> <rounds> [hz]: drags (released into flings), wheel bursts, and
# touchpad swipes. With axis=x they go sideways (a pager): <x> is then the y, <top> and <bottom>
# the left and right ends.
drags() {
    i=0
    while [ "$i" -lt "$4" ]; do
        if [ "${axis:-}" = x ]; then
            printf 'drag %s %s %s %s 250 %s\nwait 700\n' "$3" "$1" "$2" "$1" "${5:-60}"
            printf 'drag %s %s %s %s 250 %s\nwait 700\n' "$2" "$1" "$3" "$1" "${5:-60}"
        else
            printf 'drag %s %s %s %s 250 %s\nwait 700\n' "$1" "$3" "$1" "$2" "${5:-60}"
            printf 'drag %s %s %s %s 250 %s\nwait 700\n' "$1" "$2" "$1" "$3" "${5:-60}"
        fi
        i=$((i + 1))
    done
}
swipes() {
    i=0
    while [ "$i" -lt "$3" ]; do
        if [ "${axis:-}" = x ]; then
            printf 'hswipe %s %s 600 300\nwait 400\nhswipe %s %s -600 300\nwait 400\n' "$2" "$1" "$2" "$1"
        else
            printf 'swipe %s %s 600 300\nwait 400\nswipe %s %s -600 300\nwait 400\n' "$1" "$2" "$1" "$2"
        fi
        i=$((i + 1))
    done
}
wheel() {
    i=0
    while [ "$i" -lt "$3" ]; do
        for d in 1 1 1 1 1 1 1 1 1 1 -1 -1 -1 -1 -1 -1 -1 -1 -1 -1; do
            printf 'scroll %s %s 0 %s\nwait 16\n' "$1" "$2" "$d"
        done
        printf 'wait 300\n'
        i=$((i + 1))
    done
}

# run <name> <apk or directory of a base APK and its splits> <pkg> <setup steps> <x> <top> <bottom>
run() {
    dir=$base/$1
    apkset=$2
    # A directory holds the base APK and its splits: install them together.
    [ -d "$2" ] && apkset="$2/base.apk $(ls "$2"/split_*.apk 2> /dev/null | tr '\n' ' ')"
    if [ ! -f "${apkset%% *}" ]; then
        echo "skip: $1 (no $2)"
        return 0
    fi
    rm -rf "$dir" && mkdir -p "$dir"
    export DROIDUIN_ROOT=$PWD/$dir/prefix
    # shellcheck disable=SC2086
    "$bin/droiduin" install --framework target/framework $apkset > "$dir/install.log" 2>&1 || {
        echo "FAIL: $1 install" >&2
        tail -n 20 "$dir/install.log" >&2
        return 1
    }
    if [ "${populate:-}" = fossify ]; then
        # Shared storage without the storage permission (see crates/droiduin/src/sandbox).
        m=$dir/prefix/data/media/private/$3
        for i in $(seq -w 1 150); do
            mkdir -p "$m/Folder $i"
            echo note > "$m/note-$i.txt"
        done
    elif [ "${populate:-}" = photos ]; then
        # 240 distinct 1600x1200 JPEG photos in the app's Camera folder (generated once).
        p=$base/photos
        [ -f "$p/img240.jpg" ] || {
            mkdir -p "$p"
            ffmpeg -loglevel error -f lavfi -i testsrc2=size=1600x1200:rate=1 -frames:v 240 \
                -q:v 4 "$p/img%03d.jpg"
        }
        mkdir -p "$dir/prefix/data/media/private/$3/DCIM"
        cp -r "$p" "$dir/prefix/data/media/private/$3/DCIM/Camera"
    fi
    labels="first drag drag500 swipe wheel"
    [ "${axis:-}" = x ] && labels="first drag drag500 swipe"
    if [ -n "${anim:-}" ]; then
        labels=anim
        printf '%s\nscreenshot %s\nkey F12\nwait 5000\nkey F12\nwait 300\nkey Escape\nwait-exit 20000\n' \
            "$4" "$PWD/$dir/setup.png" > "$dir/steps.dp"
    elif [ -n "${nav:-}" ]; then
        # nav=<x> <y>: open by a click there, back with Escape; 1 cold + 8 measured pairs.
        labels="open1 back1 $(printf 'open back %.0s' 1 2 3 4 5 6 7 8)"
        {
            printf '%s\nscreenshot %s\n' "$4" "$PWD/$dir/setup.png"
            for i in 0 1 2 3 4 5 6 7 8; do
                printf 'key F12\nclick %s\nwait 2000\n' "$nav"
                [ "$i" = 0 ] || [ "$i" = 8 ] && printf 'screenshot %s\n' "$PWD/$dir/open$i.png"
                printf 'key F12\nkey Escape\nwait 2000\n'
            done
            printf 'key F12\nwait 300\nkey Escape\nwait 1000\nkey Escape\nwait 1000\nkey Escape\nwait-exit 20000\n'
        } > "$dir/steps.dp"
    elif [ -n "$hide" ]; then
        # Marks: F12, and the framework's at hide (500 ms after the output goes off) and show.
        labels="first drag - $(printf 'hidden show after - %.0s' 1 2 3)"
        {
            printf '%s\nscreenshot %s\nkey F12\n' "$4" "$PWD/$dir/setup.png"
            drags "$5" "$6" "$7" "${warmdrags:-2}"
            printf 'wait 500\nkey F12\n'
            drags "$5" "$6" "$7" "${measdrags:-5}"
            printf 'wait 500\nkey F12\n'
            for _ in 1 2 3; do
                printf 'output off\nwait 10000\noutput on\nwait 2000\nkey F12\n'
                drags "$5" "$6" "$7" "${measdrags:-5}"
                printf 'wait 500\nkey F12\n'
            done
            printf 'screenshot %s\nwait 300\nkey Escape\nwait 1000\nkey Escape\nwait 1000\nkey Escape\nwait-exit 20000\n' \
                "$PWD/$dir/end.png"
        } > "$dir/steps.dp"
    else {
        printf '%s\nscreenshot %s\nkey F12\n' "$4" "$PWD/$dir/setup.png"
        drags "$5" "$6" "$7" "${warmdrags:-2}"
        [ "${axis:-}" = x ] || wheel "$5" "$(( ($6 + $7) / 2 ))" 1
        printf 'wait 500\nkey F12\n'
        drags "$5" "$6" "$7" "${measdrags:-5}"
        printf 'wait 500\nkey F12\n'
        drags "$5" "$6" "$7" "${measdrags:-5}" 500
        printf 'wait 500\nkey F12\n'
        swipes "$5" "$(( ($6 + $7) / 2 ))" 5
        if [ "${axis:-}" != x ]; then
            printf 'wait 500\nkey F12\n'
            wheel "$5" "$(( ($6 + $7) / 2 ))" 4
        fi
        printf 'wait 500\nkey F12\nwait 300\nkey Escape\nwait 1000\nkey Escape\nwait 1000\nkey Escape\nwait-exit 20000\n'
    } > "$dir/steps.dp"
    fi
    if [ -n "$hidpi" ]; then
        size="--size 840x1800 --scale 2"
        density=
        # Pointer coordinates are output px: twice the dp ones.
        awk '$1 == "click" || $1 == "move" { $2 *= 2; $3 *= 2 }
            $1 == "drag" { $2 *= 2; $3 *= 2; $4 *= 2; $5 *= 2 }
            $1 == "scroll" { $2 *= 2; $3 *= 2 }
            $1 == "swipe" || $1 == "hswipe" { $2 *= 2; $3 *= 2; $4 *= 2 } { print }' "$dir/steps.dp" > "$dir/steps"
    else
        size="--size 420x900"
        density=-J-Ddroiduin.density=1
        cp "$dir/steps.dp" "$dir/steps"
    fi
    flags=
    [ -n "$jfr" ] && flags="-J-XX:StartFlightRecording=settings=${JFC:-profile},method-profiling=max"
    if [ -z "$cold" ]; then
        # Launch until the app's AOT cache exists, waiting for its creation after each launch
        # (JFR stays off while the VM records the cache, so a JFR run also waits for JFR).
        printf 'wait-log "^I/Window: First frame on screen" 60000\nwait 1500\nkey Escape\nwait-exit 20000\n' > "$dir/warm"
        for _ in 1 2 3 4 5; do
            # shellcheck disable=SC2086
            timeout -k 5 120 "$bin/wl-inject" $size --log "$dir/warm.log" --script "$dir/warm" \
                2> /dev/null -- "$bin/droiduin" run --framework target/framework $density \
                $flags ${extra:-} ${JFLAGS:-} "$3" || true
            sleep 1
            while [ -e "$dir/prefix/data/app/$3/aot.aotconf" ]; do sleep 0.2; done
            flock "$dir/prefix/data/app/$3/aot.lock" true 2> /dev/null || true
            grep -q "JFR will be disabled\|recording the AOT cache\|no AOT cache yet" \
                "$dir/warm.log" || break
        done
    fi
    stats=$PWD/$dir/frames.txt
    set +e
    # shellcheck disable=SC2086
    DROIDUIN_FRAMESTATS=$stats.render timeout -k 5 300 "$bin/wl-inject" --renderer "$renderer" \
        $size --log "$dir/live.log" --script "$dir/steps" 2> "$dir/steps.log" -- \
        "$bin/droiduin" run --framework target/framework $density \
        "-J-Ddroiduin.framestats=$stats" "-J-Xlog:gc:file=$PWD/$dir/gc.log" $flags ${extra:-} \
        ${JFLAGS:-} "$3"
    status=$?
    set -e
    if [ ! -f "$stats" ]; then
        echo "FAIL: $1 ($status): no frame stats; log $dir/live.log" >&2
        grep -v '\[INFO\]' "$dir/live.log" | tail -n 30 >&2
        return 1
    fi
    cat "$stats.render" >> "$stats" 2>/dev/null || true
    echo "$1 ($renderer${hidpi:+ hidpi}, $(grep -o 'renderer [A-Za-z]* on [^(]*' "$dir/live.log" | head -n 1)):"
    grep -o 'First frame on screen [0-9]* ms' "$dir/live.log" | sed 's/^/  launch: /'
    # shellcheck disable=SC2086
    java tests/bench/FrameReport.java "$stats" $labels
    gc=$(grep -o 'Pause[^)]*) [0-9.]*ms' "$dir/gc.log" | awk '{ n++; s += $NF } END { printf "%d pauses, %.1f ms", n, s }')
    echo "  GC over the run: $gc"
}

W='wait-log "^I/Window: First frame on screen" 60000
wait 3000'
for app in $apps; do
    case $app in
        lists)
            sh tests/apks/lists/build.sh > /dev/null
            extra=-J-Dlists.live=1 run lists tests/apks/lists/build/lists.apk \
                tests/apks/lists/build/lists.apk "$W" 200 30 370 ;;
        views-scroll | views-list)
            # tests/bench/scrollapp: 400 rows in a ScrollView, or 2,000 from a ListView.
            sh tests/bench/scrollapp/build.sh > /dev/null
            apk=target/bench/scrollapp/scrollbench.apk
            mode=scrollview
            [ "$app" = views-list ] && mode=listview
            extra=-J-Dscrollbench.mode=$mode run "$app" "$apk" "$apk" "$W" 210 80 860 ;;
        layers | layers-sw | layers-none)
            sh tests/bench/scrollapp/build.sh > /dev/null
            apk=target/bench/scrollapp/scrollbench.apk
            layer=hardware
            [ "$app" = layers-sw ] && layer=software
            [ "$app" = layers-none ] && layer=none
            anim=1 extra="-J-Dscrollbench.mode=layers -J-Dscrollbench.layer=$layer" \
                run "$app" "$apk" "$apk" "$W" 0 0 0 ;;
        newpipe)
            # The first tab's video list (thumbnails), fetched from YouTube signed out; the
            # first launch shows a notice (OK).
            run newpipe "$apks/org.schabi.newpipe_1017.apk" org.schabi.newpipe "$W
click 359 563
wait 4000" 210 200 820 ;;
        gallery)
            # The Camera folder of 240 photos: a grid of thumbnails decoded from 1600x1200 JPEGs.
            populate=photos run gallery "$apks/org.fossify.gallery_40.apk" org.fossify.gallery "$W
click 100 160
wait 4000" 210 120 840 ;;
        telegram)
            # The signed-out intro: a pager over an animated (GLSurfaceView) logo. Not an F-Droid
            # app: its base APK and splits go in target/apks/user/telegram/.
            axis=x run telegram target/apks/user/telegram org.telegram.messenger "$W" 400 40 380 ;;
        fossify-files)
            # 300 entries in internal storage (a RecyclerView of folders and files).
            populate=fossify run fossify-files "$apks/org.fossify.filemanager_16.apk" \
                org.fossify.filemanager "$W" 210 160 800 ;;
        fossify-settings)
            # Settings: a long NestedScrollView of rows (most of them off screen). Wheel only: a
            # drag needs ScrollFeedbackProvider.createProvider (not implemented yet).
            warmdrags=0 measdrags=0 run fossify-settings "$apks/org.fossify.filemanager_16.apk" \
                org.fossify.filemanager "$W
click 377 32
wait 1500
click 215 176
wait 2500" 210 160 860 ;;
        libresudoku)
            # App language: a LazyColumn of languages.
            run libresudoku "$apks/com.kaajjo.libresudoku_22.apk" com.kaajjo.libresudoku "$W
click 209 705
wait 2500" 210 300 880 ;;
        readyou)
            # Agree, then the Unread list: a LazyColumn of articles with images. First launch
            # fetches the app's default feed (GitHub releases) over the network.
            run readyou "$apks/me.ash.reader_47.apk" me.ash.reader "$W
click 348 856
wait 6000
click 200 225
wait 3000" 210 200 820 ;;
        files-nav)
            # Open a folder of the 300-entry listing and go back.
            populate=fossify nav="210 200" run files-nav "$apks/org.fossify.filemanager_16.apk" \
                org.fossify.filemanager "$W" 0 0 0 ;;
        settings-nav)
            # The settings activity from the overflow menu, and back.
            nav="377 32
wait 1200
click 215 176" run settings-nav "$apks/org.fossify.filemanager_16.apk" \
                org.fossify.filemanager "$W" 0 0 0 ;;
        readyou-nav)
            # Search from the Unread list (see readyou), and back.
            nav="391 32" run readyou-nav "$apks/me.ash.reader_47.apk" me.ash.reader "$W
click 348 856
wait 6000
click 200 225
wait 3000" 0 0 0 ;;
        *) echo "unknown app $app" >&2; exit 2 ;;
    esac
done
