#!/bin/sh
# End-to-end app sandbox test: builds the sandbox test APK (tests/apks/sandbox: probes in
# Java and in its JNI library) and runs it headless with a fake HOME under target/ holding
# a secret file, an "open with" document and the socket of a private D-Bus bus
# (tests/hub/bus.conf: no service activation) with a fake notifications service on it, and
# a fake XDG user-dirs whose Download folder lies under target/. Per storage permission:
# - Allow: Java and native code can't read the secret or see the home (none of /home is
#   there but the paths the view binds, and /home can't be listed); /sdcard/Download is
#   the mapped host folder (files land there); getExternalFilesDir works; getObbDir reads an
#   expansion file in data/media/0 and other apps' OBB dirs are hidden; the opened file
#   reaches the app, also when the app already runs; su fails at once, run from Java
#   (missing) or a shell (the host's su is covered); D-Bus through the proxy allows
#   notifications, refuses another name, and the real bus socket is out of reach;
# - Allow privately: app-only storage, the host folder untouched, the same external files
#   and OBB dirs;
# - in every sandboxed run, the app granting itself the camera past the framework (its
#   natives, by reflection) is refused by the sandbox host: only the user grants, in
#   Droiduin's dialog outside the sandbox (tests/framework/popup.sh); with Full access the
#   app writes the store itself;
# - Don't allow: the same storage, the permission check says denied;
# - network interfaces: by every path an app has (java.net.NetworkInterface, also off the
#   main thread, getifaddrs,
#   if_nameindex, SIOCGIFCONF, rtnetlink, /sys/class/net, /proc/net, /proc/sys/net,
#   ConnectivityManager) the app sees lo and, when the host is online, wlan0 with MAC
#   02:00:00:00:00:00, and no host link name or MAC address; without the INTERNET permission
#   it gets no TCP socket, so a server on the host's loopback stays out of reach (the
#   network rules themselves: tests/framework/netescape.sh);
# - in every run with namespaces (sandboxed or Full access), the app is told Android's paths
#   (/storage/emulated/0, /data/user/0/<pkg>, ...), never the prefix's, and they work; shared
#   storage has Android's standard folders (Download, DCIM, ...);
# - Full access: nothing hidden but su, no proxy;
# - two prefixes running the app at once: each run keeps its own per-run dir and host
#   process, so "open with" and host requests (a setting) of each reach its own prefix;
# - nothing names the host's user (an installed copy of the app, its Leaks probe): in a
#   sandboxed run its environment, system properties (Android's user.home, user.name, user.dir
#   and java.home), working directory, mounts and memory map (read from Java and native code),
#   its own and the android package's paths, its class loader, /etc/passwd and /home hold
#   none of the user's name, home, the test's home or the prefix; unsandboxed, its
#   environment (but DROIDUIN_ROOT and the XDG dirs), working directory, user properties,
#   mounts and map don't;
# - DROIDUIN_NO_USERNS=1: unsandboxed, with the warning and the hub's status file; getObbDir
#   and the hand-built /sdcard/Android/obb/<pkg> path (through android.system.Os) still read
#   the expansion file; the paths reported are the prefix's (nothing is mapped).
# The bus socket lives in a short dir of its own in $XDG_RUNTIME_DIR (a path under the fake
# home would pass the sun_path limit), which the sandbox hides as well; the runs use that dir
# as their XDG_RUNTIME_DIR, so their sockets never land in the inherited one.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_VERBOSE=1
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/sandbox/build.sh > /dev/null
sh tests/build.sh -p droiduin
sh tests/build.sh -p dbus-lite --example fake_notifications

t=$PWD/target/framework-tests/sandbox
apk=$PWD/tests/apks/sandbox/build/sandbox.apk
pkg=com.example.sandbox
rm -rf "$t"
mkdir -p "$t/home/.config" "$t/Downloads"
printf s3cret > "$t/home/secret.txt"
printf 'opened-doc' > "$t/home/doc.txt"
echo "XDG_DOWNLOAD_DIR=\"$t/Downloads\"" > "$t/home/.config/user-dirs.dirs"
rt=$(mktemp -d "${XDG_RUNTIME_DIR:?}/sbx.XXXXXX")
bus=$rt/bus

dbus-daemon --config-file=tests/hub/bus.conf --address="unix:path=$bus" --nofork \
    > /dev/null 2>&1 &
daemon=$!
fake= first= second= server=
trap 'kill $daemon $fake $first $second $server 2>/dev/null || true; rm -rf "$rt"' EXIT
for _ in $(seq 50); do [ -S "$bus" ] && break; sleep 0.1; done
DBUS_SESSION_BUS_ADDRESS=unix:path=$bus target/debug/examples/fake_notifications \
    > "$t/fake.log" &
fake=$!
for _ in $(seq 50); do grep -q ready "$t/fake.log" 2>/dev/null && break; sleep 0.1; done

root=$t/prefix
user=$(id -un)
real_home=$(getent passwd "$(id -u)" | cut -d: -f6)
export HOME="$t/home" XDG_DATA_HOME="$t/xdg-data" DROIDUIN_ROOT="$root" XDG_RUNTIME_DIR="$rt"
export DROIDUIN_NOTIFICATIONS_BUS="unix:path=$bus"
unset XDG_CONFIG_HOME

fail=0
# run_app <storage answer> [permissions.toml app lines] -- runs the app, prints its lines
run_app() {
    mkdir -p "$root/data/system"
    printf '[app."%s"]\nstorage = "%s"\n%s\n' "$pkg" "$1" "${2:-}" \
        > "$root/data/system/permissions.toml"
    log=$(target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        "$apk" --view "$t/home/doc.txt" --extra "secret=$t/home/secret.txt" \
        --extra "home=$t/home" --extra "bus=$bus" 2>&1) || {
        echo "FAIL: droiduin run ($1) exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" > "$t/run-$1${2:+-full}.log"
    echo "$log" | grep '^D/Sandbox: ' || true
}
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}
# The paths the app is told where Android's are mapped, and shared storage's folders.
d=/data/user/0/$pkg
s=/storage/emulated/0
android_paths="D/Sandbox: paths ext=$s extfiles=$s/Android/data/$pkg/files download=$s/Download \
volume=$s data=$d files=$d/files cache=$d/cache codecache=$d/code_cache appdata=$d lib=$d/lib root=/data
D/Sandbox: files write=ok native=f libs=2"
folders="D/Sandbox: folders Alarms,Android,Audiobooks,DCIM,Documents,Download,Movies,Music,\
Notifications,Pictures,Podcasts,Recordings,Ringtones"
sandboxed() { # sandboxed <storage permission>
    echo "D/Sandbox: secret java=FileNotFoundException native=E2
D/Sandbox: home java=null native=E2
D/Sandbox: download write=ok,ok read=n,j
D/Sandbox: extfiles write=ok native=x
$android_paths
$folders
D/Sandbox: obb java=o os=o native=o others=1
D/Sandbox: permission storage=$1
D/Sandbox: raise camera=false
D/Sandbox: su exec=missing sh=failed
D/Sandbox: opened file java=opened-doc native=opened-doc
D/Sandbox: dbus allowed=reply refused=error:org.freedesktop.DBus.Error.AccessDenied direct=E2"
}
ext=$root/data/media/0/Android/data/$pkg/files/ext.txt
mkdir -p "$root/data/media/0/Android/obb/$pkg" "$root/data/media/0/Android/obb/com.example.other"
printf o > "$root/data/media/0/Android/obb/$pkg/main.1.obb"

got=$(run_app allow)
check "storage Allow" "$(sandboxed granted)" "$got"
[ "$(cat "$t/Downloads/java.txt" "$t/Downloads/native.txt" 2>&1)" = jn ] ||
    { echo "FAIL: Allow: files did not land in the mapped Download folder" >&2; fail=1; }
[ -f "$ext" ] || { echo "FAIL: Allow: no $ext" >&2; fail=1; }
grep -q '^GetCapabilities' "$t/fake.log" ||
    { echo "FAIL: the allowed call did not reach the notifications service" >&2; fail=1; }
grep -q 'sandboxed in' "$t/run-allow.log" || { echo "FAIL: no sandbox log line" >&2; fail=1; }
[ "$(cat "$root/data/system/sandbox_status")" = ok ] ||
    { echo "FAIL: sandbox_status is not ok" >&2; fail=1; }

# What could name the host's user, from an installed copy (the APK's own path is the test's).
target/debug/droiduin install --framework target/framework "$apk" > "$t/install.log" 2>&1 ||
    { echo "FAIL: install:" >&2; cat "$t/install.log" >&2; exit 1; }
leak_run() { # leak_run <log>: the Leaks probe
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" \
        --component .MainActivity --extra leaks=1 > "$1" 2>&1 ||
        { echo "FAIL: leak probe exited nonzero:" >&2; cat "$1" >&2; fail=1; }
    grep -qx 'D/Leaks: done' "$1" || { echo "FAIL: leak probe did not finish" >&2; fail=1; }
}
leaks() { # leaks <what> <lines>: fails for each of them that names the user
    for word in "/$user/" "/$user:" "$user:x:" "$real_home" "$HOME" "$root" "$PWD"; do
        found=$(printf '%s\n' "$2" | grep -F -- "$word" | head -3)
        [ -z "$found" ] ||
            { echo "FAIL: $1: names $word:" >&2; printf '%s\n' "$found" >&2; fail=1; }
    done
}
# Another app, installed with a grant: the app's /data/system (its own view, kept by the
# sandbox host) names neither, nor holds the access log.
printf 'com.example.other\t1\t1\tOther\t/p/base.apk\t0\t\t10999\n' \
    >> "$root/data/system/packages.list"
printf '[app."com.example.other"]\ncamera = "allow"\n' >> "$root/data/system/permissions.toml"
printf 'x\n' > "$root/data/system/permission_access.toml"
leak_run "$t/run-leaks.log"
check "the app's data/system" "D/Leaks: system ls packages.list,permissions.toml,queryable
D/Leaks: system package $pkg
D/Leaks: system grants [app.\"$pkg\"]" "$(grep '^D/Leaks: system ' "$t/run-leaks.log")"
leaks sandboxed "$(grep '^D/Leaks: ' "$t/run-leaks.log")"
for want in 'cwd /' 'prop user.home=' 'prop user.dir=/' 'prop java.home=/apex/com.android.art' \
    'prop java.class.path=/system/framework/framework.jar' \
    'android source=/system/framework/framework-res.apk public=/system/framework/framework-res.apk' \
    'home null'; do
    grep -qxF "D/Leaks: $want" "$t/run-leaks.log" ||
        { echo "FAIL: sandboxed leak probe: no \"$want\"" >&2; fail=1; }
done
for want in 'prop user\.name=u0_a[0-9]*' 'app source=/data/app/com\.example\.sandbox/base\.apk .*' \
    'stream /proc/self/maps .* /apex/com\.android\.art/lib/server/libjvm\.so' \
    'native /proc/self/maps .* /data/app/com\.example\.sandbox/.*' \
    'java /proc/self/mountinfo .* / /data .*' 'java /proc/self/mounts .* /system/framework .*' \
    'java /etc/passwd u0_a[0-9]*:x:.*'; do
    grep -qx "D/Leaks: $want" "$t/run-leaks.log" ||
        { echo "FAIL: sandboxed leak probe: no line like \"$want\"" >&2; fail=1; }
done
grep -q '^D/Leaks: java /proc/self/environ .*[^ ]' "$t/run-leaks.log" &&
    { echo "FAIL: /proc/self/environ still holds the launcher's environment" >&2; fail=1; }

# Network interfaces, with a server on the host's loopback that greets each connection.
python3 -c '
import socket
s = socket.socket()
s.bind(("127.0.0.1", 0))
s.listen(8)
print(s.getsockname()[1], flush=True)
while True:
    c, _ = s.accept()
    c.sendall(b"hello\n")
    c.close()
' > "$t/port" &
server=$!
for _ in $(seq 50); do [ -s "$t/port" ] && break; sleep 0.1; done
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$apk" \
    --component .MainActivity --extra "net=$(cat "$t/port")" > "$t/run-net.log" 2>&1 ||
    { echo "FAIL: network run exited nonzero:" >&2; cat "$t/run-net.log" >&2; fail=1; }
got=$(grep '^D/Sandbox: net ' "$t/run-net.log" || true)
for word in $(ls /sys/class/net | grep -vx -e lo -e wlan0) \
    $(cat /sys/class/net/*/address | grep -vx '00:00:00:00:00:00' | sort -u); do
    echo "$got" | grep -qF -- "$word" &&
        { echo "FAIL: network: the app sees the host's $word" >&2; fail=1; }
done
if [ -n "$(ip -4 route show default)" ]; then
    l=lo,wlan0 m=lo,mac=02:00:00:00:00:00,wlan0 route=wlan0 link=wlan0
else
    l=lo m=lo route= link=none
fi
check "network interfaces" "D/Sandbox: net NetworkInterface=$m
D/Sandbox: net NetworkInterface thread=$m
D/Sandbox: net ifaddrs=$m
D/Sandbox: net nameindex=$l
D/Sandbox: net ifconf=$m
D/Sandbox: net netlink=$m
D/Sandbox: net /sys/class/net=$l
D/Sandbox: net /sys/devices/virtual/net=$l
D/Sandbox: net /sys/class/ieee80211=
D/Sandbox: net /proc/sys/net/ipv4/conf=all,default,$l
D/Sandbox: net java /sys/class/net=$l
D/Sandbox: net /proc/net/dev=$l
D/Sandbox: net /proc/self/net/dev=$l
D/Sandbox: net /proc/1/net/dev=$l
D/Sandbox: net /proc/thread-self/net/dev=$l
D/Sandbox: net /proc/net/route=$route
D/Sandbox: net /proc/net/if_inet6=$l
D/Sandbox: net /proc/net/arp=
D/Sandbox: net /proc/net/ipv6_route=$l
D/Sandbox: net /proc/net/igmp=$l
D/Sandbox: net LinkProperties=$link
D/Sandbox: net loopback=BindException" "$got"
kill $server

for answer in private deny; do
    rm -f "$t/Downloads/"* "$ext"
    want=granted
    [ $answer = deny ] && want=denied
    got=$(run_app $answer)
    check "storage $answer" "$(sandboxed $want)" "$got"
    [ -z "$(ls "$t/Downloads")" ] ||
        { echo "FAIL: $answer: the host Download folder was written" >&2; fail=1; }
    [ -f "$root/data/media/private/$pkg/Download/java.txt" ] ||
        { echo "FAIL: $answer: no app-only storage" >&2; fail=1; }
    [ -f "$ext" ] || { echo "FAIL: $answer: no $ext" >&2; fail=1; }
done

# "Open with" while the app runs: the second run hands the file to the running sandbox.
printf 'second-doc' > "$t/home/doc2.txt"
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$apk" \
    --view "$t/home/doc.txt" --extra "secret=$t/home/secret.txt" --extra "home=$t/home" \
    --extra "bus=$bus" --extra stay=1 > "$t/run-stay.log" 2>&1 &
first=$!
for _ in $(seq 300); do grep -q '^D/Sandbox: dbus' "$t/run-stay.log" && break; sleep 0.1; done
target/debug/droiduin run --framework target/framework "$apk" --view "$t/home/doc2.txt" \
    > "$t/run-second.log" 2>&1 || { echo "FAIL: second run:" >&2; cat "$t/run-second.log" >&2; fail=1; }
for _ in $(seq 100); do kill -0 $first 2> /dev/null || break; sleep 0.1; done
kill $first 2> /dev/null && { echo "FAIL: the running app did not finish" >&2; fail=1; }
check "open with, running" "D/Sandbox: reopened java=second-doc native=second-doc" \
    "$(grep '^D/Sandbox: reopened' "$t/run-stay.log" || true)"

# The same package from a second prefix at once: the first run's per-run dir and host process
# survive the second's start, and each app's "open with" file and setting write (a request to
# its host process) reach its own run and prefix.
root2=$t/prefix2
mkdir -p "$root2/data/system"
cp "$root/data/system/permissions.toml" "$root2/data/system/"
printf 'doc-a' > "$t/home/doc-a.txt"
printf 'doc-b' > "$t/home/doc-b.txt"
stay() { # stay <prefix> <log>: starts the app waiting for a second "open with"
    DROIDUIN_ROOT=$1 target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 "$apk" --view "$t/home/doc.txt" \
        --extra "secret=$t/home/secret.txt" --extra "home=$t/home" --extra "bus=$bus" \
        --extra stay=1 > "$2" 2>&1 &
    for _ in $(seq 300); do grep -q '^D/Sandbox: dbus' "$2" && break; sleep 0.1; done
}
stay "$root" "$t/run-stay-a.log"
first=$!
stay "$root2" "$t/run-stay-b.log"
second=$!
hosts=$(find "$rt/droiduin" -name host -type s | wc -l)
[ "$hosts" = 2 ] || { echo "FAIL: two prefixes: $hosts host sockets, not 2" >&2; fail=1; }
for run in "a $root" "b $root2"; do
    set -- $run
    DROIDUIN_ROOT=$2 target/debug/droiduin run --framework target/framework "$apk" \
        --view "$t/home/doc-$1.txt" --extra "mark=$1" > "$t/run-reopen-$1.log" 2>&1 ||
        { echo "FAIL: reopen $1:" >&2; cat "$t/run-reopen-$1.log" >&2; fail=1; }
done
for pid in $first $second; do
    for _ in $(seq 100); do kill -0 $pid 2> /dev/null || break; sleep 0.1; done
    kill $pid 2> /dev/null && { echo "FAIL: an app of two prefixes did not finish" >&2; fail=1; }
done
for run in "a $root" "b $root2"; do
    set -- $run
    check "two prefixes, $1" "D/Sandbox: mark put=true
D/Sandbox: reopened java=doc-$1 native=doc-$1" \
        "$(grep -e '^D/Sandbox: mark' -e '^D/Sandbox: reopened' "$t/run-stay-$1.log" || true)"
    check "two prefixes, $1's setting" "sandbox_mark = \"$1\"" \
        "$(grep '^sandbox_mark' "$2/data/system/settings.toml" 2>&1 || true)"
done

got=$(run_app allow 'full_access = "true"')
home_count=$(ls -A "$t/home" | wc -l)
check "Full access" "D/Sandbox: secret java=s3cret native=s3cret
D/Sandbox: home java=$home_count native=$home_count
D/Sandbox: download write=ok,ok read=n,j
D/Sandbox: extfiles write=ok native=x
$android_paths
$folders
D/Sandbox: obb java=o os=o native=o others=1
D/Sandbox: permission storage=granted
D/Sandbox: raise camera=true
D/Sandbox: su exec=missing sh=failed
D/Sandbox: opened file java=opened-doc native=opened-doc
D/Sandbox: dbus allowed=reply refused=error:org.freedesktop.DBus.Error.ServiceUnknown direct=reply" \
    "$got"

# Unsandboxed, what can be cleaned without namespaces.
DROIDUIN_NO_USERNS=1 leak_run "$t/run-leaks-host.log"
leaks unsandboxed "$(grep -e '^D/Leaks: env ' -e '^D/Leaks: cwd ' -e '^D/Leaks: prop user\.' \
    -e '^D/Leaks: [a-z]* /proc/self/m' "$t/run-leaks-host.log" |
    grep -v -e '^D/Leaks: env DROIDUIN_ROOT=' -e '^D/Leaks: env XDG_[A-Z]*_HOME=' \
        -e '^D/Leaks: env DBUS_SESSION_BUS_ADDRESS=' -e '^D/Leaks: env XDG_RUNTIME_DIR=' \
        -e '^D/Leaks: env WAYLAND_DISPLAY=')"
# (The bus, runtime dir and display are kept as given: on a desktop they are under /run/user,
# here the test's own under target/.)
grep -qx 'D/Leaks: cwd /' "$t/run-leaks-host.log" ||
    { echo "FAIL: unsandboxed leak probe: the working dir is not /" >&2; fail=1; }

got=$(DROIDUIN_NO_USERNS=1 run_app private)
echo "$got" | grep -q '^D/Sandbox: secret java=s3cret' ||
    { echo "FAIL: no-userns run did not run on the host: $got" >&2; fail=1; }
echo "$got" | grep -q '^D/Sandbox: obb java=o os=o ' ||
    { echo "FAIL: no-userns run did not read its OBB file (also by /sdcard path): $got" >&2
        fail=1; }
# No namespaces: no Android paths to report, the prefix's stay.
echo "$got" | grep -q "^D/Sandbox: paths ext=$root/data/media/private/$pkg .* data=$root/data/data/$pkg " ||
    { echo "FAIL: no-userns run did not report the prefix's paths: $got" >&2; fail=1; }
echo "$got" | grep -qx "$folders" ||
    { echo "FAIL: no-userns run's storage lacks the standard folders: $got" >&2; fail=1; }
grep -q '^W/droiduin: not sandboxed on this system' "$t/run-private.log" ||
    { echo "FAIL: no-userns run logged no warning" >&2; fail=1; }
grep -q '^unavailable: ' "$root/data/system/sandbox_status" ||
    { echo "FAIL: sandbox_status does not say unavailable" >&2; fail=1; }

[ $fail = 0 ] && echo "sandbox: all checks passed"
exit $fail
