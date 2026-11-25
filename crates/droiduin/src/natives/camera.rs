//! `android.hardware.camera2.impl.CameraNative` natives: cameras and open camera sessions of
//! `crate::camera`, for Camera2 and the old `android.hardware.Camera`.
//!
//! A handle is a boxed [`Handle`] owned by the Java `CaptureEngine`, whose capture thread
//! makes every call on it but [`interrupt`], which only touches the feed; the engine frees it
//! (`nClose`) after that thread ended. Frames go from the session's frame straight into each
//! output: a Surface's next buffer, a direct ByteBuffer or a Java array (NV21), one pass each.

use std::{
    ffi::c_void,
    sync::{Arc, Mutex, MutexGuard},
    time::{Duration, Instant},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JByteBuffer, JClass},
    sys::{jboolean, jbyteArray, jint, jlong, jobjectArray},
};
use skia_safe::{AlphaType, ColorType, ImageInfo, Pixmap, jpeg_encoder};

use super::surface::subsurface;
use crate::camera::{self, Feed, Next, Session, convert::View, perf::Output};

const CLASS: &str = "android/hardware/camera2/impl/CameraNative";
const IO_EXCEPTION: &str = "java/io/IOException";

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nPresent", "()Z", present as *mut c_void),
            native("nCameras", "(Z)[Ljava/lang/String;", cameras as *mut c_void),
            native("nOpen", "(ZI)J", open as *mut c_void),
            native("nStart", "(JIII)J", start as *mut c_void),
            native("nStop", "(J)V", stop as *mut c_void),
            native("nNext", "(JI)J", next as *mut c_void),
            native("nFrameSize", "(J)J", frame_size as *mut c_void),
            native("nToSurface", "(JJIIIIZ)Z", to_surface as *mut c_void),
            native(
                "nToNv21",
                "(JLjava/nio/ByteBuffer;III)Z",
                to_nv21 as *mut c_void,
            ),
            native("nToNv21Array", "(J[BIII)Z", to_nv21_array as *mut c_void),
            native("nStill", "(JIIII)J", still as *mut c_void),
            native("nEncodeJpeg", "(JI)[B", encode_jpeg as *mut c_void),
            native("nInterrupt", "(J)V", interrupt as *mut c_void),
            native("nClose", "(J)V", close as *mut c_void),
        ],
    )
}

/// What a Java handle points to.
struct Handle {
    feed: Arc<Feed>,
    session: Mutex<Session>,
}

/// A still picture to encode (`nStill`, then `nEncodeJpeg` frees it): opaque BGRA rows.
struct Still {
    pixels: Vec<u8>,
    width: usize,
    height: usize,
}

fn handle<'a>(h: jlong) -> &'a Handle {
    // SAFETY: a live handle from `open` (see the module docs).
    unsafe { &*(h as *const Handle) }
}

fn session<'a>(h: jlong) -> MutexGuard<'a, Session> {
    handle(h).session.lock().unwrap_or_else(|e| e.into_inner())
}

fn throw(env: &mut JNIEnv, message: &str) {
    let _ = env.throw_new(IO_EXCEPTION, message);
}

extern "system" fn present(_: JNIEnv, _: JClass) -> jboolean {
    camera::present().into()
}

/// The cameras, one string each: the name, then a tab and `<w>x<h>:<fps>,<fps>...` per mode
/// (largest first). Throws IOException when the real cameras can't be reached.
extern "system" fn cameras(mut env: JNIEnv, _: JClass, real: jboolean) -> jobjectArray {
    let list = match camera::cameras(real != 0) {
        Ok(list) => list,
        Err(e) => {
            throw(&mut env, &e.to_string());
            return std::ptr::null_mut();
        }
    };
    let strings: Vec<String> = list
        .iter()
        .map(|c| {
            let mut s = c.name.replace('\t', " ");
            for m in &c.modes {
                let fps: Vec<String> = m.fps.iter().map(u32::to_string).collect();
                s.push_str(&format!("\t{}x{}:{}", m.width, m.height, fps.join(",")));
            }
            s
        })
        .collect();
    let array = (|| -> jni::errors::Result<jobjectArray> {
        let array = env.new_object_array(
            strings.len() as i32,
            "java/lang/String",
            jni::objects::JObject::null(),
        )?;
        for (i, s) in strings.iter().enumerate() {
            let s = env.new_string(s)?;
            env.set_object_array_element(&array, i as i32, s)?;
        }
        Ok(array.into_raw())
    })();
    array.unwrap_or(std::ptr::null_mut())
}

/// Opens camera `index`; throws IOException.
extern "system" fn open(mut env: JNIEnv, _: JClass, real: jboolean, index: jint) -> jlong {
    match Session::open(real != 0, index.max(0) as usize) {
        Ok(session) => Box::into_raw(Box::new(Handle {
            feed: session.feed().clone(),
            session: Mutex::new(session),
        })) as jlong,
        Err(e) => {
            throw(&mut env, &e.to_string());
            0
        }
    }
}

/// Streams near `w` x `h` at `fps`; the size streamed, `w << 32 | h`. Throws IOException.
extern "system" fn start(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    w: jint,
    hgt: jint,
    fps: jint,
) -> jlong {
    let result = session(h).start(w.max(2) as u32, hgt.max(2) as u32, fps.max(1) as u32);
    match result {
        Ok((w, h)) => (i64::from(w) << 32) | i64::from(h),
        Err(e) => {
            throw(&mut env, &e.to_string());
            0
        }
    }
}

extern "system" fn stop(_: JNIEnv, _: JClass, h: jlong) {
    session(h).stop();
}

/// Waits up to `timeout_ms` for a frame: its timestamp (ns), 0 when none came (or woken),
/// -1 once the camera is gone.
extern "system" fn next(_: JNIEnv, _: JClass, h: jlong, timeout_ms: jint) -> jlong {
    let mut s = session(h);
    match s.next(Duration::from_millis(timeout_ms.max(0) as u64)) {
        Next::Frame => s.frame.timestamp.max(1),
        Next::Timeout => 0,
        Next::Closed => -1,
    }
}

/// The current frame's size, `w << 32 | h` (0 before the first).
extern "system" fn frame_size(_: JNIEnv, _: JClass, h: jlong) -> jlong {
    let s = session(h);
    (i64::from(s.frame.width) << 32) | i64::from(s.frame.height)
}

/// Quarter turns of an angle in degrees (any multiple of 90).
fn quarters(degrees: jint) -> u8 {
    (degrees.rem_euclid(360) / 90) as u8
}

/// Draws the frame into a Surface's native surface at its buffer size: the upright picture of
/// a `sensor_w` x `sensor_h` frame (the buffer's size when 0) of a camera turned
/// `orientation` degrees, mirrored with `mirror` (front camera previews), then turned
/// `rotation` degrees clockwise (see [`View`]).
extern "system" fn to_surface(
    _: JNIEnv,
    _: JClass,
    h: jlong,
    surface: jlong,
    sensor_w: jint,
    sensor_h: jint,
    orientation: jint,
    rotation: jint,
    mirror: jboolean,
) -> jboolean {
    let Some(sub) = subsurface(surface) else {
        return 0;
    };
    let mut s = session(h);
    if s.frame.width == 0 {
        return 0;
    }
    let start = Instant::now();
    let posted = sub.post_pixels(|pixels, (w, hh)| {
        let (w, hh) = (w as usize, hh as usize);
        let sensor = if sensor_w > 0 && sensor_h > 0 {
            (sensor_w as usize, sensor_h as usize)
        } else {
            (w, hh)
        };
        let view = View::sensor(
            sensor.0,
            sensor.1,
            quarters(orientation),
            quarters(rotation),
            mirror != 0,
        );
        s.frame.to_bgra(pixels, w, hh, view)
    });
    s.perf.output(Output::Surface, start);
    match posted {
        Ok(shown) => shown.into(),
        Err(e) => {
            eprintln!("W/droiduin: camera: surface post: {e}");
            0
        }
    }
}

/// The sensor layout of a camera turned `orientation` degrees: the upright picture turned back.
fn sensor_view(w: usize, h: usize, orientation: jint) -> View {
    let q = quarters(orientation);
    View::sensor(w, h, q, (4 - q) % 4, false)
}

/// Writes the frame as NV21 of `w` x `h` (even) into a direct buffer from its start, in the
/// sensor layout of a camera turned `orientation` degrees.
extern "system" fn to_nv21(
    env: JNIEnv,
    _: JClass,
    h: jlong,
    dst: JByteBuffer,
    w: jint,
    hgt: jint,
    orientation: jint,
) -> jboolean {
    let (w, hgt) = (w.max(0) as usize & !1, hgt.max(0) as usize & !1);
    let (Ok(p), Ok(cap)) = (
        env.get_direct_buffer_address(&dst),
        env.get_direct_buffer_capacity(&dst),
    ) else {
        return 0;
    };
    let mut s = session(h);
    if cap < w * hgt * 3 / 2 || s.frame.width == 0 {
        return 0;
    }
    // SAFETY: the engine's own direct buffer of `cap` bytes, not in the app's hands now.
    let dst = unsafe { std::slice::from_raw_parts_mut(p, cap) };
    let start = Instant::now();
    s.frame
        .to_nv21(dst, w, hgt, sensor_view(w, hgt, orientation));
    s.perf.output(Output::Nv21, start);
    1
}

/// Writes the frame as NV21 of `w` x `h` (even) into a Java array (preview callbacks), in
/// the sensor layout of a camera turned `orientation` degrees.
extern "system" fn to_nv21_array(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    dst: JByteArray,
    w: jint,
    hgt: jint,
    orientation: jint,
) -> jboolean {
    let (w, hgt) = (w.max(0) as usize & !1, hgt.max(0) as usize & !1);
    let mut s = session(h);
    if s.frame.width == 0 {
        return 0;
    }
    let start = Instant::now();
    // SAFETY: no JNI calls while the elements are held.
    let Ok(mut bytes) =
        (unsafe { env.get_array_elements_critical(&dst, jni::objects::ReleaseMode::CopyBack) })
    else {
        return 0;
    };
    if bytes.len() < w * hgt * 3 / 2 {
        return 0;
    }
    // SAFETY: i8 and u8 have the same layout.
    let out =
        unsafe { std::slice::from_raw_parts_mut(bytes.as_mut_ptr().cast::<u8>(), bytes.len()) };
    s.frame
        .to_nv21(out, w, hgt, sensor_view(w, hgt, orientation));
    drop(bytes);
    s.perf.output(Output::Nv21, start);
    1
}

/// The frame as a still picture for [`encode_jpeg`] (0 when there is none): `w` x `h` in the
/// sensor layout of a camera turned `orientation` degrees, turned `rotation` degrees
/// clockwise (the app's JPEG rotation; a quarter turn swaps the picture's width and height).
/// Only the conversion happens here, on the capture thread; encoding is left to another.
extern "system" fn still(
    _: JNIEnv,
    _: JClass,
    h: jlong,
    w: jint,
    hgt: jint,
    orientation: jint,
    rotation: jint,
) -> jlong {
    let (sw, sh) = (w.max(1) as usize, hgt.max(1) as usize);
    let (q, r) = (quarters(orientation), quarters(rotation));
    let view = View::sensor(sw, sh, q, (4 + r - q) % 4, false);
    let (width, height) = if r % 2 == 1 { (sh, sw) } else { (sw, sh) };
    let mut s = session(h);
    if s.frame.width == 0 {
        return 0;
    }
    let start = Instant::now();
    let mut pixels = vec![0; width * height * 4];
    s.frame.to_bgra(&mut pixels, width, height, view);
    s.perf.output(Output::Still, start);
    Box::into_raw(Box::new(Still {
        pixels,
        width,
        height,
    })) as jlong
}

/// Encodes a still from [`still`] as a JPEG at `quality` and frees it; null when encoding
/// failed. Any thread.
extern "system" fn encode_jpeg(env: JNIEnv, _: JClass, still: jlong, quality: jint) -> jbyteArray {
    if still == 0 {
        return std::ptr::null_mut();
    }
    // SAFETY: from `still`, handed back once.
    let mut still = unsafe { Box::from_raw(still as *mut Still) };
    let info = ImageInfo::new(
        (still.width as i32, still.height as i32),
        ColorType::BGRA8888,
        AlphaType::Opaque,
        None,
    );
    let mut out = Vec::new();
    let row = still.width * 4;
    let encoded = Pixmap::new(&info, &mut still.pixels, row).is_some_and(|pixmap| {
        let options = jpeg_encoder::Options {
            quality: quality.clamp(1, 100) as u32,
            ..Default::default()
        };
        jpeg_encoder::encode(&pixmap, &mut out, &options)
    });
    if !encoded {
        return std::ptr::null_mut();
    }
    env.byte_array_from_slice(&out)
        .map_or(std::ptr::null_mut(), |a| a.into_raw())
}

/// Wakes the capture thread from `nNext` (any thread).
extern "system" fn interrupt(_: JNIEnv, _: JClass, h: jlong) {
    handle(h).feed.interrupt();
}

extern "system" fn close(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: from `open`, freed once by the engine after its thread ended.
        drop(unsafe { Box::from_raw(h as *mut Handle) });
    }
}
