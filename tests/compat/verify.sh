#!/bin/sh
# Opt-in verify scan over the compat APKs; not part of tests/gate.sh. It measures, it never
# fails on an app.
#
# For each APK in target/apks/compat/ (fetched by survey.sh): `droiduin translate` it into
# target/compat/verify/<pkg>.jar, then VerifyScan.java links every class with -Xverify:all
# (framework on the parent class path, no <clinit> run) and lists each VerifyError and each
# other linkage failure.
#
# Outputs (target/compat/verify/): <pkg>.jar, <pkg>.translate.log, <pkg>.tsv (VerifyScan
# lines) and summary.tsv (package, classes, verify errors, link errors). Prints every verify
# error and the per-APK counts.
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

cargo build -q --release -p droiduin
out=target/compat/verify
mkdir -p "$out/tool"
javac -d "$out/tool" tests/compat/VerifyScan.java
summary=$out/summary.tsv
printf 'package\tclasses\tverify\tlink\n' > "$summary"

for apk in "$apks"/*.apk; do
    pkg=$(basename "$apk" .apk)
    pkg=${pkg%_*}
    case $only in "  ") ;; *" $pkg "*) ;; *) continue ;; esac
    jar=$out/$pkg.jar
    rm -f "$jar"
    target/release/droiduin translate "$apk" "$jar" > "$out/$pkg.translate.log" 2>&1 || true
    if [ ! -f "$jar" ]; then
        printf '%s\ttranslate-fail\t-\t-\n' "$pkg" >> "$summary"
        echo "$pkg: translate failed ($(tail -n1 "$out/$pkg.translate.log"))"
        continue
    fi
    java -Xverify:all -cp "$out/tool" VerifyScan "$jar" "$fw" > "$out/$pkg.tsv" 2>&1 || true
    grep '^verify	' "$out/$pkg.tsv" | cut -f2- | sed "s/^/$pkg	/" || true
    tail -n1 "$out/$pkg.tsv" | awk -v p="$pkg" '
        $2 == "classes," { printf "%s\t%s\t%s\t%s\n", p, $1, $3, $6; next }
        { printf "%s\terror\t-\t-\n", p }' >> "$summary"
done

column -t -s '	' "$summary"
tail -n +2 "$summary" | awk -F'\t' '{ c += $2; v += $3; l += $4 }
    END { printf "total: %d classes, %d verify errors, %d link errors\n", c, v, l }'
