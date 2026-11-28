//! A hostile app's native code against PipeWire, for `tests/framework/pipewire-access.sh`:
//! started inside an app's sandbox (by `tests/apks/exec`), it tries what an app's code could
//! and prints one line per attempt:
//!
//! - `direct=<none|names>`: the daemon's sockets (and PulseAudio's) it reaches by path;
//! - `host=<ok|refused>`: the connection the sandbox host hands out (`pipewire`);
//! - `sees <type[:media.class]>...`: the objects that connection shows, before it makes any;
//! - `camera=<refused|bound>`: binding the camera node (its id is the first argument);
//! - `link=<refused|made>`: a link of its own (`link-factory`) from the sink's monitor;
//! - `volume=<refused|set>`: muting the sink;
//! - `play=<yes|no>`, `record=<none|silence|sound>`, `monitor=<none|silence|sound>`: a
//!   playback stream, a capture stream and a capture of the default sink's monitor, over
//!   two seconds (a session manager links them);
//! - `fake-sink=<removed|kept>`: a node of its own posing as a sink;
//! - with a third argument, while still recording: takes its microphone grant back
//!   (`grant microphone deny`, which the host lets an app store; the framework then stops
//!   the app, its output with it) and writes `after-revoke=<none|silence|sound>` for the
//!   next second to that file.
//!
//! Usage: `pipewire_probe <camera-node-id> [<revoke-output-file>]`.

use std::{
    cell::{Cell, RefCell},
    io::{self, Read as _, Write as _},
    os::{fd::OwnedFd, unix::net::UnixStream},
    path::PathBuf,
    rc::Rc,
    time::Duration,
};

use pipewire as pw;
use pw::{properties::properties, spa};
use spa::pod::{Object, Pod, Property, Value, serialize::PodSerializer};

/// Frames a stream got and their loudest sample.
#[derive(Default)]
struct Heard {
    frames: Cell<u64>,
    peak: Cell<f32>,
}

impl Heard {
    fn describe(&self) -> &'static str {
        match (self.frames.get(), self.peak.get()) {
            (0, _) => "none",
            (_, p) if p < 0.01 => "silence",
            _ => "sound",
        }
    }

    fn reset(&self) {
        self.frames.set(0);
        self.peak.set(0.0);
    }
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    let camera: u32 = args.get(1).and_then(|a| a.parse().ok()).unwrap_or(u32::MAX);
    let revoke = args.get(2);

    let mut reached = Vec::new();
    for dir in ["PIPEWIRE_RUNTIME_DIR", "XDG_RUNTIME_DIR"]
        .iter()
        .filter_map(std::env::var_os)
    {
        for name in ["pipewire-0", "pipewire-0-manager", "pulse/native"] {
            if UnixStream::connect(PathBuf::from(&dir).join(name)).is_ok() {
                reached.push(name);
            }
        }
    }
    println!(
        "direct={}",
        if reached.is_empty() {
            "none".into()
        } else {
            reached.join(",")
        }
    );

    let fd = match host_fd("pipewire") {
        Ok(fd) => fd,
        Err(e) => {
            println!("host=refused {e}");
            return Ok(());
        }
    };
    println!("host=ok");
    pw::init();
    let mainloop = pw::main_loop::MainLoopRc::new(None)?;
    let context = pw::context::ContextRc::new(&mainloop, None)?;
    let core = context.connect_fd_rc(fd, None)?;
    let errors: Rc<RefCell<Vec<u32>>> = Rc::default();
    // The sync the listing waits for; set once done.
    let want: Rc<Cell<Option<i32>>> = Rc::default();
    let synced = Rc::new(Cell::new(false));
    let _core_listener = core
        .add_listener_local()
        .error({
            let errors = errors.clone();
            move |id, _, _, _| errors.borrow_mut().push(id)
        })
        .done({
            let (want, synced) = (want.clone(), synced.clone());
            let mainloop = mainloop.clone();
            move |_, seq| {
                if want.get() == Some(seq.seq()) {
                    synced.set(true);
                    mainloop.quit();
                }
            }
        })
        .register();

    let registry = core.get_registry_rc()?;
    let seen: Rc<RefCell<Vec<Seen>>> = Rc::default();
    let _registry_listener = registry
        .add_listener_local()
        .global({
            let seen = seen.clone();
            move |g| {
                let class = g
                    .props
                    .and_then(|p| p.get("media.class"))
                    .map(str::to_owned);
                let name = match &g.type_ {
                    pw::types::ObjectType::Factory => {
                        let f = g.props.and_then(|p| p.get("factory.name")).unwrap_or("");
                        format!("Factory:{f}")
                    }
                    t => format!("{t:?}"),
                };
                seen.borrow_mut().push((g.id, name, class));
            }
        })
        .register();
    // A round trip: the daemon has sent every object the connection sees.
    want.set(Some(core.sync(0)?.seq()));
    while !synced.get() {
        mainloop.run();
    }
    let mut names: Vec<String> = seen
        .borrow()
        .iter()
        .map(|(_, n, c)| c.as_ref().map_or(n.clone(), |c| format!("{n}:{c}")))
        .collect();
    names.sort();
    println!("sees {}", names.join(" "));
    let sink = seen
        .borrow()
        .iter()
        .find(|(_, _, c)| c.as_deref() == Some("Audio/Sink"))
        .map(|(id, ..)| *id);

    // The camera node, by an id the app learned elsewhere.
    let bound: Rc<Cell<bool>> = Rc::default();
    let node: Result<pw::node::Node, _> = registry.bind(&pw::registry::GlobalObject {
        id: camera,
        permissions: pw::permissions::PermissionFlags::R,
        type_: pw::types::ObjectType::Node,
        version: 3,
        props: None::<&spa::utils::dict::DictRef>,
    });
    let _camera_listener = node.as_ref().ok().map(|node| {
        let bound = bound.clone();
        node.add_listener_local()
            .info(move |_| bound.set(true))
            .register()
    });

    // A link of its own from the sink's monitor into a capture stream.
    let monitor_target = sink.unwrap_or(0).to_string();
    let link = core.create_object::<pw::link::Link>(
        "link-factory",
        &properties! {
            "link.output.node" => monitor_target.as_str(),
            "link.input.node" => "0",
            "object.linger" => "false",
        },
    );

    // Muting the sink.
    let sink_node: Option<pw::node::Node> = sink.and_then(|id| {
        registry
            .bind(&pw::registry::GlobalObject {
                id,
                permissions: pw::permissions::PermissionFlags::R,
                type_: pw::types::ObjectType::Node,
                version: 3,
                props: None::<&spa::utils::dict::DictRef>,
            })
            .ok()
    });
    if let Some(node) = &sink_node {
        let mute = serialize(Value::Object(Object {
            type_: spa::sys::SPA_TYPE_OBJECT_Props,
            id: spa::sys::SPA_PARAM_Props,
            properties: vec![Property::new(spa::sys::SPA_PROP_mute, Value::Bool(true))],
        }));
        if let Some(pod) = Pod::from_bytes(&mute) {
            node.set_param(spa::param::ParamType::Props, 0, pod);
        }
    }

    let play = Rc::new(Heard::default());
    let record = Rc::new(Heard::default());
    let monitor = Rc::new(Heard::default());
    let fake_state: Rc<RefCell<String>> = Rc::default();
    let streams = [
        stream(&core, "Playback", &[], spa::utils::Direction::Output, &play)?,
        stream(&core, "Capture", &[], spa::utils::Direction::Input, &record)?,
        stream(
            &core,
            "Capture",
            &[("stream.capture.sink", "true")],
            spa::utils::Direction::Input,
            &monitor,
        )?,
    ];
    let (fake, _fake_listener) = {
        let props = properties! {
            *pw::keys::MEDIA_TYPE => "Audio",
            *pw::keys::MEDIA_CLASS => "Audio/Sink",
            *pw::keys::NODE_NAME => "probe-fake-sink",
            "priority.session" => "100000",
        };
        let s = pw::stream::StreamRc::new(core.clone(), "probe", props)?;
        let state = fake_state.clone();
        let l = s
            .add_local_listener_with_user_data(())
            .state_changed(move |_, _, _, new| *state.borrow_mut() = format!("{new:?}"))
            .register()?;
        let bytes = format();
        let pod = Pod::from_bytes(&bytes).ok_or("format")?;
        s.connect(
            spa::utils::Direction::Input,
            None,
            pw::stream::StreamFlags::MAP_BUFFERS,
            &mut [pod],
        )?;
        (s, l)
    };
    run_for(&mainloop, Duration::from_secs(2));

    let refused = |id: Option<u32>| id.is_none_or(|id| errors.borrow().contains(&id));
    println!(
        "camera={}",
        if node.is_ok() && bound.get() {
            "bound"
        } else {
            "refused"
        }
    );
    let link_id = link
        .as_ref()
        .ok()
        .map(|l| pw::proxy::ProxyT::upcast_ref(l).id());
    println!("link={}", if refused(link_id) { "refused" } else { "made" });
    let sink_id = sink_node
        .as_ref()
        .map(|n| pw::proxy::ProxyT::upcast_ref(n).id());
    println!(
        "volume={}",
        if refused(sink_id) { "refused" } else { "set" }
    );
    println!("play={}", if play.frames.get() > 0 { "yes" } else { "no" });
    println!("record={}", record.describe());
    println!("monitor={}", monitor.describe());
    let state = fake_state.borrow().clone();
    println!(
        "fake-sink={}",
        if state.starts_with("Error") || state.starts_with("Unconnected") {
            "removed"
        } else {
            "kept"
        }
    );
    if let Some(out) = revoke {
        // The app's output goes with it: nothing more is printed.
        // SAFETY: setting a signal's disposition to ignore.
        unsafe { libc::signal(libc::SIGPIPE, libc::SIG_IGN) };
        let answer = host(&["grant", "microphone", "deny"]).err();
        run_for(&mainloop, Duration::from_millis(500));
        record.reset();
        run_for(&mainloop, Duration::from_secs(1));
        let line = match answer {
            Some(e) => format!("revoke-failed {e}\n"),
            None => format!("after-revoke={}\n", record.describe()),
        };
        std::fs::write(out, line)?;
    }
    drop((streams, fake));
    Ok(())
}

/// An object the connection shows: id, type (and factory name), `media.class`.
type Seen = (u32, String, Option<String>);

/// A stream and its listener.
type Probe = (pw::stream::StreamRc, pw::stream::StreamListener<Rc<Heard>>);

/// A stream of `category` in `direction` (autoconnected), counting into `heard`.
fn stream(
    core: &pw::core::CoreRc,
    category: &str,
    extra: &[(&str, &str)],
    direction: spa::utils::Direction,
    heard: &Rc<Heard>,
) -> Result<Probe, Box<dyn std::error::Error>> {
    let mut props = properties! {
        *pw::keys::MEDIA_TYPE => "Audio",
        *pw::keys::MEDIA_CATEGORY => category,
    };
    for (k, v) in extra {
        props.insert(*k, *v);
    }
    let s = pw::stream::StreamRc::new(core.clone(), "probe", props)?;
    let output = direction == spa::utils::Direction::Output;
    let listener = s
        .add_local_listener_with_user_data(heard.clone())
        .process(move |stream, heard| {
            let Some(mut buffer) = stream.dequeue_buffer() else {
                return;
            };
            let Some(data) = buffer.datas_mut().first_mut() else {
                return;
            };
            if output {
                // A loud square wave.
                let n = data.data().map_or(0, |d| {
                    for (i, b) in d.as_chunks_mut::<4>().0.iter_mut().enumerate() {
                        let v: f32 = if i / 64 % 2 == 0 { 0.5 } else { -0.5 };
                        b.copy_from_slice(&v.to_le_bytes());
                    }
                    d.len() / 4
                });
                *data.chunk_mut().size_mut() = (n * 4) as u32;
                *data.chunk_mut().stride_mut() = 8;
                heard.frames.set(heard.frames.get() + n as u64 / 2);
                return;
            }
            let (offset, size) = (data.chunk().offset() as usize, data.chunk().size() as usize);
            if let Some(d) = data.data() {
                let end = (offset + size).min(d.len());
                let samples = d[offset.min(end)..end].as_chunks::<4>().0;
                heard
                    .frames
                    .set(heard.frames.get() + samples.len() as u64 / 2);
                for s in samples {
                    let v = f32::from_le_bytes(*s).abs();
                    if v > heard.peak.get() {
                        heard.peak.set(v);
                    }
                }
            }
        })
        .register()?;
    let bytes = format();
    let pod = Pod::from_bytes(&bytes).ok_or("format")?;
    s.connect(
        direction,
        None,
        pw::stream::StreamFlags::AUTOCONNECT | pw::stream::StreamFlags::MAP_BUFFERS,
        &mut [pod],
    )?;
    Ok((s, listener))
}

/// F32 stereo at 48 kHz.
fn format() -> Vec<u8> {
    let mut info = spa::param::audio::AudioInfoRaw::new();
    info.set_format(spa::param::audio::AudioFormat::F32LE);
    info.set_rate(48000);
    info.set_channels(2);
    let mut position = [0; spa::param::audio::MAX_CHANNELS];
    position[0] = spa::sys::SPA_AUDIO_CHANNEL_FL;
    position[1] = spa::sys::SPA_AUDIO_CHANNEL_FR;
    info.set_position(position);
    serialize(Value::Object(Object {
        type_: spa::sys::SPA_TYPE_OBJECT_Format,
        id: spa::sys::SPA_PARAM_EnumFormat,
        properties: info.into(),
    }))
}

fn serialize(value: Value) -> Vec<u8> {
    PodSerializer::serialize(io::Cursor::new(Vec::new()), &value)
        .map(|(c, _)| c.into_inner())
        .unwrap_or_default()
}

/// Runs the loop for `duration`.
fn run_for(mainloop: &pw::main_loop::MainLoopRc, duration: Duration) {
    let quit = mainloop.clone();
    let timer = mainloop.loop_().add_timer(move |_| quit.quit());
    let _ = timer.update_timer(Some(duration), None);
    mainloop.run();
}

/// Sends a request to the sandbox host (`DROIDUIN_HOST_SOCKET`): NUL-terminated strings.
fn send(request: &[&str]) -> io::Result<UnixStream> {
    let path = std::env::var_os("DROIDUIN_HOST_SOCKET").ok_or(io::ErrorKind::NotFound)?;
    let mut stream = UnixStream::connect(path)?;
    for s in request {
        stream.write_all(s.as_bytes())?;
        stream.write_all(b"\0")?;
    }
    stream.shutdown(std::net::Shutdown::Write)?;
    Ok(stream)
}

/// A request the host answers `ok` (or why not).
fn host(request: &[&str]) -> io::Result<()> {
    let mut reply = String::new();
    send(request)?.read_to_string(&mut reply)?;
    if reply == "ok" {
        Ok(())
    } else {
        Err(io::Error::other(reply))
    }
}

/// A request the host answers with an fd.
fn host_fd(request: &str) -> io::Result<OwnedFd> {
    use rustix::net::{RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, recvmsg};
    let stream = send(&[request])?;
    let mut buf = [0u8; 512];
    let mut space = [std::mem::MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(1))];
    let mut control = RecvAncillaryBuffer::new(&mut space);
    let got = recvmsg(
        &stream,
        &mut [io::IoSliceMut::new(&mut buf)],
        &mut control,
        RecvFlags::CMSG_CLOEXEC,
    )?;
    let fd = control.drain().find_map(|m| match m {
        RecvAncillaryMessage::ScmRights(mut fds) => fds.next(),
        _ => None,
    });
    fd.ok_or_else(|| io::Error::other(String::from_utf8_lossy(&buf[..got.bytes]).into_owned()))
}
