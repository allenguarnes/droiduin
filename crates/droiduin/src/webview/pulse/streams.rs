//! The endpoint's streams (`super`): a playback stream is an app ring stream the client
//! fills, asked for data whenever the audio thread takes from it; a record stream is an app
//! capture whose audio is sent to the client as it is recorded.

use std::{
    io,
    ops::Deref,
    sync::{
        Arc, Condvar, Mutex,
        atomic::{AtomicBool, AtomicU64, Ordering},
    },
    thread::{self, JoinHandle},
    time::Duration,
};

use super::{
    Out, bytes_to_usec, lock, now_timeval,
    wire::{INVALID, Writer, command},
};
use crate::audio::{
    self,
    capture::Capture,
    ring::ByteRing,
    stream::{Format, Source, Stream},
};

/// `STREAM_MUSIC`, the type of an Android WebView's sound.
const STREAM_MUSIC: usize = 3;
/// `MediaRecorder.AudioSource.MIC`.
const SOURCE_MIC: i32 = 1;

/// A playback stream's buffer attributes, in bytes (whole frames).
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct PlaybackAttr {
    pub(super) maxlength: u32,
    pub(super) tlength: u32,
    pub(super) prebuf: u32,
    pub(super) minreq: u32,
}

impl PlaybackAttr {
    /// The client's wishes, made whole frames and kept sane: [`INVALID`] picks a default.
    pub(super) fn new(format: Format, tlength: u32, prebuf: u32, minreq: u32) -> PlaybackAttr {
        let fb = format.frame_bytes() as u32;
        let ms = |n: u32| (format.rate * n / 1000).max(1) * fb;
        let frames = |n: u32| n / fb * fb;
        // At least 40 ms queued: the requests go round a thread of each side.
        let tlength = match tlength {
            0 | INVALID => ms(200),
            n => frames(n).clamp(ms(40), ms(2000)),
        };
        let minreq = match minreq {
            0 | INVALID => frames(tlength / 4),
            n => frames(n).clamp(fb, frames(tlength / 2)),
        };
        let prebuf = match prebuf {
            INVALID => tlength - minreq,
            n => frames(n).min(tlength),
        };
        PlaybackAttr {
            maxlength: tlength * 2,
            tlength,
            prebuf,
            minreq,
        }
    }
}

/// A playback stream: an app ring stream fed with what the client sends.
pub(super) struct Playback(Arc<PlaybackShared>, Option<JoinHandle<()>>);

pub(super) struct PlaybackShared {
    stream: Arc<Stream>,
    attr: PlaybackAttr,
    channel: u32,
    out: Arc<Out>,
    state: Mutex<PlaybackState>,
    closed: AtomicBool,
    overflow_logged: AtomicBool,
}

struct PlaybackState {
    corked: bool,
    /// Whether the app stream plays (uncorked and prebuffered).
    playing: bool,
    /// Bytes asked for that have not arrived.
    requested: u64,
    /// The write index: bytes queued since the start, less what flushes dropped.
    written: u64,
}

impl Playback {
    pub(super) fn start(
        format: Format,
        attr: PlaybackAttr,
        corked: bool,
        channel: u32,
        out: Arc<Out>,
    ) -> io::Result<Playback> {
        // The audio thread pulls 10 ms at a time.
        let stream = Arc::new(Stream::new(
            audio::next_id(),
            format,
            STREAM_MUSIC,
            Source::Ring(ByteRing::new(attr.maxlength as usize)),
            (format.rate / 100).max(1),
        ));
        audio::fx::attach(&stream, 0);
        let shared = Arc::new(PlaybackShared {
            stream,
            attr,
            channel,
            out,
            state: Mutex::new(PlaybackState {
                corked,
                playing: false,
                // The creation reply asks for a full queue.
                requested: u64::from(attr.tlength),
                written: 0,
            }),
            closed: AtomicBool::new(false),
            overflow_logged: AtomicBool::new(false),
        });
        let requester = {
            let shared = shared.clone();
            thread::Builder::new()
                .name("webview-pulse-play".into())
                .spawn(move || shared.request_loop())?
        };
        Ok(Playback(shared, Some(requester)))
    }
}

impl Deref for Playback {
    type Target = PlaybackShared;

    fn deref(&self) -> &PlaybackShared {
        &self.0
    }
}

impl Drop for Playback {
    fn drop(&mut self) {
        let shared = &self.0;
        shared.closed.store(true, Ordering::SeqCst);
        shared.stream.release();
        if let Some(requester) = self.1.take() {
            _ = requester.join();
        }
        audio::remove(&shared.stream);
    }
}

impl PlaybackShared {
    fn queued(&self) -> u64 {
        (self.stream.queued_frames() * self.stream.format.frame_bytes()) as u64
    }

    /// Asks for what the queue lacks, at least `minreq` at a time, whenever the audio thread
    /// took from it. Also starts an uncorked stream short of its prebuffer once the client
    /// sent nothing for a round and nothing more would be asked for: a client that writes
    /// whole buffers of its own may never fill a queue raised above what it asked for.
    fn request_loop(&self) {
        let mut last_written = 0;
        while !self.closed.load(Ordering::SeqCst) {
            let seen = self.stream.reads();
            let ask = {
                let mut state = lock(&self.state);
                let free =
                    u64::from(self.attr.tlength).saturating_sub(self.queued() + state.requested);
                let ask = free >= u64::from(self.attr.minreq);
                if ask {
                    state.requested += free;
                } else if state.written == last_written {
                    self.start_if_ready(&mut state, 1);
                }
                last_written = state.written;
                ask.then_some(free)
            };
            if let Some(bytes) = ask {
                let mut w = Writer::command(command::REQUEST, INVALID);
                w.u32(self.channel).u32(bytes as u32);
                if !self.out.send(&w.finish()) {
                    return;
                }
            }
            self.stream.wait_read(seen, Duration::from_millis(50));
        }
    }

    pub(super) fn write(&self, data: &[u8]) {
        let mut state = lock(&self.state);
        let n = self.stream.write(data.len(), false, |dst, at| {
            dst.copy_from_slice(&data[at..at + dst.len()]);
        });
        if n < data.len() && !self.overflow_logged.swap(true, Ordering::Relaxed) {
            eprintln!(
                "webview: page audio: dropped {} bytes the queue had no room for",
                data.len() - n
            );
        }
        state.requested = state.requested.saturating_sub(data.len() as u64);
        state.written += n as u64;
        self.start_if_ready(&mut state, u64::from(self.attr.prebuf));
    }

    /// Plays once uncorked with `prebuf` bytes queued.
    fn start_if_ready(&self, state: &mut PlaybackState, prebuf: u64) {
        if state.corked || state.playing || self.queued() < prebuf.max(1) {
            return;
        }
        state.playing = true;
        if self.stream.play() {
            audio::start(&self.stream);
        }
    }

    fn pause(&self, state: &mut PlaybackState) {
        if state.playing {
            state.playing = false;
            self.stream.pause();
            self.stream.running.store(false, Ordering::SeqCst);
            audio::pause(&self.stream);
        }
    }

    pub(super) fn cork(&self, corked: bool) {
        let mut state = lock(&self.state);
        state.corked = corked;
        if corked {
            self.pause(&mut state);
        } else {
            self.start_if_ready(&mut state, u64::from(self.attr.prebuf));
        }
    }

    /// Drops what is queued; playback starts again once prebuffered.
    pub(super) fn flush(&self) {
        let mut state = lock(&self.state);
        let queued = self.queued();
        self.pause(&mut state);
        self.stream.flush();
        state.written = state.written.saturating_sub(queued);
    }

    /// Plays what is queued without waiting for the prebuffer.
    pub(super) fn trigger(&self) {
        let mut state = lock(&self.state);
        self.start_if_ready(&mut state, 1);
    }

    /// Waits until the queue played out (at most 2 s, or until corked).
    pub(super) fn drain(&self) {
        for _ in 0..200 {
            if self.queued() == 0 || lock(&self.state).corked {
                return;
            }
            thread::sleep(Duration::from_millis(10));
        }
    }

    pub(super) fn latency(&self, w: &mut Writer, sent: (u32, u32)) {
        let state = lock(&self.state);
        let queued = self.queued();
        let read = state.written.saturating_sub(queued);
        let behind = self.stream.unpresented_frames(audio::monotonic_nanos());
        let sink_usec = behind * 1_000_000 / u64::from(self.stream.format.rate);
        w.usec(sink_usec)
            .usec(0)
            .bool(state.playing)
            .timeval(sent)
            .timeval(now_timeval())
            .s64(state.written as i64)
            .s64(read as i64)
            .u64(0) // underrun for
            .u64(if state.playing { read } else { 0 }); // playing for
    }
}

/// A record stream: an app capture whose audio is sent as it is recorded.
pub(super) struct Record(Arc<RecordShared>, Option<JoinHandle<()>>);

pub(super) struct RecordShared {
    capture: Arc<Capture>,
    fragsize: usize,
    channel: u32,
    out: Arc<Out>,
    state: Mutex<RecordState>,
    wake: Condvar,
    /// Bytes sent: the read and write index.
    sent: AtomicU64,
}

struct RecordState {
    corked: bool,
    closed: bool,
}

impl Record {
    pub(super) fn start(
        format: Format,
        fragsize: usize,
        buffer: usize,
        live: bool,
        corked: bool,
        channel: u32,
        out: Arc<Out>,
    ) -> io::Result<Record> {
        let fb = format.frame_bytes();
        let capture = Arc::new(Capture::new(
            audio::next_id(),
            format,
            buffer,
            (fragsize / fb) as u32,
            live,
            SOURCE_MIC,
        ));
        let shared = Arc::new(RecordShared {
            capture,
            fragsize,
            channel,
            out,
            state: Mutex::new(RecordState {
                corked,
                closed: false,
            }),
            wake: Condvar::new(),
            sent: AtomicU64::new(0),
        });
        let pump = {
            let shared = shared.clone();
            thread::Builder::new()
                .name("webview-pulse-record".into())
                .spawn(move || shared.pump())?
        };
        Ok(Record(shared, Some(pump)))
    }
}

impl Deref for Record {
    type Target = RecordShared;

    fn deref(&self) -> &RecordShared {
        &self.0
    }
}

impl Drop for Record {
    fn drop(&mut self) {
        let shared = &self.0;
        {
            let mut state = lock(&shared.state);
            state.closed = true;
            shared.capture.release();
        }
        shared.wake.notify_all();
        if let Some(pump) = self.1.take() {
            _ = pump.join();
        }
        if shared.capture.live {
            audio::remove_capture(&shared.capture);
        }
    }
}

impl RecordShared {
    /// Records while uncorked, sending each `fragsize` as it fills; the capture's only reader.
    fn pump(&self) {
        let mut buf = vec![0; self.fragsize];
        let mut connected = true;
        while connected {
            {
                let mut state = lock(&self.state);
                while state.corked && !state.closed {
                    state = self.wake.wait(state).unwrap_or_else(|e| e.into_inner());
                }
                if state.closed {
                    return;
                }
                // Under the lock, so a cork in between stops this recording.
                if self.capture.start() {
                    audio::start_capture(&self.capture);
                }
            }
            loop {
                let n = self.capture.read(self.fragsize, true, |src, at| {
                    buf[at..at + src.len()].copy_from_slice(src);
                });
                if n > 0 {
                    connected = self.out.send(&Writer::memblock(self.channel, &buf[..n]));
                    self.sent.fetch_add(n as u64, Ordering::Relaxed);
                }
                let state = lock(&self.state);
                if !connected || state.corked || state.closed {
                    break;
                }
            }
            if self.capture.live {
                audio::stop_capture(&self.capture);
            }
        }
    }

    pub(super) fn cork(&self, corked: bool) {
        let mut state = lock(&self.state);
        state.corked = corked;
        if corked {
            // Wakes a blocked read.
            self.capture.stop();
        }
        drop(state);
        self.wake.notify_all();
    }

    pub(super) fn latency(&self, w: &mut Writer, sent: (u32, u32)) {
        let corked = lock(&self.state).corked;
        let index = self.sent.load(Ordering::Relaxed) as i64;
        w.usec(0) // monitor
            .usec(bytes_to_usec(self.fragsize as u64, self.capture.format))
            .bool(!corked)
            .timeval(sent)
            .timeval(now_timeval())
            .s64(index)
            .s64(index);
    }
}
