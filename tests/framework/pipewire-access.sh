#!/bin/sh
# A sandboxed app's PipeWire access, on a private PipeWire with a private WirePlumber (never
# the desktop's): the daemon's own runtime dir, no D-Bus, a null sink, a test tone as the
# microphone and a test camera; WirePlumber with its own config and state dirs and only its
# policy (no hardware monitors). The exec test APK (tests/apks/exec) runs
# crates/droiduin/examples/pipewire_probe inside the app's sandbox, as the app's own native
# code, once per microphone answer (the camera is Allow in both):
# - Don't allow: no daemon or PulseAudio socket by path; the host's connection shows itself,
#   the client-node factory and the sink only (no other client, source, camera, metadata or
#   factory); binding the camera node, a link of its own and muting the sink are refused;
#   playback plays; recording and capturing the sink's monitor get nothing; a node posing as
#   a sink is removed;
# - Allow: the same, but the source shows and records the tone; the monitor still gets
#   nothing; taking the grant back while recording (the app may store that) cuts the
#   recording off at once.
# Skips when pipewire, wireplumber or pw-cli is missing.
set -eu
cd "$(dirname "$0")/../.."
for tool in pipewire wireplumber pw-cli pw-metadata; do
    command -v "$tool" > /dev/null || { echo "skip: pipewire access (no $tool)"; exit 0; }
done
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/exec/build.sh > /dev/null
sh tests/build.sh -p droiduin
sh tests/build.sh -p droiduin --example pipewire_probe

root=$PWD/target/framework-tests/pipewire-access
apk=$PWD/tests/apks/exec/build/exec.apk
rm -rf "$root"
mkdir -p "$root"
# The private PipeWire can abort while it shuts down; keep that out of the host's core dump
# store.
ulimit -c 0
# The daemon's, WirePlumber's and the app's runtime dir: short (socket paths), ours alone.
rt=/run/user/$(id -u)/droiduin-pwa-$$
mkdir -p "$rt"
pids=
cleanup() {
    for p in $pids; do kill "$p" 2> /dev/null || true; done
    rm -rf "$rt"
}
trap cleanup EXIT INT TERM
# private <command>...: runs a command against the private daemon only.
# The daemons start as `$private_env <daemon> &`, a plain command: $! is then the daemon's own
# pid (env execs it), which cleanup kills; a function would leave $! a subshell's.
private_env="env -u DBUS_SESSION_BUS_ADDRESS -u WAYLAND_DISPLAY -u DISPLAY
    DBUS_SYSTEM_BUS_ADDRESS=unix:path=/nonexistent XDG_RUNTIME_DIR=$rt
    PIPEWIRE_RUNTIME_DIR=$rt PIPEWIRE_REMOTE=pipewire-0"
private() {
    $private_env "$@"
}

cat > "$root/pipewire.conf" << 'CONF'
context.properties = {
    support.dbus = false
    core.daemon = true
    core.name = pipewire-0
    default.clock.rate = 48000
}
context.spa-libs = {
    audio.convert.* = audioconvert/libspa-audioconvert
    audiotestsrc = audiotestsrc/libspa-audiotestsrc
    videotestsrc = videotestsrc/libspa-videotestsrc
    video.convert.* = videoconvert/libspa-videoconvert
    support.* = support/libspa-support
}
context.modules = [
    { name = libpipewire-module-protocol-native }
    { name = libpipewire-module-access }
    { name = libpipewire-module-client-node }
    { name = libpipewire-module-adapter }
    { name = libpipewire-module-metadata }
    { name = libpipewire-module-link-factory }
    { name = libpipewire-module-spa-node-factory }
]
context.objects = [
    { factory = spa-node-factory
        args = { factory.name = support.node.driver node.name = test-driver
                 node.group = test priority.driver = 20000 } }
    { factory = adapter
        args = { factory.name = support.null-audio-sink node.name = test-sink
                 media.class = Audio/Sink audio.position = [ FL FR ]
                 node.group = test node.always-process = true } }
    { factory = adapter
        args = { factory.name = audiotestsrc node.name = test-mic
                 media.class = Audio/Source node.group = test node.always-process = true } }
    { factory = adapter
        args = { factory.name = videotestsrc node.name = test-camera
                 media.class = Video/Source media.role = Camera } }
]
CONF
$private_env pipewire -c "$root/pipewire.conf" > "$root/daemon.log" 2>&1 &
pids="$pids $!"
for _ in $(seq 50); do [ -S "$rt/pipewire-0" ] && break; sleep 0.1; done
[ -S "$rt/pipewire-0" ] || { echo "FAIL: private PipeWire did not start" >&2; exit 1; }

# WirePlumber's policy alone, with config and state of its own (none of the user's).
mkdir -p "$root/wp-config/wireplumber" "$root/wp-state"
$private_env XDG_CONFIG_HOME="$root/wp-config" XDG_STATE_HOME="$root/wp-state" \
    wireplumber -p policy > "$root/wireplumber.log" 2>&1 &
pids="$pids $!"
for _ in $(seq 300); do
    private timeout 2 pw-metadata -n default 2> /dev/null | grep -q default.audio.sink && break
    sleep 0.1
done
private timeout 2 pw-metadata -n default 2> /dev/null | grep -q default.audio.sink || {
    echo "FAIL: private WirePlumber chose no default sink" >&2
    cat "$root/wireplumber.log" >&2
    exit 1
}
camera=$(private timeout 2 pw-cli ls Node | awk '
    /^\tid / { id = $2; sub(",", "", id) }
    /node.name = "test-camera"/ { print id }')

checks=0
# run <name> <microphone answer> <probe args>...: the probe in the app's sandbox.
run() {
    name=$1 mic=$2
    shift 2
    prefix=$root/$name
    mkdir -p "$prefix/data/system"
    printf '[app."com.example.exec"]\nmicrophone = "%s"\ncamera = "allow"\n' "$mic" \
        > "$prefix/data/system/permissions.toml"
    private env DROIDUIN_ROOT="$prefix" XDG_DATA_HOME="$prefix/xdg-data" \
        timeout 120 target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 \
        "-J-Dexec.command=$PWD/target/debug/examples/pipewire_probe $*" "$apk" \
        > "$root/$name.log" 2>&1 || {
        echo "FAIL: droiduin run ($name) exited nonzero:" >&2
        cat "$root/$name.log" >&2
        exit 1
    }
}

# expect <name> <want>: the run's D/Exec lines are exactly <want>. A <want> without the
# probe's "exit 0" accepts it too: there the framework stops the app, which usually ends the
# probe before it prints it, but the probe may finish first.
expect() {
    got=$(grep '^D/Exec: ' "$root/$1.log" | sed 's/^D\/Exec: //' || true)
    case $2 in *"exit 0") ;; *) got=$(printf '%s\n' "$got" | sed '$ {/^exit 0$/d}') ;; esac
    if [ "$got" != "$2" ]; then
        echo "FAIL: pipewire access ($1) differs" >&2
        printf '%s\n' "$2" > "$root/$1.want"
        printf '%s\n' "$got" > "$root/$1.got"
        diff -u "$root/$1.want" "$root/$1.got" >&2 || true
        echo "full log: $root/$1.log" >&2
        exit 1
    fi
    checks=$((checks + $(printf '%s\n' "$2" | wc -l)))
}

run deny deny "$camera"
expect deny "direct=none
host=ok
sees Client Core Factory:client-node Node:Audio/Sink
camera=refused
link=refused
volume=refused
play=yes
record=none
monitor=none
fake-sink=removed
exit 0"

run allow allow "$camera" /data/user/0/com.example.exec/revoke.out
expect allow "direct=none
host=ok
sees Client Core Factory:client-node Node:Audio/Sink Node:Audio/Source
camera=refused
link=refused
volume=refused
play=yes
record=sound
monitor=none
fake-sink=removed"
# The framework stops the app once the grant is gone, and the probe with it; if the probe
# outlives it, the host has cut the source off by then.
out=$root/allow/data/data/com.example.exec/revoke.out
sleep 2
case $(cat "$out" 2> /dev/null || echo gone) in
gone | after-revoke=none | after-revoke=silence) ;;
*)
    echo "FAIL: recording went on after the microphone was taken back: $(cat "$out")" >&2
    exit 1
    ;;
esac
checks=$((checks + 1))
echo "ok: pipewire access ($checks checks)"
