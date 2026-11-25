//! Kokoro-82M (hexgrad, Apache-2.0): neural English voices, "Natural voices", run on the CPU
//! through ONNX Runtime. Text goes through our own English front end (`text`), chunk by
//! chunk; each chunk's audio goes to the sink as soon as it is ready. The model returns only
//! audio, so word ranges are estimated: a word starts at its share of the chunk's phoneme
//! tokens. Pitch is not supported (the model has no pitch control).
//!
//! The model (about 300 MB resident) and dictionary load at the first request, not when the
//! engine is offered, and are let go when the helper's queue finds the engine idle.

pub mod component;
mod model;
mod text;
mod voices;

use std::{
    path::{Path, PathBuf},
    sync::Arc,
    time::Instant,
};

use super::{Capabilities, Engine, EngineError, Request, Sink, VoiceInfo};
use component::Paths;
pub use component::component;
use model::{Model, SAMPLE_RATE, token_id};
use text::{Accent, G2p, Lexicon};
use voices::{VOICES, Voice};

pub const ID: &str = "kokoro";

/// Intra-op threads: past four the gain is small (RTF 0.19 at 4, 0.15 at 8 on a Ryzen 7
/// 5800X3D) and the rest of the machine stays responsive.
const MAX_THREADS: usize = 4;

pub struct Kokoro {
    dir: PathBuf,
    loaded: Option<Loaded>,
    /// The last voice's style pack.
    pack: Option<(&'static str, Vec<f32>)>,
}

/// What the first request loads.
struct Loaded {
    model: Model,
    american: G2p,
    british: G2p,
}

impl Kokoro {
    /// The engine for an installed component version (`component(root).current_dir()`);
    /// nothing is loaded yet.
    pub fn new(dir: &Path) -> Kokoro {
        Kokoro {
            dir: dir.to_owned(),
            loaded: None,
            pack: None,
        }
    }

    fn load(&mut self) -> Result<(), EngineError> {
        if self.loaded.is_none() {
            let started = Instant::now();
            let paths = Paths::new(&self.dir);
            let dict = std::fs::read_to_string(&paths.dictionary).map_err(|e| {
                EngineError::Service(format!("{}: {e}", paths.dictionary.display()))
            })?;
            let lexicon = Arc::new(Lexicon::parse(&dict));
            let threads =
                std::thread::available_parallelism().map_or(1, |n| n.get().min(MAX_THREADS));
            let model =
                Model::load(&paths.runtime, &paths.model, threads).map_err(EngineError::Service)?;
            if crate::verbose() {
                eprintln!(
                    "I/droiduin-speech: kokoro loaded in {} ms",
                    started.elapsed().as_millis()
                );
            }
            self.loaded = Some(Loaded {
                model,
                american: G2p::new(lexicon.clone(), Accent::American),
                british: G2p::new(lexicon, Accent::British),
            });
        }
        Ok(())
    }

    fn pack(&mut self, voice: &'static Voice) -> Result<(), EngineError> {
        if self.pack.as_ref().is_none_or(|(id, _)| *id != voice.id) {
            let pack =
                voices::load_pack(&self.dir.join(voice.file())).map_err(EngineError::Service)?;
            self.pack = Some((voice.id, pack));
        }
        Ok(())
    }
}

/// The voice for a request: the one named, else the best for its language (British for
/// `en-GB`, else American; Kokoro speaks only English).
fn pick_voice(req: &Request) -> Result<&'static Voice, EngineError> {
    if let Some(name) = &req.voice {
        return Voice::find(name)
            .ok_or_else(|| EngineError::InvalidRequest(format!("no voice {name}")));
    }
    let british = req.language.as_deref().is_some_and(|l| {
        let mut parts = l.split(['-', '_']);
        parts.next().is_some_and(|p| p.eq_ignore_ascii_case("en"))
            && parts
                .next()
                .is_some_and(|r| r.eq_ignore_ascii_case("GB") || r.eq_ignore_ascii_case("UK"))
    });
    let accent = if british {
        Accent::British
    } else {
        Accent::American
    };
    Ok(VOICES
        .iter()
        .find(|v| v.accent() == accent)
        .unwrap_or(&VOICES[0]))
}

/// Android's speech rate (1.0 normal) as Kokoro's speed. Kokoro divides phoneme durations
/// by it; past 3x phonemes collapse to single frames, below 0.5x it drawls.
fn speed(rate: f32) -> f32 {
    if rate.is_finite() && rate > 0.0 {
        rate.clamp(0.5, 3.0)
    } else {
        1.0
    }
}

/// Byte offsets to UTF-16 offsets (what Android's `onRangeStart` counts), for increasing
/// offsets.
struct Utf16<'t> {
    text: &'t str,
    byte: usize,
    unit: usize,
}

impl Utf16<'_> {
    fn at(&mut self, byte: usize) -> usize {
        if byte < self.byte {
            (self.byte, self.unit) = (0, 0);
        }
        self.unit += self.text[self.byte..byte].encode_utf16().count();
        self.byte = byte;
        self.unit
    }
}

fn to_pcm(samples: &[f32], out: &mut Vec<i16>) {
    out.clear();
    out.extend(
        samples
            .iter()
            .map(|s| (s.clamp(-1.0, 1.0) * 32767.0) as i16),
    );
}

impl Engine for Kokoro {
    fn id(&self) -> &'static str {
        ID
    }

    fn label(&self) -> &str {
        "Droiduin Natural voices"
    }

    fn voices(&self) -> Vec<VoiceInfo> {
        VOICES
            .iter()
            .map(|v| VoiceInfo {
                name: v.id.to_owned(),
                locale: v.locale().to_owned(),
                quality: v.quality(),
                // Voice.LATENCY_NORMAL: the first sentence takes a few hundred ms.
                latency: 300,
                network_required: false,
                features: Vec::new(),
                installed: self.dir.join(v.file()).is_file(),
            })
            .collect()
    }

    fn capabilities(&self) -> Capabilities {
        Capabilities {
            returns_audio: true,
            word_ranges: true,
            network: false,
            pitch: false,
        }
    }

    fn synthesize(&mut self, req: &Request, sink: &mut dyn Sink) -> Result<(), EngineError> {
        let voice = pick_voice(req)?;
        self.pack(voice)?;
        self.load()?;
        let (Some(loaded), Some((_, pack))) = (self.loaded.as_mut(), self.pack.as_ref()) else {
            unreachable!("loaded above")
        };
        let g2p = match voice.accent() {
            Accent::American => &loaded.american,
            Accent::British => &loaded.british,
        };
        let chunks = text::chunks(&req.text, g2p);
        let speed = speed(req.rate);
        if !sink.begin(SAMPLE_RATE, 1) {
            return Ok(());
        }
        let mut utf16 = Utf16 {
            text: &req.text,
            byte: 0,
            unit: 0,
        };
        let mut frame = 0u32;
        let mut last_span = None;
        let mut pcm = Vec::new();
        let mut ids = Vec::with_capacity(text::MAX_TOKENS);
        for chunk in chunks {
            ids.clear();
            ids.extend(chunk.phonemes.chars().filter_map(token_id));
            if ids.is_empty() {
                continue;
            }
            let audio = loaded
                .model
                .infer(&ids, voices::style(pack, ids.len()), speed)
                .map_err(EngineError::Synthesis)?;
            // Each word starts at its share of the chunk's tokens.
            let tokens = chunk.phonemes.chars().count().max(1) as u64;
            for word in &chunk.words {
                if last_span.as_ref() == Some(&word.span) {
                    continue;
                }
                let at = frame + (audio.len() as u64 * word.at as u64 / tokens) as u32;
                let (start, end) = (utf16.at(word.span.start), utf16.at(word.span.end));
                if !sink.range(start as u32, end as u32, at) {
                    return Ok(());
                }
                last_span = Some(word.span.clone());
            }
            to_pcm(&audio, &mut pcm);
            pcm.resize(
                pcm.len() + (SAMPLE_RATE * chunk.pause_ms / 1000) as usize,
                0,
            );
            if !sink.audio(&pcm) {
                return Ok(());
            }
            frame += pcm.len() as u32;
        }
        Ok(())
    }

    fn idle(&mut self) {
        if self.loaded.take().is_some() && crate::verbose() {
            eprintln!("I/droiduin-speech: kokoro idle, unloaded");
        }
        self.pack = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rate_maps_to_speed() {
        assert_eq!(speed(1.0), 1.0);
        assert_eq!(speed(1.5), 1.5);
        assert_eq!(speed(0.1), 0.5);
        assert_eq!(speed(6.0), 3.0);
        assert_eq!(speed(0.0), 1.0);
        assert_eq!(speed(f32::NAN), 1.0);
    }

    #[test]
    fn utf16_offsets() {
        let text = "é 😀 x";
        let mut u = Utf16 {
            text,
            byte: 0,
            unit: 0,
        };
        assert_eq!(u.at(0), 0);
        assert_eq!(u.at(3), 2); // after "é "
        assert_eq!(u.at(8), 5); // after the emoji (a surrogate pair) and space
        assert_eq!(u.at(2), 1); // going back restarts
    }

    #[test]
    fn pcm_clips() {
        let mut out = Vec::new();
        to_pcm(&[0.0, 1.0, -2.0, 0.5], &mut out);
        assert_eq!(out, [0, 32767, -32767, 16383]);
    }

    #[test]
    fn voices_follow_the_language() {
        let req = |voice: Option<&str>, language: Option<&str>| Request {
            text: String::new(),
            voice: voice.map(Into::into),
            language: language.map(Into::into),
            rate: 1.0,
            pitch: 1.0,
            volume: 1.0,
        };
        let id = |r: Request| pick_voice(&r).map(|v| v.id);
        assert_eq!(id(req(None, None)), Ok("af_heart"));
        assert_eq!(id(req(None, Some("en-US"))), Ok("af_heart"));
        assert_eq!(id(req(None, Some("en-GB"))), Ok("bf_emma"));
        assert_eq!(id(req(None, Some("en_uk"))), Ok("bf_emma"));
        assert_eq!(id(req(Some("bm_george"), Some("en-US"))), Ok("bm_george"));
        assert!(matches!(
            pick_voice(&req(Some("zz_nobody"), None)),
            Err(EngineError::InvalidRequest(_))
        ));
    }

    /// Records what the engine sends.
    #[derive(Default)]
    struct Recorder {
        rate: u32,
        samples: Vec<i16>,
        ranges: Vec<(u32, u32, u32)>,
        chunks: usize,
        cancel_after: Option<usize>,
    }

    impl Sink for Recorder {
        fn begin(&mut self, sample_rate: u32, channels: u16) -> bool {
            assert_eq!(channels, 1);
            self.rate = sample_rate;
            true
        }
        fn audio(&mut self, samples: &[i16]) -> bool {
            self.samples.extend_from_slice(samples);
            self.chunks += 1;
            self.cancel_after != Some(self.chunks)
        }
        fn range(&mut self, start: u32, end: u32, frame: u32) -> bool {
            self.ranges.push((start, end, frame));
            true
        }
        fn started(&mut self) -> bool {
            true
        }
        fn cancelled(&self) -> bool {
            self.cancel_after.is_some_and(|n| self.chunks >= n)
        }
    }

    /// Real synthesis, opt-in: needs the component installed under
    /// `target/kokoro-prefix` (run `cargo run --release -p speech --example kokoro_say`).
    #[test]
    #[ignore]
    fn synthesizes_with_the_installed_component() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/kokoro-prefix");
        let dir = component(&root)
            .current_dir()
            .expect("install the component first (examples/kokoro_say.rs)");
        let mut k = Kokoro::new(&dir);
        assert!(k.voices().iter().all(|v| v.installed));
        let text = "Hello there. This is a test, with two sentences and a clause.";
        let req = Request {
            text: text.into(),
            voice: Some("af_heart".into()),
            language: None,
            rate: 1.0,
            pitch: 1.0,
            volume: 1.0,
        };
        let mut r = Recorder::default();
        k.synthesize(&req, &mut r).unwrap();
        assert_eq!(r.rate, SAMPLE_RATE);
        let secs = r.samples.len() as f64 / SAMPLE_RATE as f64;
        assert!((2.0..10.0).contains(&secs), "{secs} s");
        assert!(r.samples.iter().any(|s| s.unsigned_abs() > 3000), "silent");
        // One range per word, in order, inside the audio.
        assert_eq!(r.ranges.len(), 12);
        assert_eq!(
            &text[r.ranges[0].0 as usize..r.ranges[0].1 as usize],
            "Hello"
        );
        assert!(
            r.ranges
                .windows(2)
                .all(|w| w[0].0 < w[1].0 && w[0].2 <= w[1].2)
        );
        assert!(
            r.ranges
                .iter()
                .all(|r| (r.2 as f64) < secs * SAMPLE_RATE as f64)
        );
        // Faster rate, shorter audio; a British voice works too; idle unloads and the next
        // request loads again.
        k.idle();
        let mut fast = Recorder::default();
        k.synthesize(
            &Request {
                rate: 2.0,
                voice: Some("bf_emma".into()),
                ..req.clone()
            },
            &mut fast,
        )
        .unwrap();
        assert!(fast.samples.len() < r.samples.len() * 3 / 4);
        // Cancelling after the first chunk stops there.
        let mut cancel = Recorder {
            cancel_after: Some(1),
            ..Recorder::default()
        };
        k.synthesize(&req, &mut cancel).unwrap();
        assert_eq!(cancel.chunks, 1);
    }
}
