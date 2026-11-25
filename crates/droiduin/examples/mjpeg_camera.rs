//! A webcam that sends MJPEG, for `tests/framework/camera.sh` performance runs: a
//! `Video/Source` node with the Camera role on the PipeWire daemon whose socket is the first
//! argument (the test's own daemon, never the desktop's), offering the JPEGs of the folder in
//! the second argument (`<w>x<h>-<n>.jpg`, as FFmpeg writes them) at 30 frames per second,
//! one MJPEG size per size found. Once a consumer picks a size, that size's JPEGs go out in
//! turn, paced by a timer (the node drives the graph, as a camera does).
//!
//! Usage: `mjpeg_camera <pipewire-socket> <jpeg-folder>`; prints `ready` once connected.

use std::{
    cell::RefCell, collections::BTreeMap, io, os::unix::net::UnixStream, path::Path, rc::Rc,
    time::Duration,
};

use pipewire as pw;
use pw::{properties::properties, spa};
use spa::{
    param::{ParamType, format::FormatProperties},
    pod::{ChoiceValue, Object, Pod, Property, PropertyFlags, Value, serialize::PodSerializer},
    utils::{Choice, ChoiceEnum, ChoiceFlags, Fraction, Id, Rectangle},
};

const FPS: u32 = 30;

/// JPEG frames per size.
type Frames = BTreeMap<(u32, u32), Vec<Vec<u8>>>;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    let [_, socket, folder] = &args[..] else {
        return Err("usage: mjpeg_camera <pipewire-socket> <jpeg-folder>".into());
    };
    let frames = load(Path::new(folder))?;
    if frames.is_empty() {
        return Err(format!("no <w>x<h>-<n>.jpg in {folder}").into());
    }
    let largest = frames.values().flatten().map(Vec::len).max().unwrap_or(0);

    pw::init();
    let mainloop = pw::main_loop::MainLoopRc::new(None)?;
    let context = pw::context::ContextRc::new(&mainloop, None)?;
    let fd = UnixStream::connect(socket)?;
    let core = context.connect_fd_rc(fd.into(), None)?;
    let stream = pw::stream::StreamRc::new(
        core.clone(),
        "mjpeg-camera",
        properties! {
            *pw::keys::MEDIA_TYPE => "Video",
            *pw::keys::MEDIA_CATEGORY => "Capture",
            *pw::keys::MEDIA_ROLE => "Camera",
            *pw::keys::MEDIA_CLASS => "Video/Source",
            *pw::keys::NODE_NAME => "mjpeg-camera",
            *pw::keys::NODE_DESCRIPTION => "MJPEG Test Camera",
        },
    )?;

    // The negotiated size's frames and the next one to send.
    let state: Rc<RefCell<(Vec<Vec<u8>>, usize)>> = Rc::default();
    let frames = Rc::new(frames);
    let _listener = stream
        .add_local_listener_with_user_data(state.clone())
        .param_changed({
            let frames = frames.clone();
            move |stream, state, id, param| {
                if id != ParamType::Format.as_raw() {
                    return;
                }
                let Some(size) = param.and_then(size_of) else {
                    return;
                };
                state.borrow_mut().0 = frames.get(&size).cloned().unwrap_or_default();
                if let Ok(buffers) = buffers_pod(largest)
                    && let Some(pod) = Pod::from_bytes(&buffers)
                {
                    let _ = stream.update_params(&mut [pod]);
                }
            }
        })
        .process(|stream, state| {
            let Some(mut buffer) = stream.dequeue_buffer() else {
                return;
            };
            let mut state = state.borrow_mut();
            let (frames, next) = &mut *state;
            if frames.is_empty() {
                return;
            }
            let jpeg = &frames[*next % frames.len()];
            *next += 1;
            let Some(data) = buffer.datas_mut().first_mut() else {
                return;
            };
            let n = match data.data() {
                Some(bytes) if bytes.len() >= jpeg.len() => {
                    bytes[..jpeg.len()].copy_from_slice(jpeg);
                    jpeg.len()
                }
                _ => 0,
            };
            let chunk = data.chunk_mut();
            *chunk.offset_mut() = 0;
            *chunk.stride_mut() = 0;
            *chunk.size_mut() = n as u32;
        })
        .register()?;

    let format = format_pod(frames.keys().copied().collect())?;
    let mut params = [Pod::from_bytes(&format).ok_or("bad format pod")?];
    stream.connect(
        spa::utils::Direction::Output,
        None,
        pw::stream::StreamFlags::DRIVER | pw::stream::StreamFlags::MAP_BUFFERS,
        &mut params,
    )?;

    let timer = mainloop.loop_().add_timer({
        let stream = stream.clone();
        move |_| {
            let _ = stream.trigger_process();
        }
    });
    let period = Duration::from_nanos(1_000_000_000 / u64::from(FPS));
    timer
        .update_timer(Some(period), Some(period))
        .into_result()?;
    println!("ready");
    mainloop.run();
    Ok(())
}

/// The folder's `<w>x<h>-<n>.jpg` files by size, in name order.
fn load(folder: &Path) -> io::Result<Frames> {
    let mut names: Vec<_> = std::fs::read_dir(folder)?
        .filter_map(|e| e.ok().map(|e| e.path()))
        .collect();
    names.sort();
    let mut frames = Frames::new();
    for path in names {
        let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        let Some((size, _)) = name.strip_suffix(".jpg").and_then(|n| n.split_once('-')) else {
            continue;
        };
        let Some((w, h)) = size.split_once('x') else {
            continue;
        };
        let (Ok(w), Ok(h)) = (w.parse(), h.parse()) else {
            continue;
        };
        frames
            .entry((w, h))
            .or_default()
            .push(std::fs::read(&path)?);
    }
    Ok(frames)
}

/// The size of a negotiated format.
fn size_of(param: &Pod) -> Option<(u32, u32)> {
    let (_, Value::Object(object)) =
        spa::pod::deserialize::PodDeserializer::deserialize_any_from(param.as_bytes()).ok()?
    else {
        return None;
    };
    let value = &object
        .properties
        .iter()
        .find(|p| p.key == FormatProperties::VideoSize.as_raw())?
        .value;
    match value {
        Value::Rectangle(r)
        | Value::Choice(ChoiceValue::Rectangle(Choice(_, ChoiceEnum::None(r)))) => {
            Some((r.width, r.height))
        }
        _ => None,
    }
}

fn property(key: FormatProperties, value: Value) -> Property {
    Property {
        key: key.as_raw(),
        flags: PropertyFlags::empty(),
        value,
    }
}

/// MJPEG at `sizes` (the largest by default), 30 fps.
fn format_pod(mut sizes: Vec<(u32, u32)>) -> Result<Vec<u8>, String> {
    sizes.sort_by_key(|&(w, h)| std::cmp::Reverse(w * h));
    let rects: Vec<Rectangle> = sizes
        .iter()
        .map(|&(width, height)| Rectangle { width, height })
        .collect();
    serialize(Object {
        type_: spa::sys::SPA_TYPE_OBJECT_Format,
        id: ParamType::EnumFormat.as_raw(),
        properties: vec![
            property(
                FormatProperties::MediaType,
                Value::Id(Id(spa::sys::SPA_MEDIA_TYPE_video)),
            ),
            property(
                FormatProperties::MediaSubtype,
                Value::Id(Id(spa::sys::SPA_MEDIA_SUBTYPE_mjpg)),
            ),
            property(
                FormatProperties::VideoSize,
                Value::Choice(ChoiceValue::Rectangle(Choice(
                    ChoiceFlags::empty(),
                    ChoiceEnum::Enum {
                        default: rects[0],
                        alternatives: rects.clone(),
                    },
                ))),
            ),
            property(
                FormatProperties::VideoFramerate,
                Value::Fraction(Fraction { num: FPS, denom: 1 }),
            ),
        ],
    })
}

/// Buffers that hold the largest JPEG, in memfds the consumer can map.
fn buffers_pod(size: usize) -> Result<Vec<u8>, String> {
    let int = |key, value| Property {
        key,
        flags: PropertyFlags::empty(),
        value: Value::Int(value),
    };
    serialize(Object {
        type_: spa::sys::SPA_TYPE_OBJECT_ParamBuffers,
        id: ParamType::Buffers.as_raw(),
        properties: vec![
            int(spa::sys::SPA_PARAM_BUFFERS_buffers, 4),
            int(spa::sys::SPA_PARAM_BUFFERS_blocks, 1),
            int(spa::sys::SPA_PARAM_BUFFERS_size, size as i32),
            int(spa::sys::SPA_PARAM_BUFFERS_stride, 0),
            int(
                spa::sys::SPA_PARAM_BUFFERS_dataType,
                1 << spa::sys::SPA_DATA_MemFd,
            ),
        ],
    })
}

fn serialize(object: Object) -> Result<Vec<u8>, String> {
    PodSerializer::serialize(io::Cursor::new(Vec::new()), &Value::Object(object))
        .map(|(cursor, _)| cursor.into_inner())
        .map_err(|e| format!("{e:?}"))
}
