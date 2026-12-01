#!/bin/sh
# Memory benchmark (not part of the gate): installs each app into a fresh prefix under
# target/bench/memory/ (or --out), launches it until its AOT cache exists (what every launch after the
# first sees: each warm launch is stopped, which writes the training data, and the detached
# creation is waited for; a measured run without the cache prints a warning, since its memory
# differs by up to ~100 MB), then measures settled launches: headless (-Ddroiduin.headless=1 with a snapshot
# that never settles, so the window keeps drawing) or --live (a headless cage through
# tools/wl-inject, 540x960, real rendering; --gpu runs cage on the GPU, where droiduin picks
# Vulkan, else pixman and raster). After the first frame (headless: Resumed),
# --use (drags and wheel scrolls at the window centre, live only) and --hide (live only: the
# compositor's output is turned off, so the window is hidden and its Activities stop, as for a
# minimized app), it waits --settle seconds
# and prints one TSV row per run, then the median of the runs:
#   RSS, PSS, anonymous and file-backed memory (smaps_rollup), the RSS of the Java heap's
#   mappings, the AOT cache, libjvm, GPU driver libraries, fonts and other anonymous memory
#   (smaps grouped by mapping), the AOT cache's anonymous part (the pages the VM wrote to; the
#   rest is page cache, shared by the app's processes and reclaimable), the app's translated
#   jars and its APKs (file pages of data/app/<pkg>/*.jar and *.apk), the Java heap
#   committed and used (GC.heap_info), the metaspace committed and used and the classes
#   loaded, all and from the AOT cache (VM.metaspace), threads, and the launch-to-first-frame time (live).
# All sizes are MB. --nmt adds the JVM's native memory summary (VM.native_memory), its
# annotated memory map (System.map: which VM subsystem owns each mapping, and how much of it
# is resident) and
# --histo a class histogram, both as files beside the run's smaps breakdown
# (<out>/<app>/<mode>-<n>.*, with the thread names counted in .threads; for the
# split of a saved .smaps by kind of mapping see tests/bench/smaps-report.py); --nmt also
# changes the AOT cache's key, so it warms its own cache. --out DIR puts the prefixes and
# results under DIR/<app> instead of target/bench/memory/<app> (relative to the repository
# root; keep it under target/), so two runs at once of the same app don't wipe each other's.
#
#   tests/bench/memory.sh [--live|--gpu] [--use] [--hide] [--runs N] [--settle S] [--nmt] [--histo] [--out DIR] <apk|pkg|calc>...
#
# A package name runs target/apks/compat/<pkg>_*.apk (see tests/compat/survey.sh); calc builds
# tests/apks/calc. JFLAGS adds launcher options to every launch (e.g. JFLAGS=-J-Xms16m), and
# MEMENV environment assignments for the app (e.g. MEMENV=MALLOC_ARENA_MAX=2).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
live= gpu= use= hide= nmt= histo= runs=3 settle=12 base=target/bench/memory
while [ $# -gt 0 ]; do
    case $1 in
        --live) live=1; shift ;;
        --use) use=1; shift ;;
        --hide) hide=1; shift ;;
        --gpu) live=1 gpu=1; shift ;;
        --nmt) nmt=1; shift ;;
        --histo) histo=1; shift ;;
        --runs) runs=$2; shift 2 ;;
        --settle) settle=$2; shift 2 ;;
        --out) base=$2; shift 2 ;;
        *) break ;;
    esac
done
[ $# -gt 0 ] || { echo "usage: $0 [--live|--gpu] [--use] [--hide] [--runs N] [--settle S] [--nmt] [--histo] [--out DIR] <apk|pkg|calc>..." >&2; exit 2; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/build.sh --release -p droiduin -p wl-inject
bin=$PWD/target/release
case $base in /*) ;; *) base=$PWD/$base ;; esac
mode=headless
renderer=pixman
[ -n "$live" ] && mode=live
[ -n "$gpu" ] && mode=gpu renderer=gles2
[ -n "$use" ] && mode=$mode-use
[ -n "$hide" ] && mode=$mode-hidden
flags="${JFLAGS:-}"
[ -n "$nmt" ] && flags="$flags -J-XX:NativeMemoryTracking=summary"

# jvm_of <pid>: the descendant of <pid> that runs the VM (libjvm mapped, most threads).
jvm_of() {
    best= most=0
    for p in $(ps -e -o pid=,ppid= | awk -v root="$1" '
        { parent[$1] = $2 } END {
            for (p in parent) { q = p; while (q in parent && q != root) q = parent[q]; if (q == root) print p }
        }'); do
        grep -q libjvm "/proc/$p/maps" 2> /dev/null || continue
        n=$(ls "/proc/$p/task" 2> /dev/null | wc -l)
        [ "$n" -gt "$most" ] && best=$p most=$n
    done
    echo "$best"
}

# launch <dir> <pkg> <log> <hold ms>: starts the app in the background ($launched: its pid).
# Headless it runs until stopped; live, the steps end it after <hold ms>.
launch() {
    if [ -n "$live" ]; then
        {
            echo 'wait-log "^I/Window: First frame on screen" 60000'
            if [ -n "$use" ]; then
                for _ in 1 2 3 4; do
                    printf 'drag 270 800 270 200 300\nwait 700\ndrag 270 200 270 800 300\nwait 700\n'
                done
                for d in 1 1 1 1 1 1 1 1 -1 -1 -1 -1 -1 -1 -1 -1; do
                    printf 'scroll 270 480 0 %s\nwait 30\n' "$d"
                done
            fi
            echo "screenshot $1/ready.png"
            [ -n "$hide" ] && echo 'output off'
            printf 'wait %s\nkey Escape\nwait 1000\nkey Escape\nwait 1000\nkey Escape\nwait-exit 20000\n' "$4"
        } > "$1/steps"
        rm -f "$1/ready.png"
        # shellcheck disable=SC2086
        timeout -k 5 300 "$bin/wl-inject" --renderer "$renderer" --size 540x960 --log "$3" --script "$1/steps" \
            2> "$1/steps.log" -- env ${MEMENV:-} "$bin/droiduin" run --framework target/framework \
            $flags "$2" &
    else
        # shellcheck disable=SC2086
        timeout -k 5 300 env ${MEMENV:-} "$bin/droiduin" run --framework target/framework \
            -J-Ddroiduin.headless=1 "-J-Ddroiduin.snapshot=$1/snapshot.png" \
            -J-Ddroiduin.snapshot_settle_ms=600000 -J-Ddroiduin.snapshot_max_ms=600000 \
            $flags "$2" > "$3" 2>&1 &
    fi
    launched=$!
}

# ready <dir> <log>: waits until the app is up (live: past the steps before the hold).
ready() {
    i=0
    while [ $i -lt 600 ]; do
        if [ -n "$live" ]; then [ -f "$1/ready.png" ] && return 0
        else grep -q '^I/Launcher: Resumed' "$2" && return 0; fi
        kill -0 "$launched" 2> /dev/null || return 1
        sleep 0.1
        i=$((i + 1))
    done
    return 1
}

# measure <pid> <out prefix>: prints the row's values and writes the breakdown files.
# Memory first: attaching jcmd starts a thread and a class histogram runs a full GC.
measure() {
    cat "/proc/$1/smaps" > "$2.smaps"
    cat "/proc/$1/smaps_rollup" > "$2.rollup"
    threads=$(awk '/^Threads:/ { print $2 }' "/proc/$1/status")
    cat "/proc/$1"/task/*/comm 2> /dev/null | sed 's/[-#]*[0-9][0-9]*$//' | sort | uniq -c | sort -rn > "$2.threads"
    heap=$(timeout 15 jcmd "$1" GC.heap_info 2> /dev/null || true)
    echo "$heap" > "$2.heap"
    [ -n "$nmt" ] && timeout 15 jcmd "$1" VM.native_memory summary > "$2.nmt" 2>&1
    # Every mapping with its resident size and the VM subsystem that owns it.
    [ -n "$nmt" ] && timeout 15 jcmd "$1" System.map > "$2.map" 2>&1
    [ -n "$histo" ] && timeout 30 jcmd "$1" GC.class_histogram > "$2.histo" 2>&1
    range=$(echo "$heap" | grep -m1 -o '\[0x[0-9a-f]*, 0x[0-9a-f]*)' | tr -d '[),' || true)
    # Per mapping: the Java heap (anonymous inside its range), the AOT cache, libjvm, GPU
    # drivers, fonts, other anonymous memory (malloc, stacks, metaspace, code cache), files.
    awk -v range="$range" '
        function hex(s,   i, c, v) { v = 0; s = tolower(s); sub(/^0x/, "", s)
            for (i = 1; i <= length(s); i++) { c = index("0123456789abcdef", substr(s, i, 1)) - 1; v = v * 16 + c }
            return v }
        BEGIN { split(range, r, " "); lo = hex(r[1]); hi = hex(r[2]) }
        /^[0-9a-f]+-[0-9a-f]+ / {
            split($1, a, "-"); start = hex(a[1]); path = $6
            if (path == "") cat = (start >= lo && start < hi) ? "javaheap" : "anon"
            else if (path ~ /\.aot$/) cat = "aot"
            else if (path ~ /libjvm/) cat = "libjvm"
            else if (path ~ /nvidia|libGLX|libEGL|libvulkan|libdrm|dri\/|libgbm|radeon|amdgpu|mesa/) cat = "driver"
            else if (path ~ /\.(ttf|otf|ttc)$/) cat = "fonts"
            else if (path ~ /\/data\/app\/.*\.jar$/) cat = "jar"
            else if (path ~ /\/data\/app\/.*\.apk$/) cat = "apk"
            else if (path ~ /^\[/) cat = "anon"
            else cat = "files"
            next
        }
        /^Rss:/ { rss[cat] += $2 }
        /^Anonymous:/ && cat == "aot" { aotanon += $2 }
        END { printf "%.0f\t%.0f\t%.0f\t%.0f\t%.0f\t%.0f\t%.0f\t%.0f\t%.0f", rss["javaheap"] / 1024, rss["aot"] / 1024,
                  aotanon / 1024, rss["libjvm"] / 1024, rss["driver"] / 1024, rss["fonts"] / 1024, rss["anon"] / 1024,
                  rss["jar"] / 1024, rss["apk"] / 1024 }
    ' "$2.smaps" > "$2.cats"
    roll=$(awk '/^(Rss|Pss|Anonymous):/ { v[$1] = $2 } /^Pss_File:/ { f = $2 }
        END { printf "%.0f\t%.0f\t%.0f\t%.0f", v["Rss:"] / 1024, v["Pss:"] / 1024, v["Anonymous:"] / 1024, f / 1024 }' \
        "$2.rollup")
    hc=$(echo "$heap" | grep -m1 -o 'committed [0-9]*K, used [0-9]*K' |
        awk '{ gsub(/[K,]/, ""); printf "%.0f\t%.0f", $2 / 1024, $4 / 1024 }')
    # Metaspace: the metadata of the classes outside the AOT cache (its classes' is mapped),
    # and the loaded classes, all and from the cache.
    meta=$(timeout 15 jcmd "$1" VM.metaspace 2> /dev/null || true)
    echo "$meta" > "$2.meta"
    ms=$(echo "$meta" | awk '
        /^Metaspace *used/ { gsub(/[K,]/, ""); c = $5 / 1024; u = $3 / 1024 }
        /^Total Usage/ { n = $(NF - 3); s = $(NF - 1); gsub(/\(/, "", s) }
        END { printf "%.0f\t%.0f\t%s\t%s", c, u, n, s }')
    printf '%s\t%s\t%s\t%s\t%s' "$roll" "$(cat "$2.cats")" "${hc:-	}" "${ms:-			}" "$threads"
}

printf 'app\tmode\trun\tfirst_ms\trss\tpss\tanon\tpss_file\tjavaheap_rss\taot_rss\taot_anon\tlibjvm_rss\tdriver_rss\tfonts_rss\tother_anon_rss\tjar_rss\tapk_rss\theap_committed\theap_used\tmeta_committed\tmeta_used\tclasses\tshared_classes\tthreads\n'
for target in "$@"; do
    case $target in
        calc) sh tests/apks/calc/build.sh > /dev/null; apk=tests/apks/calc/build/calc.apk ;;
        *.apk) apk=$target ;;
        *) apk=$(ls target/apks/compat/"$target"_*.apk 2> /dev/null | tail -n 1) ;;
    esac
    [ -f "$apk" ] || { echo "skip: $target (no APK)" >&2; continue; }
    name=$(basename "$apk" .apk)
    dir=$base/$name
    rm -rf "$dir" && mkdir -p "$dir"
    export DROIDUIN_ROOT=$dir/prefix XDG_DATA_HOME=$dir/xdg
    "$bin/droiduin" install --framework target/framework "$apk" > "$dir/install.log" 2>&1 || {
        echo "FAIL: $name install" >&2; tail -n 5 "$dir/install.log" >&2; continue; }
    pkg=$(sed -n 's/^Installed \([^ ]*\) .*/\1/p' "$dir/install.log")
    # Warm: launch until the app's AOT cache exists, waiting for its creation each time.
    # Stopping ends the VM through its exit work, which writes the training data.
    for _ in 1 2 3 4; do
        launch "$dir" "$pkg" "$dir/warm.log" 30000
        ready "$dir" "$dir/warm.log" && sleep 3
        DROIDUIN_ROOT=$dir/prefix "$bin/droiduin" stop "$pkg" > /dev/null 2>&1 || true
        wait "$launched" 2> /dev/null || true
        # The detached creation removes the training data once done (bounded: it may fail).
        i=0
        while [ -e "$dir/prefix/data/app/$pkg/aot.aotconf" ] && [ $i -lt 600 ]; do
            sleep 0.2
            i=$((i + 1))
        done
        timeout 120 flock "$dir/prefix/data/app/$pkg/aot.lock" true 2> /dev/null || true
        grep -q "recording the AOT cache\|no AOT cache yet" "$dir/warm.log" || break
    done
    hold=$(( (settle + 20) * 1000 ))
    n=1
    while [ $n -le "$runs" ]; do
        log=$dir/$mode-$n.log
        launch "$dir" "$pkg" "$log" "$hold"
        if ready "$dir" "$log"; then
            sleep "$settle"
            grep -q '(AOT cache)' "$log" || echo "W: $name run $n: no AOT cache" >&2
            first=$(grep -m1 -o 'First frame on screen [0-9]*' "$log" | awk '{ print $NF }')
            pid=$(jvm_of "$launched")
            if [ -n "$pid" ]; then
                printf '%s\t%s\t%s\t%s\t%s\n' "$name" "$mode" "$n" "${first:--}" "$(measure "$pid" "$dir/$mode-$n")"
            else
                echo "FAIL: $name run $n: no VM process" >&2
            fi
        else
            echo "FAIL: $name run $n: not ready; log $log" >&2
        fi
        DROIDUIN_ROOT=$dir/prefix "$bin/droiduin" stop "$pkg" > /dev/null 2>&1 || true
        wait "$launched" 2> /dev/null || true
        n=$((n + 1))
    done
done | awk -F'\t' -v OFS='\t' '
    { print; fflush() }
    $3 ~ /^[0-9]+$/ { key = $1 OFS $2; if (!(key in cnt)) order[++k] = key
        cnt[key]++; for (i = 4; i <= NF; i++) v[key, i, cnt[key]] = $i; nf[key] = NF }
    END {
        for (j = 1; j <= k; j++) { key = order[j]; c = cnt[key]; if (c < 2) continue
            line = key OFS "median"
            for (i = 4; i <= nf[key]; i++) {
                for (a = 1; a <= c; a++) s[a] = v[key, i, a]
                for (a = 1; a <= c; a++) for (b = a + 1; b <= c; b++) if (s[b] + 0 < s[a] + 0) { t = s[a]; s[a] = s[b]; s[b] = t }
                line = line OFS s[int((c + 1) / 2)]
            }
            print line
        }
    }'
