#!/bin/sh
# Regenerates the hardware decoder probe's streams (`../probe.rs`), each one group of eight
# pictures (a key frame and seven that follow it) stored per access unit as a little-endian
# u32 length and the unit (Annex B for H.264 and HEVC, a frame for VP9, a temporal unit for
# AV1):
# - per codec and size, flat grey pictures, which keep 8K streams at a few hundred bytes: what
#   decodes, and how large;
# - per codec, 1920x1080 pictures with detail and noise (`*_textured.bin`), which cost a
#   software decoder what real video does: whether reading frames back from the GPU beats
#   decoding them in software.
# Needs ffmpeg with libx264, libx265, libvpx and libaom, ffprobe and python3.
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# pack <elementary stream> <output>: the stream's packets, each behind its length.
pack() {
    ffprobe -v error -show_entries packet=pos,size -of csv=p=0 "$1" > "$tmp/packets"
    # An IVF packet's position is that of its 12-byte frame header.
    case $1 in *.ivf) skip=12 ;; *) skip=0 ;; esac
    python3 - "$1" "$tmp/packets" "$2" "$skip" << 'PY'
import struct, sys
data = open(sys.argv[1], "rb").read()
skip = int(sys.argv[4])
out = bytearray()
for line in open(sys.argv[2]):
    size, pos = (int(v) for v in line.strip().split(",")[:2])
    out += struct.pack("<I", size) + data[pos + skip:pos + skip + size]
open(sys.argv[3], "wb").write(out)
PY
}
# encode <lavfi source> <x264 rate> <x265 rate> <vp9 and av1 crf>
encode() {
    common="-y -hide_banner -loglevel error -f lavfi -i $1 -frames:v 8 -pix_fmt yuv420p -threads 1"
    # shellcheck disable=SC2086
    {
        ffmpeg $common -c:v libx264 -preset medium $2 -bf 0 -g 8 -x264-params "ref=1:log-level=error" "$tmp/avc.h264"
        ffmpeg $common -c:v libx265 -preset medium $3 \
            -x265-params "bframes=0:keyint=8:log-level=error" "$tmp/hevc.hevc"
        ffmpeg $common -c:v libvpx-vp9 -deadline good -cpu-used 5 -crf "$4" -b:v 0 -g 8 -lag-in-frames 0 \
            "$tmp/vp9.ivf"
        ffmpeg $common -c:v libaom-av1 -cpu-used 8 -crf "$4" -b:v 0 -g 8 -lag-in-frames 0 \
            "$tmp/av1.ivf"
    }
}
for size in 1920x1080 3840x2160 7680x4320; do
    encode "color=c=gray:size=${size}:rate=30" "-qp 51" "-qp 51" 63
    for f in avc.h264 hevc.hevc vp9.ivf av1.ivf; do
        pack "$tmp/$f" "${f%.*}_${size#*x}.bin"
    done
done
encode "testsrc2=size=1920x1080:rate=30,noise=alls=4:allf=t" "-crf 36" "-crf 38" 52
for f in avc.h264 hevc.hevc vp9.ivf av1.ivf; do
    pack "$tmp/$f" "${f%.*}_textured.bin"
done
ls -l ./*.bin
