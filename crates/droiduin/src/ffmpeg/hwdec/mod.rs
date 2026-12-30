//! Hardware video decoding through FFmpeg's hwaccels: VA-API and NVIDIA's NVDEC (FFmpeg's
//! `cuda` hwaccel), for H.264, HEVC, VP9 and AV1.
//!
//! - Which decoders exist is proven per host, never assumed: `probe.rs` decodes small streams
//!   with each API and keeps, per codec, the first that gives right pictures and whose frames
//!   a compositor can show as they are, and the one that reads frames back fastest if that
//!   beats the software decoder ([`Role`]), with the picture sizes each reached and how fast
//!   ([`Proven`]). The answer lives in the prefix's codec cache (`encoder_cache.rs`), probed
//!   by the helper process with the encoders.
//! - A decoder decodes on the GPU only where that pays (`natives/codec.rs` decides when it
//!   is made): for a Surface the compositor shows its frames on, with the API that exports
//!   them; for a SurfaceTexture whose consumer draws on this GPU, with the API whose frames
//!   that consumer was proven to import ([`Imports`], `display/import`): a TextureView in a
//!   window the renderer draws with Vulkan or GL ([`Renderer`]), or an app's own GLES that
//!   latches the frames into an external texture; and for output read as buffers with the
//!   API that reads back faster than software. Every other output (an ImageReader, an
//!   encoder's input, a compositor that can't take or colour the frames, a window drawn on
//!   the CPU, an app's GL that can't import them) is decoded in software, which costs less
//!   than a download per frame.
//! - A decoder (`codec.rs`) opens the proven API on the device its encoders share
//!   ([`encoders::use_device`]); nothing is opened before the first hardware decoder decodes,
//!   and the device closes a while after the last one is gone unless an encoder has it. A decoder
//!   whose hardware context fails here continues in software ([`Open`] is only where to
//!   start).
//! - Opening a device may take long (0.45 s on NVIDIA; 20 ms with Mesa's VA-API), which a
//!   stream shown on screen would start late by. For those the device is opened in the
//!   background at the first sign that video is coming (a view drawing a SurfaceTexture, an
//!   extractor's video track, a video decoder asked about or made, a MediaPlayer given a
//!   surface: [`warm_ahead`]), and kept a while; signs alone keep it only while hardware
//!   decoders use it ([`Warm::ask`]). A decoder made before it is open waits for it a moment
//!   ([`opens`]); where it is not open by then, the decoder starts in software while its GPU
//!   context is made in the background and decodes the same packets (`prepare.rs`), which
//!   takes over once it has caught up (`Decoder::software_until`).
//! - Each decoder's own set-up, at its first picture, may take long too on an open device (40
//!   to 75 ms in an app on NVIDIA, for every video of a feed). Where the last one did
//!   ([`sets_up_slowly`]), a stream shown on screen starts in software the same way.
//! - `frames.rs`: a decoded hardware frame as dmabufs for the compositor or the renderer, or
//!   downloaded.
//! - `vaapi.rs`: the wait a driver needs after each picture so that it loses none.
//!
//! `DROIDUIN_VIDEO_DECODE=software` turns hardware decoding off ([`forced_software`]): no
//! hardware decoder is listed or opened.
//!
//! The order of [`FAMILIES`]: VA-API first (Mesa's and Intel's drivers; on NVIDIA
//! nvidia-vaapi-driver, a third-party wrapper over NVDEC that may not be installed), whose
//! frames are dmabufs already; then NVDEC, whose frames can't leave CUDA except by a download
//! (which it does faster than the wrapper). The order decides which of two APIs that both
//! export shows frames.
//!
//! Vulkan Video is not among them. It decodes all four codecs in the probe's process, but
//! inside an app's process creating FFmpeg's Vulkan device crashed in the Vulkan loader (a
//! call through a null pointer, NVIDIA 5xx driver), which no fallback can catch; and FFmpeg
//! exports its Vulkan frames with no layout (see `frames.rs`), so they would be downloaded
//! anyway.

pub(crate) mod access;
pub(crate) mod frames;
pub(crate) mod prepare;
pub(super) mod probe;
pub(crate) mod vaapi;

use std::{
    ffi::{CStr, c_int},
    fmt::Write as _,
    sync::{Condvar, Mutex},
    time::{Duration, Instant},
};

use super::{
    api::{Api, Ptr},
    codec::{self, Codec},
    encoder_cache,
    encoders::{self, Family},
    layout,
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

/// A GPU API the window renderer draws with, into which a decoder's frames are imported.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Renderer {
    Vulkan,
    Gl,
}

/// What a decoder's frames, as dmabufs, were imported into and drawn right by on this GPU
/// (`probe.rs`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(crate) struct Imports {
    /// Vulkan and GLES, plane by plane, as the window renderer draws them.
    pub(crate) vulkan: bool,
    pub(crate) gl: bool,
    /// GLES sampling the picture whole as an external texture, as an app's own GLES does:
    /// pictures in limited range, and those in full range (a driver may convert every
    /// picture as limited).
    pub(crate) external: bool,
    pub(crate) external_full: bool,
}

/// What a proven decoder is used for. Decoding on the GPU pays where the frames stay there,
/// or where reading them back still beats decoding in software; an API that does neither for
/// a codec is not kept.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Role {
    /// Its frames map to dmabufs (`frames::map`): for a Surface the compositor shows them
    /// on.
    shows: bool,
    /// Where those dmabufs were imported and drawn in the right colours: for a
    /// SurfaceTexture whose consumer draws with that API (a TextureView in a window the
    /// renderer draws with Vulkan or GL; an app's GLES that latches the frames into an
    /// external texture). Nothing unless `shows`.
    imports: Imports,
    /// Reading its frames back was measured faster than the software decoder (the probe's
    /// textured stream): for output read as buffers.
    reads: bool,
}

impl Role {
    /// The words of a role in the cache, joined by `+` in this order: what [`Role::shows`],
    /// each of [`Imports`], what [`Role::reads`].
    pub(crate) const WORDS: [&str; 6] = [
        "dmabuf",
        "vulkan",
        "gl",
        "external",
        "external-full",
        "buffers",
    ];

    /// For output read as buffers only.
    pub(crate) const BUFFERS: Role = Role {
        shows: false,
        imports: Imports {
            vulkan: false,
            gl: false,
            external: false,
            external_full: false,
        },
        reads: true,
    };

    /// For frames that map to dmabufs, which import as `imports`.
    pub(crate) const fn display(imports: Imports) -> Role {
        Role {
            shows: true,
            imports,
            reads: false,
        }
    }

    /// This role, for output read as buffers too.
    pub(crate) const fn and_buffers(self) -> Role {
        Role {
            reads: true,
            ..self
        }
    }

    /// Which of [`Role::WORDS`] it has.
    fn flags(self) -> [bool; 6] {
        let i = self.imports;
        [
            self.shows,
            i.vulkan,
            i.gl,
            i.external,
            i.external_full,
            self.reads,
        ]
    }

    /// The role's word in the cache (`dmabuf+vulkan+gl+buffers`).
    pub(crate) fn word(self) -> String {
        let mut word = String::new();
        for (name, _) in Self::WORDS.iter().zip(self.flags()).filter(|(_, has)| *has) {
            if !word.is_empty() {
                word.push('+');
            }
            word.push_str(name);
        }
        word
    }

    /// Parses [`word`](Self::word); `None` for anything it would not write.
    pub(crate) fn from_word(word: &str) -> Option<Role> {
        let mut flags = [false; 6];
        let mut next = 0;
        for part in word.split('+') {
            let at = next + Self::WORDS[next..].iter().position(|w| *w == part)?;
            flags[at] = true;
            next = at + 1;
        }
        let [shows, vulkan, gl, external, external_full, reads] = flags;
        let imports = Imports {
            vulkan,
            gl,
            external,
            external_full,
        };
        // Only frames that map to dmabufs are imported.
        (shows || (reads && imports == Imports::default())).then_some(Role {
            shows,
            imports,
            reads,
        })
    }

    pub(crate) fn shows(self) -> bool {
        self.shows
    }

    pub(crate) fn reads(self) -> bool {
        self.reads
    }

    /// Whether `renderer` draws its frames as they are.
    pub(crate) fn imports(self, renderer: Renderer) -> bool {
        match renderer {
            Renderer::Vulkan => self.imports.vulkan,
            Renderer::Gl => self.imports.gl,
        }
    }

    /// Whether an app's GLES samples its frames as they are, in the right colours: those in
    /// full range if `full`, else those in limited range.
    pub(crate) fn samples(self, full: bool) -> bool {
        if full {
            self.imports.external_full
        } else {
            self.imports.external
        }
    }
}

/// A hardware decoder proven on this host.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(crate) struct Proven {
    pub(crate) codec: &'static Codec,
    pub(crate) family: Family,
    pub(crate) role: Role,
    /// The sizes decoded, ascending; never empty.
    pub(crate) classes: Vec<Class>,
}

impl Proven {
    /// The cache's line for this decoder: `h264 vaapi dmabuf 1920x1080=812 3840x2160=240`
    /// (the third word is its [`Role`]).
    pub(crate) fn to_text(&self) -> String {
        let mut s = format!(
            "{} {} {}",
            self.codec.ffmpeg_name(),
            accel(self.family),
            self.role.word()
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
        let word = words.next()?;
        let role = Role::from_word(word)?;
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
            role,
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

/// The hardware decoders this host uses, from the prefix's cache (probed when stale): per
/// codec the one for a compositor's Surface and the one for output read as buffers, which may
/// be one decoder, two, or either alone. None without FFmpeg or with hardware decoding turned
/// off.
pub(crate) fn available() -> &'static [Proven] {
    if forced_software() {
        return &[];
    }
    encoder_cache::probed().map_or(&[], |p| &p.decoders)
}

/// Says once per process what the probe could not prove of the hardware decoders' frames
/// and why (the cache's notes), where a decoder decodes in software for want of a proof.
pub(crate) fn say_unproven() {
    static SAID: std::sync::Once = std::sync::Once::new();
    SAID.call_once(|| {
        for note in encoder_cache::probed().map_or(&[][..], |p| &p.notes) {
            eprintln!("I/droiduin: media codecs: {note}");
        }
    });
}

/// The decoder for FFmpeg codec `name` whose frames a compositor shows as they are.
pub(crate) fn for_display(name: &str) -> Option<&'static Proven> {
    available()
        .iter()
        .find(|p| p.codec.ffmpeg_name() == name && p.role.shows())
}

/// The decoder for FFmpeg codec `name` whose frames are read back faster than software
/// decodes them.
pub(crate) fn for_buffers(name: &str) -> Option<&'static Proven> {
    available()
        .iter()
        .find(|p| p.codec.ffmpeg_name() == name && p.role.reads())
}

/// The decoder for FFmpeg codec `name` whose frames an app's GLES samples as they are, in
/// full range if `full`.
pub(crate) fn for_app_gl(name: &str, full: bool) -> Option<&'static Proven> {
    available()
        .iter()
        .find(|p| p.codec.ffmpeg_name() == name && p.role.samples(full))
}

/// Whether an app's GLES samples the frames of the API named `api` ([`accel`]) as they are,
/// in full range if `full`.
pub(crate) fn sampled(api: &str, full: bool) -> bool {
    available()
        .iter()
        .any(|p| accel(p.family) == api && p.role.samples(full))
}

/// The decoder for FFmpeg codec `name` whose frames `renderer` draws as they are.
pub(crate) fn for_renderer(name: &str, renderer: Renderer) -> Option<&'static Proven> {
    available()
        .iter()
        .find(|p| p.codec.ffmpeg_name() == name && p.role.imports(renderer))
}

/// How long a device opened ahead stays open after the last decoder asked for it or used it.
const KEEP_WARM: Duration = Duration::from_secs(30);

/// A device opened ahead of the decoders of views ([`warm`]).
struct Warm {
    family: Family,
    /// Open, and kept so until `until`.
    held: Option<encoders::DeviceUse>,
    /// A thread is opening it or keeping it.
    kept: bool,
    until: Instant,
    /// A hardware decoder opened on the device since its stay was last made longer, and at
    /// all during this stay ([`used`]).
    used: bool,
    stay_used: bool,
    /// The last stay ended with no hardware decoder on the device: signs of video
    /// ([`warm_ahead`]) open it no more until a decoder asks for it ([`opens`]) or uses it.
    wasted: bool,
}

impl Warm {
    fn new(family: Family, now: Instant) -> Self {
        Self {
            family,
            held: None,
            kept: false,
            until: now,
            used: false,
            stay_used: false,
            wasted: false,
        }
    }

    /// Asked for at `now` by a decoder that would decode on it (`needed`), or by a sign of
    /// video: makes its stay longer where that is due. True: a thread is to open it now.
    ///
    /// Signs alone keep a device open [`KEEP_WARM`] once: a stay grows with them only after a
    /// hardware decoder used it, so a video decoded in software (whose player keeps giving
    /// signs) does not keep the driver's memory (over 100 MB with NVIDIA's).
    fn ask(&mut self, now: Instant, needed: bool) -> bool {
        if self.kept {
            if needed || self.used {
                self.until = now + KEEP_WARM;
                self.used = false;
            }
            return false;
        }
        if !needed && self.wasted {
            return false;
        }
        self.until = now + KEEP_WARM;
        self.used = false;
        self.stay_used = false;
        true
    }

    /// A hardware decoder opened on the device.
    fn use_it(&mut self) {
        self.used = true;
        self.stay_used = true;
        self.wasted = false;
    }

    /// Its stay is over: the device is let go.
    fn end(&mut self) {
        self.kept = false;
        self.wasted = !self.stay_used;
    }
}

static WARM: Mutex<Vec<Warm>> = Mutex::new(Vec::new());

/// Told when a [`Warm`] device has opened or failed to.
static OPENED: Condvar = Condvar::new();

/// How long a decoder being made waits for its device ([`opens`]): under a frame at 30 fps.
/// A device that opens within it (VA-API on Mesa: 20 ms with the first picture) decodes from
/// the first picture; one that doesn't (NVIDIA: 0.45 s) leaves it to start in software,
/// which costs more CPU until the GPU takes over at a random access point.
const OPEN_WAIT: Duration = Duration::from_millis(30);

/// [`warm`], and where the device is not open yet, waiting up to [`OPEN_WAIT`] for it: whether
/// it is open.
pub(crate) fn opens(family: Family) -> bool {
    if warm(family, true) {
        return true;
    }
    let deadline = Instant::now() + OPEN_WAIT;
    let mut all = WARM.lock().unwrap_or_else(|e| e.into_inner());
    loop {
        match all.iter().find(|w| w.family == family) {
            Some(w) if w.held.is_some() => return true,
            Some(w) if w.kept => {}
            // It failed to open.
            _ => return false,
        }
        let Some(left) = deadline.checked_duration_since(Instant::now()) else {
            return false;
        };
        all = OPENED
            .wait_timeout(all, left)
            .unwrap_or_else(|e| e.into_inner())
            .0;
    }
}

/// Whether `family`'s device is open already, so that a decoder on it starts at once. It is
/// opened in the background otherwise, for a decoder that would decode on it (`needed`) or
/// at a sign of video ([`Warm::ask`]), and stays open [`KEEP_WARM`] past the last call that
/// needed it or the last hardware decoder made on it.
fn warm(family: Family, needed: bool) -> bool {
    let mut all = WARM.lock().unwrap_or_else(|e| e.into_inner());
    let now = Instant::now();
    let at = match all.iter().position(|w| w.family == family) {
        Some(at) => at,
        None => {
            all.push(Warm::new(family, now));
            all.len() - 1
        }
    };
    let w = &mut all[at];
    if w.ask(now, needed) {
        w.kept = std::thread::Builder::new()
            .name("codec-device-warm".into())
            .spawn(move || keep_warm(family))
            .is_ok();
    }
    w.held.is_some()
}

/// Opens `family`'s device and holds it until nothing has asked for it for [`KEEP_WARM`].
fn keep_warm(family: Family) {
    let device = encoders::use_device(family);
    let lock = || WARM.lock().unwrap_or_else(|e| e.into_inner());
    let mut wait = {
        let mut all = lock();
        let Some(w) = all.iter_mut().find(|w| w.family == family) else {
            return;
        };
        w.kept = device.is_some();
        w.held = device;
        OPENED.notify_all();
        if !w.kept {
            return;
        }
        w.until.saturating_duration_since(Instant::now())
    };
    loop {
        std::thread::sleep(wait);
        let mut all = lock();
        let Some(w) = all.iter_mut().find(|w| w.family == family) else {
            return;
        };
        wait = w.until.saturating_duration_since(Instant::now());
        if wait.is_zero() {
            w.end();
            let gone = w.held.take();
            drop(all);
            // Closed outside the lock, by its owner's rules (`encoders`).
            drop(gone);
            return;
        }
    }
}

/// A hardware decoder opened a context on `family`'s device ([`Warm::use_it`]).
fn used(family: Family) {
    let mut all = WARM.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(w) = all.iter_mut().find(|w| w.family == family) {
        w.use_it();
    }
}

/// Video is coming (a view draws a SurfaceTexture, an extractor has a video track, a video
/// decoder is asked about or made, a MediaPlayer gets a surface): the devices of the decoders
/// whose frames are shown as they are open ahead, in the background ([`Warm::ask`]). Nothing
/// where no such decoder is proven.
pub(crate) fn warm_ahead() {
    /// One look per this long: the signals come in bursts.
    const EVERY: Duration = Duration::from_secs(2);
    static LAST: Mutex<Option<Instant>> = Mutex::new(None);
    {
        let mut last = LAST.lock().unwrap_or_else(|e| e.into_inner());
        if last.is_some_and(|at| at.elapsed() < EVERY) {
            return;
        }
        *last = Some(Instant::now());
    }
    // The first look at what is proven may probe: not on the caller's thread.
    let _ = std::thread::Builder::new()
        .name("codec-device-warm".into())
        .spawn(|| {
            for family in FAMILIES {
                if available()
                    .iter()
                    .any(|p| p.family == family && p.role.shows())
                {
                    warm(family, false);
                }
            }
        });
}

/// The hardware decoders as apps see them: one per codec, the one for display where there are
/// two (its API names the codec; which API an instance decodes with follows its output).
pub(crate) fn listed() -> impl Iterator<Item = &'static Proven> {
    CODECS
        .iter()
        .filter_map(|name| for_display(name).or_else(|| for_buffers(name)))
}

/// How long `family`'s last decoder took to set up at its first packet.
static SET_UP: Mutex<Vec<(Family, Duration)>> = Mutex::new(Vec::new());

/// The set-up a stream shown on screen does not wait for: most of a frame at 30 fps. Mesa's
/// VA-API takes a few ms.
const SLOW_SET_UP: Duration = Duration::from_millis(25);

/// The most pixels of a picture for which software gives the first one sooner than a decoder
/// that sets up slowly.
const SOFTWARE_PIXELS: i64 = 1920 * 1088;

/// A decoder of `family` took `took` for its first packet, which sets up the driver's side.
pub(crate) fn set_up(family: Family, took: Duration) {
    let mut all = SET_UP.lock().unwrap_or_else(|e| e.into_inner());
    match all.iter_mut().find(|(f, _)| *f == family) {
        Some((_, last)) => *last = took,
        None => all.push((family, took)),
    }
}

/// Whether a stream of `width`x`height` pictures (0: unknown) shows sooner when software
/// starts it: the last decoder of `family` in this process took long to set up. The first one
/// tells, so nothing is assumed of a driver.
pub(crate) fn sets_up_slowly(family: Family, width: i32, height: i32) -> bool {
    let all = SET_UP.lock().unwrap_or_else(|e| e.into_inner());
    i64::from(width) * i64::from(height) <= SOFTWARE_PIXELS
        && all
            .iter()
            .any(|&(f, took)| f == family && took >= SLOW_SET_UP)
}

/// What a codec context needs to decode FFmpeg codec `name` with `family`.
pub(crate) struct Open {
    /// FFmpeg's own decoder of the codec, which takes the hwaccel (`avcodec_find_decoder`
    /// may give another: libdav1d for AV1).
    pub(crate) av_codec: Ptr,
    /// The family's shared device, open while this lives.
    pub(crate) device: encoders::DeviceUse,
    /// The pixel format of its frames.
    pub(crate) format: c_int,
}

/// FFmpeg's own decoder of codec `name`, which takes hwaccels; `None` when this FFmpeg lacks
/// it.
pub(crate) fn decoder(api: &Api, name: &CStr) -> Option<Ptr> {
    // SAFETY: a plain lookup by NUL-terminated name.
    let av_codec = unsafe { (api.avcodec_find_decoder_by_name)(name.as_ptr()) };
    (!av_codec.is_null()).then_some(av_codec)
}

/// Hardware frames a context keeps for us beyond its own references (`extra_hw_frames`): the
/// frames a decoder holds for its output buffers ([`codec::SLOTS`]), plus those the
/// compositor has not released (shown, queued, and replaced ones whose release the producer
/// takes in with its next frame), plus the one being decoded and the one being mapped.
const EXTRA_HW_FRAMES: i64 = codec::SLOTS as i64 + 8;

impl Open {
    /// `None` when this FFmpeg lacks the decoder or the device doesn't open (the device is
    /// made here, the first time a decoder asks).
    pub(crate) fn new(api: &Api, name: &CStr, family: Family) -> Option<Open> {
        let format = match family {
            Family::Vaapi => api.ids.vaapi,
            Family::Nvenc => api.ids.cuda,
            _ => return None,
        };
        let av_codec = decoder(api, name)?;
        if format < 0 {
            return None;
        }
        let device = encoders::use_device(family)?;
        used(family);
        Some(Open {
            av_codec,
            device,
            format,
        })
    }

    /// Opens `ctx`, an unopened context of [`Open::av_codec`] with the stream's parameters,
    /// to decode on the device, on one thread (the GPU decodes). The caller frees it on
    /// failure.
    pub(crate) fn attach(&self, api: &Api, ctx: Ptr) -> Result<(), String> {
        // SAFETY: an unopened context, which takes its own reference to the device; the
        // option names exist on AVCodecContext.
        unsafe {
            let device = (api.av_buffer_ref)(self.device.device());
            if device.is_null() {
                return Err("out of memory".into());
            }
            layout::set(ctx, layout::ctx::hw_device_ctx(api.major), device);
            (api.av_opt_set_int)(ctx, c"extra_hw_frames".as_ptr(), EXTRA_HW_FRAMES, 0);
            (api.av_opt_set_int)(ctx, c"threads".as_ptr(), 1, 0);
            (api.av_opt_set)(ctx, c"pkt_timebase".as_ptr(), c"1/1000000".as_ptr(), 0);
            let ret = (api.avcodec_open2)(ctx, self.av_codec, std::ptr::null_mut());
            if ret < 0 {
                return Err(api.error(ret));
            }
        }
        Ok(())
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
            role: if family == Family::Vaapi {
                Role::display(Imports::default())
            } else {
                Role::BUFFERS
            },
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
        assert_eq!(
            p.to_text(),
            "hevc nvdec buffers 1920x1080=812 3840x2160=240"
        );
        let v = proven("vp9", Family::Vaapi, &[(1920, 1080, 500)]);
        assert_eq!(v.to_text(), "vp9 vaapi dmabuf 1920x1080=500");
        assert_eq!(Proven::from_text(&v.to_text()), Some(v));
        assert_eq!(Proven::from_text(&p.to_text()), Some(p.clone()));
        for bad in [
            "",
            "hevc",
            "hevc nvdec",
            "hevc nvdec buffers",
            "hevc nvdec copy 1920x1080=812",
            "hevc vaapi 1920x1080=812",
            "hevc vaapi fast 1920x1080=812",
            "hevc vulkan buffers 1920x1080=812",
            "hevc nvenc buffers 1920x1080=812",
            "aac vaapi buffers 1920x1080=812",
            "theora vaapi buffers 1920x1080=812",
            "hevc vaapi buffers 1920x1080",
            "hevc vaapi buffers 1920x1081=5",
            "hevc vaapi buffers 3840x2160=5 1920x1080=9",
            "hevc vaapi buffers 1920x1080=fast",
        ] {
            assert_eq!(Proven::from_text(bad), None, "{bad:?}");
        }
    }

    #[test]
    fn a_role_reads_back_from_its_word() {
        assert_eq!(Role::BUFFERS.word(), "buffers");
        assert_eq!(Role::display(Imports::default()).word(), "dmabuf");
        let mut seen = Vec::new();
        for bits in 0..16u8 {
            let imports = Imports {
                vulkan: bits & 1 != 0,
                gl: bits & 2 != 0,
                external: bits & 4 != 0,
                external_full: bits & 8 != 0,
            };
            for role in [Role::display(imports), Role::display(imports).and_buffers()] {
                let word = role.word();
                assert_eq!(Role::from_word(&word), Some(role), "{word}");
                assert!(!seen.contains(&word), "{word}");
                seen.push(word);
            }
        }
        let all = Role::display(Imports {
            vulkan: true,
            gl: false,
            external: true,
            external_full: false,
        })
        .and_buffers();
        assert_eq!(all.word(), "dmabuf+vulkan+external+buffers");
        assert!(all.shows() && all.reads() && all.imports(Renderer::Vulkan));
        assert!(!all.imports(Renderer::Gl) && all.samples(false) && !all.samples(true));
        let line = format!("hevc vaapi {} 1920x1080=500", all.word());
        assert_eq!(Proven::from_text(&line).map(|p| p.role), Some(all));
        // Only frames that map to dmabufs are imported; words come once, in order.
        for bad in [
            "",
            "vulkan",
            "gl+buffers",
            "buffers+dmabuf",
            "dmabuf+dmabuf",
            "dmabuf+",
        ] {
            assert_eq!(Role::from_word(bad), None, "{bad:?}");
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
    fn signs_of_video_keep_a_device_only_while_hardware_decoders_use_it() {
        let t0 = Instant::now();
        let at = |s: u64| t0 + Duration::from_secs(s);
        let mut w = Warm::new(Family::Vaapi, t0);
        // A sign opens it for KEEP_WARM; more signs don't make that longer.
        assert!(w.ask(at(0), false));
        w.kept = true;
        assert!(!w.ask(at(10), false));
        assert_eq!(w.until, at(0) + KEEP_WARM);
        // After a hardware decoder opened on it they do, once per use.
        w.use_it();
        assert!(!w.ask(at(20), false));
        assert_eq!(w.until, at(20) + KEEP_WARM);
        assert!(!w.ask(at(25), false));
        assert_eq!(w.until, at(20) + KEEP_WARM);
        // A decoder that needs it always does.
        assert!(!w.ask(at(26), true));
        assert_eq!(w.until, at(26) + KEEP_WARM);
        // A stay that was used ends; signs open it again.
        w.end();
        assert!(w.ask(at(60), false));
        // A stay no decoder used ends: signs no longer open it, a decoder that needs it does,
        // and a use makes signs count again.
        w.kept = true;
        w.end();
        assert!(!w.ask(at(100), false));
        assert!(w.ask(at(101), true));
        w.kept = true;
        w.use_it();
        w.end();
        assert!(w.ask(at(200), false));
    }

    #[test]
    fn software_starts_streams_only_where_the_last_set_up_was_slow() {
        // A family no other test decodes with.
        let family = Family::Qsv;
        assert!(!sets_up_slowly(family, 1080, 1920));
        set_up(family, Duration::from_millis(60));
        assert!(sets_up_slowly(family, 1080, 1920));
        assert!(sets_up_slowly(family, 0, 0));
        assert!(!sets_up_slowly(family, 3840, 2160));
        assert!(!sets_up_slowly(Family::Vulkan, 1080, 1920));
        set_up(family, Duration::from_millis(3));
        assert!(!sets_up_slowly(family, 1080, 1920));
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
