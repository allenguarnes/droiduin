//! The encoders behind `MediaCodecList`: for each Android type, the FFmpeg encoders that can
//! back it, hardware first (NVENC, Vulkan Video, VA-API, then Intel QSV), then software in
//! order of preference. [`probe`] keeps the first hardware and the first software encoder of
//! each type that opens at a small size and turns a test frame into a packet (some drivers
//! open an encoder and then fail on the first frame, or encode nothing: NVIDIA's VA-API driver
//! only decodes), so the list shows only encoders that work on this machine. Within a type, a
//! candidate is tried only when the ones before it failed (some print to stderr when they
//! open). Software types are probed in parallel; hardware ones one after another on one
//! thread, because two driver runtimes starting at once can deadlock (see [`probe`]). After
//! [`PROBE_LIMIT`] the types still probing count as having none, and the candidates they are
//! stuck on are named in the log. [`available`] takes the result from the prefix's cache
//! (`encoder_cache.rs`), which a separate process probes, never the app's own.

use std::{
    ffi::CStr,
    sync::{Arc, Mutex, mpsc},
    time::{Duration, Instant},
};

use super::{
    api::{self, Api, Ptr},
    encode::{Config, Encoder, FLAG_CONFIG, FLAG_EOS, Output},
    encoder_cache,
    pixels::Layout,
};

/// How an encoder family takes input and rate control (see `encode/setup.rs`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Family {
    X264,
    OpenH264,
    X265,
    Vpx,
    Aom,
    Svt,
    /// NVIDIA NVENC, fed system-memory frames (it uploads them itself).
    Nvenc,
    /// Vulkan Video, VA-API and Intel QSV: frames uploaded to a device's frames pool.
    Vulkan,
    Vaapi,
    Qsv,
    Aac,
    FdkAac,
    LibOpus,
    Opus,
    Amr,
}

impl Family {
    /// The hardware API's name, part of our codec name; `None` for software.
    pub(crate) fn accel(self) -> Option<&'static str> {
        match self {
            Family::Nvenc => Some("nvenc"),
            Family::Vulkan => Some("vulkan"),
            Family::Vaapi => Some("vaapi"),
            Family::Qsv => Some("qsv"),
            _ => None,
        }
    }

    /// Whether input frames go through a hardware device's frames pool.
    pub(crate) fn uploads(self) -> bool {
        matches!(self, Family::Vulkan | Family::Vaapi | Family::Qsv)
    }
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
    /// `c2.droiduin.<short>.<accel>.encoder` (hardware, [`Family::accel`]).
    pub(crate) short: &'static str,
    /// FFmpeg's encoder name.
    pub(crate) ffmpeg: &'static CStr,
    pub(crate) family: Family,
    /// Supported bitrate modes ([`CQ`], [`VBR`], [`CBR`], [`CBR_FD`]).
    pub(crate) modes: u8,
    /// Smallest width and height, largest side (video; known limits of the hardware).
    pub(crate) min: [u16; 2],
    pub(crate) max: u16,
}

impl Backend {
    pub(crate) fn is_video(&self) -> bool {
        self.mime.starts_with("video/")
    }

    pub(crate) fn is_hardware(&self) -> bool {
        self.family.accel().is_some()
    }
}

/// Software: any even size up to 8K.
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
        min: [2, 2],
        max: 8192,
    }
}

/// Hardware, up to `max` per side. NVENC's smallest H.264 frame is 145x49 (HEVC and AV1:
/// 129x33); VA-API and QSV drivers differ, so every hardware encoder claims 160x64 and up.
const fn hw(
    mime: &'static str,
    short: &'static str,
    ffmpeg: &'static CStr,
    family: Family,
    modes: u8,
    max: u16,
) -> Backend {
    Backend {
        mime,
        short,
        ffmpeg,
        family,
        modes,
        min: [160, 64],
        max,
    }
}

const ALL: u8 = CQ | VBR | CBR | CBR_FD;
const HW: u8 = CQ | VBR | CBR;

/// Every encoder we try, by type, best first. Hardware sizes are conservative: NVENC does
/// 4096 per side in H.264 and 8192 in HEVC and AV1 (Turing and later; AV1 only exists on Ada
/// and later); Vulkan Video, VA-API and QSV limits are per driver, so 4096.
pub(crate) const BACKENDS: &[Backend] = &[
    hw("video/avc", "avc", c"h264_nvenc", Family::Nvenc, HW, 4096),
    hw("video/avc", "avc", c"h264_vulkan", Family::Vulkan, HW, 4096),
    hw("video/avc", "avc", c"h264_vaapi", Family::Vaapi, HW, 4096),
    hw(
        "video/avc",
        "avc",
        c"h264_qsv",
        Family::Qsv,
        VBR | CBR,
        4096,
    ),
    b("video/avc", "avc", c"libx264", Family::X264, ALL),
    b(
        "video/avc",
        "avc",
        c"libopenh264",
        Family::OpenH264,
        VBR | CBR,
    ),
    hw("video/hevc", "hevc", c"hevc_nvenc", Family::Nvenc, HW, 8192),
    hw(
        "video/hevc",
        "hevc",
        c"hevc_vulkan",
        Family::Vulkan,
        HW,
        4096,
    ),
    hw("video/hevc", "hevc", c"hevc_vaapi", Family::Vaapi, HW, 4096),
    hw(
        "video/hevc",
        "hevc",
        c"hevc_qsv",
        Family::Qsv,
        VBR | CBR,
        4096,
    ),
    b("video/hevc", "hevc", c"libx265", Family::X265, ALL),
    hw(
        "video/x-vnd.on2.vp8",
        "vp8",
        c"vp8_vaapi",
        Family::Vaapi,
        HW,
        4096,
    ),
    b("video/x-vnd.on2.vp8", "vp8", c"libvpx", Family::Vpx, ALL),
    hw(
        "video/x-vnd.on2.vp9",
        "vp9",
        c"vp9_vaapi",
        Family::Vaapi,
        HW,
        4096,
    ),
    hw(
        "video/x-vnd.on2.vp9",
        "vp9",
        c"vp9_qsv",
        Family::Qsv,
        VBR | CBR,
        4096,
    ),
    b(
        "video/x-vnd.on2.vp9",
        "vp9",
        c"libvpx-vp9",
        Family::Vpx,
        ALL,
    ),
    hw("video/av01", "av1", c"av1_nvenc", Family::Nvenc, HW, 8192),
    hw("video/av01", "av1", c"av1_vulkan", Family::Vulkan, HW, 4096),
    hw("video/av01", "av1", c"av1_vaapi", Family::Vaapi, HW, 4096),
    hw(
        "video/av01",
        "av1",
        c"av1_qsv",
        Family::Qsv,
        VBR | CBR,
        4096,
    ),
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

/// One family's hardware device.
enum Device {
    Unopened,
    /// It did not open: not tried again in this process.
    Failed,
    Open {
        /// `AVBufferRef *`, our reference.
        ptr: usize,
        /// An encoder has it: kept for the process.
        kept: bool,
        /// Decoders using it now ([`DeviceUse`]).
        users: usize,
        /// When the last decoder let go of it.
        idle_since: Instant,
        /// A thread is waiting to release it.
        watched: bool,
    },
}

/// How long a device no decoder uses stays open: the next video of a feed, or a replay,
/// starts on it without the driver's start-up (hundreds of ms), and one that is not coming
/// gives the driver's memory back (over 100 MB of a process with NVIDIA's).
const DEVICE_IDLE: Duration = Duration::from_secs(10);

static DEVICES: Mutex<[Device; 4]> = Mutex::new([const { Device::Unopened }; 4]);

fn device_slot(family: Family) -> Option<(usize, &'static CStr)> {
    Some(match family {
        Family::Vaapi => (0, c"vaapi"),
        Family::Vulkan => (1, c"vulkan"),
        Family::Qsv => (2, c"qsv"),
        Family::Nvenc => (3, c"cuda"),
        _ => return None,
    })
}

/// Opens `family`'s device, FFmpeg's `name`.
fn open_device(family: Family, name: &CStr) -> Option<usize> {
    let api = api::api()?;
    let has_node = std::fs::read_dir("/dev/dri").is_ok_and(|d| {
        d.flatten()
            .any(|e| e.file_name().to_string_lossy().starts_with("renderD"))
    });
    if matches!(family, Family::Vaapi | Family::Qsv) && !has_node {
        return None;
    }
    // SAFETY: a plain lookup and device creation; the reference is ours.
    unsafe {
        let kind = (api.av_hwdevice_find_type_by_name)(name.as_ptr());
        if kind <= 0 {
            return None;
        }
        let mut dev = std::ptr::null_mut();
        let ret =
            (api.av_hwdevice_ctx_create)(&mut dev, kind, std::ptr::null(), std::ptr::null_mut(), 0);
        (ret >= 0 && !dev.is_null()).then_some(dev as usize)
    }
}

/// `family`'s device in `devices`, opened if it was not, as (`AVBufferRef *`, kept, users).
fn opened(devices: &mut [Device; 4], family: Family) -> Option<(usize, &mut bool, &mut usize)> {
    let (slot, name) = device_slot(family)?;
    if matches!(devices[slot], Device::Unopened) {
        devices[slot] = match open_device(family, name) {
            Some(ptr) => Device::Open {
                ptr,
                kept: false,
                users: 0,
                idle_since: Instant::now(),
                watched: false,
            },
            None => Device::Failed,
        };
    }
    match &mut devices[slot] {
        Device::Open {
            ptr, kept, users, ..
        } => Some((*ptr, kept, users)),
        _ => None,
    }
}

/// The hardware device (`AVBufferRef *`) of `family` for an encoder (which uploads frames to
/// it), one per process shared with its hardware decoders (`hwdec`, [`use_device`]) and kept
/// until the process ends; `None` when the family needs none or there is none. VA-API and QSV
/// (which runs over VA-API on Linux) need a DRM render node. NVIDIA's is a CUDA device: NVENC
/// takes system-memory frames and needs none, NVDEC decodes into it.
pub(crate) fn hw_device(family: Family) -> Option<Ptr> {
    let mut devices = DEVICES.lock().unwrap_or_else(|e| e.into_inner());
    let (ptr, kept, _) = opened(&mut devices, family)?;
    *kept = true;
    Some(ptr as Ptr)
}

/// A decoder's use of its family's device: the device stays open while there is one, and
/// [`DEVICE_IDLE`] longer.
pub(crate) struct DeviceUse {
    slot: usize,
    ptr: usize,
}

// SAFETY: the device reference is only read; FFmpeg's buffer references are thread-safe.
unsafe impl Send for DeviceUse {}

impl DeviceUse {
    /// The device (`AVBufferRef *`, not the caller's to free).
    pub(crate) fn device(&self) -> Ptr {
        self.ptr as Ptr
    }
}

/// `family`'s device for a decoder, opened when no encoder or other decoder has it open.
pub(crate) fn use_device(family: Family) -> Option<DeviceUse> {
    let (slot, _) = device_slot(family)?;
    let mut devices = DEVICES.lock().unwrap_or_else(|e| e.into_inner());
    let (ptr, _, users) = opened(&mut devices, family)?;
    *users += 1;
    Some(DeviceUse { slot, ptr })
}

impl Drop for DeviceUse {
    fn drop(&mut self) {
        let mut devices = DEVICES.lock().unwrap_or_else(|e| e.into_inner());
        let Device::Open {
            kept,
            users,
            idle_since,
            watched,
            ..
        } = &mut devices[self.slot]
        else {
            return;
        };
        *users = users.saturating_sub(1);
        if *users > 0 || *kept {
            return;
        }
        *idle_since = Instant::now();
        if *watched {
            return;
        }
        let slot = self.slot;
        *watched = std::thread::Builder::new()
            .name("codec-device-idle".into())
            .spawn(move || release_idle(slot))
            .is_ok();
    }
}

/// Releases the device of `slot` once no decoder has used it for [`DEVICE_IDLE`]; gives up
/// when one uses it again or an encoder keeps it.
fn release_idle(slot: usize) {
    let mut wait = DEVICE_IDLE;
    loop {
        std::thread::sleep(wait);
        let mut devices = DEVICES.lock().unwrap_or_else(|e| e.into_inner());
        let Device::Open {
            ptr,
            kept,
            users,
            idle_since,
            watched,
        } = &mut devices[slot]
        else {
            return;
        };
        if *kept || *users > 0 {
            *watched = false;
            return;
        }
        let idle = idle_since.elapsed();
        if idle < DEVICE_IDLE {
            wait = DEVICE_IDLE - idle;
            continue;
        }
        let mut device = *ptr as Ptr;
        devices[slot] = Device::Unopened;
        drop(devices);
        if let Some(api) = api::api() {
            // SAFETY: our reference, taken out of the table above; frames and contexts that
            // still use the device hold their own.
            unsafe { (api.av_buffer_unref)(&mut device) };
        }
        return;
    }
}

/// A small configuration of `backend`'s type, to see whether it works.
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

/// Whether `backend` opens and turns one test frame (grey, or 20 ms of silence) into a packet.
fn works(backend: &'static Backend) -> bool {
    let config = probe_config(backend);
    let Ok(mut enc) = Encoder::new(backend, &config) else {
        return false;
    };
    let input = if backend.is_video() {
        vec![128; Layout::I420.size(320, 240)]
    } else {
        vec![0; (config.rate / 50 * config.channels * 2) as usize]
    };
    if enc.queue(&input, 0, FLAG_EOS).is_err() {
        return false;
    }
    let mut out = Vec::new();
    // Draining after end of input waits for the encoder; the bound only stops a broken one
    // that keeps answering "again".
    for _ in 0..1000 {
        match enc.receive() {
            Ok(Output::Format | Output::Again) => {}
            Ok(Output::Buffer { size, flags, .. }) => {
                out.resize(size, 0);
                if enc.copy(&mut out).is_err() {
                    return false;
                }
                if flags & FLAG_CONFIG == 0 && size > 0 {
                    return true;
                }
            }
            Ok(Output::End) | Err(_) => return false,
        }
    }
    false
}

/// The encoders that open on this machine (none without FFmpeg), from the prefix's cache or
/// probed; worked out once per process, the first time it is asked.
pub(crate) fn available() -> &'static [&'static Backend] {
    encoder_cache::probed().map_or(&[], |p| &p.encoders)
}

/// How long the whole probe may take (normally 1-3 s, most of it the hardware runtimes'
/// start). A type still probing then has no encoder.
pub(super) const PROBE_LIMIT: Duration = Duration::from_secs(20);

/// Tries the candidates: per type, the first hardware encoder that works, then the first
/// software one, in [`BACKENDS`] order; with `hardware` false, only the software ones. Types
/// not answered within [`PROBE_LIMIT`] are left out; their threads are abandoned.
///
/// Hardware types are probed in sequence on one thread. In parallel, NVIDIA's runtimes
/// deadlocked: NVIDIA's VA-API driver calls `cuInit` from its library constructor, inside
/// `dlopen` (holding the loader lock), and spun waiting for an NVENC open on another thread
/// that was itself inside `cuInit`, waiting for that lock to `dlopen`. The stuck thread then
/// keeps the loader lock for good, and the process can't even register a thread-local
/// destructor (which the main thread's first blocking channel receive does): so only the
/// helper process runs the hardware probe (`encoder_cache::probe_in_helper`), and its parent
/// kills it at a hard limit.
pub(super) fn probe(api: &'static Api, hardware: bool) -> Vec<&'static Backend> {
    let opens = move |backend: &'static Backend| {
        // SAFETY: a plain lookup.
        let present =
            unsafe { !(api.avcodec_find_encoder_by_name)(backend.ffmpeg.as_ptr()).is_null() };
        present && works(backend)
    };
    // Groups of one type and kind, in table order (each group's entries are adjacent).
    let groups: Vec<_> = BACKENDS
        .chunk_by(|a, b| a.mime == b.mime && a.is_hardware() == b.is_hardware())
        .collect();
    // One thread per software group, one for all hardware groups.
    let (hw, sw): (Vec<usize>, Vec<usize>) =
        (0..groups.len()).partition(|&i| groups[i][0].is_hardware());
    let mut jobs: Vec<Vec<usize>> = sw.into_iter().map(|i| vec![i]).collect();
    if hardware && !hw.is_empty() {
        jobs.push(hw);
    }
    let (tx, rx) = mpsc::channel();
    // The candidate each group is trying, to name it if it hangs.
    let trying: Vec<_> = groups.iter().map(|_| Arc::new(Mutex::new(None))).collect();
    for job in jobs {
        let (sender, trying) = (tx.clone(), trying.clone());
        let groups = groups.clone();
        let spawned = std::thread::Builder::new()
            .name("encoder-probe".into())
            .spawn({
                let job = job.clone();
                move || {
                    for i in job {
                        let found = groups[i].iter().find(|&b| {
                            *trying[i].lock().unwrap_or_else(|e| e.into_inner()) = Some(b.ffmpeg);
                            opens(b)
                        });
                        let _ = sender.send((i, found));
                    }
                }
            });
        if spawned.is_err() {
            for i in job {
                let _ = tx.send((i, None));
            }
        }
    }
    drop(tx);
    let deadline = Instant::now() + PROBE_LIMIT;
    let mut found = vec![None; groups.len()];
    let mut answered = vec![false; groups.len()];
    while let Some(left) = deadline.checked_duration_since(Instant::now())
        && let Ok((i, backend)) = rx.recv_timeout(left)
    {
        found[i] = backend;
        answered[i] = true;
    }
    for (i, done) in answered.iter().enumerate() {
        if !done && let Some(name) = *trying[i].lock().unwrap_or_else(|e| e.into_inner()) {
            eprintln!(
                "W/droiduin: media codecs: {} did not answer in {} s; skipped",
                name.to_string_lossy(),
                PROBE_LIMIT.as_secs()
            );
        }
    }
    found.into_iter().flatten().collect()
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

    /// Which video encoders work here, and the 720p and 1080p throughput of those that do
    /// (I420 input buffers, a moving gradient, real-time settings). Run in a release build:
    /// `cargo test --release -p droiduin --lib ffmpeg::encoders -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn video_encoder_throughput() {
        if api::api().is_none() {
            println!("skip: no FFmpeg");
            return;
        }
        let interesting = |b: &&Backend| {
            b.is_video() && (b.is_hardware() || matches!(b.ffmpeg.to_bytes(), b"libx264"))
        };
        for backend in BACKENDS.iter().filter(interesting) {
            let t0 = std::time::Instant::now();
            let ok = works(backend);
            let ms = t0.elapsed().as_secs_f64() * 1000.0;
            let name = backend.ffmpeg.to_string_lossy();
            println!("{name}: works={ok} ({ms:.0} ms)");
            if !ok {
                continue;
            }
            for (w, h) in [(1280, 720), (1920, 1080)] {
                let config = Config {
                    width: w,
                    height: h,
                    fps: 30.0,
                    bitrate: (w * h * 4) as i64,
                    layout: Some(Layout::I420),
                    ..Config::default()
                };
                let mut enc = Encoder::new(backend, &config).unwrap();
                let size = Layout::I420.size(w as usize, h as usize);
                let frames: Vec<Vec<u8>> = (0..8)
                    .map(|f| {
                        let mut v = vec![128u8; size];
                        for y in 0..h as usize {
                            for x in 0..w as usize {
                                v[y * w as usize + x] = (x + y + f * 8) as u8;
                            }
                        }
                        v
                    })
                    .collect();
                let n = 300;
                let mut out = vec![0u8; size];
                let mut packets = 0;
                let t0 = std::time::Instant::now();
                let mut drain = |enc: &mut Encoder, until_end: bool| loop {
                    match enc.receive().unwrap() {
                        Output::Buffer { flags, .. } => {
                            enc.copy(&mut out).unwrap();
                            packets += usize::from(flags & FLAG_CONFIG == 0);
                        }
                        Output::Format => {}
                        Output::Again if until_end => {}
                        Output::Again | Output::End => break,
                    }
                };
                for i in 0..n {
                    let flags = if i == n - 1 { FLAG_EOS } else { 0 };
                    while !enc.queue(&frames[i % 8], i as i64 * 33_333, flags).unwrap() {
                        drain(&mut enc, false);
                    }
                    drain(&mut enc, false);
                }
                drain(&mut enc, true);
                let fps = n as f64 / t0.elapsed().as_secs_f64();
                println!("  {w}x{h}: {fps:.0} fps ({packets} packets)");
            }
        }
    }
}
