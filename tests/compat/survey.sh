#!/bin/sh
# Opt-in compatibility survey over real F-Droid apps (tests/compat/apps.tsv); not part of
# tests/gate.sh. It measures, it never fails on an app.
#
# For each app: fetch the APK into target/apks/compat/ (cached, checked against its SHA-256),
# install it into a fresh prefix under target/compat/run/<pkg>/ (DROIDUIN_ROOT and
# XDG_DATA_HOME both there, never the user's), run it headless with a snapshot and a
# timeout, and classify the outcome:
#   translate-fail       install left no classes.jar
#   crash-before-window  the app exited without drawing a frame (first failure recorded)
#   renders              the snapshot was written
#   renders-broken       snapshot written but blank (Compat blank < 1: fewer edge pixels
#                        than one line across the window)
#   timeout              no frame and no exit within the timeout
# The untranslated column counts the methods and classes the install could not translate
# (they throw VerifyError when used: its "could not translate" warning), "-" for none.
# Then Compat.java scans the translated jar for call sites into framework members that throw
# droiduin.NotImplemented, Android classes/members framework.jar lacks, and Android-only
# java.* members the host JDK lacks.
#
# Outputs (target/compat/): results.tsv, scan/<pkg>.tsv, report.md, run/<pkg>/{install,run}.log
# and snapshot.png. Each run also leaves a copy of results.tsv as it was when the run ended in
# history/<date>-<time>-<commit>.tsv ("-dirty" with uncommitted changes), so a later run
# can be compared with it app by app.
#
# usage: tests/compat/survey.sh [--timeout <s>] [<package>...]   (default: every app, 60 s)
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
. tests/compat/lib.sh
timeout=60
if [ "${1:-}" = "--timeout" ]; then timeout=$2; shift 2; fi
only=" $* "
compat_setup

out=target/compat
mkdir -p "$out/scan" "$out/run"
results=$out/results.tsv
[ "$only" != "  " ] && [ -f "$results" ] || printf 'package\tversion\tcategory\toutcome\tseconds\tnative_abis\tnative_load\tfirst_failure\tuntranslated\n' > "$results"

grep -v '^#' tests/compat/apps.tsv | while IFS='	' read -r pkg ver cat sha; do
    case $only in "  ") ;; *" $pkg "*) ;; *) continue ;; esac
    echo "== $pkg $ver ($cat)" >&2
    apk=$(fetch "$pkg" "$ver" "$sha")
    dir=$out/run/$pkg
    start=$(date +%s)
    install_app "$apk" "$dir"

    untranslated=$(sed -n 's/^droiduin: warning: could not translate \([0-9]*\) method(s) and \([0-9]*\) class(es).*/\1 methods, \2 classes/p' \
        "$dir/install.log" | head -n1)
    abis=$(unzip -Z1 "$apk" 'lib/*' 2>/dev/null | cut -d/ -f2 | sort -u | paste -sd, -)
    load=-
    jar=$DROIDUIN_ROOT/data/app/$pkg/classes.jar
    if [ ! -f "$jar" ]; then
        outcome=translate-fail
        # "N class(es) failed", then the first class's reason.
        failure="$(tail -n1 "$dir/install.log" | sed 's/.*translate: //'): $(head -n1 "$dir/install.log" | sed 's/^droiduin: translate: //')"
    else
        snap=$PWD/$dir/snapshot.png
        set +e
        timeout -k 5 "$timeout" "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 \
            "-J-Ddroiduin.snapshot=$snap" "$pkg" > "$dir/run.log" 2>&1
        code=$?
        set -e
        failure=$(first_failure "$dir/run.log")
        if [ -f "$snap" ]; then
            outcome=renders
            edges=$(java tests/compat/Compat.java blank "$snap")
            awk "BEGIN { exit !($edges < 1) }" && outcome=renders-broken
        elif [ $code -ge 124 ] && [ $code -le 137 ]; then
            outcome=timeout
        else
            outcome=crash-before-window
        fi
        [ -n "$failure" ] || failure=$(grep -m1 -i 'not implemented\|error' "$dir/run.log" | head -c 400)
        if [ -n "$abis" ]; then
            load=$(grep -m1 -o 'UnsatisfiedLinkError.*' "$dir/run.log" | head -c 200)
            if [ -z "$load" ]; then
                n=$(grep -c '^I/droiduin: native .* loaded' "$dir/run.log" || true)
                if [ "$n" -gt 0 ]; then load="loaded $n"; else load=not-attempted; fi
            fi
        fi
        java tests/compat/Compat.java scan "$fw/framework.jar" "$jar" > "$out/scan/$pkg.tsv"
    fi
    secs=$(( $(date +%s) - start ))
    sed -i "/^$pkg	/d" "$results"
    [ -n "$abis" ] || abis=-
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$pkg" "$ver" "$cat" "$outcome" "$secs" \
        "$abis" "$load" "$(printf %s "${failure:--}" | tr '\t\n' '  ')" "${untranslated:--}" >> "$results"
    echo "   $outcome ${failure:-}" >&2
done

mkdir -p "$out/history"
commit=$(git rev-parse --short HEAD)
[ -z "$(git status --porcelain --untracked-files=no)" ] || commit=$commit-dirty
kept=$out/history/$(date +%Y-%m-%d-%H%M%S)-$commit.tsv
cp "$results" "$kept"
sh tests/compat/report.sh "$out" > "$out/report.md"
echo "results: $results (kept as $kept)" >&2
echo "report: $out/report.md" >&2
