#!/bin/sh
# Opt-in verify scan over the compat APKs; not part of tests/gate.sh. It measures, it never
# fails on an app.
#
# For each APK in target/apks/compat/ (fetched by survey.sh): `droiduin translate` it into
# target/compat/verify/<pkg>.jar against the framework, then VerifyScan.java links every
# class with -Xverify:all (framework on the parent class path, no <clinit> run) and lists
# each VerifyError, each class that cannot load (a superclass or interface is missing; ART
# fails it too) and each class that loads but fails to link (the verifier needed a missing
# class: the translator should have deferred that to run time, as ART does).
#
# Outputs (target/compat/verify/): <pkg>.jar, <pkg>.translate.log, <pkg>.tsv (VerifyScan
# lines) and summary.tsv (package, classes, verify errors, load errors, link errors). Prints
# every verify and link error and the per-APK counts.
#
# usage: tests/compat/verify.sh [--apks <dir>] [--framework <jar or classes dir>] [<package>...]
set -eu
cd "$(dirname "$0")/../.."
apks=target/apks/compat
fw=target/framework/framework.jar
while [ $# -gt 0 ]; do
    case $1 in
    --apks) apks=$2; shift 2 ;;
    --framework) fw=$2; shift 2 ;;
    *) break ;;
    esac
done
only=" $* "
[ -e "$fw" ] || fw=target/framework/classes
[ -e "$fw" ] || sh framework/build.sh

sh tests/build.sh --release -p droiduin
out=target/compat/verify
mkdir -p "$out/tool"
javac -d "$out/tool" tests/compat/VerifyScan.java
summary=$out/summary.tsv
printf 'package\tclasses\tverify\tload\tlink\n' > "$summary"

for apk in "$apks"/*.apk; do
    pkg=$(basename "$apk" .apk)
    pkg=${pkg%_*}
    case $only in "  ") ;; *" $pkg "*) ;; *) continue ;; esac
    jar=$out/$pkg.jar
    rm -f "$jar"
    target/release/droiduin translate --classpath "$fw" "$apk" "$jar" > "$out/$pkg.translate.log" 2>&1 || true
    if [ ! -f "$jar" ]; then
        printf '%s\ttranslate-fail\t-\t-\t-\n' "$pkg" >> "$summary"
        echo "$pkg: translate failed ($(tail -n1 "$out/$pkg.translate.log"))"
        continue
    fi
    java -Xverify:all -cp "$out/tool" VerifyScan "$jar" "$fw" > "$out/$pkg.tsv" 2>&1 || true
    grep -E '^(verify|link)	' "$out/$pkg.tsv" | sed "s/^/$pkg	/" || true
    tail -n1 "$out/$pkg.tsv" | awk -v p="$pkg" '
        $2 == "classes," { printf "%s\t%s\t%s\t%s\t%s\n", p, $1, $3, $6, $9; next }
        { printf "%s\terror\t-\t-\t-\n", p }' >> "$summary"
done

column -t -s '	' "$summary"
tail -n +2 "$summary" | awk -F'\t' '{ c += $2; v += $3; d += $4; l += $5 }
    END { printf "total: %d classes, %d verify errors, %d load errors, %d link errors\n", c, v, d, l }'
