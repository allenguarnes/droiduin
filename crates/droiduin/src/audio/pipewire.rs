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
//! players cost no wakeups.
//!
//! **A lost daemon** (it restarted or the connection dropped: the core's error event) is
//! handled as Android handles a dead audioserver. Players and recorders whose owner watches
//! for a lost device (AAudio, whose streams Android disconnects) are marked lost
//! ([`Disconnect`](super::Disconnect)). The others (AudioTrack, SoundPool, MediaPlayer,
//! OpenSL ES, AudioRecord) are restored on the next connection, as AOSP's
//! `AudioTrack::restoreTrack_l` and `AudioRecord::restoreRecord_l` do: playing ones are
//! consumed at real-time rate by a null sink meanwhile (so blocking writes and positions go
//! on), and their PipeWire streams are made again once the daemon is back. The connection is
//! retried every [`RETRY`], and at once when a player starts. A single stream that fails on a
//! live connection is marked lost.

use std::{
    cell::{Cell, OnceCell, RefCell},
    collections::HashMap,
    rc::{Rc, Weak},
    sync::{Arc, atomic::Ordering},
    time::Duration,
};

use pipewire as pw;
use pw::{properties::properties, spa};

use super::{
    capture::{self, Capture},
    monotonic_nanos, null,
    stream::{Encoding, Format, Render, Stream},
};

/// How often a lost connection is retried.
const RETRY: Duration = Duration::from_millis(500);
/// How long a failed stream waits before it is marked lost, so the daemon's loss (whose
/// event may come after the stream's) restores it instead.
const SETTLE: Duration = Duration::from_millis(100);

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

#[derive(Default)]
struct Waiting {
    outputs: HashMap<u32, Arc<Stream>>,
    captures: HashMap<u32, Arc<Capture>>,
}

/// A connection to the daemon.
struct Connection {
    // Dropped before the core it listens to.
    _listener: pw::core::Listener,
    core: pw::core::CoreRc,
}

/// The audio thread's state.
struct Audio {
    context: pw::context::ContextRc,
    /// None while the daemon is away.
    conn: RefCell<Option<Connection>>,
    /// Set by the core's error event: the connection is dead.
    dead: Cell<bool>,
    streams: RefCell<Streams>,
    /// Restorable streams and captures that failed on a live connection, marked lost once
    /// [`SETTLE`] has passed unless the daemon's loss came meanwhile.
    failed: RefCell<Vec<u32>>,
    /// While disconnected: the playing streams (on [`Audio::null`] meanwhile) and recording
    /// captures to restore.
    waiting: RefCell<Waiting>,
    null: OnceCell<null::Output>,
    /// Fires [`Audio::tick`]; armed while something waits.
    timer: OnceCell<pw::loop_::TimerSource<'static>>,
}

impl Output {
    /// Starts the PipeWire thread and connects to the daemon; fails without one.
    pub(super) fn connect() -> Result<Self, String> {
        let tx = crate::pipewire_loop::spawn(
            "droiduin-audio",
            |mainloop, context| {
                let audio = Rc::new(Audio {
                    context: context.clone(),
                    conn: RefCell::new(None),
                    dead: Cell::new(false),
                    streams: RefCell::default(),
                    failed: RefCell::default(),
                    waiting: RefCell::default(),
                    null: OnceCell::new(),
                    timer: OnceCell::new(),
                });
                let conn = connect(&audio).map_err(|e| e.to_string())?;
                *audio.conn.borrow_mut() = Some(conn);
                // The loop runs for the process's life, so the timer may borrow it for good.
                let mainloop: &'static pw::main_loop::MainLoopRc =
                    Box::leak(Box::new(mainloop.clone()));
                let weak = Rc::downgrade(&audio);
                let timer = mainloop.loop_().add_timer(move |_| {
                    if let Some(audio) = weak.upgrade() {
                        audio.tick();
                    }
                });
                let _ = audio.timer.set(timer);
                Ok(audio)
            },
            |command, audio: &Rc<Audio>| audio.handle(command),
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

/// Connects to the daemon, with a listener that notices when the connection dies.
fn connect(audio: &Rc<Audio>) -> Result<Connection, pw::Error> {
    // A sandbox has no PipeWire socket: its host hands out connections restricted to what the
    // app's permissions allow.
    let core = if crate::sandbox::host_socket().is_some() {
        let fd = crate::sandbox::request_fd(&["pipewire"]).map_err(|e| {
            eprintln!("W/droiduin: audio: no PipeWire connection from the sandbox host: {e}");
            pw::Error::CreationFailed
        })?;
        audio.context.connect_fd_rc(fd, client_props())?
    } else {
        audio.context.connect_rc(client_props())?
    };
    let weak = Rc::downgrade(audio);
    let listener = core
        .add_listener_local()
        .error(move |id, _, _, message| {
            if id != pw::core::PW_ID_CORE {
                return;
            }
            if let Some(audio) = weak.upgrade()
                && !audio.dead.replace(true)
            {
                eprintln!("I/droiduin: audio: PipeWire connection lost ({message}); reconnecting");
                audio.arm(Duration::from_millis(1));
            }
        })
        .register();
    Ok(Connection {
        _listener: listener,
        core,
    })
}

impl Audio {
    fn handle(self: &Rc<Self>, command: Command) {
        self.reconnect();
        let connected = self.conn.borrow().is_some();
        match command {
            Command::Start(shared) if !connected => {
                if shared.disconnect.reports() {
                    shared.lose();
                } else {
                    self.null().start(shared.clone());
                    self.waiting.borrow_mut().outputs.insert(shared.id, shared);
                }
            }
            Command::Start(shared) => self.start(shared),
            Command::Pause(id) => {
                let streams = self.streams.borrow();
                if let Some(entry) = streams.outputs.get(&id)
                    && !entry.shared.running.load(Ordering::SeqCst)
                {
                    let _ = entry.stream.set_active(false);
                }
            }
            Command::StartCapture(shared) if !connected => {
                if shared.disconnect.reports() {
                    shared.disconnect.fire();
                } else {
                    self.waiting.borrow_mut().captures.insert(shared.id, shared);
                }
            }
            Command::StartCapture(shared) => self.start_capture(shared),
            Command::StopCapture(id) => {
                if let Some(entry) = self.streams.borrow().captures.get(&id) {
                    let _ = entry.stream.set_active(false);
                }
                self.waiting.borrow_mut().captures.remove(&id);
            }
            Command::Remove(id) => {
                let mut streams = self.streams.borrow_mut();
                streams.outputs.remove(&id);
                streams.captures.remove(&id);
                drop(streams);
                let mut waiting = self.waiting.borrow_mut();
                if waiting.outputs.remove(&id).is_some()
                    && let Some(null) = self.null.get()
                {
                    null.remove(id);
                }
                waiting.captures.remove(&id);
            }
        }
    }

    fn start(self: &Rc<Self>, shared: Arc<Stream>) {
        if let Some(entry) = self.streams.borrow().outputs.get(&shared.id) {
            let _ = entry.stream.set_active(true);
            return;
        }
        let id = shared.id;
        let created = match &*self.conn.borrow() {
            Some(conn) => create(&conn.core, shared, self.failure_hook()),
            None => return,
        };
        match created {
            Ok(entry) => {
                self.streams.borrow_mut().outputs.insert(id, entry);
            }
            Err(e) => eprintln!("W/droiduin: audio: PipeWire stream failed: {e}"),
        }
    }

    fn start_capture(self: &Rc<Self>, shared: Arc<Capture>) {
        if let Some(entry) = self.streams.borrow().captures.get(&shared.id) {
            let _ = entry.stream.set_active(true);
            return;
        }
        let id = shared.id;
        let describe = shared.describe();
        let created = match &*self.conn.borrow() {
            Some(conn) => create_capture(&conn.core, shared, self.failure_hook()),
            None => return,
        };
        match created {
            Ok(entry) => {
                self.streams.borrow_mut().captures.insert(id, entry);
            }
            Err(e) => eprintln!("I/droiduin: audio: capture failed to start ({describe}): {e}"),
        }
    }

    /// What a restorable stream's listener calls when it fails: noted, and checked after
    /// [`SETTLE`].
    fn failure_hook(self: &Rc<Self>) -> Failed {
        let weak: Weak<Audio> = Rc::downgrade(self);
        Rc::new(move |id| {
            if let Some(audio) = weak.upgrade() {
                audio.failed.borrow_mut().push(id);
                audio.arm(SETTLE);
            }
        })
    }

    /// The timer: a dead connection is dropped and retried, failed streams marked lost.
    fn tick(self: &Rc<Self>) {
        self.reconnect();
        let failed = std::mem::take(&mut *self.failed.borrow_mut());
        let streams = self.streams.borrow();
        for id in failed {
            if let Some(entry) = streams.outputs.get(&id) {
                entry.shared.lose();
            } else if let Some(entry) = streams.captures.get(&id) {
                entry.shared.disconnect.fire();
            }
        }
        drop(streams);
        if self.conn.borrow().is_some() {
            self.arm(Duration::ZERO);
        }
    }

    /// Drops a dead connection, and connects when there is none; restores what waits.
    fn reconnect(self: &Rc<Self>) {
        if self.dead.replace(false) {
            self.drop_connection();
        }
        if self.conn.borrow().is_some() {
            return;
        }
        match connect(self) {
            Ok(conn) => *self.conn.borrow_mut() = Some(conn),
            Err(_) => {
                self.arm(RETRY);
                return;
            }
        }
        eprintln!("I/droiduin: audio: PipeWire reconnected");
        let Waiting { outputs, captures } = std::mem::take(&mut *self.waiting.borrow_mut());
        for (id, shared) in outputs {
            if let Some(null) = self.null.get() {
                null.hand_over(id);
            }
            self.start(shared);
        }
        for shared in captures.into_values() {
            self.start_capture(shared);
        }
    }

    /// The daemon is gone: its streams are lost or wait for the next connection.
    fn drop_connection(&self) {
        let conn = self.conn.borrow_mut().take();
        let (outputs, captures) = {
            let mut streams = self.streams.borrow_mut();
            (
                std::mem::take(&mut streams.outputs),
                std::mem::take(&mut streams.captures),
            )
        };
        let mut waiting = self.waiting.borrow_mut();
        for (id, entry) in outputs {
            let shared = entry.shared.clone();
            drop(entry);
            if shared.disconnect.reports() {
                shared.lose();
            } else if shared.running.load(Ordering::SeqCst) {
                self.null().start(shared.clone());
                waiting.outputs.insert(id, shared);
            }
        }
        for (id, entry) in captures {
            let shared = entry.shared.clone();
            drop(entry);
            if shared.disconnect.reports() {
                shared.disconnect.fire();
            } else if shared.state() == capture::RECORDING {
                waiting.captures.insert(id, shared);
            }
        }
        drop(conn);
    }

    /// The sink that plays waiting streams, started the first time one waits.
    fn null(&self) -> &null::Output {
        self.null.get_or_init(null::Output::spawn)
    }

    /// Fires [`Audio::tick`] after `after` and then every [`RETRY`]; zero disarms it.
    fn arm(&self, after: Duration) {
        if let Some(timer) = self.timer.get() {
            let _ = match after.is_zero() {
                true => timer.update_timer(None, None),
                false => timer.update_timer(Some(after), Some(RETRY)),
            };
        }
    }
}

/// Called with a restorable stream's or capture's id when it fails.
type Failed = Rc<dyn Fn(u32)>;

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

/// The app's label and desktop entry id (also its windows' Wayland `app_id`); None outside
/// an app.
fn app() -> Option<&'static (String, String)> {
    static APP: std::sync::OnceLock<Option<(String, String)>> = std::sync::OnceLock::new();
    APP.get_or_init(|| {
        let package = crate::live_settings::package()?;
        let prefix = prefix::Prefix::from_env().ok()?;
        Some((
            crate::consent::label(&prefix, package),
            crate::desktop::app_id(package),
        ))
    })
    .as_ref()
}

/// Sets the `application.*` names of the app (`label`, desktop entry id `id`).
fn insert_app(props: &mut pw::properties::PropertiesBox, (label, id): &(String, String)) {
    props.insert(*pw::keys::APP_NAME, label.as_str());
    props.insert(*pw::keys::APP_ID, id.as_str());
    props.insert(*pw::keys::APP_ICON_NAME, id.as_str());
}

/// The connection's client properties: named after the app as its streams are. Desktops match
/// a stream to a window through the stream's client, not the stream: Plasma's task manager
/// (its dock's per-window mute) takes the client's `application.process.id`, then its
/// `application.name` against the window's desktop entry `Name` (the label). The PID is never
/// a window's here (libpipewire fills in the app's PID in the sandbox's own PID namespace,
/// and the connection is the sandbox host's), so the name is what matches; without it the
/// client is named after our process ("droiduin").
fn client_props() -> Option<pw::properties::PropertiesBox> {
    let mut props = pw::properties::PropertiesBox::new();
    insert_app(&mut props, app()?);
    Some(props)
}

/// Names a stream after the app, so volume controls (plasma-pa, pavucontrol, GNOME's sound
/// settings) list it by its label and icon and not by our process name. The icon name is the
/// app's desktop entry id.
fn name_app(props: &mut pw::properties::PropertiesBox) {
    // The node keeps one fixed name: tools and session-manager rules match on it.
    props.insert(*pw::keys::NODE_NAME, "droiduin");
    if let Some(app) = app() {
        insert_app(props, app);
        props.insert(*pw::keys::NODE_DESCRIPTION, app.0.as_str());
    }
}

fn create(
    core: &pw::core::CoreRc,
    shared: Arc<Stream>,
    failed: Failed,
) -> Result<Entry<Stream>, pw::Error> {
    let format = shared.format;
    let latency = format!("{}/{}", shared.latency_frames.max(64), format.rate);
    let role = role(shared.stream_type);
    let mut props = properties! {
        *pw::keys::MEDIA_TYPE => "Audio",
        *pw::keys::MEDIA_CATEGORY => "Playback",
        *pw::keys::MEDIA_ROLE => role,
        *pw::keys::NODE_LATENCY => latency,
    };
    name_app(&mut props);
    let stream = pw::stream::StreamRc::new(core.clone(), role, props)?;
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
        .state_changed(move |_, shared, _, state| {
            if matches!(
                state,
                pw::stream::StreamState::Error(_) | pw::stream::StreamState::Unconnected
            ) {
                if shared.disconnect.reports() {
                    shared.lose();
                } else {
                    failed(shared.id);
                }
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
    failed: Failed,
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
    name_app(&mut props);
    let stream = pw::stream::StreamRc::new(core.clone(), "Recording", props)?;
    let listener = stream
        .add_local_listener_with_user_data(shared.clone())
        .process(capture)
        .state_changed({
            // PipeWire reports a failure twice (core and node error); one line is enough.
            let mut logged = false;
            let lost = move |shared: &Arc<Capture>| match shared.disconnect.reports() {
                true => shared.disconnect.fire(),
                false => failed(shared.id),
            };
            move |_, shared, _, state| match state {
                pw::stream::StreamState::Streaming => {
                    if crate::run::verbose() {
                        eprintln!("I/droiduin: audio: capture started ({})", shared.describe());
                    }
                }
                pw::stream::StreamState::Error(e) if !logged => {
                    logged = true;
                    eprintln!(
                        "I/droiduin: audio: capture failed to start ({}): {e}",
                        shared.describe()
                    );
                    lost(shared);
                }
                pw::stream::StreamState::Unconnected => lost(shared),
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_the_client_and_streams_after_the_app() {
        let app = ("Podcasts".to_owned(), "droiduin-org.example.pod".to_owned());
        let mut props = pw::properties::PropertiesBox::new();
        insert_app(&mut props, &app);
        // What desktops match a stream's client against: the desktop entry's Name, its id
        // (the windows' app_id) and icon.
        assert_eq!(props.get(*pw::keys::APP_NAME), Some("Podcasts"));
        assert_eq!(
            props.get(*pw::keys::APP_ID),
            Some("droiduin-org.example.pod")
        );
        assert_eq!(
            props.get(*pw::keys::APP_ICON_NAME),
            Some("droiduin-org.example.pod")
        );
    }
}
