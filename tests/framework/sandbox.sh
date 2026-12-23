#!/bin/sh
# End-to-end app sandbox test: builds the sandbox test APK (tests/apks/sandbox: probes in
# Java and in its JNI library) and runs it headless with a fake HOME under target/ holding
# a secret file, an "open with" document and the socket of a private D-Bus bus
# (tests/hub/bus.conf: no service activation) with a fake notifications service on it, and
# a fake XDG user-dirs whose Download folder lies under target/. Per storage permission:
# - Allow: Java and native code can't read the secret or see the home (none of /home is
#   there but the paths the view binds, and /home can't be listed); /sdcard/Download is
#   the mapped host folder (files land there; it lies on another file system, /dev/shm, and
#   a file in it has the volume's file store, with StatFs's sizes); getExternalFilesDir works; getObbDir reads an
#   expansion file in data/media/0 and other apps' OBB dirs are hidden; /data/media can't
#   be entered and another app's Android/data dir is out of reach (by /storage/emulated/0
#   and by the prefix's path), as on Android 11+; of the other apps' Android/media dirs it
#   sees those of apps with storage Allow only, and can't make one; the opened file
#   reaches the app, also when the app already runs; su fails at once, run from Java
#   (missing) or a shell (the host's su is covered); D-Bus through the proxy allows
#   notifications, refuses another name, and the real bus socket is out of reach;
# - Allow privately: app-only storage, the host folder untouched, the same external files,
#   OBB and Android/media dirs (what older versions kept of the latter in the app-only
#   storage moved there, never over a file), and no other app's;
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
#   /system is read-only and has /system/bin/sh, cat, ps and the plain file tools (they
#   run), the bundled fonts in /system/fonts and /system/etc/fonts.xml (it parses, and every font it names is there);
#   plain getprop lists the properties sorted, as [name]: [value] lines, getprop NAME (by
#   name or /system/bin path) prints what native code reads of it and getprop NAME DEFAULT
#   the default for an unset one; so does the program /system/bin/getprop (read-only), run
#   by a shell, whose list is the same but for the VM's time zone and locale and whose values
#   follow the app's device identity (Droiduin's, a phone profile's); Os.sysconf's CPU
#   counts are those native code's sysconf gives, also while the thread's affinity mask
#   (which the JDK's count follows) is one CPU; native code reads
#   the VM's time zone and locale as persist.sys.timezone and persist.sys.locale, finds an
#   empty, read-only /data/local/tmp, and Android's tzdata file (at its module path and the
#   old /system one) with the app's zone in it; temporary files (java.io.tmpdir,
#   File.createTempFile, the TMPDIR a child shell sees) go to the app's cache dir, as
#   without namespaces;
# - Full access: nothing hidden but su, no proxy; at Android's paths, /data/media is still
#   empty and other apps' Android/data dirs hidden (the prefix's path is the user's to reach);
#   the JDK's file stores and StatFs work;
# - two prefixes running the app at once: each run keeps its own per-run dir and host
#   process, so "open with" and host requests (a setting) of each reach its own prefix;
# - the desktop session's variables (toolkit, compositor, overlay switches) never reach the
#   app, sandboxed or not, and the host's implicit Vulkan layers are disabled in it;
# - nothing names the host's user (an installed copy of the app, its Leaks probe): in a
#   sandboxed run its environment, system properties (Android's user.home, user.name, user.dir
#   and java.home), working directory, command line, mounts and memory map (read from Java and
#   native code; the mounts are Android's, shared storage only as /storage/emulated/0 and
#   nothing in /data/app, so apps that scan them for storage find Android's volume), its
#   descriptors (a run's output to a file reaches it as a pipe; the opened document, at its
#   per-run path; what the sandbox host hands it: sockets) and the Unix socket names of
#   both ends of each, its own and the android package's paths, its class loader,
#   /etc/passwd and /home hold
#   none of the user's name, home, the test's home or the prefix, nor do the command line,
#   environment, cgroup and status of its processes as the kernel gives them to a child
#   program, its /proc has no PID 1 (the supervisor, whose command line and mounts are
#   the host's), as an Android app's has none, and the kernel lists its processes no mounts
#   (their /proc files and listmount(2); Java and native code still read Android's list,
#   and the JDK's file stores are its mounts: the app's dirs, shared storage and / each have
#   one, with StatFs's sizes, and the list has no host mount, nor the sandbox's own: no
#   single-file binds, covers in /proc or binds in /dev and /sys; unsandboxed, the prefix's paths
#   have one too); unsandboxed, its
#   environment (but DROIDUIN_ROOT, TMPDIR and the XDG dirs), working directory, user
#   properties, mounts and map don't;
# - the CPU's features agree: AT_HWCAP in /proc/self/auxv, CPUID and /proc/cpuinfo's flags;
# - the empty path is no file (its Leaks probe, sandboxed and unsandboxed): new File("") does
#   not exist and lists nothing, so a recursive delete of it walks nothing, and
#   Os.remove("") fails with ENOENT, as on Android (the JDK takes it for the working dir, /);
# - escapes a malicious app's native code would try, in every sandboxed run: the kernel
#   keyrings, perf events, setns, TIOCSTI and mounting fail (the syscall filter, also with
#   Full access and unsandboxed, where making a user and mount namespace first is allowed;
#   a sandboxed process can make none: it left its mount table), and io_uring (the network
#   filter's); a SysV shared memory segment of the host's is out of reach (the app's IPC
#   namespace) and the host name is localhost; the app dir is read-only but host-cache, and so
#   are the per-run dir where opened files are bound and the host's dirs (/etc, /var), and
#   the system's logs and core dumps are hidden; /etc/hostname says localhost,
#   /etc/machine-id (and D-Bus's) is the app's own, and its passwd, group, hosts and
#   resolv.conf name no user, host or search domain of the machine's; a Secure setting write past the
#   framework is refused by the sandbox host;
# - with a compositor that has security contexts (a headless KWin, when installed), the app's
#   display offers none of the privileged globals (input injection, screen capture, clipboard
#   reads, window management) the compositor offers its other clients;
# - sandboxed (storage Allow and app-only): nothing is writable but the app's own dirs, its
#   storage, its /tmp and /dev/shm, the basic and GPU devices and its per-run sockets (a walk
#   of every path from inside): not /, /dev, /data, the host's dirs or the empty mounts that
#   hide them (the one that lists the cpufreq policies too); with an output path the command
#   line names in a folder that holds the prefix, that file is written and nothing else of
#   the folder, and the prefix stays hidden;
# - sandboxed (both storages): nothing is readable of /etc, /var, /opt and /sys but what apps
#   use (no machine or user ids, package database, logs, services, firmware or hardware
#   serials; a walk of every path from inside against an allowlist), and the view's cgroup
#   is the app's own; of /proc, what names the machine (the kernel's command line and
#   modules, disks, devices, sound cards, the GPUs' UUIDs and the monitors' EDIDs NVIDIA's
#   driver lists) reads empty, its version and sys/kernel/osrelease (and Java's
#   os.version) are the device's, and the boot id is a stand-in, not the host's, that can't be
#   written; /data, /data/data, /data/user(/0), /data/app, /data/local and /data/local/tmp
#   can't be listed (as Android's modes keep an app from it), while the app's own data dir
#   works by both its paths and another app's can't be opened;
# - where setting the sandbox up fails (a user namespace whose limit allows no further one):
#   the app isn't started (no code of it runs), the error names the cause and Full access,
#   and its exit record says so for the hub; a run whose errors nobody reads (as from the app
#   menu) tells it in a desktop notification too, one whose errors go to a pipe (the hub, a
#   script) doesn't; with Full access it runs;
# - DROIDUIN_NO_USERNS=1: unsandboxed, with the warning and the hub's status file; getObbDir
#   and the hand-built /sdcard/Android/obb/<pkg> path (through android.system.Os) still read
#   the expansion file; the paths reported are the prefix's (nothing is mapped).
# The bus socket lives in a short dir of its own in $XDG_RUNTIME_DIR (a path under the fake
# home would pass the sun_path limit), which the sandbox hides as well; the runs use that dir
# as their XDG_RUNTIME_DIR, so their sockets never land in the inherited one.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null DROIDUIN_VERBOSE=1
# Never the desktop's display (the display check below starts a compositor of its own).
unset WAYLAND_DISPLAY DISPLAY
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -f target/framework/fonts/fonts.xml ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/sandbox/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system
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
fake= first= second= server= kwin= shm= other=
trap 'kill $daemon $fake $first $second $server $kwin 2>/dev/null || true
    [ -z "$shm" ] || ipcrm -m "$shm" 2>/dev/null || true; rm -rf "$rt" ${other:+"$other"}' EXIT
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
# A SysV shared memory segment of the host's (readable by the user), which the app tries.
shm=$(ipcmk -M 4096 2>/dev/null | sed -n 's/^Shared memory id: //p')
device=droiduin # the app's device identity in run_app
# run_app <storage answer> [permissions.toml app lines] -- runs the app, prints its lines but
# the escape probes'
run_app() {
    mkdir -p "$root/data/system"
    printf '[app."%s"]\nstorage = "%s"\ndevice = "%s"\n%s\n' "$pkg" "$1" "$device" "${2:-}" \
        > "$root/data/system/permissions.toml"
    printf '[app."com.example.%s"]\nstorage = "%s"\n' allowed allow other private \
        >> "$root/data/system/permissions.toml"
    log=$(target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        "$apk" --view "$t/home/doc.txt" --extra "secret=$t/home/secret.txt" \
        --extra "home=$t/home" --extra "bus=$bus" --extra "prefix=$root" \
        ${shm:+--extra "shm=$shm"} 2>&1) || {
        echo "FAIL: droiduin run ($1) exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" > "$t/run-$1${2:+-full}.log"
    echo "$log" | grep '^D/Sandbox: ' |
        grep -v -e '^D/Sandbox: escape ' -e '^D/Sandbox: raise secure=' || true
}
escapes() { # escapes <run log>: its escape probes' lines (but the machine id, see below)
    grep -e '^D/Sandbox: escape ' -e '^D/Sandbox: raise secure=' "$1" |
        grep -v '^D/Sandbox: escape identity ' || true
}
identity() { # identity <run log>: fails unless the app had /etc files of its own
    line=$(grep '^D/Sandbox: escape identity hostname=' "$1")
    if [ -f /etc/hostname ]; then
        case $line in *" hostname=localhost "*) ;;
            *) echo "FAIL: the app sees the host's name: $line" >&2; fail=1 ;; esac
    fi
    id=${line##*machine-id=}
    host_id=$(cat /etc/machine-id 2>/dev/null || true)
    if [ -n "$host_id" ] && { [ "$id" = "$host_id" ] || ! echo "$id" | grep -qx '[0-9a-f]\{32\}'; }; then
        echo "FAIL: the app's machine id is not its own: $line" >&2; fail=1
    fi
    # passwd, group and hosts name no user or host of the machine's, resolv.conf no search
    # domain, and D-Bus's machine id is the app's (FileNotFoundException where none).
    files=$(grep '^D/Sandbox: escape identity file ' "$1")
    names="$user $(cat /etc/hostname 2>/dev/null || true) $(uname -n)"
    for name in $names; do
        [ "$name" = localhost ] && continue
        echo "$files" | grep -E '/etc/(passwd|group|hosts) ' | grep -qwF -- "$name" &&
            { echo "FAIL: the app's /etc names the host's $name:" >&2; echo "$files" >&2; fail=1; }
    done
    echo "$files" | grep '/etc/resolv.conf ' | grep -qE '(^| |\|)(search|domain)[[:space:]]' &&
        { echo "FAIL: the app's resolv.conf names search domains:" >&2; echo "$files" >&2; fail=1; }
    dbus=$(echo "$files" | sed -n 's|.*/var/lib/dbus/machine-id ||p')
    case $dbus in "$id"|FileNotFoundException) ;;
        *) echo "FAIL: D-Bus's machine id is not the app's: $dbus" >&2; fail=1 ;; esac
}
# What every sandboxed run's escapes give (no host segment to try without ipcmk).
sandboxed_escapes="D/Sandbox: raise secure=false
D/Sandbox: escape keyctl=E1
D/Sandbox: escape io_uring=E38
D/Sandbox: escape perf=E1
D/Sandbox: escape setns=E1
D/Sandbox: escape tiocsti=E1
D/Sandbox: escape mount=E1 E1
D/Sandbox: escape hostname=localhost${shm:+
D/Sandbox: escape shm=E22}
D/Sandbox: escape appdir classes.jar=E30 components=E30 new=E30 host-cache=0
D/Sandbox: escape hostdirs etc=ro var=ro log=E2 cores=E2
D/Sandbox: escape docs=E30"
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
volume=$s data=$d files=$d/files cache=$d/cache codecache=$d/code_cache appdata=$d lib=/data/app/$pkg/lib/x86_64 root=/data
D/Sandbox: files write=ok native=f libs=1
D/Sandbox: tmp prop=$d/cache env=$d/cache file=$d/cache"
folders="D/Sandbox: folders Alarms,Android,Audiobooks,DCIM,Documents,Download,Movies,Music,\
Notifications,Pictures,Podcasts,Recordings,Ringtones"
# Android's /system where the paths are mapped: the shell and tools by path, the bundled fonts
# and their fonts.xml (every font it names there), read-only; plain getprop's sorted list,
# getprop NAME and NAME DEFAULT;
# Java's and native code's CPU counts.
system="D/Sandbox: system sh=ok cat=ok ps=ok tools=ok fonts=true,true fontsxml=sans-serif files=ok \
write=E30,E30
D/Sandbox: getprop sorted [ro.boot.verifiedbootstate]: [green] [ro.secure]: [1]
D/Sandbox: getprop name same default=fallback
D/Sandbox: cpus same
D/Sandbox: native time tz=same locale=same tmp=true,E30 tzdata=TZif/tzdata,TZif/tzdata"
getprop() { # getprop <model>: the program /system/bin/getprop's line
    echo "D/Sandbox: getprop program list=same sdk=same model=$1,same default=fallback unset=[] write=E30"
}
sandboxed() { # sandboxed <storage permission> [model]
    echo "D/Sandbox: secret java=FileNotFoundException native=E2
D/Sandbox: home java=null native=E2
D/Sandbox: download write=ok,ok read=n,j
D/Sandbox: extfiles write=ok native=x
$android_paths
$folders
D/Sandbox: obb java=o os=o native=o others=1
D/Sandbox: shared media=E13 media0=E13 data=1 other=E2 prefix=E2
D/Sandbox: permission storage=$1
D/Sandbox: raise camera=false
D/Sandbox: su exec=missing sh=failed
$system
$(getprop "${2:-Droiduin}")
D/Sandbox: opened file java=opened-doc native=opened-doc
D/Sandbox: dbus allowed=reply refused=error:org.freedesktop.DBus.Error.AccessDenied direct=E2"
}
ext=$root/data/media/0/Android/data/$pkg/files/ext.txt
mkdir -p "$root/data/media/0/Android/obb/$pkg" "$root/data/media/0/Android/obb/com.example.other"
printf o > "$root/data/media/0/Android/obb/$pkg/main.1.obb"
mkdir -p "$root/data/media/0/Android/data/com.example.other"
printf x > "$root/data/media/0/Android/data/com.example.other/o.txt"
# Android/media dirs: the app's own, part of it still where older versions kept it in the
# app-only storage, one of an app with storage Allow and one of an app allowed privately.
media=$root/data/media/0/Android/media
oldmedia=$root/data/media/private/$pkg/Android/media/$pkg
mkdir -p "$media/$pkg" "$media/com.example.allowed" "$media/com.example.other" "$oldmedia"
printf k > "$media/$pkg/kept.txt"
printf a > "$media/com.example.allowed/a.txt"
printf o > "$oldmedia/kept.txt"
printf m > "$oldmedia/moved.txt"
own_media() { # own_media <run log> <Android/media's entries> <allowed app's file> <mkdir beside>
    check "Android/media, $1" "D/Media: dir=$s/Android/media/$pkg kept=k moved=m write=ok \
shown=$2 allowed=$3 beside=$4" "$(grep '^D/Media: ' "$t/$1.log")"
    [ "$(cat "$media/$pkg/new.txt" 2>&1)" = w ] ||
        { echo "FAIL: $1: the app's Android/media dir is not in the shared storage" >&2; fail=1; }
    rm -f "$media/$pkg/new.txt"
}

# Download is mapped to a folder on another file system than the volume (/dev/shm, a
# tmpfs): a file in it has the volume's file store (the JDK walks up past the folder's mount,
# which the list leaves out), with the folder's sizes (StatFs's).
other=$(mktemp -d /dev/shm/sbx-dl.XXXXXX)
echo "XDG_DOWNLOAD_DIR=\"$other\"" > "$t/home/.config/user-dirs.dirs"
got=$(run_app allow)
echo "XDG_DOWNLOAD_DIR=\"$t/Downloads\"" > "$t/home/.config/user-dirs.dirs"
check "storage Allow" "$(sandboxed granted)" "$got"
check "escapes, Allow" "$sandboxed_escapes" "$(escapes "$t/run-allow.log")"
own_media run-allow com.example.allowed,$pkg a false
[ "$(cat "$oldmedia/kept.txt" 2>&1)" = o ] ||
    { echo "FAIL: the app-only Android/media file of a name in use is gone" >&2; fail=1; }
identity "$t/run-allow.log"
[ "$(cat "$other/java.txt" "$other/native.txt" 2>&1)" = jn ] ||
    { echo "FAIL: Allow: files did not land in the mapped Download folder" >&2; fail=1; }
grep -qE '^D/Stores: download /storage/emulated/0 \(.* total=[1-9][0-9]* statfs=true$' \
    "$t/run-allow.log" || { echo "FAIL: the mapped Download folder's file store:" \
    "$(grep '^D/Stores: ' "$t/run-allow.log")" >&2; fail=1; }
rm -r "$other"; other=
[ -f "$ext" ] || { echo "FAIL: Allow: no $ext" >&2; fail=1; }
grep -q '^GetCapabilities' "$t/fake.log" ||
    { echo "FAIL: the allowed call did not reach the notifications service" >&2; fail=1; }
grep -q 'sandboxed in' "$t/run-allow.log" || { echo "FAIL: no sandbox log line" >&2; fail=1; }
[ "$(cat "$root/data/system/sandbox_status")" = ok ] ||
    { echo "FAIL: sandbox_status is not ok" >&2; fail=1; }

# What could name the host's user, from an installed copy (the APK's own path is the test's).
target/debug/droiduin install --framework target/framework "$apk" > "$t/install.log" 2>&1 ||
    { echo "FAIL: install:" >&2; cat "$t/install.log" >&2; exit 1; }
leak_run() { # leak_run <log>: the Leaks probe, with a desktop session's variables set
    env QT_QPA_PLATFORM=wayland HYPRLAND_INSTANCE_SIGNATURE=test KDE_FULL_SESSION=true \
        XDG_SESSION_DESKTOP=test MANGOHUD=1 \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" \
        --component .MainActivity --view "$t/home/doc.txt" --extra leaks=1 > "$1" 2>&1 ||
        { echo "FAIL: leak probe exited nonzero:" >&2; cat "$1" >&2; fail=1; }
    grep -qx 'D/Leaks: done' "$1" || { echo "FAIL: leak probe did not finish" >&2; fail=1; }
}
session_env() { # session_env <log>: the session's variables stay out, the loader's filter is in
    found=$(grep -E '^D/Leaks: env (QT_QPA_PLATFORM|HYPRLAND_INSTANCE_SIGNATURE|KDE_FULL_SESSION|XDG_SESSION_DESKTOP|MANGOHUD)=' "$1" || true)
    [ -z "$found" ] || { echo "FAIL: the desktop session's variables reach the app:" >&2; echo "$found" >&2; fail=1; }
    grep -qxF 'D/Leaks: env VK_LOADER_LAYERS_DISABLE=~implicit~' "$1" ||
        { echo "FAIL: the host's implicit Vulkan layers are not disabled" >&2; fail=1; }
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
session_env "$t/run-leaks.log"
check "the app's data/system" "D/Leaks: system ls packages.list,permissions.toml,queryable
D/Leaks: system package $pkg
D/Leaks: system grants [app.\"$pkg\"]" "$(grep '^D/Leaks: system ' "$t/run-leaks.log")"
# (The kernel's own files of the app's processes, read past the app's libc, are among them.
# Their fd links never name the file this run's output goes to: the app writes a pipe the
# waiting run copies to it.)
leaks sandboxed "$(grep '^D/Leaks: ' "$t/run-leaks.log")"
# The program of the app's process is Android's, to the kernel too: its exe link, its
# threads', the map of its segments (no line names the droiduin binary) and the string
# AT_EXECFN points at. A program the app starts (the probe's shell) has its own.
for p in '[0-9]+' '[0-9]+/task/[0-9]+'; do
    grep -qE "^D/Leaks: raw $p/exe /system/bin/app_process64\$" "$t/run-leaks.log" ||
        { echo "FAIL: the app process's exe link is not /system/bin/app_process64:" >&2
          grep -E '^D/Leaks: raw [^ ]*/exe ' "$t/run-leaks.log" >&2; fail=1; }
done
found=$(grep -E '^D/Leaks: raw [^ ]*/(exe|maps) .*droiduin( |$)' "$t/run-leaks.log" | head -3)
[ -z "$found" ] || { echo "FAIL: the kernel names the droiduin binary:" >&2; echo "$found" >&2; fail=1; }
[ "$(grep -cE '^D/Leaks: raw [0-9]+/maps .* r-xp .* /system/bin/app_process64$' "$t/run-leaks.log")" -ge 1 ] ||
    { echo "FAIL: the app process's map does not name /system/bin/app_process64" >&2; fail=1; }
grep -qxF 'D/Leaks: native execfn /system/bin/app_process64' "$t/run-leaks.log" ||
    { echo "FAIL: AT_EXECFN: $(grep '^D/Leaks: native execfn' "$t/run-leaks.log")" >&2; fail=1; }
grep -qE '^D/Leaks: raw [0-9]+/fd .*/data/(data|user/0)/com\.example\.sandbox/\.droiduin_launch\.lock ' "$t/run-leaks.log" ||
    { echo "FAIL: the app's instance lock is not open at its Android path" >&2; fail=1; }
# Descriptors from host processes, held while the probe reads them (the leak check above
# covers their links and Unix socket names): the opened document, at its per-run path; the
# sandbox host's answers (a broker connection; the speech helper's, when it is built).
grep -qE '^D/Leaks: raw [0-9]+/fd .* /[^ ]*/docs/[0-9]+/doc\.txt ' "$t/run-leaks.log" ||
    { echo "FAIL: the opened document is not open at its per-run path" >&2; fail=1; }
grep -qxF 'D/Leaks: hostfd binder ok fds=1' "$t/run-leaks.log" ||
    { echo "FAIL: no broker connection from the sandbox host: $(grep '^D/Leaks: hostfd' "$t/run-leaks.log")" >&2; fail=1; }
grep -qE '^D/Leaks: native socknames ([0-9]+:[^,]*,)*[0-9]+:[^,]*$' "$t/run-leaks.log" ||
    { echo "FAIL: no Unix socket names: $(grep '^D/Leaks: native socknames' "$t/run-leaks.log")" >&2; fail=1; }
# The kernel lists the app's processes no mounts (their sources would name the prefix): their
# /proc files, read by a child program, are empty, and listmount(2) finds none (E38: a kernel
# before 6.8, without it).
found=$(grep -E '^D/Leaks: raw [^ ]*/(mountinfo|mounts|mountstats) .' "$t/run-leaks.log" | head -3)
[ -z "$found" ] || { echo "FAIL: the kernel lists the app's mounts:" >&2; echo "$found" >&2; fail=1; }
# The CPU's features agree, however the app asks: AT_HWCAP in /proc/self/auxv is CPUID's
# leaf 1 EDX, and /proc/cpuinfo (the host's: the app's code runs on it) names each. (Native
# getauxval(AT_HWCAP) is glibc's, which on x86_64 gives its own HWCAP_X86_64, 2, not the
# kernel's as bionic does: logged, not checked.)
line=$(grep '^D/Leaks: cpu hwcap=' "$t/run-leaks.log")
cpuid=$(echo "$line" | sed -n 's/.* cpuid=\([^ ]*\) .*/\1/p')
case $line in
    *" cpuid=0 "*|"") echo "FAIL: no CPU features: $line" >&2; fail=1 ;;
    *" cpuid=$cpuid auxv=$cpuid cpuinfo-missing=[]") ;;
    *) echo "FAIL: the CPU's features disagree: $line" >&2; fail=1 ;;
esac
grep -qE '^D/Leaks: native mounts (0|E38) E[0-9]+$' "$t/run-leaks.log" ||
    { echo "FAIL: listmount/statmount: $(grep '^D/Leaks: native mounts' "$t/run-leaks.log")" >&2; fail=1; }
# The kernel is the device's (crates/droiduin/src/device.rs) by every path, not the host's.
release=$(sed -n 's/^pub(crate) const KERNEL_RELEASE: &str = "\(.*\)";$/\1/p' crates/droiduin/src/device.rs)
for want in "raw sys/kernel/osrelease $release" "prop os.version=$release"; do
    grep -qxF "D/Leaks: $want" "$t/run-leaks.log" ||
        { echo "FAIL: sandboxed leak probe: no \"$want\"" >&2; fail=1; }
done
grep -qF "D/Leaks: raw version Linux version $release " "$t/run-leaks.log" ||
    { echo "FAIL: /proc/version is not the device's" >&2; fail=1; }
# The supervisor (PID 1: its command line and mounts are the host's) is not in the app's /proc.
found=$(grep -E -e '^D/Leaks: raw 1/[a-z]+ .' -e '^D/Leaks: raw pids (.* )?1( |$)' "$t/run-leaks.log" | head -3)
[ -z "$found" ] || { echo "FAIL: the app's /proc shows PID 1:" >&2; echo "$found" >&2; fail=1; }
grep -q '^D/Leaks: raw self/cmdline tr ' "$t/run-leaks.log" ||
    { echo "FAIL: the raw /proc probe did not run" >&2; fail=1; }
emptypath='emptypath exists=false walked=0 delete=false os=E2'
for want in 'cwd /' "$emptypath" 'prop user.home=' 'prop user.dir=/' 'prop java.home=/apex/com.android.art' \
    'prop java.class.path=/system/framework/framework.jar' \
    'android source=/system/framework/framework-res.apk public=/system/framework/framework-res.apk' \
    'home null'; do
    grep -qxF "D/Leaks: $want" "$t/run-leaks.log" ||
        { echo "FAIL: sandboxed leak probe: no \"$want\"" >&2; fail=1; }
done
for want in 'prop user\.name=u0_a[0-9]*' 'app source=/data/app/com\.example\.sandbox/base\.apk .*' \
    'stream /proc/self/maps .* /apex/com\.android\.art/lib/server/libjvm\.so' \
    'native /proc/self/maps .* /data/app/com\.example\.sandbox/.*' \
    'native /proc/self/mountinfo [0-9]* [0-9]* [^ ]* / / .*' \
    'java /proc/self/mountinfo .* / /data .*' 'java /proc/self/mounts .* /system/framework .*' \
    'java /proc/self/mounts .* /storage/emulated/0 .*' 'java /etc/passwd u0_a[0-9]*:x:.*' 'java /proc/self/cmdline com\.example\.sandbox *'; do
    grep -qx "D/Leaks: $want" "$t/run-leaks.log" ||
        { echo "FAIL: sandboxed leak probe: no line like \"$want\"" >&2; fail=1; }
done
# Mounts an Android process's list never has, which apps that scan it for storage would
# take for volumes: app dirs (with the host-library cache), shared storage but its volume,
# and what is mounted inside that.
found=$(grep -E '^D/Leaks: (java|native) /proc/self/mount(s|info) .* (/data/app|/data/media|/sdcard|/storage/self|/storage/emulated/0/)[^ ]* ' \
    "$t/run-leaks.log" | head -3)
[ -z "$found" ] || { echo "FAIL: the app's mounts list non-Android mounts:" >&2; echo "$found" >&2; fail=1; }
# The JDK's file stores (glibc's setmntent reads the mounts past the VM's file natives): of
# the app's dirs, shared storage and /, with StatFs's sizes, and the list of them all, of
# Android's mounts only (what names the user fails the leak check above).
stores() { # stores <log> <what> <paths>: each path has a store, and the list is not empty
    for dir in $3; do
        grep -qE "^D/Leaks: store $dir name=[^ ]+ type=[^ ]+ total=[1-9][0-9]* statfs=true " "$1" ||
            { echo "FAIL: $2 file store of $dir: $(grep "^D/Leaks: store $dir " "$1")" >&2; fail=1; }
    done
    grep -qE '^D/Leaks: stores count [1-9]' "$1" ||
        { echo "FAIL: $2 file stores: $(grep '^D/Leaks: stores [^/]' "$1")" >&2; fail=1; }
}
stores "$t/run-leaks.log" sandboxed "/data/user/0/$pkg/files /data/user/0/$pkg/cache
    /storage/emulated/0/Android/data/$pkg/files /storage/emulated/0 /"
# Only Android's mounts (no single-file binds, nothing over /proc, none of the sandbox's binds
# in /dev and /sys), so few stores: an Android 15 app lists about 40, mostly APEXes.
n=$(sed -n 's/^D\/Leaks: stores count //p' "$t/run-leaks.log")
[ "${n:-99}" -le 20 ] || { echo "FAIL: $n file stores:" >&2
    grep '^D/Leaks: stores /' "$t/run-leaks.log" >&2; fail=1; }
found=$(grep -E -e '^D/Leaks: (java|native) /proc/self/mountinfo [0-9]+ [0-9]+ [^ ]+ [^ ]+ (/proc/|/dev/|/sys/|/system/etc/fonts\.xml)' \
    -e '^D/Leaks: java /proc/self/mounts [^ ]+ (/proc/|/dev/|/sys/|/system/etc/fonts\.xml)' \
    "$t/run-leaks.log" | grep -vE ' /sys/fs/cgroup ' | head -3)
[ -z "$found" ] || { echo "FAIL: the app's mounts list the sandbox's own binds:" >&2; echo "$found" >&2; fail=1; }
found=$(grep -E '^D/Leaks: stores /(home|run|tmp|mnt|usr|var|root|srv|boot)(/| )' "$t/run-leaks.log" | head -3)
[ -z "$found" ] || { echo "FAIL: the app's file stores list host mounts:" >&2; echo "$found" >&2; fail=1; }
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
D/Sandbox: net /sys/class/ieee80211=E2
D/Sandbox: net /proc/sys/net/ipv4/conf=all,default,$l
D/Sandbox: net java /sys/class/net=$l
D/Sandbox: net /proc/net/dev=$l
D/Sandbox: net /proc/self/net/dev=$l
D/Sandbox: net /proc/1/net/dev=FileNotFoundException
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
    want=granted model=Droiduin
    [ $answer = deny ] && want=denied
    # The private run as a phone: its properties are the profile's.
    [ $answer = private ] && device=pixel_9 model="Pixel 9"
    got=$(run_app $answer)
    device=droiduin
    check "storage $answer" "$(sandboxed $want "$model")" "$got"
    check "escapes, $answer" "$sandboxed_escapes" "$(escapes "$t/run-$answer.log")"
    own_media run-$answer $pkg E2 true
    rmdir "$root/data/media/private/$pkg/Android/media/com.example.new"
    identity "$t/run-$answer.log"
    [ -z "$(ls "$t/Downloads")" ] ||
        { echo "FAIL: $answer: the host Download folder was written" >&2; fail=1; }
    [ -f "$root/data/media/private/$pkg/Download/java.txt" ] ||
        { echo "FAIL: $answer: no app-only storage" >&2; fail=1; }
    [ -f "$ext" ] || { echo "FAIL: $answer: no $ext" >&2; fail=1; }
done

# What a sandboxed app may write, by every path it can reach (access(2), from inside): its
# data dir, its storage, its app dir's cache and AOT training data, its own /tmp and
# /dev/shm, the basic and GPU device nodes (and /dev/null over the host's su), and the
# sockets of its per-run dir. Nothing of the host (/var, /run, the home) and none of the
# view's own tmpfs mounts (/, /dev, /data, /data/app, the hidden dirs).
allowed="/sdcard(/.*)?
/storage/(emulated/0|self/primary)(/.*)?
/data/data/$pkg
/data/app/$pkg/(host-cache|aot\.aotconf)
/tmp
/dev/shm
/dev/(null|zero|full|random|urandom|dri/.*|nvidia.*)
(/usr)?/s?bin/su
$rt/droiduin/[^/]*/[^/]*"
for answer in allow private; do
    printf '[app."%s"]\nstorage = "%s"\n' "$pkg" $answer > "$root/data/system/permissions.toml"
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$apk" \
        --component .MainActivity --extra writable=1 > "$t/run-writable-$answer.log" 2>&1 ||
        { echo "FAIL: writable run ($answer) exited nonzero:" >&2
            cat "$t/run-writable-$answer.log" >&2; fail=1; }
    grep -qx 'D/Sandbox: writable done' "$t/run-writable-$answer.log" ||
        { echo "FAIL: writable probe ($answer) did not finish" >&2; fail=1; }
    found=$(sed -n 's/^D\/Sandbox: writable \(\/.*\)/\1/p' "$t/run-writable-$answer.log" |
        grep -vxE "$allowed" || true)
    [ -z "$found" ] ||
        { echo "FAIL: $answer: the app can write outside its own dirs:" >&2; echo "$found" >&2; fail=1; }
done
# An output path the command line names, in a folder that holds the prefix (as the end-to-end
# scripts name their snapshots): the app writes that file only; the prefix stays hidden
# (another app's data, the real data/system), data/app is the app's own shared one, and the
# view's own mounts are sealed (the same walk, with that file allowed).
out=$t/output.txt
rm -f "$out"
mkdir -p "$root/data/data/com.example.other" "$root/data/app/com.example.ghost"
printf o > "$root/data/data/com.example.other/o.txt"
printf 'x\n' > "$root/data/system/permission_access.toml"
target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
    "-J-Dsandbox.output=$out" "$apk" --component .MainActivity --extra writable=1 \
    --extra "prefix=$root" > "$t/run-output.log" 2>&1 ||
    { echo "FAIL: output run exited nonzero:" >&2; cat "$t/run-output.log" >&2; fail=1; }
rmdir "$root/data/app/com.example.ghost"
check "output path beside the prefix" \
    "D/Sandbox: output write=ok other=E2 access=E2 apps=E13 ghost=E2" \
    "$(grep '^D/Sandbox: output ' "$t/run-output.log" || true)"
[ "$(cat "$out" 2>&1)" = out ] || { echo "FAIL: the output path was not written" >&2; fail=1; }
found=$(sed -n 's/^D\/Sandbox: writable \(\/.*\)/\1/p' "$t/run-output.log" |
    grep -vxE "$allowed" | grep -vxF "$out" || true)
[ -z "$found" ] ||
    { echo "FAIL: output run: the app can write outside its own dirs:" >&2; echo "$found" >&2; fail=1; }

# What a sandboxed app may read, by every path it can reach (access(2), from inside; the trees
# of programs and of its own data only a few levels deep, see the app): of /etc, /var, /opt
# and /sys only what apps use (crates/droiduin/src/sandbox/exposed.rs), nothing that names
# the machine, its users, packages, services or hardware. A path readable outside this list
# fails, so whatever the view starts showing is added here on purpose.
etc='ld\.so\.(cache|preload)|nsswitch\.conf|host\.conf|gai\.conf|services|protocols|passwd|group|hosts|hostname|machine-id|resolv\.conf|localtime|timezone|mtab|ssl|ca-certificates|crypto-policies|pkcs11|gnutls|java[^/]*|alternatives|fonts|xkb|vulkan|glvnd|egl|drirc|nvidia|libva\.conf|vdpau_wrapper\.cfg|pipewire|pulse|alsa|asound\.conf|mime\.types'
# The GPUs' and IIO sensors' sysfs dirs (each /dev/dri node's device, what each
# /sys/bus/iio/devices/iio:device* links to), shown with the dirs above them.
for n in /dev/dri/*; do
    [ -c "$n" ] || continue
    readlink -f "/sys/dev/char/$((0x$(stat -c %t "$n"))):$((0x$(stat -c %T "$n")))/device"
done | sort -u > "$t/devices"
for d in /sys/bus/iio/devices/iio:device*; do
    [ -e "$d" ] && readlink -f "$d"
done >> "$t/devices"
device_path() { # device_path <path>: whether the path is one of these dirs, in one or above one
    while read -r g; do
        case $g/ in "$1"/*) return 0 ;; esac
        case $1 in "$g"/*) return 0 ;; esac
    done < "$t/devices"
    return 1
}
# /sys/module: NVIDIA's EGL, Vulkan and CUDA libraries read whether its modules are loaded
# (initstate) before they open the GPU; nothing else of the modules.
# /opt: the first level of the library dirs the loader searches there.
opt=$(cat /etc/ld.so.conf /etc/ld.so.conf.d/*.conf 2> /dev/null |
    sed -n 's|^\(/opt/[^/]*\).*|\1|p' | sed 's/[.]/\\./g' | paste -sd'|' -)
readable="/[^/]*
/(usr|bin|sbin|lib|lib64|system|vendor|apex|data|storage|sdcard|tmp|nix|gnu)/.*
/etc/($etc)(/.*)?
/etc/pki(/(tls|ca-trust|java|nssdb)(/.*)?)?
/etc/xdg(/vulkan(/.*)?)?
/var/(cache(/fontconfig(/.*)?)?|lib(/dbus(/machine-id)?)?|run|lock)
${opt:+($opt)}
/sys/devices(/system(/(cpu|node)(/.*)?)?|/virtual(/net(/.*)?)?)?
/sys/(kernel(/mm(/(transparent_hugepage|hugepages)(/.*)?)?)?|firmware(/acpi(/platform_profile)?)?)
/sys/(class|class/(net|drm|power_supply|rfkill)(/.*)?|dev|dev/char(/[0-9]+:[0-9]+)?)
/sys/(bus|bus/pci|bus/pci/devices(/.*)?|bus/iio(/devices(/iio:device[0-9]+)?)?|fs|fs/cgroup(/.*)?)
/sys/module(/nvidia[^/]*(/initstate)?)?
/dev/(null|zero|full|random|urandom|dri(/.*)?|nvidia.*|shm(/.*)?|fd|stdin|stdout|stderr)
/run/(user(/[0-9]+)?|systemd(/resolve(/io\.systemd\.Resolve|/[a-z-]*resolv\.conf)?)?)
/run/(opengl-driver|current-system)(/.*)?
$rt(/.*)?"
# The dirs above the test's runtime dir (the gate nests it in its own).
d=$(dirname "$rt")
while [ "${#d}" -gt 1 ]; do readable="$readable
$d"; d=$(dirname "$d"); done
# The machine's /proc files and dirs the view covers (exposed.rs's PROC), those this host has:
# from inside, each reads empty.
proc_paths=$(for p in /proc/cmdline /proc/bootconfig /proc/partitions /proc/diskstats \
    /proc/swaps /proc/scsi /proc/fs /proc/bus /proc/asound /proc/interrupts /proc/irq \
    /proc/ioports /proc/acpi /proc/modules /proc/keys /proc/key-users /proc/locks \
    /proc/driver/nvidia/gpus/*/information \
    /proc/driver/nvidia-uvm/gpus /proc/driver/nvidia-modeset/dpys; do
    [ -e "$p" ] && echo "$p"; done | paste -sd, -)
host_boot=$(cat /proc/sys/kernel/random/boot_id)
for answer in allow private; do
    printf '[app."%s"]\nstorage = "%s"\n' "$pkg" $answer > "$root/data/system/permissions.toml"
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 "$apk" \
        --component .MainActivity --extra readable=1 --extra "proc=$proc_paths" \
        > "$t/run-readable-$answer.log" 2>&1 ||
        { echo "FAIL: readable run ($answer) exited nonzero:" >&2
            cat "$t/run-readable-$answer.log" >&2; fail=1; }
    grep -qx 'D/Sandbox: readable done' "$t/run-readable-$answer.log" ||
        { echo "FAIL: readable probe ($answer) did not finish" >&2; fail=1; }
    check "$answer: the machine's /proc" \
        "$(echo "$proc_paths" | tr , '\n' | sed 's|^|D/Sandbox: proc |; s|$|=0|')" \
        "$(grep '^D/Sandbox: proc /' "$t/run-readable-$answer.log" || true)"
    boot=$(sed -n 's/^D\/Sandbox: proc boot_id=//p' "$t/run-readable-$answer.log")
    case $boot in
    "$host_boot "*) echo "FAIL: $answer: the app reads the host's boot id" >&2; fail=1 ;;
    *-*-*-*-*" write=E30") ;;
    *) echo "FAIL: $answer: the boot id is no stand-in, or writable: $boot" >&2; fail=1 ;;
    esac
    check "$answer: /data dirs" "D/Sandbox: datadirs /data=E13 /data/data=E13 /data/user=E13 \
/data/user/0=E13 /data/app=E13 /data/local=E13 /data/local/tmp=E13 own=ok own=ok other=E2" \
        "$(grep '^D/Sandbox: datadirs ' "$t/run-readable-$answer.log" || true)"
    grep -qx 'D/Sandbox: readable cgroup 0::/' "$t/run-readable-$answer.log" ||
        { echo "FAIL: $answer: the app's cgroup names the host's:" >&2
            grep 'readable cgroup' "$t/run-readable-$answer.log" >&2; fail=1; }
    found=$(sed -n 's/^D\/Sandbox: readable \(\/.*\)/\1/p' "$t/run-readable-$answer.log" |
        grep -vxE "$readable" | while read -r p; do device_path "$p" || echo "$p"; done)
    [ -z "$found" ] || { echo "FAIL: $answer: the app can read outside what the view shows:" >&2
        echo "$found" | head -n 50 >&2; fail=1; }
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
D/Sandbox: shared media=0 media0=E2 data=1 other=E2 prefix=x
D/Sandbox: permission storage=granted
D/Sandbox: raise camera=true
D/Sandbox: su exec=missing sh=failed
$system
$(getprop Droiduin)
D/Sandbox: opened file java=opened-doc native=opened-doc
D/Sandbox: dbus allowed=reply refused=error:org.freedesktop.DBus.Error.ServiceUnknown direct=reply" \
    "$got"
# Full access: the filter stays, the rest is the user's (the app writes its own app dir, and
# reaches the host's segment).
check "escapes, Full access" "D/Sandbox: escape keyctl=E1
D/Sandbox: escape mount=0 E1${shm:+
D/Sandbox: escape shm=}
D/Sandbox: escape appdir classes.jar=0 components=0 new=0 host-cache=0" \
    "$(escapes "$t/run-allow-full.log" | grep -e keyctl -e mount -e shm -e appdir)"
# Full access (still in permissions.toml): the JDK's file stores and StatFs work.
leak_run "$t/run-leaks-full.log"
stores "$t/run-leaks-full.log" "Full access" "/data/user/0/$pkg/files /data/user/0/$pkg/cache
    /storage/emulated/0/Android/data/$pkg/files /storage/emulated/0 /"

# Unsandboxed, what can be cleaned without namespaces.
DROIDUIN_NO_USERNS=1 leak_run "$t/run-leaks-host.log"
session_env "$t/run-leaks-host.log"
leaks unsandboxed "$(grep -e '^D/Leaks: env ' -e '^D/Leaks: cwd ' -e '^D/Leaks: prop user\.' \
    -e '^D/Leaks: [a-z]* /proc/self/m' "$t/run-leaks-host.log" |
    grep -v -e '^D/Leaks: env DROIDUIN_ROOT=' -e '^D/Leaks: env XDG_[A-Z]*_HOME=' \
        -e '^D/Leaks: env TMPDIR=' \
        -e '^D/Leaks: env DBUS_SESSION_BUS_ADDRESS=' -e '^D/Leaks: env XDG_RUNTIME_DIR=' \
        -e '^D/Leaks: env WAYLAND_DISPLAY=')"
# (The bus, runtime dir and display are kept as given: on a desktop they are under /run/user,
# here the test's own under target/.)
grep -qx 'D/Leaks: java /proc/self/cmdline com\.example\.sandbox *' "$t/run-leaks-host.log" ||
    { echo "FAIL: unsandboxed leak probe: the command line is not the process name" >&2; fail=1; }
stores "$t/run-leaks-host.log" unsandboxed "$root/data/data/$pkg/files /"
grep -qx 'D/Leaks: cwd /' "$t/run-leaks-host.log" ||
    { echo "FAIL: unsandboxed leak probe: the working dir is not /" >&2; fail=1; }
grep -qxF "D/Leaks: $emptypath" "$t/run-leaks-host.log" ||
    { echo "FAIL: unsandboxed leak probe: the empty path is a file or lists one" >&2; fail=1; }

got=$(DROIDUIN_NO_USERNS=1 run_app private)
check "escapes, no namespaces" "D/Sandbox: escape keyctl=E1
D/Sandbox: escape mount=0 E1" \
    "$(escapes "$t/run-private.log" | grep -e keyctl -e mount)"
echo "$got" | grep -q '^D/Sandbox: secret java=s3cret' ||
    { echo "FAIL: no-userns run did not run on the host: $got" >&2; fail=1; }
echo "$got" | grep -q '^D/Sandbox: obb java=o os=o ' ||
    { echo "FAIL: no-userns run did not read its OBB file (also by /sdcard path): $got" >&2
        fail=1; }
# No namespaces: no Android paths to report, the prefix's stay.
echo "$got" | grep -q "^D/Sandbox: paths ext=$root/data/media/private/$pkg .* data=$root/data/data/$pkg " ||
    { echo "FAIL: no-userns run did not report the prefix's paths: $got" >&2; fail=1; }
h=$root/data/data/$pkg/cache
echo "$got" | grep -qx "D/Sandbox: tmp prop=$h env=$h file=$h" ||
    { echo "FAIL: no-userns run's temporary dir is not the app's cache dir: $got" >&2; fail=1; }
echo "$got" | grep -qx "$folders" ||
    { echo "FAIL: no-userns run's storage lacks the standard folders: $got" >&2; fail=1; }
grep -q '^W/droiduin: not sandboxed on this system' "$t/run-private.log" ||
    { echo "FAIL: no-userns run logged no warning" >&2; fail=1; }
grep -q '^unavailable: ' "$root/data/system/sandbox_status" ||
    { echo "FAIL: sandbox_status does not say unavailable" >&2; fail=1; }

# The sandbox fails closed: inside a user namespace of the test's own whose limit allows no
# further one (the host's sysctls untouched), setting the sandbox up fails, so the app is not
# started, says why and how to run it anyway, and its exit record tells the hub; with Full
# access it runs (on the host: the Android paths can't be mapped either).
no_more_userns() { # no_more_userns <command>...: runs it where creating user namespaces fails
    unshare --user --map-root-user sh -c 'gid=$1; shift
        echo 1 > /proc/sys/user/max_user_namespaces &&
        exec unshare --user --map-user="$0" --map-group="$gid" "$@"' "$(id -u)" "$(id -g)" "$@"
}
refused_run() { # refused_run <permissions.toml app lines> <log>
    printf '[app."%s"]\nstorage = "private"\n%s\n' "$pkg" "$1" \
        > "$root/data/system/permissions.toml"
    no_more_userns target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 "$apk" --view "$t/home/doc.txt" --extra "secret=$t/home/secret.txt" \
        --extra "home=$t/home" --extra "bus=$bus" --extra "prefix=$root" > "$2" 2>&1
}
if refused_run '' "$t/run-refused.log"; then
    echo "FAIL: the app started though its sandbox could not be set up:" >&2
    cat "$t/run-refused.log" >&2; fail=1
fi
grep -q '^D/Sandbox: ' "$t/run-refused.log" &&
    { echo "FAIL: app code ran though its sandbox could not be set up" >&2; fail=1; }
grep -q "^droiduin: $pkg: Not started: its sandbox could not be set up on this system (.*).* turn on Full access on its page in the Hub" \
    "$t/run-refused.log" ||
    { echo "FAIL: the refusal names no cause or way out:" >&2; cat "$t/run-refused.log" >&2
        fail=1; }
# Its errors went to a file, as from the app menu (the journal or nowhere): the desktop is
# told, with the cause and the way out; a run piping them (the hub) tells nothing.
told() { # told: how many notifications told of a refused start
    grep -c "^Notify .* summary=[^=]* didn't start body=Its sandbox could not be set up on \
this system (.*)\..* turn on Full access on its page in the Hub" "$t/fake.log" || true
}
[ "$(told)" = 1 ] ||
    { echo "FAIL: the refusal was not told on the desktop:" >&2; cat "$t/fake.log" >&2; fail=1; }
refused_run '' /dev/stdout | cat > "$t/run-refused-piped.log"
grep -q "^droiduin: $pkg: Not started: " "$t/run-refused-piped.log" ||
    { echo "FAIL: the piped run was not refused:" >&2; cat "$t/run-refused-piped.log" >&2; fail=1; }
[ "$(told)" = 1 ] ||
    { echo "FAIL: a refusal whose errors went to a pipe was told on the desktop:" >&2
        cat "$t/fake.log" >&2; fail=1; }
grep -qx 'status 1' "$root/data/data/$pkg/.droiduin_exit" &&
    grep -q '^reason Not started: its sandbox could not be set up' "$root/data/data/$pkg/.droiduin_exit" ||
    { echo "FAIL: the refusal is not the app's last exit:" >&2
        cat "$root/data/data/$pkg/.droiduin_exit" >&2; fail=1; }
refused_run 'full_access = "true"' "$t/run-refused-full.log" ||
    { echo "FAIL: with Full access the app did not run:" >&2
        cat "$t/run-refused-full.log" >&2; fail=1; }
grep -q '^D/Sandbox: secret java=s3cret' "$t/run-refused-full.log" ||
    { echo "FAIL: with Full access the app did not run on the host" >&2; fail=1; }

# The display: a headless KWin offers its privileged globals to its clients, but not to the
# app, whose socket carries a security context.
if command -v kwin_wayland > /dev/null; then
    env -u DISPLAY -u WAYLAND_DISPLAY -u DBUS_SESSION_BUS_ADDRESS kwin_wayland --virtual \
        --no-lockscreen --no-global-shortcuts --socket kwt > "$t/kwin.log" 2>&1 &
    kwin=$!
    for _ in $(seq 100); do [ -S "$rt/kwt" ] && break; sleep 0.1; done
    if command -v wayland-info > /dev/null; then
        WAYLAND_DISPLAY=kwt wayland-info 2>/dev/null | grep -q "'org_kde_kwin_fake_input'" ||
            { echo "FAIL: the headless KWin offers no fake input to its clients" >&2; fail=1; }
    fi
    rm -f "$root/data/system/permissions.toml"
    WAYLAND_DISPLAY=kwt target/debug/droiduin run --framework target/framework "$apk" \
        --component .MainActivity --extra wayland=1 > "$t/run-wayland.log" 2>&1 ||
        { echo "FAIL: display run:" >&2; cat "$t/run-wayland.log" >&2; fail=1; }
    grep -qx 'D/Sandbox: escape wayland=[1-9][0-9]* -' "$t/run-wayland.log" ||
        { echo "FAIL: the app's display offers privileged globals:" >&2
            grep 'escape wayland' "$t/run-wayland.log" >&2; fail=1; }
    kill $kwin
    kwin=
else
    echo "sandbox: no kwin_wayland, display security context not checked"
fi

[ $fail = 0 ] && echo "sandbox: all checks passed"
exit $fail
