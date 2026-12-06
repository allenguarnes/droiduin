//! Hardware video decoding through FFmpeg's hwaccels: VA-API and NVIDIA's NVDEC (FFmpeg's
//! `cuda` hwaccel), for H.264, HEVC, VP9 and AV1.
//!
//! - Which decoders exist is proven per host, never assumed: `probe.rs` decodes small streams
//!   with each API and keeps, per codec, the first that gives right pictures and whose frames
//!   a compositor can show as they are (else the first that gives right pictures), with the
//!   picture sizes it reached and how fast ([`Proven`]). The answer lives in the prefix's
//!   codec cache (`encoder_cache.rs`), probed by the helper process with the encoders.
//! - A decoder (`codec.rs`) opens the proven API on the device its encoders share
//!   ([`encoders::hw_device`]); nothing is opened before the first decoder decodes. A decoder
//!   whose hardware context fails here continues in software ([`Open`] is only where to
//!   start).
//! - `frames.rs`: a decoded hardware frame as dmabufs for the compositor, or downloaded.
//! - `vaapi.rs`: the wait a driver needs after each picture so that it loses none.
//!
//! `DROIDUIN_VIDEO_DECODE=software` turns hardware decoding off ([`forced_software`]): no
//! hardware decoder is listed or opened.
//!
//! The order of [`FAMILIES`]: VA-API first (Mesa's and Intel's drivers; on NVIDIA a
//! third-party wrapper over NVDEC), whose frames are dmabufs already; NVDEC last, since its
//! frames can't leave CUDA except by a download. The order decides between APIs that are
//! equal otherwise: one whose frames export as dmabufs goes before one whose frames don't.
//!
//! Vulkan Video is not among them. It decodes all four codecs in the probe's process, but
//! inside an app's process creating FFmpeg's Vulkan device crashed in the Vulkan loader (a
//! call through a null pointer, NVIDIA 5xx driver), which no fallback can catch; and FFmpeg
//! exports its Vulkan frames with no layout (see `frames.rs`), so they would be downloaded
//! anyway.

pub(crate) mod frames;
pub(super) mod probe;
pub(crate) mod vaapi;

use std::{
    ffi::{CStr, c_int},
    fmt::Write as _,
};

use super::{
    api::{Api, Ptr},
    codec::{self, Codec},
    encoder_cache,
    encoders::{self, Family},
};

/// The hardware APIs we decode with, best first.
pub(crate) const FAMILIES: [Family; 2] = [Family::Vaapi, Family::Nvenc];

/// The FFmpeg codecs we decode on hardware: those whose FFmpeg decoder of the same name takes
/// hwaccels.
pub(crate) const CODECS: [&str; 4] = ["h264", "hevc", "vp9", "av1"];

/// The picture sizes the probe tries, in order; a decoder is proven up to the last that
/// decodes.
pub(crate) const LADDER: [(u16, u16); 3] = [(1920, 1080), (3840, 2160), (7680, 4320)];

/// The frame rates a performance point is published at (those of Android's
/// `PerformancePoint` constants).
const RATES: [u32; 10] = [24, 25, 30, 48, 50, 60, 100, 120, 200, 240];

/// `family`'s name as a decoding API, part of our codec name
/// (`c2.droiduin.<type>.<api>.decoder`).
pub(crate) fn accel(family: Family) -> &'static str {
    match family {
        Family::Nvenc => "nvdec",
        f => f.accel().unwrap_or("sw"),
    }
}

/// A picture size the probe decoded on hardware, and the rate it measured decoding it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Class {
    pub(crate) width: u16,
    pub(crate) height: u16,
    /// Frames per second decoding the probe's stream of this size, one decoder alone.
    pub(crate) fps: u32,
}

impl Class {
    /// The frame rate claimed for this size: a quarter of the measured one, rounded down to
    /// one of [`RATES`]; `None` under the lowest. The probe's pictures are flat, and real
    /// video decodes slower: 1.5 times (HEVC) to 3.5 times (H.264) at 1080p on the machine
    /// this was written on, by `probe.rs`'s `decode_throughput`.
    pub(crate) fn rate(&self) -> Option<u32> {
        RATES.iter().rev().copied().find(|&r| r <= self.fps / 4)
    }
}

/// A hardware decoder proven on this host.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(crate) struct Proven {
    pub(crate) codec: &'static Codec,
    pub(crate) family: Family,
    /// Its frames map to dmabufs a compositor can import (`frames::map`); else they reach a
    /// Surface through a download.
    pub(crate) export: bool,
    /// The sizes decoded, ascending; never empty.
    pub(crate) classes: Vec<Class>,
}

impl Proven {
    /// The cache's line for this decoder: `h264 vaapi dmabuf 1920x1080=812 3840x2160=240`
    /// (`copy` for frames that don't export).
    pub(crate) fn to_text(&self) -> String {
        let export = if self.export { "dmabuf" } else { "copy" };
        let mut s = format!(
            "{} {} {export}",
            self.codec.ffmpeg_name(),
            accel(self.family)
        );
        for c in &self.classes {
            let _ = write!(s, " {}x{}={}", c.width, c.height, c.fps);
        }
        s
    }

    /// Parses [`to_text`](Self::to_text); `None` for anything it would not write.
    pub(crate) fn from_text(text: &str) -> Option<Proven> {
        let mut words = text.split(' ');
        let name = words.next()?;
        let codec = codec::CODECS
            .iter()
            .find(|c| c.ffmpeg_name() == name && CODECS.contains(&name))?;
        let api = words.next()?;
        let family = FAMILIES.into_iter().find(|&f| accel(f) == api)?;
        let export = match words.next()? {
            "dmabuf" => true,
            "copy" => false,
            _ => return None,
        };
        let classes = words
            .map(|w| {
                let (size, fps) = w.split_once('=')?;
                let (width, height) = size.split_once('x')?;
                let class = Class {
                    width: width.parse().ok()?,
                    height: height.parse().ok()?,
                    fps: fps.parse().ok()?,
                };
                LADDER
                    .contains(&(class.width, class.height))
                    .then_some(class)
            })
            .collect::<Option<Vec<_>>>()?;
        let ascending = classes.windows(2).all(|w| w[0].width < w[1].width);
        (!classes.is_empty() && ascending).then_some(Proven {
            codec,
            family,
            export,
            classes,
        })
    }
}

/// Whether the user turned hardware decoding off (`DROIDUIN_VIDEO_DECODE=software`).
pub(crate) fn forced_software() -> bool {
    software_value(std::env::var("DROIDUIN_VIDEO_DECODE").ok().as_deref())
}

fn software_value(value: Option<&str>) -> bool {
    value.is_some_and(|v| v.eq_ignore_ascii_case("software"))
}

/// The hardware decoders proven on this host, from the prefix's cache (probed when stale);
/// none without FFmpeg or with hardware decoding turned off.
pub(crate) fn available() -> &'static [Proven] {
    if forced_software() {
        return &[];
    }
    encoder_cache::probed().map_or(&[], |p| &p.decoders)
}

/// The proven hardware decoder for FFmpeg codec `name`.
pub(crate) fn for_codec(name: &str) -> Option<&'static Proven> {
    available().iter().find(|p| p.codec.ffmpeg_name() == name)
}

/// What a codec context needs to decode FFmpeg codec `name` with `family`.
pub(crate) struct Open {
    /// FFmpeg's own decoder of the codec, which takes the hwaccel (`avcodec_find_decoder`
    /// may give another: libdav1d for AV1).
    pub(crate) av_codec: Ptr,
    /// The family's shared device (`AVBufferRef *`, not ours to free).
    pub(crate) device: Ptr,
    /// The pixel format of its frames.
    pub(crate) format: c_int,
}

impl Open {
    /// `None` when this FFmpeg lacks the decoder or the device doesn't open (the device is
    /// made here, the first time a decoder asks).
    pub(crate) fn new(api: &Api, name: &CStr, family: Family) -> Option<Open> {
        let format = match family {
            Family::Vaapi => api.ids.vaapi,
            Family::Nvenc => api.ids.cuda,
            _ => return None,
        };
        // SAFETY: a plain lookup by NUL-terminated name.
        let av_codec = unsafe { (api.avcodec_find_decoder_by_name)(name.as_ptr()) };
        if av_codec.is_null() || format < 0 {
            return None;
        }
        Some(Open {
            av_codec,
            device: encoders::hw_device(family)?,
            format,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn proven(name: &str, family: Family, classes: &[(u16, u16, u32)]) -> Proven {
        Proven {
            codec: codec::CODECS
                .iter()
                .find(|c| c.ffmpeg_name() == name)
                .unwrap(),
            family,
            export: family == Family::Vaapi,
            classes: classes
                .iter()
                .map(|&(width, height, fps)| Class { width, height, fps })
                .collect(),
        }
    }

    #[test]
    fn the_cache_line_reads_back() {
        let p = proven(
            "hevc",
            Family::Nvenc,
            &[(1920, 1080, 812), (3840, 2160, 240)],
        );
        assert_eq!(p.to_text(), "hevc nvdec copy 1920x1080=812 3840x2160=240");
        let v = proven("vp9", Family::Vaapi, &[(1920, 1080, 500)]);
        assert_eq!(v.to_text(), "vp9 vaapi dmabuf 1920x1080=500");
        assert_eq!(Proven::from_text(&v.to_text()), Some(v));
        assert_eq!(Proven::from_text(&p.to_text()), Some(p.clone()));
        for bad in [
            "",
            "hevc",
            "hevc nvdec",
            "hevc nvdec copy",
            "hevc vaapi 1920x1080=812",
            "hevc vaapi fast 1920x1080=812",
            "hevc vulkan copy 1920x1080=812",
            "hevc nvenc copy 1920x1080=812",
            "aac vaapi copy 1920x1080=812",
            "theora vaapi copy 1920x1080=812",
            "hevc vaapi copy 1920x1080",
            "hevc vaapi copy 1920x1081=5",
            "hevc vaapi copy 3840x2160=5 1920x1080=9",
            "hevc vaapi copy 1920x1080=fast",
        ] {
            assert_eq!(Proven::from_text(bad), None, "{bad:?}");
        }
    }

    #[test]
    fn every_api_has_its_own_name() {
        let names: Vec<_> = FAMILIES.into_iter().map(accel).collect();
        assert_eq!(names, ["vaapi", "nvdec"]);
    }

    #[test]
    fn the_claimed_rate_is_a_quarter_of_the_measured_one_at_a_standard_rate() {
        let rate = |fps| {
            Class {
                width: 1920,
                height: 1080,
                fps,
            }
            .rate()
        };
        assert_eq!(rate(95), None);
        assert_eq!(rate(96), Some(24));
        assert_eq!(rate(239), Some(50));
        assert_eq!(rate(240), Some(60));
        assert_eq!(rate(959), Some(200));
        assert_eq!(rate(5000), Some(240));
    }

    #[test]
    fn only_the_word_software_turns_hardware_off() {
        assert!(software_value(Some("software")));
        assert!(software_value(Some("Software")));
        for v in [None, Some(""), Some("0"), Some("auto"), Some("hardware")] {
            assert!(!software_value(v), "{v:?}");
        }
    }
}
