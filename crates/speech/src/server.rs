//! The helper's clients: the accept loop, one reader thread per client turning calls into
//! queue work (`crate::queue`), listings, and leaving when idle.
//!
//! Each client's events are written under its own lock, with a write timeout: a client that
//! stops reading is shut down rather than stalling an engine. When no client has been
//! connected for [`IDLE`], the helper takes the prefix's lock (`speech::connect`), and leaves
//! unless a connection is already waiting.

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

use speech::protocol::{self, Call, EngineInfo, Event, VoiceInfo};

use crate::{
    engine::{Engine, Request},
    queue::{Client, Outbox, Queue},
};

/// How long the helper stays without clients.
const IDLE: Duration = Duration::from_secs(180);
/// How long writing one event to a client may block.
const WRITE_TIMEOUT: Duration = Duration::from_secs(5);

struct Slot {
    info: EngineInfo,
    voices: Vec<VoiceInfo>,
    queue: Queue,
}

struct Helper {
    slots: Vec<Slot>,
    prefix: std::path::PathBuf,
    clients: AtomicUsize,
    next_client: AtomicU64,
}

/// Serves `listener` until idle.
pub fn serve(
    listener: UnixListener,
    prefix: &Path,
    engines: Vec<Box<dyn Engine>>,
) -> io::Result<()> {
    let mut slots = Vec::with_capacity(engines.len());
    for engine in engines {
        let info = EngineInfo {
            id: engine.id().to_owned(),
            label: engine.label().to_owned(),
            capabilities: engine.capabilities(),
        };
        let voices = engine.voices();
        slots.push(Slot {
            info,
            voices,
            queue: Queue::start(engine)?,
        });
    }
    let helper = Arc::new(Helper {
        slots,
        prefix: prefix.to_owned(),
        clients: AtomicUsize::new(0),
        next_client: AtomicU64::new(1),
    });
    listener.set_nonblocking(true)?;
    let mut idle_since = Instant::now();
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
        if helper.clients.load(Ordering::Acquire) > 0 {
            idle_since = Instant::now();
        } else if idle_since.elapsed() >= IDLE {
            let lock = speech::connect::lock(prefix)?;
            match listener.accept() {
                Ok((stream, _)) => {
                    helper.clone().start_client(stream)?;
                    idle_since = Instant::now();
                    continue;
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => {
                    let _ = std::fs::remove_file(lock.socket());
                    if crate::verbose() {
                        eprintln!("I/droiduin-speech: idle, leaving");
                    }
                    return Ok(());
                }
                Err(e) => return Err(e),
            }
        }
        // Wait for a connection, waking to check idleness.
        let mut fds = [rustix::event::PollFd::new(
            &listener,
            rustix::event::PollFlags::IN,
        )];
        let timeout = rustix::event::Timespec {
            tv_sec: 1,
            tv_nsec: 0,
        };
        match rustix::event::poll(&mut fds, Some(&timeout)) {
            Ok(_) | Err(rustix::io::Errno::INTR) => {}
            Err(e) => return Err(e.into()),
        }
    }
}

impl Helper {
    fn start_client(self: Arc<Helper>, stream: UnixStream) -> io::Result<()> {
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
                    && crate::verbose()
                {
                    eprintln!("I/droiduin-speech: client {} ended: {e}", client.id);
                }
                for slot in &self.slots {
                    slot.queue.stop(client.id);
                }
                self.clients.fetch_sub(1, Ordering::AcqRel);
            })?;
        Ok(())
    }

    fn read(&self, mut stream: &UnixStream, client: &Client) -> io::Result<()> {
        let mut buf = Vec::new();
        while protocol::read_frame(&mut stream, &mut buf)? {
            let call = Call::decode(&buf)?;
            self.handle(call, client);
        }
        Ok(())
    }

    fn slot(&self, engine: &str) -> Option<&Slot> {
        self.slots.iter().find(|s| s.info.id == engine)
    }

    fn handle(&self, call: Call, client: &Client) {
        match call {
            Call::ListEngines { req } => (client.out)(Event::Engines {
                req,
                default: self.default_engine(),
                engines: self.slots.iter().map(|s| s.info.clone()).collect(),
            }),
            Call::ListVoices { req, engine } => (client.out)(Event::Voices {
                req,
                voices: self
                    .slot(&engine)
                    .map(|s| s.voices.clone())
                    .unwrap_or_default(),
            }),
            Call::Speak(s) => match self.slot(&s.engine) {
                Some(slot) => {
                    let some = |v: String| (!v.is_empty()).then_some(v);
                    let req = Request {
                        text: s.text,
                        voice: some(s.voice),
                        language: some(s.language),
                        rate: s.rate,
                        pitch: s.pitch,
                        volume: s.volume,
                    };
                    slot.queue.speak(client, s.id, req, s.flush);
                }
                None => (client.out)(Event::Failed {
                    id: s.id,
                    code: ERROR_SERVICE,
                }),
            },
            Call::Hold { id, engine, flush } => match self.slot(&engine) {
                Some(slot) => slot.queue.hold(client, id, flush),
                None => (client.out)(Event::Failed {
                    id,
                    code: ERROR_SERVICE,
                }),
            },
            Call::Release { id } => {
                for slot in &self.slots {
                    slot.queue.release(client.id, id);
                }
            }
            Call::Stop => {
                for slot in &self.slots {
                    slot.queue.stop(client.id);
                }
            }
        }
    }

    /// The user's engine (`droiduin.tts_engine`) when this machine has it, else the first.
    fn default_engine(&self) -> String {
        let store = settings::Store::load(&settings::store_path(&self.prefix)).ok();
        let chosen = store.as_ref().and_then(|s| s.tts_engine());
        chosen
            .and_then(|id| self.slot(id))
            .or(self.slots.first())
            .map(|s| s.info.id.clone())
            .unwrap_or_default()
    }
}

/// Android's `TextToSpeech.ERROR_SERVICE`.
const ERROR_SERVICE: i32 = -4;
