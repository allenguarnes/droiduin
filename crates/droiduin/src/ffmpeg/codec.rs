//! Decoders over libavcodec, shaped for `MediaCodec`: the Android MIME types we map to FFmpeg
//! codecs, and a [`Decoder`] that takes input buffers and writes each decoded frame into a
//! caller buffer as interleaved PCM (16-bit or float) or I420.
//!
//! The codec opens at the first data buffer, so csd that arrives as `BUFFER_FLAG_CODEC_CONFIG`
//! input still becomes extradata. One `AVPacket` and one `AVFrame` are reused for the whole
//! life of the decoder.

use std::ffi::{CStr, c_int};

use super::{
    api::{self, Api, ChannelLayout, Ptr},
    csd,
    layout::{self, frame, packet},
};

/// An Android decoder type and the FFmpeg codec behind it.
pub(crate) struct Codec {
    pub(crate) mime: &'static str,
    /// FFmpeg's codec name (`AVCodecDescriptor.name`).
    pub(crate) ffmpeg: &'static CStr,
    /// Our codec name is `c2.droiduin.<short>.decoder`.
    pub(crate) short: &'static str,
}

impl Codec {
    pub(crate) fn is_video(&self) -> bool {
        self.mime.starts_with("video/")
    }

    fn ffmpeg_name(&self) -> &'static str {
        self.ffmpeg.to_str().unwrap_or("")
    }
}

const fn c(mime: &'static str, ffmpeg: &'static CStr, short: &'static str) -> Codec {
    Codec {
        mime,
        ffmpeg,
        short,
    }
}

/// Every type we can decode, when the installed FFmpeg has a decoder for it.
pub(crate) const CODECS: &[Codec] = &[
    c("audio/mp4a-latm", c"aac", "aac"),
    c("audio/opus", c"opus", "opus"),
    c("audio/vorbis", c"vorbis", "vorbis"),
    c("audio/flac", c"flac", "flac"),
    c("audio/mpeg", c"mp3", "mp3"),
    c("audio/3gpp", c"amr_nb", "amrnb"),
    c("audio/amr-wb", c"amr_wb", "amrwb"),
    c("audio/raw", c"pcm_s16le", "raw"),
    c("audio/g711-alaw", c"pcm_alaw", "g711.alaw"),
    c("audio/g711-mlaw", c"pcm_mulaw", "g711.mlaw"),
    c("audio/ac3", c"ac3", "ac3"),
    c("audio/eac3", c"eac3", "eac3"),
    c("video/avc", c"h264", "avc"),
    c("video/hevc", c"hevc", "hevc"),
    c("video/x-vnd.on2.vp8", c"vp8", "vp8"),
    c("video/x-vnd.on2.vp9", c"vp9", "vp9"),
    c("video/av01", c"av1", "av1"),
    c("video/mp4v-es", c"mpeg4", "mpeg4"),
    c("video/3gpp", c"h263", "h263"),
    c("video/mpeg2", c"mpeg2video", "mpeg2"),
];

/// Whether this FFmpeg can decode FFmpeg codec `ffmpeg` (`"mjpeg"`, ...).
pub(crate) fn decodes(ffmpeg: &CStr) -> bool {
    api::api().is_some_and(|api| find(api, ffmpeg).is_some())
}

/// `AVCodec *` decoding FFmpeg codec `ffmpeg`, if this FFmpeg has one.
fn find(api: &Api, ffmpeg: &CStr) -> Option<(c_int, Ptr)> {
    let id = api.codec_id(ffmpeg)?;
    // SAFETY: a plain lookup.
    let dec = unsafe { (api.avcodec_find_decoder)(id) };
    (!dec.is_null()).then_some((id, dec))
}

/// The codecs the loaded FFmpeg can decode (none without FFmpeg).
pub(crate) fn available() -> impl Iterator<Item = &'static Codec> {
    let api = api::api();
    CODECS
        .iter()
        .filter(move |c| api.is_some_and(|api| find(api, c.ffmpeg).is_some()))
}

/// Our MIME type for FFmpeg codec `name` (a stream's codec), if we decode it.
pub(crate) fn mime_of(name: &str) -> Option<&'static str> {
    let name = match name {
        "mp3float" | "mp3" => "mp3",
        n => n,
    };
    CODECS
        .iter()
        .find(|c| c.ffmpeg_name() == name)
        .map(|c| c.mime)
}

/// Stream parameters a decoder needs when the bitstream doesn't carry them (raw PCM, AMR).
#[derive(Clone, Copy, Default)]
pub(crate) struct Params {
    pub(crate) rate: i32,
    pub(crate) channels: i32,
    /// Output float PCM instead of 16-bit.
    pub(crate) float: bool,
}

/// The output format of decoded frames.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Format {
    None,
    Audio {
        rate: i32,
        channels: i32,
    },
    /// I420, `width`x`height`, stride = width.
    Video {
        width: i32,
        height: i32,
    },
}

/// What [`Decoder::receive`] found.
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Received {
    /// A frame is held for [`Decoder::copy`]: its presentation time and output size.
    Frame { pts_us: i64, size: usize },
    /// The output format changed; the same frame comes next as `Frame`.
    Format(Format),
    /// Needs more input.
    Again,
    /// Drained after end of stream.
    End,
}

/// `BUFFER_FLAG_CODEC_CONFIG` / `BUFFER_FLAG_END_OF_STREAM`.
pub(crate) const FLAG_CONFIG: i32 = 2;
pub(crate) const FLAG_EOS: i32 = 4;

pub(crate) struct Decoder {
    api: &'static Api,
    /// FFmpeg's codec name.
    name: &'static str,
    video: bool,
    id: c_int,
    av_codec: Ptr,
    /// A demuxed stream's `AVCodecParameters` (ours), else null: built from `csd`/`params`.
    stream: Ptr,
    /// `AVCodecContext *`, null until the first data buffer.
    ctx: Ptr,
    params: Params,
    /// Codec config buffers seen before opening.
    csd: Vec<Vec<u8>>,
    pkt: Ptr,
    frame: Ptr,
    held: bool,
    /// An end-of-stream flush packet is still to be sent.
    eos_pending: bool,
    format: Format,
    /// Decodes on the calling thread: each frame comes out of the packet that carried it.
    live: bool,
}

// SAFETY: the FFmpeg objects are owned and used by one thread at a time (Java serializes).
unsafe impl Send for Decoder {}

impl Decoder {
    /// A decoder for `codec`, with `csd` from the MediaFormat.
    pub(crate) fn new(
        codec: &'static Codec,
        params: Params,
        csd: Vec<Vec<u8>>,
    ) -> Result<Self, String> {
        let api = api::api().ok_or("FFmpeg is not available")?;
        let (id, av_codec) = find(api, codec.ffmpeg)
            .ok_or_else(|| format!("no FFmpeg decoder for {}", codec.mime))?;
        Self::with(
            api,
            codec.ffmpeg_name(),
            codec.is_video(),
            id,
            av_codec,
            params,
            csd,
        )
    }

    /// A decoder for a demuxed stream, from its `AVCodecParameters` (copied).
    pub(crate) fn for_stream(api: &'static Api, par: Ptr, params: Params) -> Result<Self, String> {
        // SAFETY: a live stream's parameters.
        let (kind, id): (c_int, c_int) = unsafe {
            (
                layout::get(par, layout::par::CODEC_TYPE),
                layout::get(par, layout::par::CODEC_ID),
            )
        };
        let name = api
            .codec_name(id)
            .and_then(|n| n.to_str().ok())
            .unwrap_or("?");
        // SAFETY: a plain lookup.
        let av_codec = unsafe { (api.avcodec_find_decoder)(id) };
        if av_codec.is_null() {
            return Err(format!("no FFmpeg decoder for {name}"));
        }
        let mut d = Self::with(api, name, kind == 0, id, av_codec, params, Vec::new())?;
        // SAFETY: fresh parameters filled from the stream's.
        unsafe {
            d.stream = (api.avcodec_parameters_alloc)();
            if d.stream.is_null() || (api.avcodec_parameters_copy)(d.stream, par) < 0 {
                return Err("out of memory".into());
            }
        }
        Ok(d)
    }

    /// A video decoder for FFmpeg codec `ffmpeg` without frame threads, so it adds no frames
    /// of delay (camera MJPEG); see [`decodes`].
    pub(crate) fn live(ffmpeg: &'static CStr) -> Result<Self, String> {
        let api = api::api().ok_or("FFmpeg is not available")?;
        let name = ffmpeg.to_str().unwrap_or("?");
        let (id, av_codec) = find(api, ffmpeg).ok_or_else(|| format!("no FFmpeg {name}"))?;
        let mut d = Self::with(api, name, true, id, av_codec, Params::default(), Vec::new())?;
        d.live = true;
        Ok(d)
    }

    /// The output format of the frames seen so far.
    pub(crate) fn format(&self) -> Format {
        self.format
    }

    fn with(
        api: &'static Api,
        name: &'static str,
        video: bool,
        id: c_int,
        av_codec: Ptr,
        params: Params,
        csd: Vec<Vec<u8>>,
    ) -> Result<Self, String> {
        // SAFETY: allocations; checked below.
        let (pkt, frame) = unsafe { ((api.av_packet_alloc)(), (api.av_frame_alloc)()) };
        let decoder = Self {
            api,
            name,
            video,
            id,
            av_codec,
            stream: std::ptr::null_mut(),
            ctx: std::ptr::null_mut(),
            params,
            csd,
            pkt,
            frame,
            held: false,
            eos_pending: false,
            format: Format::None,
            live: false,
        };
        if pkt.is_null() || frame.is_null() {
            return Err("out of memory".into());
        }
        Ok(decoder)
    }

    fn open(&mut self) -> Result<(), String> {
        let api = self.api;
        let video = self.video;
        // SAFETY: fresh FFmpeg objects; extradata is av_malloc'd with zeroed padding and owned
        // by the parameters, then copied by avcodec_parameters_to_context.
        unsafe {
            let ctx = (api.avcodec_alloc_context3)(self.av_codec);
            if ctx.is_null() {
                return Err("out of memory".into());
            }
            self.ctx = ctx;
            if !self.stream.is_null() {
                self.check((api.avcodec_parameters_to_context)(ctx, self.stream))?;
            } else {
                self.check(self.build_parameters(ctx))?;
            }
            if video {
                // Frame and slice threads, as many as cores; one thread when live.
                (api.av_opt_set_int)(ctx, c"threads".as_ptr(), i64::from(self.live), 0);
            }
            (api.av_opt_set)(ctx, c"pkt_timebase".as_ptr(), c"1/1000000".as_ptr(), 0);
            let ret = (api.avcodec_open2)(ctx, self.av_codec, std::ptr::null_mut());
            self.check(ret)
        }
    }

    /// Sets up `ctx` from the csd buffers and [`Params`].
    ///
    /// # Safety
    /// `ctx` is a fresh context of our codec.
    unsafe fn build_parameters(&self, ctx: Ptr) -> c_int {
        let api = self.api;
        let csd: Vec<&[u8]> = self.csd.iter().map(Vec::as_slice).collect();
        let extra = csd::to_extradata(self.name, &csd);
        // SAFETY: per the contract; see `open`.
        unsafe {
            let mut par = (api.avcodec_parameters_alloc)();
            if par.is_null() {
                return -libc::ENOMEM;
            }
            layout::set::<c_int>(par, layout::par::CODEC_TYPE, if self.video { 0 } else { 1 });
            layout::set::<c_int>(par, layout::par::CODEC_ID, self.id);
            if !extra.is_empty() {
                let buf = (api.av_malloc)(extra.len() + api::PADDING).cast::<u8>();
                if !buf.is_null() {
                    buf.copy_from_nonoverlapping(extra.as_ptr(), extra.len());
                    buf.add(extra.len()).write_bytes(0, api::PADDING);
                    layout::set(par, layout::par::EXTRADATA, buf);
                    layout::set(par, layout::par::EXTRADATA_SIZE, extra.len() as c_int);
                }
            }
            let ret = (api.avcodec_parameters_to_context)(ctx, par);
            (api.avcodec_parameters_free)(&mut par);
            let p = self.params;
            if !self.video && p.rate > 0 {
                (api.av_opt_set_int)(ctx, c"ar".as_ptr(), i64::from(p.rate), 0);
            }
            if !self.video && p.channels > 0 {
                let mut l = ChannelLayout::empty();
                (api.av_channel_layout_default)(&mut l, p.channels);
                (api.av_opt_set_chlayout)(ctx, c"ch_layout".as_ptr(), &l, 0);
                (api.av_channel_layout_uninit)(&mut l);
            }
            ret
        }
    }

    fn check(&self, ret: c_int) -> Result<(), String> {
        if ret < 0 {
            Err(format!("{}: {}", self.name, self.api.error(ret)))
        } else {
            Ok(())
        }
    }

    /// Takes one input buffer. `Ok(false)`: the decoder is full; receive output, then queue it
    /// again.
    pub(crate) fn queue(&mut self, data: &[u8], pts_us: i64, flags: i32) -> Result<bool, String> {
        if flags & FLAG_CONFIG != 0 {
            if self.ctx.is_null() {
                self.csd.push(data.to_vec());
                return Ok(true);
            }
            if !self.video {
                // Audio setup can't change in-band; Android ignores a repeated config too.
                return Ok(true);
            }
        }
        if self.ctx.is_null() {
            if data.is_empty() && flags & FLAG_EOS != 0 {
                // Ended before any data: nothing to decode.
                self.eos_pending = true;
                return Ok(true);
            }
            self.open()?;
        }
        if !data.is_empty() {
            let api = self.api;
            // SAFETY: the packet is ours; FFmpeg copies non-refcounted data before returning.
            let ret = unsafe {
                (api.av_packet_unref)(self.pkt);
                layout::set(self.pkt, packet::DATA, data.as_ptr().cast_mut());
                layout::set(self.pkt, packet::SIZE, data.len() as c_int);
                layout::set(self.pkt, packet::PTS, pts_us);
                layout::set(self.pkt, packet::DTS, api::NOPTS);
                let ret = (api.avcodec_send_packet)(self.ctx, self.pkt);
                layout::set(self.pkt, packet::DATA, std::ptr::null_mut::<u8>());
                layout::set(self.pkt, packet::SIZE, 0 as c_int);
                ret
            };
            if ret == api::EAGAIN {
                return Ok(false);
            }
            // A damaged packet is dropped, as Android's software decoders do.
            if ret < 0 && ret != api::EOF && ret != api::INVALIDDATA {
                self.check(ret)?;
            }
        }
        if flags & FLAG_EOS != 0 {
            self.eos_pending = true;
            self.send_eos();
        }
        Ok(true)
    }

    fn send_eos(&mut self) {
        if self.eos_pending && !self.ctx.is_null() {
            // SAFETY: a null packet starts draining.
            let ret = unsafe { (self.api.avcodec_send_packet)(self.ctx, std::ptr::null_mut()) };
            if ret != api::EAGAIN {
                self.eos_pending = false;
            }
        }
    }

    /// The next output event.
    pub(crate) fn receive(&mut self) -> Result<Received, String> {
        if self.held {
            return Ok(Received::Frame {
                pts_us: self.pts(),
                size: self.frame_size(),
            });
        }
        if self.ctx.is_null() {
            return Ok(if self.eos_pending {
                Received::End
            } else {
                Received::Again
            });
        }
        let api = self.api;
        let mut ret;
        loop {
            // SAFETY: an open context and our frame.
            ret = unsafe { (api.avcodec_receive_frame)(self.ctx, self.frame) };
            if ret == api::EAGAIN && self.eos_pending {
                self.send_eos();
                if !self.eos_pending {
                    continue;
                }
            }
            break;
        }
        match ret {
            api::EAGAIN => return Ok(Received::Again),
            api::EOF => return Ok(Received::End),
            r if r < 0 => {
                self.check(r)?;
            }
            _ => {}
        }
        self.held = true;
        let format = self.frame_format();
        if format != self.format {
            self.format = format;
            return Ok(Received::Format(format));
        }
        Ok(Received::Frame {
            pts_us: self.pts(),
            size: self.frame_size(),
        })
    }

    fn pts(&self) -> i64 {
        // SAFETY: a live frame.
        let pts: i64 = unsafe { layout::get(self.frame, frame::PTS) };
        if pts == api::NOPTS { 0 } else { pts }
    }

    fn frame_format(&self) -> Format {
        let api = self.api;
        // SAFETY: a live frame and open context; option names exist on AVCodecContext.
        unsafe {
            if self.video {
                return Format::Video {
                    width: layout::get(self.frame, frame::WIDTH),
                    height: layout::get(self.frame, frame::HEIGHT),
                };
            }
            let mut rate = 0i64;
            (api.av_opt_get_int)(self.ctx, c"ar".as_ptr(), 0, &mut rate);
            let mut l = ChannelLayout::empty();
            (api.av_opt_get_chlayout)(self.ctx, c"ch_layout".as_ptr(), 0, &mut l);
            let channels = l.nb_channels;
            (api.av_channel_layout_uninit)(&mut l);
            Format::Audio {
                rate: rate as i32,
                channels,
            }
        }
    }

    /// Bytes [`copy`](Self::copy) writes for the held frame.
    fn frame_size(&self) -> usize {
        match self.format {
            Format::Audio { channels, .. } => {
                // SAFETY: a live frame.
                let n: c_int = unsafe { layout::get(self.frame, frame::NB_SAMPLES) };
                n.max(0) as usize * channels.max(0) as usize * if self.params.float { 4 } else { 2 }
            }
            Format::Video { width, height } => i420_size(width as usize, height as usize),
            Format::None => 0,
        }
    }

    /// Writes the held frame into `dst` (at least its size) and releases it; returns the bytes
    /// written, or an error for a sample/pixel format we don't convert.
    pub(crate) fn copy(&mut self, dst: &mut [u8]) -> Result<usize, String> {
        if !self.held {
            return Ok(0);
        }
        let size = self.frame_size();
        let result = if dst.len() < size {
            Err(format!("output buffer too small ({} < {size})", dst.len()))
        } else {
            match self.format {
                Format::Audio { channels, .. } => {
                    self.copy_pcm(&mut dst[..size], channels as usize)
                }
                Format::Video { width, height } => {
                    self.copy_i420(&mut dst[..size], width as usize, height as usize)
                }
                Format::None => Ok(()),
            }
        };
        self.release();
        result.map(|()| size)
    }

    /// Drops the held frame.
    pub(crate) fn release(&mut self) {
        if self.held {
            // SAFETY: our frame.
            unsafe { (self.api.av_frame_unref)(self.frame) };
            self.held = false;
        }
    }

    fn copy_pcm(&self, dst: &mut [u8], channels: usize) -> Result<(), String> {
        let ids = &self.api.ids;
        // SAFETY: a live audio frame: `extended_data` holds one plane per channel (planar) or
        // one interleaved plane of the frame's format; `dst` is `frame_size` bytes, which is
        // `nb_samples` x channels samples.
        unsafe {
            let fmt: c_int = layout::get(self.frame, frame::FORMAT);
            let planes: *const *const u8 = layout::get(self.frame, frame::EXTENDED_DATA);
            let kind = ids
                .sample
                .iter()
                .position(|&f| f == fmt)
                .ok_or_else(|| format!("unsupported sample format {fmt}"))?;
            let pcm = Pcm {
                planes,
                planar: kind >= 5 && kind != 10,
                channels,
            };
            match kind {
                0 | 5 => pcm.write(dst, self.params.float, |p, i| {
                    (f32::from(*p.add(i)) - 128.0) / 128.0
                }),
                1 | 6 => {
                    let p = |p: *const u8, i| f32::from(*p.cast::<i16>().add(i)) / 32768.0;
                    pcm.write(dst, self.params.float, p)
                }
                2 | 7 => pcm.write(dst, self.params.float, |p, i| {
                    *p.cast::<i32>().add(i) as f32 / 2_147_483_648.0
                }),
                3 | 8 => pcm.write(dst, self.params.float, |p, i| *p.cast::<f32>().add(i)),
                4 | 9 => pcm.write(dst, self.params.float, |p, i| {
                    *p.cast::<f64>().add(i) as f32
                }),
                _ => pcm.write(dst, self.params.float, |p, i| {
                    *p.cast::<i64>().add(i) as f32 / 9.223_372e18
                }),
            }
        }
        Ok(())
    }

    fn copy_i420(&self, dst: &mut [u8], w: usize, h: usize) -> Result<(), String> {
        let ids = &self.api.ids;
        let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
        let (y, uv) = dst.split_at_mut(w * h);
        let (u, v) = uv.split_at_mut(cw * ch);
        // SAFETY: a live video frame of `w`x`h` in its pixel format: planes per `data`, rows of
        // `linesize` bytes.
        unsafe {
            let fmt: c_int = layout::get(self.frame, frame::FORMAT);
            let data: [*const u8; 3] = layout::get(self.frame, frame::DATA);
            let line: [c_int; 3] = layout::get(self.frame, frame::LINESIZE);
            let row = |p: usize, r: usize, len: usize| {
                std::slice::from_raw_parts(data[p].offset(r as isize * line[p] as isize), len)
            };
            if fmt == ids.yuv420p || fmt == ids.yuvj420p {
                for r in 0..h {
                    y[r * w..][..w].copy_from_slice(row(0, r, w));
                }
                for r in 0..ch {
                    u[r * cw..][..cw].copy_from_slice(row(1, r, cw));
                    v[r * cw..][..cw].copy_from_slice(row(2, r, cw));
                }
            } else if fmt == ids.yuv422p || fmt == ids.yuvj422p {
                // Chroma of the even rows (camera MJPEG is 4:2:2).
                for r in 0..h {
                    y[r * w..][..w].copy_from_slice(row(0, r, w));
                }
                for r in 0..ch {
                    u[r * cw..][..cw].copy_from_slice(row(1, r * 2, cw));
                    v[r * cw..][..cw].copy_from_slice(row(2, r * 2, cw));
                }
            } else if fmt == ids.nv12 || fmt == ids.nv21 {
                for r in 0..h {
                    y[r * w..][..w].copy_from_slice(row(0, r, w));
                }
                let (a, b) = if fmt == ids.nv12 { (0, 1) } else { (1, 0) };
                for r in 0..ch {
                    let src = row(1, r, cw * 2);
                    for (i, pair) in src.as_chunks::<2>().0.iter().enumerate() {
                        u[r * cw + i] = pair[a];
                        v[r * cw + i] = pair[b];
                    }
                }
            } else if fmt == ids.yuv420p10le {
                // 10-bit to 8-bit: Android would give P010; ours is always 8-bit I420.
                let down = |dst: &mut [u8], src: &[u8]| {
                    for (d, s) in dst.iter_mut().zip(src.as_chunks::<2>().0) {
                        *d = (u16::from_le_bytes([s[0], s[1]]) >> 2) as u8;
                    }
                };
                for r in 0..h {
                    down(&mut y[r * w..][..w], row(0, r, w * 2));
                }
                for r in 0..ch {
                    down(&mut u[r * cw..][..cw], row(1, r, cw * 2));
                    down(&mut v[r * cw..][..cw], row(2, r, cw * 2));
                }
            } else {
                return Err(format!("unsupported pixel format {fmt}"));
            }
        }
        Ok(())
    }

    /// Drops queued input and output (MediaCodec.flush); the codec stays configured.
    pub(crate) fn flush(&mut self) {
        self.release();
        self.eos_pending = false;
        if !self.ctx.is_null() {
            // SAFETY: an open context.
            unsafe { (self.api.avcodec_flush_buffers)(self.ctx) };
        }
    }
}

impl Drop for Decoder {
    fn drop(&mut self) {
        let api = self.api;
        // SAFETY: our objects, freed once (the free functions accept null).
        unsafe {
            (api.avcodec_free_context)(&mut self.ctx);
            (api.avcodec_parameters_free)(&mut self.stream);
            (api.av_frame_free)(&mut self.frame);
            (api.av_packet_free)(&mut self.pkt);
        }
    }
}

/// A decoded audio frame's samples.
struct Pcm {
    planes: *const *const u8,
    planar: bool,
    channels: usize,
}

impl Pcm {
    /// Interleaves into `dst` as f32 or i16 (little-endian), reading sample `i` of plane `p`
    /// with `read`.
    ///
    /// # Safety
    /// `planes` hold `samples` x `channels` samples readable by `read`.
    unsafe fn write(&self, dst: &mut [u8], float: bool, read: impl Fn(*const u8, usize) -> f32) {
        let width = if float { 4 } else { 2 };
        for (i, out) in dst.chunks_exact_mut(width).enumerate() {
            let (s, c) = (i / self.channels, i % self.channels);
            // SAFETY: per the contract.
            let v = unsafe {
                if self.planar {
                    read(*self.planes.add(c), s)
                } else {
                    read(*self.planes, i)
                }
            };
            if float {
                out.copy_from_slice(&v.to_le_bytes());
            } else {
                let q = (v * 32768.0).round().clamp(-32768.0, 32767.0) as i16;
                out.copy_from_slice(&q.to_le_bytes());
            }
        }
    }
}

/// Bytes of an I420 frame.
pub(crate) fn i420_size(w: usize, h: usize) -> usize {
    w * h + 2 * (w.div_ceil(2) * h.div_ceil(2))
}

/// I420 (BT.601, limited range) to `0xAARRGGBB` pixels, for drawing frames to a Surface.
pub(crate) fn i420_to_argb(src: &[u8], w: usize, h: usize, dst: &mut [i32]) {
    let cw = w.div_ceil(2);
    let (y, uv) = src.split_at(w * h);
    let (u, v) = uv.split_at(cw * h.div_ceil(2));
    for r in 0..h {
        for col in 0..w {
            let c = (r / 2) * cw + col / 2;
            let yy = (i32::from(y[r * w + col]) - 16) * 298;
            let (uu, vv) = (i32::from(u[c]) - 128, i32::from(v[c]) - 128);
            let px = |x: i32| ((x + 128) >> 8).clamp(0, 255);
            let (rr, gg, bb) = (
                px(yy + 409 * vv),
                px(yy - 100 * uu - 208 * vv),
                px(yy + 516 * uu),
            );
            dst[r * w + col] = (0xff << 24) | (rr << 16) | (gg << 8) | bb;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mime_types_map_both_ways() {
        let short: Vec<_> = CODECS.iter().map(|c| c.short).collect();
        let mut unique = short.clone();
        unique.sort();
        unique.dedup();
        assert_eq!(short.len(), unique.len());
        for c in CODECS {
            assert_eq!(mime_of(c.ffmpeg_name()), Some(c.mime), "{}", c.mime);
        }
        assert_eq!(mime_of("mp3float"), Some("audio/mpeg"));
        assert_eq!(mime_of("h264"), Some("video/avc"));
        assert_eq!(mime_of("theora"), None);
        assert!(
            CODECS
                .iter()
                .find(|c| c.mime == "video/hevc")
                .unwrap()
                .is_video()
        );
    }

    #[test]
    fn i420_sizes_and_colors() {
        assert_eq!(i420_size(1280, 720), 1280 * 720 * 3 / 2);
        assert_eq!(i420_size(3, 3), 9 + 2 * 4);
        // 2x2 white then black luma; neutral chroma.
        let mut out = [0; 4];
        i420_to_argb(&[235, 235, 16, 16, 128, 128], 2, 2, &mut out);
        assert_eq!(out, [-1, -1, 0xff00_0000u32 as i32, 0xff00_0000u32 as i32]);
    }

    #[test]
    fn pcm_interleaves_planar_and_converts() {
        let left = [0.5f32, -1.0];
        let right = [0.25f32, 1.0];
        let planes = [left.as_ptr().cast::<u8>(), right.as_ptr().cast::<u8>()];
        let pcm = Pcm {
            planes: planes.as_ptr(),
            planar: true,
            channels: 2,
        };
        let read = |p: *const u8, i| unsafe { *p.cast::<f32>().add(i) };
        let mut s16 = [0u8; 8];
        unsafe { pcm.write(&mut s16, false, read) };
        let got: Vec<i16> = s16
            .chunks(2)
            .map(|b| i16::from_le_bytes([b[0], b[1]]))
            .collect();
        assert_eq!(got, [16384, 8192, -32768, 32767]);
        let mut f = [0u8; 16];
        unsafe { pcm.write(&mut f, true, read) };
        assert_eq!(f32::from_le_bytes(f[4..8].try_into().unwrap()), 0.25);
    }
}
