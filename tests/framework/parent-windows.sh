#!/bin/sh
# Pop-ups of other processes show as part of the app's window, in a headless KWin (it has
# xdg-foreign v2 and xdg_wm_dialog_v1, which cage and weston lack). KWin itself is asked
# (a KWin script, its lines sent as D-Bus calls the test reads with dbus-monitor) how it sees
# the windows:
# 1. Droiduin's system dialog (the runtime permission prompt, popup APK, "Ask each time",
#    sandboxed: the app hands its window's handle to its sandbox host, which starts the
#    dialog): a modal transient of the app's window, centered on it.
# 2. Another app's activity started for a result (ipc-b's ShowActivity starts ipc-c's
#    ColorActivity, which opens ipc-c's window): a modal transient of ipc-b's window; when it
#    finishes, ipc-b gets the result.
# 3. The install prompt of an app's PackageInstaller session (Aurora Store's install; the
#    packages app): started by `droiduin install` from the sandbox host, a modal transient of
#    the installing app's window.
# Skipped when kwin_wayland is not installed.
#
# Isolation: KWin gets its own runtime dir, a private bus with no service dirs, and HOME and
# XDG config/data/cache/state dirs under target/, and no system bus (so no logind session):
# nothing of the desktop's is read or written.
set -eu
cd "$(dirname "$0")/../.."
if ! command -v kwin_wayland > /dev/null || ! command -v qdbus6 > /dev/null; then
    echo "ok: parent-windows (skipped: no kwin_wayland or qdbus6)"
    exit 0
fi
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_CAPTION=off
# KWin's virtual output takes shm buffers.
export DROIDUIN_RENDERER=raster
unset DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/popup/build.sh > /dev/null
sh tests/apks/ipc-b/build.sh > /dev/null
sh tests/apks/ipc-c/build.sh > /dev/null
sh tests/apks/packages/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

t=$PWD/target/framework-tests/parent-windows
rm -rf "$t"
mkdir -p "$t/kwin/home" "$t/kwin/config" "$t/kwin/data" "$t/kwin/cache" "$t/kwin/state"
export XDG_DATA_HOME="$t/xdg-data"
rt=/run/user/$(id -u)/droiduin-pw.$$
mkdir -m 700 "$rt"
bus_out=$(dbus-daemon --config-file=tests/hub/bus.conf --print-address=1 --print-pid=1 --fork)
bus=$(echo "$bus_out" | sed -n 1p)
buspid=$(echo "$bus_out" | sed -n 2p)
kpid=""
mpid=""
apid=""
cleanup() {
    for p in $apid $mpid $kpid; do kill "$p" 2> /dev/null || true; done
    for p in $apid $kpid; do wait "$p" 2> /dev/null || true; done
    kill "$buspid" 2> /dev/null || true
    rm -rf "$rt"
}
trap cleanup EXIT
env -i PATH="$PATH" HOME="$t/kwin/home" XDG_CONFIG_HOME="$t/kwin/config" \
    XDG_DATA_HOME="$t/kwin/data" XDG_CACHE_HOME="$t/kwin/cache" XDG_STATE_HOME="$t/kwin/state" \
    XDG_RUNTIME_DIR="$rt" DBUS_SESSION_BUS_ADDRESS="$bus" \
    DBUS_SYSTEM_BUS_ADDRESS=unix:path=/nonexistent KWIN_COMPOSE=Q \
    timeout 600 kwin_wayland --virtual --no-lockscreen --no-global-shortcuts --socket wl \
    --width 1280 --height 900 > "$t/kwin.log" 2>&1 &
kpid=$!
for _ in $(seq 100); do [ -S "$rt/wl" ] && break; sleep 0.1; done
[ -S "$rt/wl" ] || { echo "FAIL: KWin did not start:" >&2; cat "$t/kwin.log" >&2; exit 1; }
export XDG_RUNTIME_DIR="$rt" WAYLAND_DISPLAY=wl DBUS_SESSION_BUS_ADDRESS="$bus"
dbus-monitor --address "$bus" "interface='org.droiduin.Test'" > "$t/monitor.log" 2>&1 &
mpid=$!

cat > "$t/windows.js" <<'EOF'
// Each normal or dialog window as KWin sees it, one org.droiduin.Test.Line call each.
function line(s) { callDBus("org.droiduin.Test", "/", "org.droiduin.Test", "Line", s); }
const list = workspace.windowList();
for (let i = 0; i < list.length; i++) {
    const w = list[i];
    if (!w.normalWindow && !w.dialog) continue;
    const g = w.frameGeometry;
    line("WIN " + DUMP + " " + w.caption + " | transient=" + w.transient + " modal=" + w.modal
        + " parent=" + (w.transientFor ? w.transientFor.caption : "-")
        + " center=" + Math.round(g.x + g.width / 2) + "," + Math.round(g.y + g.height / 2));
}
EOF
# dump <n>: KWin's windows now (KWin script number <n>), one "<caption> | ..." line each,
# sorted.
dump() {
    sed "s/DUMP/$1/" "$t/windows.js" > "$t/windows-$1.js"
    qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$t/windows-$1.js" \
        "dump$1" > /dev/null
    qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.start > /dev/null
    sleep 1
    grep -o "WIN $1 .*[^\"]" "$t/monitor.log" | sed "s/^WIN $1 //" | sort
}
fail() { # fail <what> <log>
    echo "FAIL: $1" >&2
    [ -z "${2:-}" ] || tail -40 "$2" >&2
    exit 1
}
# wait_for <log> <regex>: up to 60 s.
wait_for() {
    for _ in $(seq 600); do grep -q "$2" "$1" 2> /dev/null && return 0; sleep 0.1; done
    fail "waiting for $2" "$1"
}
d=target/debug/droiduin

# ---- 1. the permission dialog over the app ----
mkdir -p "$t/prefix-ask/data/system"
printf '%s\n' '[default]' 'new_requests = "ask"' > "$t/prefix-ask/data/system/permissions.toml"
DROIDUIN_ROOT="$t/prefix-ask" timeout 120 $d run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.permission=1 tests/apks/popup/build/popup.apk \
    > "$t/permission.log" 2>&1 &
apid=$!
wait_for "$t/permission.log" '^I/SystemDialog: showing .com.example.popup: permission'
sleep 1
got=$(dump 1)
want="Popups | transient=false modal=false parent=- center=640,450
com.example.popup: permission | transient=true modal=true parent=Popups center=640,450"
[ "$got" = "$(printf '%s\n' "$want" | sort)" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "the permission dialog is not a modal child of the app's window" "$t/permission.log"
}
kill "$apid" 2> /dev/null || true
wait "$apid" 2> /dev/null || true
apid=""

# ---- 2. another app's activity for a result, over the caller ----
export DROIDUIN_ROOT="$t/prefix"
# Full logs for ipc-c's run, which the broker starts (its debug lines are waited for).
mkdir -p "$DROIDUIN_ROOT/data/system"
printf '[droiduin]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    > "$DROIDUIN_ROOT/data/system/settings.toml"
$d install --framework target/framework tests/apks/ipc-b/build/ipc-b.apk > /dev/null 2>&1
$d install --framework target/framework tests/apks/ipc-c/build/ipc-c.apk > /dev/null 2>&1
timeout 120 $d run --framework target/framework -J-Ddroiduin.density=1 \
    -J-Dipc.color_finish_ms=4000 -J-Dipc.display_wait_ms=8000 \
    com.example.ipc.b --component com.example.ipc.b.ShowActivity > "$t/show.log" 2>&1 &
apid=$!
wait_for "$DROIDUIN_ROOT/log/com.example.ipc.c.log" '^D/IpcC: color created'
sleep 1.5
got=$(dump 2)
want="IPC B | transient=false modal=false parent=- center=640,450
IPC C | transient=true modal=true parent=IPC B center=640,450"
[ "$got" = "$(printf '%s\n' "$want" | sort)" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "another app's activity for a result is not a modal child of the caller's window" \
        "$DROIDUIN_ROOT/log/com.example.ipc.c.log"
}
wait_for "$t/show.log" '^D/IpcB: color result 7 0$'
wait "$apid" 2> /dev/null || true
apid=""
$d stop com.example.ipc.c > /dev/null 2>&1 || true

# ---- 3. an app's install prompt over it (Aurora Store's case) ----
# The packages app commits a PackageInstaller session (sandboxed, with "install unknown
# apps"): its sandbox host runs `droiduin install`, whose dialog gets the window through the
# environment.
pkg=com.example.packages
$d install --framework target/framework tests/apks/packages/build/packages.apk > /dev/null 2>&1
printf '[app."%s"]\ninstall_packages = "true"\n' "$pkg" >> "$DROIDUIN_ROOT/data/system/permissions.toml"
timeout 120 $d run --framework target/framework -J-Ddroiduin.density=1 "$pkg" \
    --component "$pkg.MainActivity" --extra step=install > "$t/install.log" 2>&1 &
apid=$!
wait_for "$t/install.log" '^I/SystemDialog: showing .Packages: install app'
sleep 1
got=$(dump 3)
want="Packages | transient=false modal=false parent=- center=640,450
Packages: install app | transient=true modal=true parent=Packages center=640,450"
[ "$got" = "$(printf '%s\n' "$want" | sort)" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "the install prompt is not a modal child of the installing app's window" "$t/install.log"
}
echo "ok: parent-windows (the permission dialog, another app's activity for a result and the install prompt: modal children of the app's window, centered on it)"
