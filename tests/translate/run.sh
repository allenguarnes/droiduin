#!/usr/bin/env bash
# Differential tests for the dex2class translator.
#
# usage: tests/translate/run.sh [options] [case...]
#
#   case...          run only these cases (file stems in tests/translate/cases,
#                    e.g. `run.sh NullOrZero Shifts`); default: all cases
#   --min-api N      d8 --min-api level (default 21)
#   --no-desugaring  pass --no-desugaring to d8 (needs --min-api >= 26 for
#                    cases with lambdas)
#   --api26          --min-api 26 --no-desugaring: lambdas and method
#                    references stay invoke-custom (d8 desugars them at every
#                    API level unless desugaring is off)
#   --d8-release     run d8 with --release (more aggressive register reuse,
#                    no debug info): a harder input for type inference
#   --dexdump        also write `dexdump -d` disassembly (dexdump.txt) per case
#   --strict         report a missing `droiduin translate` as FAIL, not SKIP
#   -j N             run N cases in parallel (default: nproc)
#   -v, --verbose    show logs and diffs for SKIP cases as well as FAIL cases
#   -h, --help       show this help
#
# For each case tests/translate/cases/<Name>.java (default package, own main; sources
# under tests/translate/cases/<Name>/, such as a fake library in its own package, are
# compiled with it):
#   1. expected:   javac --release 8 -> classes -> java <Name>
#                  (run twice; the outputs must match, so the case is
#                  deterministic; it must exit 0 and print something)
#   2. translated: d8 --min-api N -> in.dex.jar
#                  -> target/debug/droiduin translate in.dex.jar out.jar
#                  -> java -XX:+UnlockDiagnosticVMOptions
#                     -XX:+BytecodeVerificationLocal -cp out.jar <Name>
#   3. compare stdout and exit code (stderr is not compared: stack traces
#      legitimately differ). PASS, FAIL or SKIP per case, then a summary.
# Directives in a case's source, one per line:
#   //@retarget <Class> <From> <To> [all|receiver]   after javac, constructor calls on From in
#       <Class>.class name To instead (Retarget.java): R8's calls of an ancestor's
#       constructor, which javac never emits. With `all`, every use of From there (casts,
#       member owners) names To: R8's protected accesses on a receiver of another class.
#       With `receiver`, <To> is a method name: `super.<To>()` calls on <From> take
#       their receiver from local 1 instead of `this` (R8's invoke-super on another object).
#       The expected half then runs unverified, which runs them as ART does.
#   //@selfsuper <Class> <Method>     after d8, <Class>'s `super.<Method>()` calls name
#       <Class> itself in their method id (SelfSuper.java): an invoke-super of the current
#       class's own method, which d8 never emits and ART runs as a super call.
#   //@classes2 <Class>...            these classes go to classes2.dex, the rest
#       to classes.dex (calls across dex files).
#   //@framework <Class>...           these classes (paths under the classes dir, e.g.
#       fw/Widget) stand in for the framework: kept out of the dex, given to `droiduin
#       translate --classpath`, and on the class path of the translated half, whose app
#       classes then run in a child class loader (ChildLoader.java), as an app does.
#   //@noinit <Class>...              after javac, these classes lose their constructors
#       (Retarget.java noinit), as R8 removes those of classes it never instantiates.
#   //@noretention <Class>...         after the expected half, these annotation types lose their
#       @Retention (Retarget.java noretention) for the translated half, as R8 strips it.
#   //@installed <Class>...           these classes stand in for an app's install-time jar,
#       and the rest for dex the app loads at runtime: they are translated first, on their
#       own, and the rest is translated with that jar on `--classpath`; the translated half
#       runs as for //@framework, the installed jar on the parent class path.
#   //@runtime <Class>...             framework/src/droiduin/runtime/<Class>.java (pure
#       JDK stand-ins the translator redirects calls to) are compiled onto the translated
#       half's class path; without it those calls end in NoClassDefFoundError. A name with
#       a slash is a path under framework/src instead (e.g. dalvik/system/ZipPathValidator),
#       for the framework classes a stand-in uses. ArrayList, File, StandIns and
#       ReflectiveAccess, which any app may use, are always there.
#   //@repeat <N> ... //@end           the lines between are repeated N times, with `$i`
#       replaced by 0..N-1: big generated methods stay small in the source.
# Both halves run with -XX:-ShowCodeDetailsInExceptionMessages, since helpful
# NPE messages name bytecodes and locals that differ after translation.
#
# Until `droiduin translate` exists (the CLI answers with a usage message that
# does not mention it), the translated half is SKIPped; the expected half
# still runs, so the harness and the cases are verified.
#
# Work files: target/translate/api<N>[-nodesugar][-release]/<Name>/ (classes/, in.dex.jar,
# out.jar, expected.out, actual.out, *.log, *.err).
#
# Environment: ANDROID_HOME (default ~/Android/Sdk), BUILD_TOOLS (default
# 36.0.0), PLATFORM (d8's android.jar, default android-37.0), JAVA_HOME (else the JDK
# of `java` on PATH; JDK 25 expected),
# DROIDUIN (use this binary instead of building target/debug/droiduin; handy
# for testing the harness itself with a stand-in translator).
# Translation runs with DROIDUIN_TRANSLATE_STRICT=1: a method the translator cannot handle
# fails its case instead of becoming a body that throws VerifyError.
#
# Exit status: 0 if no case FAILed, 1 if any did, 2 on usage or setup errors.
set -uo pipefail
# Translator regressions fail loudly, not as VerifyError at run time.
export DROIDUIN_TRANSLATE_STRICT=1

root=$(cd "$(dirname "$0")/../.." && pwd)
cases_dir=$root/tests/translate/cases

min_api=21 d8_release=0 desugar=1 dexdump=0 strict=0 verbose=0
jobs=$(nproc 2>/dev/null || echo 4)
selected=()
usage() { sed -n '3,/^# For each case/p' "$0" | sed -e '$d' -e 's/^# \{0,1\}//'; }
while [ $# -gt 0 ]; do
    case $1 in
    --min-api) min_api=${2:?--min-api needs a value}; shift ;;
    --min-api=*) min_api=${1#*=} ;;
    --api26) min_api=26 desugar=0 ;;
    --no-desugaring) desugar=0 ;;
    --d8-release) d8_release=1 ;;
    --dexdump) dexdump=1 ;;
    --strict) strict=1 ;;
    -j) jobs=${2:?-j needs a value}; shift ;;
    -j*) jobs=${1#-j} ;;
    -v | --verbose) verbose=1 ;;
    -h | --help) usage; exit 0 ;;
    -*) echo "run.sh: unknown option $1" >&2; usage >&2; exit 2 ;;
    *) selected+=("$1") ;;
    esac
    shift
done

die() { echo "run.sh: $*" >&2; exit 2; }

# --- tools ------------------------------------------------------------------
if [ -z "${JAVA_HOME:-}" ]; then
    java_bin=$(command -v java) || die "no java on PATH and JAVA_HOME unset"
    JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$java_bin")")")
fi
java=$JAVA_HOME/bin/java javac=$JAVA_HOME/bin/javac
[ -x "$java" ] && [ -x "$javac" ] || die "no java/javac in $JAVA_HOME/bin"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
d8=$bt/d8
[ -x "$d8" ] || die "d8 not found at $d8 (set ANDROID_HOME / BUILD_TOOLS)"
android_jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
[ -f "$android_jar" ] || die "android.jar not found at $android_jar (set ANDROID_HOME / PLATFORM)"
[ "$dexdump" = 0 ] || [ -x "$bt/dexdump" ] || die "dexdump not found at $bt/dexdump"
timeout_cmd=()
command -v timeout >/dev/null && timeout_cmd=(timeout 120)

if [ -n "${DROIDUIN:-}" ]; then
    droiduin=$DROIDUIN
else
    sh "$root/tests/build.sh" -p droiduin || die "cargo build -p droiduin failed"
    droiduin=$root/target/debug/droiduin
fi

# Does the CLI know `translate` yet? An unknown subcommand gets the top-level
# usage message, which (today) does not mention translate.
translate_ready=1
probe=$("$droiduin" translate 2>&1) || true
case $probe in *translate*) ;; *) translate_ready=0 ;; esac

# --- cases ------------------------------------------------------------------
if [ ${#selected[@]} -eq 0 ]; then
    for f in "$cases_dir"/*.java; do
        n=${f##*/}; selected+=("${n%.java}")
    done
fi
for c in "${selected[@]}"; do
    [ -f "$cases_dir/$c.java" ] || die "no such case: $c ($cases_dir/$c.java)"
done

variant=api$min_api
[ "$desugar" = 0 ] && variant+=-nodesugar
[ "$d8_release" = 1 ] && variant+=-release
work=$root/target/translate/$variant
mkdir -p "$work"

# Stand-ins every translated class may use, as every app has them: the translator creates
# them where the app creates the JDK class (java.util.ArrayList, java.io.File), sends
# getClass() calls to StandIns, and calls ReflectiveAccess before reflective calls. On every
# translated half's class path.
always_runtime=$work/always-runtime
rm -rf "$always_runtime"
"$javac" -encoding UTF-8 -d "$always_runtime" "$root/framework/src/droiduin/runtime/ArrayList.java" \
    "$root/framework/src/droiduin/runtime/File.java" "$root/framework/src/droiduin/runtime/StandIns.java" \
    "$root/framework/src/droiduin/runtime/ReflectiveAccess.java" \
    >"$work/always-runtime.log" 2>&1 || { cat "$work/always-runtime.log"; die "stand-ins failed to compile"; }

jvm_flags=(-XX:-ShowCodeDetailsInExceptionMessages -Xss2m)
# d8's library is the SDK's android.jar, as for the test APKs: d8 (build-tools 36) cannot read
# a JDK 25's class files.
d8_flags=(--min-api "$min_api" --lib "$android_jar")
[ "$desugar" = 0 ] && d8_flags+=(--no-desugaring)
[ "$d8_release" = 1 ] && d8_flags+=(--release)

# run_java <outfile> <errfile> <classpath> <main> [extra vm flags...]; echoes rc. The
# caller's main_args (if set) follow main.
run_java() {
    local out=$1 err=$2 cp=$3 main=$4; shift 4
    "${timeout_cmd[@]}" "$java" "${jvm_flags[@]}" "$@" -cp "$cp" "$main" "${main_args[@]}" \
        >"$out" 2>"$err" </dev/null
    echo $?
}

# show <file>...: indented tail of each non-empty file
show() {
    local f
    for f; do
        [ -s "$f" ] || continue
        echo "    --- ${f#"$root"/}"
        tail -n 25 "$f" | sed 's/^/    /'
    done
}

# expand_repeats: stdin to stdout with each `//@repeat N` ... `//@end` block repeated N
# times, `$i` replaced by the repetition's index.
expand_repeats() {
    awk '
        /^[ \t]*\/\/@repeat / { n = $2; body = ""; rep = 1; next }
        rep && /^[ \t]*\/\/@end/ {
            for (i = 0; i < n; i++) { t = body; gsub(/\$i/, i, t); printf "%s", t }
            rep = 0; next
        }
        rep { body = body $0 "\n"; next }
        { print }
    '
}

# run_case <Name>: prints "STATUS Name [reason]" then optional details.
run_case() {
    local name=$1 dir=$work/$1 rc rc2 rc_t main_args=()
    rm -rf "$dir" && mkdir -p "$dir/classes"

    # 1. expected half
    local sources=("$cases_dir/$name.java")
    if grep -q '^[[:space:]]*//@repeat ' "$cases_dir/$name.java"; then
        mkdir -p "$dir/src"
        expand_repeats <"$cases_dir/$name.java" >"$dir/src/$name.java"
        sources=("$dir/src/$name.java")
    fi
    [ -d "$cases_dir/$name" ] && mapfile -t -O 1 sources < <(find "$cases_dir/$name" -name '*.java' | sort)
    if ! "$javac" --release 8 -Xlint:-options -encoding UTF-8 -d "$dir/classes" \
        "${sources[@]}" >"$dir/javac.log" 2>&1; then
        echo "FAIL $name javac failed"; show "$dir/javac.log"; return
    fi
    local expected_flags=() from to mode cls
    while read -r _ cls from to mode; do
        if ! "$java" "$root/tests/translate/Retarget.java" "$dir/classes/$cls.class" "$from" "$to" $mode \
            >>"$dir/javac.log" 2>&1; then
            echo "FAIL $name retarget failed"; show "$dir/javac.log"; return
        fi
        expected_flags=(-XX:+UnlockDiagnosticVMOptions -XX:-BytecodeVerificationRemote)
    done < <(grep '^//@retarget ' "$cases_dir/$name.java")
    for cls in $(sed -n 's|^//@noinit ||p' "$cases_dir/$name.java"); do
        if ! "$java" "$root/tests/translate/Retarget.java" "$dir/classes/$cls.class" - - noinit \
            >>"$dir/javac.log" 2>&1; then
            echo "FAIL $name noinit failed"; show "$dir/javac.log"; return
        fi
    done
    rc=$(run_java "$dir/expected.out" "$dir/expected.err" "$dir/classes" "$name" "${expected_flags[@]}")
    echo "$rc" >"$dir/expected.rc"
    if [ "$rc" != 0 ]; then
        echo "FAIL $name expected half exited $rc"; show "$dir/expected.out" "$dir/expected.err"; return
    fi
    if [ ! -s "$dir/expected.out" ]; then
        echo "FAIL $name expected half printed nothing"; return
    fi
    rc2=$(run_java "$dir/expected2.out" "$dir/expected2.err" "$dir/classes" "$name" "${expected_flags[@]}")
    if [ "$rc2" != "$rc" ] || ! cmp -s "$dir/expected.out" "$dir/expected2.out"; then
        echo "FAIL $name expected half is nondeterministic (two runs differ)"
        diff "$dir/expected.out" "$dir/expected2.out" | head -n 20 | sed 's/^/    /'
        return
    fi

    # 2. translated half
    for cls in $(sed -n 's|^//@noretention ||p' "$cases_dir/$name.java"); do
        if ! "$java" "$root/tests/translate/Retarget.java" "$dir/classes/$cls.class" - - noretention \
            >>"$dir/javac.log" 2>&1; then
            echo "FAIL $name noretention failed"; show "$dir/javac.log"; return
        fi
    done
    local classes=() classes2=() framework=() installed=() c
    for c in $(sed -n 's|^//@classes2 ||p' "$cases_dir/$name.java"); do
        classes2+=("$dir/classes/$c.class")
    done
    for c in $(sed -n 's|^//@installed ||p' "$cases_dir/$name.java"); do
        installed+=("$dir/classes/$c.class")
    done
    for c in $(sed -n 's|^//@framework ||p' "$cases_dir/$name.java"); do
        framework+=("$dir/classes/$c.class")
        mkdir -p "$dir/framework/${c%/*}" && cp "$dir/classes/$c.class" "$dir/framework/$c.class"
    done
    mapfile -t classes < <(find "$dir/classes" -name '*.class' | sort |
        grep -vxF -f <(printf '%s\n' "${classes2[@]}" "${framework[@]}" "${installed[@]}" ''))
    if [ ${#classes2[@]} -eq 0 ]; then
        "$d8" "${d8_flags[@]}" --output "$dir/in.dex.jar" "${classes[@]}" >"$dir/d8.log" 2>&1
    else
        mkdir -p "$dir/dex1" "$dir/dex2" &&
            "$d8" "${d8_flags[@]}" --output "$dir/dex1" "${classes[@]}" >"$dir/d8.log" 2>&1 &&
            "$d8" "${d8_flags[@]}" --output "$dir/dex2" "${classes2[@]}" >>"$dir/d8.log" 2>&1 &&
            mv "$dir/dex2/classes.dex" "$dir/dex1/classes2.dex" &&
            "$JAVA_HOME/bin/jar" --create --no-manifest --file "$dir/in.dex.jar" \
                -C "$dir/dex1" classes.dex -C "$dir/dex1" classes2.dex >>"$dir/d8.log" 2>&1
    fi || { echo "FAIL $name d8 failed"; show "$dir/d8.log"; return; }
    while read -r _ cls to; do
        if ! "$java" "$root/tests/translate/SelfSuper.java" "$dir/in.dex.jar" "$cls" "$to" \
            >>"$dir/d8.log" 2>&1; then
            echo "FAIL $name selfsuper failed"; show "$dir/d8.log"; return
        fi
    done < <(grep '^//@selfsuper ' "$cases_dir/$name.java")
    if [ "$dexdump" = 1 ]; then
        "$bt/dexdump" -d "$dir/in.dex.jar" >"$dir/dexdump.txt" 2>&1
    fi
    if [ "$translate_ready" = 0 ]; then
        if [ "$strict" = 1 ]; then
            echo "FAIL $name droiduin translate not implemented (--strict)"
        else
            echo "SKIP $name translated half: droiduin translate not implemented"
        fi
        return
    fi
    local runtime=()
    for c in $(sed -n 's|^//@runtime ||p' "$cases_dir/$name.java"); do
        case $c in
            */*) runtime+=("$root/framework/src/$c.java") ;;
            *) runtime+=("$root/framework/src/droiduin/runtime/$c.java") ;;
        esac
    done
    [ ${#framework[@]} -eq 0 ] && [ ${#installed[@]} -eq 0 ] ||
        runtime+=("$root/tests/translate/ChildLoader.java")
    if [ ${#runtime[@]} -gt 0 ]; then
        if ! "$javac" -encoding UTF-8 -cp "$always_runtime" -d "$dir/runtime" "${runtime[@]}" \
            >"$dir/runtime.log" 2>&1; then
            echo "FAIL $name runtime stand-ins failed to compile"; show "$dir/runtime.log"; return
        fi
    fi
    local fw_cp=() parent_cp=
    [ ${#framework[@]} -eq 0 ] || { fw_cp=(--classpath "$dir/framework"); parent_cp=$dir/framework; }
    if [ ${#installed[@]} -gt 0 ]; then
        "$d8" "${d8_flags[@]}" --output "$dir/installed.dex.jar" "${installed[@]}" \
            >>"$dir/d8.log" 2>&1 || { echo "FAIL $name d8 failed"; show "$dir/d8.log"; return; }
        "${timeout_cmd[@]}" "$droiduin" translate "${fw_cp[@]}" "$dir/installed.dex.jar" \
            "$dir/installed.jar" >"$dir/translate.log" 2>&1 </dev/null ||
            { echo "FAIL $name droiduin translate (installed) failed"; show "$dir/translate.log"; return; }
        parent_cp=$dir/installed.jar${parent_cp:+:$parent_cp}
        # The stand-ins too: the installed jar's added constructors name droiduin.Internal.
        fw_cp=(--classpath "$parent_cp:$dir/runtime")
    fi
    "${timeout_cmd[@]}" "$droiduin" translate "${fw_cp[@]}" "$dir/in.dex.jar" "$dir/out.jar" \
        >>"$dir/translate.log" 2>&1 </dev/null
    rc_t=$?
    if [ "$rc_t" != 0 ] || [ ! -s "$dir/out.jar" ]; then
        echo "FAIL $name droiduin translate exited $rc_t"; show "$dir/translate.log"; return
    fi
    local cp=$dir/out.jar main=$name
    if [ -n "$parent_cp" ]; then
        cp=$parent_cp main=ChildLoader main_args=("$dir/out.jar" "$name")
    fi
    [ ! -d "$dir/runtime" ] || cp=$cp:$dir/runtime
    cp=$cp:$always_runtime
    rc=$(run_java "$dir/actual.out" "$dir/actual.err" "$cp" "$main" \
        -XX:+UnlockDiagnosticVMOptions -XX:+BytecodeVerificationLocal)
    echo "$rc" >"$dir/actual.rc"

    # 3. compare
    if [ "$rc" != "$(cat "$dir/expected.rc")" ]; then
        echo "FAIL $name exit code: expected $(cat "$dir/expected.rc"), translated $rc"
        diff "$dir/expected.out" "$dir/actual.out" | head -n 20 | sed 's/^/    /'
        show "$dir/actual.err"
    elif ! cmp -s "$dir/expected.out" "$dir/actual.out"; then
        echo "FAIL $name stdout differs (< expected, > translated)"
        diff "$dir/expected.out" "$dir/actual.out" | head -n 40 | sed 's/^/    /'
        show "$dir/actual.err"
    else
        echo "PASS $name"
    fi
}

echo "dex2class differential tests: ${#selected[@]} case(s), d8 ${d8_flags[*]:0:2}${d8_flags[4]:+ ${d8_flags[*]:4}}, work dir ${work#"$root"/}"
[ "$translate_ready" = 1 ] || echo "note: droiduin translate is not implemented yet; translated halves will $([ "$strict" = 1 ] && echo FAIL || echo SKIP)"

for c in "${selected[@]}"; do
    while [ "$(jobs -rp | wc -l)" -ge "$jobs" ]; do wait -n; done
    run_case "$c" >"$work/$c.result" 2>&1 &
done
wait

pass=0 fail=0 skip=0 failed=()
for c in "${selected[@]}"; do
    res=$work/$c.result
    status=$(head -c 4 "$res")
    case $status in
    PASS) pass=$((pass + 1)); head -n 1 "$res" ;;
    SKIP) skip=$((skip + 1))
        if [ "$verbose" = 1 ]; then cat "$res"; else head -n 1 "$res"; fi ;;
    *) fail=$((fail + 1)); failed+=("$c"); cat "$res" ;;
    esac
done
echo "summary: $pass passed, $fail failed, $skip skipped (of ${#selected[@]})"
[ $fail -eq 0 ] || { echo "failed: ${failed[*]}"; exit 1; }
exit 0
