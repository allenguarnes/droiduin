//! Decoders over libavcodec, shaped for `MediaCodec`: the Android MIME types we map to FFmpeg
//! codecs, and a [`Decoder`] that takes input buffers and writes each decoded frame into a
//! caller buffer as interleaved PCM (16-bit or float) or I420.
//!
//! The codec opens at the first data buffer, so csd that arrives as `BUFFER_FLAG_CODEC_CONFIG`
//! input still becomes extradata. One `AVPacket` and one `AVFrame` are reused for the whole
//! life of the decoder.
//!
//! A video decoder gets the threads its picture size and frame rate call for (`threads.rs`),
//! read from its first packet. A stream that grows past them (adaptive streaming keeps one
//! `MediaCodec` across resolutions) gets a new context at the key frame that starts the larger
//! pictures; the old one drains first, so frames still come out in order.
//!
//! A context that takes over from another (software from the GPU's, the GPU's from software)
//! starts only at an access point where it gives every picture (`hwdec/access.rs`). At an
//! HEVC CRA picture, whose leading RASL pictures the new context skips, the old one takes the
//! CRA and those pictures too and gives them before it drains, all but the CRA itself, which
//! the new one gives ([`Decoder::lead_in`]): no frame goes missing or comes twice. The
//! GPU's context may instead have decoded the same packets in the background
//! ([`Decoder::software_until`]): it then takes over between two groups or within one
//! ([`Decoder::hand_over`]), and what it still gives of the packets before is dropped.
//!
//! Video decodes on hardware where the host proved a decoder for the codec (`hwdec`): the
//! context gets the API's shared device and FFmpeg's hwaccel does the rest, on one thread.
//! Until the first hardware frame comes out, the packets sent are kept: when the context
//! fails to open, errors, or FFmpeg quietly decodes in software inside it, a software context
//! takes over and gets those packets again ([`Decoder::fall_back`]), so the app sees neither
//! an error nor a gap. A hardware context that starts giving software frames later (a stream
//! that changes to something the hardware lacks) is replaced at the next key frame, like one
//! that needs more threads. Hardware frames are downloaded only for whoever reads pixels
//! ([`Decoder::copy`], [`Decoder::slot_i420`]).
//!
//! A decoder whose output goes to a Surface keeps its decoded frames as they are, one per
//! output buffer of the codec ([`Decoder::hold`], [`SLOTS`]), until each is rendered, read or
//! dropped: a hardware frame can then reach the compositor without leaving the GPU
//! ([`HardwareFrame`]).
//!
//! xHE-AAC (AAC object type 42) goes to the system FDK decoder when there is one (`fdk.rs`):
//! FFmpeg's lacks USAC's speech mode. Without FDK, an audio packet FFmpeg doesn't implement
//! (`AVERROR_PATCHWELCOME`) becomes a frame of silence, warned about once, so playback keeps
//! its clock (players time video by the audio position) instead of failing.

use std::{
    collections::VecDeque,
    ffi::{CStr, c_int},
    time::Instant,
};

use super::{
    api::{self, Api, ChannelLayout, Ptr},
    csd,
    encoders::{self, Family},
    fdk,
    hwdec::{
        self,
        access::{self, Access},
        frames::{self, Dmabuf},
        prepare::{Prepared, Preparing},
    },
    layout::{self, frame, packet},
    threads, track_meta,
};

/// An Android decoder type and the FFmpeg codec behind it.
#[derive(Debug, PartialEq, Eq)]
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

    pub(crate) fn ffmpeg_name(&self) -> &'static str {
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

/// The frame [`Decoder::receive`] announced, until [`Decoder::copy`] or
/// [`Decoder::release`].
#[derive(Clone, Copy, PartialEq, Eq)]
enum Held {
    None,
    /// FFmpeg's decoded frame.
    Frame,
    /// Silence for a packet FFmpeg couldn't decode, at this pts.
    Silence(i64),
}

/// `BUFFER_FLAG_KEY_FRAME` / `BUFFER_FLAG_CODEC_CONFIG` / `BUFFER_FLAG_END_OF_STREAM`.
pub(crate) const FLAG_KEY: i32 = 1;
pub(crate) const FLAG_CONFIG: i32 = 2;
pub(crate) const FLAG_EOS: i32 = 4;

/// Output buffers of a `MediaCodec` (its `OUTPUTS`): the decoded frames a Surface decoder
/// holds at most.
pub(crate) const SLOTS: usize = 8;
/// Frames a decoder whose output is read as buffers decodes in software before the GPU takes
/// over: opening the GPU's decoder costs time and memory that a decoder made for a few frames
/// (a thumbnail, a feed's preloaded first pictures) never earns back, while one that keeps
/// going (a transcode, an analysis) gains for the rest of the stream.
const SOFTWARE_FIRST: u32 = 90;
/// Packets a hardware context may take without giving a frame before it counts as failed:
/// more than any stream's reorder delay (16 pictures).
const UNPROVEN_LIMIT: usize = 48;

/// Pictures a context that took over may still give of the packets before
/// ([`Hardware::passed`]): more than any stream's reorder delay (16 pictures).
const PASSED: usize = 32;

/// What a hand-over at a key frame did with the packet ([`Decoder::put`]).
enum Taken {
    /// Nothing: the packet goes to the open context.
    No,
    /// The context it replaces is full: receive, then queue the packet again.
    Full,
    /// The open context took it already.
    Yes,
}

/// An input packet kept for a software context to decode again.
struct Packet {
    data: Vec<u8>,
    pts_us: i64,
}

/// The hardware decoding of a [`Decoder`].
struct Hardware {
    /// The API to open with, until it fails for this stream.
    family: Option<Family>,
    /// FFmpeg's name of the codec.
    name: &'static CStr,
    /// The pixel format of `ctx`'s frames while it decodes on hardware.
    format: Option<c_int>,
    /// A hardware frame came out of `ctx`.
    proven: bool,
    /// `ctx` gave a software frame after hardware ones (FFmpeg decodes inside it on one
    /// thread): replaced at the next key frame.
    degraded: bool,
    /// Fail rather than fall back (the probe).
    strict: bool,
    /// What went into `ctx` before it gave a frame.
    unproven: Vec<Packet>,
    /// Packets the software context still has to take, before any new input.
    replay: VecDeque<Packet>,
    /// Its frames are worth offering to a compositor as they are: the probe mapped one as
    /// dmabufs, and no Surface has turned one down since.
    direct: bool,
    /// How frames reached a Surface last, for the log: 1 as dmabufs, 2 converted.
    path: u8,
    /// Waits for each picture of `ctx`, where its driver loses pictures otherwise.
    wait: Option<hwdec::vaapi::Waiter>,
    /// Keeps the device of `ctx` open while this decodes on it.
    device: Option<encoders::DeviceUse>,
    /// Frames software still decodes before the GPU takes over at a key frame
    /// ([`Decoder::promote`]); 0 for a decoder that starts on the GPU, 1 until its first frame
    /// for one with `software_first`.
    later: u32,
    /// Software started the stream while the GPU's decoder opens
    /// ([`Decoder::software_until`]): the GPU's context follows the stream in the background
    /// from the first access point on (`prep`) until it takes over.
    software_first: bool,
    prep: Option<Preparing>,
    /// The latest pts `ctx` was sent while `prep` follows, and the last [`PASSED`] of them.
    newest: Option<i64>,
    passed: VecDeque<i64>,
    /// `ctx` followed the stream before it took over: it has shown that it decodes, and
    /// first gives pictures the software context gave too (`passed`), which are dropped.
    followed: bool,
    /// When the decoder was made, and the frames software gave before the first hardware
    /// one: for the log.
    made: Instant,
    software: u32,
}

impl Hardware {
    fn new(name: &'static CStr, family: Family, strict: bool, direct: bool) -> Self {
        Self {
            direct,
            path: 0,
            wait: None,
            device: None,
            later: 0,
            software_first: false,
            prep: None,
            newest: None,
            passed: VecDeque::new(),
            followed: false,
            made: Instant::now(),
            software: 0,
            family: Some(family),
            name,
            format: None,
            proven: false,
            degraded: false,
            strict,
            unproven: Vec::new(),
            replay: VecDeque::new(),
        }
    }
}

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
    /// Decoding threads of `ctx` (video).
    threads: usize,
    /// The context `ctx` replaced (for more threads, or software for the GPU's or back),
    /// while frames remain in it; else null. Its frames come out before those of `ctx`.
    retiring: Ptr,
    /// `ctx` started at an open group's first picture (an HEVC CRA, [`Access::Open`]):
    /// `retiring` still takes the leading pictures that `ctx` skips, and drains after them.
    lead_in: bool,
    /// The last frame of `retiring` is that open group's first picture, which `ctx` gives
    /// too: it is dropped. Until `retiring` ends, its newest frame waits in `ahead`.
    drop_last: bool,
    /// A frame of `retiring` held back by `drop_last` (`ahead_full`), allocated when first
    /// used.
    ahead: Ptr,
    ahead_full: bool,
    params: Params,
    /// Codec config buffers seen before opening.
    csd: Vec<Vec<u8>>,
    pkt: Ptr,
    frame: Ptr,
    held: Held,
    /// A packet FFmpeg doesn't implement, to come out as silence: its pts.
    silence: Option<i64>,
    /// Samples per channel of the last audio frame, the length of a silent one.
    audio_samples: usize,
    /// The xHE-AAC decoder, instead of FFmpeg's, for AAC object type 42.
    fdk: Option<fdk::Decoder>,
    /// Silence was warned about.
    warned: bool,
    /// An end-of-stream flush packet is still to be sent.
    eos_pending: bool,
    format: Format,
    /// Decodes on the calling thread: each frame comes out of the packet that carried it.
    live: bool,
    /// Hardware decoding (video `MediaCodec` decoders), else `None`.
    hw: Option<Hardware>,
    /// End of stream was sent to `ctx`.
    eos_sent: bool,
    /// The frames held for the codec's output buffers, allocated when first used.
    slots: [Ptr; SLOTS],
    /// A hardware frame's download, kept between frames of one size.
    sw_frame: Ptr,
    /// A hardware frame mapped as dmabufs ([`map`](Self::map)).
    mapped: Ptr,
    /// The I420 picture last made for rendering ([`slot_i420`](Self::slot_i420)).
    scratch: Vec<u8>,
}

// SAFETY: the FFmpeg objects are owned and used by one thread at a time (Java serializes).
unsafe impl Send for Decoder {}

impl Decoder {
    /// A decoder for `codec`, with `csd` from the MediaFormat: with `hardware` on the GPU
    /// with that API (in software if that fails for the stream), its frames offered to a
    /// compositor as they are when the flag says so, else read back, for which software
    /// decodes the first [`SOFTWARE_FIRST`] frames; without it in software.
    pub(crate) fn new(
        codec: &'static Codec,
        params: Params,
        csd: Vec<Vec<u8>>,
        hardware: Option<(Family, bool)>,
    ) -> Result<Self, String> {
        let mut d = Self::software(codec, params, csd)?;
        if let Some((family, direct)) = hardware {
            let mut hw = Hardware::new(codec.ffmpeg, family, false, direct);
            // Frames for a compositor are worth the GPU from the first; frames read back
            // only once the decoder has shown that it stays.
            hw.later = if direct { 0 } else { SOFTWARE_FIRST };
            d.hw = Some(hw);
        }
        Ok(d)
    }

    /// Starts a decoder that would decode on the GPU in software instead, because opening
    /// the GPU's decoder now would hold the stream's first pictures back: its context is made
    /// in the background, decodes the same packets from the stream's first access point on
    /// (`hwdec/prepare.rs`) and takes over once it has caught up
    /// ([`hand_over`](Self::hand_over)).
    pub(crate) fn software_until(&mut self) {
        if let Some(hw) = &mut self.hw {
            hw.later = hw.later.max(1);
            hw.software_first = true;
        }
    }

    /// A decoder for `codec` that decodes with `family` or fails (the probe).
    pub(super) fn hardware_only(codec: &'static Codec, family: Family) -> Result<Self, String> {
        let mut d = Self::software(codec, Params::default(), Vec::new())?;
        d.hw = Some(Hardware::new(codec.ffmpeg, family, true, false));
        Ok(d)
    }

    /// A decoder for `codec` that decodes in software.
    pub(super) fn software(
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

    /// The hardware API this decoder decodes with (`"vaapi"`, ...), once a hardware frame
    /// came out; `None` in software.
    pub(crate) fn accel(&self) -> Option<&'static str> {
        let hw = self.hw.as_ref()?;
        (hw.proven && !hw.degraded)
            .then_some(hw.family)
            .flatten()
            .map(hwdec::accel)
    }

    /// Whether a hardware frame of this decoder is worth offering to a Surface as it is.
    pub(crate) fn direct(&self) -> bool {
        self.hw.as_ref().is_some_and(|hw| hw.direct)
    }

    /// A Surface took a hardware frame as it is (`Ok`), or could not and why (`Err`: later
    /// frames are converted without asking). Logged when it changes.
    pub(crate) fn presented(&mut self, direct: Result<(), &str>) {
        let (name, accel) = (self.name, self.accel().unwrap_or("software"));
        let Some(hw) = &mut self.hw else {
            return;
        };
        let path = if direct.is_ok() { 1 } else { 2 };
        hw.direct = direct.is_ok();
        // Frames that are downloaded cost more than software ones: software takes over at
        // the next key frame (`grow`).
        hw.degraded |= direct.is_err();
        if std::mem::replace(&mut hw.path, path) == path {
            return;
        }
        match direct {
            Ok(()) => eprintln!(
                "I/droiduin: MediaCodec: {name}: {accel} frames go to the compositor as dmabufs"
            ),
            Err(why) => eprintln!(
                "I/droiduin: MediaCodec: {name}: {accel} frames are downloaded and converted \
                 for the Surface, software decodes from the next key frame: {why}"
            ),
        }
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
        self.fdk.as_ref().map_or(self.format, fdk::Decoder::format)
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
            threads: 0,
            retiring: std::ptr::null_mut(),
            lead_in: false,
            drop_last: false,
            ahead: std::ptr::null_mut(),
            ahead_full: false,
            params,
            csd,
            pkt,
            frame,
            held: Held::None,
            silence: None,
            audio_samples: 0,
            fdk: None,
            warned: false,
            eos_pending: false,
            format: Format::None,
            live: false,
            hw: None,
            eos_sent: false,
            slots: [std::ptr::null_mut(); SLOTS],
            sw_frame: std::ptr::null_mut(),
            mapped: std::ptr::null_mut(),
            scratch: Vec::new(),
        };
        if pkt.is_null() || frame.is_null() {
            return Err("out of memory".into());
        }
        Ok(decoder)
    }

    /// The codec is open (FFmpeg's or FDK).
    fn is_open(&self) -> bool {
        !self.ctx.is_null() || self.fdk.is_some()
    }

    /// The AudioSpecificConfig of an AAC decoder: the stream's extradata or csd-0.
    fn aac_config(&self) -> Option<&[u8]> {
        if self.name != "aac" {
            return None;
        }
        if self.stream.is_null() {
            return self.csd.first().map(Vec::as_slice);
        }
        // SAFETY: our parameters; extradata is `size` bytes when non-null.
        unsafe {
            let data: *const u8 = layout::get(self.stream, layout::par::EXTRADATA);
            let size: c_int = layout::get(self.stream, layout::par::EXTRADATA_SIZE);
            (!data.is_null() && size > 0).then(|| std::slice::from_raw_parts(data, size as usize))
        }
    }

    fn open(&mut self, first: &[u8]) -> Result<(), String> {
        let asc = self.aac_config();
        if let Some(asc) = asc
            && csd::aac_object_type(asc) == Some(42)
            && let Some(fdk) = fdk::Decoder::new(asc, self.params.float)
        {
            self.fdk = Some(fdk?);
            return Ok(());
        }
        self.open_ffmpeg(first)
    }

    /// Opens FFmpeg's decoder for the stream that starts with packet `first`.
    fn open_ffmpeg(&mut self, first: &[u8]) -> Result<(), String> {
        // Silence lasts a USAC frame until FFmpeg has decoded one.
        self.audio_samples = self
            .aac_config()
            .and_then(csd::usac_frame_length)
            .unwrap_or(1024);
        if let Some(family) = self
            .hw
            .as_ref()
            .filter(|hw| hw.later == 0)
            .and_then(|hw| hw.family)
            && let Err(e) = self.open_hardware(family)
        {
            self.hardware_failed(family, &e)?;
        }
        if !self.ctx.is_null() {
            return Ok(());
        }
        self.open_software(first)
    }

    /// Opens a software context for the stream that starts with packet `first`.
    fn open_software(&mut self, first: &[u8]) -> Result<(), String> {
        let ctx = self.context(self.av_codec)?;
        // Ours from here, so a failure below still frees it.
        self.ctx = ctx;
        self.threads = self.threads_for(ctx, first);
        self.start(ctx, self.av_codec, self.threads)
    }

    /// Opens a context that decodes with `family` on its shared device. Whether the driver
    /// takes this stream shows only when a frame comes out ([`receive`](Self::receive)).
    fn open_hardware(&mut self, family: Family) -> Result<(), String> {
        let api = self.api;
        let name = self.hw.as_ref().map_or(c"", |hw| hw.name);
        let open = hwdec::Open::new(api, name, family).ok_or("no device")?;
        let mut ctx = self.context(open.av_codec)?;
        if let Err(e) = open.attach(api, ctx) {
            // SAFETY: ours, never handed out.
            unsafe { (api.avcodec_free_context)(&mut ctx) };
            return Err(format!("{}: {e}", self.name));
        }
        self.adopt(Prepared::new(api, ctx, open), family);
        Ok(())
    }

    /// Decodes with hardware context `p` of `family` from now on.
    fn adopt(&mut self, p: Prepared, family: Family) {
        let api = self.api;
        let (ctx, open) = p.into_parts();
        self.ctx = ctx;
        self.threads = 1;
        if let Some(hw) = &mut self.hw {
            hw.format = Some(open.format);
            hw.proven = false;
            hw.followed = false;
            hw.degraded = false;
            hw.wait = match family {
                Family::Vaapi => hwdec::vaapi::Waiter::new(open.device.device(), api.major),
                _ => None,
            };
            hw.device = Some(open.device);
        }
    }

    /// Hardware decoding with `family` failed for this stream (`why`): this decoder decodes
    /// in software from here. An error for the probe, which asked for hardware only.
    fn hardware_failed(&mut self, family: Family, why: &str) -> Result<(), String> {
        let Some(hw) = &mut self.hw else {
            return Ok(());
        };
        hw.family = None;
        hw.format = None;
        hw.wait = None;
        hw.device = None;
        let api = hwdec::accel(family);
        if hw.strict {
            return Err(format!("{}: {api}: {why}", self.name));
        }
        eprintln!(
            "W/droiduin: MediaCodec: {}: {api} decoding failed ({why}); decoding in software",
            self.name
        );
        Ok(())
    }

    /// The hardware context gave no hardware frame (`ret`: what it gave instead): a software
    /// context takes over and decodes what the hardware one was sent.
    fn fall_back(&mut self, ret: c_int) -> Result<(), String> {
        let Some(family) = self.hw.as_ref().and_then(|hw| hw.family) else {
            return Ok(());
        };
        let why = match ret {
            r if r < 0 && r != api::EAGAIN && r != api::EOF => self.api.error(r),
            _ => "no hardware frame".to_owned(),
        };
        self.hardware_failed(family, &why)?;
        // SAFETY: our context, replaced below.
        unsafe { (self.api.avcodec_free_context)(&mut self.ctx) };
        let packets = self
            .hw
            .as_mut()
            .map(|hw| std::mem::take(&mut hw.unproven))
            .unwrap_or_default();
        self.open_software(packets.first().map_or(&[], |p| &p.data))?;
        if let Some(hw) = &mut self.hw {
            hw.replay = packets.into();
        }
        // The software context has not been told the stream ended.
        self.eos_pending |= self.eos_sent;
        self.eos_sent = false;
        Ok(())
    }

    /// Whether `ctx` is a hardware context that has not given a frame yet.
    fn unproven(&self) -> bool {
        self.hw
            .as_ref()
            .is_some_and(|hw| hw.format.is_some() && !hw.proven && !hw.followed)
    }

    /// Sends the packets kept for the software context, as many as it takes now.
    fn feed_replay(&mut self) -> Result<(), String> {
        while let Some(p) = self.hw.as_ref().and_then(|hw| hw.replay.front()) {
            let ret = self.send(&p.data, p.pts_us);
            if ret == api::EAGAIN {
                break;
            }
            if let Some(hw) = &mut self.hw {
                hw.replay.pop_front();
            }
            if ret < 0 && ret != api::EOF && ret != api::INVALIDDATA {
                self.check(ret)?;
            }
        }
        Ok(())
    }

    fn replaying(&self) -> usize {
        self.hw.as_ref().map_or(0, |hw| hw.replay.len())
    }

    /// Sends `data` to `ctx` as one packet; FFmpeg's answer.
    fn send(&self, data: &[u8], pts_us: i64) -> c_int {
        self.send_to(self.ctx, data, pts_us)
    }

    /// Sends `data` to open context `ctx` as one packet; FFmpeg's answer.
    fn send_to(&self, ctx: Ptr, data: &[u8], pts_us: i64) -> c_int {
        let api = self.api;
        // SAFETY: the packet is ours; FFmpeg copies non-refcounted data before returning.
        unsafe {
            (api.av_packet_unref)(self.pkt);
            layout::set(self.pkt, packet::DATA, data.as_ptr().cast_mut());
            layout::set(self.pkt, packet::SIZE, data.len() as c_int);
            layout::set(self.pkt, packet::PTS, pts_us);
            layout::set(self.pkt, packet::DTS, api::NOPTS);
            let ret = (api.avcodec_send_packet)(ctx, self.pkt);
            layout::set(self.pkt, packet::DATA, std::ptr::null_mut::<u8>());
            layout::set(self.pkt, packet::SIZE, 0 as c_int);
            ret
        }
    }

    /// A context of decoder `av_codec` for the stream, not yet open.
    fn context(&self, av_codec: Ptr) -> Result<Ptr, String> {
        let api = self.api;
        // SAFETY: fresh FFmpeg objects; extradata is av_malloc'd with zeroed padding and owned
        // by the parameters, then copied by avcodec_parameters_to_context.
        unsafe {
            let mut ctx = (api.avcodec_alloc_context3)(av_codec);
            if ctx.is_null() {
                return Err("out of memory".into());
            }
            let ret = if self.stream.is_null() {
                self.build_parameters(ctx)
            } else {
                (api.avcodec_parameters_to_context)(ctx, self.stream)
            };
            if ret < 0 {
                (api.avcodec_free_context)(&mut ctx);
            }
            self.check(ret).map(|()| ctx)
        }
    }

    /// The threads to decode the pictures that start at packet `first` with (video); `ctx` is
    /// a context from [`context`](Self::context). One when live: frame threads delay frames.
    fn threads_for(&self, ctx: Ptr, first: &[u8]) -> usize {
        if !self.video || self.live {
            return 1;
        }
        // SAFETY: an unopened context of our codec with its parameters.
        let size = unsafe { threads::picture(self.api, ctx, self.name, self.id, first) };
        threads::count(self.name, size, threads::cores())
    }

    /// Opens `ctx`, a context from [`context`](Self::context) of `av_codec`, with `threads`
    /// threads.
    fn start(&self, ctx: Ptr, av_codec: Ptr, threads: usize) -> Result<(), String> {
        let api = self.api;
        // SAFETY: an unopened context of our codec; option names exist on AVCodecContext.
        unsafe {
            if self.video {
                (api.av_opt_set_int)(ctx, c"threads".as_ptr(), threads as i64, 0);
            }
            (api.av_opt_set)(ctx, c"pkt_timebase".as_ptr(), c"1/1000000".as_ptr(), 0);
            self.check((api.avcodec_open2)(ctx, av_codec, std::ptr::null_mut()))
        }
    }

    /// Before key frame `key` (access point `at`) goes in: when its pictures need more
    /// threads than the open context has, or the open one is a hardware context that fell to
    /// software inside, a new software context takes over from this packet on and the old one
    /// gives its last frames ([`retire`](Self::retire)).
    fn grow(&mut self, key: &[u8], pts_us: i64, at: Access) -> Taken {
        let api = self.api;
        let Ok(mut ctx) = self.context(self.av_codec) else {
            return Taken::No;
        };
        let threads = self.threads_for(ctx, key);
        let degraded = self.hw.as_ref().is_some_and(|hw| hw.degraded);
        let lead_in = if !(threads > self.threads || degraded)
            || self.start(ctx, self.av_codec, threads).is_err()
        {
            Err(Taken::No)
        } else {
            // The old context is full: it takes the picture first.
            self.lead_in_first(at, key, pts_us).ok_or(Taken::Full)
        };
        let lead_in = match lead_in {
            Ok(lead_in) => lead_in,
            Err(taken) => {
                // SAFETY: ours, never handed out.
                unsafe { (api.avcodec_free_context)(&mut ctx) };
                return taken;
            }
        };
        let old = std::mem::replace(&mut self.ctx, ctx);
        self.retire(old, lead_in);
        self.threads = threads;
        // The GPU's context that follows the stream still takes over from this one.
        if let Some(hw) = self.hw.as_mut().filter(|hw| hw.prep.is_none()) {
            hw.family = None;
            hw.format = None;
            hw.wait = None;
            hw.device = None;
        }
        Taken::No
    }

    /// Whether software has decoded the frames it was to decode first and waits for the
    /// GPU's decoder to take over at an access point.
    fn awaits_gpu(&self) -> bool {
        !self.ctx.is_null()
            && self
                .hw
                .as_ref()
                .is_some_and(|hw| hw.format.is_none() && hw.later == 0 && hw.family.is_some())
    }

    /// At an access point of a stream software started for the GPU: its GPU context starts
    /// being prepared, if it is not yet.
    fn prepare(&mut self) {
        let api = self.api;
        let Some(hw) = &self.hw else {
            return;
        };
        let Some(family) = hw.family else {
            return;
        };
        if !hw.software_first || hw.prep.is_some() || hw.format.is_some() {
            return;
        }
        let name = hw.name;
        let Some(ctx) = hwdec::decoder(api, name).and_then(|c| self.context(c).ok()) else {
            return;
        };
        let prep = Preparing::start(api, family, name, ctx);
        if let Some(hw) = &mut self.hw {
            // Without a thread, the context is opened at an access point (`promote`).
            hw.software_first = prep.is_some();
            hw.prep = prep;
        }
    }

    /// Before packet `pts_us` (access point `at`) goes in: the GPU's context that follows the
    /// stream takes over from it, where it can, and the software context gives its last
    /// frames ([`retire`](Self::retire)). It can at a point where no frame of the packets
    /// before comes after one of the packets from here on: a closed access point, the first
    /// packet after a flush, and any packet later than all before it, once the context has
    /// decoded those. A context that failed leaves the stream in software.
    fn hand_over(&mut self, at: Access, pts_us: i64) {
        let Some(hw) = &mut self.hw else {
            return;
        };
        let (Some(prep), Some(family)) = (&hw.prep, hw.family) else {
            return;
        };
        if let Some(why) = prep.failed() {
            hw.prep = None;
            // Not the probe's decoder: this only logs and keeps software.
            let _ = self.hardware_failed(family, &why);
            return;
        }
        let fresh = at == Access::Closed || at == Access::Open && hw.newest.is_none();
        if !fresh && hw.newest.is_none_or(|newest| pts_us <= newest) {
            return;
        }
        let Some(p) = prep.take(fresh) else {
            return;
        };
        hw.prep = None;
        hw.software_first = false;
        let passed = std::mem::take(&mut hw.passed);
        let old = self.ctx;
        self.adopt(p, family);
        if let Some(hw) = &mut self.hw {
            hw.followed = true;
            if !fresh {
                hw.passed = passed;
            }
        }
        if !old.is_null() {
            self.retire(old, false);
        }
    }

    /// The open stream gets codec config `data`: the GPU's context that follows it starts
    /// over with it at the next access point, unless it has it already (apps give a stream's
    /// config again after a flush).
    fn reconfigure(&mut self, data: &[u8]) {
        if let Some(hw) = self.hw.as_mut().filter(|hw| hw.prep.is_some())
            && self.csd.iter().all(|c| c != data)
            && self.csd.concat() != data
        {
            hw.prep = None;
            self.csd.push(data.to_vec());
        }
    }

    /// `ctx` took packet `data`: so does the GPU's context that follows it, if one does.
    fn follow(&mut self, data: &[u8], pts_us: i64, access: bool) {
        let Some(hw) = &mut self.hw else {
            return;
        };
        let Some(prep) = &hw.prep else {
            return;
        };
        prep.push(data, pts_us, access);
        hw.newest = Some(hw.newest.map_or(pts_us, |n| n.max(pts_us)));
        if hw.passed.len() == PASSED {
            hw.passed.pop_front();
        }
        hw.passed.push_back(pts_us);
    }

    /// Whether hardware frame `pts` of a context that took over was given already, by the
    /// software context before it.
    fn passed(&mut self, pts: i64) -> bool {
        let Some(hw) = self.hw.as_mut().filter(|hw| !hw.passed.is_empty()) else {
            return false;
        };
        let passed = hw.passed.contains(&pts);
        if !passed {
            // Its first new frame: the ones before are all out.
            hw.passed.clear();
        }
        passed
    }

    /// Before the packet at access point `at` goes in: the GPU's decoder takes over from it
    /// and the software context gives its last frames ([`retire`](Self::retire)). Software
    /// keeps decoding if the GPU's does not open; if it opens and then gives no frame, a
    /// software context decodes its packets again ([`fall_back`](Self::fall_back)).
    fn promote(&mut self, at: Access, data: &[u8], pts_us: i64) -> Taken {
        let Some(family) = self.hw.as_ref().and_then(|hw| hw.family) else {
            return Taken::No;
        };
        let Some(lead_in) = self.lead_in_first(at, data, pts_us) else {
            return Taken::Full;
        };
        let old = std::mem::replace(&mut self.ctx, std::ptr::null_mut());
        match self.open_hardware(family) {
            Ok(()) => {
                self.retire(old, lead_in);
                Taken::No
            }
            Err(e) => {
                self.ctx = old;
                // Not the probe's decoder: this only logs and keeps software.
                let _ = self.hardware_failed(family, &e);
                if lead_in { Taken::Yes } else { Taken::No }
            }
        }
    }

    /// At access point `at`, before the open context is replaced: an open group's first
    /// picture goes to it too, so that it decodes the group's leading pictures, which the new
    /// context skips. Whether it took the picture; `None` when it is full (receive, then
    /// queue the packet again).
    fn lead_in_first(&mut self, at: Access, data: &[u8], pts_us: i64) -> Option<bool> {
        if at != Access::Open {
            return Some(false);
        }
        if self.ahead.is_null() {
            // SAFETY: an allocation, checked.
            self.ahead = unsafe { (self.api.av_frame_alloc)() };
            if self.ahead.is_null() {
                return Some(false);
            }
        }
        match self.send(data, pts_us) {
            api::EAGAIN => None,
            // A damaged picture: the old context drains, as at a closed group.
            ret => Some(ret >= 0),
        }
    }

    /// `old`, which `ctx` replaced, gives its remaining frames before those of `ctx`: with
    /// `lead_in`, after it has taken the leading pictures of the open group `ctx` starts
    /// at, without its last frame, that group's first picture ([`Decoder::drop_last`]).
    fn retire(&mut self, old: Ptr, lead_in: bool) {
        self.retiring = old;
        self.lead_in = lead_in;
        self.drop_last = lead_in;
        if !lead_in {
            // SAFETY: an open context of ours; a null packet starts draining.
            unsafe { (self.api.avcodec_send_packet)(old, std::ptr::null_mut()) };
        }
    }

    /// The leading pictures have all gone to `retiring`, which drains now.
    fn end_lead_in(&mut self) {
        if std::mem::replace(&mut self.lead_in, false) {
            // SAFETY: an open context of ours; a null packet starts draining.
            unsafe { (self.api.avcodec_send_packet)(self.retiring, std::ptr::null_mut()) };
        }
    }

    /// Whether key frames may bring a new context ([`grow`](Self::grow)): never a working
    /// hardware one, whose single thread is not what decodes.
    fn may_grow(&self) -> bool {
        match &self.hw {
            Some(hw) if hw.format.is_some() => hw.degraded,
            _ => self.threads < threads::MAX,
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
            if !self.is_open() {
                self.csd.push(data.to_vec());
                return Ok(true);
            }
            if !self.video {
                // Audio setup can't change in-band; Android ignores a repeated config too.
                return Ok(true);
            }
        }
        if !self.is_open() {
            if data.is_empty() && flags & FLAG_EOS != 0 {
                // Ended before any data: nothing to decode.
                self.eos_pending = true;
                return Ok(true);
            }
            self.open(data)?;
        }
        if let Some(fdk) = &mut self.fdk {
            return fdk.queue(data, pts_us, flags & FLAG_EOS != 0);
        }
        if self.silence.is_some() {
            return Ok(false);
        }
        if self.replaying() > 0 {
            self.feed_replay()?;
            if self.replaying() > 0 {
                return Ok(false);
            }
        }
        if !data.is_empty() && !self.put(data, pts_us, flags)? {
            return Ok(false);
        }
        if flags & FLAG_EOS != 0 {
            self.end_lead_in();
            self.eos_pending = true;
            self.send_eos();
        }
        Ok(true)
    }

    /// Sends packet `data` to the context it belongs to: the leading pictures of an open
    /// group that a new context started at go to the old one ([`lead_in`](Self::lead_in));
    /// a key frame may first bring a new context ([`promote`](Self::promote),
    /// [`grow`](Self::grow)), any packet the GPU's that follows the stream
    /// ([`hand_over`](Self::hand_over)). False: full, receive first.
    fn put(&mut self, data: &[u8], pts_us: i64, flags: i32) -> Result<bool, String> {
        if self.lead_in {
            if access::skipped_leading(self.name, data) {
                // A damaged one is dropped.
                return Ok(self.send_to(self.retiring, data, pts_us) != api::EAGAIN);
            }
            self.end_lead_in();
        }
        let config = flags & FLAG_CONFIG != 0;
        if config {
            self.reconfigure(data);
        }
        // Apps need not flag key frames: a stream to be followed is looked into.
        let mut at = Access::None;
        if !config && self.hw.as_ref().is_some_and(|hw| hw.software_first) {
            at = access::access(self.name, data);
            if at != Access::None {
                self.prepare();
            }
            if self.retiring.is_null() {
                self.hand_over(at, pts_us);
            }
        }
        if flags & FLAG_KEY != 0 && self.video && !self.live && self.retiring.is_null() {
            let at = access::access(self.name, data);
            let degraded = self.hw.as_ref().is_some_and(|hw| hw.degraded);
            let following = self.hw.as_ref().is_some_and(|hw| hw.prep.is_some());
            let taken = if at == Access::None && (self.awaits_gpu() || degraded) {
                // A context that takes over from another decoder's pictures, not only for
                // larger ones, must start where it gives every picture: wait for that.
                Taken::No
            } else if self.awaits_gpu() && !following {
                self.promote(at, data, pts_us)
            } else if self.may_grow() {
                self.grow(data, pts_us, at)
            } else {
                Taken::No
            };
            match taken {
                Taken::Full => return Ok(false),
                Taken::Yes => return Ok(true),
                Taken::No => {}
            }
        }
        let setting_up = self.unproven()
            && self
                .hw
                .as_ref()
                .is_some_and(|hw| hw.unproven.is_empty() && !hw.strict);
        let began = Instant::now();
        let ret = self.send(data, pts_us);
        if ret == api::EAGAIN {
            return Ok(false);
        }
        if !config {
            self.follow(data, pts_us, at != Access::None);
        }
        if setting_up && let Some(family) = self.hw.as_ref().and_then(|hw| hw.family) {
            hwdec::set_up(family, began.elapsed());
        }
        if self.unproven() {
            let failed = ret < 0 && ret != api::EOF;
            let Some(hw) = &mut self.hw else {
                unreachable!("an unproven context is a hardware one");
            };
            if !hw.strict {
                hw.unproven.push(Packet {
                    data: data.to_vec(),
                    pts_us,
                });
            }
            if failed || hw.unproven.len() > UNPROVEN_LIMIT {
                // The packet is among those the software context gets.
                self.fall_back(ret)?;
            }
        } else if ret == api::PATCHWELCOME && !self.video {
            if !self.warned {
                self.warned = true;
                eprintln!(
                    "W/droiduin: {}: the stream uses a feature this FFmpeg lacks; \
                     decoding those frames as silence",
                    self.name
                );
            }
            self.silence = Some(pts_us);
        } else if ret < 0 && ret != api::EOF && ret != api::INVALIDDATA {
            // A damaged packet is dropped, as Android's software decoders do.
            self.check(ret)?;
        }
        Ok(true)
    }

    fn send_eos(&mut self) {
        if self.eos_pending && !self.ctx.is_null() && self.replaying() == 0 {
            // SAFETY: a null packet starts draining.
            let ret = unsafe { (self.api.avcodec_send_packet)(self.ctx, std::ptr::null_mut()) };
            if ret != api::EAGAIN {
                self.eos_pending = false;
                self.eos_sent = true;
            }
        }
    }

    /// The next output event.
    pub(crate) fn receive(&mut self) -> Result<Received, String> {
        if let Some(fdk) = &mut self.fdk {
            return Ok(fdk.receive());
        }
        if self.held != Held::None {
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
            if !self.retiring.is_null() {
                // SAFETY: an open context and our frame.
                ret = unsafe { (api.avcodec_receive_frame)(self.retiring, self.frame) };
                if ret == api::EAGAIN && self.lead_in {
                    // It waits for more leading pictures; `ctx`'s frames come after.
                    return Ok(Received::Again);
                }
                if self.drop_last {
                    if ret >= 0 {
                        // The newest waits in `ahead`; the one before it comes out.
                        std::mem::swap(&mut self.frame, &mut self.ahead);
                        if !std::mem::replace(&mut self.ahead_full, true) {
                            continue;
                        }
                    } else if std::mem::replace(&mut self.ahead_full, false) {
                        // It ended: its last frame is the one `ctx` starts with.
                        // SAFETY: our frame.
                        unsafe { (api.av_frame_unref)(self.ahead) };
                    }
                }
                if ret < 0 {
                    // Drained: freed.
                    self.drop_last = false;
                    // SAFETY: our context, empty.
                    unsafe { (api.avcodec_free_context)(&mut self.retiring) };
                    continue;
                }
                break;
            }
            // SAFETY: an open context and our frame.
            ret = unsafe { (api.avcodec_receive_frame)(self.ctx, self.frame) };
            if ret == api::EAGAIN && self.replaying() > 0 {
                let left = self.replaying();
                self.feed_replay()?;
                if self.replaying() < left {
                    continue;
                }
            }
            if ret == api::EAGAIN && self.eos_pending {
                self.send_eos();
                if !self.eos_pending {
                    continue;
                }
            }
            let given = ret >= 0 && self.passed(self.pts());
            if let Some(hw) = &mut self.hw
                && let Some(format) = hw.format
            {
                // SAFETY: a live frame when `ret` is not an error.
                let hardware = ret >= 0
                    && unsafe { layout::get::<c_int>(self.frame, frame::FORMAT) } == format;
                if hardware {
                    if let Some(wait) = &hw.wait {
                        wait.wait(self.frame);
                    }
                    if given {
                        // SAFETY: our frame.
                        unsafe { (api.av_frame_unref)(self.frame) };
                        continue;
                    }
                    if !hw.proven {
                        hw.proven = true;
                        hw.unproven = Vec::new();
                        if !hw.strict
                            && let Some(family) = hw.family
                        {
                            let ms = hw.made.elapsed().as_millis();
                            let accel = hwdec::accel(family);
                            match hw.software {
                                0 => eprintln!(
                                    "I/droiduin: MediaCodec: {} decodes with {accel} \
                                     (first frame {ms} ms after it was made)",
                                    self.name
                                ),
                                n => eprintln!(
                                    "I/droiduin: MediaCodec: {} decodes with {accel} from \
                                     {ms} ms after it was made, {n} frames in software first",
                                    self.name
                                ),
                            }
                        }
                    }
                } else if hw.proven {
                    hw.degraded |= ret >= 0;
                } else if ret >= 0
                    || !(ret == api::EAGAIN || ret == api::EOF && hw.unproven.is_empty())
                {
                    // A software frame, an error, or the end with nothing decoded.
                    // SAFETY: our frame.
                    unsafe { (api.av_frame_unref)(self.frame) };
                    self.fall_back(ret)?;
                    continue;
                }
            }
            break;
        }
        // Frames from earlier packets come out before a silent one.
        let held = match ret {
            api::EAGAIN | api::EOF if self.silence.is_some() => {
                Held::Silence(self.silence.take().unwrap_or(0))
            }
            api::EAGAIN => return Ok(Received::Again),
            api::EOF => return Ok(Received::End),
            r if r < 0 => return Err(format!("{}: {}", self.name, self.api.error(r))),
            _ => Held::Frame,
        };
        self.held = held;
        if let Some(hw) = &mut self.hw {
            hw.later = hw.later.saturating_sub(1);
            hw.software += u32::from(!hw.proven);
        }
        let format = self.frame_format();
        if held == Held::Frame && !self.video {
            // SAFETY: a live audio frame.
            let n: c_int = unsafe { layout::get(self.frame, frame::NB_SAMPLES) };
            self.audio_samples = n.max(0) as usize;
        }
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
        if let Held::Silence(pts) = self.held {
            return pts;
        }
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

    /// The decoded video's colour description, from the bitstream (or the container, for a
    /// demuxed stream), as MediaFormat `[color-standard, color-range, color-transfer]`, 0 where
    /// it is unspecified. A matrix without primaries gives that matrix's standard: Android
    /// fills such primaries in from its defaults, which keeps the matrix. JPEG pixel formats
    /// are full range.
    pub(crate) fn color(&self) -> [i32; 3] {
        if !self.video || self.ctx.is_null() {
            return [0; 3];
        }
        let get = |name: &CStr| {
            let mut v = 0i64;
            // SAFETY: an open context; the names are AVCodecContext options.
            unsafe { (self.api.av_opt_get_int)(self.ctx, name.as_ptr(), 0, &mut v) };
            v as i32
        };
        // AVColorPrimaries, AVColorSpace and AVColorRange values.
        let matrix = get(c"colorspace");
        let primaries = match (get(c"color_primaries"), matrix) {
            (2, 1) => 1,
            (2, 5) => 5,
            (2, 6) => 6,
            (2, 9 | 10) => 9,
            (p, _) => p,
        };
        let mut range = get(c"color_range");
        if range == 0 && self.held == Held::Frame {
            let ids = &self.api.ids;
            // SAFETY: a live frame.
            let fmt: c_int = unsafe { layout::get(self.frame, frame::FORMAT) };
            if fmt == ids.yuvj420p || fmt == ids.yuvj422p {
                range = 2;
            }
        }
        track_meta::color(primaries, matrix, range, get(c"color_trc"))
    }

    /// Bytes [`copy`](Self::copy) writes for the held frame.
    fn frame_size(&self) -> usize {
        match self.format {
            Format::Audio { channels, .. } => {
                // The last frame's length is the silent one's (set when a frame is held).
                self.audio_samples
                    * channels.max(0) as usize
                    * if self.params.float { 4 } else { 2 }
            }
            Format::Video { width, height } => i420_size(width as usize, height as usize),
            Format::None => 0,
        }
    }

    /// Writes the held frame into `dst` (at least its size) and releases it; returns the bytes
    /// written, or an error for a sample/pixel format we don't convert.
    pub(crate) fn copy(&mut self, dst: &mut [u8]) -> Result<usize, String> {
        if let Some(fdk) = &mut self.fdk {
            return fdk.copy(dst);
        }
        if self.held == Held::None {
            return Ok(0);
        }
        let size = self.frame_size();
        let result = if dst.len() < size {
            Err(format!("output buffer too small ({} < {size})", dst.len()))
        } else {
            match self.format {
                Format::Audio { .. } if self.held != Held::Frame => {
                    dst[..size].fill(0);
                    Ok(())
                }
                Format::Audio { channels, .. } => {
                    self.copy_pcm(&mut dst[..size], channels as usize)
                }
                Format::Video { width, height } => self.copy_i420(
                    self.frame,
                    &mut dst[..size],
                    width as usize,
                    height as usize,
                ),
                Format::None => Ok(()),
            }
        };
        self.release();
        result.map(|()| size)
    }

    /// Moves the held video frame into output buffer `slot`, where it stays as decoded until
    /// [`release_slot`](Self::release_slot); a frame the slot still had is dropped. False when
    /// no video frame is held.
    pub(crate) fn hold(&mut self, slot: usize) -> bool {
        if !self.video || self.held != Held::Frame || slot >= SLOTS {
            return false;
        }
        let api = self.api;
        // SAFETY: frames of ours; `av_frame_move_ref` wants an empty destination.
        unsafe {
            if self.slots[slot].is_null() {
                self.slots[slot] = (api.av_frame_alloc)();
                if self.slots[slot].is_null() {
                    return false;
                }
            }
            (api.av_frame_unref)(self.slots[slot]);
            (api.av_frame_move_ref)(self.slots[slot], self.frame);
        }
        self.held = Held::None;
        true
    }

    /// The frame held in `slot`, if any (a frame with pixels has a size).
    fn slot(&self, slot: usize) -> Option<Ptr> {
        let f = *self.slots.get(slot)?;
        // SAFETY: a frame of ours.
        (!f.is_null() && unsafe { layout::get::<c_int>(f, frame::WIDTH) } > 0).then_some(f)
    }

    /// Drops the frame held in `slot`.
    pub(crate) fn release_slot(&mut self, slot: usize) {
        if let Some(f) = self.slot(slot) {
            // SAFETY: a frame of ours.
            unsafe { (self.api.av_frame_unref)(f) };
        }
    }

    /// Writes the frame held in `slot` into `dst` as I420 (the app reads an output buffer of
    /// a Surface decoder); the frame stays held. Returns the bytes written, 0 for an empty
    /// slot.
    pub(crate) fn copy_slot(&mut self, slot: usize, dst: &mut [u8]) -> Result<usize, String> {
        let Some(f) = self.slot(slot) else {
            return Ok(0);
        };
        let (w, h) = dims(f);
        let size = i420_size(w, h);
        if dst.len() < size {
            return Err(format!("output buffer too small ({} < {size})", dst.len()));
        }
        self.copy_i420(f, &mut dst[..size], w, h).map(|()| size)
    }

    /// The frame held in `slot` as I420, for a consumer that takes pixels: the picture and its
    /// size. Valid until the next call.
    pub(crate) fn slot_i420(&mut self, slot: usize) -> Result<(&[u8], usize, usize), String> {
        let f = self.slot(slot).ok_or("no frame")?;
        let (w, h) = dims(f);
        let mut scratch = std::mem::take(&mut self.scratch);
        scratch.resize(i420_size(w, h), 0);
        let copied = self.copy_i420(f, &mut scratch, w, h);
        self.scratch = scratch;
        copied.map(|()| (&self.scratch[..], w, h))
    }

    /// Takes the frame held in `slot` out when it is a hardware frame, to present it as it
    /// is; [`put_back`](Self::put_back) returns one that could not be.
    pub(crate) fn take_hardware(&mut self, slot: usize) -> Option<HardwareFrame> {
        let f = self.slot(slot)?;
        if !self.is_hardware(f) {
            return None;
        }
        self.slots[slot] = std::ptr::null_mut();
        Some(HardwareFrame {
            api: self.api,
            frame: f,
        })
    }

    /// Returns a frame from [`take_hardware`](Self::take_hardware) to `slot`.
    pub(crate) fn put_back(&mut self, slot: usize, frame: HardwareFrame) {
        if slot < SLOTS && self.slots[slot].is_null() {
            self.slots[slot] = frame.into_raw();
        }
    }

    /// Describes `frame` as dmabufs, waiting for its picture to be decoded; `None` when the
    /// driver exports no such frame. The file descriptors are open until
    /// [`unmap`](Self::unmap).
    pub(crate) fn map(&mut self, frame: &HardwareFrame) -> Option<Dmabuf> {
        // SAFETY: a live hardware frame and a frame of ours.
        unsafe {
            if self.mapped.is_null() {
                self.mapped = (self.api.av_frame_alloc)();
                if self.mapped.is_null() {
                    return None;
                }
            }
            frames::map(self.api, frame.frame, self.mapped)
        }
    }

    /// Closes what [`map`](Self::map) opened.
    pub(crate) fn unmap(&mut self) {
        if !self.mapped.is_null() {
            // SAFETY: a frame of ours.
            unsafe { (self.api.av_frame_unref)(self.mapped) };
        }
    }

    /// Whether `f` (a live frame) is in GPU memory.
    fn is_hardware(&self, f: Ptr) -> bool {
        let ids = &self.api.ids;
        // SAFETY: per the contract.
        let format: c_int = unsafe { layout::get(f, frame::FORMAT) };
        format >= 0 && [ids.vaapi, ids.cuda].contains(&format)
    }

    /// Drops the held frame.
    pub(crate) fn release(&mut self) {
        if let Some(fdk) = &mut self.fdk {
            fdk.release();
        }
        if self.held == Held::Frame {
            // SAFETY: our frame.
            unsafe { (self.api.av_frame_unref)(self.frame) };
        }
        self.held = Held::None;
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

    /// Writes live video frame `src` (`w`x`h`) into `dst` as I420; a hardware frame is
    /// downloaded first.
    fn copy_i420(&mut self, src: Ptr, dst: &mut [u8], w: usize, h: usize) -> Result<(), String> {
        let api = self.api;
        let ids = &api.ids;
        let mut src = src;
        if self.is_hardware(src) {
            // SAFETY: a live hardware frame and a frame of ours.
            let ret = unsafe {
                if self.sw_frame.is_null() {
                    self.sw_frame = (api.av_frame_alloc)();
                    if self.sw_frame.is_null() {
                        return Err("out of memory".into());
                    }
                }
                frames::download(api, src, self.sw_frame)
            };
            self.check(ret)?;
            src = self.sw_frame;
        }
        let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
        let (y, uv) = dst.split_at_mut(w * h);
        let (u, v) = uv.split_at_mut(cw * ch);
        // SAFETY: a live video frame of `w`x`h` in its pixel format: planes per `data`, rows of
        // `linesize` bytes.
        unsafe {
            let fmt: c_int = layout::get(src, frame::FORMAT);
            let data: [*const u8; 3] = layout::get(src, frame::DATA);
            let line: [c_int; 3] = layout::get(src, frame::LINESIZE);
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
            } else if fmt == ids.p010le {
                // 10 bits in the high bits of 16 (a hardware decoder's 10-bit layout), to 8.
                for r in 0..h {
                    let src = row(0, r, w * 2);
                    for (d, s) in y[r * w..][..w].iter_mut().zip(src.as_chunks::<2>().0) {
                        *d = s[1];
                    }
                }
                for r in 0..ch {
                    let src = row(1, r, cw * 4);
                    for (i, pair) in src.as_chunks::<4>().0.iter().enumerate() {
                        u[r * cw + i] = pair[1];
                        v[r * cw + i] = pair[3];
                    }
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
        for slot in 0..SLOTS {
            self.release_slot(slot);
        }
        self.silence = None;
        self.eos_pending = false;
        self.eos_sent = false;
        if let Some(hw) = &mut self.hw {
            hw.unproven.clear();
            hw.replay.clear();
            hw.newest = None;
            hw.passed.clear();
            if let Some(prep) = &hw.prep {
                prep.lose();
            }
        }
        if let Some(fdk) = &mut self.fdk {
            fdk.flush();
        }
        self.lead_in = false;
        self.drop_last = false;
        self.ahead_full = false;
        // SAFETY: our contexts: one draining (its frames are dropped too), one open; our
        // frame.
        unsafe {
            (self.api.av_frame_unref)(self.ahead);
            (self.api.avcodec_free_context)(&mut self.retiring);
            if !self.ctx.is_null() {
                (self.api.avcodec_flush_buffers)(self.ctx);
            }
        }
    }
}

impl Drop for Decoder {
    fn drop(&mut self) {
        let api = self.api;
        // SAFETY: our objects, freed once (the free functions accept null).
        unsafe {
            (api.avcodec_free_context)(&mut self.ctx);
            (api.avcodec_free_context)(&mut self.retiring);
            (api.avcodec_parameters_free)(&mut self.stream);
            (api.av_frame_free)(&mut self.frame);
            (api.av_frame_free)(&mut self.ahead);
            (api.av_frame_free)(&mut self.sw_frame);
            (api.av_frame_free)(&mut self.mapped);
            for slot in &mut self.slots {
                (api.av_frame_free)(slot);
            }
            (api.av_packet_free)(&mut self.pkt);
        }
    }
}

/// The size of live video frame `f`.
fn dims(f: Ptr) -> (usize, usize) {
    // SAFETY: per the contract.
    let (w, h): (c_int, c_int) =
        unsafe { (layout::get(f, frame::WIDTH), layout::get(f, frame::HEIGHT)) };
    (w.max(0) as usize, h.max(0) as usize)
}

/// A decoded frame in GPU memory, taken out of its decoder ([`Decoder::take_hardware`]):
/// while it lives, the decoder does not decode into its picture buffer.
pub(crate) struct HardwareFrame {
    api: &'static Api,
    /// `AVFrame *`, ours.
    frame: Ptr,
}

// SAFETY: an owned, reference-counted FFmpeg frame, used by one thread at a time.
unsafe impl Send for HardwareFrame {}

impl HardwareFrame {
    pub(crate) fn size(&self) -> (usize, usize) {
        dims(self.frame)
    }

    /// Gives up ownership: the `AVFrame *`, for [`from_raw`](Self::from_raw).
    pub(crate) fn into_raw(self) -> Ptr {
        let frame = self.frame;
        std::mem::forget(self);
        frame
    }

    /// # Safety
    /// `frame` is from [`into_raw`](Self::into_raw), not used since.
    pub(crate) unsafe fn from_raw(frame: Ptr) -> Option<Self> {
        Some(Self {
            api: api::api()?,
            frame,
        })
    }
}

impl Drop for HardwareFrame {
    fn drop(&mut self) {
        // SAFETY: our frame, freed once.
        unsafe { (self.api.av_frame_free)(&mut self.frame) };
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

    /// Decodes tests/apks/codec/speech.xhe (see gen-xhe.sh) access unit by access unit:
    /// (frames, samples per channel, RMS, all-zero frames).
    fn decode_xhe(d: &mut Decoder) -> (usize, usize, f64, usize) {
        let file = include_bytes!("../../../../tests/apks/codec/speech.xhe");
        let asc_len = usize::from(u16::from_be_bytes([file[4], file[5]]));
        let mut at = 6 + asc_len;
        let (mut frames, mut samples, mut sum, mut zero) = (0, 0, 0.0, 0);
        let mut out = vec![0u8; 1 << 16];
        let mut pending: Option<&[u8]> = None;
        let mut eos = false;
        loop {
            if pending.is_none() && at + 2 <= file.len() {
                let n = usize::from(u16::from_be_bytes([file[at], file[at + 1]]));
                pending = Some(&file[at + 2..at + 2 + n]);
                at += 2 + n;
            }
            match pending {
                Some(au) => {
                    if d.queue(au, 0, 0).unwrap() {
                        pending = None;
                    }
                }
                None if !eos => {
                    d.queue(&[], 0, FLAG_EOS).unwrap();
                    eos = true;
                }
                None => {}
            }
            loop {
                match d.receive().unwrap() {
                    Received::Format(_) => {}
                    Received::Frame { .. } => {
                        let n = d.copy(&mut out).unwrap();
                        let pcm: Vec<f64> = out[..n]
                            .as_chunks::<2>()
                            .0
                            .iter()
                            .map(|b| f64::from(i16::from_le_bytes(*b)) / 32768.0)
                            .collect();
                        frames += 1;
                        samples += pcm.len();
                        sum += pcm.iter().map(|v| v * v).sum::<f64>();
                        zero += usize::from(pcm.iter().all(|&v| v == 0.0));
                    }
                    Received::Again => break,
                    Received::End => return (frames, samples, (sum / samples as f64).sqrt(), zero),
                }
            }
        }
    }

    #[test]
    fn xhe_aac_decodes_every_access_unit() {
        if api::api().is_none() {
            return;
        }
        let aac = CODECS.iter().find(|c| c.short == "aac").unwrap();
        let file = include_bytes!("../../../../tests/apks/codec/speech.xhe");
        let asc = file[6..6 + usize::from(u16::from_be_bytes([file[4], file[5]]))].to_vec();
        let params = Params {
            rate: 44100,
            channels: 1,
            float: false,
        };
        // FFmpeg alone: the speech-mode frames are silent, the rest decode. FFmpeg before
        // 9.1 refuses this stream when it opens it.
        let mut d = Decoder::new(aac, params, vec![asc.clone()], None).unwrap();
        match d.open_ffmpeg(&[]) {
            Ok(()) => {
                let (frames, samples, rms, zero) = decode_xhe(&mut d);
                assert_eq!((frames, samples), (22, 22 * 2048));
                assert!(zero > 0 && zero < frames, "{zero} silent frames");
                assert!(rms > 0.05, "rms {rms}");
            }
            Err(e) => eprintln!("FFmpeg doesn't open this xHE-AAC stream ({e}); skipped"),
        }
        // FDK, when the system has it: every frame.
        if fdk::available() {
            let mut d = Decoder::new(aac, params, vec![asc], None).unwrap();
            let (frames, samples, rms, zero) = decode_xhe(&mut d);
            assert_eq!((frames, samples, zero), (22, 22 * 2048, 0));
            assert!((rms - 0.185).abs() < 0.02, "rms {rms}");
        }
    }

    /// The access units of a raw H.264 stream of `frames` `size` pictures at `fps`, made with
    /// the ffmpeg CLI (each starts with an access unit delimiter; no B-frames, a key frame
    /// every 5), or `None` without the CLI or libx264.
    fn h264_units(size: &str, fps: u32, frames: u32) -> Option<Vec<Vec<u8>>> {
        let args = [
            "-c:v",
            "libx264",
            "-preset",
            "ultrafast",
            "-g",
            "5",
            "-bf",
            "0",
        ];
        let args = [&args[..], &["-x264-params", "aud=1", "-f", "h264"]].concat();
        cli_units(size, fps, frames, &args, &[0, 0, 0, 1, 9])
    }

    /// The access units of a raw HEVC stream as x265 makes it by default, open groups of
    /// pictures (an IDR, then CRA pictures each followed by RASL pictures), a group every 30
    /// pictures, or `None` without the CLI or libx265.
    fn hevc_open_units(size: &str, frames: u32) -> Option<Vec<Vec<u8>>> {
        let params = "log-level=error:aud=1:keyint=30:min-keyint=30:scenecut=0:open-gop=1";
        let args = [
            "-c:v",
            "libx265",
            "-preset",
            "ultrafast",
            "-x265-params",
            params,
        ];
        let args = [&args[..], &["-f", "hevc"]].concat();
        cli_units(size, 30, frames, &args, &[0, 0, 0, 1, 0x46, 1])
    }

    /// The access units of a raw stream of `frames` `size` test pictures at `fps`, encoded by
    /// the ffmpeg CLI with `args`, each starting with `delimiter`.
    fn cli_units(
        size: &str,
        fps: u32,
        frames: u32,
        args: &[&str],
        delimiter: &[u8],
    ) -> Option<Vec<Vec<u8>>> {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/tmp");
        std::fs::create_dir_all(&dir).unwrap();
        let file = dir.join(format!(
            "decoder-{size}-{}-{:?}.raw",
            std::process::id(),
            std::thread::current().id()
        ));
        let made = std::process::Command::new("ffmpeg")
            .args(["-loglevel", "error", "-y", "-f", "lavfi", "-i"])
            .arg(format!("testsrc2=s={size}:r={fps}"))
            .args(["-frames:v", &frames.to_string(), "-pix_fmt", "yuv420p"])
            .args(args)
            .arg(&file)
            .status()
            .is_ok_and(|s| s.success());
        let data = std::fs::read(&file).ok();
        let _ = std::fs::remove_file(&file);
        let data = data.filter(|_| made)?;
        let mut starts: Vec<usize> = (0..data.len())
            .filter(|&i| data[i..].starts_with(delimiter))
            .collect();
        starts.push(data.len());
        Some(
            starts
                .windows(2)
                .map(|w| data[w[0]..w[1]].to_vec())
                .collect(),
        )
    }

    /// Collects the frames that are ready as (pts, width).
    fn drain(d: &mut Decoder, out: &mut Vec<(i64, i32)>) {
        let mut buf = vec![0u8; i420_size(3840, 2160)];
        loop {
            match d.receive().unwrap() {
                Received::Format(_) => {}
                Received::Frame { pts_us, .. } => {
                    let Format::Video { width, .. } = d.format() else {
                        panic!("not video");
                    };
                    d.copy(&mut buf).unwrap();
                    out.push((pts_us, width));
                }
                Received::Again | Received::End => break,
            }
        }
    }

    /// Queues `units` (key frames flagged when `flag_keys`) with pts from `pts` on, and
    /// collects the frames that come out.
    fn play(
        d: &mut Decoder,
        units: &[Vec<u8>],
        pts: i64,
        flag_keys: bool,
        out: &mut Vec<(i64, i32)>,
    ) {
        for (i, unit) in units.iter().enumerate() {
            // A key frame's unit carries the SPS (NAL type 7).
            let key = unit.windows(5).any(|w| w == [0, 0, 0, 1, 0x67]);
            let flags = if key && flag_keys { FLAG_KEY } else { 0 };
            while !d.queue(unit, pts + i as i64, flags).unwrap() {
                drain(d, out);
            }
            drain(d, out);
        }
    }

    #[test]
    fn video_threads_follow_the_stream() {
        if api::api().is_none() {
            return;
        }
        let (Some(small), Some(large)) = (
            h264_units("320x240", 30, 10),
            h264_units("3840x2160", 60, 10),
        ) else {
            eprintln!("skipped: no ffmpeg CLI with libx264");
            return;
        };
        assert_eq!((small.len(), large.len()), (10, 10));
        let avc = CODECS.iter().find(|c| c.short == "avc").unwrap();
        let most = threads::MAX.min(threads::cores());
        let end = |d: &mut Decoder, out: &mut Vec<(i64, i32)>| {
            d.queue(&[], 0, FLAG_EOS).unwrap();
            drain(d, out);
        };

        // The first packet sets the threads; larger pictures at a flagged key frame get a
        // new context, and every frame still comes out, in order.
        let mut d = Decoder::new(avc, Params::default(), Vec::new(), None).unwrap();
        let mut out = Vec::new();
        play(&mut d, &small, 0, true, &mut out);
        assert_eq!(d.threads, 1);
        play(&mut d, &large, 10, true, &mut out);
        assert_eq!(d.threads, most);
        end(&mut d, &mut out);
        assert!(d.retiring.is_null());
        let want: Vec<(i64, i32)> = (0..20)
            .map(|i| (i, if i < 10 { 320 } else { 3840 }))
            .collect();
        assert_eq!(out, want);

        // Unflagged key frames keep the context; a stream that starts large has the threads.
        let mut d = Decoder::new(avc, Params::default(), Vec::new(), None).unwrap();
        let mut out = Vec::new();
        play(&mut d, &small, 0, false, &mut out);
        play(&mut d, &large, 10, false, &mut out);
        assert_eq!(d.threads, 1);
        end(&mut d, &mut out);
        assert_eq!(out, want);
        let mut d = Decoder::new(avc, Params::default(), Vec::new(), None).unwrap();
        play(&mut d, &large, 0, false, &mut Vec::new());
        assert_eq!(d.threads, most);
    }

    /// Queues HEVC `units` with their index in decoding order as pts, key frames flagged as
    /// an extractor flags them (every IRAP picture), then the end of the stream; the pts of
    /// the frames in the order they came out.
    fn play_hevc(d: &mut Decoder, units: &[Vec<u8>], mut each: impl FnMut(usize)) -> Vec<i64> {
        let mut out = Vec::new();
        for (i, unit) in units.iter().enumerate() {
            each(i);
            let flags = if access::access("hevc", unit) == Access::None {
                0
            } else {
                FLAG_KEY
            };
            while !d.queue(unit, i as i64, flags).unwrap() {
                drain(d, &mut out);
            }
            drain(d, &mut out);
        }
        d.queue(&[], 0, FLAG_EOS).unwrap();
        drain(d, &mut out);
        out.into_iter().map(|(pts, _)| pts).collect()
    }

    fn hevc() -> &'static Codec {
        CODECS.iter().find(|c| c.short == "hevc").unwrap()
    }

    #[test]
    fn a_context_that_starts_at_a_cra_skips_exactly_its_rasl_pictures() {
        if api::api().is_none() {
            return;
        }
        let Some(units) = hevc_open_units("320x240", 90) else {
            eprintln!("skipped: no ffmpeg CLI with libx265");
            return;
        };
        let cra = units
            .iter()
            .position(|u| access::access("hevc", u) == Access::Open)
            .expect("x265 opens its groups with CRA pictures");
        let rasl: Vec<i64> = (cra + 1..units.len())
            .take_while(|&i| access::skipped_leading("hevc", &units[i]))
            .map(|i| i as i64)
            .collect();
        assert!(!rasl.is_empty(), "x265's CRA has leading pictures");
        let mut d = Decoder::new(hevc(), Params::default(), Vec::new(), None).unwrap();
        let all = play_hevc(&mut d, &units, |_| {});
        assert_eq!(all.len(), units.len());
        // From the CRA on: every picture but its RASL ones, which need the group before.
        let mut d = Decoder::new(hevc(), Params::default(), Vec::new(), None).unwrap();
        let mut from_cra = play_hevc(&mut d, &units[cra..], |_| {});
        for pts in &mut from_cra {
            *pts += cra as i64;
        }
        let want: Vec<i64> = all
            .iter()
            .copied()
            .filter(|&p| p >= cra as i64 && !rasl.contains(&p))
            .collect();
        assert_eq!(from_cra, want);
    }

    /// The API of this machine that decodes `codec`'s stream `units`, if any.
    fn hardware_for(codec: &'static Codec, units: &[Vec<u8>]) -> Option<Family> {
        let api = api::api()?;
        hwdec::FAMILIES.into_iter().find(|&f| {
            hwdec::Open::new(api, codec.ffmpeg, f).is_some() && {
                let mut d = Decoder::hardware_only(codec, f).unwrap();
                play_hevc(&mut d, &units[..30], |_| {}).len() == 30 && d.accel().is_some()
            }
        })
    }

    /// Queues `units` with presentation times `pts` into `d`, which software starts, waiting
    /// before unit `wait` until the GPU's context has caught up; the pts that came out.
    fn play_followed(d: &mut Decoder, units: &[Vec<u8>], pts: &[i64], wait: usize) -> Vec<i64> {
        let mut out = Vec::new();
        for (i, unit) in units.iter().enumerate() {
            if i == wait
                && let Some(p) = d.hw.as_ref().and_then(|hw| hw.prep.as_ref())
            {
                p.wait();
            }
            // No key frame is flagged: apps need not.
            while !d.queue(unit, pts[i], 0).unwrap() {
                drain(d, &mut out);
            }
            drain(d, &mut out);
        }
        out.into_iter().map(|(pts, _)| pts).collect()
    }

    #[test]
    fn the_gpu_takes_over_within_a_group_and_keeps_every_frame() {
        if api::api().is_none() {
            return;
        }
        // One key frame and B-pictures that others refer to: no access point comes again.
        let args = ["-c:v", "libx264", "-preset", "ultrafast", "-g", "9999"];
        let x264 = "aud=1:bframes=3:b-pyramid=normal:b-adapt=0:scenecut=0:ref=3";
        let args = [&args[..], &["-x264-params", x264, "-f", "h264"]].concat();
        let avc = CODECS.iter().find(|c| c.short == "avc").unwrap();
        let streams = [
            (avc, cli_units("640x480", 30, 120, &args, &[0, 0, 0, 1, 9])),
            (hevc(), hevc_open_units("640x480", 120)),
        ];
        for (codec, units) in streams {
            let Some(units) = units else {
                eprintln!("skipped: no ffmpeg CLI with an encoder for {}", codec.mime);
                continue;
            };
            let Some(family) = hardware_for(codec, &units) else {
                eprintln!("skipped: no hardware decoder for {} here", codec.mime);
                continue;
            };
            // The units in the order they are shown give each its presentation time.
            let mut d = Decoder::new(codec, Params::default(), Vec::new(), None).unwrap();
            let shown = play_hevc(&mut d, &units, |_| {});
            assert_eq!(shown.len(), units.len());
            let mut pts = vec![0; units.len()];
            for (at, &unit) in shown.iter().enumerate() {
                pts[unit as usize] = 1000 * at as i64;
            }
            let want: Vec<i64> = (0..units.len() as i64).map(|i| 1000 * i).collect();
            let started = || {
                let hardware = Some((family, true));
                let mut d = Decoder::new(codec, Params::default(), Vec::new(), hardware).unwrap();
                d.software_until();
                d
            };
            // Ready within a group, just before the CRA at 30, at it, among its RASL
            // pictures and after them.
            for wait in [20, 21, 22, 23, 28, 30, 31, 32, 33, 40] {
                let mut d = started();
                let mut got = play_followed(&mut d, &units, &pts, wait);
                d.queue(&[], 0, FLAG_EOS).unwrap();
                let mut rest = Vec::new();
                drain(&mut d, &mut rest);
                got.extend(rest.into_iter().map(|(pts, _)| pts));
                assert_eq!(got, want, "{} ready at {wait}", codec.mime);
                assert_eq!(d.accel(), Some(hwdec::accel(family)));
                let software = d.hw.as_ref().map_or(0, |hw| hw.software);
                assert!(software <= 50, "{software} frames in software");
            }
            // A flush before the GPU takes over: the stream starts again with it.
            let mut d = started();
            play_followed(&mut d, &units[..15], &pts, 99);
            d.hw.as_ref()
                .and_then(|hw| hw.prep.as_ref())
                .map(Preparing::wait);
            d.flush();
            // Its config again keeps the context, as the flush does; other config does not.
            let following = |d: &Decoder| d.hw.as_ref().is_some_and(|hw| hw.prep.is_some());
            d.csd.push(units[0].clone());
            d.reconfigure(&units[0]);
            assert!(following(&d));
            let mut got = play_followed(&mut d, &units, &pts, 99);
            d.queue(&[], 0, FLAG_EOS).unwrap();
            let mut rest = Vec::new();
            drain(&mut d, &mut rest);
            got.extend(rest.into_iter().map(|(pts, _)| pts));
            assert_eq!(got, want, "{} after a flush", codec.mime);
            assert_eq!(d.accel(), Some(hwdec::accel(family)));
            let mut d = started();
            play_followed(&mut d, &units[..1], &pts, 99);
            assert!(following(&d));
            d.reconfigure(&units[0]);
            assert!(!following(&d) && d.csd == [units[0].clone()]);
        }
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
