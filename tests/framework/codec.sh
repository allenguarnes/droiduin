#!/bin/sh
# End-to-end MediaCodec test over the system FFmpeg with the codec test APK on the null sink:
# MediaCodecList lists AAC and H.264 decoders; AAC (M4A and ADTS) and Opus/Ogg decode
# through MediaExtractor + synchronous MediaCodec to the sine's sample count and RMS;
# xHE-AAC (tests/apks/codec/speech.xhe, with USAC speech-mode frames FFmpeg lacks) decodes
# whole and audible, listed as a profile only with the system FDK AAC decoder, and stop()
# before configure is a no-op;
# MediaExtractor seeks; a flush before the output format was dequeued still reports it
# before the next output buffer; H.264 decodes to frames of the right size with the right YUV planes,
# drawn to a Surface, and again after a flush at the end of stream and a seek to 0 (a loop);
# a video smaller than its SurfaceView reaches the compositor at its own size and is scaled
# there, filtered (live, pixels read from the screen);
# a released codec's buffers give their memory back at once (an input and an output the app
# still holds read as zeros) and stay harmless to read and write;
# asynchronous callback mode matches the synchronous output; MediaPlayer
# plays M4A to completion; MediaMetadataRetriever reads Opus, an H.264 file's size, duration
# and frames, and an M4A's tags and cover art through a MediaDataSource; ThumbnailUtils
# thumbnails a video and a JPEG whose EXIF tags ExifInterface writes and reads back.
# MediaMuxer from fixture samples (no encoder): video at 15 h of uptime and audio 36 ms later,
# audio written first, reads back with video at 0 and audio at 36 ms (an MP4 edit list) and
# every sample, the last of each track too; the
# profile, level and color keys MediaExtractor reports for H.264 and HEVC (libx265 fixture,
# when the ffmpeg CLI has it) survive a remux with the same csd and samples.
# Encoders and MediaMuxer: every encoder MediaCodecList lists configures and starts, and the
# hardware ones (NVENC, Vulkan Video, VA-API, QSV: whichever encodes on this machine) are
# flagged and listed first; H.264 (I420 buffers and Images, request-sync) to MP4 through a
# descriptor, with orientation and location, on the software encoder and again on the
# hardware one when listed, and VP8 (NV12) to WebM, each read back with MediaExtractor and
# decoded to its colour; an input Surface drawn with GL at eglPresentationTimeANDROID times and a persistent
# one drawn with Canvas; MediaRecorder from a Surface; AAC (with a camera app's recording keys:
# AACObjectMain, which Android encodes as LC, max-input-size, pcm-encoding) to MP4 and Opus to Ogg decoded back
# to the sine; MediaMuxer with those AVC and AAC outputs written from two threads (whole each
# time), stop() racing a writer, a 7 hour timestamp jump (IllegalStateException, not FFmpeg's
# abort) and a track that never got a sample (the file still reads back). Each encoder check
# runs when MediaCodecList lists that encoder (its encoders
# depend on the system FFmpeg's build), else expects the app's "skip:" line.
# Fixtures are generated into target/ with the ffmpeg CLI. Skips when FFmpeg
# (libavcodec.so.61-63 or the CLI) is missing. Timings (D/CodecPerf: µs per decoded frame,
# encoded frames per second at 720p and 1080p from buffers and from a GL input Surface, per
# hardware and software encoder; µs per frame decoding H.264/HEVC/VP9/AV1 at 720x1280 and
# 1080x1920 without and with rendering to a SurfaceTexture) are printed, not compared.
# MediaPlayer video (a third run, VideoActivity): an M4A-soundtracked H.264 clip of one color
# per second plays from an asset descriptor (prepareAsync) into a SurfaceView, read back with
# PixelCopy: the size and onVideoSizeChanged before onPrepared, the first frame shown after
# prepare with MEDIA_INFO_VIDEO_RENDERING_START, the picture following the audio clock, seeks
# while paused (also to a frame between key frames) showing the frame at the target, a switch
# to a second SurfaceView while playing and clearing it, looping, completion on the last
# frame. A VideoView plays the same picture without audio from a file path (wall clock),
# seeks while playing and completes. Decode-and-show rates through the decoder's Surface
# output at 720p and 1080p are printed (D/CodecPerf: show).
# Hidden video (live, a fourth run inside a headless cage through tools/wl-inject,
# -Dvideo.hidden=1): decoding into a SurfaceView scrolled out of view, whose subsurface the
# compositor no longer shows nor sends frame callbacks, runs at (at least 70% of) the rate
# with it shown: the decoder never waits on the display. Shown and hidden alternate for three
# rounds and each keeps its best rate, so a load spike in one round doesn't decide it. The
# rates are printed.
# Hidden video (live, in a cage, -Dvideo.stop=1): a looping MediaPlayer video with sound
# plays into a SurfaceView while cage's output goes off. While it plays, the hidden window's
# Activity keeps running, its surface stays and the audio clock runs on (desktop users keep
# media playing in hidden windows). Paused while hidden, the Activity stops and the surface
# is destroyed after the grace (at least 3 s after the pause); shown again, the surface is
# created anew, the app sets the display to it, plays on and the picture shows again.
# Feed playback (live, in a cage, PlaybackActivity): a 1080x1920 video into a TextureView for
# 3 s reaches the view while two more decoders stay alive beside it, the older one replaced
# each second (a feed's preloaded players); frame counts, latency, CPU and memory are printed.
# Open-GOP HEVC (live, in a cage, PlaybackActivity; x265's default groups: CRA pictures with
# leading RASL pictures) into a TextureView: every pass through the clip gives as many frames
# as it had samples, and a decoder that started in software while the GPU's device opened
# moved to the GPU at a CRA within two groups.
# Hardware video decoders (live, in a cage, HardwareActivity; the cage renders on the GPU
# where it can, so it takes dmabufs, else on the CPU): whatever decoder MediaCodecList lists
# first for H.264 and HEVC, its flags, sizes, rates and performance points fit its kind (a
# hardware one is listed only where this machine's probe decoded with it, before the software
# one); 640x480 and 1280x720 H.264 and 1280x720 HEVC (when the ffmpeg CLI has libx265) decode
# to ByteBuffers with the right colours in the Image planes; one decoder takes a 640x480
# stream and then a 1280x720 one; one decodes the 640x480 stream five times over to
# ByteBuffers (a long run, which moves to the GPU where that reads back faster than software
# decodes); each decodes to a SurfaceView showing the right colour
# on screen (read from the compositor) for a red frame, a blue one and, after a flush and a
# seek, the first again; and one decoder's output moves with setOutputSurface from the
# SurfaceView to a SurfaceTexture and back, frames arriving at each. Then into a TextureView
# under the SurfaceView (which the window's renderer draws: a GPU decoder's pictures as they
# are where the renderer imports them, else converted): each clip and two more in full range
# (BT.601 and BT.709) show red, green, blue and, after a flush and a seek, red again within
# 10 of the pure colour on screen, and getBitmap gives the same; one decoder's output moves
# from the TextureView to the SurfaceView and back; and the H.264 clips, limited and full
# range, BT.601 and BT.709, each decode into a SurfaceTexture that the app's own GL samples as
# an external texture (a GPU decoder's pictures as they are where the app's GL was proven to
# sample them in those colours, else uploaded: red, then blue, read back with glReadPixels
# within 10 of the pure colour), which still gets frames after releaseTexImage. All of it runs twice: as
# the machine is, and with DROIDUIN_VIDEO_DECODE=software, where no hardware decoder may be
# listed or used. A listed hardware decoder decodes on the GPU only where that pays: for a
# Surface the compositor shows its frames on as dmabufs (here the 640x480 clip, BT.601, on a
# GPU cage), and for buffers where the probe measured reading them back faster than software;
# else in software. Which ran and why is printed, not compared: a machine without a GPU
# decoder, or a cage without a GPU renderer, passes on the fallbacks.
# The encoder probe runs once per prefix and machine configuration: the first run probes and
# caches the result (data/system/media_codecs.toml), and a second run, which only lists the
# encoders, reads the cache and lists the same ones. The first-query times of both are printed.
# A probe that doesn't finish (the helper process is killed after its limit) fails the test
# with the probe's warnings, and each run is killed if it outlives its timeout.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
if ! command -v ffmpeg > /dev/null; then
    echo "skip: codec (no ffmpeg CLI to generate fixtures)"
    exit 0
fi
if ! /sbin/ldconfig -p | grep -q 'libavcodec\.so\.6[123] '; then
    echo "skip: codec (no libavcodec.so.61-63)"
    exit 0
fi
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

fx=target/codec-fixtures
mkdir -p "$fx"
gen() {
    out=$fx/$1
    shift
    [ -s "$out" ] || ffmpeg -loglevel error -y "$@" "$out"
}
sine="aevalsrc=0.5*sin(440*2*PI*t):s=44100:d=1"
gen sine.m4a -f lavfi -i "$sine" -c:a aac -b:a 64k
gen sine.aac -f lavfi -i "$sine" -c:a aac -b:a 64k -f adts
gen sine.opus.ogg -f lavfi -i "aevalsrc=0.5*sin(440*2*PI*t):s=48000:d=1" -c:a libopus \
    -b:a 64k -f ogg
gen red.mp4 -f lavfi -i color=c=red:s=320x240:r=10:d=1 -c:v libx264 -pix_fmt yuv420p
gen cover.m4a -f lavfi -i "$sine" -f lavfi -i color=c=blue:s=32x32:r=1:d=1 -map 0 -map 1 \
    -c:a aac -b:a 64k -c:v mjpeg -disposition:v:0 attached_pic \
    -metadata title=Sine -metadata artist=Droiduin
gen perf.m4a -f lavfi -i "aevalsrc=0.5*sin(440*2*PI*t)|0.3*sin(660*2*PI*t):s=44100:d=10" \
    -c:a aac -b:a 128k
gen perf720.mp4 -f lavfi -i testsrc2=s=1280x720:r=30:d=4 -c:v libx264 -pix_fmt yuv420p \
    -preset veryfast
cp tests/apks/codec/speech.xhe "$fx/"
# Portrait video as Instagram serves it, 2 s at 30 fps per codec and size (the encoders the
# ffmpeg CLI lacks are skipped).
optional() {
    gen "$@" 2> /dev/null || rm -f "$fx/$1"
}
for size in 720x1280 1080x1920; do
    src="testsrc2=s=$size:r=30:d=2"
    gen "surf-avc-$size.mp4" -f lavfi -i "$src" -c:v libx264 -preset veryfast -pix_fmt yuv420p
    optional "surf-hevc-$size.mp4" -f lavfi -i "$src" -c:v libx265 -preset ultrafast \
        -x265-params log-level=error -pix_fmt yuv420p
    optional "surf-vp9-$size.webm" -f lavfi -i "$src" -c:v libvpx-vp9 -deadline realtime \
        -cpu-used 8 -b:v 3M -pix_fmt yuv420p
    optional "surf-av1-$size.mp4" -f lavfi -i "$src" -c:v libsvtav1 -preset 12 \
        -pix_fmt yuv420p
done
# Open groups of pictures as x265 makes them by default (an IDR, then a CRA picture with
# leading RASL pictures every second), 3 s.
optional open-hevc-720x1280.mp4 -f lavfi -i testsrc2=s=720x1280:r=30:d=3 -c:v libx265 \
    -preset ultrafast -pix_fmt yuv420p \
    -x265-params log-level=error:keyint=30:min-keyint=30:scenecut=0:open-gop=1
# HEVC with BT.601 color aspects, for the extractor's profile, level and color keys.
optional hevc.mp4 -f lavfi -i color=c=red:s=320x240:r=10:d=1 -c:v libx265 -preset ultrafast \
    -x265-params log-level=error:colorprim=smpte170m:transfer=smpte170m:colormatrix=smpte170m:range=limited \
    -pix_fmt yuv420p
gen perf1080.mp4 -f lavfi -i testsrc2=s=1920x1080:r=30:d=4 -c:v libx264 -pix_fmt yuv420p \
    -preset veryfast
# One second each of red, green, blue and white at 10 fps, key frames at 0 and 2 s only.
colors="color=c=red:s=320x240:r=10:d=1[r];color=c=lime:s=320x240:r=10:d=1[g];"
colors="${colors}color=c=blue:s=320x240:r=10:d=1[b];color=c=white:s=320x240:r=10:d=1[w];"
colors="${colors}[r][g][b][w]concat=n=4:v=1:a=0[v]"
x264="-c:v libx264 -pix_fmt yuv420p -x264-params keyint=20:min-keyint=20:scenecut=0"
# shellcheck disable=SC2086
gen colors.mp4 -filter_complex "$colors" -f lavfi \
    -i "aevalsrc=0.5*sin(440*2*PI*t):s=44100:d=4" -map "[v]" -map 0:a $x264 -c:a aac -b:a 32k
# shellcheck disable=SC2086
gen colors-v.mp4 -filter_complex "$colors" -map "[v]" $x264
# Left half black, right half white, 32x24: the edge is on a macroblock boundary, so it's sharp.
edge="color=c=black:s=16x24:r=10:d=1[l];color=c=white:s=16x24:r=10:d=1[r];[l][r]hstack[v]"
# shellcheck disable=SC2086
gen edge.mp4 -filter_complex "$edge" -map "[v]" $x264
# One second each of red, green, blue and white again, for the hardware decoders: 640x480
# (BT.601, as an untagged SD stream is taken) and 1280x720 tagged BT.709, H.264 and HEVC.
hw_colors() {
    printf '%s' "color=c=red:s=$1:r=10:d=1[r];color=c=lime:s=$1:r=10:d=1[g];"
    printf '%s' "color=c=blue:s=$1:r=10:d=1[b];color=c=white:s=$1:r=10:d=1[w];"
    printf '%s' "[r][g][b][w]concat=n=4:v=1:a=0"
}
bt709="-colorspace bt709 -color_primaries bt709 -color_trc bt709 -color_range tv"
to709=",scale=out_color_matrix=bt709:out_range=tv,format=yuv420p"
# shellcheck disable=SC2086
gen hw-sd-avc.mp4 -filter_complex "$(hw_colors 640x480)[v]" -map "[v]" $x264
# shellcheck disable=SC2086
gen hw-hd-avc.mp4 -filter_complex "$(hw_colors 1280x720)$to709[v]" -map "[v]" $x264 $bt709
# shellcheck disable=SC2086
optional hw-hd-hevc.mp4 -filter_complex "$(hw_colors 1280x720)$to709[v]" -map "[v]" \
    -c:v libx265 -preset ultrafast -pix_fmt yuv420p $bt709 -x265-params \
    log-level=error:keyint=20:min-keyint=20:scenecut=0:colorprim=bt709:transfer=bt709:colormatrix=bt709:range=limited
# The same colours in full range, BT.601 and BT.709, for the TextureView (tx-*: shown there
# only).
pc601=",scale=out_color_matrix=bt601:out_range=pc,format=yuvj420p"
pc709=",scale=out_color_matrix=bt709:out_range=pc,format=yuvj420p"
x264pc="-c:v libx264 -pix_fmt yuvj420p -x264-params keyint=20:min-keyint=20:scenecut=0"
# shellcheck disable=SC2086
gen tx-601-full.mp4 -filter_complex "$(hw_colors 640x480)$pc601[v]" -map "[v]" $x264pc \
    -colorspace smpte170m -color_primaries smpte170m -color_trc smpte170m -color_range pc
# shellcheck disable=SC2086
gen tx-709-full.mp4 -filter_complex "$(hw_colors 1280x720)$pc709[v]" -map "[v]" $x264pc \
    -colorspace bt709 -color_primaries bt709 -color_trc bt709 -color_range pc
sh tests/apks/codec/build.sh "$fx" > /dev/null

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/codec
rm -rf "$root"
export XDG_DATA_HOME="$root/xdg"
run_app() {
    DROIDUIN_ROOT=$root timeout -k 10 120 target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 tests/apks/codec/build/codec.apk "$@" 2>&1
}
# The encoder probe's warnings: a helper killed at its limit, or candidates that never answered.
probe_failed() {
    stuck=$(echo "$1" | grep '^W/droiduin: media codecs: ' || true)
    [ -n "$stuck" ] || return 1
    echo "FAIL: $2 encoder probe did not finish:" >&2
    echo "$stuck" >&2
}
log=$(run_app) || {
    probe_failed "$log" "the first run's" || true
    echo "FAIL: droiduin run exited nonzero (124/137: timed out):" >&2
    echo "$log" >&2
    exit 1
}
if probe_failed "$log" "the first run's"; then
    echo "$log" | grep '^I/droiduin: media codecs: ' >&2 || true
    exit 1
fi

got=$(echo "$log" | grep '^D/Codec: ' || true)
# The encoder checks expected, by the encoders the app listed.
listed=$(echo "$log" | grep '^D/CodecPerf: encoders:' || true)
has() {
    case "$listed" in *"c2.droiduin.$1.encoder"*) ;; *) has_hw "$1" || return 1 ;; esac
}
has_hw() {
    for accel in nvenc vulkan vaapi qsv; do
        case "$listed" in *"c2.droiduin.$1.$accel.encoder"*) return 0 ;; esac
    done
    return 1
}
video_out() {
    echo "D/Codec: roundtrip $1 tracks=1 sameMime=true size=320x240 duration~1s=true samples=30 syncs=2 formats=1 csd=true config=true frames=30 key0=true keys=2 eos=true red=ok location=$2"
}
encoding() {
    if has avc || has vp8 || has aac || has opus || has amrnb; then
        echo "D/Codec: encoders listed>0=true allOpen=true caps=true hardware=true unknown=IAE"
    else
        echo "D/Codec: encoders listed>0=false allOpen=true caps=true hardware=true unknown=IAE"
    fi
    case "$listed" in
    *"c2.droiduin.avc.encoder"*) video_out video/avc +37.4220-122.0841/ ;;
    *) echo "D/Codec: skip: no video/avc encoder" ;;
    esac
    case "$listed" in
    *"c2.droiduin.vp8.encoder"*) video_out video/x-vnd.on2.vp8 none ;;
    *) echo "D/Codec: skip: no video/x-vnd.on2.vp8 encoder" ;;
    esac
    if has_hw avc; then
        video_out "hardware video/avc" +37.4220-122.0841/
    else
        echo "D/Codec: skip: no hardware video/avc encoder"
    fi
    if has avc || has vp8; then
        cat <<'LINES'
D/Codec: glsurface frames=15 pts1=66666 eos=true tracks=1 sameMime=true size=320x240 duration~1s=true samples=15 syncs=1 blue=ok
D/Codec: canvassurface frames=5 eos=true key0=true plainSurface=IAE
D/Codec: recorder surface tracks=1 sameMime=true samples=10 red=ok
LINES
    fi
    if has aac; then
        echo "D/Codec: audio aac.m4a tracks=1 sameMime=true duration~1s=true csd0=5B pts0=0 sine=true"
    else
        echo "D/Codec: skip: no audio/mp4a-latm encoder"
    fi
    if has opus; then
        echo "D/Codec: audio opus.ogg tracks=1 sameMime=true duration~1s=true csd0=19B pts0=0 sine=true"
    else
        echo "D/Codec: skip: no audio/opus encoder"
    fi
    case "$listed" in
    *"c2.droiduin.avc.encoder"*)
        if has aac; then
            echo "D/Codec: muxer threads whole=true videoAll=true raced=ok jump=IllegalStateException emptyTrack=true"
        fi
        ;;
    esac
}
hevc_keys() {
    if [ -s "$fx/hevc.mp4" ]; then
        echo "D/Codec: keys hevc.mp4 video/hevc profile=0x1 level=0x4 color=0x4,0x2,0x3 remux=same"
    else
        echo "D/Codec: skip: no hevc.mp4"
    fi
}
if has aac; then aac_encoder=created; else aac_encoder=IllegalArgumentException; fi
# xHE-AAC is a listed profile with the system FDK AAC decoder only.
if /sbin/ldconfig -p | grep -q 'libfdk-aac\.so\.2 '; then xhe=true; else xhe=false; fi
want=$(cat <<WANT
D/Codec: list aac=c2.droiduin.aac.decoder avc=c2.droiduin.avc.decoder listed=true rate48k=true encoder=$aac_encoder
D/Codec: caps widths=[2, 8192] heightsFor640=[2, 8192] rates=[0, 960] achievable=null aacBitrate=[8000, 510000] pp=true,true,false
D/Codec: decode sine.m4a tracks=1 mime=audio/mp4a-latm csd0=5B rate=44100 ch=1 formats=1 sine=true eos=true
D/Codec: decode sine.aac tracks=1 mime=audio/mp4a-latm csd0=2B rate=44100 ch=1 formats=1 sine=true eos=true
D/Codec: decode sine.opus.ogg tracks=1 mime=audio/opus csd0=19B rate=48000 ch=1 formats=1 sine=true eos=true
D/Codec: xhe listed=$xhe stopBeforeConfigure=ok units=22 frames=22 samples=true rate=44100 ch=1 formats=1 audible=true eos=true
D/Codec: seek half=true sync=true start=0 samples>40=true end=-1
D/Codec: flush beforeFormat formatFirst=true formats=1 sine=true eos=true
D/Codec: video mime=video/avc csd=true,true size=320x240 frames=10 planes=ok,ok,ok stride=320/160 surfaceFrames>0=true replayed=10
D/Codec: buffers roomy=true readOnly=true exact=true held=true freedOnRelease=true staleUse=true
D/Codec: async finished=true sameFrames=true formats=1 sine=true onHandler=true
D/Codec: mediaplayer m4a duration~1s=true completed=true paced=true opusRetriever~1s=true
D/Codec: retriever video=yes 320x240 duration~1s=true frame=320x240 red=true scaled=160x120 frames=3 noCover=true dataSource~1s=true tags=Sine/Droiduin/null cover=true
D/Codec: thumbnails video=160x120 exif=6,Droiduin image40=true extract=20x20
D/Codec: muxer start video0=0 audio0~36ms=true all=true
D/Codec: keys red.mp4 video/avc profile=0x8 level=0x8 color=none,none,none remux=same
$(hevc_keys)
$(encoding)
D/Codec: done
WANT
)
if [ "$got" != "$want" ]; then
    echo "FAIL: codec log differs" >&2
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
# The second run reads the first one's probe from the prefix.
probe=$(echo "$log" | grep '^I/droiduin: media codecs: ' || true)
case "$probe" in
*"decoders probed"*) ;;
*)
    echo "FAIL: the first run did not probe the encoders: $probe" >&2
    exit 1
    ;;
esac
log2=$(run_app --component .MainActivity --ez encodersOnly=true) || {
    echo "FAIL: the second droiduin run exited nonzero (124/137: timed out):" >&2
    echo "$log2" >&2
    exit 1
}
cached=$(echo "$log2" | grep '^I/droiduin: media codecs: ' || true)
listed2=$(echo "$log2" | grep '^D/CodecPerf: encoders:' || true)
case "$cached" in
*"decoders from cache"*) ;;
*)
    echo "FAIL: the second run did not read the encoder cache: $cached" >&2
    echo "first run: $probe" >&2
    echo "$log" | grep '^W/droiduin: media codecs' >&2 || true
    echo "$log2" >&2
    exit 1
    ;;
esac
if [ "$listed2" != "$listed" ]; then
    echo "FAIL: the cached encoders differ: '$listed2', probed '$listed'" >&2
    exit 1
fi
vlog=$(DROIDUIN_ROOT=$root timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/codec/build/codec.apk --component .VideoActivity 2>&1) || {
    echo "FAIL: the video droiduin run exited nonzero:" >&2
    echo "$vlog" >&2
    exit 1
}
vgot=$(echo "$vlog" | grep '^D/Video: ' || true)
vwant=$(cat <<'WANT'
D/Video: prepared=true size=320x240 sizeChanged=320x240 duration~4s=true first=red renderingStart=1
D/Video: play 1.5s=green 2.5s=blue playing=true
D/Video: paused held=true seek 3.5s=white@3500 0.5s=red@500 1.9s=green@1900 playing=false
D/Video: switch new@2.5s=blue old=green cleared@3.5s=blue
D/Video: loop wrapped=true color=red completions=1 last=white playing=false
D/Video: videoview prepared=true size=320x240 1.5s=green seek 2.5s=true,blue completed=true last=white
D/Video: done
WANT
)
if [ "$vgot" != "$vwant" ]; then
    echo "FAIL: video log differs" >&2
    printf '%s\n' "$vwant" > "$root/want-video.txt"
    printf '%s\n' "$vgot" > "$root/got-video.txt"
    diff -u "$root/want-video.txt" "$root/got-video.txt" >&2 || true
    echo "full log:" >&2
    echo "$vlog" >&2
    exit 1
fi
hlog=$root/hidden.log
cat > "$root/hidden.steps" <<'STEPS'
wait-log "^D/Video: done" 90000
wait-exit 30000
STEPS
timeout -k 10 150 target/debug/wl-inject --size 420x900 --log "$hlog" \
    --script "$root/hidden.steps" -- env DROIDUIN_ROOT="$root" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dvideo.hidden=1 \
    tests/apks/codec/build/codec.apk --component .VideoActivity || {
    echo "FAIL: the hidden video run failed:" >&2
    cat "$hlog" >&2
    exit 1
}
if ! grep -qx 'D/Video: hidden valid=true fullRate=true' "$hlog"; then
    echo "FAIL: decoding into a hidden SurfaceView is held back:" >&2
    grep '^D/Video: \|^D/CodecPerf: \|^E/' "$hlog" >&2 || cat "$hlog" >&2
    exit 1
fi
slog=$root/stop.log
cat > "$root/stop.steps" <<'STEPS'
wait-log "^D/Video: stop playing" 30000
output off
wait-log "^D/Video: stop paused" 15000
wait-log "^D/Video: stop surfaceDestroyed playing" 15000
wait 1000
output on
wait-log "^D/Video: done" 30000
wait-exit 30000
STEPS
timeout -k 10 120 target/debug/wl-inject --size 420x900 --log "$slog" \
    --script "$root/stop.steps" -- env DROIDUIN_ROOT="$root" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dvideo.stop=1 \
    tests/apks/codec/build/codec.apk --component .VideoActivity || {
    echo "FAIL: the stopped video run failed:" >&2
    cat "$slog" >&2
    exit 1
}
if ! grep -qx 'D/Video: stop hidden kept=true surface=true playing=true moved=true' "$slog" ||
    ! grep -q '^I/ActivityTask: Window hidden: media playing' "$slog"; then
    echo "FAIL: a hidden window playing a video stops it:" >&2
    grep '^D/Video: \|^I/ActivityTask\|^E/\|Exception' "$slog" >&2 || cat "$slog" >&2
    exit 1
fi
if ! grep -qx 'D/Video: stop surfaceDestroyed playing=false paused=true graced=true' "$slog" ||
    ! grep -qx 'D/Video: stop resumed shown=true stopped=true playing=true moved=true picture=true' "$slog"; then
    echo "FAIL: a video paused while hidden doesn't stop after the grace, or doesn't play on:" >&2
    grep '^D/Video: \|^E/\|Exception' "$slog" >&2 || cat "$slog" >&2
    exit 1
fi
# A 32x24 video in a 320x240 SurfaceView (live): the compositor scales the video-sized buffer,
# so the black/white edge at x=160 is a ramp, not the step a nearest-pixel stretch gives.
elog=$root/scale.log
cat > "$root/scale.steps" <<'STEPS'
wait-log "^D/Video: scale shown 32x24" 30000
wait 500
expect-pixel 80 120 #000000 24
expect-pixel 157 120 #3d3d3d 40
expect-pixel 162 120 #bdbdbd 40
expect-pixel 240 120 #ffffff 24
wait-log "^D/Video: done" 30000
wait-exit 30000
STEPS
timeout -k 10 120 target/debug/wl-inject --size 420x900 --log "$elog" \
    --script "$root/scale.steps" -- env DROIDUIN_ROOT="$root" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dvideo.scale=1 \
    tests/apks/codec/build/codec.apk --component .VideoActivity || {
    echo "FAIL: a video scaled up in a SurfaceView isn't filtered:" >&2
    grep '^D/Video: \|^E/\|Exception' "$elog" >&2 || cat "$elog" >&2
    exit 1
}
# Feed-style playback (live, in a headless cage): 1080x1920 at 30 fps through MediaCodec into
# a TextureView for 3 s, beside two preloaded decoders of which one is replaced each second;
# frames must reach the view and decoders must have been replaced. Its frame counts, release-to-view latency,
# CPU and memory are printed, not compared.
plog=$root/playback.log
cat > "$root/playback.steps" <<'STEPS'
wait-log "^D/Playback: done" 60000
wait-exit 30000
STEPS
timeout -k 10 120 target/debug/wl-inject --size 540x960 --log "$plog" \
    --script "$root/playback.steps" -- env DROIDUIN_ROOT="$root" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dplayback.seconds=3 \
    -J-Dplayback.preloads=2 \
    tests/apks/codec/build/codec.apk --component .PlaybackActivity || {
    echo "FAIL: the playback run failed:" >&2
    cat "$plog" >&2
    exit 1
}
if ! grep -q '^D/Playback: summary .* shown=[1-9].* preloaded=[3-9]' "$plog"; then
    echo "FAIL: no TextureView frames in playback, or its preloaded decoders stalled:" >&2
    grep '^D/Playback\|^E/' "$plog" >&2 || cat "$plog" >&2
    exit 1
fi
# Hardware video decoders (live, in a cage): the same checks with the machine's decoders and
# with hardware decoding turned off.
hw_clips="hw-hd-avc.mp4"
[ ! -s "$fx/hw-hd-hevc.mp4" ] || hw_clips="$hw_clips hw-hd-hevc.mp4"
hw_clips="$hw_clips hw-sd-avc.mp4"
tx_clips="$hw_clips tx-601-full.mp4 tx-709-full.mp4"
{
    for clip in $hw_clips; do
        for shown in "shown=red #ff0000" "shown=blue #0000ff" "replay=red #ff0000"; do
            echo "wait-log \"^D/Hw: surface $clip ${shown% *}\" 60000"
            echo "wait 300"
            echo "expect-pixel 160 120 ${shown#* } 24"
        done
    done
    # The TextureView, under the SurfaceView: drawn by Droiduin's renderer, so within 10.
    for clip in $tx_clips; do
        for shown in "shown=red #ff0000" "shown=green #00ff00" "shown=blue #0000ff" \
            "replay=red #ff0000"; do
            echo "wait-log \"^D/Hw: texture $clip ${shown% *}\" 60000"
            echo "wait 300"
            echo "expect-pixel 160 360 ${shown#* } 10"
        done
    done
    echo 'wait-log "^D/Hw: texswap " 60000'
    echo "wait 300"
    echo "expect-pixel 160 360 #0000ff 10"
    echo 'wait-log "^D/Hw: done" 60000'
    echo 'wait-exit 30000'
} > "$root/hw.steps"
hw_want=$(
    echo "D/Hw: list video/avc fits=true found=true huge=true"
    echo "D/Hw: list video/hevc fits=true found=true huge=true"
    for clip in $hw_clips; do
        case $clip in hw-sd-*) size=640x480 ;; *) size=1280x720 ;; esac
        echo "D/Hw: buffer $clip size=$size frames=40 first=red at25=blue eos=true"
    done
    echo "D/Hw: adaptive sizes=640x480,1280x720 frames=60 last=white eos=true"
    echo "D/Hw: long hw-sd-avc.mp4 frames=200 last pass first=red at25=blue eos=true"
    for clip in $hw_clips; do
        echo "D/Hw: surface $clip shown=red frames=5"
        echo "D/Hw: surface $clip shown=blue frames=25"
        echo "D/Hw: surface $clip replay=red frames=3"
    done
    echo "D/Hw: swap hw-sd-avc.mp4 view=5 texture=25 arrived=true back=5"
    for clip in $tx_clips; do
        echo "D/Hw: texture $clip shown=red frames=5 bitmap=red"
        echo "D/Hw: texture $clip shown=green frames=15 bitmap=green"
        echo "D/Hw: texture $clip shown=blue frames=25 bitmap=blue"
        echo "D/Hw: texture $clip replay=red frames=3 bitmap=red"
    done
    echo "D/Hw: texswap hw-hd-avc.mp4 texture=5 view=10 back=10 bitmap=blue"
    for clip in $tx_clips; do
        case $clip in *-hevc.mp4) continue ;; esac
        echo "D/Hw: gl $clip first=red at25=blue pure=true timestamp=true arrived=true afterRelease=3 err=0"
    done
    echo "D/Hw: done"
)
# hw_run <renderer> <log> <DROIDUIN_VIDEO_DECODE>: HardwareActivity in a cage on that renderer
# (only "software" turns hardware decoding off).
hw_run() {
    timeout -k 10 300 target/debug/wl-inject --renderer "$1" --size 420x900 --log "$2" \
        --script "$root/hw.steps" -- env DROIDUIN_ROOT="$root" \
        DROIDUIN_VIDEO_DECODE="$3" target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        tests/apks/codec/build/codec.apk --component .HardwareActivity
}
hw_check() {
    hw_got=$(grep '^D/Hw: ' "$2" || true)
    if [ "$1" -ne 0 ] || [ "$hw_got" != "$hw_want" ]; then
        echo "FAIL: video decoders ($3): the run failed, a frame shows the wrong colour, or its log differs:" >&2
        printf '%s\n' "$hw_want" > "$root/want-hw.txt"
        printf '%s\n' "$hw_got" > "$root/got-hw.txt"
        diff -u "$root/want-hw.txt" "$root/got-hw.txt" >&2 || true
        grep '^D/HwInfo: \|^I/droiduin: MediaCodec\|^W/droiduin: MediaCodec\|^E/\|Exception' "$2" >&2 || true
        exit 1
    fi
}
# The cage on the GPU where that works (no app line at all: the cage did not come up).
hw_renderer=gles2
hw_log=$root/hw.log
hw_rc=0
hw_run gles2 "$hw_log" auto 2> "$root/hw.err" || hw_rc=$?
if [ "$hw_rc" -ne 0 ] && ! grep -q '^D/Hw: ' "$hw_log" 2> /dev/null; then
    hw_renderer=pixman
    hw_rc=0
    hw_run pixman "$hw_log" auto 2> "$root/hw.err" || hw_rc=$?
fi
[ "$hw_rc" -eq 0 ] || cat "$root/hw.err" >&2
hw_check "$hw_rc" "$hw_log" "as the machine is, cage on $hw_renderer"
# A hardware decoder that is listed decodes, or says why this stream went to software.
if grep -q '^D/HwInfo: video/avc .* hardware=true' "$hw_log" &&
    ! grep -q '^[IW]/droiduin: MediaCodec: h264' "$hw_log"; then
    echo "FAIL: a hardware H.264 decoder is listed, but nothing says what decoded:" >&2
    grep '^D/HwInfo: ' "$hw_log" >&2
    exit 1
fi
sw_log=$root/hw-software.log
hw_rc=0
hw_run "$hw_renderer" "$sw_log" software 2> "$root/hw.err" || hw_rc=$?
[ "$hw_rc" -eq 0 ] || cat "$root/hw.err" >&2
hw_check "$hw_rc" "$sw_log" "DROIDUIN_VIDEO_DECODE=software"
if grep -q '^D/HwInfo: .* hardware=true\|^I/droiduin: MediaCodec: .* decodes with ' "$sw_log" ||
    grep '^D/HwInfo: .* codec=' "$sw_log" | grep -qv 'codec=c2\.droiduin\.[a-z0-9]*\.decoder$'; then
    echo "FAIL: DROIDUIN_VIDEO_DECODE=software still lists or uses a hardware decoder:" >&2
    grep '^D/HwInfo: \|^I/droiduin: MediaCodec' "$sw_log" >&2
    exit 1
fi
# Open-GOP HEVC into a TextureView (live, in a cage on the renderer the hardware run used):
# every pass through the clip gives all
# its frames. A decoder that starts in software while the GPU's device opens (NVIDIA) moves
# to the GPU at a CRA picture within a group or two (the device opens in under a second),
# software decoding that CRA's leading pictures.
if [ -s "$fx/open-hevc-720x1280.mp4" ]; then
    olog=$root/open-gop.log
    timeout -k 10 120 target/debug/wl-inject --renderer "$hw_renderer" --size 540x960 --log "$olog" \
        --script "$root/playback.steps" -- env DROIDUIN_ROOT="$root" target/debug/droiduin run \
        --framework target/framework -J-Ddroiduin.density=1 -J-Dplayback.seconds=5 \
        -J-Dplayback.asset=open-hevc-720x1280.mp4 \
        tests/apks/codec/build/codec.apk --component .PlaybackActivity || {
        echo "FAIL: the open-GOP playback run failed:" >&2
        cat "$olog" >&2
        exit 1
    }
    if ! grep -q '^D/Playback: summary .* passes=[1-9][0-9]* complete=true' "$olog"; then
        echo "FAIL: open-GOP HEVC lost or repeated frames:" >&2
        grep '^D/Playback\|MediaCodec\|^E/' "$olog" >&2 || cat "$olog" >&2
        exit 1
    fi
    if grep -q '^I/droiduin: MediaCodec: hevc starts in software' "$olog"; then
        moved=$(sed -n 's/^I\/droiduin: MediaCodec: hevc decodes with .*, \([0-9]*\) frames in software first$/\1/p' "$olog")
        if [ -z "$moved" ] || [ "$moved" -gt 60 ]; then
            echo "FAIL: open-GOP HEVC started in software and did not move to the GPU at a CRA:" >&2
            grep '^D/Playback\|MediaCodec' "$olog" >&2
            exit 1
        fi
    fi
fi
echo "$log" | grep '^D/CodecPerf: '
grep '^D/Playback: summary' "$plog"
[ ! -s "$fx/open-hevc-720x1280.mp4" ] || grep '^D/Playback: summary\|MediaCodec: hevc' "$olog"
echo "$vlog" | grep '^D/CodecPerf: \|^D/MediaPlayer: video '
grep '^D/CodecPerf: ' "$hlog"
grep '^D/Video: stop surfaceDestroyed after' "$slog"
echo "video decoders, cage on $hw_renderer:"
grep '^D/HwInfo: video/' "$hw_log" | sed 's/^D\/HwInfo: /  /'
paths=$(grep '^[IW]/droiduin: MediaCodec: ' "$hw_log" | sort -u | sed 's/^.\/droiduin: MediaCodec: /  /')
echo "${paths:-  software decoding (no hardware decoder listed)}"
# What the probe could not prove of the decoders' frames, and why.
grep '^I/droiduin: media codecs: .* frames ' "$hw_log" | sort -u | sed 's/^I\/droiduin: media codecs: /  not proven: /' || true
echo "first query, probed: ${probe#I/droiduin: media codecs: }"
echo "first query, cached: ${cached#I/droiduin: media codecs: }"
echo "ok: codec ($(echo "$got" | wc -l) checks, $(echo "$vgot" | wc -l) video checks; hidden video plays on)"
