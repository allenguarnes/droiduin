//! Opening an encoder from an Android configuration: the MediaFormat keys (size, frame rate,
//! key-frame interval, bitrate mode and quality, profile and level, sample rate and channels)
//! as codec parameters and per-family options (speed presets for real time, rate control),
//! a hardware device's frames pool (Vulkan Video, VA-API, QSV), and, once open, the csd and
//! the input frame.
//!
//! NVENC takes the system-memory input frame itself (NV12 when it lists it, which it uploads
//! once per frame); the frame-pool families get one upload per frame into a pooled surface.

use std::ffi::{CString, c_int};

use super::{Encoder, Held, Layout, Pcm};
use crate::ffmpeg::{
    api::{self, ChannelLayout, Ptr},
    codec, csd,
    encoders::{self, Backend, CBR, CBR_FD, CQ, Family, VBR},
    layout::{self, frame, hwframes, par},
};

/// `MediaCodecInfo.EncoderCapabilities` bitrate modes.
const MODE_CQ: i32 = 0;
const MODE_VBR: i32 = 1;
const MODE_CBR: i32 = 2;
const MODE_CBR_FD: i32 = 3;

/// What the app configured (MediaFormat keys).
#[derive(Clone, Debug)]
pub(crate) struct Config {
    pub(crate) width: i32,
    pub(crate) height: i32,
    /// Input buffer layout; `None`: frames come only from an input Surface.
    pub(crate) layout: Option<Layout>,
    pub(crate) fps: f32,
    /// Seconds between key frames: 0 makes every frame one, negative only the first.
    pub(crate) key_interval: f32,
    pub(crate) bitrate: i64,
    /// A `MediaCodecInfo.EncoderCapabilities` bitrate mode, or -1 for the encoder's default.
    pub(crate) mode: i32,
    /// Constant-quality target, 0-100 (higher is better); -1 for the default.
    pub(crate) quality: i32,
    /// Android profile and level constants (0: the encoder's choice).
    pub(crate) profile: i32,
    pub(crate) level: i32,
    pub(crate) rate: i32,
    pub(crate) channels: i32,
    /// Float PCM input rather than 16-bit.
    pub(crate) float: bool,
    /// `KEY_PRIORITY`: 0 real time, 1 best effort, -1 unset (real time).
    pub(crate) priority: i32,
    /// `KEY_LOW_LATENCY`.
    pub(crate) low_latency: bool,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            width: 0,
            height: 0,
            layout: None,
            fps: 30.0,
            key_interval: 1.0,
            bitrate: 0,
            mode: -1,
            quality: -1,
            profile: 0,
            level: 0,
            rate: 0,
            channels: 0,
            float: false,
            priority: -1,
            low_latency: false,
        }
    }
}

/// FFmpeg's profile for Android's `profile` of `mime`, `None` if the encoders can't make it,
/// `Some(-99)` (`AV_PROFILE_UNKNOWN`) for "any".
fn ffmpeg_profile(mime: &str, profile: i32, family: Family) -> Option<c_int> {
    const ANY: c_int = -99;
    if profile == 0 {
        return Some(ANY);
    }
    match mime {
        "video/avc" => match profile {
            // Baseline and constrained baseline: x264's baseline is constrained; the hardware
            // APIs name constrained baseline (66 with constraint_set1).
            0x1 | 0x10000 if family.uploads() => Some(578),
            0x1 | 0x10000 => Some(66),
            0x2 => Some(77),
            0x8 | 0x80000 => Some(100),
            _ => None,
        },
        "video/hevc" => (profile == 0x1).then_some(1),
        "video/x-vnd.on2.vp8" => (profile == 0x1).then_some(ANY),
        "video/x-vnd.on2.vp9" => (profile == 0x1).then_some(0),
        "video/av01" => (profile == 0x1).then_some(0),
        // Like AOSP's c2.android.aac.encoder, which takes any profile and encodes LC for
        // one it can't make (Main, LTP, ...): LC for whatever the encoder lacks.
        "audio/mp4a-latm" => Some(match (profile, family) {
            (5, Family::FdkAac) => 4,
            (29, Family::FdkAac) => 28,
            _ => 1,
        }),
        _ => Some(ANY),
    }
}

/// H.264 levels in the order of Android's `AVCLevel*` bits (1, 1b, 1.1 ... 6.2): `level_idc`,
/// macroblocks per second, macroblocks per frame and kbit/s (H.264 Table A-1).
pub(crate) const AVC_LEVELS: [(c_int, u64, u64, u64); 20] = [
    (10, 1_485, 99, 64),
    (9, 1_485, 99, 128),
    (11, 3_000, 396, 192),
    (12, 6_000, 396, 384),
    (13, 11_880, 396, 768),
    (20, 11_880, 396, 2_000),
    (21, 19_800, 792, 4_000),
    (22, 20_250, 1_620, 4_000),
    (30, 40_500, 1_620, 10_000),
    (31, 108_000, 3_600, 14_000),
    (32, 216_000, 5_120, 20_000),
    (40, 245_760, 8_192, 20_000),
    (41, 245_760, 8_192, 50_000),
    (42, 522_240, 8_704, 50_000),
    (50, 589_824, 22_080, 135_000),
    (51, 983_040, 36_864, 240_000),
    (52, 2_073_600, 36_864, 240_000),
    (60, 4_177_920, 139_264, 240_000),
    (61, 8_355_840, 139_264, 480_000),
    (62, 16_711_680, 139_264, 800_000),
];

/// H.264 `level_idc` for the config's Android AVC level constant (-99, the encoder's choice,
/// when unset). A level too low for the size, frame rate or bitrate is raised to the lowest
/// that fits, as Android's encoders do: hardware encoders (NVENC, VA-API) refuse to open
/// otherwise.
fn avc_level(config: &Config) -> c_int {
    let level = config.level;
    if level <= 0 || level.count_ones() != 1 {
        return -99;
    }
    let asked = level.trailing_zeros() as usize;
    let mbs = |side: i32| (side.max(0) as u64).div_ceil(16);
    let (w, h) = (mbs(config.width), mbs(config.height));
    let fs = w * h;
    let mbps = (fs as f64 * f64::from(config.fps.max(1.0))).ceil() as u64;
    let kbps = config.bitrate.max(0) as u64 / 1000;
    let fits = |&(_, max_mbps, max_fs, max_br): &(c_int, u64, u64, u64)| {
        mbps <= max_mbps && fs <= max_fs && w.max(h).pow(2) <= 8 * max_fs && kbps <= max_br
    };
    let least = AVC_LEVELS
        .iter()
        .position(fits)
        .unwrap_or(AVC_LEVELS.len() - 1);
    AVC_LEVELS.get(asked.max(least)).map_or(-99, |l| l.0)
}

impl Encoder {
    /// Opens `backend` for `config`. Errors name the rejected setting or FFmpeg's reason.
    pub(crate) fn new(backend: &'static Backend, config: &Config) -> Result<Self, String> {
        let api = api::api().ok_or("FFmpeg is not available")?;
        let codec = codec::CODECS
            .iter()
            .find(|c| c.mime == backend.mime)
            .and_then(|c| c.ffmpeg.to_str().ok())
            .ok_or("no codec id")?;
        let id = api
            .codec_id(&CString::new(codec).map_err(|e| e.to_string())?)
            .ok_or("no codec id")?;
        // SAFETY: a plain lookup.
        let av_codec = unsafe { (api.avcodec_find_encoder_by_name)(backend.ffmpeg.as_ptr()) };
        if av_codec.is_null() {
            return Err(format!(
                "no FFmpeg encoder {}",
                backend.ffmpeg.to_string_lossy()
            ));
        }
        let video = backend.is_video();
        let [min_w, min_h] = backend.min.map(i32::from);
        let max = i32::from(backend.max);
        if video
            && (config.width < min_w.max(2)
                || config.height < min_h.max(2)
                || config.width > max
                || config.height > max)
        {
            return Err(format!("bad size {}x{}", config.width, config.height));
        }
        if !video && (config.rate <= 0 || !(1..=8).contains(&config.channels)) {
            return Err(format!(
                "bad audio format {} Hz x {}",
                config.rate, config.channels
            ));
        }
        let profile = ffmpeg_profile(backend.mime, config.profile, backend.family)
            .ok_or_else(|| format!("unsupported profile {}", config.profile))?;
        let mode = match config.mode {
            -1 if video => MODE_VBR,
            -1 => MODE_CBR,
            m => m,
        };
        let bit = match mode {
            MODE_CQ => CQ,
            MODE_VBR => VBR,
            MODE_CBR => CBR,
            MODE_CBR_FD => CBR_FD,
            _ => 0,
        };
        if backend.modes & bit == 0 {
            return Err(format!("unsupported bitrate mode {mode}"));
        }
        // SAFETY: allocations, checked below; freed in Drop.
        let (ctx, frame, pkt) = unsafe {
            (
                (api.avcodec_alloc_context3)(av_codec),
                (api.av_frame_alloc)(),
                (api.av_packet_alloc)(),
            )
        };
        let mut enc = Self {
            api,
            backend,
            codec,
            ctx,
            frame,
            pkt,
            hw_frames: std::ptr::null_mut(),
            hw_frame: std::ptr::null_mut(),
            width: config.width.max(0) as usize,
            height: config.height.max(0) as usize,
            layout: config.layout,
            nv12: video && input_format(api, backend, av_codec) == api.ids.nv12,
            pcm: None,
            csd: Vec::new(),
            config: Vec::new(),
            format_sent: false,
            config_sent: false,
            held: Held::None,
            last_pts: i64::MIN,
            force_key: false,
            surface_pending: None,
            eos: false,
            eos_sent: false,
            shift: None,
        };
        if ctx.is_null() || frame.is_null() || pkt.is_null() {
            return Err("out of memory".into());
        }
        enc.configure(id, config, profile, mode)?;
        // SAFETY: a configured context of this codec.
        let ret = unsafe { (api.avcodec_open2)(ctx, av_codec, std::ptr::null_mut()) };
        enc.check(ret)?;
        enc.after_open(config)?;
        Ok(enc)
    }

    /// Sets the context up from `config` before opening.
    fn configure(
        &mut self,
        id: c_int,
        config: &Config,
        profile: c_int,
        mode: i32,
    ) -> Result<(), String> {
        let api = self.api;
        let video = self.backend.is_video();
        let fam = self.backend.family;
        let bitrate = if config.bitrate > 0 {
            config.bitrate
        } else if video {
            // About 0.1 bit per pixel at the frame rate.
            (config.width as f32 * config.height as f32 * config.fps.max(1.0) / 10.0) as i64
        } else {
            64_000
        };
        let fps = if config.fps > 0.0 { config.fps } else { 30.0 };
        // SAFETY: fresh parameters filled per `layout`, copied into the fresh context.
        unsafe {
            let mut p = (api.avcodec_parameters_alloc)();
            if p.is_null() {
                return Err("out of memory".into());
            }
            layout::set::<c_int>(p, par::CODEC_TYPE, if video { 0 } else { 1 });
            layout::set::<c_int>(p, par::CODEC_ID, id);
            layout::set::<c_int>(p, par::profile(api.major), profile);
            layout::set::<i64>(
                p,
                par::bit_rate(api.major),
                if mode == MODE_CQ { 0 } else { bitrate },
            );
            if video {
                let fmt = match fam {
                    Family::Vaapi => api.ids.vaapi,
                    Family::Vulkan => api.ids.vulkan,
                    Family::Qsv => api.ids.qsv,
                    _ if self.nv12 => api.ids.nv12,
                    _ => api.ids.yuv420p,
                };
                layout::set::<c_int>(p, par::format(api.major), fmt);
                layout::set::<c_int>(p, par::width(api.major), config.width);
                layout::set::<c_int>(p, par::height(api.major), config.height);
                let rate = api::Rational {
                    num: (fps * 1000.0).round() as c_int,
                    den: 1000,
                };
                layout::set(p, par::framerate(api.major), rate);
                if self.backend.mime == "video/avc" {
                    layout::set::<c_int>(p, par::level(api.major), avc_level(config));
                } else {
                    layout::set::<c_int>(p, par::level(api.major), -99);
                }
            } else {
                let kind = sample_kind(fam);
                layout::set::<c_int>(p, par::format(api.major), api.ids.sample[kind]);
                layout::set::<c_int>(p, par::sample_rate(api.major), config.rate);
                layout::set::<c_int>(p, par::level(api.major), -99);
                let l = p
                    .byte_add(par::ch_layout(api.major))
                    .cast::<ChannelLayout>();
                (api.av_channel_layout_default)(l, config.channels);
            }
            let ret = (api.avcodec_parameters_to_context)(self.ctx, p);
            (api.avcodec_parameters_free)(&mut p);
            self.check(ret)?;
        }
        let time_base = if video {
            "1/1000000".to_owned()
        } else {
            format!("1/{}", config.rate)
        };
        self.opt("time_base", &time_base);
        self.opt("flags", "+global_header");
        if video {
            let gop = if config.key_interval == 0.0 {
                1
            } else if config.key_interval < 0.0 {
                i32::MAX
            } else {
                ((config.key_interval * fps).round() as i32).max(1)
            };
            self.opt("g", &gop.to_string());
            self.opt("bf", "0");
            if config.layout.is_none() {
                // Surface frames are converted here, with BT.601 limited range.
                for key in ["colorspace", "color_primaries", "color_trc"] {
                    self.opt(key, "smpte170m");
                }
                self.opt("color_range", "tv");
            }
            if !self.backend.is_hardware() {
                self.opt("threads", "0");
            }
        }
        match fam {
            Family::X264 => {
                self.opt("preset", "veryfast");
                self.opt("tune", "zerolatency");
                self.opt("forced-idr", "1");
            }
            Family::X265 => {
                self.opt("preset", "veryfast");
                self.opt("tune", "zerolatency");
                self.opt("x265-params", "log-level=error");
                self.opt("forced-idr", "1");
            }
            Family::Vpx => {
                self.opt("deadline", "realtime");
                self.opt("cpu-used", "8");
                self.opt("lag-in-frames", "0");
                self.opt("row-mt", "1");
            }
            Family::Aom => {
                self.opt("usage", "realtime");
                self.opt("cpu-used", "8");
                self.opt("lag-in-frames", "0");
                self.opt("row-mt", "1");
            }
            Family::Svt => {
                self.opt("preset", "10");
            }
            Family::Nvenc => self.nvenc(config, profile),
            Family::Vulkan => {
                self.opt("tune", tune(config).1);
                self.opt("async_depth", "1");
            }
            Family::Vaapi => {
                self.opt("async_depth", "1");
            }
            Family::Qsv => {
                self.opt("preset", "veryfast");
                self.opt("async_depth", "1");
                self.opt("forced_idr", "1");
            }
            Family::Opus => {
                self.opt("strict", "experimental");
            }
            _ => {}
        }
        self.rate_control(mode, bitrate, config.quality);
        if fam.uploads() {
            self.hw_frames(config)?;
        }
        Ok(())
    }

    /// NVENC: preset and tuning by priority and latency; no frame delay, forced key frames as
    /// IDRs; the profile and level as its own options (it ignores the context's).
    fn nvenc(&self, config: &Config, profile: c_int) {
        let (preset, tune) = tune(config);
        self.opt("preset", preset);
        self.opt("tune", tune);
        self.opt("zerolatency", "1");
        self.opt("delay", "0");
        self.opt("forced-idr", "1");
        let name = match (self.backend.mime, profile) {
            ("video/avc", 66) => "baseline",
            ("video/avc", 77) => "main",
            ("video/avc", 100) => "high",
            ("video/hevc" | "video/av01", 0 | 1) => "main",
            _ => "",
        };
        if !name.is_empty() {
            self.opt("profile", name);
        }
        let level = avc_level(config);
        if self.backend.mime == "video/avc" && level > 0 {
            self.opt("level", &level.to_string());
        }
    }

    /// Bitrate mode options per family (the mode is one the backend lists).
    fn rate_control(&self, mode: i32, bitrate: i64, quality: i32) {
        let fam = self.backend.family;
        let av1 = self.backend.mime == "video/av01";
        let b = bitrate.to_string();
        let q = if quality < 0 { 80 } else { quality.min(100) };
        // Quality 0-100 onto a quantizer scale 0-`max` (lower is better).
        let qp = |max: i32| (max - q * max / 100).to_string();
        match mode {
            MODE_CQ => match fam {
                Family::X264 | Family::X265 => {
                    self.opt("crf", &qp(51));
                }
                Family::Vpx | Family::Aom | Family::Svt => {
                    self.opt("crf", &qp(63));
                    self.opt("b", "0");
                }
                Family::Vaapi => {
                    self.opt("rc_mode", "CQP");
                    self.opt("qp", &qp(51));
                }
                Family::Vulkan => {
                    self.opt("rc_mode", "cqp");
                    self.opt("qp", &qp(if av1 { 255 } else { 51 }));
                }
                Family::Nvenc => {
                    self.opt("rc", "constqp");
                    self.opt("qp", &qp(if av1 { 255 } else { 51 }));
                }
                _ => {}
            },
            MODE_CBR | MODE_CBR_FD => match fam {
                Family::Vpx | Family::Aom => {
                    self.opt("minrate", &b);
                    self.opt("maxrate", &b);
                }
                Family::X264 | Family::X265 | Family::OpenH264 => {
                    self.opt("maxrate", &b);
                    self.opt("bufsize", &b);
                }
                Family::Vaapi => {
                    self.opt("rc_mode", "CBR");
                }
                Family::Vulkan => {
                    self.opt("rc_mode", "cbr");
                }
                Family::Nvenc => {
                    self.opt("rc", "cbr");
                }
                Family::Qsv => {
                    self.opt("maxrate", &b);
                }
                Family::LibOpus => {
                    self.opt("vbr", "off");
                }
                _ => {}
            },
            _ => match fam {
                Family::Vaapi => {
                    self.opt("rc_mode", "VBR");
                }
                Family::Vulkan => {
                    self.opt("rc_mode", "vbr");
                }
                Family::Nvenc => {
                    self.opt("rc", "vbr");
                }
                _ => {}
            },
        }
    }

    /// A frames pool of NV12 surfaces on the family's shared device (Vulkan Video, VA-API,
    /// QSV). QSV needs a fixed pool; Vulkan and VA-API grow theirs, from a few surfaces.
    fn hw_frames(&mut self, config: &Config) -> Result<(), String> {
        let api = self.api;
        let fam = self.backend.family;
        let dev = encoders::hw_device(fam).ok_or("no hardware device")?;
        let (format, pool) = match fam {
            Family::Vulkan => (api.ids.vulkan, 0),
            Family::Qsv => (api.ids.qsv, 16),
            _ => (api.ids.vaapi, 16),
        };
        // SAFETY: a frames context allocated on a live device, its fields per `layout`; the
        // codec context takes its own reference.
        unsafe {
            self.hw_frames = (api.av_hwframe_ctx_alloc)(dev);
            if self.hw_frames.is_null() {
                return Err("out of memory".into());
            }
            let fc: Ptr = layout::get(self.hw_frames, layout::buffer::DATA);
            layout::set::<c_int>(fc, hwframes::format(api.major), format);
            layout::set::<c_int>(fc, hwframes::sw_format(api.major), api.ids.nv12);
            layout::set::<c_int>(fc, hwframes::width(api.major), config.width);
            layout::set::<c_int>(fc, hwframes::height(api.major), config.height);
            layout::set::<c_int>(fc, hwframes::initial_pool_size(api.major), pool);
            self.check((api.av_hwframe_ctx_init)(self.hw_frames))?;
            let r = (api.av_buffer_ref)(self.hw_frames);
            if r.is_null() {
                return Err("out of memory".into());
            }
            layout::set(self.ctx, layout::ctx::hw_frames_ctx(api.major), r);
            self.hw_frame = (api.av_frame_alloc)();
            if self.hw_frame.is_null() {
                return Err("out of memory".into());
            }
        }
        Ok(())
    }

    /// Reads the csd and sets up the input frame once the codec is open.
    fn after_open(&mut self, config: &Config) -> Result<(), String> {
        let api = self.api;
        let major = api.major;
        // SAFETY: an open context; parameters and frame fields per `layout`.
        unsafe {
            let mut p = (api.avcodec_parameters_alloc)();
            if p.is_null() {
                return Err("out of memory".into());
            }
            let ret = (api.avcodec_parameters_from_context)(p, self.ctx);
            let extra: *const u8 = layout::get(p, par::EXTRADATA);
            let len: c_int = layout::get(p, par::EXTRADATA_SIZE);
            let frame_size: c_int = layout::get(p, par::frame_size(api.major));
            if ret >= 0 && !extra.is_null() && len > 0 {
                let extra = std::slice::from_raw_parts(extra, len as usize);
                self.csd = csd::from_encoder(self.codec, extra);
            }
            (api.avcodec_parameters_free)(&mut p);
            self.check(ret)?;
            self.config = csd::config_buffer(self.codec, &self.csd);

            let f = self.frame;
            if self.backend.is_video() {
                let fmt = if self.nv12 {
                    api.ids.nv12
                } else {
                    api.ids.yuv420p
                };
                layout::set::<c_int>(f, frame::WIDTH, config.width);
                layout::set::<c_int>(f, frame::HEIGHT, config.height);
                layout::set::<c_int>(f, frame::FORMAT, fmt);
            } else {
                let kind = sample_kind(self.backend.family);
                let frame_size = if frame_size > 0 { frame_size } else { 1024 };
                layout::set::<c_int>(f, frame::NB_SAMPLES, frame_size);
                layout::set::<c_int>(f, frame::FORMAT, api.ids.sample[kind]);
                let l = f.byte_add(frame::ch_layout(major)).cast::<ChannelLayout>();
                (api.av_channel_layout_default)(l, config.channels);
                self.pcm = Some(Pcm {
                    channels: config.channels as usize,
                    float_in: config.float,
                    frame_size: frame_size as usize,
                    kind,
                    fifo: Vec::with_capacity(frame_size as usize * 8 * 4 * 4),
                    start: 0,
                    next: 0,
                    first_us: None,
                    rate: config.rate,
                });
            }
            self.check((api.av_frame_get_buffer)(f, 0))?;
        }
        Ok(())
    }
}

/// The software frame's pixel format for `backend` (`av_codec` its `AVCodec`): NV12 for the
/// frame pools and for NVENC when it lists NV12 (its native layout), else yuv420p.
fn input_format(api: &api::Api, backend: &Backend, av_codec: Ptr) -> c_int {
    let nv12 = api.ids.nv12;
    match backend.family {
        f if f.uploads() => nv12,
        Family::Nvenc
            if api
                .pixel_formats(av_codec)
                .is_some_and(|l| l.contains(&nv12)) =>
        {
            nv12
        }
        _ => api.ids.yuv420p,
    }
}

/// NVENC preset and the tuning NVENC and Vulkan Video share, for `config`: ultra-low latency
/// when asked, quality for best-effort (offline) encodes, else low latency at a middle preset.
fn tune(config: &Config) -> (&'static str, &'static str) {
    if config.low_latency {
        ("p1", "ull")
    } else if config.priority == 1 {
        ("p5", "hq")
    } else {
        ("p3", "ll")
    }
}

/// The sample format (index into `api::SAMPLE_NAMES`) a family's encoder takes.
fn sample_kind(family: Family) -> usize {
    match family {
        Family::Amr | Family::FdkAac | Family::LibOpus => 1, // s16
        _ => 8,                                              // fltp
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn android_profiles_and_levels_map() {
        assert_eq!(ffmpeg_profile("video/avc", 0x10000, Family::X264), Some(66));
        assert_eq!(ffmpeg_profile("video/avc", 0x8, Family::X264), Some(100));
        assert_eq!(ffmpeg_profile("video/avc", 0x20, Family::X264), None);
        assert_eq!(ffmpeg_profile("video/hevc", 0x2, Family::X265), None);
        assert_eq!(ffmpeg_profile("audio/mp4a-latm", 2, Family::Aac), Some(1));
        assert_eq!(ffmpeg_profile("audio/mp4a-latm", 5, Family::Aac), Some(1));
        assert_eq!(
            ffmpeg_profile("audio/mp4a-latm", 5, Family::FdkAac),
            Some(4)
        );
        // AACObjectMain, which Instagram asks for: LC, as on Android.
        assert_eq!(ffmpeg_profile("audio/mp4a-latm", 1, Family::Aac), Some(1));
        assert_eq!(ffmpeg_profile("audio/opus", 0, Family::LibOpus), Some(-99));
        let avc = |level, width, height, bitrate| {
            avc_level(&Config {
                level,
                width,
                height,
                bitrate,
                ..Config::default()
            })
        };
        // AVCLevel31 = 0x200, AVCLevel1b = 0x2, at sizes and rates they allow.
        assert_eq!(avc(0x200, 320, 240, 0), 31);
        assert_eq!(avc(0x2, 128, 96, 0), 9);
        assert_eq!(avc(0, 320, 240, 0), -99);
        // AVCLevel3 (0x100) for 720x1280 at 30 fps, as a camera app asks: raised to 3.1, and
        // to 3.2 for 16 Mbit/s; 1080x1920 needs 4.
        assert_eq!(avc(0x100, 720, 1280, 3_000_000), 31);
        assert_eq!(avc(0x100, 720, 1280, 16_000_000), 32);
        assert_eq!(avc(0x100, 1080, 1920, 0), 40);
    }
}
