#!/bin/sh
# Ranks what apps' x86_64 native libraries need from Android that Droiduin's NDK loader and
# bionic shim don't provide: imports that bind nowhere and system libraries we don't have
# (the ndk::scan corpus test, which binds as the loader does), plus Android paths and
# properties the libraries mention (a string count, to check against the sandbox and shim).
#
#   sh tests/compat/ndk-scan.sh [--installed <prefix>] [<apk or dir of apks> ...]
#
# Each APK is one app; a directory holding APKs is one app (base and splits), a directory of
# directories is many. With no source, the cached survey APKs (target/apks/compat). With
# --installed, every app of a Droiduin prefix (read only): data/app/<pkg>/*.apk plus the
# libraries the app unpacked at run time (SoLoader's lib-compressed, feature modules).
# Libraries are copied under target/ndk-scan/corpus/<app>/; the report is
# target/ndk-scan/report.txt.
set -eu
cd "$(dirname "$0")/../.."
abi=x86_64
out=target/ndk-scan
corpus=$out/corpus
rm -rf "$corpus"
mkdir -p "$corpus"

# add_apks <app> <apk>...: the APKs' lib/<abi>/ libraries (libraries in subdirectories, which
# Android doesn't extract, are listed).
add_apks() {
    app=$1
    shift
    for apk in "$@"; do
        unzip -Z1 "$apk" "lib/$abi/*" 2>/dev/null | grep '\.so$' | while read -r f; do
            case ${f#lib/$abi/} in
            */*) echo "$app: library in a subdirectory: $f" >> "$out/subdirs.txt" ;;
            *) mkdir -p "$corpus/$app" && unzip -qqjn "$apk" "$f" -d "$corpus/$app" ;;
            esac
        done
    done
}

: > "$out/subdirs.txt"
installed=
[ "${1:-}" = --installed ] && installed=$2 && shift 2
[ $# -eq 0 ] && [ -z "$installed" ] && set -- target/apks/compat
for src in "$@"; do
    if [ -f "$src" ]; then
        add_apks "$(basename "$src" .apk)" "$src"
    elif ls "$src"/split_*.apk > /dev/null 2>&1; then
        add_apks "$(basename "$src")" "$src"/*.apk
    else
        for apk in "$src"/*.apk; do [ -f "$apk" ] && add_apks "$(basename "$apk" .apk)" "$apk"; done
        for d in "$src"/*/; do
            ls "$d"*.apk > /dev/null 2>&1 && add_apks "$(basename "$d")" "$d"*.apk
        done
    fi
done
if [ -n "$installed" ]; then
    for d in "$installed"/data/app/*/; do
        pkg=$(basename "$d")
        ls "$d"*.apk > /dev/null 2>&1 && add_apks "$pkg" "$d"*.apk
        data=$installed/data/data/$pkg
        for sub in lib-compressed modules; do
            [ -d "$data/$sub" ] || continue
            find "$data/$sub" -name '*.so' -type f | while read -r f; do
                mkdir -p "$corpus/$pkg" && cp -n "$f" "$corpus/$pkg/"
            done
        done
    done
fi

{
    echo "apps with x86_64 libraries: $(ls "$corpus" | wc -l)"
    cat "$out/subdirs.txt"
    DROIDUIN_SCAN_CORPUS=$PWD/$corpus cargo test -q -p droiduin ndk::scan::corpus_imports_resolve \
        -- --ignored --nocapture 2>&1 | grep -v '^running\|^test \|^\.*$\|test result'
    echo
    echo "strings (apps libraries string):"
    for s in /system/lib64/ /system/lib/ /vendor/lib64/ /system/bin/ /system/xbin/ /proc/self/maps \
        /proc/self/exe /proc/self/status /proc/cpuinfo /proc/meminfo /proc/self/task /sys/devices/system/cpu \
        /dev/ashmem /dev/binder /dev/hwbinder /dev/__properties__ /dev/urandom /dev/kgsl /dev/mali \
        /data/local/tmp /data/app/ /data/data/ /data/user/0 /sdcard /storage/emulated /apex/ '!/lib/' \
        /system/fonts /system/etc /system/build.prop getprop ro.product. ro.build. ro.hardware \
        ro.debuggable ro.kernel.qemu ro.serialno persist. debug. libc.debug ro.boot. ro.secure \
        ro.vendor. ro.soc. ro.arch ro.board; do
        apps=$(grep -rlF -- "$s" "$corpus" | cut -d/ -f4 | sort -u | wc -l)
        libs=$(grep -rlF -- "$s" "$corpus" | wc -l)
        [ "$libs" -gt 0 ] && printf '%4d %5d %s\n' "$apps" "$libs" "$s"
    done | sort -rn
    echo
    echo "system properties named (apps name):"
    grep -rhoaE '\b(ro|persist|debug|sys|vendor|dalvik|gsm|net|init|security|log)\.[a-z0-9_.]{3,}\b' "$corpus" |
        sort -u > "$out/props.txt"
    while read -r p; do
        printf '%4d %s\n' "$(grep -rlF -- "$p" "$corpus" | cut -d/ -f4 | sort -u | wc -l)" "$p"
    done < "$out/props.txt" | sort -rn | awk '$1 >= 2'
} > "$out/report.txt"
echo "report: $out/report.txt"
