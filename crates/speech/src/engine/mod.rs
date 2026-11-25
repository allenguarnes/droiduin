//! The engine boundary: what every text-to-speech engine provides (voices, capabilities,
//! synthesis into a [`Sink`]). Each engine is its own Android TTS engine.

pub mod kokoro;

use std::fmt;

/// One voice an engine offers (`android.speech.tts.Voice`).
#[derive(Debug, Clone, PartialEq)]
pub struct VoiceInfo {
    pub name: String,
    /// BCP-47, e.g. `en-US`.
    pub locale: String,
    /// `Voice.QUALITY_*` (100 very low ... 500 very high).
    pub quality: u32,
    /// `Voice.LATENCY_*` (100 very low ... 500 very high).
    pub latency: u32,
    pub network_required: bool,
    pub features: Vec<String>,
    pub installed: bool,
}

/// What an engine can do.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Capabilities {
    /// Produces PCM for the caller to play (or write to a file), rather than playing itself.
    pub returns_audio: bool,
    /// Reports word-level ranges (not just sentence or clause ranges).
    pub word_ranges: bool,
    /// Sends text over the network.
    pub network: bool,
}

/// One utterance to speak.
#[derive(Debug, Clone, PartialEq)]
pub struct Request {
    pub text: String,
    pub voice: String,
    /// Android speech rate: 1.0 is normal.
    pub rate: f32,
    /// Android pitch: 1.0 is normal.
    pub pitch: f32,
    pub id: String,
}

/// PCM sample formats.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Format {
    /// Signed 16-bit, native endian, interleaved.
    S16,
}

/// Where synthesis goes. Every method but `done` returns false to cancel the utterance.
pub trait Sink {
    fn begin(&mut self, sample_rate: u32, channels: u16, format: Format) -> bool;
    fn audio(&mut self, samples: &[i16]) -> bool;
    /// The text `start_char..end_char` (UTF-16 code units, as Android's `onRangeStart`)
    /// starts being heard at audio frame `at_frame` (frames since `begin`).
    fn range(&mut self, start_char: usize, end_char: usize, at_frame: u64) -> bool;
    fn done(&mut self);
}

#[derive(Debug)]
pub enum EngineError {
    /// No such voice, or it isn't installed.
    Voice(String),
    /// The engine's files are missing or damaged.
    NotInstalled(String),
    Synthesis(String),
}

impl fmt::Display for EngineError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            EngineError::Voice(m) => write!(f, "voice: {m}"),
            EngineError::NotInstalled(m) => write!(f, "not installed: {m}"),
            EngineError::Synthesis(m) => write!(f, "synthesis: {m}"),
        }
    }
}

impl std::error::Error for EngineError {}

pub trait Engine: Send {
    /// Stable id, e.g. `kokoro`.
    fn id(&self) -> &'static str;
    /// Shown to users, e.g. `Droiduin Natural voices`.
    fn label(&self) -> &str;
    fn voices(&self) -> Vec<VoiceInfo>;
    fn capabilities(&self) -> Capabilities;
    fn synthesize(&mut self, req: &Request, sink: &mut dyn Sink) -> Result<(), EngineError>;
}
