//! The encoders behind `MediaCodecList`: for each Android type, the FFmpeg encoders that can
//! back it, hardware (VA-API) first, then software in order of preference. [`probe`] keeps
//! the first hardware and the first software encoder of each type that opens at a small size,
//! so the list shows only encoders that work on this machine. The types are probed in
//! parallel; within one, a candidate is opened only when the ones before it failed (some print
//! to stderr when they open). [`available`] takes the result from the prefix's cache
//! (`encoder_cache.rs`), probing only when the machine's configuration changed.

use std::{ffi::CStr, sync::OnceLock};

use super::{
    api::{self, Api, Ptr},
    encode::{Config, Encoder},
    encoder_cache,
    pixels::Layout,
};

/// How an encoder family takes input and rate control (see `encode.rs`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Family {
    X264,
    OpenH264,
    X265,
    Vpx,
    Aom,
    Svt,
    Vaapi,
    Aac,
    FdkAac,
    LibOpus,
    Opus,
    Amr,
}

/// `MediaCodecInfo.EncoderCapabilities` bitrate modes, one bit each.
pub(crate) const CQ: u8 = 1;
pub(crate) const VBR: u8 = 2;
pub(crate) const CBR: u8 = 4;
pub(crate) const CBR_FD: u8 = 8;

/// An FFmpeg encoder for an Android type.
pub(crate) struct Backend {
    pub(crate) mime: &'static str,
    /// Our codec name is `c2.droiduin.<short>.encoder` (software) or
    /// `c2.droiduin.<short>.vaapi.encoder` (hardware).
    pub(crate) short: &'static str,
    /// FFmpeg's encoder name.
    pub(crate) ffmpeg: &'static CStr,
    pub(crate) family: Family,
    /// Supported bitrate modes ([`CQ`], [`VBR`], [`CBR`], [`CBR_FD`]).
    pub(crate) modes: u8,
}

impl Backend {
    pub(crate) fn is_video(&self) -> bool {
        self.mime.starts_with("video/")
    }

    pub(crate) fn is_hardware(&self) -> bool {
        self.family == Family::Vaapi
    }
}

const fn b(
    mime: &'static str,
    short: &'static str,
    ffmpeg: &'static CStr,
    family: Family,
    modes: u8,
) -> Backend {
    Backend {
        mime,
        short,
        ffmpeg,
        family,
        modes,
    }
}

const ALL: u8 = CQ | VBR | CBR | CBR_FD;
const HW: u8 = CQ | VBR | CBR;

/// Every encoder we try, by type, best first.
pub(crate) const BACKENDS: &[Backend] = &[
    b("video/avc", "avc", c"h264_vaapi", Family::Vaapi, HW),
    b("video/avc", "avc", c"libx264", Family::X264, ALL),
    b(
        "video/avc",
        "avc",
        c"libopenh264",
        Family::OpenH264,
        VBR | CBR,
    ),
    b("video/hevc", "hevc", c"hevc_vaapi", Family::Vaapi, HW),
    b("video/hevc", "hevc", c"libx265", Family::X265, ALL),
    b(
        "video/x-vnd.on2.vp8",
        "vp8",
        c"vp8_vaapi",
        Family::Vaapi,
        HW,
    ),
    b("video/x-vnd.on2.vp8", "vp8", c"libvpx", Family::Vpx, ALL),
    b(
        "video/x-vnd.on2.vp9",
        "vp9",
        c"vp9_vaapi",
        Family::Vaapi,
        HW,
    ),
    b(
        "video/x-vnd.on2.vp9",
        "vp9",
        c"libvpx-vp9",
        Family::Vpx,
        ALL,
    ),
    b("video/av01", "av1", c"av1_vaapi", Family::Vaapi, HW),
    // libaom first: SVT-AV1 is faster but prints a banner to stderr at every open.
    b("video/av01", "av1", c"libaom-av1", Family::Aom, ALL),
    b("video/av01", "av1", c"libsvtav1", Family::Svt, CQ | VBR),
    b("audio/mp4a-latm", "aac", c"libfdk_aac", Family::FdkAac, CBR),
    b("audio/mp4a-latm", "aac", c"aac", Family::Aac, CBR),
    b("audio/opus", "opus", c"libopus", Family::LibOpus, VBR | CBR),
    b("audio/opus", "opus", c"opus", Family::Opus, CBR),
    b(
        "audio/3gpp",
        "amrnb",
        c"libopencore_amrnb",
        Family::Amr,
        CBR,
    ),
];

/// The VA-API device encoders share (`AVBufferRef *`), made once; `None` without one.
pub(crate) fn vaapi_device() -> Option<Ptr> {
    static DEVICE: OnceLock<Option<usize>> = OnceLock::new();
    let dev = DEVICE.get_or_init(|| {
        let api = api::api()?;
        let has_node = std::fs::read_dir("/dev/dri").is_ok_and(|d| {
            d.flatten()
                .any(|e| e.file_name().to_string_lossy().starts_with("renderD"))
        });
        if !has_node {
            return None;
        }
        // SAFETY: a plain lookup and device creation; the reference lives for the process.
        unsafe {
            let kind = (api.av_hwdevice_find_type_by_name)(c"vaapi".as_ptr());
            let mut dev = std::ptr::null_mut();
            let ret = (api.av_hwdevice_ctx_create)(
                &mut dev,
                kind,
                std::ptr::null(),
                std::ptr::null_mut(),
                0,
            );
            (ret >= 0 && !dev.is_null()).then_some(dev as usize)
        }
    });
    dev.map(|d| d as Ptr)
}

/// A small configuration of `backend`'s type, to see whether it opens.
fn probe_config(backend: &Backend) -> Config {
    let mut c = Config::default();
    if backend.is_video() {
        c.width = 320;
        c.height = 240;
        c.fps = 30.0;
        c.bitrate = 500_000;
        c.layout = Some(Layout::I420);
    } else if backend.family == Family::Amr {
        c.rate = 8000;
        c.channels = 1;
        c.bitrate = 12_200;
    } else {
        c.rate = 48_000;
        c.channels = 2;
        c.bitrate = 64_000;
    }
    c
}

/// The encoders that open on this machine (none without FFmpeg), from the prefix's cache or
/// probed; worked out once per process, the first time it is asked.
pub(crate) fn available() -> &'static [&'static Backend] {
    static LIST: OnceLock<Vec<&'static Backend>> = OnceLock::new();
    LIST.get_or_init(|| api::api().map(encoder_cache::encoders).unwrap_or_default())
}

/// Opens the candidates: per type, the first hardware encoder that opens, then the first
/// software one, in [`BACKENDS`] order.
pub(super) fn probe(api: &Api) -> Vec<&'static Backend> {
    let opens = |backend: &'static Backend| {
        // SAFETY: a plain lookup.
        let present =
            unsafe { !(api.avcodec_find_encoder_by_name)(backend.ffmpeg.as_ptr()).is_null() };
        present && Encoder::new(backend, &probe_config(backend)).is_ok()
    };
    // Groups of one type and kind, in table order (each group's entries are adjacent).
    let groups = BACKENDS.chunk_by(|a, b| a.mime == b.mime && a.is_hardware() == b.is_hardware());
    std::thread::scope(|s| {
        let probes: Vec<_> = groups
            .map(|group| s.spawn(move || group.iter().find(|b| opens(b))))
            .collect();
        probes
            .into_iter()
            .filter_map(|p| p.join().ok().flatten())
            .collect()
    })
}

/// The available encoder FFmpeg names `name`.
pub(crate) fn by_name(name: &str) -> Option<&'static Backend> {
    available()
        .iter()
        .copied()
        .find(|b| b.ffmpeg.to_str() == Ok(name))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_type_has_software_after_hardware() {
        // `available` relies on each type's entries of one kind being adjacent.
        let groups: Vec<_> = BACKENDS
            .chunk_by(|a, b| a.mime == b.mime && a.is_hardware() == b.is_hardware())
            .map(|g| (g[0].mime, g[0].is_hardware()))
            .collect();
        let mut unique = groups.clone();
        unique.sort();
        unique.dedup();
        assert_eq!(groups.len(), unique.len(), "a type's entries are split");
        for mime in BACKENDS.iter().map(|b| b.mime) {
            let order: Vec<bool> = BACKENDS
                .iter()
                .filter(|b| b.mime == mime)
                .map(Backend::is_hardware)
                .collect();
            assert!(order.contains(&false), "{mime}: no software encoder");
            assert!(
                order.windows(2).all(|w| w[0] >= w[1]),
                "{mime}: hardware first"
            );
        }
    }
}
