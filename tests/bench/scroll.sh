#!/bin/sh
# Steady-state scroll benchmark (not part of the gate). Each app runs live in a headless cage
# through tools/wl-inject (release build, density 1), is brought to a scrolling list, warmed up
# with one pass of the gesture pattern, then measured over two segments bounded by F12 marks
# (the framework swallows F12 while -Ddroiduin.framestats is set):
#   drag: touch-style drags up and down the list, each released into a fling (Compose ignores
#         mouse drags, PointerType.Mouse, so Compose apps only scroll in the wheel segment);
#   wheel: bursts of mouse-wheel notches 16 ms apart.
# Prints per segment: main-thread ms per frame (input dispatch + animation + layout + record +
# submit), render-thread replay+present ms, frame-to-frame intervals and missed frames, main
# thread allocation, and the GC log's pause total.
#
#   tests/bench/scroll.sh [--renderer pixman|gles2] [--hidpi] [--jfr] [--debug] [app...]
#
# --hidpi runs at output scale 2 (840x1800 px, density 2, the same 420x900 dp layout) instead of
# 420x900 px at density 1.
# Apps: lists (tests/apks/lists), fossify-files, libresudoku, readyou (APKs from
# target/apks/compat/, see tests/compat/survey.sh; missing ones are skipped). --renderer gles2
# runs cage on the GPU, where droiduin picks Vulkan. --jfr also records a JFR profile
# (target/bench/scroll/<app>/run.jfr). Outputs under target/bench/scroll/<app>/.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
renderer=pixman
jfr=
hidpi=
profile=release
while [ $# -gt 0 ]; do
    case $1 in
        --renderer) renderer=$2; shift 2 ;;
        --jfr) jfr=1; shift ;;
        --debug) profile=debug; shift ;;
        --hidpi) hidpi=1; shift ;;
        *) break ;;
    esac
done
apps=${*:-lists fossify-files libresudoku readyou}
apks=target/apks/compat
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
if [ "$profile" = release ]; then
    cargo build -q --release -p droiduin -p wl-inject
else
    cargo build -q -p droiduin -p wl-inject
fi
bin=target/$profile
base=target/bench/scroll
mkdir -p "$base"
export XDG_DATA_HOME=$PWD/$base/xdg

# gestures <x> <top> <bottom> <rounds>: drags (released into flings) and wheel bursts.
drags() {
    i=0
    while [ "$i" -lt "$4" ]; do
        printf 'drag %s %s %s %s 250\nwait 700\n' "$1" "$3" "$1" "$2"
        printf 'drag %s %s %s %s 250\nwait 700\n' "$1" "$2" "$1" "$3"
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

# run <name> <apk> <pkg> <setup steps> <x> <top> <bottom>
run() {
    dir=$base/$1
    if [ ! -f "$2" ]; then
        echo "skip: $1 (no $2)"
        return 0
    fi
    rm -rf "$dir" && mkdir -p "$dir"
    export DROIDUIN_ROOT=$PWD/$dir/prefix
    "$bin/droiduin" install --framework target/framework "$2" > "$dir/install.log" 2>&1 || {
        echo "FAIL: $1 install" >&2
        tail -n 20 "$dir/install.log" >&2
        return 1
    }
    if [ "${populate:-}" = fossify ]; then
        m=$dir/prefix/data/media/0
        for i in $(seq -w 1 150); do
            mkdir -p "$m/Folder $i"
            echo note > "$m/note-$i.txt"
        done
    fi
    {
        printf '%s\nscreenshot %s\n' "$4" "$PWD/$dir/setup.png"
        drags "$5" "$6" "$7" 2
        wheel "$5" "$(( ($6 + $7) / 2 ))" 1
        printf 'wait 500\nkey F12\n'
        drags "$5" "$6" "$7" 5
        printf 'wait 500\nkey F12\n'
        wheel "$5" "$(( ($6 + $7) / 2 ))" 4
        printf 'wait 500\nkey F12\nwait 300\n'
    } > "$dir/steps.dp"
    if [ -n "$hidpi" ]; then
        size="--size 840x1800 --scale 2"
        density=
        # Pointer coordinates are output px: twice the dp ones.
        awk '$1 == "click" || $1 == "move" { $2 *= 2; $3 *= 2 }
            $1 == "drag" { $2 *= 2; $3 *= 2; $4 *= 2; $5 *= 2 }
            $1 == "scroll" { $2 *= 2; $3 *= 2 } { print }' "$dir/steps.dp" > "$dir/steps"
    else
        size="--size 420x900"
        density=-J-Ddroiduin.density=1
        cp "$dir/steps.dp" "$dir/steps"
    fi
    flags=
    [ -z "$jfr" ] || flags="-J-XX:StartFlightRecording=filename=$PWD/$dir/run.jfr,settings=profile"
    stats=$PWD/$dir/frames.txt
    set +e
    # shellcheck disable=SC2086
    DROIDUIN_FRAMESTATS=$stats.render timeout -k 5 300 "$bin/wl-inject" --renderer "$renderer" \
        $size --log "$dir/live.log" --script "$dir/steps" 2> "$dir/steps.log" -- \
        "$bin/droiduin" run --framework target/framework $density \
        "-J-Ddroiduin.framestats=$stats" "-J-Xlog:gc:file=$PWD/$dir/gc.log" $flags ${extra:-} "$3"
    status=$?
    set -e
    # The app keeps running after the script: stop it (wl-inject ends cage and its clients).
    if [ ! -f "$stats" ]; then
        echo "FAIL: $1 ($status): no frame stats; log $dir/live.log" >&2
        grep -v '\[INFO\]' "$dir/live.log" | tail -n 30 >&2
        return 1
    fi
    cat "$stats.render" >> "$stats" 2>/dev/null || true
    echo "$1 ($renderer${hidpi:+ hidpi}, $(grep -o 'renderer [A-Za-z]* on [^(]*' "$dir/live.log" | head -n 1)):"
    java tests/bench/FrameReport.java "$stats" drag wheel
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
        fossify-files)
            # 300 entries in internal storage (a RecyclerView of folders and files).
            populate=fossify run fossify-files "$apks/org.fossify.filemanager_16.apk" \
                org.fossify.filemanager "$W" 210 160 800 ;;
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
        *) echo "unknown app $app" >&2; exit 2 ;;
    esac
done
