//! `android.media.NativeCodec` natives: MediaCodec decoders, MediaCodecList entries and
//! MediaExtractor over `crate::ffmpeg`.
//!
//! Handles are boxed [`Decoder`]s and [`Demuxer`]s owned by the Java objects, which serialize
//! calls per handle and free each once. Decoded frames go straight into the codec's direct
//! output `ByteBuffer`s; samples straight into the caller's buffer.
//!
//! A codec's buffers are anonymous mappings of their own (`map_buffer`): only the pages a
//! codec touched take memory, and when the codec stops they are dropped at once
//! (`discard_buffer`) while the address range stays mapped until the `ByteBuffer` is
//! unreachable (`unmap_buffer`), so an app that still holds a stopped codec's buffer reads
//! zeros instead of freed memory.
//!
//! A video decoder with a Surface keeps each decoded frame as it came out, in its output
//! buffer's slot (`nHold`), and writes it into the `ByteBuffer` only if the app reads it
//! (`nCopySlot`). Rendering (`nRenderSlot`) gives a GPU frame to the compositor as dmabufs
//! where the surface is a compositor's and takes them (`display/dmabuf.rs`), to the window
//! renderer as it is where the surface is a SurfaceTexture that a TextureView draws and the
//! renderer imports the decoder's pictures (`display/import`), and to an app's GLES as it is
//! where the SurfaceTexture is attached to a GL context whose display imports them
//! (`natives/egl/texture.rs`); any other frame or surface (a SurfaceTexture read as pixels,
//! by an ImageReader; a headless surface; a compositor without the protocols) gets it
//! converted to BGRA here.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JByteBuffer, JClass, JIntArray, JLongArray, JObjectArray, JString},
    sys::{jboolean, jint, jlong, jobject, jobjectArray, jstring},
};

use super::{audio::take_media, egl, surface::subsurface};
use crate::{
    display::{
        Subsurface,
        dmabuf::{Hold, Picture, Plane, Posted},
        import::frames::{self, Frame, Prepared},
    },
    ffmpeg::{
        codec::{self, Decoder, Format, HardwareFrame, Params, Received},
        encoders::Family,
        fdk,
        format::{Demuxer, Seek},
        hwdec,
        to_bgra::{Matrix, RANGE_FULL, i420_to_bgra, surface_default},
    },
};

const CLASS: &str = "android/media/NativeCodec";
const CODEC_EXCEPTION: &str = "android/media/MediaCodec$CodecException";

/// Binds the natives, if `android.media.NativeCodec` is on the classpath.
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
            native("nCodecs", "()[Ljava/lang/String;", codecs as *mut c_void),
            native(
                "nHardwareDecoders",
                "()[Ljava/lang/String;",
                hardware_decoders as *mut c_void,
            ),
            native("nXheAac", "()Z", xhe_aac as *mut c_void),
            native("nVideoComing", "()V", video_coming as *mut c_void),
            native(
                "nCreate",
                "(Ljava/lang/String;ZIIZ[[BJIIII)J",
                create as *mut c_void,
            ),
            native(
                "nQueue",
                "(JLjava/nio/ByteBuffer;IIJI)Z",
                queue as *mut c_void,
            ),
            native("nReceive", "(J[J)I", receive as *mut c_void),
            native("nCopy", "(JLjava/nio/ByteBuffer;)I", copy as *mut c_void),
            native("nHold", "(JI)Z", hold as *mut c_void),
            native(
                "nCopySlot",
                "(JILjava/nio/ByteBuffer;)I",
                copy_slot as *mut c_void,
            ),
            native("nReleaseSlot", "(JI)V", release_slot as *mut c_void),
            native("nRenderSlot", "(JIJII)Z", render_slot as *mut c_void),
            native("nFlush", "(J)V", flush as *mut c_void),
            native("nFree", "(J)V", free as *mut c_void),
            native("nMapBuffer", "(I)J", map_buffer as *mut c_void),
            native(
                "nWrapBuffer",
                "(JI)Ljava/nio/ByteBuffer;",
                wrap_buffer as *mut c_void,
            ),
            native(
                "nDiscardBuffer",
                "(Ljava/nio/ByteBuffer;)V",
                discard_buffer as *mut c_void,
            ),
            native("nUnmapBuffer", "(JI)V", unmap_buffer as *mut c_void),
            native(
                "nToArgb",
                "(Ljava/nio/ByteBuffer;II[I)V",
                to_argb as *mut c_void,
            ),
            native(
                "nRender",
                "(Ljava/nio/ByteBuffer;IIJII)Z",
                render as *mut c_void,
            ),
            native("nExtractorOpen", "(J)J", extractor_open as *mut c_void),
            native("nTrackCount", "(J)I", track_count as *mut c_void),
            native(
                "nTrackFormat",
                "(JI[J)Ljava/lang/String;",
                track_format as *mut c_void,
            ),
            native("nTrackCsd", "(JI)[[B", track_csd as *mut c_void),
            native(
                "nTrackLanguage",
                "(JI)Ljava/lang/String;",
                track_language as *mut c_void,
            ),
            native(
                "nMetadata",
                "(JLjava/lang/String;)Ljava/lang/String;",
                metadata as *mut c_void,
            ),
            native("nSelect", "(JIZ)V", select as *mut c_void),
            native("nSample", "(J[J)Z", sample as *mut c_void),
            native(
                "nReadSample",
                "(JLjava/nio/ByteBuffer;I)I",
                read_sample as *mut c_void,
            ),
            native(
                "nReadSampleArray",
                "(J[BI)I",
                read_sample_array as *mut c_void,
            ),
            native("nAdvance", "(J)Z", advance as *mut c_void),
            native("nSeek", "(JJI)V", seek as *mut c_void),
            native("nExtractorFree", "(J)V", extractor_free as *mut c_void),
        ],
    )
}

/// Throws `class` unless an exception is already pending (shared by the media natives).
pub(super) fn throw(env: &mut JNIEnv, class: &str, msg: &str) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new(class, msg);
    }
}

/// `[short, mime, short, mime, ...]` for every decoder the loaded FFmpeg has (empty without
/// FFmpeg). Java names them `c2.droiduin.<short>.decoder`.
extern "system" fn codecs(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let list: Vec<&str> = codec::available().flat_map(|c| [c.short, c.mime]).collect();
    string_array(&mut env, &list)
}

/// `[short, mime, api, sizes, ...]` for every hardware video decoder proven on this host
/// (`ffmpeg/hwdec`; empty with none, or with hardware decoding turned off): `api` is
/// `"vaapi"` or `"nvdec"`, and `sizes` lists each picture size the probe decoded
/// as `WxH=measured/claimed` frames per second (`claimed` 0: under the lowest standard
/// rate), ascending. Java names them `c2.droiduin.<short>.<api>.decoder`.
extern "system" fn hardware_decoders(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let mut list = Vec::new();
    for p in hwdec::listed() {
        let sizes: Vec<String> = p
            .classes
            .iter()
            .map(|c| {
                let claimed = c.rate().unwrap_or(0);
                format!("{}x{}={}/{claimed}", c.width, c.height, c.fps)
            })
            .collect();
        list.extend([
            p.codec.short.to_owned(),
            p.codec.mime.to_owned(),
            hwdec::accel(p.family).to_owned(),
            sizes.join(" "),
        ]);
    }
    string_array(&mut env, &list)
}

/// Whether the AAC decoder takes xHE-AAC (the system has the FDK decoder).
extern "system" fn xhe_aac(_: JNIEnv, _: JClass) -> jboolean {
    (codec::available().any(|c| c.short == "aac") && fdk::available()).into()
}

/// Video is coming (a video decoder is asked about or made, a MediaPlayer gets a surface):
/// the GPU's decoder opens meanwhile ([`hwdec::warm_ahead`]).
extern "system" fn video_coming(_: JNIEnv, _: JClass) {
    hwdec::warm_ahead();
}

/// A `String[]` of `list` (null on a JNI failure).
pub(super) fn string_array<S: AsRef<str>>(env: &mut JNIEnv, list: &[S]) -> jobjectArray {
    let make = |env: &mut JNIEnv| -> jni::errors::Result<jobjectArray> {
        let array =
            env.new_object_array(list.len() as jint, "java/lang/String", JString::default())?;
        for (i, s) in list.iter().enumerate() {
            let s = env.new_string(s.as_ref())?;
            env.set_object_array_element(&array, i as jint, &s)?;
        }
        Ok(array.into_raw())
    };
    make(env).unwrap_or(std::ptr::null_mut())
}

/// A `byte[][]` of `buffers` (null on a JNI failure).
pub(super) fn byte_arrays(env: &mut JNIEnv, buffers: &[Vec<u8>]) -> jobjectArray {
    let make = |env: &mut JNIEnv| -> jni::errors::Result<jobjectArray> {
        let array = env.new_object_array(buffers.len() as jint, "[B", JByteArray::default())?;
        for (i, b) in buffers.iter().enumerate() {
            let b = env.byte_array_from_slice(b)?;
            env.set_object_array_element(&array, i as jint, &b)?;
        }
        Ok(array.into_raw())
    };
    make(env).unwrap_or(std::ptr::null_mut())
}

/// The non-null elements of a `byte[][]` (empty for null).
pub(super) fn read_byte_arrays(
    env: &mut JNIEnv,
    arrays: &JObjectArray,
) -> Result<Vec<Vec<u8>>, String> {
    let mut out = Vec::new();
    if arrays.is_null() {
        return Ok(out);
    }
    for i in 0..env.get_array_length(arrays).unwrap_or(0) {
        let b = env
            .get_object_array_element(arrays, i)
            .map_err(|e| e.to_string())?;
        if !b.is_null() {
            out.push(
                env.convert_byte_array(JByteArray::from(b))
                    .map_err(|e| e.to_string())?,
            );
        }
    }
    Ok(out)
}

// ---- MediaCodec ----

fn decoder<'a>(handle: jlong) -> &'a mut Decoder {
    // SAFETY: a live handle from `create`; Java serializes calls per codec.
    unsafe { &mut *(handle as *mut Decoder) }
}

/// How a hardware decoder of FFmpeg codec `name` decodes for output `surface` (0: read as
/// buffers): the API and whether its frames go to the compositor as they are, or why in
/// software. Decoding on the GPU pays only where the frames stay there (a Surface the
/// compositor shows them on as dmabufs: pictures of `width` x `height` with MediaFormat
/// `standard` and `range`, 0 for the Surface's default) or where the host reads them back
/// faster than software decodes; any other consumer would need a download per frame that
/// costs more than software decoding. A SurfaceTexture that a view draws takes them where
/// the window renderer is proven to import them.
struct Path {
    family: Family,
    /// Its frames are offered to the Surface as they are.
    direct: bool,
    /// The window renderer that draws them, for a SurfaceTexture.
    renderer: Option<hwdec::Renderer>,
    /// The GPU's device did not open within a moment ([`hwdec::opens`]), or its decoders take
    /// long to set up ([`hwdec::sets_up_slowly`]), and waiting would hold the first pictures
    /// back: software decodes until the GPU's decoder has caught up.
    software_first: bool,
}

fn hardware_path(
    name: &str,
    surface: jlong,
    width: jint,
    height: jint,
    standard: jint,
    range: jint,
) -> Result<Path, &'static str> {
    let path = |family, direct, renderer| Path {
        family,
        direct,
        renderer,
        software_first: direct
            && (!hwdec::opens(family) || hwdec::sets_up_slowly(family, width, height)),
    };
    let Some(sub) = subsurface(surface) else {
        return hwdec::for_buffers(name)
            .map(|p| path(p.family, false, None))
            .ok_or("its output is read as buffers, which software decodes faster here");
    };
    let default = surface_default(width, height);
    let pick = |given: jint, default: i32| if given != 0 { given } else { default };
    if sub.is_texture() {
        if !sub.is_drawn() {
            if !sub.is_latched() {
                return Err("its SurfaceTexture is read as pixels, which software decodes faster");
            }
            egl::lends()?;
            let full = pick(range, default[1]) == RANGE_FULL;
            let proven = hwdec::for_app_gl(name, full).ok_or(
                "an app's GLES is not proven to sample this GPU's decoder frames in the \
                 stream's colours",
            )?;
            return Ok(path(proven.family, true, None));
        }
        let renderer =
            frames::renderer().ok_or("the window renderer imports no decoder pictures")?;
        let proven = hwdec::for_renderer(name, renderer)
            .ok_or("this GPU's decoder frames are not proven to import into the renderer")?;
        return Ok(path(proven.family, true, Some(renderer)));
    }
    let proven = hwdec::for_display(name)
        .ok_or("this GPU's decoder has no frames a compositor can show as they are")?;
    sub.takes_dmabuf(
        hwdec::frames::NV12,
        pick(standard, default[0]),
        pick(range, default[1]),
    )?;
    Ok(path(proven.family, true, None))
}

/// A decoder for `mime` with `csd` buffers. With `hardware` (the app has the hardware decoder
/// of the type) it decodes on the GPU where that pays for its output ([`hardware_path`]:
/// `surface` is a native surface's handle, 0 for none; `width`, `height`, `standard` and
/// `range` are the format's, 0 when unset), else in software, saying why once. Throws
/// IllegalArgumentException.
#[allow(clippy::too_many_arguments)]
extern "system" fn create(
    mut env: JNIEnv,
    _: JClass,
    mime: JString,
    hardware: jboolean,
    rate: jint,
    channels: jint,
    float: jboolean,
    csd: JObjectArray,
    surface: jlong,
    width: jint,
    height: jint,
    standard: jint,
    range: jint,
) -> jlong {
    type Drawn = Option<(hwdec::Renderer, &'static str, &'static str)>;
    let result = (|| -> Result<(Decoder, Drawn), String> {
        let mime: String = env.get_string(&mime).map_err(|e| e.to_string())?.into();
        let codec = codec::CODECS
            .iter()
            .find(|c| c.mime == mime)
            .ok_or_else(|| format!("no decoder for {mime}"))?;
        let buffers = read_byte_arrays(&mut env, &csd)?;
        let params = Params {
            rate,
            channels,
            float: float != 0,
        };
        let name = codec.ffmpeg_name();
        let listed = hardware != 0 && hwdec::listed().any(|p| p.codec.ffmpeg_name() == name);
        let hardware = listed
            .then(|| hardware_path(name, surface, width, height, standard, range))
            .and_then(|path| {
                path.map_err(|why| {
                    eprintln!("I/droiduin: MediaCodec: {name} decodes in software: {why}");
                    hwdec::say_unproven();
                })
                .ok()
            });
        if codec.is_video() && listed {
            hwdec::warm_ahead();
        }
        let renderer = hardware
            .as_ref()
            .and_then(|p| p.renderer.map(|r| (r, name, hwdec::accel(p.family))));
        let software_first = hardware.as_ref().is_some_and(|p| p.software_first);
        let hardware = hardware.map(|p| (p.family, p.direct));
        let mut d = Decoder::new(codec, params, buffers, hardware)?;
        if software_first {
            eprintln!(
                "I/droiduin: MediaCodec: {name} starts in software while the GPU's decoder \
                 opens, which takes over once it has caught up"
            );
            d.software_until();
        }
        Ok((d, renderer))
    })();
    match result {
        Ok((d, renderer)) => {
            let handle = Box::into_raw(Box::new(d)) as jlong;
            if let Some((renderer, name, accel)) = renderer {
                frames::allow(handle as u64, name, accel, renderer);
            }
            handle
        }
        Err(e) => {
            throw(&mut env, "java/lang/IllegalArgumentException", &e);
            0
        }
    }
}

/// Sends `size` bytes at `offset` of a direct buffer. False: the decoder is full (receive
/// first). Throws CodecException on a decoder error.
extern "system" fn queue(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    buffer: JByteBuffer,
    offset: jint,
    size: jint,
    pts: jlong,
    flags: jint,
) -> jboolean {
    let data = if size <= 0 {
        &[][..]
    } else {
        match env.get_direct_buffer_address(&buffer) {
            // SAFETY: the codec's own direct input buffer; Java checked offset + size against
            // its capacity and doesn't touch it during this call.
            Ok(p) => unsafe {
                std::slice::from_raw_parts(p.add(offset.max(0) as usize), size as usize)
            },
            Err(_) => {
                throw(&mut env, CODEC_EXCEPTION, "input buffer is not direct");
                return 0;
            }
        }
    };
    match decoder(handle).queue(data, pts, flags) {
        Ok(accepted) => accepted.into(),
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            0
        }
    }
}

/// `nReceive` results.
const FRAME: jint = 0;
const FORMAT: jint = 1;
const AGAIN: jint = 2;
const END: jint = 3;

/// The next output event. FRAME: out = {pts µs, size}; FORMAT: out = {rate, channels, 0} for
/// audio or {width, height, 1, the stream's color-standard, color-range, color-transfer (0:
/// unspecified), and the Surface defaults for its size} for video (the frame follows as
/// FRAME); as much as `out` holds. Throws CodecException.
extern "system" fn receive(mut env: JNIEnv, _: JClass, handle: jlong, out: JLongArray) -> jint {
    let d = decoder(handle);
    let mut values = [0; 9];
    let code = match d.receive() {
        Ok(Received::Frame { pts_us, size }) => {
            values[..2].copy_from_slice(&[pts_us, size as jlong]);
            FRAME
        }
        Ok(Received::Format(Format::Audio { rate, channels })) => {
            values[..2].copy_from_slice(&[rate.into(), channels.into()]);
            FORMAT
        }
        Ok(Received::Format(Format::Video { width, height })) => {
            values[..3].copy_from_slice(&[width.into(), height.into(), 1]);
            let (coded, default) = (d.color(), surface_default(width, height));
            for (v, c) in values[3..].iter_mut().zip(coded.into_iter().chain(default)) {
                *v = c.into();
            }
            FORMAT
        }
        Ok(Received::Format(Format::None)) | Ok(Received::Again) => AGAIN,
        Ok(Received::End) => END,
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            return END;
        }
    };
    let len = env.get_array_length(&out).map_or(0, |n| n.max(0) as usize);
    let _ = env.set_long_array_region(&out, 0, &values[..len.min(values.len())]);
    code
}

/// Writes the held frame into a direct buffer (from position 0); returns its size. Throws
/// CodecException.
extern "system" fn copy(mut env: JNIEnv, _: JClass, handle: jlong, buffer: JByteBuffer) -> jint {
    let dst = match (
        env.get_direct_buffer_address(&buffer),
        env.get_direct_buffer_capacity(&buffer),
    ) {
        // SAFETY: the codec's own direct output buffer, not in the app's hands during this call.
        (Ok(p), Ok(cap)) => unsafe { std::slice::from_raw_parts_mut(p, cap) },
        _ => {
            throw(&mut env, CODEC_EXCEPTION, "output buffer is not direct");
            return 0;
        }
    };
    match decoder(handle).copy(dst) {
        Ok(n) => n as jint,
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            0
        }
    }
}

/// Keeps the held video frame as output buffer `slot`'s, as it was decoded; false when no
/// frame is held.
extern "system" fn hold(_: JNIEnv, _: JClass, handle: jlong, slot: jint) -> jboolean {
    decoder(handle).hold(slot.max(0) as usize).into()
}

/// Writes the frame of output buffer `slot` into a direct buffer as I420 (from position 0);
/// its size, 0 for an empty slot. Throws CodecException.
extern "system" fn copy_slot(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    slot: jint,
    buffer: JByteBuffer,
) -> jint {
    let dst = match (
        env.get_direct_buffer_address(&buffer),
        env.get_direct_buffer_capacity(&buffer),
    ) {
        // SAFETY: the codec's own direct output buffer, written under the codec's lock.
        (Ok(p), Ok(cap)) => unsafe { std::slice::from_raw_parts_mut(p, cap) },
        _ => {
            throw(&mut env, CODEC_EXCEPTION, "output buffer is not direct");
            return 0;
        }
    };
    match decoder(handle).copy_slot(slot.max(0) as usize, dst) {
        Ok(n) => n as jint,
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            0
        }
    }
}

/// Drops the frame of output buffer `slot`.
extern "system" fn release_slot(_: JNIEnv, _: JClass, handle: jlong, slot: jint) {
    decoder(handle).release_slot(slot.max(0) as usize);
}

/// Releases a [`HardwareFrame`] a compositor buffer held ([`Hold`]).
///
/// # Safety
/// `frame` is from [`HardwareFrame::into_raw`], not used since.
unsafe fn free_frame(frame: *mut c_void) {
    // SAFETY: per the contract.
    drop(unsafe { HardwareFrame::from_raw(frame.cast()) });
}

/// Gives hardware `frame` to the compositor as dmabufs on `sub`, tagged with MediaFormat
/// `standard` and `range`: whether it shows, or the frame back and why it can't be shown so.
fn present(
    d: &mut Decoder,
    sub: &Subsurface,
    frame: HardwareFrame,
    standard: jint,
    range: jint,
) -> Result<bool, (HardwareFrame, &'static str)> {
    let Some(map) = d.map(&frame) else {
        return Err((
            frame,
            "the driver exports no dmabuf a compositor can import",
        ));
    };
    let (w, h) = frame.size();
    let planes = map.planes();
    let planes: [Plane; 2] = std::array::from_fn(|i| Plane {
        fd: planes[i].fd,
        offset: planes[i].offset,
        stride: planes[i].pitch,
    });
    let picture = Picture {
        format: map.format,
        modifier: map.modifier,
        size: (w as i32, h as i32),
        planes: &planes,
        standard,
        range,
    };
    // SAFETY: an owned frame; FFmpeg's frame references are released from any thread.
    let hold = unsafe { Hold::new(frame.into_raw().cast(), free_frame) };
    let posted = sub.post_dmabuf(&picture, hold);
    d.unmap();
    match posted {
        Posted::Shown => Ok(true),
        Posted::Dropped => Ok(false),
        // SAFETY: the hold's pointer is the frame given to it above, unreleased.
        Posted::Unsupported(hold, why) => {
            match unsafe { HardwareFrame::from_raw(hold.into_raw().cast()) } {
                Some(frame) => Err((frame, why)),
                None => Ok(false),
            }
        }
    }
}

/// [`Frame`]'s reader: `frame` is the `AVFrame *` its hold owns.
///
/// # Safety
/// `frame` is a live hardware frame.
unsafe fn read_frame(frame: *mut c_void, standard: i32, range: i32, dst: &mut [u8]) -> bool {
    // SAFETY: per the contract.
    unsafe { hwdec::frames::read_bgra(frame.cast(), standard, range, dst) }
}

/// Gives hardware `frame` of decoder `stream` to `sub`, a SurfaceTexture's surface, as a
/// picture its consumer (the window renderer for a view, else the app's GLES) draws from the
/// decoder's own memory, with the conversion of MediaFormat `standard` and `range`: whether
/// it is the surface's frame now, or the frame back and why the consumer refuses the
/// decoder's pictures (`None`: only this one, for now).
fn import(
    d: &mut Decoder,
    sub: &Subsurface,
    frame: HardwareFrame,
    stream: u64,
    standard: jint,
    range: jint,
) -> Result<bool, (HardwareFrame, Option<&'static str>)> {
    let Some(map) = d.map(&frame) else {
        return Err((frame, Some("the driver exports no dmabuf of them")));
    };
    let (w, h) = frame.size();
    let planes = map.planes();
    if planes.len() != 2 {
        d.unmap();
        return Err((frame, Some("its pictures are not two dmabuf planes")));
    }
    let planes: [Plane; 2] = std::array::from_fn(|i| Plane {
        fd: planes[i].fd,
        offset: planes[i].offset,
        stride: planes[i].pitch,
    });
    let picture = Picture {
        format: map.format,
        modifier: map.modifier,
        size: (w as i32, h as i32),
        planes: &planes,
        standard,
        range,
    };
    let given = if sub.is_drawn() {
        match frames::prepare(&picture, map.chroma, stream) {
            Prepared::Ready(key) => Ok((key, None)),
            Prepared::Later => Err(None),
            Prepared::Refused(why) => Err(Some(why)),
        }
    } else if !sub.is_latched() {
        Err(Some("its SurfaceTexture is read as pixels now"))
    } else if !d
        .accel()
        .is_some_and(|api| hwdec::sampled(api, range == RANGE_FULL))
    {
        Err(Some(
            "an app's GLES is not proven to sample them in the stream's colours",
        ))
    } else {
        egl::lend(&picture, stream)
            .map(|(key, image, first)| {
                if first {
                    eprintln!(
                        "I/droiduin: MediaCodec: {} frames are sampled by the app's GLES from \
                         the decoder's memory",
                        d.accel().unwrap_or("hardware")
                    );
                }
                (key, Some(image))
            })
            .map_err(Some)
    };
    d.unmap();
    match given {
        Ok((key, image)) => {
            // SAFETY: an owned frame; FFmpeg's frame references are released from any
            // thread, and `read_frame` reads such a frame.
            let frame = unsafe {
                let hold = Hold::new(frame.into_raw().cast(), free_frame);
                Frame::new(
                    key,
                    (w as u32, h as u32),
                    (standard, range),
                    hold,
                    read_frame,
                )
            };
            let frame = match image {
                Some(image) => frame.sampled_as(image),
                None => frame,
            };
            Ok(sub.post_frame(std::sync::Arc::new(frame)))
        }
        Err(why) => Err((frame, why)),
    }
}

/// Renders the frame of output buffer `slot` to native surface `surface` (a reference the
/// caller holds) and drops it from the slot: a GPU frame as dmabufs where the surface shows
/// them ([`present`]) or as a picture the window renderer draws ([`import`]), else converted
/// with the matrix of MediaFormat `standard` and `range` as [`render`] does. Whether the
/// frame was stored or shown.
extern "system" fn render_slot(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    slot: jint,
    surface: jlong,
    standard: jint,
    range: jint,
) -> jboolean {
    let d = decoder(handle);
    let slot = slot.max(0) as usize;
    let Some(sub) = subsurface(surface) else {
        d.release_slot(slot);
        return 0;
    };
    if d.direct()
        && sub.is_texture()
        && let Some(frame) = d.take_hardware(slot)
    {
        match import(d, &sub, frame, handle as u64, standard, range) {
            // Said by the renderer at its first import (`frames::prepare`), if it draws it.
            Ok(shown) => return shown.into(),
            Err((frame, why)) => {
                d.put_back(slot, frame);
                if let Some(why) = why {
                    d.presented(Err(why));
                }
            }
        }
    } else if d.direct()
        && let Some(frame) = d.take_hardware(slot)
    {
        match present(d, &sub, frame, standard, range) {
            Ok(shown) => {
                d.presented(Ok(()));
                return shown.into();
            }
            Err((frame, why)) => {
                d.put_back(slot, frame);
                d.presented(Err(why));
            }
        }
    }
    let m = Matrix::for_color(standard, range);
    let shown = match d.slot_i420(slot) {
        Ok((src, w, h)) if w > 0 && h > 0 => show(&sub, m, src, w, h),
        _ => false,
    };
    d.release_slot(slot);
    shown.into()
}

/// Converts I420 `src` (`w` x `h`) into `sub`: stored for a SurfaceTexture's consumer, else
/// posted at the frame's size where the compositor scales, stretched to the buffer size here
/// where it can't. Whether the frame was stored or shown.
fn show(sub: &Subsurface, m: Matrix, src: &[u8], w: usize, h: usize) -> bool {
    if sub.is_texture() {
        let mut stored = false;
        sub.store_frame(w as i32, h as i32, |dst| {
            i420_to_bgra(m, src, (w, h), dst, (w, h));
            stored = true;
            true
        });
        return stored;
    }
    let posted = sub.post_pixels(Some((w as i32, h as i32)), |dst, (dw, dh)| {
        i420_to_bgra(m, src, (w, h), dst, (dw as usize, dh as usize));
    });
    posted.unwrap_or_else(|e| {
        eprintln!("W/droiduin: MediaCodec: surface post: {e}");
        false
    })
}

extern "system" fn flush(_: JNIEnv, _: JClass, handle: jlong) {
    decoder(handle).flush();
}

extern "system" fn free(_: JNIEnv, _: JClass, handle: jlong) {
    frames::forget(handle as u64);
    egl::forget_lent(handle as u64);
    // SAFETY: from `create`, freed exactly once by Java.
    drop(unsafe { Box::from_raw(handle as *mut Decoder) });
}

/// A zeroed private mapping of `size` bytes for a codec buffer (0: out of memory).
extern "system" fn map_buffer(_: JNIEnv, _: JClass, size: jint) -> jlong {
    // SAFETY: a fresh anonymous mapping at an address the kernel picks.
    let p = unsafe {
        libc::mmap(
            std::ptr::null_mut(),
            size.max(1) as usize,
            libc::PROT_READ | libc::PROT_WRITE,
            libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
            -1,
            0,
        )
    };
    if p == libc::MAP_FAILED { 0 } else { p as jlong }
}

/// A direct `ByteBuffer` over a [`map_buffer`] mapping (null on a JNI failure).
extern "system" fn wrap_buffer(mut env: JNIEnv, _: JClass, addr: jlong, size: jint) -> jobject {
    // SAFETY: `addr` is a mapping of `size` bytes that outlives the buffer: Java unmaps it
    // only once the buffer is unreachable.
    unsafe { env.new_direct_byte_buffer(addr as *mut u8, size.max(0) as usize) }
        .map_or(std::ptr::null_mut(), |b| b.into_raw())
}

/// Returns the memory of a [`wrap_buffer`] buffer to the system; it stays mapped and reads
/// as zeros from now on.
extern "system" fn discard_buffer(env: JNIEnv, _: JClass, buffer: JByteBuffer) {
    if let (Ok(p), Ok(cap)) = (
        env.get_direct_buffer_address(&buffer),
        env.get_direct_buffer_capacity(&buffer),
    ) {
        // SAFETY: the buffer's own page-aligned anonymous mapping; dropping its pages leaves
        // it valid for whoever still reads or writes it.
        unsafe { libc::madvise(p.cast(), cap.max(1), libc::MADV_DONTNEED) };
    }
}

extern "system" fn unmap_buffer(_: JNIEnv, _: JClass, addr: jlong, size: jint) {
    // SAFETY: a `map_buffer` mapping of `size` bytes whose buffer is unreachable; unmapped
    // exactly once by Java.
    unsafe { libc::munmap(addr as *mut c_void, size.max(1) as usize) };
}

/// An I420 direct buffer to ARGB pixels (MediaMetadataRetriever's frames as Bitmaps), as
/// BT.601 limited range: what AOSP's `ColorConverter` uses for 8-bit frames of unspecified
/// colour.
extern "system" fn to_argb(
    mut env: JNIEnv,
    _: JClass,
    src: JByteBuffer,
    w: jint,
    h: jint,
    dst: JIntArray,
) {
    let (w, h) = (w.max(0) as usize, h.max(0) as usize);
    let (Ok(p), Ok(cap)) = (
        env.get_direct_buffer_address(&src),
        env.get_direct_buffer_capacity(&src),
    ) else {
        return;
    };
    if cap < codec::i420_size(w, h) {
        return;
    }
    // SAFETY: a codec output buffer of at least one I420 frame.
    let src = unsafe { std::slice::from_raw_parts(p, cap) };
    // SAFETY: no JNI calls while the elements are held.
    let Ok(mut px) =
        (unsafe { env.get_array_elements_critical(&dst, jni::objects::ReleaseMode::CopyBack) })
    else {
        return;
    };
    if px.len() >= w * h {
        // SAFETY: the ints viewed as bytes; BGRA bytes are 0xAARRGGBB little-endian ints.
        let bytes =
            unsafe { std::slice::from_raw_parts_mut(px.as_mut_ptr().cast::<u8>(), w * h * 4) };
        i420_to_bgra(Matrix::BT601_LIMITED, src, (w, h), bytes, (w, h));
    }
}

/// Draws an I420 frame from a direct buffer into the native surface `surface` (a reference
/// the caller holds) at the frame's own size, as Android's codecs set their buffers' size:
/// a SurfaceTexture's consumer and, for any other surface, the compositor scale it to the
/// view. Where the compositor can't (no `wp_viewport`, or headless), the frame is stretched
/// to the surface's buffer size here. One pass, straight into the surface's buffer, with the
/// matrix of MediaFormat `standard` and `range` ([`Matrix::for_color`]). Whether the frame was
/// stored or shown.
extern "system" fn render(
    env: JNIEnv,
    _: JClass,
    src: JByteBuffer,
    w: jint,
    h: jint,
    surface: jlong,
    standard: jint,
    range: jint,
) -> jboolean {
    let (w, h) = (w.max(0) as usize, h.max(0) as usize);
    let (Ok(p), Ok(cap)) = (
        env.get_direct_buffer_address(&src),
        env.get_direct_buffer_capacity(&src),
    ) else {
        return 0;
    };
    let Some(sub) = subsurface(surface) else {
        return 0;
    };
    if w == 0 || h == 0 || cap < codec::i420_size(w, h) {
        return 0;
    }
    // SAFETY: a codec output buffer of at least one I420 frame, not written while rendered.
    let src = unsafe { std::slice::from_raw_parts(p, cap) };
    show(&sub, Matrix::for_color(standard, range), src, w, h).into()
}

// ---- MediaExtractor ----

fn demuxer<'a>(handle: jlong) -> &'a mut Demuxer {
    // SAFETY: a live handle from `extractor_open`; Java serializes calls per extractor.
    unsafe { &mut *(handle as *mut Demuxer) }
}

/// Opens a media handle (`NativeAudio.nMedia`, consumed); throws IOException.
extern "system" fn extractor_open(mut env: JNIEnv, _: JClass, media: jlong) -> jlong {
    match Demuxer::open(take_media(media), true) {
        Ok(d) => Box::into_raw(Box::new(d)) as jlong,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e);
            0
        }
    }
}

extern "system" fn track_count(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    demuxer(handle).tracks.len() as jint
}

/// Track `t`'s MIME type; out = {video, durationUs or -1, rate, channels, width, height,
/// bitrate, fps x 1000, profile, level, color-standard, color-range, color-transfer} (0 for an
/// unknown profile, level or color key).
extern "system" fn track_format(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    t: jint,
    out: JLongArray,
) -> jstring {
    let Some(track) = demuxer(handle).tracks.get(t.max(0) as usize) else {
        return std::ptr::null_mut();
    };
    let values = [
        jlong::from(track.video),
        track.duration_us.unwrap_or(-1),
        track.rate.into(),
        track.channels.into(),
        track.width.into(),
        track.height.into(),
        track.bitrate,
        track.fps_milli,
        track.profile.into(),
        track.level.into(),
        track.color[0].into(),
        track.color[1].into(),
        track.color[2].into(),
    ];
    if track.video {
        // A video track is about to be decoded: the GPU's decoder opens meanwhile.
        hwdec::warm_ahead();
    }
    let _ = env.set_long_array_region(&out, 0, &values);
    env.new_string(&track.mime)
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

extern "system" fn track_csd(mut env: JNIEnv, _: JClass, handle: jlong, t: jint) -> jobjectArray {
    let Some(track) = demuxer(handle).tracks.get(t.max(0) as usize) else {
        return std::ptr::null_mut();
    };
    byte_arrays(&mut env, &track.csd)
}

extern "system" fn track_language(env: JNIEnv, _: JClass, handle: jlong, t: jint) -> jstring {
    demuxer(handle)
        .tracks
        .get(t.max(0) as usize)
        .and_then(|t| t.language.as_deref())
        .and_then(|l| env.new_string(l).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// A container or first-stream metadata value (FFmpeg key: `"title"`, `"artist"`, ...).
extern "system" fn metadata(mut env: JNIEnv, _: JClass, handle: jlong, key: JString) -> jstring {
    let Ok(key) = env.get_string(&key).map(String::from) else {
        return std::ptr::null_mut();
    };
    let Ok(key) = std::ffi::CString::new(key) else {
        return std::ptr::null_mut();
    };
    demuxer(handle)
        .metadata(&key)
        .and_then(|v| env.new_string(v).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

extern "system" fn select(_: JNIEnv, _: JClass, handle: jlong, t: jint, on: jboolean) {
    demuxer(handle).select(t.max(0) as usize, on != 0);
}

/// The current sample: out = {track, timeUs, flags (1 = sync), size}; false at the end.
extern "system" fn sample(env: JNIEnv, _: JClass, handle: jlong, out: JLongArray) -> jboolean {
    let d = demuxer(handle);
    let s = match d.sample() {
        Ok(Some(s)) => s,
        Ok(None) => return 0,
        Err(e) => {
            eprintln!("W/droiduin: MediaExtractor: {e}");
            return 0;
        }
    };
    let size = d.data().len();
    let values = [
        s.track as jlong,
        s.time_us,
        jlong::from(s.key),
        size as jlong,
    ];
    let _ = env.set_long_array_region(&out, 0, &values);
    1
}

/// Copies the current sample into a direct buffer at `offset`; its size, or -1 (no sample or
/// too small: Java checks the size first).
extern "system" fn read_sample(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    buffer: JByteBuffer,
    offset: jint,
) -> jint {
    let d = demuxer(handle);
    if !matches!(d.sample(), Ok(Some(_))) {
        return -1;
    }
    let (Ok(p), Ok(cap)) = (
        env.get_direct_buffer_address(&buffer),
        env.get_direct_buffer_capacity(&buffer),
    ) else {
        return -1;
    };
    let data = d.data();
    let offset = offset.max(0) as usize;
    if offset + data.len() > cap {
        return -1;
    }
    // SAFETY: `offset + len` is within the buffer's capacity.
    unsafe {
        p.add(offset)
            .copy_from_nonoverlapping(data.as_ptr(), data.len())
    };
    data.len() as jint
}

/// As [`read_sample`], into a heap buffer's backing array at `offset`.
extern "system" fn read_sample_array(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    array: JByteArray,
    offset: jint,
) -> jint {
    let d = demuxer(handle);
    if !matches!(d.sample(), Ok(Some(_))) {
        return -1;
    }
    let data = d.data();
    // SAFETY: u8 and i8 have the same layout.
    let bytes = unsafe { &*(std::ptr::from_ref(data) as *const [i8]) };
    match env.set_byte_array_region(&array, offset, bytes) {
        Ok(()) => data.len() as jint,
        Err(_) => {
            let _ = env.exception_clear();
            -1
        }
    }
}

/// Moves past the current sample; reads it first if nothing read it yet (selecting a track
/// leaves the extractor at its first sample).
extern "system" fn advance(_: JNIEnv, _: JClass, handle: jlong) -> jboolean {
    let d = demuxer(handle);
    match d
        .sample()
        .and_then(|s| if s.is_some() { d.advance() } else { Ok(false) })
    {
        Ok(more) => more.into(),
        Err(e) => {
            eprintln!("W/droiduin: MediaExtractor: {e}");
            0
        }
    }
}

/// Seeks by MediaExtractor mode (0 previous sync, 1 next sync, 2 closest sync).
extern "system" fn seek(_: JNIEnv, _: JClass, handle: jlong, us: jlong, mode: jint) {
    let mode = match mode {
        1 => Seek::Next,
        2 => Seek::Closest,
        _ => Seek::Previous,
    };
    demuxer(handle).seek(us, mode);
}

extern "system" fn extractor_free(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: from `extractor_open`, freed exactly once by Java.
    drop(unsafe { Box::from_raw(handle as *mut Demuxer) });
}
