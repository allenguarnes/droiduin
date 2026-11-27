#!/bin/sh
# Native memory churn benchmark (not part of the gate): what malloc holds while an app plays
# a feed of videos and churns images on many threads for minutes, as a media app's main
# process does. Runs the codec test app's PlaybackActivity live in a headless cage through
# tools/wl-inject (release build): a 1080x1920 video playing into a TextureView, preloaded
# decoders replaced each second, and threads that allocate and free bitmaps of thumbnail to
# photo size and direct buffers (their live bitmaps swing between 15 and 75 MB every 8 s).
# The app first launches until its AOT cache exists, then runs --runs times for --seconds
# each with -Ddroiduin.native_stats=5 and the JVM's native memory tracking.
# Prints one TSV row per run, then the median of the runs. Per run, medians over its
# statistics lines after the first 30 s (MB): rss, anon; malloc's arenas (what they hold from
# the kernel), their resident part, blocks with own mappings, bytes in use, free kept and its
# resident part; bitmaps; the JVM's malloc; the rest in use; anonymous memory outside malloc;
# then the highest rss, the video's frames shown and dropped, the process's CPU (% of one
# core) and the mean release-to-view latency (us).
#
#   tests/bench/churn.sh [--runs N] [--seconds S] [--threads N] [--preloads N] [--renderer pixman|gles2] [--trim]
#
# --trim adds -Ddroiduin.native_stats_trim=1 (a collection and a malloc_trim after each
# line, logged with what each gave back; it changes the memory behavior measured).
# JFLAGS adds launcher options to every launch (e.g. JFLAGS=-J-XX:TrimNativeHeapInterval=1000),
# and MEMENV environment assignments for the app (e.g. MEMENV=MALLOC_ARENA_MAX=2).
# Outputs under target/bench/churn/ (run-<n>.log has every statistics line).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
runs=3 seconds=240 threads=12 preloads=3 renderer=pixman trim=
while [ $# -gt 0 ]; do
    case $1 in
        --runs) runs=$2; shift 2 ;;
        --seconds) seconds=$2; shift 2 ;;
        --threads) threads=$2; shift 2 ;;
        --preloads) preloads=$2; shift 2 ;;
        --renderer) renderer=$2; shift 2 ;;
        --trim) trim=-J-Ddroiduin.native_stats_trim=1; shift ;;
        *) echo "usage: $0 [--runs N] [--seconds S] [--threads N] [--preloads N] [--renderer pixman|gles2] [--trim]" >&2; exit 2 ;;
    esac
done
command -v ffmpeg > /dev/null || { echo "skip: churn (no ffmpeg CLI to generate fixtures)"; exit 0; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/build.sh --release -p droiduin -p wl-inject
bin=$PWD/target/release
dir=target/bench/churn
rm -rf "$dir" && mkdir -p "$dir/assets"
# The portrait videos of tests/framework/codec.sh (H.264 only: every FFmpeg has it).
for size in 720x1280 1080x1920; do
    ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=$size:r=30:d=2" -c:v libx264 \
        -preset veryfast -pix_fmt yuv420p "$dir/assets/surf-avc-$size.mp4"
done
sh tests/apks/codec/build.sh "$dir/assets" > /dev/null
apk=tests/apks/codec/build/codec.apk
export DROIDUIN_ROOT=$PWD/$dir/prefix XDG_DATA_HOME=$PWD/$dir/xdg
"$bin/droiduin" install --framework target/framework "$apk" > "$dir/install.log" 2>&1 || {
    echo "FAIL: install" >&2; tail -n 5 "$dir/install.log" >&2; exit 1; }
pkg=com.example.codec
printf 'wait-log "^D/Playback: done" %s\nwait-exit 20000\n' $(( (seconds + 60) * 1000 )) > "$dir/steps"

# play <log> <seconds>: one run of the workload.
play() {
    # shellcheck disable=SC2086
    timeout -k 10 $(( $2 + 120 )) "$bin/wl-inject" --renderer "$renderer" --size 540x960 \
        --log "$1" --script "$dir/steps" 2> "$dir/steps.log" -- env ${MEMENV:-} \
        "$bin/droiduin" run --framework target/framework -J-Ddroiduin.density=1 \
        "-J-Dplayback.seconds=$2" "-J-Dplayback.preloads=$preloads" \
        "-J-Dplayback.churn=$threads" -J-Ddroiduin.native_stats=5 \
        -J-XX:NativeMemoryTracking=summary $trim ${JFLAGS:-} "$pkg" \
        --component .PlaybackActivity || echo "W: run failed; log $1" >&2
}

# Warm: launch until the AOT cache exists (the detached creation removes the training data
# once done and holds the lock meanwhile).
for warm in 1 2 3; do
    play "$dir/warm-$warm.log" 8
    i=0
    while [ -e "$dir/prefix/data/app/$pkg/aot.aotconf" ] && [ $i -lt 600 ]; do
        sleep 0.2
        i=$((i + 1))
    done
    timeout 120 flock "$dir/prefix/data/app/$pkg/aot.lock" true 2> /dev/null || true
    grep -q "recording the AOT cache\|no AOT cache yet" "$dir/warm-$warm.log" || break
done

printf 'run\trss\tanon\tarenas\tarenas_res\tmmapped\tin_use\tfree_kept\tfree_res\tbitmaps\tjvm_malloc\trest\toutside\trss_max\tshown\tdropped\tcpu_pct\tlatency_us\n'
n=1
while [ "$n" -le "$runs" ]; do
    log=$dir/run-$n.log
    play "$log" "$seconds"
    grep -q '(AOT cache)' "$log" || echo "W: run $n: no AOT cache" >&2
    summary=$(grep -m1 '^D/Playback: summary' "$log" || true)
    field() { echo "$summary" | sed -n "s/.* $1=\([-0-9]*\).*/\1/p"; }
    # Statistics lines after the first 30 s (6 lines), each figure's median.
    grep -o 'native memory: rss .*' "$log" | tail -n +7 | sed 's/[(),:|+]/ /g' | awk -v run="$n" '
        function med(a, n,   i, j, t) {
            for (i = 1; i <= n; i++) for (j = i + 1; j <= n; j++) if (a[j] < a[i]) { t = a[i]; a[i] = a[j]; a[j] = t }
            return a[int((n + 1) / 2)] }
        # after(word, nth): the number following the nth occurrence of word on the line.
        function after(word, nth,   i, c) {
            for (i = 1; i < NF; i++) if ($i == word && ++c == nth) return $(i + 1) + 0
            return -1 }
        { k++
          rss[k] = after("rss", 1); anon[k] = after("anon", 1); ar[k] = after("arenas", 1)
          ares[k] = after("resident", 1); mm[k] = after("mmapped", 1); use[k] = after("use", 1)
          fr[k] = after("kept", 1); fres[k] = after("resident", 2); bm[k] = after("bitmaps", 1)
          jvm[k] = after("jvm", 1); rest[k] = after("rest", 1); out[k] = after("malloc", 2)
          if (rss[k] > max) max = rss[k] }
        END { if (!k) exit 1
          printf "%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d", run, med(rss, k), med(anon, k),
              med(ar, k), med(ares, k), med(mm, k), med(use, k), med(fr, k), med(fres, k), med(bm, k),
              med(jvm, k), med(rest, k), med(out, k), max }' ||
        { echo "FAIL: run $n: no statistics; log $log" >&2; n=$((n + 1)); continue; }
    printf '\t%s\t%s\t%s\t%s\n' "$(field shown)" "$(field dropped)" "$(field cpuPct)" "$(field latencyMeanUs)"
    n=$((n + 1))
done | awk -F'\t' -v OFS='\t' '
    { print; fflush() }
    $1 ~ /^[0-9]+$/ { c++; for (i = 2; i <= NF; i++) v[i, c] = $i; nf = NF }
    END {
        if (c < 2) exit
        line = "median"
        for (i = 2; i <= nf; i++) {
            for (a = 1; a <= c; a++) s[a] = v[i, a]
            for (a = 1; a <= c; a++) for (b = a + 1; b <= c; b++) if (s[b] + 0 < s[a] + 0) { t = s[a]; s[a] = s[b]; s[b] = t }
            line = line OFS s[int((c + 1) / 2)]
        }
        print line
    }'
