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
    time::Duration,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JByteBuffer, JClass},
    sys::{jboolean, jbyteArray, jint, jlong, jobjectArray},
};
use skia_safe::{AlphaType, ColorType, ImageInfo, Pixmap, jpeg_encoder};

use super::surface::subsurface;
use crate::camera::{self, Feed, Next, Session};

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
            native("nToSurface", "(JJZ)Z", to_surface as *mut c_void),
            native(
                "nToNv21",
                "(JLjava/nio/ByteBuffer;II)Z",
                to_nv21 as *mut c_void,
            ),
            native("nToNv21Array", "(J[BII)Z", to_nv21_array as *mut c_void),
            native("nJpeg", "(JIII)[B", jpeg as *mut c_void),
            native("nInterrupt", "(J)V", interrupt as *mut c_void),
            native("nClose", "(J)V", close as *mut c_void),
        ],
    )
}

/// What a Java handle points to.
struct Handle {
    feed: Arc<Feed>,
    session: Mutex<Session>,
    /// BGRA scratch for JPEG stills.
    pixels: Mutex<Vec<u8>>,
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
            pixels: Mutex::default(),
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

/// Draws the frame into a Surface's native surface at its buffer size, mirrored with
/// `mirror` (front camera previews).
extern "system" fn to_surface(
    _: JNIEnv,
    _: JClass,
    h: jlong,
    surface: jlong,
    mirror: jboolean,
) -> jboolean {
    let Some(sub) = subsurface(surface) else {
        return 0;
    };
    let s = session(h);
    if s.frame.width == 0 {
        return 0;
    }
    let posted = sub.post_pixels(|pixels, (w, hh)| {
        s.frame
            .to_bgra(pixels, w as usize, hh as usize, mirror != 0)
    });
    match posted {
        Ok(shown) => shown.into(),
        Err(e) => {
            eprintln!("W/droiduin: camera: surface post: {e}");
            0
        }
    }
}

/// Writes the frame as NV21 of `w` x `h` (even) into a direct buffer from its start.
extern "system" fn to_nv21(
    env: JNIEnv,
    _: JClass,
    h: jlong,
    dst: JByteBuffer,
    w: jint,
    hgt: jint,
) -> jboolean {
    let (w, hgt) = (w.max(0) as usize & !1, hgt.max(0) as usize & !1);
    let (Ok(p), Ok(cap)) = (
        env.get_direct_buffer_address(&dst),
        env.get_direct_buffer_capacity(&dst),
    ) else {
        return 0;
    };
    let s = session(h);
    if cap < w * hgt * 3 / 2 || s.frame.width == 0 {
        return 0;
    }
    // SAFETY: the engine's own direct buffer of `cap` bytes, not in the app's hands now.
    let dst = unsafe { std::slice::from_raw_parts_mut(p, cap) };
    s.frame.to_nv21(dst, w, hgt);
    1
}

/// Writes the frame as NV21 of `w` x `h` (even) into a Java array (preview callbacks).
extern "system" fn to_nv21_array(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    dst: JByteArray,
    w: jint,
    hgt: jint,
) -> jboolean {
    let (w, hgt) = (w.max(0) as usize & !1, hgt.max(0) as usize & !1);
    let s = session(h);
    if s.frame.width == 0 {
        return 0;
    }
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
    s.frame.to_nv21(out, w, hgt);
    1
}

/// The frame as a JPEG of `w` x `h` at `quality`; null when there is none.
extern "system" fn jpeg(
    env: JNIEnv,
    _: JClass,
    h: jlong,
    w: jint,
    hgt: jint,
    quality: jint,
) -> jbyteArray {
    let (w, hgt) = (w.max(1) as usize, hgt.max(1) as usize);
    let s = session(h);
    if s.frame.width == 0 {
        return std::ptr::null_mut();
    }
    let mut pixels = handle(h).pixels.lock().unwrap_or_else(|e| e.into_inner());
    pixels.resize(w * hgt * 4, 0);
    s.frame.to_bgra(&mut pixels, w, hgt, false);
    drop(s);
    let info = ImageInfo::new(
        (w as i32, hgt as i32),
        ColorType::BGRA8888,
        AlphaType::Opaque,
        None,
    );
    let mut out = Vec::new();
    let encoded = Pixmap::new(&info, &mut pixels, w * 4).is_some_and(|pixmap| {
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
