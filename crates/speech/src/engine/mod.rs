//! Speech engines: what the helper's core (its queues) drives. An engine knows nothing of
//! apps, sockets or queues: it lists its voices and speaks one [`Request`] at a time into a
//! [`Sink`]. Each engine appears to apps as an Android TTS engine of its own.
//!
//! An engine either returns audio (16-bit PCM through [`Sink::begin`] and [`Sink::audio`], which
//! the app plays or writes to a file) or plays itself ([`Sink::started`] when its sound
//! begins; `synthesize` returns when it ends). [`Finder`] tells which engines this machine has
//! now, in the order apps see them: they come and go as their backing does (a component
//! installed, speech-dispatcher's socket appearing).

mod fake;
pub mod kokoro;
mod speechd;

use std::path::{Path, PathBuf};

pub use crate::protocol::{Capabilities, VoiceInfo};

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
    fn begin(&mut self, sample_rate: u32, channels: u16) -> bool;
    /// More audio, after [`Sink::begin`].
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
    /// Nothing was spoken for a while: let go of what the next request can get back (a loaded
    /// model, a connection).
    fn idle(&mut self) {}
}

/// An engine this machine has now: its id and what backs it. An engine whose backing changes
/// (another component version, another socket) is a new engine.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Found {
    pub id: &'static str,
    pub backing: PathBuf,
}

/// Finds the engines of a prefix as they come and go.
pub struct Finder {
    prefix_root: PathBuf,
    /// The Kokoro version directory last checked, and whether it verified.
    kokoro_checked: Option<(PathBuf, bool)>,
}

impl Finder {
    pub fn new(prefix_root: &Path) -> Finder {
        Finder {
            prefix_root: prefix_root.to_owned(),
            kokoro_checked: None,
        }
    }

    /// The engines present now, in the order apps see them. Cheap after the first call for a
    /// given Kokoro version, which verifies its files once.
    pub fn find(&mut self) -> Vec<Found> {
        let mut found = Vec::new();
        if let Some(socket) = speechd::socket().filter(|s| s.exists()) {
            found.push(Found {
                id: speechd::ID,
                backing: socket,
            });
        }
        if let Some(dir) = kokoro::component(&self.prefix_root).current_dir() {
            if self.kokoro_checked.as_ref().is_none_or(|(d, _)| *d != dir) {
                let ok = match kokoro::component::verify(&dir) {
                    Ok(()) => true,
                    Err(e) => {
                        eprintln!("W/droiduin-speech: Natural voices damaged, not offered: {e}");
                        false
                    }
                };
                self.kokoro_checked = Some((dir.clone(), ok));
            }
            if self.kokoro_checked.as_ref().is_some_and(|(_, ok)| *ok) {
                found.push(Found {
                    id: kokoro::ID,
                    backing: dir,
                });
            }
        }
        if fake::enabled() {
            found.push(Found {
                id: fake::ID,
                backing: PathBuf::new(),
            });
        }
        found
    }

    /// Opens a found engine.
    pub fn open(&self, found: &Found) -> Result<Box<dyn Engine>, String> {
        match found.id {
            speechd::ID => speechd::Speechd::open(&found.backing)
                .map(|e| Box::new(e) as Box<dyn Engine>)
                .map_err(|e| format!("speech-dispatcher: {e}")),
            kokoro::ID => Ok(Box::new(kokoro::Kokoro::new(&found.backing))),
            fake::ID => Ok(Box::new(fake::Fake)),
            id => Err(format!("no engine {id}")),
        }
    }
}
