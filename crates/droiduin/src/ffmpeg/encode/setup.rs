//! Opening an encoder from an Android configuration: the MediaFormat keys (size, frame rate,
//! key-frame interval, bitrate mode and quality, profile and level, sample rate and channels)
//! as codec parameters and per-family options (speed presets for real time, rate control),
//! VA-API frames, and, once open, the csd and the input frame.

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
            // Baseline and constrained baseline: x264's baseline is constrained.
            0x1 | 0x10000 => Some(66),
            0x2 => Some(77),
            0x8 | 0x80000 => Some(100),
            _ => None,
        },
        "video/hevc" => (profile == 0x1).then_some(1),
        "video/x-vnd.on2.vp8" => (profile == 0x1).then_some(ANY),
        "video/x-vnd.on2.vp9" => (profile == 0x1).then_some(0),
        "video/av01" => (profile == 0x1).then_some(0),
        "audio/mp4a-latm" => match profile {
            2 => Some(1),
            5 if family == Family::FdkAac => Some(4),
            29 if family == Family::FdkAac => Some(28),
            _ => None,
        },
        _ => Some(ANY),
    }
}

/// H.264 `level_idc` for Android's AVC level constant (0: the encoder's choice).
fn avc_level(level: i32) -> c_int {
    const IDC: [c_int; 20] = [
        10, 9, 11, 12, 13, 20, 21, 22, 30, 31, 32, 40, 41, 42, 50, 51, 52, 60, 61, 62,
    ];
    if level <= 0 || level.count_ones() != 1 {
        return -99;
    }
    IDC.get(level.trailing_zeros() as usize)
        .copied()
        .unwrap_or(-99)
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
        if video && (config.width < 2 || config.height < 2) {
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
            nv12: backend.family == Family::Vaapi,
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
            layout::set::<c_int>(p, par::PROFILE, profile);
            layout::set::<i64>(p, par::BIT_RATE, if mode == MODE_CQ { 0 } else { bitrate });
            if video {
                let fmt = if fam == Family::Vaapi {
                    api.ids.vaapi
                } else {
                    api.ids.yuv420p
                };
                layout::set::<c_int>(p, par::FORMAT, fmt);
                layout::set::<c_int>(p, par::WIDTH, config.width);
                layout::set::<c_int>(p, par::HEIGHT, config.height);
                let rate = api::Rational {
                    num: (fps * 1000.0).round() as c_int,
                    den: 1000,
                };
                layout::set(p, par::FRAMERATE, rate);
                if self.backend.mime == "video/avc" {
                    layout::set::<c_int>(p, par::LEVEL, avc_level(config.level));
                } else {
                    layout::set::<c_int>(p, par::LEVEL, -99);
                }
            } else {
                let kind = sample_kind(fam);
                layout::set::<c_int>(p, par::FORMAT, api.ids.sample[kind]);
                layout::set::<c_int>(p, par::SAMPLE_RATE, config.rate);
                layout::set::<c_int>(p, par::LEVEL, -99);
                let l = p.byte_add(par::CH_LAYOUT).cast::<ChannelLayout>();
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
            if fam != Family::Vaapi {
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
            Family::Opus => {
                self.opt("strict", "experimental");
            }
            _ => {}
        }
        self.rate_control(mode, bitrate, config.quality);
        if fam == Family::Vaapi {
            self.vaapi_frames(config)?;
        }
        Ok(())
    }

    /// Bitrate mode options per family (the mode is one the backend lists).
    fn rate_control(&self, mode: i32, bitrate: i64, quality: i32) {
        let fam = self.backend.family;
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
                Family::LibOpus => {
                    self.opt("vbr", "off");
                }
                _ => {}
            },
            _ => {
                if fam == Family::Vaapi {
                    self.opt("rc_mode", "VBR");
                }
            }
        }
    }

    /// VA-API: a frames context of NV12 surfaces on the shared device.
    fn vaapi_frames(&mut self, config: &Config) -> Result<(), String> {
        let api = self.api;
        let dev = encoders::vaapi_device().ok_or("no VA-API device")?;
        // SAFETY: a frames context allocated on a live device, its fields per `layout`; the
        // codec context takes its own reference.
        unsafe {
            self.hw_frames = (api.av_hwframe_ctx_alloc)(dev);
            if self.hw_frames.is_null() {
                return Err("out of memory".into());
            }
            let fc: Ptr = layout::get(self.hw_frames, layout::buffer::DATA);
            layout::set::<c_int>(fc, hwframes::FORMAT, api.ids.vaapi);
            layout::set::<c_int>(fc, hwframes::SW_FORMAT, api.ids.nv12);
            layout::set::<c_int>(fc, hwframes::WIDTH, config.width);
            layout::set::<c_int>(fc, hwframes::HEIGHT, config.height);
            layout::set::<c_int>(fc, hwframes::INITIAL_POOL_SIZE, 16);
            self.check((api.av_hwframe_ctx_init)(self.hw_frames))?;
            let r = (api.av_buffer_ref)(self.hw_frames);
            if r.is_null() {
                return Err("out of memory".into());
            }
            layout::set(self.ctx, layout::ctx::HW_FRAMES_CTX, r);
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
            let frame_size: c_int = layout::get(p, par::FRAME_SIZE);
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
        assert_eq!(ffmpeg_profile("audio/mp4a-latm", 5, Family::Aac), None);
        assert_eq!(ffmpeg_profile("audio/opus", 0, Family::LibOpus), Some(-99));
        // AVCLevel31 = 0x200, AVCLevel1b = 0x2.
        assert_eq!(avc_level(0x200), 31);
        assert_eq!(avc_level(0x2), 9);
        assert_eq!(avc_level(0), -99);
    }
}
