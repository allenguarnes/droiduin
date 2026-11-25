//! The Speech page's side of the prefix's `droiduin-speech` helper (`speech::connect`, the
//! `droiduin-speech` beside the hub, started when none runs): which engines and voices this
//! machine has now, and speaking the preview. Blocking; the page calls these on threads.
//!
//! An engine that returns audio sends it here, and it plays through [`Playback`]; one that
//! plays itself (speech-dispatcher) needs nothing more than the events.

use std::{
    os::unix::net::UnixStream,
    path::Path,
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    time::Duration,
};

use speech::protocol::{self, Call, EngineInfo, Event, Speak, VoiceInfo};

use super::playback::Playback;

/// The sentence the preview speaks (Android's `ACTION_GET_SAMPLE_TEXT` gives the same).
pub const SAMPLE: &str = "This is an example of speech synthesis.";

/// How long a reply may take: the first utterance of an engine loads its model.
const REPLY_TIMEOUT: Duration = Duration::from_secs(60);

/// An engine the helper offers, with its voices.
#[derive(Debug, Clone)]
pub struct Engine {
    pub info: EngineInfo,
    pub voices: Vec<VoiceInfo>,
}

/// The helper's engines, in its order, and the one apps get by default.
#[derive(Debug, Clone, Default)]
pub struct Listing {
    pub default: String,
    pub engines: Vec<Engine>,
}

impl Listing {
    pub fn engine(&self, id: &str) -> Option<&Engine> {
        self.engines.iter().find(|e| e.info.id == id)
    }
}

fn connect(root: &Path) -> Result<UnixStream, String> {
    let stream = speech::connect::connect(root).map_err(|e| format!("the speech helper: {e}"))?;
    stream
        .set_read_timeout(Some(REPLY_TIMEOUT))
        .map_err(|e| e.to_string())?;
    Ok(stream)
}

fn send(stream: &mut UnixStream, call: &Call) -> Result<(), String> {
    protocol::write_frame(stream, &call.encode()).map_err(|e| format!("the speech helper: {e}"))
}

fn next(stream: &mut UnixStream, buf: &mut Vec<u8>) -> Result<Event, String> {
    match protocol::read_frame(stream, buf) {
        Ok(true) => Event::decode(buf).map_err(|e| e.to_string()),
        Ok(false) => Err("the speech helper hung up".into()),
        Err(e) => Err(format!("the speech helper: {e}")),
    }
}

/// The engines and voices the helper has now.
pub fn list(root: &Path) -> Result<Listing, String> {
    let mut stream = connect(root)?;
    let mut buf = Vec::new();
    send(&mut stream, &Call::ListEngines { req: 1 })?;
    let (default, infos) = loop {
        if let Event::Engines {
            req: 1,
            default,
            engines,
        } = next(&mut stream, &mut buf)?
        {
            break (default, engines);
        }
    };
    let mut engines = Vec::with_capacity(infos.len());
    for (req, info) in (2..).zip(infos) {
        send(
            &mut stream,
            &Call::ListVoices {
                req,
                engine: info.id.clone(),
            },
        )?;
        let voices = loop {
            if let Event::Voices { req: r, voices } = next(&mut stream, &mut buf)?
                && r == req
            {
                break voices;
            }
        };
        engines.push(Engine { info, voices });
    }
    Ok(Listing { default, engines })
}

/// What the preview says it with.
#[derive(Debug, Clone, PartialEq)]
pub struct Utterance {
    pub engine: String,
    /// Empty for the engine's choice.
    pub voice: String,
    /// The voice's language (BCP-47), empty for the engine's choice.
    pub language: String,
    pub rate: f32,
    pub pitch: f32,
}

/// Stops a running preview from another thread.
#[derive(Default)]
pub struct Stopper {
    stopped: AtomicBool,
    stream: Mutex<Option<UnixStream>>,
    playback: Mutex<Option<Arc<Playback>>>,
}

impl Stopper {
    pub fn stop(&self) {
        self.stopped.store(true, Ordering::SeqCst);
        if let Some(stream) = self.stream.lock().unwrap().as_mut() {
            _ = send(stream, &Call::Stop);
        }
        if let Some(playback) = self.playback.lock().unwrap().as_ref() {
            playback.stop();
        }
    }

    fn stopped(&self) -> bool {
        self.stopped.load(Ordering::SeqCst)
    }
}

/// How a preview ended.
#[derive(Debug, PartialEq)]
pub enum Spoken {
    /// Played out; the audio frames played here (0 for an engine that plays itself).
    Done(u64),
    Stopped,
}

/// Speaks [`SAMPLE`] as `u` says and waits until it was heard, or stopped through `stopper`.
pub fn speak(root: &Path, u: &Utterance, stopper: &Stopper) -> Result<Spoken, String> {
    let mut stream = connect(root)?;
    *stopper.stream.lock().unwrap() = Some(stream.try_clone().map_err(|e| e.to_string())?);
    if stopper.stopped() {
        return Ok(Spoken::Stopped);
    }
    send(
        &mut stream,
        &Call::Speak(Speak {
            id: 1,
            engine: u.engine.clone(),
            flush: true,
            text: SAMPLE.into(),
            voice: u.voice.clone(),
            language: u.language.clone(),
            rate: u.rate,
            pitch: u.pitch,
            volume: 1.0,
        }),
    )?;
    let mut buf = Vec::new();
    let mut playback: Option<Arc<Playback>> = None;
    loop {
        match next(&mut stream, &mut buf)? {
            Event::Format {
                sample_rate,
                channels,
                ..
            } => {
                let p = Arc::new(Playback::start(sample_rate, channels));
                *stopper.playback.lock().unwrap() = Some(p.clone());
                if stopper.stopped() {
                    p.stop();
                }
                playback = Some(p);
            }
            Event::Audio { samples, .. } => {
                if let Some(p) = &playback {
                    p.push(&samples);
                }
            }
            Event::Done { .. } => break,
            Event::Stopped { .. } => return Ok(Spoken::Stopped),
            Event::Failed { code, .. } => {
                return Err(format!("the engine failed (TextToSpeech error {code})"));
            }
            _ => {}
        }
    }
    let Some(p) = playback else {
        return Ok(Spoken::Done(0));
    };
    p.end();
    let frames = p.wait();
    Ok(match stopper.stopped() {
        true => Spoken::Stopped,
        false => Spoken::Done(frames),
    })
}
