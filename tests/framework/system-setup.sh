#!/bin/sh
# End-to-end first-run setup of a system installation (`setup::ensure_set_up`): a release
# package's binary sets the prefix up before a command uses it, and that setup installs the
# preinstalled packages the installed apps need through child `droiduin install` processes
# (`install::cli`), which must not wait for the setup lock their parent holds. A staged
# installation under target/ (bin/droiduin, the `packaged` marker, system/framework), a prefix
# whose tests/apks/calendar-c is allowed its calendar (the shared store) but has no Calendar
# Storage and no setup stamp: `droiduin list` through it ends, writes the stamp and installs
# Calendar Storage.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Apps the broker starts inherit its environment: never a window on the desktop.
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/CalendarProvider.jar ] || sh framework/build.sh
[ -f target/framework/priv-app/CalendarProvider.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/calendar-c/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/system-setup
rm -rf "$t"
mkdir -p "$t"
export XDG_DATA_HOME="$t/xdg-data"
export DROIDUIN_ROOT="$t/prefix"
# The broker's socket and the sandbox's run dirs: never the desktop's (the gate gives each
# step its own). A short path: socket paths under it must fit in sun_path.
own_rt=""
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    own_rt="$PWD/target/syssetup-rt"
    export XDG_RUNTIME_DIR="$own_rt"
    rm -rf "$XDG_RUNTIME_DIR"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
fi
# The staged installation: its own binary (its path tells this script's processes apart from
# other tests'), the marker, and the built framework.
install=$t/install
sys=$install/bin/droiduin
mkdir -p "$install/bin" "$install/system"
cp target/debug/droiduin "$sys"
echo test > "$install/packaged"
ln -s "$PWD/target/framework" "$install/system/framework"
# Processes of the staged binary still running (setup's detached base archive build).
strays() { pgrep -f "^$sys " || true; }
cleanup() {
    for pid in $(strays); do kill -- "-$pid" "$pid" 2> /dev/null || true; done
    [ -z "$own_rt" ] || rm -rf "$own_rt"
}
trap cleanup EXIT

c=com.example.calendar.c
stamp=$DROIDUIN_ROOT/data/system/setup
perms=$DROIDUIN_ROOT/data/system/permissions.toml
fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1: want '$2', got '$3'" >&2
        fail=1
    fi
}
storages() {
    cut -f1,7 "$DROIDUIN_ROOT/data/system/packages.list" 2> /dev/null | grep '^com.android.providers' || true
}

# The cargo build (no system installation) installs the app: no setup, and allowed privately
# by default, no Calendar Storage.
target/debug/droiduin install --framework target/framework tests/apks/calendar-c/build/calendar-c.apk \
    > "$t/install.log" 2>&1
check "private: no storage" "" "$(storages)"
# The user allows it its calendar (the shared store), as the hub writes it.
sed -i "/^\[app.\"$c\"\]/a calendar = \"allow\"" "$perms"
rm -f "$stamp"

# The first command of the system installation sets the prefix up, installing Calendar
# Storage through a child install.
code=0
timeout 300 "$sys" list > "$t/list.log" 2>&1 || code=$?
check "list ends" 0 "$code"
check "stamp" yes "$([ -s "$stamp" ] && echo yes || echo no)"
check "storage" "com.android.providers.calendar	droiduin-preinstalled" "$(storages)"

# The base archive build setup started in the background: let it finish (cleanup kills what
# is left).
for _ in $(seq 240); do
    [ -n "$(strays)" ] || break
    sleep 0.5
done

if [ $fail -ne 0 ]; then
    for f in "$t"/*.log; do
        echo "--- $f" >&2
        tail -40 "$f" >&2
    done
    exit 1
fi
echo "system-setup: all checks passed"
