//! Muxing over libavformat for MediaMuxer: MP4, WebM, 3GP, HEIF (AVIF images, the only HEIF
//! libavformat writes) and Ogg, plus ADTS and AMR files for MediaRecorder, into a file
//! descriptor through our own AVIO callbacks, so FFmpeg never opens files itself.
//!
//! Tracks come as Android formats (MIME type, csd buffers, size or rate) and samples as
//! MediaCodec gives them (µs timestamps, key-frame flags; H.264/HEVC in Annex-B). For the MP4
//! family, H.264 csd becomes an avcC record and samples become length-prefixed NAL units here,
//! in a reused buffer, as MPEG4Writer stores them; HEVC goes to FFmpeg in Annex-B, which
//! writes the hvcC and converts the samples itself. Codec-config samples are dropped: the csd
//! of `addTrack` is the track's setup data.
//!
//! Timestamps are the app's (often `System.nanoTime` based, hours in). Like MPEG4Writer, the
//! file starts at 0: the earliest first sample over all tracks becomes time 0 and every track
//! keeps its offset from it, which the MP4 family stores as an edit list (an empty edit for a
//! track starting later). libavformat does this (`avoid_negative_ts=make_zero`) behind its
//! interleaving queue, which holds samples until every track has one (at most
//! `max_interleave_delta`, 10 s), so the first track to arrive needn't be the earliest. WebM
//! keeps the offsets too, where Android's WebmWriter starts each track at 0 on its own.
//!
//! Sample durations follow MPEG4Writer: each sample lasts until the next one, so each track
//! holds its latest sample back (in a reference-counted packet, the one copy libavformat would
//! make of it anyway) until the next one, or `stop`, sets its duration. The last sample repeats
//! the previous one's duration, or lasts until the time of an empty end-of-stream sample when
//! one came; a track's only sample lasts 0. Without that duration the MP4's edit list would end
//! where the last sample starts and players would leave it out.

use std::{
    ffi::{CString, c_int},
    fs::File,
    io::{Seek, SeekFrom, Write},
};

use super::{
    api::{self, Api, ChannelLayout, Ptr},
    codec, csd,
    layout::{self, packet, par, stream},
};

const AVIO_BUFFER: usize = 64 * 1024;
const AVSEEK_SIZE: c_int = 0x10000;
const AVSEEK_FORCE: c_int = 0x20000;
/// `AV_PKT_DATA_DISPLAYMATRIX`.
const DISPLAY_MATRIX: c_int = 5;
/// `BUFFER_FLAG_KEY_FRAME` / `BUFFER_FLAG_CODEC_CONFIG` / `BUFFER_FLAG_END_OF_STREAM`.
const FLAG_KEY: i32 = 1;
const FLAG_CONFIG: i32 = 2;
const FLAG_EOS: i32 = 4;

/// `MediaMuxer.OutputFormat`, and MediaRecorder's raw audio files.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Container {
    Mp4,
    Webm,
    ThreeGpp,
    Heif,
    Ogg,
    Adts,
    Amr,
}

impl Container {
    pub(crate) fn from_android(format: i32) -> Option<Self> {
        Some(match format {
            0 => Self::Mp4,
            1 => Self::Webm,
            2 => Self::ThreeGpp,
            3 => Self::Heif,
            4 => Self::Ogg,
            // Ours, past MediaMuxer's range (MediaRecorder's AAC_ADTS and AMR_NB outputs).
            5 => Self::Adts,
            6 => Self::Amr,
            _ => return None,
        })
    }

    fn ffmpeg(self) -> &'static std::ffi::CStr {
        match self {
            Self::Mp4 => c"mp4",
            Self::Webm => c"webm",
            Self::ThreeGpp => c"3gp",
            Self::Heif => c"avif",
            Self::Ogg => c"ogg",
            Self::Adts => c"adts",
            Self::Amr => c"amr",
        }
    }

    /// An ISO base media file (MP4, 3GP, HEIF): avcC setup, length-prefixed samples.
    fn iso(self) -> bool {
        matches!(self, Self::Mp4 | Self::ThreeGpp | Self::Heif)
    }

    /// Whether Android's muxer for this container takes `mime`.
    fn takes(self, mime: &str) -> bool {
        match self {
            Self::Ogg => mime == "audio/opus",
            Self::Adts => mime == "audio/mp4a-latm",
            Self::Amr => mime == "audio/3gpp",
            Self::Webm => matches!(
                mime,
                "video/x-vnd.on2.vp8"
                    | "video/x-vnd.on2.vp9"
                    | "video/av01"
                    | "audio/opus"
                    | "audio/vorbis"
            ),
            Self::Heif => matches!(mime, "image/avif" | "video/av01"),
            Self::Mp4 | Self::ThreeGpp => true,
        }
    }
}

/// A track's format, from its MediaFormat.
#[derive(Default, Debug)]
pub(crate) struct TrackFormat {
    pub(crate) mime: String,
    pub(crate) csd: Vec<Vec<u8>>,
    pub(crate) width: i32,
    pub(crate) height: i32,
    pub(crate) rate: i32,
    pub(crate) channels: i32,
    pub(crate) bitrate: i64,
    pub(crate) language: Option<String>,
}

struct Track {
    /// Our parameters until `start` copies them into the stream.
    par: Ptr,
    video: bool,
    /// Rewrite Annex-B H.264 samples as length-prefixed (ISO containers).
    avcc: bool,
    language: Option<CString>,
    time_base: api::Rational,
    /// Dts of the latest sample.
    last_dts: Option<i64>,
    /// The latest sample, while `held`: written once the next one (or `stop`) gives its
    /// duration.
    pkt: Ptr,
    held: bool,
    /// Between the last two samples (MPEG4Writer's `lastDurationTicks`).
    duration: i64,
    /// The time of an empty end-of-stream sample, which ends the last sample.
    end: Option<i64>,
}

impl Track {
    /// Writes the held sample with `duration` (in the track's time base).
    fn flush(&mut self, api: &Api, ctx: Ptr, duration: i64) -> Result<(), String> {
        self.held = false;
        // SAFETY: our held, reference-counted packet; libavformat takes its reference and
        // blanks it, on success or not.
        let ret = unsafe {
            layout::set(self.pkt, packet::DURATION, duration);
            (api.av_interleaved_write_frame)(ctx, self.pkt)
        };
        if ret < 0 {
            return Err(api.error(ret));
        }
        Ok(())
    }

    /// The last sample's duration, as MPEG4Writer gives it.
    fn last_duration(&self) -> i64 {
        let last = self.last_dts.unwrap_or(0);
        match self.end.map(|e| e.saturating_sub(last)) {
            Some(d) if (0..=i64::from(i32::MAX)).contains(&d) => d,
            _ => self.duration,
        }
    }
}

pub(crate) struct Muxer {
    api: &'static Api,
    container: Container,
    /// The output (AVIO opaque, boxed for a stable address).
    file: Box<File>,
    ctx: Ptr,
    avio: Ptr,
    tracks: Vec<Track>,
    rotation: i32,
    location: Option<(i32, i32)>,
    started: bool,
}

// SAFETY: FFmpeg objects owned by this value and used by one thread at a time (Java
// serializes).
unsafe impl Send for Muxer {}

unsafe extern "C" fn write(opaque: Ptr, buf: *const u8, size: c_int) -> c_int {
    // SAFETY: `opaque` is the muxer's file; `buf` holds `size` bytes.
    let (file, data) = unsafe {
        (
            &mut *opaque.cast::<File>(),
            std::slice::from_raw_parts(buf, size.max(0) as usize),
        )
    };
    match file.write_all(data) {
        Ok(()) => size,
        Err(_) => -libc::EIO,
    }
}

unsafe extern "C" fn seek(opaque: Ptr, offset: i64, whence: c_int) -> i64 {
    // SAFETY: `opaque` is the muxer's file.
    let file = unsafe { &mut *opaque.cast::<File>() };
    let to = match whence & !AVSEEK_FORCE {
        AVSEEK_SIZE => return file.metadata().map_or(-1, |m| m.len() as i64),
        libc::SEEK_SET => SeekFrom::Start(offset.max(0) as u64),
        libc::SEEK_CUR => SeekFrom::Current(offset),
        libc::SEEK_END => SeekFrom::End(offset),
        _ => return -1,
    };
    file.seek(to).map_or(-1, |p| p as i64)
}

impl Muxer {
    /// A muxer writing `container` into `file` (from its current offset).
    pub(crate) fn new(file: File, container: Container) -> Result<Self, String> {
        let api = api::api().ok_or("FFmpeg is not available")?;
        // SAFETY: a plain lookup by name.
        let found = unsafe {
            (api.av_guess_format)(
                container.ffmpeg().as_ptr(),
                std::ptr::null(),
                std::ptr::null(),
            )
        };
        if found.is_null() {
            return Err(format!(
                "this FFmpeg has no {} muxer",
                container.ffmpeg().to_string_lossy()
            ));
        }
        Ok(Self {
            api,
            container,
            file: Box::new(file),
            ctx: std::ptr::null_mut(),
            avio: std::ptr::null_mut(),
            tracks: Vec::new(),
            rotation: 0,
            location: None,
            started: false,
        })
    }

    /// Adds a track; its index, or why the container can't take it.
    pub(crate) fn add_track(&mut self, f: &TrackFormat) -> Result<usize, String> {
        let api = self.api;
        let mime = if f.mime == "image/avif" {
            "video/av01"
        } else {
            &f.mime
        };
        if !self.container.takes(&f.mime) {
            return Err(format!("{:?} takes no {}", self.container, f.mime));
        }
        let c = codec::CODECS
            .iter()
            .find(|c| c.mime == mime)
            .ok_or_else(|| format!("no codec for {}", f.mime))?;
        let name = c.ffmpeg.to_str().unwrap_or("");
        let id = api.codec_id(c.ffmpeg).ok_or("unknown codec")?;
        let video = c.is_video();
        // SAFETY: a plain lookup; the format is static.
        let supported = unsafe {
            let format = (api.av_guess_format)(
                self.container.ffmpeg().as_ptr(),
                std::ptr::null(),
                std::ptr::null(),
            );
            (api.avformat_query_codec)(format, id, 0)
        };
        if supported == 0 {
            return Err(format!("{:?} takes no {}", self.container, f.mime));
        }
        let csd: Vec<&[u8]> = f.csd.iter().map(Vec::as_slice).collect();
        let avcc = self.container.iso() && name == "h264";
        let extra = match name {
            "h264" if avcc => avcc_record(&csd).unwrap_or_else(|| csd.concat()),
            "opus" if csd.is_empty() => opus_head(f.channels, f.rate),
            _ => csd::to_extradata(name, &csd),
        };
        // SAFETY: fresh parameters filled per `layout`, and a fresh packet; extradata is
        // av_malloc'd with zeroed padding and owned by the parameters.
        let (p, pkt) = unsafe {
            let p = (api.avcodec_parameters_alloc)();
            let mut pkt = (api.av_packet_alloc)();
            if p.is_null() || pkt.is_null() {
                let mut p = p;
                (api.avcodec_parameters_free)(&mut p);
                (api.av_packet_free)(&mut pkt);
                return Err("out of memory".into());
            }
            layout::set::<c_int>(p, par::CODEC_TYPE, if video { 0 } else { 1 });
            layout::set::<c_int>(p, par::CODEC_ID, id);
            layout::set::<i64>(p, par::bit_rate(api.major), f.bitrate.max(0));
            if video {
                layout::set::<c_int>(p, par::width(api.major), f.width);
                layout::set::<c_int>(p, par::height(api.major), f.height);
            } else {
                layout::set::<c_int>(p, par::sample_rate(api.major), f.rate);
                let l = p
                    .byte_add(par::ch_layout(api.major))
                    .cast::<ChannelLayout>();
                (api.av_channel_layout_default)(l, f.channels.max(1));
            }
            if !extra.is_empty() {
                let buf = (api.av_malloc)(extra.len() + api::PADDING).cast::<u8>();
                if !buf.is_null() {
                    buf.copy_from_nonoverlapping(extra.as_ptr(), extra.len());
                    buf.add(extra.len()).write_bytes(0, api::PADDING);
                    layout::set(p, par::EXTRADATA, buf);
                    layout::set(p, par::EXTRADATA_SIZE, extra.len() as c_int);
                }
            }
            (p, pkt)
        };
        self.tracks.push(Track {
            par: p,
            video,
            avcc,
            language: f.language.as_deref().and_then(|l| CString::new(l).ok()),
            time_base: api::Rational {
                num: 1,
                den: if video { 90_000 } else { f.rate.max(1) },
            },
            last_dts: None,
            pkt,
            held: false,
            duration: 0,
            end: None,
        });
        Ok(self.tracks.len() - 1)
    }

    /// Clockwise rotation of the video for display (0, 90, 180 or 270).
    pub(crate) fn set_orientation(&mut self, degrees: i32) {
        self.rotation = degrees;
    }

    /// Where it was recorded, in 1/10000 degrees (ISO containers only, as on Android).
    pub(crate) fn set_location(&mut self, latitude: i32, longitude: i32) -> Result<(), String> {
        if !self.container.iso() {
            return Err(format!("{:?} has no location", self.container));
        }
        self.location = Some((latitude, longitude));
        Ok(())
    }

    /// Writes the header.
    pub(crate) fn start(&mut self) -> Result<(), String> {
        let api = self.api;
        if self.tracks.is_empty() {
            return Err("no tracks".into());
        }
        let opaque = (&raw mut *self.file).cast();
        // SAFETY: fresh FFmpeg objects wired to `file`, which outlives them (freed in Drop);
        // stream fields per `layout`.
        unsafe {
            let ret = (api.avformat_alloc_output_context2)(
                &mut self.ctx,
                std::ptr::null_mut(),
                self.container.ffmpeg().as_ptr(),
                std::ptr::null(),
            );
            if ret < 0 || self.ctx.is_null() {
                return Err(api.error(ret));
            }
            let buf = (api.av_malloc)(AVIO_BUFFER).cast::<u8>();
            self.avio = (api.avio_alloc_context)(
                buf,
                AVIO_BUFFER as c_int,
                1,
                opaque,
                None,
                Some(write),
                Some(seek),
            );
            if buf.is_null() || self.avio.is_null() {
                return Err("out of memory".into());
            }
            layout::set(self.ctx, layout::format::PB, self.avio);
            for t in &self.tracks {
                let st = (api.avformat_new_stream)(self.ctx, std::ptr::null_mut());
                if st.is_null() {
                    return Err("out of memory".into());
                }
                let sp: Ptr = layout::get(st, stream::CODECPAR);
                let ret = (api.avcodec_parameters_copy)(sp, t.par);
                if ret < 0 {
                    return Err(api.error(ret));
                }
                layout::set(st, stream::TIME_BASE, t.time_base);
                if let Some(lang) = &t.language {
                    let meta = st.byte_add(stream::METADATA).cast::<Ptr>();
                    (api.av_dict_set)(meta, c"language".as_ptr(), lang.as_ptr(), 0);
                }
                if t.video && self.rotation != 0 {
                    let sd = (api.av_packet_side_data_new)(
                        sp.byte_add(par::coded_side_data(api.major)).cast(),
                        sp.byte_add(par::nb_coded_side_data(api.major)).cast(),
                        DISPLAY_MATRIX,
                        9 * 4,
                        0,
                    );
                    if !sd.is_null() {
                        // `AVPacketSideData.data` is its first field.
                        let m: *mut i32 = *sd.cast::<*mut i32>();
                        // MPEG4Writer's tkhd matrix for a hint of N degrees is FFmpeg's
                        // for N (which reads back as -N, FFmpeg counting counterclockwise).
                        (api.av_display_rotation_set)(m, f64::from(self.rotation));
                    }
                }
            }
            if let Some((lat, lon)) = self.location {
                let iso = CString::new(iso6709(lat, lon)).map_err(|e| e.to_string())?;
                let meta = self
                    .ctx
                    .byte_add(layout::format::metadata(api.major))
                    .cast::<Ptr>();
                (api.av_dict_set)(meta, c"location".as_ptr(), iso.as_ptr(), 0);
            }
            let ret = (api.av_opt_set)(
                self.ctx,
                c"avoid_negative_ts".as_ptr(),
                c"make_zero".as_ptr(),
                0,
            );
            if ret < 0 {
                return Err(api.error(ret));
            }
            let ret = (api.avformat_write_header)(self.ctx, std::ptr::null_mut());
            if ret < 0 {
                return Err(api.error(ret));
            }
            // The muxer may have picked other time bases.
            let streams: *const Ptr = layout::get(self.ctx, layout::format::STREAMS);
            for (i, t) in self.tracks.iter_mut().enumerate() {
                t.time_base = layout::get(*streams.add(i), stream::TIME_BASE);
            }
        }
        self.started = true;
        Ok(())
    }

    /// Takes one sample of track `t`; it is written once its duration is known.
    pub(crate) fn write(
        &mut self,
        t: usize,
        data: &[u8],
        pts_us: i64,
        flags: i32,
    ) -> Result<(), String> {
        let api = self.api;
        if !self.started {
            return Err("not started".into());
        }
        let (ctx, track) = (self.ctx, self.tracks.get_mut(t).ok_or("bad track")?);
        if data.is_empty() && flags & FLAG_EOS != 0 {
            track.end = Some(rescale_us(pts_us, track.time_base));
            return Ok(());
        }
        if flags & FLAG_CONFIG != 0 || data.is_empty() {
            return Ok(());
        }
        let (pts, dts) = timestamps(track.last_dts, rescale_us(pts_us, track.time_base))?;
        if track.held {
            track.duration = dts - track.last_dts.unwrap_or(dts);
            track.flush(api, ctx, track.duration)?;
        }
        let annexb = track.avcc && is_annexb(data);
        let size = if annexb {
            length_prefixed_size(data)
        } else {
            data.len()
        };
        let size = c_int::try_from(size).map_err(|_| "sample too large")?;
        let p = track.pkt;
        // SAFETY: our packet, blank (never written or handed to libavformat, which blanks it);
        // `av_new_packet` gives it a reference-counted buffer of `size` bytes, filled here.
        unsafe {
            let ret = (api.av_new_packet)(p, size);
            if ret < 0 {
                return Err(api.error(ret));
            }
            let out = std::slice::from_raw_parts_mut(
                layout::get::<*mut u8>(p, packet::DATA),
                size as usize,
            );
            if annexb {
                write_length_prefixed(data, out);
            } else {
                out.copy_from_slice(data);
            }
            layout::set(p, packet::PTS, pts);
            layout::set(p, packet::DTS, dts);
            layout::set::<c_int>(p, packet::STREAM_INDEX, t as c_int);
            layout::set::<c_int>(p, packet::FLAGS, if flags & FLAG_KEY != 0 { 1 } else { 0 });
        }
        track.held = true;
        track.last_dts = Some(dts);
        Ok(())
    }

    /// Writes the trailer (MP4: the index) and flushes the file.
    pub(crate) fn stop(&mut self) -> Result<(), String> {
        if !self.started {
            return Err("not started".into());
        }
        self.started = false;
        // Every held sample, then the trailer even after a failed one, so the file still reads
        // back; the first error is reported.
        let mut held = Ok(());
        for track in &mut self.tracks {
            if track.held {
                let r = track.flush(self.api, self.ctx, track.last_duration());
                held = held.and(r);
            }
        }
        // SAFETY: a context whose header was written.
        let ret = unsafe {
            let ret = (self.api.av_write_trailer)(self.ctx);
            (self.api.avio_flush)(self.avio);
            ret
        };
        held?;
        if ret < 0 {
            return Err(self.api.error(ret));
        }
        self.file.flush().map_err(|e| e.to_string())
    }
}

impl Drop for Muxer {
    fn drop(&mut self) {
        let api = self.api;
        // SAFETY: our objects, each freed once. FFmpeg may have replaced the AVIO buffer, so
        // the current one is freed; the free functions accept null. The context doesn't own
        // our AVIO (custom `pb`).
        unsafe {
            if !self.ctx.is_null() {
                (api.avformat_free_context)(self.ctx);
            }
            if !self.avio.is_null() {
                (api.av_free)(layout::get(self.avio, layout::avio::BUFFER));
                (api.avio_context_free)(&mut self.avio);
            }
            for t in &mut self.tracks {
                (api.avcodec_parameters_free)(&mut t.par);
                (api.av_packet_free)(&mut t.pkt);
            }
        }
    }
}

/// µs to `tb` units, saturating (an absurd time is then refused by [`timestamps`]).
fn rescale_us(us: i64, tb: api::Rational) -> i64 {
    if tb.num <= 0 {
        return us;
    }
    let t = i128::from(us) * i128::from(tb.den) / (i128::from(tb.num) * 1_000_000);
    t.clamp(i128::from(i64::MIN), i128::from(i64::MAX)) as i64
}

/// The (pts, dts) to write for a sample presented at `pts` after a track's last dts, both in
/// the track's time base, or why the sample is refused.
///
/// Like MPEG4Writer, which takes the presentation time as the decoding time and moves it past
/// the previous sample's: dts strictly increase (FFmpeg rejects anything else) and pts never
/// precede them. A step FFmpeg's MP4 muxer can't store as a 32-bit sample duration is refused
/// here, as MPEG4Writer fails such a track, because movenc asserts on it and aborts the process.
fn timestamps(last_dts: Option<i64>, pts: i64) -> Result<(i64, i64), String> {
    let Some(last) = last_dts else {
        return Ok((pts, pts));
    };
    let dts = if pts <= last {
        last.checked_add(1).ok_or("timestamp overflow")?
    } else {
        pts
    };
    if dts - last > i64::from(i32::MAX) {
        return Err(format!("timestamp jumps by {} ticks", dts - last));
    }
    Ok((pts.max(dts), dts))
}

/// ISO 6709 `+DD.DDDD+DDD.DDDD/` from 1/10000 degrees, as MPEG4Writer writes it.
fn iso6709(lat: i32, lon: i32) -> String {
    let part = |v: i32, deg: usize| {
        let sign = if v < 0 { '-' } else { '+' };
        let a = v.unsigned_abs();
        format!("{sign}{:0deg$}.{:04}", a / 10_000, a % 10_000)
    };
    format!("{}{}/", part(lat, 2), part(lon, 3))
}

/// Starts with an Annex-B start code.
fn is_annexb(b: &[u8]) -> bool {
    b.starts_with(&[0, 0, 0, 1]) || b.starts_with(&[0, 0, 1])
}

/// The size of Annex-B NAL units `b` as 4-byte length-prefixed ones.
fn length_prefixed_size(b: &[u8]) -> usize {
    csd::annexb_units(b).map(|nal| 4 + nal.len()).sum()
}

/// Annex-B NAL units as 4-byte length-prefixed ones into `out`, sized by
/// [`length_prefixed_size`].
fn write_length_prefixed(b: &[u8], out: &mut [u8]) {
    let mut at = 0;
    for nal in csd::annexb_units(b) {
        out[at..at + 4].copy_from_slice(&(nal.len() as u32).to_be_bytes());
        out[at + 4..at + 4 + nal.len()].copy_from_slice(nal);
        at += 4 + nal.len();
    }
}

/// An avcC record from Android's H.264 csd (SPS in csd-0, PPS in csd-1, Annex-B); an avcC
/// csd-0 is used as is. `None` without an SPS.
fn avcc_record(csd: &[&[u8]]) -> Option<Vec<u8>> {
    if let [first, ..] = csd
        && first.first() == Some(&1)
    {
        return Some(first.to_vec());
    }
    let mut sps = Vec::new();
    let mut pps = Vec::new();
    for nal in csd.iter().flat_map(|b| csd::annexb_units(b)) {
        match nal.first().map(|h| h & 0x1f) {
            Some(7) => sps.push(nal),
            Some(8) => pps.push(nal),
            _ => {}
        }
    }
    let first = sps.first().filter(|s| s.len() >= 4)?;
    let mut out = vec![
        1,
        first[1],
        first[2],
        first[3],
        0xff,
        0xe0 | sps.len() as u8,
    ];
    for s in &sps {
        out.extend_from_slice(&(s.len() as u16).to_be_bytes());
        out.extend_from_slice(s);
    }
    out.push(pps.len() as u8);
    for p in &pps {
        out.extend_from_slice(&(p.len() as u16).to_be_bytes());
        out.extend_from_slice(p);
    }
    Some(out)
}

/// A minimal OpusHead (RFC 7845) for a track added without csd.
fn opus_head(channels: i32, rate: i32) -> Vec<u8> {
    let mut h = b"OpusHead\x01".to_vec();
    h.push(channels.clamp(1, 2) as u8);
    h.extend_from_slice(&312u16.to_le_bytes());
    h.extend_from_slice(&(rate.max(0) as u32).to_le_bytes());
    h.extend_from_slice(&[0, 0, 0]);
    h
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn avcc_from_annexb_csd() {
        let sps = [0, 0, 0, 1, 0x67, 0x42, 0xc0, 0x1e, 9];
        let pps = [0, 0, 0, 1, 0x68, 0xce];
        let avcc = avcc_record(&[&sps, &pps]).unwrap();
        assert_eq!(
            avcc,
            [
                1, 0x42, 0xc0, 0x1e, 0xff, 0xe1, 0, 5, 0x67, 0x42, 0xc0, 0x1e, 9, 1, 0, 2, 0x68,
                0xce
            ]
        );
        assert_eq!(avcc_record(&[&avcc]), Some(avcc.clone()));
        assert_eq!(avcc_record(&[&pps]), None);
    }

    #[test]
    fn samples_become_length_prefixed() {
        let annexb = [0, 0, 0, 1, 0x65, 1, 2, 0, 0, 1, 0x06, 3];
        let mut out = vec![0; length_prefixed_size(&annexb)];
        write_length_prefixed(&annexb, &mut out);
        assert_eq!(out, [0, 0, 0, 3, 0x65, 1, 2, 0, 0, 0, 2, 0x06, 3]);
        assert!(is_annexb(&[0, 0, 1, 5]) && !is_annexb(&[0, 0, 0, 3, 0x65]));
    }

    #[test]
    fn location_and_time_bases() {
        assert_eq!(iso6709(374_220, -1_220_841), "+37.4220-122.0841/");
        assert_eq!(iso6709(-5, 0), "-00.0005+000.0000/");
        let tb = api::Rational {
            num: 1,
            den: 90_000,
        };
        assert_eq!(rescale_us(1_000_000, tb), 90_000);
        let ns = api::Rational {
            num: 1,
            den: 1_000_000_000,
        };
        assert_eq!(rescale_us(i64::MAX, ns), i64::MAX);
        assert_eq!(opus_head(2, 48_000).len(), 19);
    }

    #[test]
    fn timestamps_increase_and_never_jump_past_a_sample_duration() {
        assert_eq!(timestamps(None, -5), Ok((-5, -5)));
        assert_eq!(timestamps(Some(10), 20), Ok((20, 20)));
        // A repeated or earlier time (B-frame order, a clock step back) moves past the last.
        assert_eq!(timestamps(Some(10), 10), Ok((11, 11)));
        assert_eq!(timestamps(Some(10), 3), Ok((11, 11)));
        let max = i64::from(i32::MAX);
        assert_eq!(timestamps(Some(0), max), Ok((max, max)));
        assert!(timestamps(Some(0), max + 1).is_err());
        assert!(timestamps(Some(i64::MAX), 0).is_err());
    }

    /// Muxes AAC samples written at `times` (µs; `None`: an empty end-of-stream sample) into an
    /// MP4 under `target/` and reads it back: the sample times and the duration (µs). `None`
    /// without FFmpeg.
    fn mp4_round_trip(name: &str, times: &[Option<i64>]) -> Option<(Vec<i64>, Option<i64>)> {
        api::api()?;
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join(format!("../../target/mux-tests/{name}.mp4"));
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        let mut m = Muxer::new(File::create(&path).unwrap(), Container::Mp4).unwrap();
        let format = TrackFormat {
            mime: "audio/mp4a-latm".into(),
            // AudioSpecificConfig: AAC LC, 44.1 kHz, stereo.
            csd: vec![vec![0x12, 0x10]],
            rate: 44_100,
            channels: 2,
            ..TrackFormat::default()
        };
        assert_eq!(m.add_track(&format), Ok(0));
        m.start().unwrap();
        for t in times {
            match t {
                Some(us) => m.write(0, &[0x21, 1, 2, 3], *us, FLAG_KEY).unwrap(),
                None => m.write(0, &[], 100_000, FLAG_EOS).unwrap(),
            }
        }
        m.stop().unwrap();
        drop(m);
        let file = crate::audio::decode::FileWindow::new(File::open(&path).unwrap(), 0, None);
        let mut d = super::super::format::Demuxer::open(Box::new(file.unwrap()), true).unwrap();
        d.select(0, true);
        let mut got = Vec::new();
        while let Some(s) = d.sample().unwrap() {
            got.push(s.time_us);
            d.advance().unwrap();
            if d.sample().unwrap().is_none() {
                break;
            }
        }
        Some((got, d.duration_us()))
    }

    #[test]
    fn every_sample_plays_and_the_last_lasts_as_the_one_before() {
        let Some((got, duration)) =
            mp4_round_trip("durations", &[Some(0), Some(23_220), Some(46_440)])
        else {
            return eprintln!("skip: no FFmpeg");
        };
        assert_eq!(got.len(), 3, "{got:?}");
        for (i, us) in got.iter().enumerate() {
            assert!((us - i as i64 * 23_220).abs() <= 23, "{got:?}");
        }
        let duration = duration.unwrap();
        assert!((duration - 3 * 23_220).abs() <= 23, "{duration}");
    }

    #[test]
    fn an_end_of_stream_sample_ends_the_last() {
        let Some((got, duration)) =
            mp4_round_trip("end", &[Some(0), Some(23_220), Some(46_440), None])
        else {
            return eprintln!("skip: no FFmpeg");
        };
        assert_eq!(got.len(), 3, "{got:?}");
        let duration = duration.unwrap();
        assert!((duration - 100_000).abs() <= 23, "{duration}");
    }

    #[test]
    fn a_single_sample_lasts_zero_and_still_plays() {
        let Some((got, duration)) = mp4_round_trip("single", &[Some(5_000)]) else {
            return eprintln!("skip: no FFmpeg");
        };
        assert_eq!((got, duration), (vec![0], None));
    }

    #[test]
    fn containers_take_android_types() {
        assert!(Container::Webm.takes("video/x-vnd.on2.vp8"));
        assert!(!Container::Webm.takes("video/avc"));
        assert!(Container::Ogg.takes("audio/opus") && !Container::Ogg.takes("audio/vorbis"));
        assert_eq!(Container::from_android(5), Some(Container::Adts));
        assert_eq!(Container::from_android(7), None);
    }
}
