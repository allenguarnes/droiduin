#!/bin/sh
# Printing through a fake desktop print portal, never the desktop's: a private dbus-daemon
# (tests/hub/bus.conf: no service activation) with the fake xdg-desktop-portal Print
# (crates/dbus-lite/examples/fake_print_portal.rs) on it; DROIDUIN_PORTAL_BUS points the app
# at it. The print test APK (tests/apks/print) prints a 2-page PrintedPdfDocument through
# PrintManager, which the dialog accepts (A5, 2 copies, grayscale, short-edge duplex, 600 dpi):
# the adapter sees those attributes, its calls come in AOSP's order on the main thread, the
# job ends COMPLETED, and the portal gets a 2-page PDF of A5 pages. Then it prints again and
# the user cancels the dialog: onStart and onFinish only, the job ends CANCELED. Runs
# sandboxed (the host process makes the portal calls) and unsandboxed. A run without the
# portal has no printing feature and print() returns null. Skips the portal runs without
# dbus-daemon.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/print/build.sh > /dev/null
sh tests/build.sh -p droiduin
sh tests/build.sh -p dbus-lite --example fake_print_portal

root=$PWD/target/framework-tests/print
apk=$PWD/tests/apks/print/build/print.apk
rm -rf "$root"
mkdir -p "$root"
checks=0

# run <name> [VAR=value]...: one run; prints its D/Print lines.
run() {
    name=$1
    shift
    prefix=$root/$name
    mkdir -p "$prefix"
    env "$@" DROIDUIN_ROOT="$prefix" XDG_DATA_HOME="$prefix/xdg-data" timeout 120 \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        "$apk" > "$root/$name.log" 2>&1 || {
        echo "FAIL: droiduin run ($name) exited nonzero:" >&2
        cat "$root/$name.log" >&2
        exit 1
    }
}

# expect <name> <want>: the run's D/Print lines are exactly <want>.
expect() {
    got=$(grep '^D/Print: ' "$root/$1.log" | sed 's/^D\/Print: //' || true)
    if [ "$got" != "$2" ]; then
        echo "FAIL: print $1 differs" >&2
        printf '%s\n' "$2" > "$root/$1.want"
        printf '%s\n' "$got" > "$root/$1.got"
        diff -u "$root/$1.want" "$root/$1.got" >&2 || true
        echo "full log: $root/$1.log" >&2
        exit 1
    fi
    checks=$((checks + $(printf '%s\n' "$2" | wc -l)))
}

# pdf <file>: the PDF's page count and first MediaBox, as "pages=<n> box=<box>".
pdf() {
    pages=$(grep -a -c '/Type /Page$\|/Type /Page[^s]' "$1" || true)
    box=$(grep -a -o '/MediaBox \[[^]]*\]' "$1" | head -1 | sed 's/\/MediaBox //')
    echo "pages=$pages box=$box"
}

run none
expect none "feature=false
job=null
done"

if ! command -v dbus-daemon > /dev/null; then
    echo "skip: printing through the portal (no dbus-daemon)"
    echo "ok: print ($checks checks)"
    exit 0
fi

bus_pid=
portal_pid=
cleanup() {
    for p in $portal_pid $bus_pid; do
        kill "$p" 2> /dev/null || true
    done
}
trap cleanup EXIT INT TERM
# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-print-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$root/bus.conf"
dbus-daemon --config-file="$root/bus.conf" --nofork > /dev/null 2>&1 &
bus_pid=$!
sleep 0.3
portal_log=$root/portal.log
mkdir -p "$root/printed"
target/debug/examples/fake_print_portal "$addr" "$root/printed" ok cancel ok cancel \
    > "$portal_log" 2>&1 &
portal_pid=$!
for _ in $(seq 50); do grep -q ready "$portal_log" 2> /dev/null && break; sleep 0.1; done

printed="feature=true
first queued state=1 jobs=1 label=Two pages
first onStart main
first onLayout main old=null media=ISO_A5 portrait=true margins=157,197,157,197 color=1 duplex=4 dpi=600x600 preview=false
first onWrite main pages=[PageRange[<all pages>]]
first onFinish main
first ended state=5 completed=true copies=2 pages=[PageRange[0 - 1]] media=ISO_A5
second onStart main
second onFinish main
second ended state=7 cancelled=true jobs=2
done"

n=0
for mode in sandboxed unsandboxed; do
    case $mode in
        sandboxed) run "$mode" DROIDUIN_PORTAL_BUS="$addr" ;;
        unsandboxed) run "$mode" DROIDUIN_PORTAL_BUS="$addr" DROIDUIN_NO_USERNS=1 ;;
    esac
    expect "$mode" "$printed"
    n=$((n + 1))
    file=$root/printed/print-$n.pdf
    got=$(pdf "$file")
    # A5 (5830 x 8270 mils) in points, as PrintedPdfDocument rounds it.
    if [ "$got" != "pages=2 box=[0 0 419 595]" ]; then
        echo "FAIL: $mode printed $got, want 2 A5 pages ($file)" >&2
        exit 1
    fi
    checks=$((checks + 1))
done
want_portal="ready
version
PreparePrint Two pages
Print Two pages token=7 file=$root/printed/print-1.pdf
PreparePrint Cancelled
version
PreparePrint Two pages
Print Two pages token=7 file=$root/printed/print-2.pdf
PreparePrint Cancelled"
if [ "$(cat "$portal_log")" != "$want_portal" ]; then
    echo "FAIL: portal calls differ:" >&2
    printf '%s\n' "$want_portal" > "$root/portal.want"
    diff -u "$root/portal.want" "$portal_log" >&2 || true
    exit 1
fi
checks=$((checks + 1))
echo "ok: print ($checks checks)"
