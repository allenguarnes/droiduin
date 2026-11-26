#!/bin/sh
# Opt-in check of the PipeWire output path (not part of the gate, which runs tests/framework/*.sh). Starts a private PipeWire
# daemon whose sockets live under target/ (no D-Bus, no devices: a dummy driver and a null
# sink), stands in for the session manager by configuring and linking the app's stream nodes
# to that sink, and runs the audio test APK's bench mode (-J-Daudio.bench=1) against it.
# Never connects to the user's PipeWire: XDG_RUNTIME_DIR, PIPEWIRE_RUNTIME_DIR and
# PIPEWIRE_REMOTE all point at the private daemon. Prints the bench lines (write-to-play
# latency, audio-thread CPU idle and with 8 SoundPool voices); fails if the stream never plays.
# usage: tests/audio/pipewire.sh [--release]
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none
command -v pipewire > /dev/null || { echo "skip: no pipewire binary"; exit 0; }
profile=debug
[ "${1:-}" = --release ] && profile=release
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/audio/build.sh > /dev/null
if [ $profile = release ]; then sh tests/build.sh --release -p droiduin; else sh tests/build.sh -p droiduin; fi

root=$PWD/target/framework-tests/audio-pipewire
# Socket paths must fit in 108 bytes, so the runtime dir sits right under target/.
run=$PWD/target/pw-run
[ ${#run} -le 88 ] || { echo "skip: $run is too long for a socket path"; exit 0; }
rm -rf "$root" "$run" && mkdir -p "$root" "$run"
pw() {
    env -u DBUS_SESSION_BUS_ADDRESS DBUS_SYSTEM_BUS_ADDRESS=unix:path=/nonexistent \
        XDG_RUNTIME_DIR="$run" PIPEWIRE_RUNTIME_DIR="$run" PIPEWIRE_REMOTE=pipewire-0 "$@"
}
cat > "$root/pipewire.conf" <<'CONF'
context.properties = {
    support.dbus = false
    core.daemon = true
    core.name = pipewire-0
    default.clock.rate = 48000
    default.clock.quantum = 1024
    default.clock.min-quantum = 32
    default.clock.max-quantum = 2048
}
context.spa-libs = {
    audio.convert.* = audioconvert/libspa-audioconvert
    support.*       = support/libspa-support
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
]
CONF
pids=
cleanup() {
    for p in $pids; do kill "$p" 2> /dev/null || true; done
}
trap cleanup EXIT
pw pipewire -c "$root/pipewire.conf" > "$root/daemon.log" 2>&1 &
pids="$pids $!"
i=0
until [ -S "$run/pipewire-0" ]; do
    i=$((i + 1)); [ $i -gt 50 ] && { echo "FAIL: private PipeWire did not start" >&2; exit 1; }
    sleep 0.1
done

stereo='"format": { "mediaType": "audio", "mediaSubtype": "raw", "format": "F32P", "rate": 48000, "channels": 2, "position": [ "FL", "FR" ] }'
# node_ids <media.class>: ids of nodes of that class.
node_ids() {
    pw timeout 2 pw-cli ls Node 2> /dev/null | awk -v cls="$1" '
        /^\tid / { id = $2; sub(",", "", id) }
        /media.class = / { if ($3 == "\"" cls "\"") print id }'
}
sink=$(node_ids Audio/Sink)
pw pw-cli s "$sink" PortConfig "{ \"direction\": \"Input\", \"mode\": \"dsp\", $stereo }" > /dev/null
# The session manager stand-in: give each new app stream DSP ports and link them to the sink.
(
    done_ids=
    while :; do
        ids=$(node_ids Stream/Output/Audio)
        # Ids are reused: forget nodes that are gone.
        kept=
        for id in $done_ids; do
            case " $ids " in *" $id "*) kept="$kept $id" ;; esac
        done
        done_ids=$kept
        for id in $ids; do
            case " $done_ids " in *" $id "*) continue ;; esac
            pw pw-cli s "$id" PortConfig "{ \"direction\": \"Output\", \"mode\": \"dsp\", $stereo }" \
                > /dev/null 2>&1 || continue
            sleep 0.05
            for ch in FL FR; do
                port=$(pw timeout 2 pw-cli ls Port 2> /dev/null | awk -v node="$id" -v ch="$ch" '
                    /^\tid / { if (n == node && name == "\"output_" ch "\"") print pid
                                pid = $2; sub(",", "", pid); n = ""; name = "" }
                    /node.id = / { n = $3; gsub("\"", "", n) }
                    /port.name = / { name = $3 }
                    END { if (n == node && name == "\"output_" ch "\"") print pid }')
                [ -n "$port" ] && pw pw-link "$port" "test-sink:playback_$ch" > /dev/null 2>&1 || true
            done
            done_ids="$done_ids $id"
        done
        sleep 0.05
    done
) &
pids="$pids $!"

log=$(DROIDUIN_ROOT="$root/prefix" PIPEWIRE_DEBUG="${PIPEWIRE_DEBUG:-}" pw timeout 60 target/$profile/droiduin run \
    --framework target/framework -J-Ddroiduin.headless=1 -J-Daudio.bench=1 \
    tests/apks/audio/build/audio.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
printf "%s\n" "$log" > "$root/app.log"
bench=$(echo "$log" | grep '^D/AudioBench: ' || true)
if [ "$(echo "$bench" | wc -l)" -ne 4 ] || echo "$log" | grep -q 'null sink'; then
    echo "FAIL: bench did not run on PipeWire:" >&2
    echo "$log" >&2
    exit 1
fi
echo "$bench"
echo "ok: audio-pipewire ($profile)"
