//! Kokoro-82M (hexgrad, Apache-2.0): neural English voices, run on the CPU through ONNX
//! Runtime. Text goes through our own English front end (`text`), chunk by chunk; each
//! chunk's audio goes to the sink as soon as it is ready. The model returns only audio, so
//! word ranges are estimated: a word starts at its share of the chunk's phoneme tokens.
//! Pitch is not supported (the model has no pitch control).

pub mod component;
mod model;
mod text;
mod voices;

use std::{
    path::{Path, PathBuf},
    sync::Arc,
};

use super::{Capabilities, Engine, EngineError, Format, Request, Sink, VoiceInfo};
use component::Paths;
use model::{Model, SAMPLE_RATE, token_id};
use text::{Accent, G2p, Lexicon};
use voices::{VOICES, Voice};

/// Intra-op threads: past four the gain is small (RTF 0.19 at 4, 0.15 at 8 on a Ryzen 7
/// 5800X3D) and the rest of the machine stays responsive.
const MAX_THREADS: usize = 4;

pub struct Kokoro {
    dir: PathBuf,
    model: Model,
    american: G2p,
    british: G2p,
    /// The last voice's style pack.
    pack: Option<(&'static str, Vec<f32>)>,
}

impl Kokoro {
    /// Loads an installed component version (`component::component(root).current_dir()`).
    pub fn open(dir: &Path) -> Result<Kokoro, EngineError> {
        let paths = Paths::new(dir);
        let dict = std::fs::read_to_string(&paths.dictionary).map_err(|e| {
            EngineError::NotInstalled(format!("{}: {e}", paths.dictionary.display()))
        })?;
        let lexicon = Arc::new(Lexicon::parse(&dict));
        let threads = std::thread::available_parallelism().map_or(1, |n| n.get().min(MAX_THREADS));
        let model = Model::load(&paths.runtime, &paths.model, threads)
            .map_err(EngineError::NotInstalled)?;
        Ok(Kokoro {
            dir: dir.to_owned(),
            model,
            american: G2p::new(lexicon.clone(), Accent::American),
            british: G2p::new(lexicon, Accent::British),
            pack: None,
        })
    }

    fn pack(&mut self, voice: &'static Voice) -> Result<&[f32], EngineError> {
        if self.pack.as_ref().is_none_or(|(id, _)| *id != voice.id) {
            let pack =
                voices::load_pack(&self.dir.join(voice.file())).map_err(EngineError::Voice)?;
            self.pack = Some((voice.id, pack));
        }
        Ok(self
            .pack
            .as_ref()
            .map(|(_, p)| p.as_slice())
            .unwrap_or_default())
    }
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
        "kokoro"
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
        }
    }

    fn synthesize(&mut self, req: &Request, sink: &mut dyn Sink) -> Result<(), EngineError> {
        let voice = Voice::find(&req.voice)
            .ok_or_else(|| EngineError::Voice(format!("no voice {}", req.voice)))?;
        self.pack(voice)?;
        let g2p = match voice.accent() {
            Accent::American => &self.american,
            Accent::British => &self.british,
        };
        let chunks = text::chunks(&req.text, g2p);
        let speed = speed(req.rate);
        if !sink.begin(SAMPLE_RATE, 1, Format::S16) {
            return Ok(());
        }
        let mut utf16 = Utf16 {
            text: &req.text,
            byte: 0,
            unit: 0,
        };
        let mut frame = 0u64;
        let mut last_span = None;
        let mut pcm = Vec::new();
        let mut ids = Vec::with_capacity(text::MAX_TOKENS);
        for chunk in chunks {
            ids.clear();
            ids.extend(chunk.phonemes.chars().filter_map(token_id));
            if ids.is_empty() {
                continue;
            }
            let Some((_, pack)) = &self.pack else {
                break;
            };
            let audio = self
                .model
                .infer(&ids, voices::style(pack, ids.len()), speed)
                .map_err(EngineError::Synthesis)?;
            // Each word starts at its share of the chunk's tokens.
            let tokens = chunk.phonemes.chars().count().max(1) as u64;
            for word in &chunk.words {
                if last_span.as_ref() == Some(&word.span) {
                    continue;
                }
                let at = frame + audio.len() as u64 * word.at as u64 / tokens;
                let (start, end) = (utf16.at(word.span.start), utf16.at(word.span.end));
                if !sink.range(start, end, at) {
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
            frame += pcm.len() as u64;
        }
        sink.done();
        Ok(())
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

    /// Records what the engine sends.
    #[derive(Default)]
    struct Recorder {
        rate: u32,
        samples: Vec<i16>,
        ranges: Vec<(usize, usize, u64)>,
        chunks: usize,
        done: bool,
        cancel_after: Option<usize>,
    }

    impl Sink for Recorder {
        fn begin(&mut self, sample_rate: u32, channels: u16, format: Format) -> bool {
            assert_eq!((channels, format), (1, Format::S16));
            self.rate = sample_rate;
            true
        }
        fn audio(&mut self, samples: &[i16]) -> bool {
            self.samples.extend_from_slice(samples);
            self.chunks += 1;
            self.cancel_after != Some(self.chunks)
        }
        fn range(&mut self, start: usize, end: usize, at: u64) -> bool {
            self.ranges.push((start, end, at));
            true
        }
        fn done(&mut self) {
            self.done = true;
        }
    }

    /// Real synthesis, opt-in: needs the component installed under
    /// `target/kokoro-prefix` (run `cargo run --release -p speech --example kokoro_say`).
    #[test]
    #[ignore]
    fn synthesizes_with_the_installed_component() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/kokoro-prefix");
        let dir = component::component(&root)
            .current_dir()
            .expect("install the component first (examples/kokoro_say.rs)");
        let mut k = Kokoro::open(&dir).unwrap();
        assert!(k.voices().iter().all(|v| v.installed));
        let text = "Hello there. This is a test, with two sentences and a clause.";
        let req = Request {
            text: text.into(),
            voice: "af_heart".into(),
            rate: 1.0,
            pitch: 1.0,
            id: "t".into(),
        };
        let mut r = Recorder::default();
        k.synthesize(&req, &mut r).unwrap();
        assert!(r.done);
        assert_eq!(r.rate, SAMPLE_RATE);
        let secs = r.samples.len() as f64 / SAMPLE_RATE as f64;
        assert!((2.0..10.0).contains(&secs), "{secs} s");
        assert!(r.samples.iter().any(|s| s.unsigned_abs() > 3000), "silent");
        // One range per word, in order, inside the audio.
        assert_eq!(r.ranges.len(), 12);
        assert_eq!(&text[r.ranges[0].0..r.ranges[0].1], "Hello");
        assert!(
            r.ranges
                .windows(2)
                .all(|w| w[0].0 < w[1].0 && w[0].2 <= w[1].2)
        );
        assert!(
            r.ranges
                .iter()
                .all(|r| r.2 < (secs * SAMPLE_RATE as f64) as u64)
        );
        // Faster rate, shorter audio; a British voice works too.
        let mut fast = Recorder::default();
        k.synthesize(
            &Request {
                rate: 2.0,
                voice: "bf_emma".into(),
                ..req.clone()
            },
            &mut fast,
        )
        .unwrap();
        assert!(fast.samples.len() < r.samples.len() * 3 / 4);
        // Cancelling after the first chunk stops without `done`.
        let mut cancel = Recorder {
            cancel_after: Some(1),
            ..Recorder::default()
        };
        k.synthesize(&req, &mut cancel).unwrap();
        assert!(!cancel.done && cancel.chunks == 1);
        assert!(matches!(
            k.synthesize(
                &Request {
                    voice: "zz_nobody".into(),
                    ..req
                },
                &mut Recorder::default()
            ),
            Err(EngineError::Voice(_))
        ));
    }
}
