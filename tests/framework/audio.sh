#!/bin/sh
# End-to-end android.media test with the audio test APK on the null sink, which consumes audio
# at real-time rate and never reaches an audio server (DROIDUIN_AUDIO=null): AudioTrack
# streaming (blocking writes paced by playback, head position rate, timestamps, marker and
# periodic notifications, non-blocking partial writes, flush, stop drain), a float track from
# the Builder, a static track with loop points, the null sink's pacing (head after 500 ms is
# rate / 2), SoundPool loads (raw resource, asset fds; AAC through the system FFmpeg, or failing
# without it) and plays, MediaPlayer prepareAsync -> start -> completion for WAV/Ogg/MP3/FLAC
# plus seekTo, replay and stop/prepare, AAC (plays through FFmpeg; without FFmpeg, the error
# paths), MediaMetadataRetriever and stream volumes.
# Timings (D/AudioPerf) are printed, not compared.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/audio/build.sh > /dev/null
cargo build -q -p droiduin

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
    aac_start='allowed'
else
    pool_aac='4:1m' pool_play='aac=0' aac_prepare='aac prepare AAC not supported'
    aac_async='1,-1010' aac_start='IllegalStateException'
fi
want=$(cat <<WANT
D/Audio: minBuffer ok=true bad=-2 nativeRate=48000
D/Audio: track state=1 play=1 rate=22050 channels=1 format=2 stream=3 head=0 short=-3
D/Audio: stream written=22050 blockedPaced=true headRate=true timestamp=true tsFresh=true tsFrames=true underruns=0 marker=true periods>=8=true
D/Audio: nonblocking partial=true playState=2 headAfterFlush=0
D/Audio: stop playState=1
D/Audio: stopped head=0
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
D/Audio: $aac_prepare
D/Audio: aac async error=$aac_async
D/Audio: aac start $aac_start
D/Audio: create missing=null
D/Audio: retriever ogg=500/Droiduin Sine wav=500/null
D/Audio: volume low=2 back=5 focus=1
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
echo "$log" | grep '^D/AudioPerf: '
echo "ok: audio ($(echo "$got" | wc -l) checks)"
