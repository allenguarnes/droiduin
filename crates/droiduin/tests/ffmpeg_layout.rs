//! Checks the FFmpeg struct offsets in `src/ffmpeg/layout.rs` (and the few fixed offsets in
//! `api.rs`) against the installed FFmpeg: compiles a probe printing `offsetof` for each field
//! with the system headers, and checks that those headers match the library `dlopen` finds.
//! Skips with a message when the headers, a C compiler or a supported libavcodec are missing.

#[allow(dead_code)]
#[path = "../src/ffmpeg/layout.rs"]
mod layout;

use std::{path::Path, process::Command};

use layout::{avio, buffer, ctx, format, frame, hwframes, packet, par, parser, stream};

const FIELDS: &[(&str, &str, usize)] = &[
    ("AVFrame", "data", frame::DATA),
    ("AVFrame", "linesize", frame::LINESIZE),
    ("AVFrame", "extended_data", frame::EXTENDED_DATA),
    ("AVFrame", "width", frame::WIDTH),
    ("AVFrame", "height", frame::HEIGHT),
    ("AVFrame", "nb_samples", frame::NB_SAMPLES),
    ("AVFrame", "format", frame::FORMAT),
    ("AVFrame", "pts", frame::PTS),
    ("AVPacket", "pts", packet::PTS),
    ("AVPacket", "dts", packet::DTS),
    ("AVPacket", "data", packet::DATA),
    ("AVPacket", "size", packet::SIZE),
    ("AVPacket", "stream_index", packet::STREAM_INDEX),
    ("AVPacket", "flags", packet::FLAGS),
    ("AVPacket", "duration", packet::DURATION),
    ("AVCodecParameters", "codec_type", par::CODEC_TYPE),
    ("AVCodecParameters", "codec_id", par::CODEC_ID),
    ("AVCodecParameters", "extradata", par::EXTRADATA),
    ("AVCodecParameters", "extradata_size", par::EXTRADATA_SIZE),
    ("AVCodecParameters", "coded_side_data", par::CODED_SIDE_DATA),
    (
        "AVCodecParameters",
        "nb_coded_side_data",
        par::NB_CODED_SIDE_DATA,
    ),
    ("AVCodecParameters", "format", par::FORMAT),
    ("AVCodecParameters", "bit_rate", par::BIT_RATE),
    ("AVCodecParameters", "profile", par::PROFILE),
    ("AVCodecParameters", "level", par::LEVEL),
    ("AVCodecParameters", "width", par::WIDTH),
    ("AVCodecParameters", "height", par::HEIGHT),
    ("AVCodecParameters", "framerate", par::FRAMERATE),
    ("AVCodecParameters", "color_range", par::COLOR_RANGE),
    ("AVCodecParameters", "color_primaries", par::COLOR_PRIMARIES),
    ("AVCodecParameters", "color_trc", par::COLOR_TRC),
    ("AVCodecParameters", "color_space", par::COLOR_SPACE),
    ("AVCodecParameters", "ch_layout", par::CH_LAYOUT),
    ("AVCodecParameters", "sample_rate", par::SAMPLE_RATE),
    ("AVCodecParameters", "frame_size", par::FRAME_SIZE),
    ("AVCodecContext", "hw_frames_ctx", ctx::HW_FRAMES_CTX),
    ("AVCodecParserContext", "flags", parser::FLAGS),
    (
        "AVHWFramesContext",
        "initial_pool_size",
        hwframes::INITIAL_POOL_SIZE,
    ),
    ("AVHWFramesContext", "format", hwframes::FORMAT),
    ("AVHWFramesContext", "sw_format", hwframes::SW_FORMAT),
    ("AVHWFramesContext", "width", hwframes::WIDTH),
    ("AVHWFramesContext", "height", hwframes::HEIGHT),
    ("AVBufferRef", "data", buffer::DATA),
    ("AVFormatContext", "pb", format::PB),
    ("AVFormatContext", "nb_streams", format::NB_STREAMS),
    ("AVFormatContext", "streams", format::STREAMS),
    ("AVFormatContext", "duration", format::DURATION),
    ("AVFormatContext", "metadata", format::METADATA),
    ("AVStream", "codecpar", stream::CODECPAR),
    ("AVStream", "time_base", stream::TIME_BASE),
    ("AVStream", "duration", stream::DURATION),
    ("AVStream", "metadata", stream::METADATA),
    ("AVStream", "avg_frame_rate", stream::AVG_FRAME_RATE),
    ("AVIOContext", "buffer", avio::BUFFER),
    // Fixed offsets in api.rs.
    ("AVCodecDescriptor", "id", 0),
    ("AVCodecDescriptor", "name", 8),
    ("AVChannelLayout", "nb_channels", 4),
    ("AVChannelLayout", "opaque", 16),
    ("AVDictionaryEntry", "value", 8),
];

/// Fields whose offset depends on the release (the offset here is unused).
const PER_MAJOR: &[(&str, &str, usize)] =
    &[("AVFrame", "pict_type", 0), ("AVFrame", "ch_layout", 0)];

#[test]
fn layout_matches_installed_ffmpeg() {
    if !Path::new("/usr/include/libavformat/avformat.h").exists() {
        eprintln!("skipped: no FFmpeg headers in /usr/include");
        return;
    }
    let dir = Path::new(env!("CARGO_TARGET_TMPDIR")).join("ffmpeg_layout");
    std::fs::create_dir_all(&dir).unwrap();
    let mut c = String::from(
        "#include <stdio.h>\n#include <stddef.h>\n#include <libavformat/avformat.h>\n\
         #include <libavcodec/codec_desc.h>\n#include <libavutil/hwcontext.h>\n#include <libavcodec/avcodec.h>\n\
         int main(void) {\n\
         printf(\"major %d\\n\", LIBAVCODEC_VERSION_MAJOR);\n",
    );
    for (s, f, _) in FIELDS.iter().chain(PER_MAJOR) {
        c.push_str(&format!(
            "printf(\"{s}.{f} %zu\\n\", offsetof({s}, {f}));\n"
        ));
    }
    c.push_str("printf(\"AVChannelLayout %zu\\n\", sizeof(AVChannelLayout));\n}\n");
    let src = dir.join("probe.c");
    let exe = dir.join("probe");
    std::fs::write(&src, c).unwrap();
    match Command::new("cc").arg("-o").arg(&exe).arg(&src).status() {
        Ok(s) if s.success() => {}
        Ok(s) => panic!("probe failed to compile ({s})"),
        Err(e) => {
            eprintln!("skipped: no C compiler ({e})");
            return;
        }
    }
    let out = Command::new(&exe).output().unwrap();
    let out = String::from_utf8(out.stdout).unwrap();
    let value = |key: &str| -> usize {
        out.lines()
            .find_map(|l| l.strip_prefix(key)?.strip_prefix(' ')?.parse().ok())
            .unwrap_or_else(|| panic!("{key} missing from probe output:\n{out}"))
    };

    let major = value("major") as u32;
    assert!(
        (61..=63).contains(&major),
        "headers are libavcodec {major}; supported are 61-63"
    );
    // The headers describe the library we would load.
    // SAFETY: libavcodec has no unsound initializers; avcodec_version takes no arguments.
    let lib_major = unsafe {
        let lib = libloading::Library::new(format!("libavcodec.so.{major}"))
            .expect("headers without their library");
        let version: libloading::Symbol<unsafe extern "C" fn() -> u32> =
            lib.get(b"avcodec_version").unwrap();
        version() >> 16
    };
    assert_eq!(lib_major, major);

    let mut wrong = Vec::new();
    let per_major = [frame::pict_type(major), frame::ch_layout(major)];
    let per_major = PER_MAJOR
        .iter()
        .zip(per_major)
        .map(|((s, f, _), o)| (*s, *f, o));
    for (s, f, ours) in FIELDS.iter().copied().chain(per_major) {
        let theirs = value(&format!("{s}.{f}"));
        if theirs != ours {
            wrong.push(format!("{s}.{f}: ours {ours}, headers {theirs}"));
        }
    }
    assert_eq!(value("AVChannelLayout"), 24, "AVChannelLayout size");
    assert!(wrong.is_empty(), "layout mismatches:\n{}", wrong.join("\n"));
}
