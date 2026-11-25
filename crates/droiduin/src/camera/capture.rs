//! Real cameras: the portal's PipeWire remote, connected once per process on a thread of its
//! own (`crate::pipewire_loop`). At connection the camera nodes (`media.class = Video/Source`,
//! `media.role = Camera`) are listed with their `EnumFormat`s, which become the cameras'
//! modes; then each started [`Stream`] is a PipeWire input stream on one node in one format,
//! whose buffers are converted into the session's [`Feed`] on that thread.
//!
//! Formats: raw (I420, NV12, YUY2, UYVY, RGB) and, when the system FFmpeg decodes it, MJPEG,
//! which USB webcams send at their largest sizes at full rate (a raw 1080p fits USB 2 only
//! at about 5 fps). Per size the format with the highest rate wins, raw on a tie. Linking the stream to the node is the session manager's job (WirePlumber), as
//! for any PipeWire client.

use std::{
    cell::{Cell, RefCell},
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

enum Command {
    Start {
        id: u32,
        node: u32,
        size: (u32, u32),
        fps: u32,
        layout: Layout,
        feed: Arc<Feed>,
    },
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
            Ok(Thread {
                core,
                _registry: registry,
                streams: RefCell::default(),
            })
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
        remote
            .tx
            .send(Command::Start {
                id,
                node,
                size,
                fps,
                layout,
                feed,
            })
            .map_err(|_| io::Error::other("the camera thread is gone"))?;
        Ok(Stream { id, remote })
    }

    pub(super) fn stop(self) {
        let _ = self.remote.tx.send(Command::Stop(self.id));
    }
}

/// The camera thread's state.
struct Thread {
    core: pw::core::CoreRc,
    _registry: pw::registry::RegistryRc,
    streams: RefCell<HashMap<u32, Entry>>,
}

struct Entry {
    // Dropped before the stream it listens to.
    _listener: pw::stream::StreamListener<Capture>,
    _stream: pw::stream::StreamRc,
}

/// A stream's state on the camera thread.
struct Capture {
    feed: Arc<Feed>,
    work: Frame,
    layout: Layout,
    size: (u32, u32),
    /// The decoder of an MJPEG stream.
    mjpeg: Option<crate::ffmpeg::codec::Decoder>,
}

impl Thread {
    fn handle(&self, command: Command) {
        match command {
            Command::Start {
                id,
                node,
                size,
                fps,
                layout,
                feed,
            } => match self.start(node, size, fps, layout, feed.clone()) {
                Ok(entry) => {
                    self.streams.borrow_mut().insert(id, entry);
                }
                Err(e) => {
                    eprintln!("W/droiduin: camera: PipeWire stream failed: {e}");
                    feed.close();
                }
            },
            Command::Stop(id) => {
                self.streams.borrow_mut().remove(&id);
            }
        }
    }

    fn start(
        &self,
        node: u32,
        size: (u32, u32),
        fps: u32,
        layout: Layout,
        feed: Arc<Feed>,
    ) -> Result<Entry, String> {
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
            feed,
            work: Frame::default(),
            layout,
            size,
            mjpeg,
        };
        let listener = stream
            .add_local_listener_with_user_data(capture)
            .param_changed(|_, capture, id, param| {
                if id == ParamType::Format.as_raw()
                    && let Some(param) = param
                {
                    capture.negotiated(param);
                }
            })
            .state_changed(|_, capture, _, state| {
                if let pw::stream::StreamState::Error(e) = state {
                    eprintln!("W/droiduin: camera: stream error: {e}");
                    capture.feed.close();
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
        let params: Rc<RefCell<Vec<Vec<u8>>>> = Rc::default();
        let listener = {
            let params = params.clone();
            node.add_listener_local()
                .param(move |_, _, _, _, pod| {
                    if let Some(pod) = pod {
                        params.borrow_mut().push(pod.as_bytes().to_vec());
                    }
                })
                .register()
        };
        node.enum_params(0, Some(ParamType::EnumFormat), 0, u32::MAX);
        nodes.push((*serial, name.clone(), node, listener, params));
    }
    roundtrip(mainloop, core)?;
    let mjpeg = crate::ffmpeg::codec::decodes(c"mjpeg");
    let cameras = nodes
        .into_iter()
        .filter_map(|(serial, name, _node, _listener, params)| {
            let params = params.borrow();
            let modes = modes(&params, mjpeg);
            if modes.is_empty() {
                eprintln!(
                    "I/droiduin: camera: {name}: no usable mode among {} formats",
                    params.len()
                );
            }
            (!modes.is_empty()).then_some(Camera {
                name,
                node: Some(serial),
                modes,
            })
        })
        .collect::<Vec<_>>();
    if found.is_empty() {
        eprintln!("I/droiduin: camera: the portal's remote lists no camera node");
    }
    Ok((registry, cameras))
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
