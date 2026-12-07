//! Checks the FFmpeg struct offsets in `src/ffmpeg/layout.rs` (and the few fixed offsets in
//! `api.rs`) against the installed FFmpeg: compiles a probe printing `offsetof` for each field
//! with the system headers, and checks that those headers match the library `dlopen` finds.
//! Skips with a message when the headers, a C compiler or a supported libavcodec are missing.

#[allow(dead_code)]
#[path = "../src/ffmpeg/layout.rs"]
mod layout;

use std::{path::Path, process::Command};

use layout::{
    avio, buffer, ctx, drm, format, frame, hwdevice, hwframes, packet, par, parser, stream,
};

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
    ("AVCodecParserContext", "flags", parser::FLAGS),
    ("AVBufferRef", "data", buffer::DATA),
    ("AVFormatContext", "pb", format::PB),
    ("AVFormatContext", "nb_streams", format::NB_STREAMS),
    ("AVFormatContext", "streams", format::STREAMS),
    ("AVStream", "codecpar", stream::CODECPAR),
    ("AVStream", "time_base", stream::TIME_BASE),
    ("AVStream", "duration", stream::DURATION),
    ("AVStream", "metadata", stream::METADATA),
    ("AVStream", "avg_frame_rate", stream::AVG_FRAME_RATE),
    ("AVIOContext", "buffer", avio::BUFFER),
    ("AVDRMFrameDescriptor", "nb_objects", drm::NB_OBJECTS),
    ("AVDRMFrameDescriptor", "objects", drm::OBJECTS),
    ("AVDRMFrameDescriptor", "nb_layers", drm::NB_LAYERS),
    ("AVDRMFrameDescriptor", "layers", drm::LAYERS),
    ("AVDRMObjectDescriptor", "fd", drm::OBJECT_FD),
    (
        "AVDRMObjectDescriptor",
        "format_modifier",
        drm::OBJECT_MODIFIER,
    ),
    ("AVDRMLayerDescriptor", "format", drm::LAYER_FORMAT),
    ("AVDRMLayerDescriptor", "nb_planes", drm::LAYER_NB_PLANES),
    ("AVDRMLayerDescriptor", "planes", drm::LAYER_PLANES),
    ("AVDRMPlaneDescriptor", "object_index", drm::PLANE_OBJECT),
    ("AVDRMPlaneDescriptor", "offset", drm::PLANE_OFFSET),
    ("AVDRMPlaneDescriptor", "pitch", drm::PLANE_PITCH),
    // Fixed offsets in api.rs.
    ("AVCodecDescriptor", "id", 0),
    ("AVCodecDescriptor", "name", 8),
    ("AVChannelLayout", "nb_channels", 4),
    ("AVChannelLayout", "opaque", 16),
    ("AVDictionaryEntry", "value", 8),
];

/// Struct sizes we rely on: arrays of them are stepped through, or they are passed by value.
const SIZES: &[(&str, usize)] = &[
    ("AVChannelLayout", 24),
    ("AVDRMObjectDescriptor", drm::OBJECT_SIZE),
    ("AVDRMLayerDescriptor", drm::LAYER_SIZE),
    ("AVDRMPlaneDescriptor", drm::PLANE_SIZE),
];

/// A field's offset for libavcodec `major`.
type OffsetOf = fn(u32) -> usize;

/// Fields whose offset depends on the release.
const PER_MAJOR: &[(&str, &str, OffsetOf)] = &[
    ("AVFrame", "pict_type", frame::pict_type),
    ("AVFrame", "ch_layout", frame::ch_layout),
    ("AVCodecParameters", "coded_side_data", par::coded_side_data),
    (
        "AVCodecParameters",
        "nb_coded_side_data",
        par::nb_coded_side_data,
    ),
    ("AVCodecParameters", "format", par::format),
    ("AVCodecParameters", "bit_rate", par::bit_rate),
    ("AVCodecParameters", "profile", par::profile),
    ("AVCodecParameters", "level", par::level),
    ("AVCodecParameters", "width", par::width),
    ("AVCodecParameters", "height", par::height),
    ("AVCodecParameters", "framerate", par::framerate),
    ("AVCodecParameters", "color_range", par::color_range),
    ("AVCodecParameters", "color_primaries", par::color_primaries),
    ("AVCodecParameters", "color_trc", par::color_trc),
    ("AVCodecParameters", "color_space", par::color_space),
    ("AVCodecParameters", "ch_layout", par::ch_layout),
    ("AVCodecParameters", "sample_rate", par::sample_rate),
    ("AVCodecParameters", "frame_size", par::frame_size),
    ("AVCodecContext", "hw_frames_ctx", ctx::hw_frames_ctx),
    ("AVCodecContext", "hw_device_ctx", ctx::hw_device_ctx),
    (
        "AVHWFramesContext",
        "initial_pool_size",
        hwframes::initial_pool_size,
    ),
    ("AVHWFramesContext", "format", hwframes::format),
    ("AVHWFramesContext", "sw_format", hwframes::sw_format),
    ("AVHWFramesContext", "width", hwframes::width),
    ("AVHWFramesContext", "height", hwframes::height),
    ("AVHWDeviceContext", "hwctx", hwdevice::hwctx),
    ("AVFormatContext", "duration", format::duration),
    ("AVFormatContext", "metadata", format::metadata),
];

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
         #include <libavcodec/codec_desc.h>\n#include <libavutil/hwcontext.h>\n\
         #include <libavutil/hwcontext_drm.h>\n#include <libavcodec/avcodec.h>\n\
         int main(void) {\n\
         printf(\"major %d\\n\", LIBAVCODEC_VERSION_MAJOR);\n",
    );
    let names = FIELDS
        .iter()
        .map(|(s, f, _)| (s, f))
        .chain(PER_MAJOR.iter().map(|(s, f, _)| (s, f)));
    for (s, f) in names {
        c.push_str(&format!(
            "printf(\"{s}.{f} %zu\\n\", offsetof({s}, {f}));\n"
        ));
    }
    for (s, _) in SIZES {
        c.push_str(&format!("printf(\"{s} %zu\\n\", sizeof({s}));\n"));
    }
    c.push_str("}\n");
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
        (60..=63).contains(&major),
        "headers are libavcodec {major}; supported are 60-63"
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
    let per_major = PER_MAJOR.iter().map(|(s, f, at)| (*s, *f, at(major)));
    for (s, f, ours) in FIELDS.iter().copied().chain(per_major) {
        let theirs = value(&format!("{s}.{f}"));
        if theirs != ours {
            wrong.push(format!("{s}.{f}: ours {ours}, headers {theirs}"));
        }
    }
    for (s, size) in SIZES {
        assert_eq!(value(s), *size, "{s} size");
    }
    assert!(wrong.is_empty(), "layout mismatches:\n{}", wrong.join("\n"));
}
