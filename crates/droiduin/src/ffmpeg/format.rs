//! Demuxing over libavformat for MediaExtractor, MediaPlayer and MediaMetadataRetriever.
//!
//! FFmpeg reads through our own AVIO callbacks over a [`Media`] (a file window, or a Java
//! `InputStream` for HTTP and content URIs), so FFmpeg never opens files or the network itself.
//! Non-seekable sources get a non-seekable AVIO context. With `android_framing`, samples come
//! out as Android's MediaExtractor gives them: H.264/HEVC in Annex-B and AAC without ADTS
//! headers, with matching csd in [`Track::csd`].

use std::{
    ffi::{CStr, c_int},
    io::{Read, SeekFrom},
};

use super::{
    api::{self, Api, Ptr},
    codec, csd,
    layout::{self, packet, stream},
    track_meta,
};
use crate::audio::decode::Media;

const AVIO_BUFFER: usize = 64 * 1024;
const AVSEEK_SIZE: c_int = 0x10000;
const AVSEEK_FORCE: c_int = 0x20000;

/// An audio or video stream of the container.
pub(crate) struct Track {
    /// The `AVStream` index.
    pub(crate) stream: usize,
    pub(crate) video: bool,
    /// Our MIME type, or `{audio,video}/x-ffmpeg-<codec>` for one we have no decoder type for.
    pub(crate) mime: String,
    pub(crate) csd: Vec<Vec<u8>>,
    pub(crate) duration_us: Option<i64>,
    pub(crate) rate: i32,
    pub(crate) channels: i32,
    pub(crate) width: i32,
    pub(crate) height: i32,
    pub(crate) bitrate: i64,
    /// Frames per second x 1000, 0 when unknown.
    pub(crate) fps_milli: i64,
    /// `profile` and `level` as Android constants, 0 when unknown.
    pub(crate) profile: i32,
    pub(crate) level: i32,
    /// `color-standard`, `color-range` and `color-transfer`, 0 when unknown.
    pub(crate) color: [i32; 3],
    pub(crate) language: Option<String>,
    time_base: (i32, i32),
    /// Length-prefixed NAL units to rewrite as Annex-B.
    nal_length: Option<usize>,
    /// ADTS headers to strip.
    adts: bool,
    par: Ptr,
}

/// The current sample.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Sample {
    /// Index into [`Demuxer::tracks`].
    pub(crate) track: usize,
    pub(crate) time_us: i64,
    pub(crate) key: bool,
}

pub(crate) struct Demuxer {
    api: &'static Api,
    ctx: Ptr,
    avio: Ptr,
    /// The AVIO opaque pointer (owned here, used only through it); boxed so its address is
    /// stable.
    _source: Box<Box<dyn Media>>,
    pkt: Ptr,
    pub(crate) tracks: Vec<Track>,
    android_framing: bool,
    selected: Vec<bool>,
    /// The packet in `pkt` is the current sample.
    current: Option<Sample>,
    /// Converted sample bytes (Annex-B); reused.
    scratch: Vec<u8>,
    /// `scratch` holds the current sample.
    converted: bool,
}

// SAFETY: FFmpeg objects owned by this value and used by one thread at a time.
unsafe impl Send for Demuxer {}

unsafe extern "C" fn read(opaque: Ptr, buf: *mut u8, size: c_int) -> c_int {
    // SAFETY: `opaque` is the demuxer's `source`; `buf` holds `size` bytes.
    let (src, out) = unsafe {
        (
            &mut *opaque.cast::<Box<dyn Media>>(),
            std::slice::from_raw_parts_mut(buf, size.max(0) as usize),
        )
    };
    match src.read(out) {
        Ok(0) => api::EOF,
        Ok(n) => n as c_int,
        Err(_) => -libc::EIO,
    }
}

unsafe extern "C" fn seek(opaque: Ptr, offset: i64, whence: c_int) -> i64 {
    // SAFETY: `opaque` is the demuxer's `source`.
    let src = unsafe { &mut *opaque.cast::<Box<dyn Media>>() };
    let whence = whence & !AVSEEK_FORCE;
    let to = match whence {
        AVSEEK_SIZE => {
            let size = (|| {
                let at = src.stream_position()?;
                let end = src.seek(SeekFrom::End(0))?;
                src.seek(SeekFrom::Start(at))?;
                std::io::Result::Ok(end)
            })();
            return size.map_or(-1, |s| s as i64);
        }
        libc::SEEK_SET => SeekFrom::Start(offset.max(0) as u64),
        libc::SEEK_CUR => SeekFrom::Current(offset),
        libc::SEEK_END => SeekFrom::End(offset),
        _ => return -1,
    };
    src.seek(to).map_or(-1, |p| p as i64)
}

impl Demuxer {
    /// Opens `media` and reads its stream headers. `android_framing`: see the module docs.
    pub(crate) fn open(media: Box<dyn Media>, android_framing: bool) -> Result<Self, String> {
        let api = api::api().ok_or("FFmpeg is not available")?;
        let seekable = media.seekable();
        let mut source = Box::new(media);
        let opaque = (&raw mut *source).cast();
        // SAFETY: fresh FFmpeg objects wired to `source`, which outlives them (dropped after
        // `ctx` and `avio` in Drop). On open failure FFmpeg frees `ctx` but not our AVIO.
        let mut d = unsafe {
            let buf = (api.av_malloc)(AVIO_BUFFER).cast::<u8>();
            let avio = (api.avio_alloc_context)(
                buf,
                AVIO_BUFFER as c_int,
                0,
                opaque,
                Some(read),
                None,
                if seekable { Some(seek) } else { None },
            );
            let d = Self {
                api,
                ctx: (api.avformat_alloc_context)(),
                avio,
                _source: source,
                pkt: (api.av_packet_alloc)(),
                tracks: Vec::new(),
                android_framing,
                selected: Vec::new(),
                current: None,
                scratch: Vec::new(),
                converted: false,
            };
            if buf.is_null() || avio.is_null() || d.ctx.is_null() || d.pkt.is_null() {
                return Err("out of memory".into());
            }
            layout::set(d.ctx, layout::format::PB, avio);
            let mut ctx = d.ctx;
            let ret = (api.avformat_open_input)(
                &mut ctx,
                c"".as_ptr(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            );
            if ret < 0 {
                let mut d = d;
                d.ctx = std::ptr::null_mut();
                return Err(format!("unrecognized media ({})", api.error(ret)));
            }
            let mut d = d;
            d.ctx = ctx;
            let ret = (api.avformat_find_stream_info)(ctx, std::ptr::null_mut());
            if ret < 0 {
                return Err(format!("unreadable media ({})", api.error(ret)));
            }
            d
        };
        d.tracks = d.read_tracks();
        d.selected = vec![false; d.tracks.len()];
        d.adts_csd()?;
        Ok(d)
    }

    fn read_tracks(&self) -> Vec<Track> {
        let api = self.api;
        let mut tracks = Vec::new();
        // SAFETY: an open context: `streams` holds `nb_streams` live streams, each with
        // parameters; fields per `layout`.
        unsafe {
            let n: u32 = layout::get(self.ctx, layout::format::NB_STREAMS);
            let streams: *const Ptr = layout::get(self.ctx, layout::format::STREAMS);
            for i in 0..n as usize {
                let st = *streams.add(i);
                let par: Ptr = layout::get(st, stream::CODECPAR);
                let kind: c_int = layout::get(par, layout::par::CODEC_TYPE);
                if kind != 0 && kind != 1 {
                    continue;
                }
                let video = kind == 0;
                let id: c_int = layout::get(par, layout::par::CODEC_ID);
                let name = api
                    .codec_name(id)
                    .and_then(|n| n.to_str().ok())
                    .unwrap_or("none");
                let extra: *const u8 = layout::get(par, layout::par::EXTRADATA);
                let extra_len: c_int = layout::get(par, layout::par::EXTRADATA_SIZE);
                let extra = if extra.is_null() || extra_len <= 0 {
                    &[][..]
                } else {
                    std::slice::from_raw_parts(extra, extra_len as usize)
                };
                let time_base: (i32, i32) = layout::get(st, stream::TIME_BASE);
                let duration: i64 = layout::get(st, stream::DURATION);
                let fps: (i32, i32) = layout::get(st, stream::AVG_FRAME_RATE);
                let mime = codec::mime_of(name).map_or_else(
                    || format!("{}/x-ffmpeg-{name}", if video { "video" } else { "audio" }),
                    str::to_owned,
                );
                let framing = self.android_framing;
                let csd = csd::from_extradata(name, extra);
                let (profile, level) = track_meta::profile_level(
                    name,
                    extra,
                    &csd,
                    layout::get(par, layout::par::profile(api.major)),
                    layout::get(par, layout::par::level(api.major)),
                );
                tracks.push(Track {
                    stream: i,
                    video,
                    mime,
                    csd,
                    // Matroska has only the segment's: Android's extractor gives it per track.
                    duration_us: (duration != api::NOPTS && duration > 0)
                        .then(|| rescale(duration, time_base))
                        .or_else(|| self.duration_us()),
                    rate: layout::get(par, layout::par::sample_rate(api.major)),
                    channels: layout::get(par, layout::par::ch_layout(api.major) + 4),
                    width: layout::get(par, layout::par::width(api.major)),
                    height: layout::get(par, layout::par::height(api.major)),
                    bitrate: layout::get(par, layout::par::bit_rate(api.major)),
                    fps_milli: if fps.1 > 0 {
                        i64::from(fps.0) * 1000 / i64::from(fps.1)
                    } else {
                        0
                    },
                    profile,
                    level,
                    color: if video {
                        track_meta::color(
                            layout::get(par, layout::par::color_primaries(api.major)),
                            layout::get(par, layout::par::color_space(api.major)),
                            layout::get(par, layout::par::color_range(api.major)),
                            layout::get(par, layout::par::color_trc(api.major)),
                        )
                    } else {
                        [0; 3]
                    },
                    language: api.dict_get(layout::get(st, stream::METADATA), c"language"),
                    time_base,
                    nal_length: framing.then(|| csd::nal_length_size(name, extra)).flatten(),
                    adts: framing && name == "aac" && extra.is_empty(),
                    par,
                });
            }
        }
        tracks
    }

    /// Fills csd for ADTS tracks from their first header (the packet stays current).
    fn adts_csd(&mut self) -> Result<(), String> {
        let Some(t) = self.tracks.iter().position(|t| t.adts) else {
            return Ok(());
        };
        self.selected[t] = true;
        self.advance()?;
        self.selected[t] = false;
        if let Some((_, asc)) = csd::adts(self.raw_data()) {
            self.tracks[t].csd = vec![asc.to_vec()];
        } else {
            self.tracks[t].adts = false;
        }
        // Back to the start, or keep the packet, which a non-seekable source can't re-read.
        let first = self.current;
        if !self.seek(0, Seek::Previous) {
            self.current = first;
        }
        Ok(())
    }

    /// Container duration, if known.
    pub(crate) fn duration_us(&self) -> Option<i64> {
        // SAFETY: an open context.
        let d: i64 = unsafe { layout::get(self.ctx, layout::format::duration(self.api.major)) };
        (d != api::NOPTS && d > 0).then_some(d)
    }

    /// A container or first-stream metadata value (`"title"`, `"artist"`, ...).
    pub(crate) fn metadata(&self, key: &CStr) -> Option<String> {
        // SAFETY: an open context; streams per `read_tracks`.
        unsafe {
            self.api
                .dict_get(
                    layout::get(self.ctx, layout::format::metadata(self.api.major)),
                    key,
                )
                .or_else(|| {
                    let n: u32 = layout::get(self.ctx, layout::format::NB_STREAMS);
                    let streams: *const Ptr = layout::get(self.ctx, layout::format::STREAMS);
                    (n > 0)
                        .then(|| {
                            self.api
                                .dict_get(layout::get(*streams, stream::METADATA), key)
                        })
                        .flatten()
                })
        }
    }

    /// The `AVCodecParameters` of track `t` (live while the demuxer is).
    pub(crate) fn parameters(&self, t: usize) -> Ptr {
        self.tracks[t].par
    }

    pub(crate) fn select(&mut self, t: usize, on: bool) {
        if let Some(s) = self.selected.get_mut(t) {
            *s = on;
        }
    }

    /// The current sample of a selected track, reading one if needed; `None` at the end.
    pub(crate) fn sample(&mut self) -> Result<Option<Sample>, String> {
        let stale = self.current.is_some_and(|c| !self.selected[c.track]);
        if (stale || self.current.is_none()) && self.selected.iter().any(|&s| s) {
            self.advance()?;
        }
        Ok(self.current)
    }

    /// Moves to the next sample of a selected track; false at the end.
    pub(crate) fn advance(&mut self) -> Result<bool, String> {
        let api = self.api;
        self.current = None;
        self.converted = false;
        loop {
            // SAFETY: an open context and our packet.
            let ret = unsafe {
                (api.av_packet_unref)(self.pkt);
                (api.av_read_frame)(self.ctx, self.pkt)
            };
            if ret == api::EOF {
                return Ok(false);
            }
            if ret < 0 {
                return Err(api.error(ret));
            }
            // SAFETY: a packet just read.
            let (index, pts, dts, flags) = unsafe {
                (
                    layout::get::<c_int>(self.pkt, packet::STREAM_INDEX) as usize,
                    layout::get::<i64>(self.pkt, packet::PTS),
                    layout::get::<i64>(self.pkt, packet::DTS),
                    layout::get::<c_int>(self.pkt, packet::FLAGS),
                )
            };
            let Some(t) = self.tracks.iter().position(|t| t.stream == index) else {
                continue;
            };
            if !self.selected[t] {
                continue;
            }
            let ts = if pts != api::NOPTS { pts } else { dts };
            self.current = Some(Sample {
                track: t,
                time_us: if ts == api::NOPTS {
                    0
                } else {
                    rescale(ts, self.tracks[t].time_base)
                },
                key: flags & 1 != 0,
            });
            return Ok(true);
        }
    }

    fn raw_data(&self) -> &[u8] {
        // SAFETY: our packet: `size` bytes at `data` (null and 0 when empty).
        unsafe {
            let data: *const u8 = layout::get(self.pkt, packet::DATA);
            let size: c_int = layout::get(self.pkt, packet::SIZE);
            if data.is_null() || size <= 0 {
                &[]
            } else {
                std::slice::from_raw_parts(data, size as usize)
            }
        }
    }

    /// The current sample's bytes in the requested framing.
    pub(crate) fn data(&mut self) -> &[u8] {
        let Some(c) = self.current else { return &[] };
        let (nal_length, adts) = (self.tracks[c.track].nal_length, self.tracks[c.track].adts);
        if let Some(len) = nal_length {
            if !self.converted {
                let mut out = std::mem::take(&mut self.scratch);
                csd::to_annexb(self.raw_data(), len, &mut out);
                self.scratch = out;
                self.converted = true;
            }
            return &self.scratch;
        }
        let raw = self.raw_data();
        if adts && let Some((header, _)) = csd::adts(raw) {
            return &raw[header.min(raw.len())..];
        }
        raw
    }

    /// Seeks every stream near `us`; false when the source can't seek.
    pub(crate) fn seek(&mut self, us: i64, mode: Seek) -> bool {
        let (min, max) = match mode {
            Seek::Previous => (i64::MIN, us),
            Seek::Next => (us, i64::MAX),
            Seek::Closest => (i64::MIN, i64::MAX),
        };
        // SAFETY: an open context; stream -1 takes AV_TIME_BASE (µs) timestamps.
        let ret = unsafe { (self.api.avformat_seek_file)(self.ctx, -1, min, us, max, 0) };
        self.current = None;
        ret >= 0
    }
}

/// MediaExtractor seek modes.
#[derive(Clone, Copy)]
pub(crate) enum Seek {
    Previous,
    Next,
    Closest,
}

/// `ts` in `time_base` units to µs.
fn rescale(ts: i64, (num, den): (i32, i32)) -> i64 {
    if den == 0 {
        return 0;
    }
    (i128::from(ts) * i128::from(num) * 1_000_000 / i128::from(den)) as i64
}

impl Drop for Demuxer {
    fn drop(&mut self) {
        let api = self.api;
        // SAFETY: our objects, each freed once. FFmpeg may have replaced the AVIO buffer, so
        // the current one is freed; the free functions accept null.
        unsafe {
            (api.av_packet_free)(&mut self.pkt);
            (api.avformat_close_input)(&mut self.ctx);
            if !self.avio.is_null() {
                (api.av_free)(layout::get(self.avio, layout::avio::BUFFER));
                (api.avio_context_free)(&mut self.avio);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rescales_to_microseconds() {
        assert_eq!(rescale(90_000, (1, 90_000)), 1_000_000);
        assert_eq!(rescale(44_100, (1, 44_100)), 1_000_000);
        assert_eq!(rescale(5, (0, 0)), 0);
    }
}
