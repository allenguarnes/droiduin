#!/bin/sh
# Opt-in UI exploration of the survey's F-Droid apps (tests/compat/apps.tsv); not part of
# tests/gate.sh. It measures, it never fails on an app.
#
# Each app is installed into a fresh prefix under target/compat/explore/run/<pkg>/ and run
# headless with the in-process explorer (droiduin.explore.Explorer, -Ddroiduin.explore):
# it taps every control it reaches, depth-first, scrolls every scrollable container (a touch
# fling and a mouse wheel, then taps what came into view), and records screens, steps, blocked
# intents that would leave the app, and crashes with the steps from launch that led to them.
# A crash, or a Back that does not return, ends the process; it is started again (app data
# cleared, so every launch starts alike) and replays its way to the next screen with untried
# controls, until none is left or the app's time budget is spent. Animators run at duration
# scale 0.
#
# Outputs (target/compat/explore/): <pkg>.tsv (the explorer's events, format in Explorer.java),
# results.tsv (one line per app; scrolls: scroll steps, revealed: controls first seen after a
# scroll), report.md (per-app numbers, crash causes and NotImplemented members ranked by apps
# affected, each crash with its steps), run/<pkg>/ (prefix, install.log, last.log of the last
# launch, crash-<launch>.log of launches that crashed).
#
# usage: tests/compat/explore.sh [--jobs <n>] [--budget <s>] [<package>...]
#            every app (or those listed), <n> at a time (default 4), <s> seconds each
#            (default 60) after its install
#        tests/compat/explore.sh --apk <file> <package> [--out <dir>] [--arg <jvm-arg>]...
#                [--seed <dir>]
#            one local APK, into <dir> (default target/compat/explore), with extra JVM
#            arguments for the app (tests); the files under the seed <dir> are copied into
#            the app's data dir after every data clear (e.g. shared_prefs/<name>.xml that
#            marks an onboarding flow done)
#        tests/compat/explore.sh --report
#            rewrites report.md from the last run's outputs
#        tests/compat/explore.sh --replay <package> [<crash>]
#            replays the recorded steps of crash number <crash> (default: every crash) headless
#            in the installed prefix and says whether the same crash happens again
#        tests/compat/explore.sh --confirm <package> [<crash>]
#            replays them with real Wayland input in a headless cage (tools/wl-inject, 420x900,
#            density 1) at the recorded screen coordinates, waiting 500 ms between steps (a
#            fling is a 100 ms drag, a wheel step wheel detents)
# DROIDUIN_BIN and DROIDUIN_SURVEY_FW as for survey.sh (tests/compat/lib.sh).
set -eu
cd "$(dirname "$0")/../.."
. tests/compat/lib.sh
out=${EXPLORE_OUT:-target/compat/explore}
jobs=4
budget=${EXPLORE_BUDGET:-60}
seed=

# clear_data: clears the data of $pkg, then copies the run's seed ($dir/seed, from --seed) into
# its data dir, so every launch starts alike past what the seed skips (an onboarding flow).
clear_data() {
    "$droiduin" clear-data "$pkg" > /dev/null 2>&1 || true
    [ ! -d "$dir/seed" ] || { mkdir -p "$DROIDUIN_ROOT/data/data/$pkg" && cp -R "$dir/seed/." "$DROIDUIN_ROOT/data/data/$pkg/"; }
}

# explore_one <apk> <pkg> [<jvm-arg>...]: explores one app into $out/<pkg>.tsv and appends
# its line to $out/results/<pkg>.
explore_one() {
    apk=$1 pkg=$2
    shift 2
    dir=$out/run/$pkg
    events=$out/$pkg.tsv
    rm -f "$events"
    start=$(date +%s)
    install_app "$apk" "$dir"
    if [ ! -f "$DROIDUIN_ROOT/data/app/$pkg/classes.jar" ]; then
        result "$pkg" "$start" 0 translate-fail
        return
    fi
    # Extra app arguments and the seed, for replays.
    printf '%s\n' "$@" > "$dir/args"
    [ -z "$seed" ] || cp -R "$seed" "$dir/seed"
    deadline=$(( $(date +%s) + budget ))
    launches=0 stalls=0 end=out-of-time
    while [ "$(date +%s)" -lt "$deadline" ]; do
        launches=$((launches + 1))
        before=$(lines "$events")
        clear_data
        set +e
        timeout -k 5 $((deadline - $(date +%s) + 15)) env -u WAYLAND_DISPLAY -u DISPLAY \
            -u DBUS_SESSION_BUS_ADDRESS "$droiduin" run --framework "$fw" \
            -J-Ddroiduin.headless=1 "-J-Ddroiduin.explore=$PWD/$events" \
            "-J-Ddroiduin.explore_deadline=${deadline}000" \
            -J-Ddroiduin.animator_duration_scale=0 "$@" "$pkg" > "$dir/last.log" 2>&1
        code=$?
        set -e
        new=$(tail -n +"$((before + 1))" "$events" 2>/dev/null || true)
        if ! printf '%s\n' "$new" | grep -q '^L'; then
            # The explorer never started: the app failed before its first Activity was up
            # (recorded by the explorer's crash hook, unless the process died otherwise).
            printf '%s\n' "$new" | grep -q '^X' ||
                crash_record "$dir/last.log" "$code" - >> "$events"
            cp "$dir/last.log" "$dir/crash-$launches.log"
            end=startup-crash
            break
        fi
        case $code in
            0 | 75) ;;
            *)
                cp "$dir/last.log" "$dir/crash-$launches.log"
                # Died without the explorer's record (a native crash, an app handler that
                # ends the process, a timeout): the trail is the launch's steps.
                printf '%s\n' "$new" | grep -q '^X' || crash_record "$dir/last.log" "$code" \
                    "$(printf '%s\n' "$new" | awk -F'\t' '
                        $1 == "T" || $1 == "P" { t = t (t ? " > " : "") $3 }
                        $1 == "K" { t = t (t ? " > " : "") "back|0|0|0|0|-|Back" }
                        END { print t ? t : "-" }')" >> "$events"
                ;;
        esac
        if grep -q '^D' "$events"; then end=done; break; fi
        if grep -q '^Z' "$events"; then end=explorer-error; break; fi
        if grep -q '^Q' "$events"; then break; fi
        if printf '%s\n' "$new" | grep -q '^[TX]'; then stalls=0; else stalls=$((stalls + 1)); fi
        if [ "$stalls" -ge 3 ]; then end=stalled; break; fi
    done
    result "$pkg" "$start" "$launches" "$end"
}

# crash_record <log> <exit code> <trail>: an X line for a crash the explorer did not record,
# from the log's first failure ("died (exit N)" when it shows none).
crash_record() {
    first_failure "$1" | tr '\t' ' ' | awk -v code="$2" -v trail="$3" '
        { line = $0 }
        END {
            ex = "died (exit " code ")"; msg = "-"; at = "-"; member = "-"
            if (line != "") {
                i = index(line, " @ "); if (i) { at = substr(line, i + 3); line = substr(line, 1, i - 1) }
                j = index(line, ": "); ex = j ? substr(line, 1, j - 1) : line
                if (j) msg = substr(line, j + 2)
                if (ex == "droiduin.NotImplemented") { member = msg; sub(/^not implemented: /, "", member) }
            }
            printf "X\t%s\t%s\t-\t%s\t%s\t%s\t%s\n", ex, msg, member, at, trail, trail
        }'
}

lines() {
    if [ -f "$1" ]; then wc -l < "$1"; else echo 0; fi
}

# result <pkg> <start> <launches> <end>: the app's results.tsv line, from its events.
result() {
    mkdir -p "$out/results"
    f=$out/$1.tsv
    [ -f "$f" ] || : > "$f"
    awk -F'\t' -v pkg="$1" -v secs="$(( $(date +%s) - $2 ))" -v launches="$3" -v end="$4" '
        $1 == "S" { screens++ } $1 == "T" { taps++ } $1 == "X" { crashes++ }
        $1 == "T" && $3 ~ /^(fling|wheel):/ { scrolls++ }
        $1 == "C" && $5 == "scrolled" { revealed++ }
        $1 == "E" { externals++ } $1 == "R" && $5 == "busy" { busy++ }
        END { printf "%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%s\t%d\t%d\n", pkg, secs, launches, screens,
                taps, crashes, externals, busy, end, scrolls, revealed }
    ' "$f" > "$out/results/$1"
}

# crash_line <pkg> <n>: the app's crash number <n> (1-based).
crash_line() {
    awk -F'\t' -v n="$2" '$1 == "X" && ++i == n' "$out/$1.tsv"
}

crash_count() {
    grep -c '^X' "$out/$1.tsv" || true
}

# cause <x-line>: what a crash is ranked by: the exception and the NotImplemented member,
# else the first framework frame.
cause() {
    printf '%s\n' "$1" | awk -F'\t' '{ print $2 "\t" ($5 != "-" ? $5 : $4) }'
}

replay() {
    pkg=$1
    dir=$out/run/$pkg
    export DROIDUIN_ROOT=$PWD/$dir/prefix XDG_DATA_HOME=$PWD/$dir/xdg
    total=$(crash_count "$pkg")
    ids=${2:-$(seq 1 "$total")}
    for n in $ids; do
        x=$(crash_line "$pkg" "$n")
        [ -n "$x" ] || { echo "$pkg: no crash $n" >&2; exit 1; }
        # The short path first (recorded path to the screen, then the crashing step), then
        # every step of the launch.
        for field in 7 8; do
            printf '%s\n' "$x" | cut -f$field > "$dir/replay-$n.steps"
            rm -f "$dir/replay-$n.tsv"
            clear_data
            t0=$(date +%s%N)
            timeout -k 5 60 env -u WAYLAND_DISPLAY -u DISPLAY -u DBUS_SESSION_BUS_ADDRESS \
                "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 \
                "-J-Ddroiduin.explore=$PWD/$dir/replay-$n.tsv" \
                "-J-Ddroiduin.explore_replay=$PWD/$dir/replay-$n.steps" \
                -J-Ddroiduin.animator_duration_scale=0 $(cat "$dir/args") "$pkg" \
                > "$dir/replay-$n.log" 2>&1 || true
            ms=$(( ($(date +%s%N) - t0) / 1000000 ))
            got=$(grep '^X' "$dir/replay-$n.tsv" 2>/dev/null | head -n1 || true)
            [ "$(cause "$got")" = "$(cause "$x")" ] && break
        done
        if [ -z "$got" ]; then
            echo "$pkg #$n: not reproduced in $ms ms ($(cause "$x" | tr '\t' ' '))"
        elif [ "$(cause "$got")" = "$(cause "$x")" ]; then
            echo "$pkg #$n: reproduced in $ms ms: $(cause "$got" | tr '\t' ' ')"
        else
            echo "$pkg #$n: another crash in $ms ms: $(cause "$got" | tr '\t' ' ') (was $(cause "$x" | tr '\t' ' '))"
        fi
    done
}

# confirm <pkg> [<n>]: the crash's steps as real input in a headless cage.
confirm() {
    pkg=$1 n=${2:-1}
    dir=$out/run/$pkg
    export DROIDUIN_ROOT=$PWD/$dir/prefix XDG_DATA_HOME=$PWD/$dir/xdg
    x=$(crash_line "$pkg" "$n")
    [ -n "$x" ] || { echo "$pkg: no crash $n" >&2; exit 1; }
    sh tests/build.sh -p droiduin -p wl-inject
    script=$dir/confirm-$n.steps
    printf '%s\n' "$x" | cut -f7 | awk '
        BEGIN { print "wait-log \"^I/Window: First frame on screen\" 30000"; print "wait 500" }
        {
            n = split($0, steps, / > /)
            for (i = 1; i <= n; i++) {
                if (steps[i] == "-") continue
                split(steps[i], f, "|")
                split(f[1], a, ":")
                if (f[1] == "back") print "key Escape"
                else if (a[1] == "fling") print "drag " f[4] " " f[5] " " f[4] + a[2] " " f[5] + a[3] " 100"
                else if (a[1] == "wheel") print "scroll " f[4] " " f[5] " " a[2] " " a[3]
                else if (f[1] == "long") { print "down " f[4] " " f[5]; print "wait 700"; print "up" }
                else { print "click " f[4] " " f[5] }
                if (f[1] == "edit") { print "wait 300"; print "type \"1\"" }
                print "wait 500"
            }
        }
        END { print "wait-log \"FATAL EXCEPTION|uncaught exception on the main thread\" 10000" }
    ' > "$script"
    clear_data
    log=$dir/confirm-$n.log
    # The script ends early when the app (and with it cage) goes down: the log tells.
    target/debug/wl-inject --size 420x900 --scale 1 --log "$log" --script "$script" -- \
        "$droiduin" run --framework "$fw" -J-Ddroiduin.density=1 \
        -J-Ddroiduin.animator_duration_scale=0 $(cat "$dir/args") "$pkg" \
        > "$dir/confirm-$n.out" 2>&1 || true
    ex=$(printf '%s\n' "$x" | cut -f2)
    if grep -q 'FATAL EXCEPTION\|uncaught exception on the main thread' "$log" &&
        first_failure "$log" | grep -qF "$ex"; then
        echo "$pkg #$n: same crash on real input: $(first_failure "$log")"
    else
        echo "$pkg #$n: not reproduced on real input (log: $log)"
        return 1
    fi
}

# report: report.md from results.tsv and the apps' events.
report() {
    n=$(($(wc -l < "$out/results.tsv") - 1))
    echo "# Droiduin UI exploration"
    echo
    echo "$(date -u +%Y-%m-%d), $n apps, $jobs at a time, ${budget} s each after install;" \
        "wall time ${wall} s."
    echo
    tail -n +2 "$out/results.tsv" | cut -f2 | sort -n | awk '
        { s[NR] = $1; t += $1 }
        END { if (NR) printf "Per app (install included): median %d s, max %d s, total %d s.\n", s[int((NR + 1) / 2)], s[NR], t }'
    echo
    echo "| app | seconds | launches | screens | taps | crashes | externals | busy | end | scrolls | revealed |"
    echo "|---|---|---|---|---|---|---|---|---|---|---|"
    tail -n +2 "$out/results.tsv" | awk -F'\t' -v OFS=' | ' '{ $1 = $1; print "| " $0 " |" }'
    echo
    # Crashes: app, number, exception, message, framework frame, member, app frame, trail.
    crashes=$(for f in "$out"/*.tsv; do
        [ "$f" = "$out/results.tsv" ] && continue
        awk -F'\t' -v pkg="$(basename "$f" .tsv)" -v OFS='\t' '$1 == "X" { $1 = pkg "\t" ++n; print }' "$f"
    done)
    echo "## Crash causes by apps affected"
    echo
    echo "| apps | crashes | cause | first framework frame | example |"
    echo "|---|---|---|---|---|"
    printf '%s\n' "$crashes" | awk -F'\t' '
        NF > 2 {
            c = $3 ($6 != "-" ? ": " $6 : ""); k = c "\t" $5
            n[k]++; if (!((k, $1) in seen)) { seen[k, $1] = 1; apps[k]++; ex[k] = ex[k] (ex[k] ? ", " : "") $1 " #" $2 }
        }
        END { for (k in n) { split(k, p, "\t"); printf "%d\t%d\t%s\t%s\t%s\n", apps[k], n[k], p[1], p[2], ex[k] } }
    ' | sort -t'	' -k1,1nr -k2,2nr | awk -F'\t' '{ gsub(/\|/, "\\|"); printf "| %s | %s | %s | %s | %s |\n", $1, $2, $3, $4, $5 }'
    echo
    echo "## NotImplemented members by apps affected"
    echo
    printf '%s\n' "$crashes" | awk -F'\t' 'NF > 2 && $6 != "-" { if (!(($6, $1) in s)) { s[$6, $1] = 1; a[$6]++ } }
        END { for (m in a) printf "%d\t%s\n", a[m], m }' | sort -t'	' -k1,1nr -k2 |
        awk -F'\t' '{ printf "- %s (%d app%s)\n", $2, $1, ($1 > 1 ? "s" : "") }'
    echo
    echo "## Crashes with their steps"
    echo
    echo "Replay one headless: \`tests/compat/explore.sh --replay <app> <n>\`; with real input:" \
        "\`--confirm\`."
    echo
    printf '%s\n' "$crashes" | awk -F'\t' 'NF > 2 {
        steps = ""; k = split($8, s, / > /)
        for (i = 1; i <= k; i++) {
            if (s[i] == "-") continue
            split(s[i], f, "|"); d = f[1] == "back" ? "Back" : f[1] " " f[7] " @" f[4] "," f[5]
            steps = steps (steps ? " > " : "") d
        }
        msg = $4 != "-" ? ": " $4 : ""
        printf "- %s #%s: %s%s (%s; app %s). Steps: %s\n", $1, $2, $3, msg, $5, $7, steps ? steps : "launch"
    }'
}

case ${1:-} in
    --app)
        # Internal: one apps.tsv entry (the parallel runner's job).
        compat_setup
        IFS='	' read -r pkg ver cat sha <<EOF
$(app_line "$2")
EOF
        echo "== $pkg $ver ($cat)" >&2
        explore_one "$(fetch "$pkg" "$ver" "$sha")" "$pkg"
        echo "   $(cut -f2- "$out/results/$pkg")" >&2
        exit 0
        ;;
    --apk)
        apk=$2 pkg=$3
        shift 3
        args=
        while [ $# -gt 0 ]; do
            case $1 in
                --out) out=$2 ;;
                --arg) args="$args $2" ;;
                --seed) seed=$2 ;;
                *) echo "unknown option $1" >&2; exit 2 ;;
            esac
            shift 2
        done
        compat_setup
        # shellcheck disable=SC2086 # one word per JVM argument
        explore_one "$apk" "$pkg" $(for a in $args; do printf -- '-J%s ' "$a"; done)
        cut -f2- "$out/results/$pkg"
        exit 0
        ;;
    --report)
        # Rewrites report.md from the last run's results (wall time unknown).
        wall=- budget=- jobs=-
        report > "$out/report.md"
        exit 0
        ;;
    --replay)
        compat_setup
        replay "$2" "${3:-}"
        exit 0
        ;;
    --confirm)
        compat_setup
        confirm "$2" "${3:-1}"
        exit $?
        ;;
esac

while [ $# -gt 0 ]; do
    case $1 in
        --jobs) jobs=$2; shift 2 ;;
        --budget) budget=$2; shift 2 ;;
        *) break ;;
    esac
done
compat_setup
rm -rf "$out/results"
mkdir -p "$out/results"
t0=$(date +%s)
if [ $# -gt 0 ]; then printf '%s\n' "$@"; else grep -v '^#' tests/compat/apps.tsv | cut -f1; fi |
    EXPLORE_BUDGET=$budget DROIDUIN_BIN=$droiduin DROIDUIN_SURVEY_FW=$fw \
    xargs -P "$jobs" -I{} sh tests/compat/explore.sh --app {}
wall=$(( $(date +%s) - t0 ))

printf 'package\tseconds\tlaunches\tscreens\ttaps\tcrashes\texternals\tbusy\tend\tscrolls\trevealed\n' > "$out/results.tsv"
cat "$out"/results/* >> "$out/results.tsv"
report > "$out/report.md"
echo "report: $out/report.md (wall time $wall s)" >&2
