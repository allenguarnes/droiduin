//! Natives of `android.graphics` and `droiduin.graphics`: display list replay into a Skia
//! `Picture` (the render thread's input) or a raster PNG, typeface matching, synchronous
//! `Paint` text measurement, and bitmaps ([`bitmap`]).
//!
//! Drawing makes no JNI call per op: `Canvas` records into a direct `ByteBuffer`, and one call
//! per frame ([`record_picture`]) replays it ([`replay`]). The list's object table arrives as a
//! `long[]` of bitmap handles in the same call. A Picture handle is a `Box<skia_safe::Picture>`
//! pointer; whoever takes ownership frees it (`nFreePicture`).

pub(crate) mod bitmap;
mod ninepatch;
mod replay;
mod text;

use std::ffi::c_void;
use std::time::Instant;

use jni::objects::{JByteBuffer, JCharArray, JClass, JFloatArray, JLongArray, JString};
use jni::sys::{jboolean, jfloat, jint, jlong};
use jni::{JNIEnv, NativeMethod};
use skia_safe::{Color, Image, Picture, PictureRecorder, Rect, surfaces};

use replay::replay;
use text::{FontKey, Layout};

const PAINT: &str = "android/graphics/Paint";
const IAE: &str = "java/lang/IllegalArgumentException";

thread_local! {
    static LAYOUT: std::cell::RefCell<Layout> = std::cell::RefCell::default();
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
    env.register_native_methods(
        PAINT,
        &[
            m!("nMeasure", "([CIIIFFFIF)F", measure),
            m!("nWidths", "([CIIIFFFIF[F)V", widths),
            m!("nBreak", "([CIIZFIFFFIF[F)I", break_text),
            m!("nBounds", "([CIIIFFFIF[F)V", bounds),
            m!("nMetrics", "(IFFFI[F)V", metrics),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/Typeface",
        &[m!("nCreate", "(Ljava/lang/String;IZ)I", typeface_create)],
    )?;
    env.register_native_methods(
        "droiduin/graphics/DisplayList",
        &[
            m!(
                "nRecordPicture",
                "(Ljava/nio/ByteBuffer;I[JIII)J",
                record_picture
            ),
            m!("nFreePicture", "(J)V", free_picture),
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
    OBJECTS.with_borrow_mut(|(raw, images)| {
        raw.resize(usize::try_from(n).map_err(|_| None)?, 0);
        if n > 0 {
            env.get_long_array_region(handles, 0, raw)
                .map_err(|_| None)?;
        }
        // SAFETY: Java holds the display list handle lock across this call, so no handle in
        // the table is freed (recycled) meanwhile.
        unsafe { bitmap::collect_images(raw, images) };
        let r = replay(ops, images, canvas).map_err(|e| Some(e.to_string()));
        images.clear();
        r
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

extern "system" fn typeface_create<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    family: JString<'l>,
    weight: jint,
    italic: jboolean,
) -> jint {
    let Ok(family) = env.get_string(&family).map(String::from) else {
        return 0;
    };
    match text::typeface_id(&family, weight, italic != 0) {
        Some(id) => id,
        None => {
            throw(&mut env, "java/lang/RuntimeException", "no system typeface");
            0
        }
    }
}

/// Copies `text[start..start + count]` into the layout and lays it out with the paint's font.
/// Returns the advance, or `None` with an exception pending.
#[allow(clippy::too_many_arguments)]
fn layout(
    env: &mut JNIEnv,
    l: &mut Layout,
    text: &JCharArray,
    start: jint,
    count: jint,
    key: FontKey,
    spacing: f32,
    want_bounds: bool,
) -> Option<f32> {
    l.units.resize(usize::try_from(count).ok()?, 0);
    env.get_char_array_region(text, start, &mut l.units).ok()?;
    let Some(font) = text::font(key) else {
        throw(env, IAE, "unknown typeface");
        return None;
    };
    Some(l.run(&font, spacing * key.size * key.scale_x, want_bounds))
}

#[allow(clippy::too_many_arguments)]
extern "system" fn measure<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
) -> jfloat {
    let key = FontKey {
        typeface,
        size,
        scale_x,
        skew_x,
        flags,
    };
    LAYOUT
        .with_borrow_mut(|l| layout(&mut env, l, &text, start, count, key, spacing, false))
        .unwrap_or(0.0)
}

#[allow(clippy::too_many_arguments)]
extern "system" fn widths<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    out: JFloatArray<'l>,
) {
    let key = FontKey {
        typeface,
        size,
        scale_x,
        skew_x,
        flags,
    };
    LAYOUT.with_borrow_mut(|l| {
        layout(&mut env, l, &text, start, count, key, spacing, false)?;
        env.set_float_array_region(&out, 0, l.unit_widths()).ok()
    });
}

#[allow(clippy::too_many_arguments)]
extern "system" fn break_text<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    forwards: jboolean,
    max_width: jfloat,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    out: JFloatArray<'l>,
) -> jint {
    let key = FontKey {
        typeface,
        size,
        scale_x,
        skew_x,
        flags,
    };
    LAYOUT
        .with_borrow_mut(|l| {
            layout(&mut env, l, &text, start, count, key, spacing, false)?;
            let (n, w) = l.fit(max_width, forwards != 0);
            env.set_float_array_region(&out, 0, &[w]).ok()?;
            Some(n as jint)
        })
        .unwrap_or(0)
}

#[allow(clippy::too_many_arguments)]
extern "system" fn bounds<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    text: JCharArray<'l>,
    start: jint,
    count: jint,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    spacing: jfloat,
    out: JFloatArray<'l>,
) {
    let key = FontKey {
        typeface,
        size,
        scale_x,
        skew_x,
        flags,
    };
    LAYOUT.with_borrow_mut(|l| {
        layout(&mut env, l, &text, start, count, key, spacing, true)?;
        let r = l.ink_bounds();
        let r = if r.is_empty() { Rect::default() } else { r };
        env.set_float_array_region(&out, 0, &[r.left, r.top, r.right, r.bottom])
            .ok()
    });
}

extern "system" fn metrics<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    typeface: jint,
    size: jfloat,
    scale_x: jfloat,
    skew_x: jfloat,
    flags: jint,
    out: JFloatArray<'l>,
) {
    let key = FontKey {
        typeface,
        size,
        scale_x,
        skew_x,
        flags,
    };
    let Some(font) = text::font(key) else {
        return throw(&mut env, IAE, "unknown typeface");
    };
    let (_, m) = font.metrics();
    let _ = env.set_float_array_region(&out, 0, &[m.top, m.ascent, m.descent, m.bottom, m.leading]);
}
