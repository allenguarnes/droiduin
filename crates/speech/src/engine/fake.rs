//! A deterministic engine that returns audio, for tests only: offered when
//! `DROIDUIN_SPEECH_FAKE_ENGINE=1` reaches the helper (from the app or test that starts it),
//! never otherwise. It lets the in-app audio path (playback, `synthesizeToFile`, word ranges)
//! run end to end without a model.
//!
//! Each whitespace-separated word is [`WORD_FRAMES`] of 16 kHz mono audio: a 440 Hz tone for
//! the first four fifths, then silence, with the word's range reported at its first frame.
//! Rate is ignored, so durations are exact: n words are n × 0.25 s. It has no pitch of its
//! own: the helper shifts its audio (`crate::pitch` in the helper), as Kokoro's. With
//! diagnostic lines on, it logs each request's rate and pitch.

use super::{Capabilities, Engine, EngineError, Request, Sink, VoiceInfo};

pub const ID: &str = "fake";
pub const SAMPLE_RATE: u32 = 16_000;
/// A quarter second per word.
pub const WORD_FRAMES: usize = SAMPLE_RATE as usize / 4;

/// Whether the helper offers it (`DROIDUIN_SPEECH_FAKE_ENGINE=1`).
pub fn enabled() -> bool {
    std::env::var_os("DROIDUIN_SPEECH_FAKE_ENGINE").is_some_and(|v| v == "1")
}

pub struct Fake;

impl Engine for Fake {
    fn id(&self) -> &'static str {
        ID
    }

    fn label(&self) -> &str {
        "Droiduin test voices"
    }

    fn voices(&self) -> Vec<VoiceInfo> {
        vec![VoiceInfo {
            name: "fake-tone".into(),
            locale: "en-US".into(),
            quality: 300,
            latency: 100,
            network_required: false,
            features: Vec::new(),
            installed: true,
        }]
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
        if req.voice.as_deref().is_some_and(|v| v != "fake-tone") {
            return Err(EngineError::InvalidRequest("no such voice".into()));
        }
        if crate::verbose() {
            eprintln!(
                "I/droiduin-speech: fake: rate {} pitch {}",
                req.rate, req.pitch
            );
        }
        if !sink.begin(SAMPLE_RATE, 1) {
            return Ok(());
        }
        let word = tone();
        let mut frame = 0u32;
        for (start, end) in words(&req.text) {
            if !sink.range(start, end, frame) || !sink.audio(&word) {
                return Ok(());
            }
            frame += WORD_FRAMES as u32;
        }
        Ok(())
    }
}

/// One word's audio.
fn tone() -> Vec<i16> {
    let sounding = WORD_FRAMES * 4 / 5;
    (0..WORD_FRAMES)
        .map(|i| {
            if i < sounding {
                let t = i as f32 / SAMPLE_RATE as f32;
                ((t * 440.0 * std::f32::consts::TAU).sin() * 8000.0) as i16
            } else {
                0
            }
        })
        .collect()
}

/// Words as UTF-16 ranges of `text`.
fn words(text: &str) -> Vec<(u32, u32)> {
    let mut out = Vec::new();
    let (mut at, mut start) = (0u32, None);
    for c in text.chars() {
        if c.is_whitespace() {
            if let Some(s) = start.take() {
                out.push((s, at));
            }
        } else {
            start.get_or_insert(at);
        }
        at += c.len_utf16() as u32;
    }
    if let Some(s) = start {
        out.push((s, at));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Default)]
    struct Recorder {
        format: Option<(u32, u16)>,
        frames: usize,
        ranges: Vec<(u32, u32, u32)>,
        stop_after: Option<usize>,
    }

    impl Sink for Recorder {
        fn begin(&mut self, rate: u32, channels: u16) -> bool {
            self.format = Some((rate, channels));
            true
        }
        fn audio(&mut self, samples: &[i16]) -> bool {
            self.frames += samples.len();
            self.stop_after != Some(self.frames)
        }
        fn range(&mut self, start: u32, end: u32, frame: u32) -> bool {
            self.ranges.push((start, end, frame));
            true
        }
        fn started(&mut self) -> bool {
            true
        }
        fn cancelled(&self) -> bool {
            false
        }
    }

    fn req(text: &str) -> Request {
        Request {
            text: text.into(),
            voice: None,
            language: None,
            rate: 1.0,
            pitch: 1.0,
            volume: 1.0,
        }
    }

    #[test]
    fn a_tone_per_word_with_ranges() {
        let mut r = Recorder::default();
        Fake.synthesize(&req(" Héllo 😀 there"), &mut r).unwrap();
        assert_eq!(r.format, Some((16_000, 1)));
        assert_eq!(r.frames, 3 * WORD_FRAMES);
        assert_eq!(
            r.ranges,
            [(1, 6, 0), (7, 9, 4000), (10, 15, 8000)],
            "UTF-16 offsets, one word per quarter second"
        );
        assert!(tone().iter().any(|s| s.unsigned_abs() > 7000));
    }

    #[test]
    fn stops_when_the_sink_says_so() {
        let mut r = Recorder {
            stop_after: Some(WORD_FRAMES),
            ..Recorder::default()
        };
        Fake.synthesize(&req("a b c"), &mut r).unwrap();
        assert_eq!(r.frames, WORD_FRAMES);
        let mut bad = req("a");
        bad.voice = Some("other".into());
        assert!(Fake.synthesize(&bad, &mut Recorder::default()).is_err());
    }
}
