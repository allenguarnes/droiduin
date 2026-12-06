#!/bin/sh
# Launch benchmark (not part of the gate): installs each app into a fresh prefix under
# target/bench/startup/, then launches it --runs times live in a headless cage
# (tools/wl-inject, 540x960 or --size WxH at output scale 1 or --scale S; --gpu runs cage on
# the GPU, where droiduin picks Vulkan, else pixman and raster) and prints one TSV row per
# launch, then min, p25 and median per app and variant:
#   first_ms    launch to the first frame on screen (I/Window: First frame on screen)
#   resumed_ms  Launcher.main to the launcher activity resumed (I/Launcher: Resumed)
#   jvm_ms      the VM's creation (I/droiduin: JVM start)
#   gpu_ms      the GPU renderer's setup (I/droiduin: renderer ... (init N ms)), off the
#               first frame's path
# Warm (default): launched until the app's AOT cache exists first (as tests/bench/memory.sh),
# what every launch after the second sees. --cold removes the cache and the note of a first run
# before each launch: the first launch after an install (which already translated the app),
# which maps the framework's shared base archive (built beforehand). --second removes only the
# cache: the launch that records it.
#
# Variants run interleaved, launch by launch, so a loaded machine slows them alike:
# --variant NAME=DIR[,FRAMEWORK] (repeatable) takes droiduin and wl-inject from DIR and the
# framework from FRAMEWORK (default target/framework); each variant installs into its own
# prefix. Without one, the release build is variant "current".
#
#   tests/bench/startup.sh [--gpu] [--cold|--second] [--runs N] [--size WxH] [--scale S]
#                          [--variant NAME=DIR[,FW]]... <apk|pkg|calc>...
#
# A package name runs target/apks/compat/<pkg>_*.apk (see tests/compat/survey.sh), a directory
# (ending in /) installs its APKs together (a base APK and its splits); calc builds
# tests/apks/calc. Medians swing on a loaded machine; min and p25 show the unloaded cost.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
renderer=pixman cold= runs=5 variants= size=540x960 scale=1
while [ $# -gt 0 ]; do
    case $1 in
        --gpu) renderer=gles2; shift ;;
        --cold) cold=1; shift ;;
        --second) cold=2; shift ;;
        --runs) runs=$2; shift 2 ;;
        --size) size=$2; shift 2 ;;
        --scale) scale=$2; shift 2 ;;
        --variant) variants="$variants $2"; shift 2 ;;
        *) break ;;
    esac
done
[ $# -gt 0 ] || { echo "usage: $0 [--gpu] [--cold|--second] [--runs N] [--size WxH] [--scale S] [--variant NAME=DIR[,FW]]... <apk|pkg|calc>..." >&2; exit 2; }
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
if [ -z "$variants" ]; then
    sh tests/build.sh --release -p droiduin -p wl-inject
    variants="current=$PWD/target/release"
fi
base=$PWD/target/bench/startup
mode=warm
[ "$cold" = 1 ] && mode=cold
[ "$cold" = 2 ] && mode=second

# launch <bin> <fw> <dir> <pkg> <log>: one launch, ended once its first frame is on screen.
# An app that stays after the Escapes (many keep their first activity) ends with the
# compositor, its connection lost, which exits the VM normally (the recording is kept).
launch() {
    printf 'wait-log "^I/Window: First frame on screen" 60000\nwait 1000\nkey Escape\nwait 500\nkey Escape\nwait-exit 3000\n' > "$3/steps"
    timeout -k 5 120 env DROIDUIN_ROOT="$3/prefix" XDG_DATA_HOME="$3/xdg" "$1/wl-inject" \
        --renderer "$renderer" --size "$size" --scale "$scale" --log "$5" --script "$3/steps" \
        -- "$1/droiduin" run --framework "$2" "$4" > /dev/null 2>&1 || true
    DROIDUIN_ROOT="$3/prefix" "$1/droiduin" stop "$4" > /dev/null 2>&1 || true
    # The detached cache creation removes the training data once done (bounded: it may fail).
    i=0
    while [ -e "$3/prefix/data/app/$4/aot.aotconf" ] && [ $i -lt 600 ]; do
        sleep 0.2
        i=$((i + 1))
    done
    timeout 120 flock "$3/prefix/data/app/$4/aot.lock" true 2> /dev/null || true
}

# each <fn> <name> <apk>: calls <fn> <bin> <fw> <dir> <pkg> for every variant.
each() {
    for v in $variants; do
        vn=${v%%=*} rest=${v#*=}
        bin=${rest%%,*} fw=target/framework
        case $rest in *,*) fw=${rest#*,} ;; esac
        "$1" "$bin" "$fw" "$base/$vn/$2" "$(cat "$base/$vn/$2/pkg")" "$vn"
    done
}

printf 'app\tvariant\tmode\trun\tfirst_ms\tresumed_ms\tjvm_ms\tgpu_ms\n'
for target in "$@"; do
    case $target in
        calc) sh tests/apks/calc/build.sh > /dev/null; apk=tests/apks/calc/build/calc.apk ;;
        *.apk) apk=$target ;;
        */) apk=${target%/} ;;
        *) apk=$(ls target/apks/compat/"$target"_*.apk 2> /dev/null | tail -n 1) ;;
    esac
    [ -e "$apk" ] || { echo "skip: $target (no APK)" >&2; continue; }
    name=$(basename "$apk" .apk)
    # A directory: a base APK and its splits.
    apks=$apk
    [ -d "$apk" ] && apks=$(ls "$apk"/*.apk)
    ok=1
    for v in $variants; do
        vn=${v%%=*} rest=${v#*=}
        bin=${rest%%,*} fw=target/framework
        case $rest in *,*) fw=${rest#*,} ;; esac
        dir=$base/$vn/$name
        rm -rf "$dir" && mkdir -p "$dir"
        # shellcheck disable=SC2086
        DROIDUIN_ROOT="$dir/prefix" XDG_DATA_HOME="$dir/xdg" "$bin/droiduin" install \
            --framework "$fw" $apks > "$dir/install.log" 2>&1 || {
            echo "FAIL: $name install ($vn)" >&2; tail -n 5 "$dir/install.log" >&2; ok=; }
        sed -n 's/^Installed \([^ ]*\) .*/\1/p' "$dir/install.log" > "$dir/pkg"
    done
    [ -n "$ok" ] || continue
    warm() {
        for _ in 1 2 3 4; do
            launch "$1" "$2" "$3" "$4" "$3/warm.log"
            grep -q "recording the AOT cache\|no AOT cache yet" "$3/warm.log" || break
        done
    }
    [ "$cold" = 1 ] || each warm "$name"
    # The shared base archive of each variant's framework (a binary without it fails here).
    base() {
        timeout 120 "$1/droiduin" aot-base "${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}" \
            "$2" > /dev/null 2>&1 || true
    }
    [ -z "$cold" ] || each base "$name"
    n=1
    while [ $n -le "$runs" ]; do
        one() {
            [ -z "$cold" ] || rm -f "$3/prefix/data/app/$4"/aot-*.aot
            [ "$cold" != 1 ] || rm -f "$3/prefix/data/app/$4"/aot.first
            log=$3/$mode-$n.log
            launch "$1" "$2" "$3" "$4" "$log"
            [ -n "$cold" ] || grep -q '(AOT cache)' "$log" || echo "W: $name $5 run $n: no AOT cache" >&2
            first=$(grep -m1 -o 'First frame on screen [0-9]*' "$log" | awk '{ print $NF }')
            resumed=$(grep -m1 -o '^I/Launcher: Resumed .* in [0-9]* ms' "$log" | awk '{ print $(NF - 1) }')
            jvm=$(grep -m1 -o 'JVM start [0-9]*' "$log" | awk '{ print $NF }')
            gpu=$(grep -m1 -o '^I/droiduin: renderer \(Vulkan\|Gl\) .*(init [0-9.]* ms)' "$log" |
                sed 's/.*(init \([0-9.]*\) ms)/\1/')
            [ -n "$first" ] || echo "FAIL: $name $5 run $n: no first frame; log $log" >&2
            printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$name" "$5" "$mode" "$n" "${first:--}" \
                "${resumed:--}" "${jvm:--}" "${gpu:--}"
        }
        each one "$name"
        n=$((n + 1))
    done
done | awk -F'\t' -v OFS='\t' '
    { print; fflush() }
    $4 ~ /^[0-9]+$/ { key = $1 OFS $2 OFS $3; if (!(key in cnt)) order[++k] = key
        cnt[key]++; for (i = 5; i <= NF; i++) v[key, i, cnt[key]] = $i; nf[key] = NF }
    END {
        split("min p25 median", stat, " ")
        for (j = 1; j <= k; j++) { key = order[j]; c = cnt[key]; if (c < 2) continue
            for (q = 1; q <= 3; q++) {
                line = key OFS stat[q]
                for (i = 5; i <= nf[key]; i++) {
                    m = 0
                    for (a = 1; a <= c; a++) if (v[key, i, a] != "-") s[++m] = v[key, i, a]
                    for (a = 1; a <= m; a++) for (b = a + 1; b <= m; b++) if (s[b] + 0 < s[a] + 0) { t = s[a]; s[a] = s[b]; s[b] = t }
                    idx = q == 1 ? 1 : q == 2 ? int((m + 3) / 4) : int((m + 1) / 2)
                    line = line OFS (m ? s[idx] : "-")
                }
                print line
            }
        }
    }'
