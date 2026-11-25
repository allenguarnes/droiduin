//! Playing the preview's audio (16-bit PCM from an engine that returns audio): a PipeWire
//! output stream on a thread of its own, or a null sink that consumes the audio at real-time
//! rate when PipeWire is unreachable or `DROIDUIN_AUDIO=null` (tests), as the runtime's
//! audio does.
//!
//! The stream pulls from a queue the preview fills as audio arrives; once the preview says
//! the audio ended, the stream drains what PipeWire still holds and the thread leaves.

use std::{
    collections::VecDeque,
    sync::{Arc, Condvar, Mutex},
    time::Duration,
};

use pipewire as pw;
use pw::{properties::properties, spa};

#[derive(Default)]
struct Queue {
    samples: VecDeque<i16>,
    /// No more audio will come.
    ended: bool,
    /// Played out, or stopped.
    finished: bool,
    stopped: bool,
    /// Samples handed to the output.
    played: u64,
}

struct Shared {
    queue: Mutex<Queue>,
    finished: Condvar,
}

impl Shared {
    fn finish(&self) {
        self.queue.lock().unwrap().finished = true;
        self.finished.notify_all();
    }

    /// Moves up to `out.len()` samples into `out` (the rest silence); true once everything
    /// ended and was handed out.
    fn pull(&self, out: &mut [i16]) -> bool {
        let mut q = self.queue.lock().unwrap();
        let n = out.len().min(q.samples.len());
        for (o, s) in out.iter_mut().zip(q.samples.drain(..n)) {
            *o = s;
        }
        out[n..].fill(0);
        q.played += n as u64;
        (q.ended && q.samples.is_empty()) || q.stopped
    }
}

/// One preview's audio output.
pub struct Playback {
    shared: Arc<Shared>,
    channels: u16,
    stop: Option<pw::channel::Sender<()>>,
}

impl Playback {
    /// Starts an output for `sample_rate` Hz, `channels` interleaved.
    pub fn start(sample_rate: u32, channels: u16) -> Playback {
        let shared = Arc::new(Shared {
            queue: Mutex::new(Queue::default()),
            finished: Condvar::new(),
        });
        let channels = channels.max(1);
        let null = std::env::var_os("DROIDUIN_AUDIO").is_some_and(|v| v == "null");
        let stop = match null {
            true => None,
            false => match pipewire(shared.clone(), sample_rate, channels) {
                Ok(stop) => Some(stop),
                Err(e) => {
                    eprintln!("hub: speech: PipeWire unavailable ({e}); using a null sink");
                    None
                }
            },
        };
        if stop.is_none() {
            null_sink(shared.clone(), sample_rate, channels);
        }
        Playback {
            shared,
            channels,
            stop,
        }
    }

    pub fn push(&self, samples: &[i16]) {
        self.shared.queue.lock().unwrap().samples.extend(samples);
    }

    /// No more audio: play out what is queued.
    pub fn end(&self) {
        self.shared.queue.lock().unwrap().ended = true;
    }

    /// Stops at once.
    pub fn stop(&self) {
        self.shared.queue.lock().unwrap().stopped = true;
        if let Some(stop) = &self.stop {
            _ = stop.send(());
        }
    }

    /// Waits until the audio played out or was stopped; returns the frames played.
    pub fn wait(&self) -> u64 {
        let mut q = self.shared.queue.lock().unwrap();
        while !q.finished {
            q = self.shared.finished.wait(q).unwrap();
        }
        q.played / u64::from(self.channels)
    }
}

/// Consumes the queue at real-time rate, in 20 ms steps.
fn null_sink(shared: Arc<Shared>, sample_rate: u32, channels: u16) {
    const STEP: Duration = Duration::from_millis(20);
    let mut buf = vec![0i16; (sample_rate as usize / 50).max(1) * usize::from(channels)];
    std::thread::spawn(move || {
        while !shared.pull(&mut buf) {
            std::thread::sleep(STEP);
        }
        shared.finish();
    });
}

/// Starts the PipeWire thread with one output stream; returns the sender that stops it.
fn pipewire(
    shared: Arc<Shared>,
    sample_rate: u32,
    channels: u16,
) -> Result<pw::channel::Sender<()>, String> {
    let (ready_tx, ready_rx) = std::sync::mpsc::channel();
    let (stop_tx, stop_rx) = pw::channel::channel::<()>();
    std::thread::Builder::new()
        .name("hub-speech-audio".into())
        .spawn(move || {
            pw::init();
            let setup = (|| -> Result<_, pw::Error> {
                let mainloop = pw::main_loop::MainLoopRc::new(None)?;
                let context = pw::context::ContextRc::new(&mainloop, None)?;
                let core = context.connect_rc(None)?;
                let stream = pw::stream::StreamRc::new(
                    core.clone(),
                    "droiduin-hub",
                    properties! {
                        *pw::keys::MEDIA_TYPE => "Audio",
                        *pw::keys::MEDIA_CATEGORY => "Playback",
                        *pw::keys::MEDIA_ROLE => "Accessibility",
                        *pw::keys::APP_NAME => "Droiduin Hub",
                    },
                )?;
                Ok((mainloop, context, core, stream))
            })();
            let (mainloop, _context, _core, stream) = match setup {
                Ok(parts) => parts,
                Err(e) => {
                    _ = ready_tx.send(Err(e.to_string()));
                    return;
                }
            };
            let frame_bytes = 2 * usize::from(channels);
            let quit = mainloop.clone();
            let drained = mainloop.clone();
            // Reused across callbacks.
            let mut scratch = Vec::new();
            let listener = stream
                .add_local_listener_with_user_data(shared.clone())
                .process(move |stream, shared| {
                    let Some(mut buffer) = stream.dequeue_buffer() else {
                        return;
                    };
                    let requested = buffer.requested() as usize;
                    let mut done = false;
                    if let Some(data) = buffer.datas_mut().first_mut() {
                        let mut frames = 0;
                        if let Some(slice) = data.data() {
                            frames = slice.len() / frame_bytes;
                            if requested > 0 {
                                frames = frames.min(requested);
                            }
                            scratch.resize(frames * usize::from(channels), 0);
                            done = shared.pull(&mut scratch);
                            let (bytes, _) = slice.as_chunks_mut::<2>();
                            for (out, s) in bytes.iter_mut().zip(&scratch) {
                                *out = s.to_le_bytes();
                            }
                        }
                        let chunk = data.chunk_mut();
                        *chunk.offset_mut() = 0;
                        *chunk.stride_mut() = frame_bytes as i32;
                        *chunk.size_mut() = (frames * frame_bytes) as u32;
                    }
                    drop(buffer);
                    if done {
                        // Play out what PipeWire holds; `drained` then quits.
                        _ = stream.flush(true);
                    }
                })
                .drained(move |_, _| drained.quit())
                .register();
            let connected = listener.map_err(|e| e.to_string()).and_then(|listener| {
                let bytes = format_param(sample_rate, channels)?;
                let pod = spa::pod::Pod::from_bytes(&bytes).ok_or("bad format")?;
                stream
                    .connect(
                        spa::utils::Direction::Output,
                        None,
                        pw::stream::StreamFlags::AUTOCONNECT | pw::stream::StreamFlags::MAP_BUFFERS,
                        &mut [pod],
                    )
                    .map_err(|e| e.to_string())?;
                Ok(listener)
            });
            let _listener = match connected {
                Ok(l) => l,
                Err(e) => {
                    _ = ready_tx.send(Err(e));
                    return;
                }
            };
            _ = ready_tx.send(Ok(()));
            let _receiver = stop_rx.attach(mainloop.loop_(), move |()| quit.quit());
            mainloop.run();
            shared.finish();
        })
        .map_err(|e| e.to_string())?;
    ready_rx
        .recv()
        .map_err(|_| "PipeWire thread exited".to_owned())??;
    Ok(stop_tx)
}

/// The `EnumFormat` param: S16 interleaved, mono or front left/right.
fn format_param(sample_rate: u32, channels: u16) -> Result<Vec<u8>, String> {
    let mut info = spa::param::audio::AudioInfoRaw::new();
    info.set_format(spa::param::audio::AudioFormat::S16LE);
    info.set_rate(sample_rate);
    info.set_channels(u32::from(channels));
    let mut position = [0; spa::param::audio::MAX_CHANNELS];
    let order: &[u32] = match channels {
        1 => &[spa::sys::SPA_AUDIO_CHANNEL_MONO],
        _ => &[
            spa::sys::SPA_AUDIO_CHANNEL_FL,
            spa::sys::SPA_AUDIO_CHANNEL_FR,
        ],
    };
    for (slot, &c) in position.iter_mut().zip(order) {
        *slot = c;
    }
    info.set_position(position);
    Ok(spa::pod::serialize::PodSerializer::serialize(
        std::io::Cursor::new(Vec::new()),
        &spa::pod::Value::Object(spa::pod::Object {
            type_: spa::sys::SPA_TYPE_OBJECT_Format,
            id: spa::sys::SPA_PARAM_EnumFormat,
            properties: info.into(),
        }),
    )
    .map_err(|_| "format serialization failed".to_owned())?
    .0
    .into_inner())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shared() -> Arc<Shared> {
        Arc::new(Shared {
            queue: Mutex::new(Queue::default()),
            finished: Condvar::new(),
        })
    }

    #[test]
    fn the_null_sink_plays_everything_then_finishes() {
        let s = shared();
        null_sink(s.clone(), 8000, 1);
        let p = Playback {
            shared: s,
            channels: 1,
            stop: None,
        };
        p.push(&[1; 800]);
        p.end();
        assert_eq!(p.wait(), 800);
    }

    #[test]
    fn stopping_ends_a_wait() {
        let s = shared();
        null_sink(s.clone(), 8000, 2);
        let p = Playback {
            shared: s,
            channels: 2,
            stop: None,
        };
        p.push(&[1; 80_000]);
        p.stop();
        assert!(p.wait() < 40_000);
    }
}
