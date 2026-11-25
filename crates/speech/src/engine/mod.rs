//! Speech engines: what the helper's core ([`crate::queue`]) drives. An engine knows nothing
//! of apps, sockets or queues: it lists its voices and speaks one [`Request`] at a time into a
//! [`Sink`]. Each engine appears to apps as an Android TTS engine of its own.
//!
//! An engine either returns audio (16-bit PCM through [`Sink::begin`] and [`Sink::audio`], which
//! the app plays or writes to a file) or plays itself ([`Sink::started`] when its sound
//! begins; `synthesize` returns when it ends). [`available`] lists the engines this machine
//! has, in the order apps see them.

pub mod speechd;

pub use speech::protocol::{Capabilities, VoiceInfo};

/// One utterance for an engine.
#[derive(Debug, Clone, PartialEq)]
pub struct Request {
    pub text: String,
    /// A name from [`Engine::voices`]; `None` for the engine's choice.
    pub voice: Option<String>,
    /// BCP-47 tag; `None` for the engine's choice.
    pub language: Option<String>,
    /// Android's speech rate: 1.0 is normal, 2.0 twice as fast.
    pub rate: f32,
    /// Android's pitch: 1.0 is normal.
    pub pitch: f32,
    /// 0.0 to 1.0; engines that return audio leave it to the app.
    pub volume: f32,
}

/// Where an engine's output goes. Every call returns false once the request is cancelled;
/// the engine should then return `Ok(())` promptly.
pub trait Sink {
    /// Audio to follow is 16-bit signed PCM at `sample_rate`, `channels` interleaved.
    #[allow(dead_code)] // engines that return audio (Kokoro); speech-dispatcher plays itself
    fn begin(&mut self, sample_rate: u32, channels: u16) -> bool;
    /// More audio, after [`Sink::begin`].
    #[allow(dead_code)] // as `begin`
    fn audio(&mut self, samples: &[i16]) -> bool;
    /// `start..end` (UTF-16 code units of the request's text) is heard from audio frame
    /// `frame` on (0 for an engine that plays itself).
    fn range(&mut self, start: u32, end: u32, frame: u32) -> bool;
    /// An engine that plays itself: its sound began.
    fn started(&mut self) -> bool;
    /// Whether the request was cancelled, for an engine that waits on its own playback.
    fn cancelled(&self) -> bool;
}

/// Why an engine failed a request.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum EngineError {
    /// The request can't be served (unknown voice, unsupported input).
    InvalidRequest(String),
    /// Synthesis failed.
    #[allow(dead_code)] // engines that synthesize here (Kokoro)
    Synthesis(String),
    /// The engine's backing service failed or went away.
    Service(String),
    /// A network voice couldn't reach its server.
    #[allow(dead_code)] // network engines
    Network(String),
}

impl EngineError {
    /// Android's `TextToSpeech.ERROR_*` code.
    pub fn code(&self) -> i32 {
        match self {
            EngineError::InvalidRequest(_) => -8,
            EngineError::Synthesis(_) => -3,
            EngineError::Service(_) => -4,
            EngineError::Network(_) => -6,
        }
    }
}

impl std::fmt::Display for EngineError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let (kind, why) = match self {
            EngineError::InvalidRequest(w) => ("invalid request", w),
            EngineError::Synthesis(w) => ("synthesis failed", w),
            EngineError::Service(w) => ("service failed", w),
            EngineError::Network(w) => ("network failed", w),
        };
        write!(f, "{kind}: {why}")
    }
}

pub trait Engine: Send {
    /// Stable id: `speechd`, `kokoro`. Apps see the engine as `droiduin.speech.<id>`.
    fn id(&self) -> &'static str;
    /// Shown to apps as the Android engine's label.
    fn label(&self) -> &str;
    fn voices(&self) -> Vec<VoiceInfo>;
    fn capabilities(&self) -> Capabilities;
    /// Speaks `req` into `sink`, returning when it is done or cancelled.
    fn synthesize(&mut self, req: &Request, sink: &mut dyn Sink) -> Result<(), EngineError>;
}

/// The engines this machine has, in the order apps see them.
pub fn available() -> Vec<Box<dyn Engine>> {
    let mut engines: Vec<Box<dyn Engine>> = Vec::new();
    match speechd::Speechd::open() {
        Ok(Some(engine)) => engines.push(Box::new(engine)),
        Ok(None) => {}
        Err(e) => eprintln!("W/droiduin-speech: speech-dispatcher unavailable: {e}"),
    }
    engines
}
