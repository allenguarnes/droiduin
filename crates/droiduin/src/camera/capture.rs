//! Real cameras: the portal's PipeWire remote, connected once per process on a thread of its
//! own (`crate::pipewire_loop`). At connection the camera nodes (`media.class = Video/Source`,
//! `media.role = Camera`) are listed with their `EnumFormat`s, which become the cameras'
//! modes, and their `PropInfo`s, which tell whether they focus by themselves ([`autofocus`]);
//! then each started [`Stream`] is a PipeWire input stream on one node in one format,
//! whose buffers are converted into the session's [`Feed`] on that thread.
//!
//! Formats: raw (I420, NV12, YUY2, UYVY, RGB) and, when the system FFmpeg decodes it, MJPEG,
//! which USB webcams send at their largest sizes at full rate (a raw 1080p fits USB 2 only
//! at about 5 fps). Per size the format with the highest rate wins, raw on a tie. Linking
//! the stream to the node is the session manager's job (WirePlumber), as for any PipeWire
//! client.
//!
//! Switching: the server tears a dropped stream down after we let go of it, and a webcam
//! node still configured for it refuses another format (`VIDIOC_S_FMT` fails with EBUSY
//! when the link sets the format). So after a stream is dropped, new streams wait for a core
//! sync ([`Gate`]), and a stream refused as busy before its first frame is tried again a few
//! times ([`retry_delay`]) before its feed closes (the camera counts as gone).

use std::{
    cell::{Cell, OnceCell, RefCell},
    collections::HashMap,
    io,
    rc::Rc,
    sync::{
        Arc, Mutex,
        atomic::{AtomicU32, Ordering},
    },
    time::{Duration, Instant},
};

use pipewire as pw;
use pw::{properties::properties, spa};
use spa::{
    param::{ParamType, format::FormatProperties, video::VideoFormat},
    pod::{ChoiceValue, Object, Pod, Property, PropertyFlags, Value, serialize::PodSerializer},
    utils::{Choice, ChoiceEnum, ChoiceFlags, Fraction, Id, Rectangle},
};

use super::{Camera, Feed, Frame, Mode, convert::Layout};
use crate::audio::monotonic_nanos;

/// What a stream asks for: a node, in one format, into a feed.
#[derive(Clone)]
struct Request {
    node: u32,
    size: (u32, u32),
    fps: u32,
    layout: Layout,
    feed: Arc<Feed>,
    /// Earlier tries of this stream the device refused as busy.
    attempt: u32,
}

enum Command {
    Start { id: u32, request: Request },
    Stop(u32),
}

struct Remote {
    tx: pw::channel::Sender<Command>,
    cameras: Vec<Camera>,
}

/// The connected remote; `None` until a connection succeeded (a refusal is asked again).
static REMOTE: Mutex<Option<Arc<Remote>>> = Mutex::new(None);

fn remote() -> io::Result<Arc<Remote>> {
    let mut slot = REMOTE.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(remote) = &*slot {
        return Ok(remote.clone());
    }
    let fd = super::portal::remote()?;
    let (cameras_tx, cameras_rx) = std::sync::mpsc::channel();
    let tx = crate::pipewire_loop::spawn(
        "droiduin-camera",
        move |mainloop, context| {
            let core = context.connect_fd_rc(fd, None).map_err(|e| e.to_string())?;
            let (registry, cameras) = list(mainloop, &core)?;
            let _ = cameras_tx.send(cameras);
            Ok(Thread::new(mainloop, core, registry))
        },
        |command, thread: &Thread| thread.handle(command),
    )
    .map_err(io::Error::other)?;
    let cameras = cameras_rx.recv().map_err(io::Error::other)?;
    let remote = Arc::new(Remote { tx, cameras });
    *slot = Some(remote.clone());
    Ok(remote)
}

/// The cameras of the portal's remote.
pub(super) fn cameras() -> io::Result<Vec<Camera>> {
    Ok(remote()?.cameras.clone())
}

/// A started capture; stopping it releases the PipeWire stream.
pub(super) struct Stream {
    id: u32,
    remote: Arc<Remote>,
}

impl Stream {
    pub(super) fn start(
        node: u32,
        size: (u32, u32),
        fps: u32,
        layout: Layout,
        feed: Arc<Feed>,
    ) -> io::Result<Stream> {
        static NEXT: AtomicU32 = AtomicU32::new(1);
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let remote = remote()?;
        let request = Request {
            node,
            size,
            fps,
            layout,
            feed,
            attempt: 0,
        };
        remote
            .tx
            .send(Command::Start { id, request })
            .map_err(|_| io::Error::other("the camera thread is gone"))?;
        Ok(Stream { id, remote })
    }

    pub(super) fn stop(self) {
        let _ = self.remote.tx.send(Command::Stop(self.id));
    }
}

/// How many times a stream the device refused as busy before its first frame is tried
/// again, [`BUSY_DELAY`] apart, before the camera counts as gone.
const BUSY_RETRIES: u32 = 5;
const BUSY_DELAY: Duration = Duration::from_millis(200);

/// When to try a failed stream again, if at all: only when the device was busy (a webcam
/// still held by the stream just stopped: the server tears it down after us) and nothing
/// streamed yet; a camera that fails later went away.
fn retry_delay(error: &str, streamed: bool, attempt: u32) -> Option<Duration> {
    (!streamed && attempt < BUSY_RETRIES && is_busy(error)).then_some(BUSY_DELAY)
}

/// Whether a stream error is EBUSY (the server's link errors read like
/// `error set output format: -16 (Device or resource busy)`).
fn is_busy(error: &str) -> bool {
    error.contains("Device or resource busy")
        || error
            .split(|c: char| c != '-' && !c.is_ascii_digit())
            .any(|token| token == "-16")
}

/// Starts held back until the server has processed the destruction of the streams we
/// dropped: a stream connected right after another one on the same node left would find the
/// device still configured for the old one. A dropped stream is followed by a core sync; its
/// `done` (answers come in order) lets the held starts through.
struct Gate<S, T> {
    settling: Option<S>,
    held: Vec<T>,
}

impl<S: PartialEq, T> Gate<S, T> {
    fn new() -> Self {
        Gate {
            settling: None,
            held: Vec::new(),
        }
    }

    /// A stream was dropped and sync `seq` asked: starts wait for its answer.
    fn dropped(&mut self, seq: S) {
        self.settling = Some(seq);
    }

    /// `start` if it may connect now, else held.
    fn admit(&mut self, start: T) -> Option<T> {
        if self.settling.is_none() {
            return Some(start);
        }
        self.held.push(start);
        None
    }

    /// Sync `seq` was answered: the starts it released.
    fn done(&mut self, seq: S) -> Vec<T> {
        if self.settling.as_ref() != Some(&seq) {
            return Vec::new();
        }
        self.settling = None;
        std::mem::take(&mut self.held)
    }

    /// Drops held starts matching `cancelled`.
    fn cancel(&mut self, cancelled: impl Fn(&T) -> bool) {
        self.held.retain(|t| !cancelled(t));
    }
}

/// The camera thread's state.
struct Thread {
    inner: Rc<Inner>,
}

struct Inner {
    core: pw::core::CoreRc,
    _registry: pw::registry::RegistryRc,
    streams: RefCell<HashMap<u32, Entry>>,
    gate: RefCell<Gate<spa::utils::result::AsyncSeq, (u32, Request)>>,
    /// Streams to try again, and when.
    retries: RefCell<Vec<(u32, Instant)>>,
    /// Fires when the first retry is due.
    timer: OnceCell<pw::loop_::TimerSource<'static>>,
    _core_listener: OnceCell<pw::core::Listener>,
}

struct Entry {
    // Dropped before the stream it listens to.
    _listener: pw::stream::StreamListener<Capture>,
    _stream: pw::stream::StreamRc,
    request: Request,
}

/// A stream's state on the camera thread.
struct Capture {
    feed: Arc<Feed>,
    work: Frame,
    layout: Layout,
    size: (u32, u32),
    /// The decoder of an MJPEG stream.
    mjpeg: Option<crate::ffmpeg::codec::Decoder>,
    /// A buffer came.
    streamed: bool,
    /// An error was handled (retry or close); later ones are echoes.
    failed: bool,
}

impl Thread {
    fn new(
        mainloop: &pw::main_loop::MainLoopRc,
        core: pw::core::CoreRc,
        registry: pw::registry::RegistryRc,
    ) -> Thread {
        let inner = Rc::new(Inner {
            core,
            _registry: registry,
            streams: RefCell::default(),
            gate: RefCell::new(Gate::new()),
            retries: RefCell::default(),
            timer: OnceCell::new(),
            _core_listener: OnceCell::new(),
        });
        // The loop runs as long as the thread, which lives as long as the process (REMOTE):
        // a timer may borrow it for good.
        let mainloop: &'static pw::main_loop::MainLoopRc = Box::leak(Box::new(mainloop.clone()));
        let weak = Rc::downgrade(&inner);
        let timer = mainloop.loop_().add_timer(move |_| {
            if let Some(inner) = weak.upgrade() {
                inner.retry_due();
            }
        });
        let _ = inner.timer.set(timer);
        let weak = Rc::downgrade(&inner);
        let listener = inner
            .core
            .add_listener_local()
            .done(move |id, seq| {
                if id == pw::core::PW_ID_CORE
                    && let Some(inner) = weak.upgrade()
                {
                    let released = inner.gate.borrow_mut().done(seq);
                    for (id, request) in released {
                        inner.connect(id, request);
                    }
                }
            })
            .register();
        let _ = inner._core_listener.set(listener);
        Thread { inner }
    }

    fn handle(&self, command: Command) {
        let inner = &self.inner;
        match command {
            Command::Start { id, request } => inner.start(id, request),
            Command::Stop(id) => {
                inner.gate.borrow_mut().cancel(|&(held, _)| held == id);
                inner.retries.borrow_mut().retain(|&(r, _)| r != id);
                inner.drop_stream(id);
            }
        }
    }
}

impl Inner {
    /// Connects now, or once the server has caught up with the streams we dropped.
    fn start(self: &Rc<Self>, id: u32, request: Request) {
        let admitted = self.gate.borrow_mut().admit((id, request));
        if let Some((id, request)) = admitted {
            self.connect(id, request);
        }
    }

    /// Drops stream `id`, if any, and holds back starts until the server has destroyed it.
    fn drop_stream(&self, id: u32) {
        let Some(entry) = self.streams.borrow_mut().remove(&id) else {
            return;
        };
        drop(entry);
        match self.core.sync(0) {
            Ok(seq) => self.gate.borrow_mut().dropped(seq),
            Err(e) => eprintln!("W/droiduin: camera: core sync: {e}"),
        }
    }

    fn connect(self: &Rc<Self>, id: u32, request: Request) {
        let feed = request.feed.clone();
        match self.stream(id, request) {
            Ok(entry) => {
                self.streams.borrow_mut().insert(id, entry);
            }
            Err(e) => {
                eprintln!("W/droiduin: camera: PipeWire stream failed: {e}");
                feed.close();
            }
        }
    }

    /// Stream `id` failed busy: try it again after `delay`.
    fn retry_later(&self, id: u32, delay: Duration) {
        let mut retries = self.retries.borrow_mut();
        retries.push((id, Instant::now() + delay));
        self.arm(&retries);
    }

    /// Sets the timer to the first retry due (off when none).
    fn arm(&self, retries: &[(u32, Instant)]) {
        let Some(timer) = self.timer.get() else {
            return;
        };
        let first = retries.iter().map(|&(_, due)| due).min();
        // A zero value would disarm it: a due retry fires after a nanosecond.
        let value = first.map(|due| {
            due.saturating_duration_since(Instant::now())
                .max(Duration::from_nanos(1))
        });
        let _ = timer.update_timer(value, None);
    }

    /// Restarts the streams whose retry is due.
    fn retry_due(self: &Rc<Self>) {
        let now = Instant::now();
        let due: Vec<u32> = {
            let mut retries = self.retries.borrow_mut();
            let due = retries
                .iter()
                .filter(|&&(_, at)| at <= now)
                .map(|&(id, _)| id)
                .collect();
            retries.retain(|&(_, at)| at > now);
            self.arm(&retries);
            due
        };
        for id in due {
            let Some(mut request) = self.streams.borrow().get(&id).map(|e| e.request.clone())
            else {
                continue;
            };
            request.attempt += 1;
            if crate::run::verbose() {
                eprintln!(
                    "I/droiduin: camera: the device was busy; trying again ({}/{BUSY_RETRIES})",
                    request.attempt
                );
            }
            self.drop_stream(id);
            self.start(id, request);
        }
    }

    fn stream(self: &Rc<Self>, id: u32, request: Request) -> Result<Entry, String> {
        let Request {
            node,
            size,
            fps,
            layout,
            ref feed,
            attempt,
        } = request;
        let stream = pw::stream::StreamRc::new(
            self.core.clone(),
            "droiduin-camera",
            properties! {
                *pw::keys::MEDIA_TYPE => "Video",
                *pw::keys::MEDIA_CATEGORY => "Capture",
                *pw::keys::MEDIA_ROLE => "Camera",
                *pw::keys::NODE_NAME => "droiduin-camera",
                *pw::keys::TARGET_OBJECT => node.to_string(),
            },
        )
        .map_err(|e| e.to_string())?;
        let mjpeg = match layout {
            Layout::Mjpeg => Some(crate::ffmpeg::codec::Decoder::live(c"mjpeg")?),
            _ => None,
        };
        let capture = Capture {
            feed: feed.clone(),
            work: Frame::default(),
            layout,
            size,
            mjpeg,
            streamed: false,
            failed: false,
        };
        // The thread's state, which owns the stream: weak, no cycle.
        let inner = Rc::downgrade(self);
        let listener = stream
            .add_local_listener_with_user_data(capture)
            .param_changed(|_, capture, id, param| {
                if id == ParamType::Format.as_raw()
                    && let Some(param) = param
                {
                    capture.negotiated(param);
                }
            })
            .state_changed(move |_, capture, _, state| {
                if let pw::stream::StreamState::Error(e) = state {
                    if std::mem::replace(&mut capture.failed, true) {
                        return;
                    }
                    let retry = retry_delay(&e, capture.streamed, attempt);
                    match (retry, inner.upgrade()) {
                        (Some(delay), Some(inner)) => {
                            eprintln!("I/droiduin: camera: stream error: {e}");
                            inner.retry_later(id, delay);
                        }
                        _ => {
                            eprintln!("W/droiduin: camera: stream error: {e}");
                            capture.feed.close();
                        }
                    }
                }
            })
            .process(|stream, capture| capture.process(stream))
            .register()
            .map_err(|e| e.to_string())?;
        let format = format_pod(layout, size, fps)?;
        let buffers = buffers_pod()?;
        let mut pods = [
            Pod::from_bytes(&format).ok_or("bad format pod")?,
            Pod::from_bytes(&buffers).ok_or("bad buffers pod")?,
        ];
        stream
            .connect(
                spa::utils::Direction::Input,
                None,
                pw::stream::StreamFlags::AUTOCONNECT | pw::stream::StreamFlags::MAP_BUFFERS,
                &mut pods,
            )
            .map_err(|e| e.to_string())?;
        Ok(Entry {
            _listener: listener,
            _stream: stream,
            request,
        })
    }
}

impl Capture {
    /// The format both ends agreed on (the source may pick another size or layout of what we
    /// offered).
    fn negotiated(&mut self, param: &Pod) {
        let mut info = spa::param::video::VideoInfoRaw::new();
        if info.parse(param).is_ok() {
            let s = info.size();
            self.size = (s.width, s.height);
            if let Some(layout) = layout_of(info.format()) {
                self.layout = layout;
            }
        }
    }

    /// One buffer: convert it into the feed.
    fn process(&mut self, stream: &pw::stream::Stream) {
        let now = monotonic_nanos();
        let Some(mut buffer) = stream.dequeue_buffer() else {
            return;
        };
        self.streamed = true;
        let Some(data) = buffer.datas_mut().first_mut() else {
            return;
        };
        let (offset, size, stride) = {
            let c = data.chunk();
            (
                c.offset() as usize,
                c.size() as usize,
                c.stride().max(0) as usize,
            )
        };
        let Some(bytes) = data.data() else {
            return;
        };
        let end = (offset + size).min(bytes.len());
        let src = &bytes[offset.min(end)..end];
        let filled = match &mut self.mjpeg {
            Some(decoder) => self.work.fill_jpeg(decoder, src),
            None => {
                let (w, h) = self.size;
                self.work.resize(w, h);
                self.work.fill(self.layout, src, stride)
            }
        };
        if filled {
            self.work.timestamp = now;
            self.work.cost_ns = (monotonic_nanos() - now).clamp(0, i64::from(u32::MAX)) as u32;
            self.feed.publish(&mut self.work);
        }
    }
}

/// How long a fresh remote may take to show its cameras: the session manager grants the
/// portal's client access to the camera nodes just after it connects, so the first round trip
/// can find none.
const APPEAR: Duration = Duration::from_secs(1);

/// Lists the remote's cameras (round trips: the globals, until a camera shows up or
/// [`APPEAR`] passes, then their formats).
fn list(
    mainloop: &pw::main_loop::MainLoopRc,
    core: &pw::core::CoreRc,
) -> Result<(pw::registry::RegistryRc, Vec<Camera>), String> {
    let registry = core.get_registry_rc().map_err(|e| e.to_string())?;
    // (id, serial, name)
    let found: Rc<RefCell<Vec<(u32, u32, String)>>> = Rc::default();
    let _globals = {
        let found = found.clone();
        registry
            .add_listener_local()
            .global(move |global| {
                if global.type_ != pw::types::ObjectType::Node {
                    return;
                }
                let Some(props) = global.props else { return };
                let is = |k: &str, v: &str| props.get(k) == Some(v);
                if is("media.class", "Video/Source") && is("media.role", "Camera") {
                    let name = props
                        .get("node.description")
                        .or_else(|| props.get("node.nick"))
                        .or_else(|| props.get("node.name"))
                        .unwrap_or("Camera");
                    let serial = props
                        .get("object.serial")
                        .and_then(|s| s.parse().ok())
                        .unwrap_or(global.id);
                    // A node is announced again when the session manager grants access to it.
                    let mut found = found.borrow_mut();
                    if !found.iter().any(|&(_, s, _)| s == serial) {
                        found.push((global.id, serial, name.to_owned()));
                    }
                }
            })
            .register()
    };
    roundtrip(mainloop, core)?;
    let start = Instant::now();
    while found.borrow().is_empty() && start.elapsed() < APPEAR {
        pause(mainloop, Duration::from_millis(50))?;
        roundtrip(mainloop, core)?;
    }
    let found = found.take();
    // Bind each node and ask for its formats.
    let mut nodes = Vec::new();
    for (id, serial, name) in &found {
        let object = pw::registry::GlobalObject {
            id: *id,
            permissions: pw::permissions::PermissionFlags::R,
            type_: pw::types::ObjectType::Node,
            version: 3,
            props: None::<&spa::utils::dict::DictRef>,
        };
        let node: pw::node::Node = registry.bind(&object).map_err(|e| e.to_string())?;
        let params: Rc<RefCell<NodeParams>> = Rc::default();
        let listener = {
            let params = params.clone();
            node.add_listener_local()
                .param(move |_, id, _, _, pod| {
                    if let Some(pod) = pod {
                        let mut params = params.borrow_mut();
                        let list = if id == ParamType::PropInfo {
                            &mut params.props
                        } else {
                            &mut params.formats
                        };
                        list.push(pod.as_bytes().to_vec());
                    }
                })
                .register()
        };
        node.enum_params(0, Some(ParamType::EnumFormat), 0, u32::MAX);
        node.enum_params(0, Some(ParamType::PropInfo), 0, u32::MAX);
        nodes.push((*serial, name.clone(), node, listener, params));
    }
    roundtrip(mainloop, core)?;
    let mjpeg = crate::ffmpeg::codec::decodes(c"mjpeg");
    let cameras = nodes
        .into_iter()
        .filter_map(|(serial, name, _node, _listener, params)| {
            let NodeParams { formats, props } = &*params.borrow();
            let modes = modes(formats, mjpeg);
            if modes.is_empty() {
                eprintln!(
                    "I/droiduin: camera: {name}: no usable mode among {} formats",
                    formats.len()
                );
            }
            (!modes.is_empty()).then_some(Camera {
                name,
                node: Some(serial),
                modes,
                autofocus: autofocus(props),
            })
        })
        .collect::<Vec<_>>();
    if found.is_empty() {
        eprintln!("I/droiduin: camera: the portal's remote lists no camera node");
    }
    Ok((registry, cameras))
}

/// A camera node's params, as pods.
#[derive(Default)]
struct NodeParams {
    formats: Vec<Vec<u8>>,
    props: Vec<Vec<u8>>,
}

/// Runs the loop for `duration` (events arriving meanwhile are handled).
fn pause(mainloop: &pw::main_loop::MainLoopRc, duration: Duration) -> Result<(), String> {
    let quit = mainloop.clone();
    let timer = mainloop.loop_().add_timer(move |_| quit.quit());
    timer
        .update_timer(Some(duration), None)
        .into_result()
        .map_err(|e| e.to_string())?;
    mainloop.run();
    Ok(())
}

/// Runs the loop until the server answered everything asked so far.
fn roundtrip(mainloop: &pw::main_loop::MainLoopRc, core: &pw::core::CoreRc) -> Result<(), String> {
    let done = Rc::new(Cell::new(false));
    let failed: Rc<RefCell<Option<String>>> = Rc::default();
    let pending = core.sync(0).map_err(|e| e.to_string())?;
    let _listener = {
        let (done, failed) = (done.clone(), failed.clone());
        let (m1, m2) = (mainloop.clone(), mainloop.clone());
        core.add_listener_local()
            .done(move |id, seq| {
                if id == pw::core::PW_ID_CORE && seq == pending {
                    done.set(true);
                    m1.quit();
                }
            })
            .error(move |id, _, _, message| {
                if id == pw::core::PW_ID_CORE {
                    *failed.borrow_mut() = Some(message.to_owned());
                    m2.quit();
                }
            })
            .register()
    };
    while !done.get() {
        mainloop.run();
        if let Some(e) = failed.take() {
            return Err(e);
        }
    }
    Ok(())
}

/// Sizes listed for a camera whose sizes are a range (a test source, a virtual camera).
const RANGE_SIZES: [(u32, u32); 5] = [(1280, 720), (640, 480), (640, 360), (320, 240), (176, 144)];
/// Rates listed for a camera whose rates are a range.
const RANGE_RATES: [u32; 3] = [15, 24, 30];

/// The modes of a node's `EnumFormat` pods: per size, the layout with the highest rate (on a
/// tie, the first of I420, NV12, YUY2, UYVY, RGB, MJPEG); MJPEG only with `mjpeg` (FFmpeg
/// decodes it); largest first.
fn modes(params: &[Vec<u8>], mjpeg: bool) -> Vec<Mode> {
    let mut modes: Vec<Mode> = Vec::new();
    for bytes in params {
        let Ok((_, Value::Object(object))) =
            spa::pod::deserialize::PodDeserializer::deserialize_any_from(bytes)
        else {
            continue;
        };
        let prop = |key: FormatProperties| {
            object
                .properties
                .iter()
                .find(|p| p.key == key.as_raw())
                .map(|p| &p.value)
        };
        let layouts: Vec<Layout> = match prop(FormatProperties::MediaSubtype) {
            Some(Value::Id(Id(spa::sys::SPA_MEDIA_SUBTYPE_raw))) => {
                match prop(FormatProperties::VideoFormat) {
                    Some(Value::Id(id)) => vec![*id],
                    Some(Value::Choice(ChoiceValue::Id(Choice(_, choice)))) => choices(choice),
                    _ => Vec::new(),
                }
                .into_iter()
                .filter_map(|id| layout_of(VideoFormat(id.0)))
                .collect()
            }
            Some(Value::Id(Id(spa::sys::SPA_MEDIA_SUBTYPE_mjpg))) if mjpeg => vec![Layout::Mjpeg],
            _ => continue,
        };
        let sizes: Vec<(u32, u32)> = match prop(FormatProperties::VideoSize) {
            Some(Value::Rectangle(r)) => vec![(r.width, r.height)],
            Some(Value::Choice(ChoiceValue::Rectangle(Choice(_, choice)))) => match choice {
                ChoiceEnum::Range { min, max, .. } | ChoiceEnum::Step { min, max, .. } => {
                    RANGE_SIZES
                        .iter()
                        .copied()
                        .filter(|&(w, h)| {
                            (min.width..=max.width).contains(&w)
                                && (min.height..=max.height).contains(&h)
                        })
                        .collect()
                }
                other => choices(other)
                    .into_iter()
                    .map(|r| (r.width, r.height))
                    .collect(),
            },
            _ => Vec::new(),
        };
        let rate = |f: &Fraction| (f.denom > 0).then(|| (f.num + f.denom / 2) / f.denom);
        let mut fps: Vec<u32> = match prop(FormatProperties::VideoFramerate) {
            Some(Value::Fraction(f)) => rate(f).into_iter().collect(),
            Some(Value::Choice(ChoiceValue::Fraction(Choice(_, choice)))) => match choice {
                ChoiceEnum::Range { default, min, max }
                | ChoiceEnum::Step {
                    default, min, max, ..
                } => {
                    let (lo, hi) = (
                        f64::from(min.num) / f64::from(min.denom.max(1)),
                        f64::from(max.num) / f64::from(max.denom.max(1)),
                    );
                    RANGE_RATES
                        .iter()
                        .copied()
                        .chain(rate(default))
                        .filter(|&r| (lo..=hi).contains(&f64::from(r)))
                        .collect()
                }
                other => choices(other).iter().filter_map(rate).collect(),
            },
            _ => Vec::new(),
        };
        fps.retain(|&r| r > 0);
        fps.sort_unstable();
        fps.dedup();
        let (Some(&layout), Some(&top)) = (layouts.first(), fps.last()) else {
            continue;
        };
        for (width, height) in sizes {
            if width < 2 || height < 2 || width % 2 + height % 2 != 0 {
                continue;
            }
            match modes
                .iter_mut()
                .find(|m| (m.width, m.height) == (width, height))
            {
                Some(m) => {
                    let mine = m.fps.last().copied().unwrap_or(0);
                    let rank = |l: Option<Layout>| l.map_or(9, |l| l as u8);
                    if top > mine || (top == mine && rank(Some(layout)) < rank(m.layout)) {
                        m.fps = fps.clone();
                        m.layout = Some(layout);
                    }
                }
                None => modes.push(Mode {
                    width,
                    height,
                    fps: fps.clone(),
                    layout: Some(layout),
                }),
            }
        }
    }
    modes.sort_by_key(|m| std::cmp::Reverse(u64::from(m.width) * u64::from(m.height)));
    modes
}

/// V4L2's continuous autofocus control (`V4L2_CID_FOCUS_AUTO`, `linux/v4l2-controls.h`).
const V4L2_CID_FOCUS_AUTO: u32 = 0x009a_090c;

/// Whether a node's `PropInfo` pods list an autofocus control: PipeWire's V4L2 source lists
/// each device control as `SPA_PROP_START_CUSTOM` + its V4L2 id (`v4l2-utils.c`), its
/// libcamera source by libcamera's control name (`AfMode`). A webcam with only a manual
/// focus control (`focus_absolute`) doesn't focus by itself, so it counts as fixed focus.
fn autofocus(props: &[Vec<u8>]) -> bool {
    props.iter().any(|bytes| {
        let Ok((_, Value::Object(object))) =
            spa::pod::deserialize::PodDeserializer::deserialize_any_from(bytes)
        else {
            return false;
        };
        object.properties.iter().any(|p| match (p.key, &p.value) {
            (spa::sys::SPA_PROP_INFO_id, Value::Id(Id(id))) => {
                *id == spa::sys::SPA_PROP_START_CUSTOM + V4L2_CID_FOCUS_AUTO
            }
            (spa::sys::SPA_PROP_INFO_description, Value::String(name)) => name == "AfMode",
            _ => false,
        })
    })
}

/// The values a choice allows (its default first).
fn choices<T: Copy + spa::pod::CanonicalFixedSizedPod>(choice: &ChoiceEnum<T>) -> Vec<T> {
    match choice {
        ChoiceEnum::None(v) => vec![*v],
        ChoiceEnum::Enum {
            default,
            alternatives,
        } => std::iter::once(*default)
            .chain(alternatives.iter().copied())
            .collect(),
        ChoiceEnum::Range { default, .. }
        | ChoiceEnum::Step { default, .. }
        | ChoiceEnum::Flags { default, .. } => vec![*default],
    }
}

fn layout_of(format: VideoFormat) -> Option<Layout> {
    Some(match format {
        VideoFormat::I420 => Layout::I420,
        VideoFormat::NV12 => Layout::Nv12,
        VideoFormat::YUY2 => Layout::Yuy2,
        VideoFormat::UYVY => Layout::Uyvy,
        VideoFormat::RGB => Layout::Rgb,
        _ => return None,
    })
}

/// The raw format of `layout` (`None`: MJPEG).
fn spa_format(layout: Layout) -> Option<VideoFormat> {
    Some(match layout {
        Layout::I420 => VideoFormat::I420,
        Layout::Nv12 => VideoFormat::NV12,
        Layout::Yuy2 => VideoFormat::YUY2,
        Layout::Uyvy => VideoFormat::UYVY,
        Layout::Rgb => VideoFormat::RGB,
        Layout::Mjpeg => return None,
    })
}

/// The `EnumFormat` the stream offers: one layout (raw or MJPEG) and size, the rate
/// preferred.
fn format_pod(layout: Layout, (w, h): (u32, u32), fps: u32) -> Result<Vec<u8>, String> {
    let property = |key: FormatProperties, value| Property {
        key: key.as_raw(),
        flags: PropertyFlags::empty(),
        value,
    };
    let raw = spa_format(layout);
    let subtype = match raw {
        Some(_) => spa::sys::SPA_MEDIA_SUBTYPE_raw,
        None => spa::sys::SPA_MEDIA_SUBTYPE_mjpg,
    };
    let object = Object {
        type_: spa::sys::SPA_TYPE_OBJECT_Format,
        id: ParamType::EnumFormat.as_raw(),
        properties: [
            property(
                FormatProperties::MediaType,
                Value::Id(Id(spa::sys::SPA_MEDIA_TYPE_video)),
            ),
            property(FormatProperties::MediaSubtype, Value::Id(Id(subtype))),
        ]
        .into_iter()
        .chain(raw.map(|f| property(FormatProperties::VideoFormat, Value::Id(Id(f.0)))))
        .chain([
            property(
                FormatProperties::VideoSize,
                Value::Rectangle(Rectangle {
                    width: w,
                    height: h,
                }),
            ),
            property(
                FormatProperties::VideoFramerate,
                Value::Choice(ChoiceValue::Fraction(Choice(
                    ChoiceFlags::empty(),
                    ChoiceEnum::Range {
                        default: Fraction { num: fps, denom: 1 },
                        min: Fraction { num: 0, denom: 1 },
                        max: Fraction {
                            num: 1000,
                            denom: 1,
                        },
                    },
                ))),
            ),
        ])
        .collect(),
    };
    serialize(object)
}

/// The `Buffers` param the stream offers: the memory types it can map. Without one, a camera
/// that allocates its own buffers (v4l2) hands out pointers into the PipeWire server's memory,
/// which a client in another process cannot use (the link fails with EINVAL); naming DmaBuf
/// and MemFd makes it export them as file descriptors instead.
fn buffers_pod() -> Result<Vec<u8>, String> {
    let types = (1 << spa::sys::SPA_DATA_DmaBuf)
        | (1 << spa::sys::SPA_DATA_MemFd)
        | (1 << spa::sys::SPA_DATA_MemPtr);
    serialize(Object {
        type_: spa::sys::SPA_TYPE_OBJECT_ParamBuffers,
        id: ParamType::Buffers.as_raw(),
        properties: vec![Property {
            key: spa::sys::SPA_PARAM_BUFFERS_dataType,
            flags: PropertyFlags::empty(),
            value: Value::Choice(ChoiceValue::Int(Choice(
                ChoiceFlags::empty(),
                ChoiceEnum::Flags {
                    default: types,
                    flags: Vec::new(),
                },
            ))),
        }],
    })
}

fn serialize(object: Object) -> Result<Vec<u8>, String> {
    PodSerializer::serialize(io::Cursor::new(Vec::new()), &Value::Object(object))
        .map(|(cursor, _)| cursor.into_inner())
        .map_err(|e| format!("{e:?}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// An `EnumFormat` pod: `subtype`, raw `format` (if any), sizes and rates as enums.
    fn pod(
        subtype: u32,
        format: Option<VideoFormat>,
        sizes: &[(u32, u32)],
        fps: &[u32],
    ) -> Vec<u8> {
        let property = |key: FormatProperties, value| Property {
            key: key.as_raw(),
            flags: PropertyFlags::empty(),
            value,
        };
        let mut properties = vec![property(
            FormatProperties::MediaSubtype,
            Value::Id(Id(subtype)),
        )];
        properties
            .extend(format.map(|f| property(FormatProperties::VideoFormat, Value::Id(Id(f.0)))));
        let rects: Vec<Rectangle> = sizes
            .iter()
            .map(|&(width, height)| Rectangle { width, height })
            .collect();
        properties.push(property(
            FormatProperties::VideoSize,
            Value::Choice(ChoiceValue::Rectangle(Choice(
                ChoiceFlags::empty(),
                ChoiceEnum::Enum {
                    default: rects[0],
                    alternatives: rects.clone(),
                },
            ))),
        ));
        let rates: Vec<Fraction> = fps.iter().map(|&num| Fraction { num, denom: 1 }).collect();
        properties.push(property(
            FormatProperties::VideoFramerate,
            Value::Choice(ChoiceValue::Fraction(Choice(
                ChoiceFlags::empty(),
                ChoiceEnum::Enum {
                    default: rates[0],
                    alternatives: rates.clone(),
                },
            ))),
        ));
        serialize(Object {
            type_: spa::sys::SPA_TYPE_OBJECT_Format,
            id: ParamType::EnumFormat.as_raw(),
            properties,
        })
        .unwrap()
    }

    /// A `PropInfo` pod as PipeWire's camera sources list a control: its id and name.
    fn prop_info(id: u32, description: &str) -> Vec<u8> {
        let property = |key, value| Property {
            key,
            flags: PropertyFlags::empty(),
            value,
        };
        serialize(Object {
            type_: spa::sys::SPA_TYPE_OBJECT_PropInfo,
            id: ParamType::PropInfo.as_raw(),
            properties: vec![
                property(spa::sys::SPA_PROP_INFO_id, Value::Id(Id(id))),
                property(
                    spa::sys::SPA_PROP_INFO_description,
                    Value::String(description.into()),
                ),
            ],
        })
        .unwrap()
    }

    #[test]
    fn autofocus_from_controls() {
        let custom = |cid: u32| spa::sys::SPA_PROP_START_CUSTOM + cid;
        let brightness = prop_info(spa::sys::SPA_PROP_brightness, "Brightness");
        // A UVC webcam with continuous autofocus and a manual focus control.
        let af = [
            brightness.clone(),
            prop_info(custom(V4L2_CID_FOCUS_AUTO), "Focus, Automatic Continuous"),
            prop_info(custom(0x009a_090a), "Focus (absolute)"),
        ];
        assert!(autofocus(&af));
        // Manual focus only, and no focus control at all: fixed focus.
        assert!(!autofocus(&[
            brightness.clone(),
            prop_info(custom(0x009a_090a), "Focus (absolute)"),
        ]));
        assert!(!autofocus(&[brightness]));
        assert!(!autofocus(&[]));
        // libcamera's source names its controls.
        assert!(autofocus(&[prop_info(custom(42), "AfMode")]));
    }

    #[test]
    fn a_busy_device_is_tried_again_before_the_first_frame_only() {
        let busy = "error set output format: -16 (Device or resource busy)";
        assert!(is_busy(busy));
        assert!(is_busy("error set output format: -16"));
        assert!(!is_busy("error set output format: -160 (whatever)"));
        assert!(!is_busy("no more input formats"));
        assert_eq!(retry_delay(busy, false, 0), Some(BUSY_DELAY));
        assert_eq!(retry_delay(busy, false, BUSY_RETRIES - 1), Some(BUSY_DELAY));
        // Given up after the last try, and never once frames came (the camera went away).
        assert_eq!(retry_delay(busy, false, BUSY_RETRIES), None);
        assert_eq!(retry_delay(busy, true, 0), None);
        assert_eq!(retry_delay("no more input formats", false, 0), None);
        // The tries span about a second.
        assert!(BUSY_DELAY * BUSY_RETRIES >= Duration::from_millis(800));
    }

    #[test]
    fn starts_wait_for_the_dropped_streams_to_be_destroyed() {
        let mut gate: Gate<i32, u32> = Gate::new();
        // Nothing dropped: a start connects at once.
        assert_eq!(gate.admit(1), Some(1));
        // A stop then a start on the same node (a switch, an owner change): held for the sync.
        gate.dropped(10);
        assert_eq!(gate.admit(2), None);
        assert_eq!(gate.admit(3), None);
        // An older answer releases nothing; a later drop moves the wait to its own sync.
        assert!(gate.done(9).is_empty());
        gate.dropped(11);
        assert!(gate.done(10).is_empty());
        gate.cancel(|&s| s == 3);
        assert_eq!(gate.done(11), [2]);
        assert_eq!(gate.admit(4), Some(4));
    }

    #[test]
    fn modes_take_the_faster_format_per_size() {
        // A USB 2 webcam: YUY2 is slow at large sizes, MJPEG is 30 fps everywhere.
        let (raw, mjpg) = (
            spa::sys::SPA_MEDIA_SUBTYPE_raw,
            spa::sys::SPA_MEDIA_SUBTYPE_mjpg,
        );
        let params = [
            pod(raw, Some(VideoFormat::YUY2), &[(1920, 1080)], &[5]),
            pod(raw, Some(VideoFormat::YUY2), &[(640, 480)], &[30, 15]),
            pod(mjpg, None, &[(1920, 1080), (640, 480)], &[30, 15]),
            pod(mjpg, None, &[(1280, 720)], &[30]),
        ];
        let got: Vec<_> = modes(&params, true)
            .into_iter()
            .map(|m| (m.width, m.fps, m.layout))
            .collect();
        assert_eq!(
            got,
            [
                (1920, vec![15, 30], Some(Layout::Mjpeg)),
                (1280, vec![30], Some(Layout::Mjpeg)),
                // A tie: raw needs no decode.
                (640, vec![15, 30], Some(Layout::Yuy2)),
            ]
        );
        // Without an MJPEG decoder: raw only.
        let got: Vec<_> = modes(&params, false)
            .into_iter()
            .map(|m| (m.width, m.fps, m.layout))
            .collect();
        assert_eq!(
            got,
            [
                (1920, vec![5], Some(Layout::Yuy2)),
                (640, vec![15, 30], Some(Layout::Yuy2)),
            ]
        );
        // The stream asks for MJPEG without a raw format.
        let offer = format_pod(Layout::Mjpeg, (1920, 1080), 30).unwrap();
        let Ok((_, Value::Object(o))) =
            spa::pod::deserialize::PodDeserializer::deserialize_any_from(&offer)
        else {
            panic!("bad pod");
        };
        let keys: Vec<u32> = o.properties.iter().map(|p| p.key).collect();
        assert!(!keys.contains(&FormatProperties::VideoFormat.as_raw()));
        assert!(o.properties.iter().any(|p| p.value == Value::Id(Id(mjpg))));
    }
}
