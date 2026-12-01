//! Natives of `android.graphics` and `droiduin.graphics`: display list replay into a Skia
//! `Picture` (the render thread's input), a raster PNG or a bitmap (vector drawable
//! renditions), text ([`text`]: typefaces, shaped `Paint` measurement, `android.text` line
//! breaking), bitmaps ([`bitmap`]), `Movie` and `AnimatedImageDrawable` frames ([`movie`]), `Path.op`/`isConvex` and
//! `Paint.getFillPath` ([`pathops`]), `Region` path scan conversion ([`region`]),
//! `PdfDocument` ([`pdf`]), `PdfRenderer` ([`pdf_renderer`]), AGSL runtime effects ([`runtime_effect`])
//! and frame dumps ([`dump`]). Every surface app content draws into carries Android's
//! [`surface_props`].
//!
//! Drawing makes no JNI call per op: `Canvas` records into a direct `ByteBuffer`, and one call
//! per frame ([`record_picture`]) replays it ([`replay`]). The call carries a
//! `droiduin.graphics.Frame`: the root list and the render nodes that changed since the last
//! one, which [`frame`] keeps with the rest between frames. A Picture handle is a
//! `Box<skia_safe::Picture>` pointer; whoever takes ownership frees it (`nFreePicture`).

pub(crate) mod bitmap;
mod color_space;
mod dump;
mod factory;
mod frame;
pub(crate) mod hardware;
mod movie;
mod ninepatch;
mod pathops;
mod pdf;
mod pdf_renderer;
mod region;
mod region_decoder;
mod replay;
mod runtime_effect;
mod source;
pub(crate) mod text;

use std::cell::RefCell;
use std::ffi::c_void;
use std::time::Instant;

use jni::objects::{JByteBuffer, JClass, JIntArray, JLongArray, JObjectArray, JString};
use jni::sys::{jint, jlong};
use jni::{JNIEnv, NativeMethod};
use skia_safe::{
    Color, Picture, PictureRecorder, PixelGeometry, Rect, SurfaceProps, SurfacePropsFlags, surfaces,
};

use frame::{FrameArgs, with_frame};
use replay::{Target, layer_stats as layer_counters, replay, replay_frame};

/// The surface properties hwui draws with: no flags, unknown pixel geometry (grayscale text
/// anti-aliasing), and the text contrast and gamma Android builds Skia with
/// (`SK_GAMMA_CONTRAST 0.0`, `SK_GAMMA_EXPONENT 1.4` in external/skia's generated
/// android/include/config/SkUserConfig.h). Skia's own defaults (contrast 0.5, sRGB gamma) draw
/// dark text's anti-aliased edges up to 15 levels lighter than Android's.
pub(crate) fn surface_props() -> SurfaceProps {
    SurfaceProps::new_with_text_properties(
        SurfacePropsFlags::empty(),
        PixelGeometry::Unknown,
        0.0,
        1.4,
    )
}

const PAINT: &str = "android/graphics/Paint";
const IAE: &str = "java/lang/IllegalArgumentException";

macro_rules! m {
    ($name:literal, $sig:literal, $f:expr) => {
        NativeMethod {
            name: $name.into(),
            sig: $sig.into(),
            fn_ptr: $f as *mut c_void,
        }
    };
}

/// Binds the graphics natives every app uses. A classpath without the framework has no `Paint`; registration
/// is then skipped.
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(PAINT) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    text::init_fonts_dir(env)?;
    text::register(env)?;
    env.register_native_methods(
        "droiduin/graphics/DisplayList",
        &[
            m!(
                "nRecordPicture",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;I[III)J",
                record_picture
            ),
            m!("nFreePicture", "(J)V", free_picture),
            m!(
                "nReplayInto",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;I[IJ)V",
                replay_into
            ),
        ],
    )?;
    env.register_native_methods(
        "droiduin/graphics/Debug",
        &[
            m!(
                "nRenderPng",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;I[IIILjava/lang/String;)V",
                render_png
            ),
            m!(
                "nRasterReplayNanos",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;I[IIII)J",
                raster_replay_nanos
            ),
            m!("nLayerStats", "()[J", layer_stats),
        ],
    )?;
    env.register_native_methods(
        "droiduin/graphics/FrameDump",
        &[m!(
            "nDumpFrame",
            "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;I[IIILjava/lang/String;)V",
            dump::dump_frame
        )],
    )?;
    env.register_native_methods(
        "android/graphics/Bitmap",
        &[
            m!("nCreate", "(IIIZ)J", bitmap::create),
            m!("nFree", "(J)V", bitmap::free),
            m!("nRetain", "(J)V", bitmap::retain),
            m!("nSetHardware", "(J)V", bitmap::set_hardware),
            m!("nReconfigure", "(JIIIZ)Z", bitmap::reconfigure),
            m!("nCopy", "(JIIZ)J", bitmap::copy),
            m!("nColorSpace", "(J[F)V", bitmap::get_color_space),
            m!("nSetColorSpace", "(J[F)V", bitmap::set_color_space),
            m!("nGetPixel", "(JII)I", bitmap::get_pixel),
            m!("nSetPixel", "(JIII)V", bitmap::set_pixel),
            m!("nGetPixels", "(J[IIIIIII)V", bitmap::get_pixels),
            m!("nSetPixels", "(J[IIIIIII)V", bitmap::set_pixels),
            m!("nErase", "(JI)V", bitmap::erase),
            m!("nNinePatchChunk", "(J)[B", bitmap::ninepatch_chunk),
            m!("nCompress", "(JII)[B", bitmap::compress),
            m!("nCopyPixelsTo", "(J[B)V", bitmap::copy_pixels_to),
            m!("nCopyPixelsFrom", "(J[B)V", bitmap::copy_pixels_from),
            m!(
                "nReadDirect",
                "(JLjava/nio/ByteBuffer;)V",
                bitmap::read_direct
            ),
            m!(
                "nWriteDirect",
                "(JLjava/nio/ByteBuffer;)V",
                bitmap::write_direct
            ),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/Path",
        &[
            m!("nOp", "(Ljava/nio/ByteBuffer;II)[B", pathops::op),
            m!("nIsConvex", "(Ljava/nio/ByteBuffer;I)Z", pathops::is_convex),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/Paint",
        &[m!(
            "nFillPath",
            "(Ljava/nio/ByteBuffer;I)[B",
            pathops::fill_path
        )],
    )?;
    env.register_native_methods(
        "android/graphics/Region",
        &[
            m!(
                "nSetPath",
                "(Ljava/nio/ByteBuffer;I[II)[I",
                region::set_path
            ),
            m!("nBoundaryPath", "([II)[B", region::boundary_path),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/RuntimeShader",
        &[m!(
            "nCompile",
            "(Ljava/lang/String;)[Ljava/lang/Object;",
            runtime_effect::compile_shader
        )],
    )?;
    env.register_native_methods(
        "android/graphics/drawable/VectorDrawable",
        &[m!("nRasterize", "(Ljava/nio/ByteBuffer;IJ)V", rasterize)],
    )?;
    env.register_native_methods(
        "android/graphics/BitmapFactory",
        &[
            m!("nDecode", "([BII[FJ[I[F)J", factory::decode_byte_array),
            m!(
                "nDecodeFd",
                "(Ljava/io/FileDescriptor;Z[FJ[I[F)J",
                factory::decode_fd
            ),
            m!(
                "nDecodeFdRange",
                "(Ljava/io/FileDescriptor;JJ[FJ[I[F)J",
                factory::decode_fd_range
            ),
            m!(
                "nDecodeStream",
                "(Ljava/io/InputStream;[B[FJ[I[F)J",
                factory::decode_stream
            ),
            m!("nDecodeAsset", "(J[FJ[I[F)J", factory::decode_asset),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/BitmapRegionDecoder",
        &[
            m!("nCreate", "([B[I)J", region_decoder::create),
            m!(
                "nDecodeRegion",
                "(JIIIIIIZJ[I)J",
                region_decoder::decode_region
            ),
            m!("nFree", "(J)V", region_decoder::free),
        ],
    )
}

/// Binds graphics class `name` (`Class.getName` form) as it initializes
/// (`droiduin.Native.bind`): the ones most apps never use. False if `name` is none of them.
pub(super) fn bind(env: &mut JNIEnv, name: &str) -> jni::errors::Result<bool> {
    let (class, methods) = match name {
        "android.graphics.Movie" => (
            "android/graphics/Movie",
            vec![m!("nDecode", "([BII[I)[J", movie::decode)],
        ),
        "android.graphics.drawable.AnimatedImageDrawable" => (
            "android/graphics/drawable/AnimatedImageDrawable",
            vec![
                m!("nOpen", "([BII[I)J", movie::open),
                m!("nOpenFd", "(Ljava/io/FileDescriptor;JJ[I)J", movie::open_fd),
                m!("nOpenAsset", "(J[I)J", movie::open_asset),
                m!("nDurations", "(J)[I", movie::durations),
                m!("nSeek", "(JJI)Z", movie::seek),
                m!("nFree", "(J)V", movie::free),
            ],
        ),
        "android.graphics.pdf.PdfDocument" => (
            "android/graphics/pdf/PdfDocument",
            vec![m!("nWrite", "([J[I)[B", pdf::write)],
        ),
        "android.graphics.pdf.NativePdf" => (
            "android/graphics/pdf/NativePdf",
            vec![
                m!("nOpen", "(ILjava/lang/String;)J", pdf_renderer::open),
                m!("nClose", "(J)V", pdf_renderer::close),
                m!("nInfo", "(J[I)V", pdf_renderer::info),
                m!("nPageSize", "(JI[I)V", pdf_renderer::page_size),
                m!("nRender", "(JIII[FZZ)J", pdf_renderer::render),
                m!("nComposite", "(JJII)V", pdf_renderer::composite),
            ],
        ),
        _ => return Ok(false),
    };
    env.register_native_methods(class, &methods)?;
    Ok(true)
}

/// Replays the frame `a` into `canvas`; `Err` carries the message of a malformed frame, or
/// `None` if a Java exception is pending.
fn replay_args(
    env: &mut JNIEnv,
    a: &FrameArgs,
    canvas: &skia_safe::Canvas,
    target: Target,
    gpu: bool,
) -> Result<(), Option<String>> {
    with_frame(env, a, gpu, |frame, light| {
        replay_frame(frame, canvas, target, light).map_err(|e| Some(e.to_string()))
    })?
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
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
    sync: JIntArray<'l>,
    width: jint,
    height: jint,
) -> jlong {
    let frame = FrameArgs {
        buffers,
        lists,
        list_count,
        refs,
        handles,
        handle_count,
        props,
        props_size,
        sync,
    };
    // One recorder per thread, reused frame after frame (a new one allocates its recording
    // canvas each time); a nested recording, if any, gets its own.
    thread_local! {
        static RECORDER: RefCell<PictureRecorder> = RefCell::new(PictureRecorder::new());
    }
    let mut record = |rec: &mut PictureRecorder| {
        let canvas = rec.begin_recording(Rect::from_wh(width as f32, height as f32), false);
        let replayed = replay_args(&mut env, &frame, canvas, Target::Window, true);
        // Ended either way, so the next frame starts a fresh recording.
        let picture = rec.finish_recording_as_picture(None);
        replayed.map(|()| picture)
    };
    let recorded = RECORDER.with(|r| match r.try_borrow_mut() {
        Ok(mut rec) => record(&mut rec),
        Err(_) => record(&mut PictureRecorder::new()),
    });
    let picture = match recorded {
        Ok(p) => p,
        Err(e) => {
            if let Some(e) = e {
                throw(&mut env, IAE, &e);
            }
            return 0;
        }
    };
    match picture {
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

/// `Debug.layerStats`: [`replay::layer_stats`] as a `long[]`.
extern "system" fn layer_stats<'l>(env: JNIEnv<'l>, _: JClass<'l>) -> jni::sys::jlongArray {
    let counts = layer_counters().map(|n| n as jlong);
    match env.new_long_array(counts.len() as jint) {
        Ok(a) => {
            let _ = env.set_long_array_region(&a, 0, &counts);
            a.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

extern "system" fn free_picture<'l>(_: JNIEnv<'l>, _: JClass<'l>, handle: jlong) {
    if handle != 0 {
        // SAFETY: a non-zero handle comes from `record_picture` and is freed once.
        drop(unsafe { Box::from_raw(handle as *mut Picture) });
    }
}

/// Replays a frame over the pixels of bitmap `target` without clearing them: a bitmap-backed
/// `Canvas`. The images are snapshotted first, so a bitmap may draw into itself.
#[allow(clippy::too_many_arguments)]
extern "system" fn replay_into<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
    sync: JIntArray<'l>,
    target: jlong,
) {
    let frame = FrameArgs {
        buffers,
        lists,
        list_count,
        refs,
        handles,
        handle_count,
        props,
        props_size,
        sync,
    };
    if target == 0 {
        return throw(&mut env, IAE, "recycled bitmap");
    }
    // SAFETY: a non-zero handle is live: Java holds the handle lock across this call.
    let target = unsafe { bitmap::from_handle(target) };
    match with_frame(&mut env, &frame, false, |lists, light| {
        target.draw(|canvas| replay_frame(lists, canvas, Target::Bitmap, light))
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
        replay(ops, &[], canvas, Target::Bitmap)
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
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
    sync: JIntArray<'l>,
    width: jint,
    height: jint,
    path: JString<'l>,
) {
    let frame = FrameArgs {
        buffers,
        lists,
        list_count,
        refs,
        handles,
        handle_count,
        props,
        props_size,
        sync,
    };
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return;
    };
    let info = skia_safe::ImageInfo::new_n32_premul((width, height), None);
    let Some(mut surface) = surfaces::raster(&info, None, Some(&surface_props())) else {
        return throw(&mut env, IAE, "bad surface size");
    };
    if let Err(e) = replay_args(&mut env, &frame, surface.canvas(), Target::Window, false) {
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
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
    sync: JIntArray<'l>,
    width: jint,
    height: jint,
    iterations: jint,
) -> jlong {
    let frame = FrameArgs {
        buffers,
        lists,
        list_count,
        refs,
        handles,
        handle_count,
        props,
        props_size,
        sync,
    };
    let info = skia_safe::ImageInfo::new_n32_premul((width, height), None);
    let Some(mut surface) = surfaces::raster(&info, None, Some(&surface_props())) else {
        throw(&mut env, IAE, "bad surface size");
        return 0;
    };
    let canvas = surface.canvas();
    let n = iterations.max(1);
    let mut elapsed = 0;
    // The first run is the warm-up; each timed run includes reading the frame tables.
    for k in 0..=n {
        canvas.clear(Color::TRANSPARENT);
        let t = Instant::now();
        if let Err(e) = replay_args(&mut env, &frame, canvas, Target::Window, false) {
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
