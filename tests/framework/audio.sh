#!/bin/sh
# End-to-end android.media test with the audio test APK on the null sink, which consumes audio
# at real-time rate and never reaches an audio server (DROIDUIN_AUDIO=null): AudioTrack
# streaming (blocking writes paced by playback, head position rate, timestamps, marker and
# periodic notifications, non-blocking partial writes, flush, stop drain, a seek as stop() and
# flush() while playing: the head reads 0 at once and counts the new data from 0), a float
# track from the Builder, a static track with loop points, the null sink's pacing (head after 500 ms is
# rate / 2), SoundPool loads (raw resource, asset fds; AAC through the system FFmpeg, or failing
# without it) and plays, MediaPlayer prepareAsync -> start -> completion for WAV/Ogg/MP3/FLAC
# plus seekTo, replay and stop/prepare, VideoView playing the WAV (audio only), AAC (plays
# through FFmpeg; without FFmpeg, the error
# paths), MediaMetadataRetriever, the sticky ringer mode (and its change broadcast) and stream
# volumes, the answers of a device without DRM
# or offload (MediaDrm, AudioTrack offload and speed) but with an Equalizer, MediaRecorder
# recording 1 s of the microphone as AAC in MP4 (through the system FFmpeg's encoder and
# muxer; without FFmpeg, prepare fails) and a MediaMuxer made, media metrics, the MediaRouter2
# system controller, stream mute, and AudioRecord (with its recording configurations): with
# RECORD_AUDIO on
# Allow privately (the default) it records silence paced in real time (16-bit mono and float
# stereo from the Builder), denied it stays uninitialized, and allowed it records the default
# source of a private PipeWire the test starts (its own socket and config, with a test tone as
# the only source; skipped without pipewire/pw-link), never the desktop's. On that PipeWire, a
# recorder made as Instagram's camera makes it (CAMCORDER, 44.1 kHz, blocking 4096-byte reads on
# a HandlerThread) that nothing links gets paced silence instead of blocking forever, and the
# capture's start and lack of input are logged. Then that PipeWire restarts under a playing
# AudioTrack, which goes on and is restored on the new daemon, beside a track opened after.
# Writes larger than an AudioTrack's buffer, in every write() form, run first
# (tests/framework/units/AudioTrackTest.java on the natives).
# Timings (D/AudioPerf) are printed, not compared.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/audio/build.sh > /dev/null
sh tests/build.sh -p droiduin

units=target/framework-tests/audio-units
rm -rf "$units" && mkdir -p "$units"
javac --release 21 -nowarn -cp target/framework/framework.jar -d "$units" \
    tests/framework/units/AudioTrackTest.java
DROIDUIN_ROOT=$units/root timeout 60 target/debug/droiduin exec -J-Ddroiduin.headless=1 \
    "-J-Djava.class.path=target/framework/framework.jar:$units" AudioTrackTest writes || {
    echo "FAIL: AudioTrack writes larger than the buffer" >&2
    exit 1
}

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/audio
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/audio/build/audio.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Audio: ' || true)
# AAC goes through the system FFmpeg when it is installed.
if /sbin/ldconfig -p | grep -q 'libavcodec\.so\.6[123] '; then
    pool_aac='4:0m' pool_play='aac=4' aac_prepare='aac prepared' aac_async='none'
    aac_start='error=none' recorder='recorded,1,audio/mp4a-latm,44100,~1s=true,amp=0'
    muxer='created'
else
    pool_aac='4:1m' pool_play='aac=0' aac_prepare='aac prepare AAC not supported'
    aac_async='1,-1010' aac_start='error=-38,0' recorder='IOException'
    muxer='IllegalArgumentException'
fi
want=$(cat <<WANT
D/Audio: minBuffer ok=true bad=-2 nativeRate=48000
D/Audio: track state=1 play=1 rate=22050 channels=1 format=2 stream=3 head=0 short=-3
D/Audio: stream written=22050 blockedPaced=true headRate=true timestamp=true tsFresh=true tsFrames=true underruns=0 marker=true periods>=8=true
D/Audio: nonblocking partial=true playState=2 headAfterFlush=0
D/Audio: stop playState=1
D/Audio: stopped head=0
D/Audio: seek stopHead=0 flushHead=0 replays=true fresh=true
D/Audio: released state=0 write=-3
D/Audio: float frameSize=8 capacity>0=true floats=9600 direct=38400 pos=38400 shorts=-3 volume=0 stream=3
D/Audio: ac3 rejected
D/Audio: static state=2->1 write=2205 loop=0 badLoop=-2 head=6615 paced=true playing=3 setHeadWhilePlaying=-3
D/Audio: static stopped head=0 reload=0 setHead=0
D/Audio: pacing headNearHalfRate=true
D/Audio: soundpool ids=1,2,3,4 loaded=true 1:0m 2:0m 3:0m $pool_aac
D/Audio: soundpool play=true,true,0,true $pool_play
D/Audio: soundpool unload=true,false playUnloaded=0
D/Audio: soundpool released play=0
D/Audio: mediaplayer wav prepared(5) playing=true completed paced=true pos=true playing=false ok=true
D/Audio: mediaplayer wav replay pausedPos>0=true stoppedPrepared=true
D/Audio: mediaplayer ogg prepared(5) playing=true completed paced=true pos=true playing=false ok=true
D/Audio: mediaplayer ogg replay pausedPos>0=true stoppedPrepared=true
D/Audio: mediaplayer mp3 prepared(5) playing=true completed paced=true pos=true playing=false ok=true
D/Audio: mediaplayer mp3 replay pausedPos>0=true stoppedPrepared=true
D/Audio: mediaplayer flac prepared(5) playing=true completed paced=true pos=true playing=false ok=true
D/Audio: mediaplayer flac replay pausedPos>0=true stoppedPrepared=true
D/Audio: mediaplayer ogg seek prepared(5) seeked(250) completed paced=true pos=true playing=false ok=true
D/Audio: videoview info=901 prepared(5) completed playing=false ok=true
D/Audio: $aac_prepare
D/Audio: aac async error=$aac_async
D/Audio: aac start $aac_start
D/Audio: create missing=null
D/Audio: idle stop returned error=-38,0 completed released IllegalStateException
D/Audio: retriever ogg=500/Droiduin Sine wav=500/null
D/Audio: ringer sticky=2 heard=2i,1 both=true mode=2
D/Audio: volume low=2 back=5 focus=1
D/Audio: platform drm=unsupported,false effect=created dpBands=4 metricsId=16 recorder=$recorder muxer=$muxer camcorder=true route=2,1 offload=ISE fast=IAE speed=1.0 mute=true,false vibrate=false profiles=2
D/Audio: record minBuffer ok=true bad=-2 state=1 recState=1 routed=15 inputs=1:15 session>0=true feature=true
D/Audio: record read=8000 paced=true zeros=true nonblocking<buffer=true recState=3 timestamp=0 tsFrames=true floatRead=-3 badMode=-2
D/Audio: record configs active=1 source=1 silenced=true own=true rate=16000 callback=0 afterStop=0,null
D/Audio: record stopped recState=1 read=0 timestamp=-3
D/Audio: record released state=0 read=-3
D/Audio: record float channels=2 rate=44100 format=4 frames=1764 read=8820 zeros=true direct=800 pos=0 shortRead=-3 sensitive=true
D/Audio: record odd buffer rejected
D/Audio: done
WANT
)
if [ "$got" != "$want" ]; then
    echo "FAIL: audio log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
if echo "$log" | grep -q 'PipeWire'; then
    echo "FAIL: the null sink run mentioned PipeWire" >&2
    exit 1
fi
perms=$root/data/system/permissions.toml
grep -q '^microphone = "private"' "$perms" || {
    echo "FAIL: the default answer for the microphone was not stored:" >&2
    cat "$perms" >&2
    exit 1
}
echo "$log" | grep '^D/AudioPerf: '
checks=$(echo "$got" | wc -l)

# Runs only the AudioRecord check $1 (prefix $root-$1) with the microphone answer $2; the
# rest are more environment assignments.
record() {
    mode=$1 answer=$2
    shift 2
    prefix=$root-$mode
    rm -rf "$prefix"
    mkdir -p "$prefix/data/system"
    printf '[app."com.example.audio"]\nmicrophone = "%s"\n' "$answer" \
        > "$prefix/data/system/permissions.toml"
    env "$@" DROIDUIN_ROOT="$prefix" timeout 120 target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.headless=1 -J-Daudio.record="$mode" \
        tests/apks/audio/build/audio.apk 2>&1
}

# expect <what> <want> <log>
expect() {
    got=$(echo "$3" | grep '^D/Audio: record' || true)
    if [ "$got" != "$2" ]; then
        echo "FAIL: $1 differs; want:" >&2
        echo "$2" >&2
        echo "full log:" >&2
        echo "$3" >&2
        exit 1
    fi
    checks=$((checks + $(echo "$2" | wc -l)))
}

expect denied "D/Audio: record denied check=-1 state=0 read=-3 start=IllegalStateException" \
    "$(record denied deny)"

if command -v pipewire > /dev/null && command -v pw-link > /dev/null; then
    # A private PipeWire: its own runtime dir (short, for the socket path), no D-Bus, and only
    # a test tone as source; nothing links streams, so the test links the capture itself.
    pw=$(mktemp -d "${TMPDIR:-/tmp}/droiduin-pw.XXXXXX")
    pw_pid=
    cleanup() {
        [ -z "$pw_pid" ] || kill "$pw_pid" 2> /dev/null || true
        rm -rf "$pw"
    }
    trap cleanup EXIT INT TERM
    cat > "$pw/test.conf" <<'CONF'
context.properties = { support.dbus = false core.daemon = true core.name = pipewire-0 }
context.spa-libs = {
    audio.convert.* = audioconvert/libspa-audioconvert
    audiotestsrc = audiotestsrc/libspa-audiotestsrc
    support.* = support/libspa-support
}
context.modules = [
    { name = libpipewire-module-protocol-native }
    { name = libpipewire-module-access }
    { name = libpipewire-module-metadata }
    { name = libpipewire-module-client-node }
    { name = libpipewire-module-adapter }
    { name = libpipewire-module-spa-node-factory }
    { name = libpipewire-module-link-factory }
]
context.objects = [
    { factory = spa-node-factory args = {
        factory.name = audiotestsrc node.name = test-tone media.class = Audio/Source
        node.driver = true live = true } }
]
CONF
    env -u DBUS_SESSION_BUS_ADDRESS XDG_RUNTIME_DIR="$pw" PIPEWIRE_RUNTIME_DIR="$pw" \
        pipewire -c "$pw/test.conf" > "$pw/daemon.log" 2>&1 &
    pw_pid=$!
    live_log=$root-live.log
    record live allow -u DROIDUIN_AUDIO -u PIPEWIRE_REMOTE PIPEWIRE_RUNTIME_DIR="$pw" \
        > "$live_log" &
    app=$!
    # Without a session manager, the test does its job: once the capture's node shows up,
    # give it a converter port (WirePlumber would) and link the tone to it.
    pwenv="env PIPEWIRE_RUNTIME_DIR=$pw timeout 5"
    i=0
    linked=
    app_name=
    while [ -z "$linked" ] && [ $i -le 400 ] && kill -0 "$app" 2> /dev/null; do
        i=$((i + 1))
        sleep 0.05
        node=$($pwenv pw-cli ls Node 2> /dev/null |
            awk '/^\tid /{id=$2} /node.name = "droiduin"/{print id}' | tr -d ,)
        [ -n "$node" ] || continue
        [ -n "$app_name" ] || app_name=$($pwenv pw-cli info "$node" 2> /dev/null |
            sed -n 's/.*application\.name = "\(.*\)"/\1/p')
        port=$($pwenv pw-link -i 2> /dev/null | grep '^droiduin:' || true)
        if [ -z "$port" ]; then
            $pwenv pw-cli s "$node" PortConfig '{ direction: Input, mode: convert }' \
                > /dev/null 2>&1 || true
            continue
        fi
        $pwenv pw-link test-tone:capture_1 "$port" > /dev/null 2>&1 && linked=1
    done
    wait "$app" || true
    # Volume controls list a stream by the app's label, not by our process name.
    case $app_name in
        "" | droiduin)
            echo "FAIL: stream's application.name is '$app_name', not the app's label" >&2
            exit 1
            ;;
    esac
    checks=$((checks + 1))
    expect live "D/Audio: record live started state=1
D/Audio: record live sound=true frames>0=true read=9600 paced=true" "$(cat "$live_log")"
    grep '^D/AudioPerf: record live' "$live_log"
    # logged <line> <log file>
    logged() {
        grep -qxF "$1" "$2" || {
            echo "FAIL: missing log line: $1" >&2
            cat "$2" >&2
            exit 1
        }
        checks=$((checks + 1))
    }
    logged 'I/droiduin: audio: capture started (48000 Hz, 1 ch, source 1)' "$live_log"
    cam_log=$root-camcorder.log
    record camcorder allow -u DROIDUIN_AUDIO -u PIPEWIRE_REMOTE PIPEWIRE_RUNTIME_DIR="$pw" \
        > "$cam_log" || true
    expect camcorder \
        "D/Audio: record camcorder state=1 recState=3 read=88200 sound=false paced=true" \
        "$(cat "$cam_log")"
    logged 'I/droiduin: audio: capture has no input after 500 ms (44100 Hz, 1 ch, source 5); recording silence' "$cam_log"
    grep '^D/AudioPerf: record camcorder' "$cam_log"

    # The daemon restarts under a playing AudioTrack: the track goes on (consumed by a null
    # sink meanwhile, no write fails) and is made again on the new daemon, as is a track
    # opened after the restart.
    # droiduin_nodes: how many droiduin stream nodes the daemon has.
    droiduin_nodes() {
        $pwenv pw-cli ls Node 2> /dev/null | grep -c 'node.name = "droiduin"' || true
    }
    rc_log=$root-reconnect.log
    rm -rf "$root-reconnect"
    env -u DROIDUIN_AUDIO -u PIPEWIRE_REMOTE PIPEWIRE_RUNTIME_DIR="$pw" \
        DROIDUIN_ROOT="$root-reconnect" timeout 120 target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.headless=1 -J-Daudio.reconnect=1 \
        tests/apks/audio/build/audio.apk > "$rc_log" 2>&1 &
    app=$!
    i=0
    until grep -q '^D/Audio: reconnect playing' "$rc_log" && [ "$(droiduin_nodes)" -ge 1 ]; do
        i=$((i + 1))
        [ $i -le 600 ] && kill -0 "$app" 2> /dev/null || {
            echo "FAIL: the reconnect track never played on PipeWire:" >&2
            cat "$rc_log" >&2
            exit 1
        }
        sleep 0.05
    done
    kill "$pw_pid"
    wait "$pw_pid" 2> /dev/null || true
    env -u DBUS_SESSION_BUS_ADDRESS XDG_RUNTIME_DIR="$pw" PIPEWIRE_RUNTIME_DIR="$pw" \
        pipewire -c "$pw/test.conf" > "$pw/daemon2.log" 2>&1 &
    pw_pid=$!
    nodes=0
    while kill -0 "$app" 2> /dev/null; do
        n=$(droiduin_nodes)
        [ "$n" -gt "$nodes" ] && nodes=$n
        sleep 0.1
    done
    wait "$app" || true
    [ "$nodes" -eq 2 ] || {
        echo "FAIL: $nodes droiduin streams on the restarted daemon, want 2 (restored, new):" >&2
        cat "$rc_log" >&2
        exit 1
    }
    checks=$((checks + 1))
    logged 'I/droiduin: audio: PipeWire reconnected' "$rc_log"
    grep -q '^I/droiduin: audio: PipeWire connection lost' "$rc_log" || {
        echo "FAIL: the lost connection was not noticed:" >&2
        cat "$rc_log" >&2
        exit 1
    }
    logged 'D/Audio: reconnect done errors=0 playing=3,3 second=3840' "$rc_log"
else
    echo "skip: AudioRecord on PipeWire (no pipewire or pw-link)"
fi
echo "ok: audio ($checks checks)"
