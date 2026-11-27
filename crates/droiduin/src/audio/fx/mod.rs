//! Audio effects (`android.media.audiofx`), run on the output streams' render path.
//!
//! Effects belong to an audio session ([`Session`]): AudioTrack, MediaPlayer and AAudio
//! streams carry their session id, and session 0 is the global output mix, which applies to
//! every stream (SoundPool's too). The framework (`android.media.audiofx.EffectEngine`) owns
//! the effect instances and Android's parameter protocol; here a session holds each effect
//! kind's enabled flag and parameters as atomics plus a generation counter.
//!
//! Each stream keeps its own DSP state per chain (its session's, then the global one) in
//! [`StreamFx`]: filter memories and coefficients for the stream's rate, recomputed on the
//! audio thread only when a generation changed (a few `sin`/`cos`, no allocation). Rendering
//! converts the stream's samples to `f32` in a stack block, runs the enabled effects in
//! Android's order (equalizer, bass boost, virtualizer, loudness, reverb, then the visualizer
//! capture) and converts back. Reverb delay lines are the one allocation: made on the thread
//! that enables a reverb, for each stream it affects, and installed through a `OnceLock`.

mod biquad;
mod loudness;
pub(crate) mod reverb;
pub(crate) mod tone;
mod virtualizer;
pub(crate) mod visualizer;

use std::{
    cell::UnsafeCell,
    sync::{
        Arc, LazyLock, Mutex, OnceLock, Weak,
        atomic::{AtomicBool, AtomicI32, AtomicU32, Ordering},
    },
};

use super::stream::{Encoding, Format, Stream};
use loudness::Loudness;
use reverb::Reverb;
use tone::{BassBoost, Equalizer};
use virtualizer::Virtualizer;
use visualizer::Capture;

/// Effect kinds (the `NativeEffects.KIND_*` numbering), in processing order.
pub(crate) const EQUALIZER: usize = 0;
pub(crate) const BASS_BOOST: usize = 1;
pub(crate) const VIRTUALIZER: usize = 2;
pub(crate) const LOUDNESS: usize = 3;
pub(crate) const REVERB: usize = 4;
pub(crate) const VISUALIZER: usize = 5;
pub(crate) const KINDS: usize = 6;
/// Parameters per kind (EnvironmentalReverb has the most).
pub(crate) const PARAMS: usize = 10;

/// Channels the effects process (streams have at most 8).
const MAX_CHANNELS: usize = 8;
/// Frames converted and processed at a time.
const BLOCK_FRAMES: usize = 128;

struct Slot {
    generation: AtomicU32,
    params: [AtomicI32; PARAMS],
}

/// One audio session's effect settings, shared by its Java effects and its streams.
pub(crate) struct Session {
    pub(crate) id: i32,
    slots: [Slot; KINDS],
    /// Bit per enabled kind.
    enabled: AtomicU32,
    /// Whether a reverb was ever enabled here: streams that join get delay lines too.
    reverb: AtomicBool,
    pub(crate) capture: Capture,
}

impl Session {
    fn new(id: i32) -> Self {
        Self {
            id,
            slots: std::array::from_fn(|_| Slot {
                generation: AtomicU32::new(0),
                params: [const { AtomicI32::new(0) }; PARAMS],
            }),
            enabled: AtomicU32::new(0),
            reverb: AtomicBool::new(false),
            capture: Capture::new(),
        }
    }

    /// Replaces a kind's parameters (in its units: mB, ms, permille, strength) at once.
    pub(crate) fn configure(&self, kind: usize, params: &[i32]) {
        let slot = &self.slots[kind];
        for (p, v) in slot.params.iter().zip(params) {
            p.store(*v, Ordering::Relaxed);
        }
        slot.generation.fetch_add(1, Ordering::Release);
    }

    /// Turns a kind on or off; turning a reverb on first gives every affected stream its
    /// delay lines.
    pub(crate) fn set_enabled(self: &Arc<Self>, kind: usize, on: bool) {
        if on && kind == REVERB && !self.reverb.swap(true, Ordering::SeqCst) {
            let streams = STREAMS.lock().unwrap_or_else(|e| e.into_inner());
            for stream in streams.iter().filter_map(Weak::upgrade) {
                install_reverb(&stream, self);
            }
        }
        if on {
            self.enabled.fetch_or(1 << kind, Ordering::Release);
        } else {
            self.enabled.fetch_and(!(1 << kind), Ordering::Release);
        }
    }
}

/// Live sessions with effects or streams; session 0 is [`GLOBAL`].
static SESSIONS: Mutex<Vec<Weak<Session>>> = Mutex::new(Vec::new());
static GLOBAL: LazyLock<Arc<Session>> = LazyLock::new(|| Arc::new(Session::new(0)));
/// Every attached stream, for installing reverb state.
static STREAMS: Mutex<Vec<Weak<Stream>>> = Mutex::new(Vec::new());

/// The session `id` (0 = the global output mix), created on first use.
pub(crate) fn session(id: i32) -> Arc<Session> {
    if id == 0 {
        return GLOBAL.clone();
    }
    let mut sessions = SESSIONS.lock().unwrap_or_else(|e| e.into_inner());
    sessions.retain(|s| s.strong_count() > 0);
    if let Some(s) = sessions
        .iter()
        .filter_map(Weak::upgrade)
        .find(|s| s.id == id)
    {
        return s;
    }
    let s = Arc::new(Session::new(id));
    sessions.push(Arc::downgrade(&s));
    s
}

/// Joins a new stream to session `id` (≤ 0: only the global effects apply to it).
pub(crate) fn attach(stream: &Arc<Stream>, id: i32) {
    if id > 0 {
        let _ = stream.fx.session.set(session(id));
    }
    let mut streams = STREAMS.lock().unwrap_or_else(|e| e.into_inner());
    streams.retain(|s| s.strong_count() > 0);
    streams.push(Arc::downgrade(stream));
    for s in stream.fx.session.get().into_iter().chain([&*GLOBAL]) {
        if s.reverb.load(Ordering::SeqCst) {
            install_reverb(stream, s);
        }
    }
}

/// Gives `stream` reverb delay lines for `session`'s chain if that chain covers it.
fn install_reverb(stream: &Stream, session: &Arc<Session>) {
    let chain = if session.id == 0 {
        1
    } else if stream
        .fx
        .session
        .get()
        .is_some_and(|s| Arc::ptr_eq(s, session))
    {
        0
    } else {
        return;
    };
    let _ =
        stream.fx.reverbs[chain].set(Box::new(UnsafeCell::new(Reverb::new(stream.format.rate))));
}

/// One chain's DSP state for one stream (audio thread only).
struct Chain {
    seen: [u32; KINDS],
    was_enabled: u32,
    eq: Equalizer,
    bass: BassBoost,
    virt: Virtualizer,
    loud: Loudness,
}

impl Chain {
    const fn new() -> Self {
        Self {
            // Never a live generation: the first block configures every kind.
            seen: [u32::MAX; KINDS],
            was_enabled: 0,
            eq: Equalizer::new(),
            bass: BassBoost::new(),
            virt: Virtualizer::new(),
            loud: Loudness::new(),
        }
    }

    /// Picks up new parameters and resets the kinds just turned on.
    fn update(&mut self, session: &Session, enabled: u32, reverb: Option<&mut Reverb>, rate: f64) {
        let mut reverb = reverb;
        for kind in 0..KINDS {
            if kind == REVERB && reverb.is_none() {
                // Configured once its delay lines exist.
                continue;
            }
            let slot = &session.slots[kind];
            let generation = slot.generation.load(Ordering::Acquire);
            if generation != self.seen[kind] {
                self.seen[kind] = generation;
                let mut p = [0i32; PARAMS];
                for (v, a) in p.iter_mut().zip(&slot.params) {
                    *v = a.load(Ordering::Relaxed);
                }
                match kind {
                    EQUALIZER => self.eq.configure(&p, rate),
                    BASS_BOOST => self.bass.configure(p[0], rate),
                    VIRTUALIZER => self.virt.configure(p[0], rate),
                    LOUDNESS => self.loud.configure(p[0], rate),
                    REVERB => {
                        if let Some(r) = reverb.as_deref_mut() {
                            r.configure(&p, rate);
                        }
                    }
                    _ => {}
                }
            }
        }
        let started = enabled & !self.was_enabled;
        self.was_enabled = enabled;
        if started != 0 {
            if started & 1 << EQUALIZER != 0 {
                self.eq.reset();
            }
            if started & 1 << BASS_BOOST != 0 {
                self.bass.reset();
            }
            if started & 1 << VIRTUALIZER != 0 {
                self.virt.reset();
            }
            if started & 1 << LOUDNESS != 0 {
                self.loud.reset();
            }
            if started & 1 << REVERB != 0
                && let Some(r) = reverb
            {
                r.reset();
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn process(
        &mut self,
        session: &Session,
        enabled: u32,
        reverb: Option<&mut Reverb>,
        block: &mut [f32],
        channels: usize,
        id: u32,
        rate: u32,
        now: i64,
    ) {
        if enabled & 1 << EQUALIZER != 0 {
            self.eq.process(block, channels);
        }
        if enabled & 1 << BASS_BOOST != 0 {
            self.bass.process(block, channels);
        }
        if enabled & 1 << VIRTUALIZER != 0 {
            self.virt.process(block, channels);
        }
        if enabled & 1 << LOUDNESS != 0 {
            self.loud.process(block, channels);
        }
        if enabled & 1 << REVERB != 0
            && let Some(r) = reverb
        {
            r.process(block, channels);
        }
        if enabled & 1 << VISUALIZER != 0 {
            session.capture.push(block, channels, id, rate, now);
        }
    }
}

/// A stream's effect state: its session (set once at [`attach`]) and DSP per chain.
pub(crate) struct StreamFx {
    session: OnceLock<Arc<Session>>,
    global: Arc<Session>,
    /// Session chain, then global chain (audio thread only).
    chains: UnsafeCell<[Chain; 2]>,
    reverbs: [OnceLock<Box<UnsafeCell<Reverb>>>; 2],
}

// SAFETY: `chains` and the reverbs' contents are touched only by the stream's consumer (the
// audio thread, inside `Stream::render`); the rest is atomics and once-set cells.
unsafe impl Sync for StreamFx {}

impl StreamFx {
    pub(crate) fn new() -> Self {
        Self {
            session: OnceLock::new(),
            global: GLOBAL.clone(),
            chains: UnsafeCell::new([Chain::new(), Chain::new()]),
            reverbs: [OnceLock::new(), OnceLock::new()],
        }
    }

    /// Applies the enabled effects to rendered frames in `format` (audio thread only).
    pub(crate) fn process(&self, out: &mut [u8], format: Format, id: u32, now: i64) {
        let own = self.session.get();
        let enabled = [
            own.map_or(0, |s| s.enabled.load(Ordering::Acquire)),
            self.global.enabled.load(Ordering::Acquire),
        ];
        // SAFETY: the consumer owns the chains (see `Sync`).
        let chains = unsafe { &mut *self.chains.get() };
        if enabled == [0, 0] {
            chains[0].was_enabled = 0;
            chains[1].was_enabled = 0;
            return;
        }
        let rate = f64::from(format.rate);
        let reverb = |i: usize| {
            self.reverbs[i].get().map(|r| {
                // SAFETY: as `chains`; the producer never touches the reverb once set.
                unsafe { &mut *r.get() }
            })
        };
        let sessions = [own.map(|s| &**s), Some(&*self.global)];
        for i in 0..2 {
            if let Some(s) = sessions[i]
                && (enabled[i] != 0 || chains[i].was_enabled != 0)
            {
                chains[i].update(s, enabled[i], reverb(i), rate);
            }
        }
        let channels = format.channels as usize;
        let sample = format.sample_bytes();
        let mut block = [0f32; BLOCK_FRAMES * MAX_CHANNELS];
        for chunk in out.chunks_mut(BLOCK_FRAMES * channels * sample) {
            let block = &mut block[..chunk.len() / sample];
            decode(chunk, format.encoding, block);
            for i in 0..2 {
                if let Some(s) = sessions[i]
                    && enabled[i] != 0
                {
                    chains[i].process(
                        s,
                        enabled[i],
                        reverb(i),
                        block,
                        channels,
                        id,
                        format.rate,
                        now,
                    );
                }
            }
            encode(block, format.encoding, chunk);
        }
    }
}

fn decode(src: &[u8], encoding: Encoding, dst: &mut [f32]) {
    match encoding {
        Encoding::S16 => {
            for (d, s) in dst.iter_mut().zip(src.as_chunks::<2>().0) {
                *d = f32::from(i16::from_le_bytes(*s)) * (1.0 / 32768.0);
            }
        }
        Encoding::F32 => {
            for (d, s) in dst.iter_mut().zip(src.as_chunks::<4>().0) {
                *d = f32::from_le_bytes(*s);
            }
        }
    }
}

fn encode(src: &[f32], encoding: Encoding, dst: &mut [u8]) {
    match encoding {
        Encoding::S16 => {
            for (s, d) in src.iter().zip(dst.as_chunks_mut::<2>().0) {
                let v = (s * 32768.0).clamp(-32768.0, 32767.0) as i16;
                *d = v.to_le_bytes();
            }
        }
        Encoding::F32 => {
            for (s, d) in src.iter().zip(dst.as_chunks_mut::<4>().0) {
                *d = s.to_le_bytes();
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use std::time::Instant;

    use super::*;
    use crate::audio::{
        ring::ByteRing,
        stream::{Encoding, Source},
    };

    const RATE: u32 = 48_000;
    const STEREO_F32: Format = Format {
        encoding: Encoding::F32,
        channels: 2,
        rate: RATE,
    };

    fn stream(format: Format, session: i32) -> Arc<Stream> {
        let s = Arc::new(Stream::new(
            crate::audio::next_id(),
            format,
            3,
            Source::Ring(ByteRing::new(64)),
            0,
        ));
        attach(&s, session);
        s
    }

    /// `frames` of a `freq` sine at `amp` in `format`, from frame `start`.
    fn sine(format: Format, start: usize, frames: usize, freq: f64, amp: f64) -> Vec<u8> {
        let mut out = Vec::new();
        for n in start..start + frames {
            let v =
                (2.0 * std::f64::consts::PI * freq * n as f64 / f64::from(format.rate)).sin() * amp;
            for _ in 0..format.channels {
                match format.encoding {
                    Encoding::F32 => out.extend((v as f32).to_le_bytes()),
                    Encoding::S16 => out.extend(((v * 32767.0) as i16).to_le_bytes()),
                }
            }
        }
        out
    }

    fn peak(format: Format, data: &[u8]) -> f32 {
        match format.encoding {
            Encoding::F32 => data
                .as_chunks::<4>()
                .0
                .iter()
                .map(|b| f32::from_le_bytes(*b).abs())
                .fold(0.0, f32::max),
            Encoding::S16 => data
                .as_chunks::<2>()
                .0
                .iter()
                .map(|b| f32::from(i16::from_le_bytes(*b)).abs() / 32768.0)
                .fold(0.0, f32::max),
        }
    }

    /// Runs one second of a sine through the stream's effects in 10 ms buffers; returns the
    /// peak of the last 100 ms.
    fn run(s: &Stream, freq: f64) -> f32 {
        let per = s.format.rate as usize / 100;
        let mut last = 0.0;
        for i in 0..100 {
            let mut buf = sine(s.format, i * per, per, freq, 0.1);
            s.fx.process(&mut buf, s.format, s.id, i as i64 * 10_000_000);
            if i >= 90 {
                last = peak(s.format, &buf).max(last);
            }
        }
        last
    }

    #[test]
    fn a_session_equalizer_shapes_only_its_own_streams() {
        let fx = session(9001);
        let ours = stream(STEREO_F32, 9001);
        let theirs = stream(STEREO_F32, 9002);
        fx.configure(EQUALIZER, &[0, 0, 1200, 0, 0]);
        assert!((run(&ours, 910.0) - 0.1).abs() < 0.002, "disabled");
        fx.set_enabled(EQUALIZER, true);
        assert!((run(&ours, 910.0) - 0.398).abs() < 0.01);
        assert!((run(&theirs, 910.0) - 0.1).abs() < 0.002);
        // New parameters apply to the running stream.
        fx.configure(EQUALIZER, &[0, 0, -1200, 0, 0]);
        assert!((run(&ours, 910.0) - 0.0251).abs() < 0.002);
        fx.set_enabled(EQUALIZER, false);
        assert!((run(&ours, 910.0) - 0.1).abs() < 0.002);
    }

    #[test]
    fn sixteen_bit_streams_and_late_reverbs_work() {
        let format = Format {
            encoding: Encoding::S16,
            channels: 1,
            rate: 44_100,
        };
        let fx = session(9003);
        let s = stream(format, 9003);
        fx.configure(LOUDNESS, &[600]);
        fx.set_enabled(LOUDNESS, true);
        assert!((run(&s, 440.0) - 0.1995).abs() < 0.003);
        // A reverb enabled after the stream exists gets its delay lines then.
        fx.configure(REVERB, &[0, 0, 2000, 1000, 0, 0, 0, 0, 1000, 1000]);
        fx.set_enabled(REVERB, true);
        assert!(s.fx.reverbs[0].get().is_some());
        run(&s, 440.0);
        // Silence after the tone still rings.
        let mut tail = vec![0u8; 441 * 2];
        s.fx.process(&mut tail, format, s.id, 1_000_000_000);
        assert!(peak(format, &tail) > 0.005, "{}", peak(format, &tail));
        // A stream that joins later gets them at once.
        assert!(stream(format, 9003).fx.reverbs[0].get().is_some());
    }

    #[test]
    fn the_visualizer_captures_the_processed_output() {
        let fx = session(9004);
        let s = stream(STEREO_F32, 9004);
        fx.set_enabled(VISUALIZER, true);
        run(&s, 1500.0);
        assert_eq!(fx.capture.rate(), RATE);
        let mut wave = [0u8; 1024];
        fx.capture.waveform(&mut wave, false, 990_000_000);
        // 0.1 full scale = about ±13 around 128.
        let swing = wave.iter().map(|b| (i32::from(*b) - 128).abs()).max();
        assert_eq!(swing, Some(13));
        let mut spectrum = [0u8; 1024];
        visualizer::fft(&wave, &mut spectrum);
        let mag =
            |k: usize| f32::from(spectrum[2 * k] as i8).hypot(f32::from(spectrum[2 * k + 1] as i8));
        // 1500 Hz in 1024 samples at 48 kHz: bin 32.
        let loudest = (1..512).max_by(|a, b| mag(*a).total_cmp(&mag(*b)));
        assert_eq!(loudest, Some(32));
    }

    /// Per-effect cost on 48 kHz stereo float in 10 ms buffers (release build:
    /// `cargo test --release -p droiduin --bin droiduin fx::tests::cpu -- --ignored --nocapture`).
    #[test]
    #[ignore]
    fn cpu() {
        let names = [
            "equalizer",
            "bass boost",
            "virtualizer",
            "loudness",
            "reverb",
            "visualizer",
        ];
        let params: [&[i32]; KINDS] = [
            &[300, 600, -300, 500, 600],
            &[1000],
            &[1000],
            &[600],
            &[-400, -600, 1800, 700, -2000, 30, -1400, 60, 1000, 1000],
            &[],
        ];
        let measure = |kinds: &[usize], id: i32| {
            let fx = session(id);
            let s = stream(STEREO_F32, id);
            for &k in kinds {
                fx.configure(k, params[k]);
                fx.set_enabled(k, true);
            }
            let mut buf = sine(STEREO_F32, 0, 480, 440.0, 0.3);
            let rounds = 20_000;
            let start = Instant::now();
            for i in 0..rounds {
                s.fx.process(&mut buf, STEREO_F32, s.id, i);
            }
            let per = start.elapsed().as_nanos() as f64 / f64::from(rounds as u32);
            // A buffer is 10 ms of audio: the share of one core is per / 10 ms.
            println!(
                "{:<12} {:>7.0} ns/buffer  {:.3} % of a core",
                match kinds {
                    [] => "none",
                    [k] => names[*k],
                    _ => "all",
                },
                per,
                per / 100_000.0
            );
        };
        measure(&[], 9100);
        for k in 0..KINDS {
            measure(&[k], 9101 + k as i32);
        }
        measure(&[0, 1, 2, 3, 4, 5], 9110);
    }
}
