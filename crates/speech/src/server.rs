//! The helper's clients: the accept loop, one reader thread per client turning calls into
//! queue work (`crate::queue`), listings, and leaving when idle.
//!
//! Engines are looked for at every `ListEngines` ([`Finder`]), so one installed (or one whose
//! service started) after the helper did appears without a restart. A newly found engine
//! gets its queue; one that went away, or whose backing changed, has its queue closed.
//!
//! A `Speak` without a rate or pitch (0) gets the user's defaults, and one without a voice
//! the user's voice for that engine when it speaks the requested language
//! (`droiduin.tts_rate`, `tts_pitch`, `tts_voice_<engine>`, read at each utterance, so a
//! change in the hub applies to the next one), as Android's engine services fill in
//! `Settings.Secure.TTS_DEFAULT_*` for what an app leaves unset.
//!
//! Each client's events are written under its own lock, with a write timeout: a client that
//! stops reading is shut down rather than stalling an engine. When no client has been
//! connected for [`IDLE`], or none is and every process that ever connected is gone (the
//! apps it spoke for have ended: no app of them may come back soon), the helper takes the
//! prefix's lock (`speech::connect`), and leaves unless a connection is already waiting.
//! The accept loop sleeps in `poll` on the listener, an eventfd the client threads signal as
//! a connection ends and, while no client is connected, the connected processes' pidfds,
//! until the idle time is up: nothing wakes it while nothing happens.

use std::{
    io::{self, Write as _},
    os::unix::net::{UnixListener, UnixStream},
    path::Path,
    sync::{
        Arc, Mutex,
        atomic::{AtomicU64, AtomicUsize, Ordering},
    },
    thread,
    time::{Duration, Instant},
};

use rustix::{
    event::{EventfdFlags, PollFd, PollFlags},
    process::{Pid, PidfdFlags},
};
use speech::{
    engine::{Finder, Found, Request},
    protocol::{self, Call, EngineInfo, Event, Speak, VoiceInfo},
};
use std::os::fd::OwnedFd;

use crate::queue::{Client, Outbox, Queue};

/// How long the helper stays without clients.
const IDLE: Duration = Duration::from_secs(180);
/// How long an engine goes without utterances before it lets go of what it loaded.
const ENGINE_IDLE: Duration = Duration::from_secs(180);
/// How long writing one event to a client may block.
const WRITE_TIMEOUT: Duration = Duration::from_secs(5);

struct Slot {
    found: Found,
    info: EngineInfo,
    voices: Vec<VoiceInfo>,
    queue: Queue,
}

/// The engines present, in the order apps see them, and how to find them.
struct Engines {
    finder: Finder,
    slots: Vec<Slot>,
}

impl Engines {
    /// Brings the slots up to date with what the finder sees now.
    fn refresh(&mut self) {
        let found = self.finder.find();
        let mut old = std::mem::take(&mut self.slots);
        for f in found {
            if let Some(i) = old.iter().position(|s| s.found == f) {
                self.slots.push(old.remove(i));
                continue;
            }
            match self.finder.open(&f) {
                Ok(engine) => {
                    let info = EngineInfo {
                        id: engine.id().to_owned(),
                        label: engine.label().to_owned(),
                        capabilities: engine.capabilities(),
                    };
                    let voices = engine.voices();
                    if speech::verbose() {
                        eprintln!(
                            "I/droiduin-speech: engine {} ({} voices)",
                            info.id,
                            voices.len()
                        );
                    }
                    match Queue::start(engine, ENGINE_IDLE) {
                        Ok(queue) => self.slots.push(Slot {
                            found: f,
                            info,
                            voices,
                            queue,
                        }),
                        Err(e) => eprintln!("W/droiduin-speech: {}: {e}", f.id),
                    }
                }
                Err(e) => eprintln!("W/droiduin-speech: {} unavailable: {e}", f.id),
            }
        }
        for gone in old {
            if speech::verbose() {
                eprintln!("I/droiduin-speech: engine {} gone", gone.info.id);
            }
            gone.queue.close();
        }
    }

    fn slot(&self, engine: &str) -> Option<&Slot> {
        self.slots.iter().find(|s| s.info.id == engine)
    }
}

struct Helper {
    engines: Mutex<Engines>,
    prefix: std::path::PathBuf,
    clients: AtomicUsize,
    next_client: AtomicU64,
    /// The processes that connected (`SO_PEERCRED`), while they run, with their pidfds.
    peers: Mutex<Vec<(Pid, OwnedFd)>>,
    /// An eventfd written each time a client's connection ends.
    ended: OwnedFd,
}

/// Serves `listener` until idle.
pub fn serve(listener: UnixListener, prefix: &Path) -> io::Result<()> {
    let helper = Arc::new(Helper {
        engines: Mutex::new(Engines {
            finder: Finder::new(prefix),
            slots: Vec::new(),
        }),
        prefix: prefix.to_owned(),
        clients: AtomicUsize::new(0),
        next_client: AtomicU64::new(1),
        peers: Mutex::new(Vec::new()),
        ended: rustix::event::eventfd(0, EventfdFlags::CLOEXEC | EventfdFlags::NONBLOCK)?,
    });
    listener.set_nonblocking(true)?;
    let mut idle_since = Instant::now();
    // Whether a client was connected at the last turn: the idle time starts when the last goes.
    let mut was_busy = false;
    loop {
        match listener.accept() {
            Ok((stream, _)) => {
                helper.clone().start_client(stream)?;
                continue;
            }
            Err(e) if e.kind() == io::ErrorKind::WouldBlock => {}
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
        let busy = helper.clients.load(Ordering::Acquire) > 0;
        if busy || was_busy {
            idle_since = Instant::now();
        }
        was_busy = busy;
        if !busy && (idle_since.elapsed() >= IDLE || !helper.peers_alive()) {
            let lock = speech::connect::lock(prefix)?;
            match listener.accept() {
                Ok((stream, _)) => {
                    helper.clone().start_client(stream)?;
                    idle_since = Instant::now();
                    continue;
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => {
                    let _ = std::fs::remove_file(lock.socket());
                    if speech::verbose() {
                        eprintln!("I/droiduin-speech: idle, leaving");
                    }
                    return Ok(());
                }
                Err(e) => return Err(e),
            }
        }
        // Wait for a connection, a connection's end or, with none connected, a connected
        // process's end or the end of the idle time.
        let peers = helper.peers.lock().unwrap();
        let mut fds = vec![
            PollFd::new(&listener, PollFlags::IN),
            PollFd::new(&helper.ended, PollFlags::IN),
        ];
        let timeout = (!busy).then(|| {
            fds.extend(peers.iter().map(|(_, fd)| PollFd::new(fd, PollFlags::IN)));
            let left = IDLE.saturating_sub(idle_since.elapsed());
            rustix::event::Timespec {
                tv_sec: left.as_secs() as i64,
                tv_nsec: i64::from(left.subsec_nanos()),
            }
        });
        match rustix::event::poll(&mut fds, timeout.as_ref()) {
            Ok(_) | Err(rustix::io::Errno::INTR) => {}
            Err(e) => return Err(e.into()),
        }
        drop(fds);
        drop(peers);
        let mut count = [0u8; 8];
        let _ = rustix::io::read(&helper.ended, &mut count);
    }
}

impl Helper {
    fn start_client(self: Arc<Helper>, stream: UnixStream) -> io::Result<()> {
        if let Ok(cred) = rustix::net::sockopt::socket_peercred(&stream) {
            self.add_peer(cred.pid);
        }
        stream.set_nonblocking(false)?;
        stream.set_write_timeout(Some(WRITE_TIMEOUT))?;
        let writer = Mutex::new(stream.try_clone()?);
        let out: Outbox = Arc::new(move |event: Event| {
            let mut w = writer.lock().unwrap();
            if protocol::write_frame(&mut *w, &event.encode()).is_err() {
                // Gone or stuck: its reader sees the end and stops its utterances.
                let _ = w.shutdown(std::net::Shutdown::Both);
            }
            let _ = w.flush();
        });
        let client = Client {
            id: self.next_client.fetch_add(1, Ordering::Relaxed),
            out,
        };
        self.clients.fetch_add(1, Ordering::AcqRel);
        thread::Builder::new()
            .name(format!("client-{}", client.id))
            .spawn(move || {
                if let Err(e) = self.read(&stream, &client)
                    && speech::verbose()
                {
                    eprintln!("I/droiduin-speech: client {} ended: {e}", client.id);
                }
                for slot in &self.engines.lock().unwrap().slots {
                    slot.queue.stop(client.id);
                }
                self.clients.fetch_sub(1, Ordering::AcqRel);
                let _ = rustix::io::write(&self.ended, &1u64.to_ne_bytes());
            })?;
        Ok(())
    }

    /// Remembers `pid` as a process that connected, through a pidfd (so a reused pid is
    /// never taken for it); one already gone is not kept.
    fn add_peer(&self, pid: Pid) {
        let mut peers = self.peers.lock().unwrap();
        if peers.iter().any(|(p, _)| *p == pid) {
            return;
        }
        match rustix::process::pidfd_open(pid, PidfdFlags::empty()) {
            Ok(fd) => peers.push((pid, fd)),
            Err(e) if e == rustix::io::Errno::SRCH => {}
            Err(e) => eprintln!(
                "W/droiduin-speech: no pidfd for {}: {e}",
                pid.as_raw_nonzero()
            ),
        }
    }

    /// Whether a process that connected still runs (forgetting those that don't: a pidfd
    /// is readable once its process ended).
    fn peers_alive(&self) -> bool {
        let mut peers = self.peers.lock().unwrap();
        peers.retain(|(_, fd)| {
            let mut poll = [PollFd::new(fd, PollFlags::IN)];
            let zero = rustix::event::Timespec {
                tv_sec: 0,
                tv_nsec: 0,
            };
            !matches!(rustix::event::poll(&mut poll, Some(&zero)), Ok(1))
        });
        !peers.is_empty()
    }

    fn read(&self, mut stream: &UnixStream, client: &Client) -> io::Result<()> {
        let mut buf = Vec::new();
        while protocol::read_frame(&mut stream, &mut buf)? {
            let call = Call::decode(&buf)?;
            self.handle(call, client);
        }
        Ok(())
    }

    fn handle(&self, call: Call, client: &Client) {
        let mut engines = self.engines.lock().unwrap();
        match call {
            Call::ListEngines { req } => {
                engines.refresh();
                let default = self.default_engine(&engines);
                (client.out)(Event::Engines {
                    req,
                    default,
                    engines: engines.slots.iter().map(|s| s.info.clone()).collect(),
                })
            }
            Call::ListVoices { req, engine } => (client.out)(Event::Voices {
                req,
                voices: engines
                    .slot(&engine)
                    .map(|s| s.voices.clone())
                    .unwrap_or_default(),
            }),
            Call::Speak(s) => match engines.slot(&s.engine) {
                Some(slot) => {
                    let (id, flush) = (s.id, s.flush);
                    let store = settings::Store::load(&settings::store_path(&self.prefix))
                        .unwrap_or_default();
                    let req = request(s, &store, &slot.voices);
                    slot.queue.speak(client, id, req, flush);
                }
                None => (client.out)(Event::Failed {
                    id: s.id,
                    code: ERROR_SERVICE,
                }),
            },
            Call::Hold { id, engine, flush } => match engines.slot(&engine) {
                Some(slot) => slot.queue.hold(client, id, flush),
                None => (client.out)(Event::Failed {
                    id,
                    code: ERROR_SERVICE,
                }),
            },
            Call::Release { id } => {
                for slot in &engines.slots {
                    slot.queue.release(client.id, id);
                }
            }
            Call::Stop => {
                for slot in &engines.slots {
                    slot.queue.stop(client.id);
                }
            }
        }
    }

    /// The user's engine (`droiduin.tts_engine`) when this machine has it, else the first.
    fn default_engine(&self, engines: &Engines) -> String {
        let store = settings::Store::load(&settings::store_path(&self.prefix)).ok();
        let chosen = store.as_ref().and_then(|s| s.tts_engine());
        chosen
            .and_then(|id| engines.slot(id))
            .or(engines.slots.first())
            .map(|s| s.info.id.clone())
            .unwrap_or_default()
    }
}

/// The engine's request for `s`, with the user's defaults for what it leaves unset.
fn request(s: Speak, store: &settings::Store, voices: &[VoiceInfo]) -> Request {
    let some = |v: String| (!v.is_empty()).then_some(v);
    let factor = |v: f32, default: Option<f32>| match v > 0.0 && v.is_finite() {
        true => v,
        false => default.unwrap_or(1.0),
    };
    let voice = some(s.voice).or_else(|| {
        let name = store.tts_voice(&s.engine)?;
        let voice = voices.iter().find(|v| v.name == name)?;
        let language = |tag: &str| {
            tag.split(['-', '_'])
                .next()
                .unwrap_or("")
                .to_ascii_lowercase()
        };
        (s.language.is_empty() || language(&s.language) == language(&voice.locale))
            .then(|| name.to_owned())
    });
    Request {
        text: s.text,
        voice,
        language: some(s.language),
        rate: factor(s.rate, store.tts_rate()),
        pitch: factor(s.pitch, store.tts_pitch()),
        volume: s.volume,
    }
}

/// Android's `TextToSpeech.ERROR_SERVICE`.
const ERROR_SERVICE: i32 = -4;

#[cfg(test)]
mod tests {
    use super::*;

    fn speak(voice: &str, language: &str, rate: f32, pitch: f32) -> Speak {
        Speak {
            id: 1,
            engine: "kokoro".into(),
            flush: false,
            text: "Hi.".into(),
            voice: voice.into(),
            language: language.into(),
            rate,
            pitch,
            volume: 1.0,
        }
    }

    #[test]
    fn unset_values_take_the_users_defaults() {
        let voices = [VoiceInfo {
            name: "bf_emma".into(),
            locale: "en-GB".into(),
            ..Default::default()
        }];
        let mut store = settings::Store::default();
        // Nothing stored: Android's normal rate and pitch, the engine's voice.
        let r = request(speak("", "en-US", 0.0, 0.0), &store, &voices);
        assert_eq!((r.rate, r.pitch, r.voice), (1.0, 1.0, None));
        store.set_tts_rate(Some(1.5));
        store.set_tts_pitch(Some(0.8));
        store.set_tts_voice("kokoro", Some("bf_emma"));
        let r = request(speak("", "en-US", 0.0, 0.0), &store, &voices);
        assert_eq!((r.rate, r.pitch), (1.5, 0.8));
        assert_eq!(r.voice.as_deref(), Some("bf_emma"));
        // What the app set wins, as on Android (not multiplied).
        let r = request(speak("af_heart", "en-US", 2.0, 1.0), &store, &voices);
        assert_eq!((r.rate, r.pitch), (2.0, 1.0));
        assert_eq!(r.voice.as_deref(), Some("af_heart"));
        // The default voice only for its own language, and only one the engine has.
        let r = request(speak("", "de-DE", 0.0, 0.0), &store, &voices);
        assert_eq!(r.voice, None);
        store.set_tts_voice("kokoro", Some("gone"));
        assert_eq!(
            request(speak("", "", 0.0, 0.0), &store, &voices).voice,
            None
        );
    }
    #[test]
    fn stays_only_while_a_process_that_connected_runs() {
        let helper = Helper {
            engines: Mutex::new(Engines {
                finder: Finder::new(Path::new("/nonexistent")),
                slots: Vec::new(),
            }),
            prefix: "/nonexistent".into(),
            clients: AtomicUsize::new(0),
            next_client: AtomicU64::new(1),
            peers: Mutex::new(Vec::new()),
            ended: rustix::event::eventfd(0, EventfdFlags::CLOEXEC).unwrap(),
        };
        let pid = |c: &std::process::Child| Pid::from_raw(c.id() as i32).unwrap();
        let mut gone = std::process::Command::new("true").spawn().unwrap();
        gone.wait().unwrap();
        helper.add_peer(pid(&gone));
        assert!(!helper.peers_alive());
        let mut running = std::process::Command::new("sleep")
            .arg("60")
            .spawn()
            .unwrap();
        helper.add_peer(pid(&running));
        helper.add_peer(rustix::process::getpid());
        helper.add_peer(rustix::process::getpid());
        assert!(helper.peers_alive());
        assert_eq!(helper.peers.lock().unwrap().len(), 2);
        running.kill().unwrap();
        running.wait().unwrap();
        assert!(helper.peers_alive());
        let peers: Vec<Pid> = helper.peers.lock().unwrap().iter().map(|p| p.0).collect();
        assert_eq!(peers, [rustix::process::getpid()]);
    }
}
