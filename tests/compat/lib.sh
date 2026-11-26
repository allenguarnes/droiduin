# Shared by tests/compat/survey.sh and tests/compat/explore.sh (sourced from the repository
# root): the environment, the framework and droiduin builds, cached F-Droid APKs, installs
# into a fresh prefix, and the first failure in an app's log.

# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
apks=target/apks/compat

# compat_setup: sets $fw and $droiduin. DROIDUIN_SURVEY_FW names a frozen framework dir
# (framework.jar, framework-res.apk, fonts/) so the framework can be rebuilt while a run goes
# on; default target/framework, built here. DROIDUIN_BIN names the droiduin binary; default
# a release build.
compat_setup() {
    fw=${DROIDUIN_SURVEY_FW:-$PWD/target/framework}
    if [ -z "${DROIDUIN_SURVEY_FW:-}" ]; then
        [ -f target/framework/framework.jar ] || sh framework/build.sh
        [ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
        [ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
    fi
    if [ -n "${DROIDUIN_BIN:-}" ]; then
        droiduin=$DROIDUIN_BIN
    else
        sh tests/build.sh --release -p droiduin
        droiduin=$PWD/target/release/droiduin
    fi
}

# fetch <pkg> <version> <sha256>: prints the cached APK path.
fetch() {
    mkdir -p "$apks"
    apk=$apks/$1_$2.apk
    if [ ! -f "$apk" ]; then
        curl -sSfL --retry 3 -o "$apk.part" "https://f-droid.org/repo/$1_$2.apk"
        echo "$3  $apk.part" | sha256sum -c --quiet >&2
        mv "$apk.part" "$apk"
    fi
    echo "$apk"
}

# app_line <pkg>: the package's apps.tsv line (package, version, category, sha256).
app_line() {
    grep -v '^#' tests/compat/apps.tsv | awk -F'\t' -v p="$1" '$1 == p'
}

# install_app <apk> <dir>: a fresh prefix in <dir> (DROIDUIN_ROOT and XDG_DATA_HOME there,
# exported, never the user's), the APK installed into it, the log in <dir>/install.log.
install_app() {
    rm -rf "$2" && mkdir -p "$2"
    export DROIDUIN_ROOT=$PWD/$2/prefix XDG_DATA_HOME=$PWD/$2/xdg
    timeout 600 "$droiduin" install --framework "$fw" "$1" > "$2/install.log" 2>&1 || true
}

# first_failure <log>: the root cause of the first uncaught exception (deepest "Caused by"),
# with the first app frame that led to it. An uncaught exception (the JVM's "Exception in
# thread", the framework's "FATAL EXCEPTION" log, or its note that the main thread's went to an
# app's crash handler) wins over exceptions that were only logged before it; without one, the
# first logged exception with a stack trace counts, under whatever log tag the app printed it
# (an app's own crash handler logs "Error on thread ..." and the trace under its tag); and
# without that, the first exception-looking line.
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
        # The first line that names a class and is followed by a frame, with the lines of its
        # trace: those under the same log tag, the tag and the indentation it adds removed.
        trace=$(awk '
            {
                tag = ""; line = $0
                if (match(line, /^[VDIWEF]\/[^:]*: /)) { tag = substr(line, 1, RLENGTH); line = substr(line, RLENGTH + 1) }
                body = line; sub(/^[ \t]+/, "", body)
            }
            on && tag != trace_tag { next }
            on && body ~ /^(at |\.\.\. )/ { print "\t" body; next }
            on && body ~ /^Caused by: / { print body; next }
            on { exit }
            head != "" && tag == trace_tag && body ~ /^at / {
                print "Exception in thread \"logged\" " head; print "\t" body; on = 1; next
            }
            { head = ""; if (body ~ /^([a-z][a-z0-9_]*\.)+[A-Za-z0-9_$]+(: |$)/) { head = body; trace_tag = tag } }
        ' "$1")
        if [ -n "$trace" ]; then printf '%s\n' "$trace"; else cat "$1"; fi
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
