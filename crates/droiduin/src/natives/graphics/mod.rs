//! Natives of `android.graphics` and `droiduin.graphics`: display list replay into a Skia
//! `Picture` (the render thread's input), a raster PNG or a bitmap (vector drawable
//! renditions), text ([`text`]: typefaces, shaped `Paint` measurement, `android.text` line
//! breaking), bitmaps ([`bitmap`]), `Movie` and `AnimatedImageDrawable` frames ([`movie`]), `Path.op`/`isConvex` and
//! `Paint.getFillPath` ([`pathops`]), `Region` path scan conversion ([`region`]),
//! `PdfDocument` ([`pdf`]), `PdfRenderer` ([`pdf_renderer`]), AGSL runtime effects ([`runtime_effect`])
//! and frame dumps ([`dump`]).
//!
//! Drawing makes no JNI call per op: `Canvas` records into a direct `ByteBuffer`, and one call
//! per frame ([`record_picture`]) replays it ([`replay`]). The call carries a whole
//! `droiduin.graphics.Frame`: the root list, the lists of the render nodes it draws, every
//! list's object table as a `long[]` of bitmap handles, and the nodes' property prologues. A Picture handle is a `Box<skia_safe::Picture>`
//! pointer; whoever takes ownership frees it (`nFreePicture`).

pub(crate) mod bitmap;
mod dump;
mod movie;
mod ninepatch;
mod pathops;
mod pdf;
mod pdf_renderer;
mod region;
mod region_decoder;
mod replay;
mod runtime_effect;
pub(crate) mod text;

use std::ffi::c_void;
use std::time::Instant;

use jni::objects::{JByteBuffer, JClass, JIntArray, JLongArray, JObjectArray, JString};
use jni::sys::{jint, jlong};
use jni::{JNIEnv, NativeMethod};
use skia_safe::{Color, Image, Picture, PictureRecorder, Rect, surfaces};

use replay::{List, Target, layer_stats as layer_counters, replay, replay_frame};

const PAINT: &str = "android/graphics/Paint";
const IAE: &str = "java/lang/IllegalArgumentException";

/// Frame scratch, reused across replays on a thread.
#[derive(Default)]
struct Scratch {
    /// `Frame.lists`.
    meta: Vec<jint>,
    /// `Frame.refs`.
    refs: Vec<jint>,
    /// `Frame.handles`, then their images.
    raw: Vec<jlong>,
    images: Vec<Option<Image>>,
    /// Always empty between replays; keeps its allocation.
    lists: Vec<List<'static>>,
}

thread_local! {
    static SCRATCH: std::cell::RefCell<Scratch> = std::cell::RefCell::default();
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
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;III)J",
                record_picture
            ),
            m!("nFreePicture", "(J)V", free_picture),
            m!(
                "nReplayInto",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;IJ)V",
                replay_into
            ),
        ],
    )?;
    env.register_native_methods(
        "droiduin/graphics/Debug",
        &[
            m!(
                "nRenderPng",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;IIILjava/lang/String;)V",
                render_png
            ),
            m!(
                "nRasterReplayNanos",
                "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;IIII)J",
                raster_replay_nanos
            ),
            m!("nLayerStats", "()[J", layer_stats),
        ],
    )?;
    env.register_native_methods(
        "droiduin/graphics/FrameDump",
        &[m!(
            "nDumpFrame",
            "([Ljava/lang/Object;[II[I[JILjava/nio/ByteBuffer;IIILjava/lang/String;)V",
            dump::dump_frame
        )],
    )?;
    env.register_native_methods(
        "android/graphics/Bitmap",
        &[
            m!("nCreate", "(IIIZ)J", bitmap::create),
            m!("nFree", "(J)V", bitmap::free),
            m!("nRetain", "(J)V", bitmap::retain),
            m!("nReconfigure", "(JIIIZ)Z", bitmap::reconfigure),
            m!("nCopy", "(JIIZ)J", bitmap::copy),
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
        "android/graphics/Movie",
        &[m!("nDecode", "([BII[I)[J", movie::decode)],
    )?;
    env.register_native_methods(
        "android/graphics/drawable/AnimatedImageDrawable",
        &[
            m!("nOpen", "([BII[I)J", movie::open),
            m!("nDurations", "(J)[I", movie::durations),
            m!("nSeek", "(JJI)Z", movie::seek),
            m!("nFree", "(J)V", movie::free),
        ],
    )?;
    env.register_native_methods(
        "android/graphics/pdf/PdfDocument",
        &[m!("nWrite", "([J[I)[B", pdf::write)],
    )?;
    env.register_native_methods(
        "android/graphics/pdf/NativePdf",
        &[
            m!("nOpen", "(ILjava/lang/String;)J", pdf_renderer::open),
            m!("nClose", "(J)V", pdf_renderer::close),
            m!("nInfo", "(J[I)V", pdf_renderer::info),
            m!("nPageSize", "(JI[I)V", pdf_renderer::page_size),
            m!("nRender", "(JIII[FZZ)J", pdf_renderer::render),
            m!("nComposite", "(JJII)V", pdf_renderer::composite),
        ],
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
        &[m!("nDecode", "([BIIIIIZZZJ[I)J", bitmap::decode_byte_array)],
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

/// The JNI arguments describing a `droiduin.graphics.Frame`.
struct FrameArgs<'l> {
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
}

/// Ints per frame list in `Frame.lists`.
const STRIDE: usize = 10;

/// Reuses `v`'s allocation for another element type of the same layout; empty on return.
fn recycle<T, U>(mut v: Vec<T>) -> Vec<U> {
    v.clear();
    v.into_iter().map(|_| unreachable!()).collect()
}

/// Replays the frame `a` into `canvas`; `Err` carries the message of a malformed frame, or
/// `None` if a Java exception is pending.
fn replay_args(
    env: &mut JNIEnv,
    a: &FrameArgs,
    canvas: &skia_safe::Canvas,
    target: Target,
) -> Result<(), Option<String>> {
    with_frame(env, a, |frame| {
        replay_frame(frame, canvas, target).map_err(|e| Some(e.to_string()))
    })?
}

/// Runs `f` on the frame `a` describes (images converted from the handles, op buffers mapped);
/// `Err(None)` if reading it raised a Java exception, `Err(Some(_))` if it is inconsistent.
fn with_frame<R>(
    env: &mut JNIEnv,
    a: &FrameArgs,
    f: impl FnOnce(&[List]) -> R,
) -> Result<R, Option<String>> {
    let bad = || Some("malformed frame tables".to_owned());
    SCRATCH.with_borrow_mut(|s| {
        let n = usize::try_from(a.list_count).map_err(|_| bad())?;
        s.meta.resize(n * STRIDE, 0);
        if n > 0 {
            env.get_int_array_region(&a.lists, 0, &mut s.meta)
                .map_err(|_| None)?;
        }
        let refs =
            usize::try_from(env.get_array_length(&a.refs).map_err(|_| None)?).map_err(|_| bad())?;
        s.refs.resize(refs, 0);
        if refs > 0 {
            env.get_int_array_region(&a.refs, 0, &mut s.refs)
                .map_err(|_| None)?;
        }
        s.raw
            .resize(usize::try_from(a.handle_count).map_err(|_| bad())?, 0);
        if !s.raw.is_empty() {
            env.get_long_array_region(&a.handles, 0, &mut s.raw)
                .map_err(|_| None)?;
        }
        let props: &[u8] = if a.props_size == 0 {
            &[]
        } else {
            ops(env, &a.props, a.props_size).ok_or(None)?
        };
        // SAFETY: Java holds the display list handle lock across this call, so no handle in
        // the table is freed (recycled) meanwhile.
        unsafe { bitmap::collect_images(&s.raw, &mut s.images) };
        let mut lists: Vec<List> = recycle(std::mem::take(&mut s.lists));
        let mut result = Ok(());
        for (k, m) in s.meta.as_chunks::<STRIDE>().0.iter().enumerate() {
            let range = |start: jint, len: jint| {
                let start = usize::try_from(start).ok()?;
                Some(start..start.checked_add(usize::try_from(len).ok()?)?)
            };
            let buf = match env.get_object_array_element(&a.buffers, k as jint) {
                Ok(b) => JByteBuffer::from(b),
                Err(_) => {
                    result = Err(None);
                    break;
                }
            };
            let ops = ops(env, &buf, m[0]);
            let _ = env.delete_local_ref(buf);
            let Some(ops) = ops else {
                result = Err(None);
                break;
            };
            let images = range(m[1], m[2]).and_then(|r| s.images.get(r));
            let nodes = range(m[3], m[4]).and_then(|r| s.refs.get(r));
            let prologue = usize::try_from(m[5])
                .ok()
                .zip(usize::try_from(m[6]).ok())
                .and_then(|(start, end)| props.get(start..end));
            let (Some(images), Some(nodes), Some(prologue)) = (images, nodes, prologue) else {
                result = Err(bad());
                break;
            };
            lists.push(List {
                ops,
                images,
                nodes,
                prologue,
                z: f32::from_bits(m[7] as u32),
                id: m[8],
                version: m[9],
            });
        }
        let r = result.map(|()| f(&lists));
        s.lists = recycle(lists);
        s.images.clear();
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
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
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
    };
    let mut rec = PictureRecorder::new();
    let canvas = rec.begin_recording(Rect::from_wh(width as f32, height as f32), false);
    if let Err(e) = replay_args(&mut env, &frame, canvas, Target::Window) {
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
    };
    if target == 0 {
        return throw(&mut env, IAE, "recycled bitmap");
    }
    // SAFETY: a non-zero handle is live: Java holds the handle lock across this call.
    let target = unsafe { bitmap::from_handle(target) };
    match with_frame(&mut env, &frame, |lists| {
        target.draw(|canvas| replay_frame(lists, canvas, Target::Bitmap))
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
    };
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return;
    };
    let Some(mut surface) = surfaces::raster_n32_premul((width, height)) else {
        return throw(&mut env, IAE, "bad surface size");
    };
    if let Err(e) = replay_args(&mut env, &frame, surface.canvas(), Target::Window) {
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
    };
    let Some(mut surface) = surfaces::raster_n32_premul((width, height)) else {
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
        if let Err(e) = replay_args(&mut env, &frame, canvas, Target::Window) {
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
