//! PipeWire backend: one connection per process, one PipeWire stream per player.
//!
//! A dedicated thread runs the PipeWire main loop; Java threads reach it through a
//! `pipewire::channel`. Captures (AudioRecord) are input streams from the default source in
//! the recorder's format, whose real-time callback pushes into the capture's ring; each logs
//! when it starts streaming or fails. Streams are created on first start in the player's own
//! format
//! (S16/F32, rate, channels; PipeWire converts to the device) with `RT_PROCESS`, so
//! [`Stream::render`] runs on PipeWire's real-time data thread. A stream with nothing left to
//! play drains (`pw_stream_flush(drain)`) and is deactivated from the main loop, so idle
//! players cost no wakeups. A stream that fails, or loses the daemon (unconnected), marks its
//! player's or capture's [`Disconnect`](super::Disconnect).

use std::{cell::RefCell, collections::HashMap, sync::Arc, sync::atomic::Ordering};

use pipewire as pw;
use pw::{properties::properties, spa};

use super::{
    capture::Capture,
    monotonic_nanos,
    stream::{Encoding, Format, Render, Stream},
};

enum Command {
    Start(Arc<Stream>),
    Pause(u32),
    StartCapture(Arc<Capture>),
    StopCapture(u32),
    /// Removes a stream or capture.
    Remove(u32),
}

pub(super) struct Output {
    tx: pw::channel::Sender<Command>,
}

struct Entry<T> {
    // Dropped before the stream it listens to.
    _listener: pw::stream::StreamListener<Arc<T>>,
    stream: pw::stream::StreamRc,
    shared: Arc<T>,
}

#[derive(Default)]
struct Streams {
    outputs: HashMap<u32, Entry<Stream>>,
    captures: HashMap<u32, Entry<Capture>>,
}

impl Output {
    /// Starts the PipeWire thread and connects to the daemon; fails without one.
    pub(super) fn connect() -> Result<Self, String> {
        let tx = crate::pipewire_loop::spawn(
            "droiduin-audio",
            |_, context| {
                let core = context.connect_rc(None).map_err(|e| e.to_string())?;
                Ok((core, RefCell::new(Streams::default())))
            },
            |command, (core, streams)| handle(command, core, streams),
        )?;
        Ok(Self { tx })
    }

    pub(super) fn start(&self, stream: Arc<Stream>) {
        let _ = self.tx.send(Command::Start(stream));
    }

    pub(super) fn pause(&self, id: u32) {
        let _ = self.tx.send(Command::Pause(id));
    }

    pub(super) fn start_capture(&self, capture: Arc<Capture>) {
        let _ = self.tx.send(Command::StartCapture(capture));
    }

    pub(super) fn stop_capture(&self, id: u32) {
        let _ = self.tx.send(Command::StopCapture(id));
    }

    pub(super) fn remove(&self, id: u32) {
        let _ = self.tx.send(Command::Remove(id));
    }
}

fn handle(command: Command, core: &pw::core::CoreRc, streams: &RefCell<Streams>) {
    let mut streams = streams.borrow_mut();
    match command {
        Command::Start(shared) => {
            if let Some(entry) = streams.outputs.get(&shared.id) {
                let _ = entry.stream.set_active(true);
                return;
            }
            let id = shared.id;
            match create(core, shared) {
                Ok(entry) => {
                    streams.outputs.insert(id, entry);
                }
                Err(e) => eprintln!("W/droiduin: audio: PipeWire stream failed: {e}"),
            }
        }
        Command::Pause(id) => {
            if let Some(entry) = streams.outputs.get(&id)
                && !entry.shared.running.load(Ordering::SeqCst)
            {
                let _ = entry.stream.set_active(false);
            }
        }
        Command::StartCapture(shared) => {
            if let Some(entry) = streams.captures.get(&shared.id) {
                let _ = entry.stream.set_active(true);
                return;
            }
            let id = shared.id;
            let describe = shared.describe();
            match create_capture(core, shared) {
                Ok(entry) => {
                    streams.captures.insert(id, entry);
                }
                Err(e) => eprintln!("I/droiduin: audio: capture failed to start ({describe}): {e}"),
            }
        }
        Command::StopCapture(id) => {
            if let Some(entry) = streams.captures.get(&id) {
                let _ = entry.stream.set_active(false);
            }
        }
        Command::Remove(id) => {
            streams.outputs.remove(&id);
            streams.captures.remove(&id);
        }
    }
}

/// `media.role` for an `AudioManager.STREAM_*` type.
fn role(stream_type: usize) -> &'static str {
    match stream_type {
        0 => "Communication",
        1 | 8 => "Event",
        2 | 5 => "Notification",
        4 => "Alarm",
        10 => "Accessibility",
        _ => "Music",
    }
}

fn create(core: &pw::core::CoreRc, shared: Arc<Stream>) -> Result<Entry<Stream>, pw::Error> {
    let format = shared.format;
    let latency = format!("{}/{}", shared.latency_frames.max(64), format.rate);
    let stream = pw::stream::StreamRc::new(
        core.clone(),
        "droiduin",
        properties! {
            *pw::keys::MEDIA_TYPE => "Audio",
            *pw::keys::MEDIA_CATEGORY => "Playback",
            *pw::keys::MEDIA_ROLE => role(shared.stream_type),
            *pw::keys::NODE_LATENCY => latency,
        },
    )?;
    let fb = format.frame_bytes();
    let rate = u64::from(format.rate);
    let listener = stream
        .add_local_listener_with_user_data(shared.clone())
        .process(move |stream, shared| process(stream, shared, fb, rate))
        .drained(|stream, shared| {
            if !shared.running.load(Ordering::SeqCst) {
                let _ = stream.set_active(false);
            }
        })
        .state_changed(|_, shared, _, state| {
            if matches!(
                state,
                pw::stream::StreamState::Error(_) | pw::stream::StreamState::Unconnected
            ) {
                shared.lose();
            }
        })
        .register()?;

    let bytes = format_param(format)?;
    let pod = spa::pod::Pod::from_bytes(&bytes).ok_or(pw::Error::CreationFailed)?;
    stream.connect(
        spa::utils::Direction::Output,
        None,
        pw::stream::StreamFlags::AUTOCONNECT
            | pw::stream::StreamFlags::MAP_BUFFERS
            | pw::stream::StreamFlags::RT_PROCESS,
        &mut [pod],
    )?;
    Ok(Entry {
        _listener: listener,
        stream,
        shared,
    })
}

/// The `EnumFormat` param for `format` (S16/F32 interleaved, standard channel positions).
fn format_param(format: Format) -> Result<Vec<u8>, pw::Error> {
    let mut info = spa::param::audio::AudioInfoRaw::new();
    info.set_format(match format.encoding {
        Encoding::S16 => spa::param::audio::AudioFormat::S16LE,
        Encoding::F32 => spa::param::audio::AudioFormat::F32LE,
    });
    info.set_rate(format.rate);
    info.set_channels(format.channels);
    let mut position = [0; spa::param::audio::MAX_CHANNELS];
    let order: &[u32] = match format.channels {
        1 => &[spa::sys::SPA_AUDIO_CHANNEL_MONO],
        _ => &[
            spa::sys::SPA_AUDIO_CHANNEL_FL,
            spa::sys::SPA_AUDIO_CHANNEL_FR,
            spa::sys::SPA_AUDIO_CHANNEL_FC,
            spa::sys::SPA_AUDIO_CHANNEL_LFE,
            spa::sys::SPA_AUDIO_CHANNEL_RL,
            spa::sys::SPA_AUDIO_CHANNEL_RR,
            spa::sys::SPA_AUDIO_CHANNEL_SL,
            spa::sys::SPA_AUDIO_CHANNEL_SR,
        ],
    };
    for (slot, &channel) in position
        .iter_mut()
        .zip(order)
        .take(format.channels as usize)
    {
        *slot = channel;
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
    .map_err(|_| pw::Error::CreationFailed)?
    .0
    .into_inner())
}

fn create_capture(
    core: &pw::core::CoreRc,
    shared: Arc<Capture>,
) -> Result<Entry<Capture>, pw::Error> {
    let format = shared.format;
    let latency = format!("{}/{}", shared.latency_frames.max(64), format.rate);
    let mut props = properties! {
        *pw::keys::MEDIA_TYPE => "Audio",
        *pw::keys::MEDIA_CATEGORY => "Capture",
        *pw::keys::NODE_LATENCY => latency,
    };
    if shared.communication() {
        props.insert(*pw::keys::MEDIA_ROLE, "Communication");
    }
    let stream = pw::stream::StreamRc::new(core.clone(), "droiduin", props)?;
    let listener = stream
        .add_local_listener_with_user_data(shared.clone())
        .process(capture)
        .state_changed({
            // PipeWire reports a failure twice (core and node error); one line is enough.
            let mut failed = false;
            move |_, shared, _, state| match state {
                pw::stream::StreamState::Streaming => {
                    if crate::run::verbose() {
                        eprintln!("I/droiduin: audio: capture started ({})", shared.describe());
                    }
                }
                pw::stream::StreamState::Error(e) if !failed => {
                    failed = true;
                    eprintln!(
                        "I/droiduin: audio: capture failed to start ({}): {e}",
                        shared.describe()
                    );
                    shared.disconnect.fire();
                }
                pw::stream::StreamState::Unconnected => shared.disconnect.fire(),
                _ => {}
            }
        })
        .register()?;
    let bytes = format_param(format)?;
    let pod = spa::pod::Pod::from_bytes(&bytes).ok_or(pw::Error::CreationFailed)?;
    stream.connect(
        spa::utils::Direction::Input,
        None,
        pw::stream::StreamFlags::AUTOCONNECT
            | pw::stream::StreamFlags::MAP_BUFFERS
            | pw::stream::StreamFlags::RT_PROCESS,
        &mut [pod],
    )?;
    Ok(Entry {
        _listener: listener,
        stream,
        shared,
    })
}

/// The real-time capture callback: queue one buffer's frames.
fn capture(stream: &pw::stream::Stream, shared: &mut Arc<Capture>) {
    let now = match stream.time() {
        Ok(t) if t.now() > 0 => t.now(),
        _ => monotonic_nanos(),
    };
    let Some(mut buffer) = stream.dequeue_buffer() else {
        return;
    };
    if let Some(data) = buffer.datas_mut().first_mut() {
        let chunk = data.chunk();
        let (offset, size) = (chunk.offset() as usize, chunk.size() as usize);
        if let Some(slice) = data.data() {
            let end = offset.saturating_add(size).min(slice.len());
            if offset < end {
                shared.push(&slice[offset..end], now);
            }
        }
    }
}

/// The real-time callback: fill one buffer from the player's source.
fn process(stream: &pw::stream::Stream, shared: &mut Arc<Stream>, fb: usize, rate: u64) {
    // When the queued audio will be heard: the graph delay (in graph-clock ticks) plus what
    // the resampler holds, in stream frames.
    let (now, delay) = match stream.time() {
        Ok(t) if t.now() > 0 => {
            let r = t.rate();
            let graph = if r.denom > 0 && t.delay() > 0 {
                t.delay() as u64 * u64::from(r.num) * rate / u64::from(r.denom)
            } else {
                0
            };
            (t.now(), graph + t.buffered())
        }
        _ => (monotonic_nanos(), 0),
    };
    let Some(mut buffer) = stream.dequeue_buffer() else {
        return;
    };
    let requested = buffer.requested() as usize;
    let mut idle = false;
    if let Some(data) = buffer.datas_mut().first_mut() {
        let mut frames = 0;
        if let Some(slice) = data.data() {
            frames = slice.len() / fb;
            if requested > 0 {
                frames = frames.min(requested);
            }
            idle = shared.render(&mut slice[..frames * fb], now, delay) == Render::Idle;
        }
        let chunk = data.chunk_mut();
        *chunk.offset_mut() = 0;
        *chunk.stride_mut() = fb as i32;
        *chunk.size_mut() = (frames * fb) as u32;
    }
    drop(buffer);
    if idle {
        // Play out what is queued, then `drained` deactivates the stream on the main loop.
        let _ = stream.flush(true);
    }
}
