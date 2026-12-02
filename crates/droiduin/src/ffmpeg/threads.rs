//! How many threads a video decoder gets: enough to decode its picture size and frame rate
//! well ahead of real time, and no more. FFmpeg's own choice (`threads=0`) is a frame thread
//! per core, up to 16, and each frame thread keeps its own decoding context and a picture in
//! flight: a 1080x1920 H.264 decoder holds 121 MB with 16 threads, 31 MB with 2, 23 MB with 1
//! (malloc in use after decoding; 3840x2160: 457 / 118 / 87 MB). Apps keep several players
//! (a video feed: the current clip and preloaded ones), where Android's hardware decoders
//! keep a few fixed buffers each. Slice threads would cost no pictures, but only help streams
//! coded in several slices, tiles or wavefronts, which phone uploads rarely are.
//!
//! The size comes from the stream's parameters when a demuxer gave them, else from the first
//! packet: FFmpeg's parser reads H.264/HEVC/AV1 sequence headers (and the H.264/HEVC frame
//! rate), and VP9 key frames carry their size (`csd::vp9_key_frame_size`).

use std::{ffi::c_int, sync::OnceLock};

use super::{
    api::{self, Api, Ptr},
    csd,
    layout::{self, par, parser},
};

/// The most threads a decoder gets.
pub(super) const MAX: usize = 8;
/// The frame rate assumed when the stream doesn't say.
const DEFAULT_FPS: f64 = 30.0;

/// Pixels per second (of picture size x frame rate) each thread is given, by FFmpeg codec.
/// One thread decodes about 14x that on a Ryzen 7 5800X3D core (1080x1920: H.264 339 fps,
/// HEVC 359, VP9 289, AV1 with dav1d 434), so a core a third as fast still decodes 4x real
/// time. AV1's figure is higher because a second dav1d thread doubles its memory (frame delay
/// 2: 59 MB at 1080x1920 vs 32 MB) while one thread is the fastest of all; VP9's is lower,
/// being slowest.
fn pixels_per_thread(codec: &str) -> f64 {
    match codec {
        "av1" => 64e6,
        "vp9" => 40e6,
        _ => 50e6,
    }
}

/// Threads for decoding `codec` pictures of `size` on `cores` CPUs: 1 at 720x1280 30 fps, 2
/// at 1080x1920 30 fps (H.264), 3 at 1920x1080 60 fps, 8 at 3840x2160 60 fps. An unknown size
/// counts as 1080x1920 and an unknown rate as 30 fps (a decoder that would need more than its
/// threads still plays, with less headroom, rather than failing).
pub(super) fn count(codec: &str, size: Size, cores: usize) -> usize {
    let (w, h) = if size.width == 0 || size.height == 0 {
        (1080, 1920)
    } else {
        (size.width, size.height)
    };
    let fps = if size.fps.is_finite() && size.fps >= 1.0 {
        size.fps.min(240.0)
    } else {
        DEFAULT_FPS
    };
    let rate = f64::from(w) * f64::from(h) * fps;
    let n = (rate / pixels_per_thread(codec)).ceil() as usize;
    n.clamp(1, MAX.min(cores.max(1)))
}

/// The CPUs this process may use.
pub(super) fn cores() -> usize {
    static CORES: OnceLock<usize> = OnceLock::new();
    *CORES.get_or_init(|| std::thread::available_parallelism().map_or(1, |n| n.get()))
}

/// The picture size and frame rate (0 when unknown) of the stream `ctx` was set up for,
/// before it opens: its parameters, else what the first packet `first` says.
///
/// # Safety
/// `ctx` is an allocated, unopened context of codec `id` with its parameters set.
pub(super) unsafe fn picture(api: &Api, ctx: Ptr, name: &str, id: c_int, first: &[u8]) -> Size {
    // SAFETY: per the contract; `par` is ours and freed here.
    unsafe {
        let mut par = (api.avcodec_parameters_alloc)();
        if par.is_null() || (api.avcodec_parameters_from_context)(par, ctx) < 0 {
            (api.avcodec_parameters_free)(&mut par);
            return Size::default();
        }
        let mut size = Size::of(api.major, par);
        if size.width == 0 || size.height == 0 {
            if name == "vp9" {
                if let Some((width, height)) = csd::vp9_key_frame_size(first) {
                    size = Size {
                        width,
                        height,
                        fps: 0.0,
                    };
                }
            } else if parse(api, par, id, first) {
                size = Size::of(api.major, par);
            }
        }
        (api.avcodec_parameters_free)(&mut par);
        size
    }
}

/// A picture size and frame rate (0 when unknown).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(super) struct Size {
    pub(super) width: u32,
    pub(super) height: u32,
    pub(super) fps: f64,
}

impl Size {
    /// # Safety
    /// `par` is a live `AVCodecParameters` of libavcodec `major`.
    unsafe fn of(major: u32, par: Ptr) -> Self {
        // SAFETY: per the contract.
        let (w, h, rate): (c_int, c_int, api::Rational) = unsafe {
            (
                layout::get(par, par::width(major)),
                layout::get(par, par::height(major)),
                layout::get(par, par::framerate(major)),
            )
        };
        Self {
            width: w.max(0) as u32,
            height: h.max(0) as u32,
            fps: if rate.num > 0 && rate.den > 0 {
                f64::from(rate.num) / f64::from(rate.den)
            } else {
                0.0
            },
        }
    }
}

/// `PARSER_FLAG_COMPLETE_FRAMES`: each input is one whole frame.
const COMPLETE_FRAMES: c_int = 1;

/// Runs FFmpeg's parser for codec `id` over packet `data` with the extradata of `par`, and
/// writes what it found (size, frame rate) back to `par`. False without a parser.
///
/// # Safety
/// `par` is a live `AVCodecParameters` of codec `id`.
unsafe fn parse(api: &Api, par: Ptr, id: c_int, data: &[u8]) -> bool {
    let Ok(len) = c_int::try_from(data.len()) else {
        return false;
    };
    // Parsers read up to the padding past the end.
    let mut buf = Vec::with_capacity(data.len() + api::PADDING);
    buf.extend_from_slice(data);
    buf.resize(data.len() + api::PADDING, 0);
    // SAFETY: fresh parser and context, freed here; `buf` outlives the call.
    unsafe {
        let parser_ctx = (api.av_parser_init)(id);
        if parser_ctx.is_null() {
            return false;
        }
        let mut ctx = (api.avcodec_alloc_context3)(std::ptr::null_mut());
        let mut found = false;
        if !ctx.is_null() && (api.avcodec_parameters_to_context)(ctx, par) >= 0 {
            let flags: c_int = layout::get(parser_ctx, parser::FLAGS);
            layout::set(parser_ctx, parser::FLAGS, flags | COMPLETE_FRAMES);
            let (mut out, mut out_len) = (std::ptr::null_mut(), 0);
            (api.av_parser_parse2)(
                parser_ctx,
                ctx,
                &mut out,
                &mut out_len,
                buf.as_ptr(),
                len,
                api::NOPTS,
                api::NOPTS,
                0,
            );
            found = (api.avcodec_parameters_from_context)(par, ctx) >= 0;
        }
        (api.av_parser_close)(parser_ctx);
        (api.avcodec_free_context)(&mut ctx);
        found
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn threads(codec: &str, width: u32, height: u32, fps: f64, cores: usize) -> usize {
        count(codec, Size { width, height, fps }, cores)
    }

    #[test]
    fn threads_follow_the_pixel_rate() {
        assert_eq!(threads("h264", 720, 1280, 30.0, 16), 1);
        assert_eq!(threads("h264", 1080, 1920, 30.0, 16), 2);
        assert_eq!(threads("hevc", 1920, 1080, 60.0, 16), 3);
        assert_eq!(threads("vp9", 1920, 1080, 60.0, 16), 4);
        assert_eq!(threads("h264", 3840, 2160, 30.0, 16), 5);
        assert_eq!(threads("h264", 3840, 2160, 60.0, 16), 8);
        // AV1 (dav1d): one thread up to 1080x1920 at 30 fps.
        assert_eq!(threads("av1", 1080, 1920, 30.0, 16), 1);
        assert_eq!(threads("av1", 1920, 1080, 60.0, 16), 2);
        assert_eq!(threads("h264", 320, 240, 30.0, 16), 1);
    }

    #[test]
    fn unknowns_and_few_cores() {
        // Unknown frame rate: 30 fps; unknown size: 1080x1920.
        assert_eq!(threads("h264", 1920, 1080, 0.0, 16), 2);
        assert_eq!(threads("h264", 1920, 1080, f64::NAN, 16), 2);
        assert_eq!(threads("h264", 0, 0, 0.0, 16), 2);
        // Never more threads than cores; 1000 fps counts as 240.
        assert_eq!(threads("h264", 3840, 2160, 60.0, 4), 4);
        assert_eq!(threads("h264", 1920, 1080, 60.0, 1), 1);
        assert_eq!(threads("h264", 1280, 720, 1000.0, 16), 5);
    }
}
