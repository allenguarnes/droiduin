#!/bin/sh
# Regenerates speech.xhe, the xHE-AAC (MPEG-D USAC, audio object type 42) fixture of
# tests/framework/codec.sh: 1 s of a synthetic voice-like signal (a gliding 120 Hz pulse with
# harmonics, 4 syllables per second, a little noise), mono, 44.1 kHz, 24 kbit/s, encoded from
# samples this script synthesizes, so the file carries no third-party content. At this rate
# the encoder codes the voiced parts in USAC's speech mode (LPD: ACELP/TCX), which FFmpeg's
# decoder lacks (AVERROR_PATCHWELCOME, as Instagram reels hit), next to frequency-domain ones.
# Needs a C compiler and the Fraunhofer xHE-AAC encoder (libfdk-aac >= 3.0, which ships
# libfdk-xhe-aac and its header); decoding the fixture only needs libfdk-aac.so.2.
#
# Format (ours, so the test feeds MediaCodec the way ExoPlayer does, without a container that
# FFmpeg would have to demux): "XHE1", u16 BE AudioSpecificConfig length, the ASC (csd-0),
# then per access unit a u16 BE length and its bytes.
# usage: gen-xhe.sh
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/gen-xhe.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
cat > "$tmp/gen.c" <<'C'
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <fdk-xhe-aac/xHEAACEnc.h>

#define RATE 44100
#define N RATE

static void check(int ret, const char *what) {
    if (ret != IIS_XHEAACENC_NO_ERROR && ret < IIS_XHEAACENC_WARNING_FIRST) {
        fprintf(stderr, "%s failed: %d\n", what, ret);
        exit(1);
    }
    if (ret >= IIS_XHEAACENC_ERROR_FIRST) {
        fprintf(stderr, "%s failed: %d\n", what, ret);
        exit(1);
    }
}

static void be16(FILE *f, unsigned v) {
    fputc(v >> 8, f);
    fputc(v & 0xff, f);
}

int main(int argc, char **argv) {
    static float pcm[N];
    unsigned noise = 1;
    for (int i = 0; i < N; i++) {
        float t = (float)i / RATE, tau = 2.0f * (float)M_PI;
        float env = 0.5f * (1.0f + sinf(tau * 4.0f * t));
        float f0 = 120.0f + 30.0f * sinf(tau * 0.7f * t);
        noise = noise * 1103515245u + 12345u;
        pcm[i] = env * (0.3f * sinf(tau * f0 * t) + 0.2f * sinf(tau * f0 * 3.1f * t)
                        + 0.1f * sinf(tau * f0 * 7.3f * t))
                 + 0.05f * ((noise >> 16) / 65536.0f - 0.5f);
    }
    /* Pass 1: loudness, which the encoder needs for the stream's loudness metadata. */
    IIS_XHEAACENC_LOUDNESS_SETUP setup = {RATE, IIS_XHEAACENC_CHANNELCONFIG_MONO, N, 1};
    IIS_XHEAACENC_LOUDNESS_INSTANCE_HANDLE loud;
    check(IIS_xHEAACEnc_Loudness_Open(&loud, setup), "Loudness_Open");
    check(IIS_xHEAACEnc_Loudness_Measure(loud, pcm, N), "Loudness_Measure");
    IIS_XHEAACENC_CONFIG_INSTANCE_HANDLE cfg;
    check(IIS_xHEAACEnc_Config_Open(&cfg, RATE, IIS_XHEAACENC_CHANNELCONFIG_MONO),
          "Config_Open");
    check(IIS_xHEAACEnc_Config_AddParamValueInt(cfg, IIS_XHEAACENC_PARAMETER_BITRATE, 24000),
          "bitrate");
    check(IIS_xHEAACEnc_Config_AddParamValueInt(cfg, IIS_XHEAACENC_PARAMETER_TRANSPORTFORMAT,
                                                IIS_XHEAACENC_TRANSPORTFORMAT_RAW),
          "transport");
    /* Switchable (seekable) AOT 42 streams need an ID. */
    check(IIS_xHEAACEnc_Config_AddParamValueInt(cfg, IIS_XHEAACENC_PARAMETER_STREAMID, 1),
          "stream id");
    check(IIS_xHEAACEnc_Config_AddParamValuePointer(cfg, IIS_XHEAACENC_PARAMETER_LOUDNESS_DATA,
                                                    loud),
          "loudness");
    check(IIS_xHEAACEnc_Config_Finalize(cfg), "Config_Finalize");
    IIS_XHEAACENC_INSTANCE_HANDLE enc;
    check(IIS_xHEAACEnc_Open(&enc, cfg), "Open");
    IIS_XHEAACENC_ASCINFO asc;
    check(IIS_xHEAACEnc_GetAscInfo(enc, &asc), "GetAscInfo");
    /* Pass 2: encode. */
    FILE *out = fopen(argv[1], "wb");
    fputs("XHE1", out);
    unsigned ascLen = (asc.ascSizeBits + 7) / 8;
    be16(out, ascLen);
    fwrite(asc.ascBuffer, 1, ascLen, out);
    static unsigned char au[65536];
    /* Feed what the encoder asks for, then flush (no samples) until it has no more output. */
    int at = 0;
    for (int flushes = 0; flushes < 64;) {
        int next = 0;
        check(IIS_xHEAACEnc_GetParam(enc, IIS_XHEAACENC_PARAMETER_SAMPLES_NEXT,
                                     IIS_XHEAACENC_PARAM_INT, &next, sizeof next),
              "samples next");
        int n = at < N ? (N - at < next ? N - at : next) : 0;
        int bytes = 0;
        IIS_XHEAACENC_AUINFO info;
        check(IIS_xHEAACEnc_EncodeFrame(enc, n ? pcm + at : NULL, n, au, &bytes, sizeof au,
                                        &info),
              "Encode");
        at += n;
        if (bytes > 0) {
            be16(out, bytes);
            fwrite(au, 1, bytes, out);
        } else if (n == 0) {
            break;
        }
        flushes += n == 0;
    }
    fclose(out);
    IIS_xHEAACEnc_Delete(enc);
    IIS_xHEAACEnc_Config_Delete(cfg);
    IIS_xHEAACEnc_Loudness_Delete(loud);
    return 0;
}
C
cc -O2 -o "$tmp/gen" "$tmp/gen.c" $(pkg-config --cflags --libs fdk-xhe-aac) -lm
"$tmp/gen" speech.xhe
echo "wrote $PWD/speech.xhe ($(wc -c < speech.xhe) bytes)"
