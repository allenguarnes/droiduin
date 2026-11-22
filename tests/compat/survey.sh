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
# Then Compat.java scans the translated jar for call sites into framework members that throw
# droiduin.NotImplemented, Android classes/members framework.jar lacks, and Android-only
# java.* members the host JDK lacks.
#
# Outputs (target/compat/): results.tsv, scan/<pkg>.tsv, report.md, run/<pkg>/{install,run}.log
# and snapshot.png.
#
# usage: tests/compat/survey.sh [--timeout <s>] [<package>...]   (default: every app, 60 s)
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
timeout=60
if [ "${1:-}" = "--timeout" ]; then timeout=$2; shift 2; fi
only=" $* "

# DROIDUIN_SURVEY_FW names a frozen framework dir (framework.jar, framework-res.apk, fonts/)
# so the framework can be rebuilt while a survey runs; default target/framework, built here.
fw=${DROIDUIN_SURVEY_FW:-$PWD/target/framework}
if [ -z "${DROIDUIN_SURVEY_FW:-}" ]; then
    [ -f target/framework/framework.jar ] || sh framework/build.sh
    [ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
    [ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
fi
cargo build -q --release -p droiduin
droiduin=$PWD/target/release/droiduin

out=target/compat
apks=target/apks/compat
mkdir -p "$out/scan" "$out/run" "$apks"
results=$out/results.tsv
[ "$only" != "  " ] && [ -f "$results" ] || printf 'package\tversion\tcategory\toutcome\tseconds\tnative_abis\tnative_load\tfirst_failure\n' > "$results"

# fetch <pkg> <version> <sha256>: prints the cached APK path.
fetch() {
    apk=$apks/$1_$2.apk
    if [ ! -f "$apk" ]; then
        curl -sSfL --retry 3 -o "$apk.part" "https://f-droid.org/repo/$1_$2.apk"
        echo "$3  $apk.part" | sha256sum -c --quiet >&2
        mv "$apk.part" "$apk"
    fi
    echo "$apk"
}

# first_failure <log>: the root cause of the first uncaught exception (deepest "Caused by"),
# with the first app frame that led to it. An uncaught exception (the JVM's "Exception in
# thread", the framework's "FATAL EXCEPTION" log, or its note that the main thread's went to an
# app's crash handler) wins over exceptions that were only logged before it; without one, the
# first exception-looking line counts.
first_failure() {
    n=$(grep -n -m1 -e '^Exception in thread\|^E/AndroidRuntime: FATAL EXCEPTION: ' \
        -e '^W/droiduin: uncaught exception on the main thread' "$1" | cut -d: -f1)
    if [ -n "$n" ]; then
        tail -n +"$n" "$1" | sed -e 's#^E/AndroidRuntime: ##' -e 's#^W/droiduin: ##' \
            -e '/^Process: .*, PID: [0-9]*$/d' \
            -e 's/^FATAL EXCEPTION: \(.*\)/Exception in thread "\1" /' \
            -e 's/^uncaught exception on the main thread, .*/Exception in thread "main" /' |
            sed '/^Exception in thread "[^"]*" $/{N;s/\n//}'
    else
        cat "$1"
    fi | awk '
        /^Exception in thread|^java\.|^droiduin\.NotImplemented|^Caused by: / && !done {
            line = $0; sub(/^Caused by: /, "", line); sub(/^Exception in thread "[^"]*" /, "", line)
            cause = line; inexc = 1; if (at) outer = at; at = ""; next
        }
        inexc && /^[ \t]+at / {
            f = $2; sub(/^[^\/]*\/\//, "", f)
            if (!at && f !~ /^(android|droiduin|java|jdk|sun)\./) at = f; next
        }
        inexc && /^[ \t]+\.\.\./ { next }
        inexc { done = 1 }
        END { if (!at) at = outer; if (cause) print cause (at ? " @ " at : "") }
    ' | head -c 400
}

grep -v '^#' tests/compat/apps.tsv | while IFS='	' read -r pkg ver cat sha; do
    case $only in "  ") ;; *" $pkg "*) ;; *) continue ;; esac
    echo "== $pkg $ver ($cat)" >&2
    apk=$(fetch "$pkg" "$ver" "$sha")
    dir=$out/run/$pkg
    rm -rf "$dir" && mkdir -p "$dir"
    export DROIDUIN_ROOT=$PWD/$dir/prefix XDG_DATA_HOME=$PWD/$dir/xdg
    start=$(date +%s)

    abis=$(unzip -Z1 "$apk" 'lib/*' 2>/dev/null | cut -d/ -f2 | sort -u | paste -sd, -)
    load=-
    jar=$DROIDUIN_ROOT/data/app/$pkg/classes.jar
    timeout 600 "$droiduin" install --framework "$fw" "$apk" > "$dir/install.log" 2>&1 || true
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
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$pkg" "$ver" "$cat" "$outcome" "$secs" \
        "$abis" "$load" "$(printf %s "${failure:--}" | tr '\t\n' '  ')" >> "$results"
    echo "   $outcome ${failure:-}" >&2
done

sh tests/compat/report.sh "$out" > "$out/report.md"
echo "report: $out/report.md" >&2
