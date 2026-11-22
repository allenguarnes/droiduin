#!/bin/sh
# Regenerates the encoded test sounds in assets/: half a second of a 440 Hz sine at
# 22.05 kHz mono, amplitude 0.5, titled "Droiduin Sine". The encoders (ffmpeg with
# libvorbis and its AAC encoder, lame, flac) only produce test data; nothing of them is
# linked or shipped. WAV fixtures are synthesized at test time instead.
set -eu
cd "$(dirname "$0")/assets"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/droiduin-audio.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
src="aevalsrc=0.5*sin(440*2*PI*t):s=22050:d=0.5"
ffmpeg -loglevel error -y -f lavfi -i "$src" -bitexact -map_metadata -1 -c:a pcm_s16le "$tmp/sine.wav"
ffmpeg -loglevel error -y -i "$tmp/sine.wav" -c:a libvorbis -q:a 0 \
    -metadata title="Droiduin Sine" sine.ogg
lame --quiet -b 32 --tt "Droiduin Sine" --id3v2-only "$tmp/sine.wav" sine.mp3
flac --silent -f --best -T "TITLE=Droiduin Sine" -o sine.flac "$tmp/sine.wav"
ffmpeg -loglevel error -y -i "$tmp/sine.wav" -c:a aac -b:a 32k -f adts sine.aac
ls -l sine.ogg sine.mp3 sine.flac sine.aac
