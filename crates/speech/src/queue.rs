//! One engine's utterance queue and the thread that speaks it, as an Android engine service
//! queues: one utterance at a time, in arrival order across all clients, with a client's
//! `flush` and `stop` touching only that client's utterances (protocol semantics in
//! `speech::protocol`).
//!
//! A cancelled current utterance is told through its sink ([`Sink::cancelled`] and the
//! sink's calls returning false) and ends with `Stopped` once the engine returns; dropped
//! queued ones end with `Stopped` (`started` false) at once. A `Hold` waits for the client's
//! release (or a cancel) on the queue's condition variable.

use std::{
    collections::VecDeque,
    sync::{
        Arc, Condvar, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    thread,
};

use speech::protocol::Event;

use crate::engine::{Engine, Request, Sink};

/// Where a client's events go.
pub type Outbox = Arc<dyn Fn(Event) + Send + Sync>;

/// A client of the queue: its id (unique in the helper) and outbox.
#[derive(Clone)]
pub struct Client {
    pub id: u64,
    pub out: Outbox,
}

enum Kind {
    Speak(Request),
    Hold,
}

struct Item {
    client: Client,
    id: u32,
    kind: Kind,
}

struct Current {
    client: u64,
    id: u32,
    cancel: Arc<AtomicBool>,
    released: bool,
}

#[derive(Default)]
struct State {
    items: VecDeque<Item>,
    current: Option<Current>,
}

struct Shared {
    state: Mutex<State>,
    changed: Condvar,
}

/// One engine's queue; its thread runs for the life of the helper.
pub struct Queue {
    shared: Arc<Shared>,
}

impl Queue {
    /// Starts `engine`'s thread.
    pub fn start(mut engine: Box<dyn Engine>) -> std::io::Result<Queue> {
        let shared = Arc::new(Shared {
            state: Mutex::new(State::default()),
            changed: Condvar::new(),
        });
        let worker = shared.clone();
        let returns_audio = engine.capabilities().returns_audio;
        thread::Builder::new()
            .name(format!("engine-{}", engine.id()))
            .spawn(move || {
                loop {
                    let (item, cancel) = worker.next();
                    worker.speak(engine.as_mut(), returns_audio, item, &cancel);
                }
            })?;
        Ok(Queue { shared })
    }

    /// Queues `req` as `client`'s utterance `id`, after dropping the client's others when
    /// `flush`.
    pub fn speak(&self, client: &Client, id: u32, req: Request, flush: bool) {
        self.push(client, id, Kind::Speak(req), flush);
    }

    /// Queues a hold `id` (see the module docs).
    pub fn hold(&self, client: &Client, id: u32, flush: bool) {
        self.push(client, id, Kind::Hold, flush);
    }

    /// Ends `client`'s hold `id` if it is the current utterance.
    pub fn release(&self, client: u64, id: u32) {
        let mut state = self.shared.state.lock().unwrap();
        if let Some(c) = &mut state.current
            && c.client == client
            && c.id == id
        {
            c.released = true;
            self.shared.changed.notify_all();
        }
    }

    /// Drops `client`'s queued utterances and stops its current one.
    pub fn stop(&self, client: u64) {
        let dropped = {
            let mut state = self.shared.state.lock().unwrap();
            self.shared.flush(&mut state, client)
        };
        for item in dropped {
            (item.client.out)(Event::Stopped {
                id: item.id,
                started: false,
            });
        }
    }

    fn push(&self, client: &Client, id: u32, kind: Kind, flush: bool) {
        let dropped = {
            let mut state = self.shared.state.lock().unwrap();
            let dropped = if flush {
                self.shared.flush(&mut state, client.id)
            } else {
                Vec::new()
            };
            state.items.push_back(Item {
                client: client.clone(),
                id,
                kind,
            });
            self.shared.changed.notify_all();
            dropped
        };
        for item in dropped {
            (item.client.out)(Event::Stopped {
                id: item.id,
                started: false,
            });
        }
    }
}

impl Shared {
    /// Removes `client`'s queued items (returned) and cancels its current one.
    fn flush(&self, state: &mut State, client: u64) -> Vec<Item> {
        if let Some(c) = &state.current
            && c.client == client
        {
            c.cancel.store(true, Ordering::Release);
            self.changed.notify_all();
        }
        let (dropped, kept) = state.items.drain(..).partition(|i| i.client.id == client);
        state.items = kept;
        dropped.into()
    }

    /// Waits for the next item and makes it current.
    fn next(&self) -> (Item, Arc<AtomicBool>) {
        let mut state = self.state.lock().unwrap();
        loop {
            if let Some(item) = state.items.pop_front() {
                let cancel = Arc::new(AtomicBool::new(false));
                state.current = Some(Current {
                    client: item.client.id,
                    id: item.id,
                    cancel: cancel.clone(),
                    released: false,
                });
                return (item, cancel);
            }
            state = self.changed.wait(state).unwrap();
        }
    }

    fn speak(&self, engine: &mut dyn Engine, returns_audio: bool, item: Item, cancel: &AtomicBool) {
        let out = &item.client.out;
        let id = item.id;
        let mut sink = Output {
            out,
            id,
            cancel,
            started: false,
        };
        let result = match &item.kind {
            Kind::Speak(req) => {
                if returns_audio {
                    sink.started();
                }
                engine.synthesize(req, &mut sink)
            }
            Kind::Hold => {
                sink.started();
                let mut state = self.state.lock().unwrap();
                while !state.current.as_ref().unwrap().released && !cancel.load(Ordering::Acquire) {
                    state = self.changed.wait(state).unwrap();
                }
                Ok(())
            }
        };
        let started = sink.started;
        // Not current any more before the last event: a client hearing `Done` may release or
        // flush at once.
        self.state.lock().unwrap().current = None;
        match result {
            _ if cancel.load(Ordering::Acquire) => out(Event::Stopped { id, started }),
            Ok(()) => {
                if !started {
                    // An engine that played nothing (empty text) still pairs Started with Done.
                    out(Event::Started { id });
                }
                out(Event::Done { id })
            }
            Err(e) => {
                if crate::verbose() {
                    eprintln!("I/droiduin-speech: {} failed {id}: {e}", engine.id());
                }
                out(Event::Failed { id, code: e.code() })
            }
        }
    }
}

/// The sink of the current utterance: its events go to its client.
struct Output<'a> {
    out: &'a Outbox,
    id: u32,
    cancel: &'a AtomicBool,
    started: bool,
}

impl Sink for Output<'_> {
    fn begin(&mut self, sample_rate: u32, channels: u16) -> bool {
        if self.cancelled() {
            return false;
        }
        (self.out)(Event::Format {
            id: self.id,
            sample_rate,
            channels,
        });
        true
    }

    fn audio(&mut self, samples: &[i16]) -> bool {
        if self.cancelled() {
            return false;
        }
        (self.out)(Event::Audio {
            id: self.id,
            samples: samples.to_vec(),
        });
        true
    }

    fn range(&mut self, start: u32, end: u32, frame: u32) -> bool {
        if self.cancelled() {
            return false;
        }
        (self.out)(Event::Range {
            id: self.id,
            start,
            end,
            frame,
        });
        true
    }

    fn started(&mut self) -> bool {
        if !self.started {
            self.started = true;
            (self.out)(Event::Started { id: self.id });
        }
        !self.cancelled()
    }

    fn cancelled(&self) -> bool {
        self.cancel.load(Ordering::Acquire)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::{Capabilities, EngineError, VoiceInfo};
    use std::{
        sync::mpsc::{self, Receiver},
        time::Duration,
    };

    /// Speaks until cancelled when the text is "wait", else plays at once; "bad" fails.
    struct Fake {
        audio: bool,
        entered: mpsc::Sender<String>,
    }

    impl Engine for Fake {
        fn id(&self) -> &'static str {
            "fake"
        }
        fn label(&self) -> &str {
            "Fake"
        }
        fn voices(&self) -> Vec<VoiceInfo> {
            Vec::new()
        }
        fn capabilities(&self) -> Capabilities {
            Capabilities {
                returns_audio: self.audio,
                ..Default::default()
            }
        }
        fn synthesize(&mut self, req: &Request, sink: &mut dyn Sink) -> Result<(), EngineError> {
            let _ = self.entered.send(req.text.clone());
            if req.text == "bad" {
                return Err(EngineError::Synthesis("bad".into()));
            }
            if self.audio {
                sink.begin(16000, 1);
                sink.audio(&[1, 2]);
            } else {
                sink.started();
            }
            sink.range(0, 1, 0);
            while req.text == "wait" && !sink.cancelled() {
                thread::sleep(Duration::from_millis(5));
            }
            Ok(())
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

    fn client(id: u64) -> (Client, Receiver<Event>) {
        let (tx, rx) = mpsc::channel();
        let tx = Mutex::new(tx);
        let out: Outbox = Arc::new(move |e| tx.lock().unwrap().send(e).unwrap());
        (Client { id, out }, rx)
    }

    fn queue(audio: bool) -> (Queue, Receiver<String>) {
        let (entered, rx) = mpsc::channel();
        (Queue::start(Box::new(Fake { audio, entered })).unwrap(), rx)
    }

    fn take(rx: &Receiver<Event>, n: usize) -> Vec<Event> {
        (0..n)
            .map(|_| rx.recv_timeout(Duration::from_secs(5)).unwrap())
            .collect()
    }

    use Event::*;

    #[test]
    fn queue_add_speaks_in_order() {
        let (q, _) = queue(false);
        let (c, rx) = client(1);
        for (id, text) in [(1, "a"), (2, "b"), (3, "bad")] {
            q.speak(&c, id, req(text), false);
        }
        let range = |id| Range {
            id,
            start: 0,
            end: 1,
            frame: 0,
        };
        assert_eq!(
            take(&rx, 7),
            [
                Started { id: 1 },
                range(1),
                Done { id: 1 },
                Started { id: 2 },
                range(2),
                Done { id: 2 },
                Failed { id: 3, code: -3 },
            ]
        );
    }

    #[test]
    fn engines_returning_audio_start_with_synthesis() {
        let (q, _) = queue(true);
        let (c, rx) = client(1);
        q.speak(&c, 1, req("a"), false);
        let events = take(&rx, 5);
        assert_eq!(events[0], Started { id: 1 });
        assert_eq!(
            events[1],
            Format {
                id: 1,
                sample_rate: 16000,
                channels: 1
            }
        );
        assert_eq!(
            events[2],
            Audio {
                id: 1,
                samples: vec![1, 2]
            }
        );
        assert_eq!(events[4], Done { id: 1 });
    }

    #[test]
    fn flush_stops_the_current_and_drops_the_queued() {
        let (q, entered) = queue(false);
        let (c, rx) = client(1);
        q.speak(&c, 1, req("wait"), false);
        q.speak(&c, 2, req("b"), false);
        assert_eq!(entered.recv().unwrap(), "wait");
        assert_eq!(take(&rx, 2)[0], Started { id: 1 });
        q.speak(&c, 3, req("c"), true);
        let events = take(&rx, 5);
        // The dropped one's from this thread, the current one's from the engine's: any order.
        assert!(events[..2].contains(&Stopped {
            id: 2,
            started: false
        }));
        assert!(events[..2].contains(&Stopped {
            id: 1,
            started: true
        }));
        assert_eq!(events[2], Started { id: 3 });
        assert_eq!(events[4], Done { id: 3 });
    }

    #[test]
    fn stop_touches_only_its_client() {
        let (q, entered) = queue(false);
        let (a, rx_a) = client(1);
        let (b, rx_b) = client(2);
        q.speak(&a, 1, req("wait"), false);
        q.speak(&b, 1, req("b"), false);
        q.speak(&a, 2, req("a"), false);
        assert_eq!(entered.recv().unwrap(), "wait");
        q.stop(1);
        let events = take(&rx_a, 4);
        assert!(events.contains(&Stopped {
            id: 2,
            started: false
        }));
        assert!(events.contains(&Stopped {
            id: 1,
            started: true
        }));
        assert_eq!(take(&rx_b, 3)[2], Done { id: 1 });
        assert!(rx_a.recv_timeout(Duration::from_millis(50)).is_err());
    }

    #[test]
    fn holds_wait_for_release() {
        let (q, _) = queue(false);
        let (c, rx) = client(1);
        q.hold(&c, 1, false);
        q.speak(&c, 2, req("a"), false);
        assert_eq!(take(&rx, 1), [Started { id: 1 }]);
        assert!(rx.recv_timeout(Duration::from_millis(50)).is_err());
        q.release(1, 1);
        assert_eq!(take(&rx, 2), [Done { id: 1 }, Started { id: 2 }]);
    }

    #[test]
    fn stopping_a_hold_ends_it() {
        let (q, _) = queue(false);
        let (c, rx) = client(1);
        q.hold(&c, 1, false);
        assert_eq!(take(&rx, 1), [Started { id: 1 }]);
        q.stop(1);
        assert_eq!(
            take(&rx, 1),
            [Stopped {
                id: 1,
                started: true
            }]
        );
    }
}
