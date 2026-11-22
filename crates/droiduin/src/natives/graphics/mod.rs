//! Natives of `android.graphics` and `droiduin.graphics`: display list replay into a Skia
//! `Picture` (the render thread's input), a raster PNG or a bitmap (vector drawable
//! renditions), text ([`text`]: typefaces, shaped `Paint` measurement, `android.text` line
//! breaking), bitmaps ([`bitmap`]) and `Path.op` ([`pathops`]).
//!
//! Drawing makes no JNI call per op: `Canvas` records into a direct `ByteBuffer`, and one call
//! per frame ([`record_picture`]) replays it ([`replay`]). The list's object table arrives as a
//! `long[]` of bitmap handles in the same call. A Picture handle is a `Box<skia_safe::Picture>`
//! pointer; whoever takes ownership frees it (`nFreePicture`).

pub(crate) mod bitmap;
mod ninepatch;
mod pathops;
mod replay;
mod text;

use std::ffi::c_void;
use std::time::Instant;

use jni::objects::{JByteBuffer, JClass, JLongArray, JString};
use jni::sys::{jint, jlong};
use jni::{JNIEnv, NativeMethod};
use skia_safe::{Color, Image, Picture, PictureRecorder, Rect, surfaces};

use replay::replay;

const PAINT: &str = "android/graphics/Paint";
const IAE: &str = "java/lang/IllegalArgumentException";

thread_local! {
    /// Object table scratch: Java's handles, then their images for one replay.
    static OBJECTS: std::cell::RefCell<(Vec<jlong>, Vec<Option<Image>>)> =
        std::cell::RefCell::default();
}

/// Binds the graphics natives. A classpath without the framework has no `Paint`; registration
/// is then skipped.
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(PAINT) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    macro_rules! m {
        ($name:literal, $sig:literal, $f:expr) => {
            NativeMethod {
                name: $name.into(),
                sig: $sig.into(),
                fn_ptr: $f as *mut c_void,
            }
        };
    }
    text::init_fonts_dir(env)?;
    text::register(env)?;
    env.register_native_methods(
        "droiduin/graphics/DisplayList",
        &[
            m!(
                "nRecordPicture",
                "(Ljava/nio/ByteBuffer;I[JIII)J",
                record_picture
            ),
            m!("nFreePicture", "(J)V", free_picture),
            m!("nReplayInto", "(Ljava/nio/ByteBuffer;I[JIJ)V", replay_into),
        ],
    )?;
    env.register_native_methods(
        "droiduin/graphics/Debug",
        &[
            m!(
                "nRenderPng",
                "(Ljava/nio/ByteBuffer;I[JIIILjava/lang/String;)V",
                render_png
            ),
            m!(
                "nRasterReplayNanos",
                "(Ljava/nio/ByteBuffer;I[JIIII)J",
                raster_replay_nanos
            ),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/Bitmap",
        &[
            m!("nCreate", "(IIIZ)J", bitmap::create),
            m!("nFree", "(J)V", bitmap::free),
            m!("nCopy", "(JIIZ)J", bitmap::copy),
            m!("nGetPixel", "(JII)I", bitmap::get_pixel),
            m!("nSetPixel", "(JIII)V", bitmap::set_pixel),
            m!("nGetPixels", "(J[IIIIIII)V", bitmap::get_pixels),
            m!("nSetPixels", "(J[IIIIIII)V", bitmap::set_pixels),
            m!("nErase", "(JI)V", bitmap::erase),
            m!("nNinePatchChunk", "(J)[B", bitmap::ninepatch_chunk),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/Path",
        &[m!("nOp", "(Ljava/nio/ByteBuffer;II)[B", pathops::op)],
    )?;
    env.register_native_methods(
        "android/graphics/drawable/VectorDrawable",
        &[m!("nRasterize", "(Ljava/nio/ByteBuffer;IJ)V", rasterize)],
    )?;
    env.register_native_methods(
        "android/graphics/BitmapFactory",
        &[m!("nDecode", "([BIIIIZZ[I)J", bitmap::decode_byte_array)],
    )
}

/// Replays `ops` into `canvas` with the object table `handles[..n]`; `Err` carries the message
/// of a malformed buffer, or `None` if reading the handles raised a Java exception.
fn replay_objects(
    env: &mut JNIEnv,
    ops: &[u8],
    handles: &JLongArray,
    n: jint,
    canvas: &skia_safe::Canvas,
) -> Result<(), Option<String>> {
    with_objects(env, handles, n, |images| {
        replay(ops, images, canvas).map_err(|e| Some(e.to_string()))
    })?
}

/// Runs `f` on the images of the object table `handles[..n]`; `Err(None)` if reading the
/// handles raised a Java exception.
fn with_objects<R>(
    env: &mut JNIEnv,
    handles: &JLongArray,
    n: jint,
    f: impl FnOnce(&[Option<Image>]) -> R,
) -> Result<R, Option<String>> {
    OBJECTS.with_borrow_mut(|(raw, images)| {
        raw.resize(usize::try_from(n).map_err(|_| None)?, 0);
        if n > 0 {
            env.get_long_array_region(handles, 0, raw)
                .map_err(|_| None)?;
        }
        // SAFETY: Java holds the display list handle lock across this call, so no handle in
        // the table is freed (recycled) meanwhile.
        unsafe { bitmap::collect_images(raw, images) };
        let r = f(images);
        images.clear();
        Ok(r)
    })
}

fn throw(env: &mut JNIEnv, class: &str, msg: &str) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new(class, msg);
    }
}

/// The first `size` bytes of a direct buffer, or `None` (with an exception pending).
fn ops<'b>(env: &mut JNIEnv, buf: &JByteBuffer, size: jint) -> Option<&'b [u8]> {
    let (Ok(addr), Ok(cap)) = (
        env.get_direct_buffer_address(buf),
        env.get_direct_buffer_capacity(buf),
    ) else {
        throw(env, IAE, "not a direct buffer");
        return None;
    };
    match usize::try_from(size) {
        Ok(n) if n <= cap => Some(if n == 0 {
            &[]
        } else {
            // SAFETY: `addr` points to `cap >= n` bytes owned by the ByteBuffer, which the
            // caller keeps alive and does not write for the duration of this native call.
            unsafe { std::slice::from_raw_parts(addr, n) }
        }),
        _ => {
            throw(env, IAE, "size exceeds buffer capacity");
            None
        }
    }
}

#[allow(clippy::too_many_arguments)]
extern "system" fn record_picture<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    objects: JLongArray<'l>,
    n_objects: jint,
    width: jint,
    height: jint,
) -> jlong {
    let Some(ops) = ops(&mut env, &buf, size) else {
        return 0;
    };
    let mut rec = PictureRecorder::new();
    let canvas = rec.begin_recording(Rect::from_wh(width as f32, height as f32), false);
    if let Err(e) = replay_objects(&mut env, ops, &objects, n_objects, canvas) {
        if let Some(e) = e {
            throw(&mut env, IAE, &e);
        }
        return 0;
    }
    match rec.finish_recording_as_picture(None) {
        Some(p) => Box::into_raw(Box::new(p)) as jlong,
        None => {
            throw(
                &mut env,
                "java/lang/IllegalStateException",
                "picture recording failed",
            );
            0
        }
    }
}

extern "system" fn free_picture<'l>(_: JNIEnv<'l>, _: JClass<'l>, handle: jlong) {
    if handle != 0 {
        // SAFETY: a non-zero handle comes from `record_picture` and is freed once.
        drop(unsafe { Box::from_raw(handle as *mut Picture) });
    }
}

/// Replays `ops` over the pixels of bitmap `target` without clearing them: a bitmap-backed
/// `Canvas`. The images are snapshotted first, so a bitmap may draw into itself.
extern "system" fn replay_into<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    objects: JLongArray<'l>,
    n_objects: jint,
    target: jlong,
) {
    let Some(ops) = ops(&mut env, &buf, size) else {
        return;
    };
    if target == 0 {
        return throw(&mut env, IAE, "recycled bitmap");
    }
    // SAFETY: a non-zero handle is live: Java holds the handle lock across this call.
    let target = unsafe { bitmap::from_handle(target) };
    match with_objects(&mut env, &objects, n_objects, |images| {
        target.draw(|canvas| replay(ops, images, canvas))
    }) {
        Ok(Some(Ok(()))) | Err(None) => {}
        Ok(Some(Err(e))) => throw(&mut env, IAE, &e.to_string()),
        Ok(None) => throw(&mut env, IAE, "bitmap cannot be drawn into"),
        Err(Some(e)) => throw(&mut env, IAE, &e),
    }
}

/// Replays `ops` over the pixels of bitmap `handle`, cleared to transparent first: a
/// `VectorDrawable` rendition. The list draws no bitmaps, so it has no object table.
extern "system" fn rasterize<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    handle: jlong,
) {
    let Some(ops) = ops(&mut env, &buf, size) else {
        return;
    };
    if handle == 0 {
        return throw(&mut env, IAE, "recycled bitmap");
    }
    // SAFETY: a non-zero handle is live: Java holds the bitmap across this call.
    let target = unsafe { bitmap::from_handle(handle) };
    let r = target.draw(|canvas| {
        canvas.clear(Color::TRANSPARENT);
        replay(ops, &[], canvas)
    });
    match r {
        Some(Ok(())) => {}
        Some(Err(e)) => throw(&mut env, IAE, &e.to_string()),
        None => throw(&mut env, IAE, "bitmap cannot be drawn into"),
    }
}

#[allow(clippy::too_many_arguments)]
extern "system" fn render_png<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    objects: JLongArray<'l>,
    n_objects: jint,
    width: jint,
    height: jint,
    path: JString<'l>,
) {
    let Some(ops) = ops(&mut env, &buf, size) else {
        return;
    };
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return;
    };
    let Some(mut surface) = surfaces::raster_n32_premul((width, height)) else {
        return throw(&mut env, IAE, "bad surface size");
    };
    if let Err(e) = replay_objects(&mut env, ops, &objects, n_objects, surface.canvas()) {
        if let Some(e) = e {
            throw(&mut env, IAE, &e);
        }
        return;
    }
    let image = surface.image_snapshot();
    let Some(png) = skia_safe::png_encoder::encode_image(None, &image, &Default::default()) else {
        return throw(
            &mut env,
            "java/lang/RuntimeException",
            "PNG encoding failed",
        );
    };
    if let Err(e) = std::fs::write(&path, png.as_bytes()) {
        throw(
            &mut env,
            "java/lang/RuntimeException",
            &format!("{path}: {e}"),
        );
    }
}

#[allow(clippy::too_many_arguments)]
extern "system" fn raster_replay_nanos<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    objects: JLongArray<'l>,
    n_objects: jint,
    width: jint,
    height: jint,
    iterations: jint,
) -> jlong {
    let Some(ops) = ops(&mut env, &buf, size) else {
        return 0;
    };
    let Some(mut surface) = surfaces::raster_n32_premul((width, height)) else {
        throw(&mut env, IAE, "bad surface size");
        return 0;
    };
    let canvas = surface.canvas();
    let n = iterations.max(1);
    let mut elapsed = 0;
    // The first run is the warm-up; each timed run includes the object table conversion.
    for k in 0..=n {
        canvas.clear(Color::TRANSPARENT);
        let t = Instant::now();
        if let Err(e) = replay_objects(&mut env, ops, &objects, n_objects, canvas) {
            if let Some(e) = e {
                throw(&mut env, IAE, &e);
            }
            return 0;
        }
        if k > 0 {
            elapsed += t.elapsed().as_nanos();
        }
    }
    (elapsed / n as u128) as jlong
}
