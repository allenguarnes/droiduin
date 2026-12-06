#!/bin/sh
# Regenerates the hardware decoder probe's streams (`../probe.rs`): per codec and size, one
# group of eight flat grey pictures (a key frame and seven that repeat it), each stored as a
# little-endian u32 length and the access unit (Annex B for H.264 and HEVC, a frame for VP9, a
# temporal unit for AV1). Flat pictures keep 8K streams at a few hundred bytes.
# Needs ffmpeg with libx264, libx265, libvpx and libaom, ffprobe and python3.
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for size in 1920x1080 3840x2160 7680x4320; do
    src="color=c=gray:size=${size}:rate=30"
    common="-y -hide_banner -loglevel error -f lavfi -i $src -frames:v 8 -pix_fmt yuv420p -threads 1"
    # shellcheck disable=SC2086
    {
        ffmpeg $common -c:v libx264 -preset medium -qp 51 -bf 0 -g 8 -x264-params "ref=1:log-level=error" "$tmp/avc.h264"
        ffmpeg $common -c:v libx265 -preset medium -qp 51 \
            -x265-params "bframes=0:keyint=8:log-level=error" "$tmp/hevc.hevc"
        ffmpeg $common -c:v libvpx-vp9 -deadline good -cpu-used 5 -crf 63 -b:v 0 -g 8 -lag-in-frames 0 \
            "$tmp/vp9.ivf"
        ffmpeg $common -c:v libaom-av1 -cpu-used 8 -crf 63 -b:v 0 -g 8 -lag-in-frames 0 \
            "$tmp/av1.ivf"
    }
    for f in avc.h264 hevc.hevc vp9.ivf av1.ivf; do
        ffprobe -v error -show_entries packet=pos,size -of csv=p=0 "$tmp/$f" >"$tmp/packets"
        # An IVF packet's position is that of its 12-byte frame header.
        case $f in *.ivf) skip=12 ;; *) skip=0 ;; esac
        python3 - "$tmp/$f" "$tmp/packets" "${f%.*}_${size#*x}.bin" "$skip" <<'PY'
import struct, sys
data = open(sys.argv[1], "rb").read()
skip = int(sys.argv[4])
out = bytearray()
for line in open(sys.argv[2]):
    size, pos = (int(v) for v in line.strip().split(",")[:2])
    out += struct.pack("<I", size) + data[pos + skip:pos + skip + size]
open(sys.argv[3], "wb").write(out)
PY
    done
done
ls -l ./*.bin
