//! Encoders over libavcodec, shaped for `MediaCodec`: an [`Encoder`] takes raw input (4:2:0
//! frames from input buffers, BGRA frames from an input Surface, or interleaved PCM) and gives
//! Android's outputs: first a format change, then a codec-config buffer with the csd (when
//! the codec has any), then packets flagged as key frames, then the end of stream. Software
//! and NVENC encoders take the input frame directly; Vulkan Video, VA-API and QSV get it
//! uploaded into a pooled device surface per frame.
//!
//! The codec opens at creation with a global header, so the csd (SPS/PPS, AudioSpecificConfig,
//! OpusHead) is known before the first frame. One input `AVFrame` (and one upload frame for
//! the frame pools) and one `AVPacket` serve the encoder's whole life. Video timestamps stay in µs
//! (time base 1/1000000) and must increase; audio counts samples from the first input buffer's
//! time, and output times are shifted so the first packet carries that time (Android's
//! encoders don't expose FFmpeg's priming offset). No B-frames: an output buffer has one
//! timestamp, and MediaMuxer needs no reordering.
//!
//! `setup.rs` turns the app's configuration into the opened codec.

mod setup;

use std::ffi::{CString, c_int};

use super::{
    api::{self, Api, Ptr},
    encoders::Backend,
    layout::{self, frame, packet},
    pixels::{self, Plane, Planes},
};

pub(crate) use super::pixels::Layout;
pub(crate) use setup::{AVC_LEVELS, Config};

/// `BUFFER_FLAG_KEY_FRAME` / `BUFFER_FLAG_CODEC_CONFIG` / `BUFFER_FLAG_END_OF_STREAM`.
pub(crate) const FLAG_KEY: i32 = 1;
pub(crate) const FLAG_CONFIG: i32 = 2;
pub(crate) const FLAG_EOS: i32 = 4;

/// `AV_OPT_SEARCH_CHILDREN`: options of the codec's private context too.
const CHILDREN: c_int = 1;
/// `AV_PICTURE_TYPE_I`.
const PICTURE_I: c_int = 1;

/// What [`Encoder::receive`] found.
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Output {
    /// The output format is known (its csd in [`Encoder::csd`]); comes once, first.
    Format,
    /// A buffer is held for [`Encoder::copy`].
    Buffer {
        pts_us: i64,
        size: usize,
        flags: i32,
    },
    /// Needs more input.
    Again,
    /// Drained after end of stream.
    End,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Held {
    None,
    Config,
    Packet,
}

/// Audio input state.
struct Pcm {
    channels: usize,
    float_in: bool,
    /// Samples per encoder frame.
    frame_size: usize,
    /// Index of the encoder's sample format in `api::SAMPLE_NAMES`.
    kind: usize,
    /// Interleaved input not yet encoded, from `start`.
    fifo: Vec<u8>,
    start: usize,
    /// Pts (in samples) of the next frame.
    next: i64,
    /// The first input buffer's time, µs.
    first_us: Option<i64>,
    rate: i32,
}

pub(crate) struct Encoder {
    api: &'static Api,
    backend: &'static Backend,
    /// FFmpeg's codec name (`h264`, `aac`, ...).
    codec: &'static str,
    ctx: Ptr,
    frame: Ptr,
    pkt: Ptr,
    /// Frame-pool families: the frames context (`AVBufferRef *`) and the frame uploaded per
    /// input.
    hw_frames: Ptr,
    hw_frame: Ptr,
    width: usize,
    height: usize,
    layout: Option<Layout>,
    /// The software frame is NV12 (frame-pool upload, NVENC), not yuv420p.
    nv12: bool,
    pcm: Option<Pcm>,
    pub(crate) csd: Vec<Vec<u8>>,
    config: Vec<u8>,
    format_sent: bool,
    config_sent: bool,
    held: Held,
    last_pts: i64,
    force_key: bool,
    /// A Surface frame converted into `frame` but not yet accepted: its pts.
    surface_pending: Option<i64>,
    /// End of input seen / the flush (null frame) sent.
    eos: bool,
    eos_sent: bool,
    /// µs added to output times (audio priming), fixed at the first packet.
    shift: Option<i64>,
}

// SAFETY: the FFmpeg objects are owned and used by one thread at a time (Java serializes).
unsafe impl Send for Encoder {}

impl Encoder {
    fn check(&self, ret: c_int) -> Result<(), String> {
        if ret < 0 {
            Err(format!(
                "{}: {}",
                self.backend.ffmpeg.to_string_lossy(),
                self.api.error(ret)
            ))
        } else {
            Ok(())
        }
    }

    fn opt(&self, name: &str, value: &str) -> c_int {
        let (Ok(n), Ok(v)) = (CString::new(name), CString::new(value)) else {
            return -1;
        };
        // SAFETY: a live context; NUL-terminated strings.
        unsafe { (self.api.av_opt_set)(self.ctx, n.as_ptr(), v.as_ptr(), CHILDREN) }
    }

    /// The planes of the (writable) input frame.
    fn frame_planes(&self) -> Result<Planes, String> {
        // SAFETY: our frame; made writable here, its planes per `layout`.
        unsafe {
            self.check((self.api.av_frame_make_writable)(self.frame))?;
            let data: [*mut u8; 3] = layout::get(self.frame, frame::DATA);
            let line: [c_int; 3] = layout::get(self.frame, frame::LINESIZE);
            let y = Plane {
                ptr: data[0],
                stride: line[0] as usize,
                step: 1,
            };
            Ok(if self.nv12 {
                let uv = |ptr: *mut u8| Plane {
                    ptr,
                    stride: line[1] as usize,
                    step: 2,
                };
                Planes {
                    y,
                    u: uv(data[1]),
                    v: uv(data[1].add(1)),
                }
            } else {
                let plane = |i: usize| Plane {
                    ptr: data[i],
                    stride: line[i] as usize,
                    step: 1,
                };
                Planes {
                    y,
                    u: plane(1),
                    v: plane(2),
                }
            })
        }
    }

    /// Takes one input buffer: a raw frame in the configured layout, or PCM. `Ok(false)`: the
    /// encoder is full; receive output, then queue it again.
    pub(crate) fn queue(&mut self, data: &[u8], pts_us: i64, flags: i32) -> Result<bool, String> {
        if self.eos {
            return Ok(true);
        }
        if let Some(pcm) = &mut self.pcm {
            if !data.is_empty() {
                pcm.push(data, pts_us);
            }
        } else if !data.is_empty() {
            let Some(layout) = self.layout else {
                return Err("input buffers on a Surface encoder".into());
            };
            let need = layout.size(self.width, self.height);
            if data.len() < need {
                return Err(format!("input frame too small ({} < {need})", data.len()));
            }
            self.feed()?;
            if self.surface_pending.is_some() {
                return Ok(false);
            }
            let dst = self.frame_planes()?;
            let src = layout.planes(data.as_ptr().cast_mut(), self.width, self.height);
            // SAFETY: `data` holds a whole frame of this layout (checked); `dst` is our frame;
            // `src` is only read.
            unsafe { pixels::copy_yuv(src, dst, self.width, self.height) };
            if !self.send_video(pts_us)? {
                return Ok(false);
            }
        }
        if flags & FLAG_EOS != 0 {
            self.eos = true;
        }
        self.feed()?;
        Ok(true)
    }

    /// Takes a frame from an input Surface (BGRA rows, top first). A frame the encoder can't
    /// take yet waits for the next output; a newer frame replaces it.
    pub(crate) fn queue_bgra(
        &mut self,
        src: &[u8],
        (w, h): (usize, usize),
        pts_us: i64,
    ) -> Result<(), String> {
        if self.eos || self.pcm.is_some() {
            return Ok(());
        }
        let dst = self.frame_planes()?;
        // SAFETY: `dst` is our writable frame of the encoder's size; `src` holds `h` rows of
        // `w * 4` bytes (checked inside).
        unsafe { pixels::bgra_to_yuv(src, w, h, w * 4, dst, self.width, self.height) };
        self.surface_pending = Some(pts_us);
        self.feed()
    }

    /// `signalEndOfInputStream`, and end of stream on input buffers.
    pub(crate) fn end_input(&mut self) -> Result<(), String> {
        self.eos = true;
        self.feed()
    }

    /// The next key frame comes as soon as possible (`request-sync`).
    pub(crate) fn request_key_frame(&mut self) {
        self.force_key = true;
    }

    /// A new target bitrate (`video-bitrate`), for encoders that take it mid-stream.
    pub(crate) fn set_bitrate(&mut self, bitrate: i64) {
        if bitrate > 0 {
            self.opt("b", &bitrate.to_string());
        }
    }

    /// Sends the converted video frame with `pts_us`; false when the encoder is full.
    fn send_video(&mut self, pts_us: i64) -> Result<bool, String> {
        let api = self.api;
        let pts = if self.last_pts != i64::MIN && pts_us <= self.last_pts {
            self.last_pts + 1
        } else {
            pts_us
        };
        let pict = if self.force_key { PICTURE_I } else { 0 };
        let pict_at = frame::pict_type(api.major);
        // SAFETY: our frames; frame pools take an upload into a pool surface, released after
        // sending (the encoder keeps its own reference while it needs it).
        let ret = unsafe {
            let f = if self.hw_frame.is_null() {
                self.frame
            } else {
                let hw = self.hw_frame;
                self.check((api.av_hwframe_get_buffer)(self.hw_frames, hw, 0))?;
                let ret = (api.av_hwframe_transfer_data)(hw, self.frame, 0);
                if ret < 0 {
                    (api.av_frame_unref)(hw);
                    self.check(ret)?;
                }
                hw
            };
            layout::set::<i64>(f, frame::PTS, pts);
            layout::set::<c_int>(f, pict_at, pict);
            let ret = (api.avcodec_send_frame)(self.ctx, f);
            layout::set::<c_int>(f, pict_at, 0);
            if !self.hw_frame.is_null() {
                (api.av_frame_unref)(self.hw_frame);
            }
            ret
        };
        if ret == api::EAGAIN {
            return Ok(false);
        }
        self.check(ret)?;
        self.last_pts = pts;
        self.force_key = false;
        Ok(true)
    }

    /// Sends what waits: a Surface frame, buffered PCM, and the flush after end of input.
    fn feed(&mut self) -> Result<(), String> {
        if let Some(pts) = self.surface_pending
            && self.send_video(pts)?
        {
            self.surface_pending = None;
        }
        if self.pcm.is_some() {
            self.send_audio()?;
        }
        let drained = self.surface_pending.is_none()
            && self.pcm.as_ref().is_none_or(|p| p.fifo.len() == p.start);
        if self.eos && drained && !self.eos_sent {
            // SAFETY: a null frame starts draining.
            let ret = unsafe { (self.api.avcodec_send_frame)(self.ctx, std::ptr::null_mut()) };
            if ret != api::EAGAIN {
                self.eos_sent = true;
            }
        }
        Ok(())
    }

    /// Sends whole frames of buffered PCM (and the rest after end of input).
    fn send_audio(&mut self) -> Result<(), String> {
        let api = self.api;
        let eos = self.eos;
        let Some(pcm) = &mut self.pcm else {
            return Ok(());
        };
        let bytes = pcm.channels * if pcm.float_in { 4 } else { 2 };
        loop {
            let avail = (pcm.fifo.len() - pcm.start) / bytes;
            let n = if avail >= pcm.frame_size {
                pcm.frame_size
            } else if eos && avail > 0 {
                avail
            } else {
                break;
            };
            // SAFETY: our audio frame, writable, of `frame_size` >= n samples per channel in
            // the encoder's sample format (`kind`); `planes` has one pointer per channel
            // (planar) or one (interleaved).
            let ret = unsafe {
                let ret = (api.av_frame_make_writable)(self.frame);
                if ret < 0 {
                    return Err(api.error(ret));
                }
                let planes: [*mut u8; 8] = layout::get(self.frame, frame::DATA);
                let src = &pcm.fifo[pcm.start..pcm.start + n * bytes];
                write_pcm(&planes, pcm.kind, src, pcm.channels, pcm.float_in);
                layout::set::<c_int>(self.frame, frame::NB_SAMPLES, n as c_int);
                layout::set::<i64>(self.frame, frame::PTS, pcm.next);
                let ret = (api.avcodec_send_frame)(self.ctx, self.frame);
                layout::set::<c_int>(self.frame, frame::NB_SAMPLES, pcm.frame_size as c_int);
                ret
            };
            if ret == api::EAGAIN {
                break;
            }
            if ret < 0 {
                return Err(api.error(ret));
            }
            pcm.start += n * bytes;
            pcm.next += n as i64;
        }
        Ok(())
    }

    /// The next output event.
    pub(crate) fn receive(&mut self) -> Result<Output, String> {
        if !self.format_sent {
            self.format_sent = true;
            return Ok(Output::Format);
        }
        if self.held == Held::None && !self.config_sent {
            self.config_sent = true;
            if !self.config.is_empty() {
                self.held = Held::Config;
            }
        }
        match self.held {
            Held::Config => {
                return Ok(Output::Buffer {
                    pts_us: 0,
                    size: self.config.len(),
                    flags: FLAG_CONFIG,
                });
            }
            Held::Packet => return Ok(self.packet_output()),
            Held::None => {}
        }
        self.feed()?;
        // SAFETY: an open context and our packet.
        let ret = unsafe { (self.api.avcodec_receive_packet)(self.ctx, self.pkt) };
        match ret {
            api::EAGAIN => {
                // Draining may have been refused while the encoder was full.
                if self.eos && !self.eos_sent {
                    self.feed()?;
                }
                Ok(Output::Again)
            }
            api::EOF => Ok(Output::End),
            r if r < 0 => {
                self.check(r)?;
                Ok(Output::Again)
            }
            _ => {
                self.held = Held::Packet;
                Ok(self.packet_output())
            }
        }
    }

    fn packet_output(&mut self) -> Output {
        // SAFETY: a packet just received.
        let (pts, size, key) = unsafe {
            (
                layout::get::<i64>(self.pkt, packet::PTS),
                layout::get::<c_int>(self.pkt, packet::SIZE),
                layout::get::<c_int>(self.pkt, packet::FLAGS) & 1 != 0,
            )
        };
        let pts = if pts == api::NOPTS { 0 } else { pts };
        let us = match &self.pcm {
            Some(p) => {
                let us = (i128::from(pts) * 1_000_000 / i128::from(p.rate.max(1))) as i64;
                let first = p.first_us.unwrap_or(0);
                us + *self.shift.get_or_insert(first - us)
            }
            None => pts,
        };
        Output::Buffer {
            pts_us: us,
            size: size.max(0) as usize,
            flags: if key { FLAG_KEY } else { 0 },
        }
    }

    /// Writes the held buffer into `dst` and releases it; returns its size.
    pub(crate) fn copy(&mut self, dst: &mut [u8]) -> Result<usize, String> {
        let data: &[u8] = match self.held {
            Held::None => return Ok(0),
            Held::Config => &self.config,
            // SAFETY: the held packet: `size` bytes at `data`.
            Held::Packet => unsafe {
                let p: *const u8 = layout::get(self.pkt, packet::DATA);
                let n: c_int = layout::get(self.pkt, packet::SIZE);
                if p.is_null() || n <= 0 {
                    &[]
                } else {
                    std::slice::from_raw_parts(p, n as usize)
                }
            },
        };
        let n = data.len();
        let result = if dst.len() < n {
            Err(format!("output buffer too small ({} < {n})", dst.len()))
        } else {
            dst[..n].copy_from_slice(data);
            Ok(n)
        };
        if self.held == Held::Packet {
            // SAFETY: our packet.
            unsafe { (self.api.av_packet_unref)(self.pkt) };
        }
        self.held = Held::None;
        result
    }

    /// Drops buffered input and held output (MediaCodec.flush).
    pub(crate) fn flush(&mut self) {
        if self.held == Held::Packet {
            // SAFETY: our packet.
            unsafe { (self.api.av_packet_unref)(self.pkt) };
        }
        self.held = Held::None;
        self.surface_pending = None;
        if let Some(p) = &mut self.pcm {
            p.fifo.clear();
            p.start = 0;
            p.first_us = None;
        }
        self.shift = None;
        // SAFETY: an open context; encoders without flush support ignore it.
        unsafe { (self.api.avcodec_flush_buffers)(self.ctx) };
    }
}

impl Pcm {
    /// Buffers interleaved input; the first buffer's time sets the clock.
    fn push(&mut self, data: &[u8], pts_us: i64) {
        if self.first_us.is_none() {
            self.first_us = Some(pts_us);
            self.next = (i128::from(pts_us) * i128::from(self.rate) / 1_000_000) as i64;
        }
        if self.start > 0 && self.start * 2 >= self.fifo.len() {
            self.fifo.drain(..self.start);
            self.start = 0;
        }
        self.fifo.extend_from_slice(data);
    }
}

/// Writes interleaved s16 or f32 `src` (`channels` per sample) into frame planes of sample
/// format `kind` (s16 interleaved or fltp).
///
/// # Safety
/// `planes` are the frame's planes with room for `src`'s samples in that format.
unsafe fn write_pcm(
    planes: &[*mut u8; 8],
    kind: usize,
    src: &[u8],
    channels: usize,
    float_in: bool,
) {
    let width = if float_in { 4 } else { 2 };
    let n = src.len() / width;
    let read = |i: usize| -> f32 {
        let b = &src[i * width..];
        if float_in {
            f32::from_le_bytes([b[0], b[1], b[2], b[3]])
        } else {
            f32::from(i16::from_le_bytes([b[0], b[1]])) / 32768.0
        }
    };
    // SAFETY: per the contract.
    unsafe {
        if kind == 1 {
            let out = planes[0].cast::<i16>();
            for i in 0..n {
                let v = if float_in {
                    (read(i) * 32768.0).round().clamp(-32768.0, 32767.0) as i16
                } else {
                    i16::from_le_bytes([src[i * 2], src[i * 2 + 1]])
                };
                *out.add(i) = v;
            }
        } else {
            for i in 0..n {
                *planes[i % channels].cast::<f32>().add(i / channels) = read(i);
            }
        }
    }
}

impl Drop for Encoder {
    fn drop(&mut self) {
        let api = self.api;
        // SAFETY: our objects, freed once (the free functions accept null).
        unsafe {
            (api.avcodec_free_context)(&mut self.ctx);
            (api.av_frame_free)(&mut self.frame);
            (api.av_frame_free)(&mut self.hw_frame);
            (api.av_packet_free)(&mut self.pkt);
            (api.av_buffer_unref)(&mut self.hw_frames);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pcm_goes_planar_float_or_stays_s16() {
        let src: Vec<u8> = [16384i16, -16384, 32767, 0]
            .iter()
            .flat_map(|s| s.to_le_bytes())
            .collect();
        let mut left = [0f32; 2];
        let mut right = [0f32; 2];
        let mut planes = [std::ptr::null_mut(); 8];
        planes[0] = left.as_mut_ptr().cast();
        planes[1] = right.as_mut_ptr().cast();
        unsafe { write_pcm(&planes, 8, &src, 2, false) };
        assert_eq!((left[0], right[0], left[1]), (0.5, -0.5, 32767.0 / 32768.0));
        let mut s16 = [0i16; 4];
        planes[0] = s16.as_mut_ptr().cast();
        unsafe { write_pcm(&planes, 1, &src, 2, false) };
        assert_eq!(s16, [16384, -16384, 32767, 0]);
    }
}
