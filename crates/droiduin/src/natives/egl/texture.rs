//! `android.graphics.SurfaceTexture` as a GL texture: `updateTexImage` on the app's GL
//! thread uploads the surface's newest frame (camera frames, software posts, EGL swaps read
//! back: BGRA rows in memory) into a `GL_TEXTURE_2D` of ours, which an `EGLImage` makes the
//! storage of the app's `GL_TEXTURE_EXTERNAL_OES` texture, so `samplerExternalOES` shaders
//! (WebRTC, camera apps) read it. One upload per new frame, through a reused RGBA scratch
//! buffer; the app's 2D binding and unpack state are left as they were, and its external
//! texture stays bound, as Android leaves it.
//!
//! A hardware decoder's picture is not uploaded: its buffer is an image of the app's EGL
//! display already ([`lend`], made by the decoding thread once per picture buffer), which
//! converts to RGB when sampled, and the latch makes it the texture's storage. The frame is
//! held until the next latch, so the decoder does not decode into what the texture shows.
//! Where the app's GLES refuses such an image, that frame is uploaded like any other and
//! later decoders are told ([`lend`] refuses), so they decode in software.
//!
//! State per SurfaceTexture is a boxed [`Latch`] the Java object holds; it belongs to the GL
//! context current at the first latch, and is freed (with its GL objects, when that context
//! is current) on detach or release.
//!
//! Spec: EGL_KHR_image_base, EGL_KHR_gl_texture_2D_image, OES_EGL_image_external,
//! EGL_EXT_image_dma_buf_import.

use std::{
    ffi::{CStr, c_void},
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
};

use jni::{
    JNIEnv, NativeMethod,
    objects::JClass,
    sys::{jboolean, jint, jlong},
};

use super::{
    Dpy, Handle, NONE,
    display::{default_display, fns, proc_address},
};
use crate::{
    display::{
        Subsurface,
        dmabuf::{Key, Picture},
        import::{
            egl::{LINUX_DMA_BUF_EXT, Shared, external_attributes},
            frames::{self, Frame},
        },
    },
    ffmpeg::hwdec,
    natives::surface::subsurface,
};

const CLASS: &str = "android/graphics/SurfaceTexture";

const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_TEXTURE_EXTERNAL_OES: u32 = 0x8D65;
const GL_TEXTURE_BINDING_2D: u32 = 0x8069;
const GL_RGBA: u32 = 0x1908;
const GL_UNSIGNED_BYTE: u32 = 0x1401;
const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
const GL_TEXTURE_WRAP_S: u32 = 0x2802;
const GL_TEXTURE_WRAP_T: u32 = 0x2803;
const GL_LINEAR: i32 = 0x2601;
const GL_CLAMP_TO_EDGE: i32 = 0x812F;
const GL_UNPACK_ALIGNMENT: u32 = 0x0CF5;
const GL_UNPACK_ROW_LENGTH: u32 = 0x0CF2;
const GL_PIXEL_UNPACK_BUFFER: u32 = 0x88EC;
const GL_PIXEL_UNPACK_BUFFER_BINDING: u32 = 0x88EF;
const GL_NO_ERROR: u32 = 0;
const EGL_GL_TEXTURE_2D_KHR: u32 = 0x30B1;

/// The GL and EGL entry points the latch uses, from `eglGetProcAddress`.
struct Fns {
    get_error: unsafe extern "C" fn() -> u32,
    get_integerv: unsafe extern "C" fn(u32, *mut i32),
    gen_textures: unsafe extern "C" fn(i32, *mut u32),
    delete_textures: unsafe extern "C" fn(i32, *const u32),
    bind_texture: unsafe extern "C" fn(u32, u32),
    tex_parameteri: unsafe extern "C" fn(u32, u32, i32),
    tex_image_2d: unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void),
    tex_sub_image_2d: unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void),
    pixel_storei: unsafe extern "C" fn(u32, i32),
    bind_buffer: unsafe extern "C" fn(u32, u32),
    image_target: unsafe extern "C" fn(u32, *mut c_void),
    create_image: unsafe extern "C" fn(Dpy, Handle, u32, *mut c_void, *const i32) -> *mut c_void,
    destroy_image: unsafe extern "C" fn(Dpy, *mut c_void) -> u32,
}

static FNS: std::sync::LazyLock<Option<Fns>> = std::sync::LazyLock::new(|| {
    fn get<F: Copy>(name: &CStr) -> Option<F> {
        let ptr = proc_address(name);
        // SAFETY: `F` is the C signature of `name` (see the fields above).
        (!ptr.is_null()).then(|| unsafe { std::mem::transmute_copy::<*mut c_void, F>(&ptr) })
    }
    Some(Fns {
        get_error: get(c"glGetError")?,
        get_integerv: get(c"glGetIntegerv")?,
        gen_textures: get(c"glGenTextures")?,
        delete_textures: get(c"glDeleteTextures")?,
        bind_texture: get(c"glBindTexture")?,
        tex_parameteri: get(c"glTexParameteri")?,
        tex_image_2d: get(c"glTexImage2D")?,
        tex_sub_image_2d: get(c"glTexSubImage2D")?,
        pixel_storei: get(c"glPixelStorei")?,
        bind_buffer: get(c"glBindBuffer")?,
        image_target: get(c"glEGLImageTargetTexture2DOES")?,
        create_image: get(c"eglCreateImageKHR")?,
        destroy_image: get(c"eglDestroyImageKHR")?,
    })
});

/// A decoder's picture buffer as an image of the app's EGL display.
struct Lent {
    /// The decoder it belongs to ([`forget`]).
    stream: u64,
    key: Key,
    /// MediaFormat standard and range the image converts with.
    colours: (i32, i32),
    image: Arc<Shared>,
}

/// The images of live decoders' picture buffers, oldest first.
static LENT: Mutex<Vec<Lent>> = Mutex::new(Vec::new());

/// The images kept per decoder: more than a decoder has picture buffers, so only those of
/// buffers it gave up go.
const LENT_PER_STREAM: usize = 64;

/// The app's EGL display imported no decoder picture, or its GLES refused one as an external
/// texture's storage: none is lent any more.
static REFUSED: AtomicBool = AtomicBool::new(false);

/// What [`lend`] and [`lends`] say once the app's GL has refused.
const REFUSAL: &str = "the app's GL does not take this GPU's decoder pictures";

/// `EGL_NOT_INITIALIZED` and `EGL_BAD_DISPLAY`: the app has no EGL yet.
const NO_DISPLAY: [i32; 2] = [0x3001, 0x3008];

/// Whether a decoder for a SurfaceTexture the app's GLES latches may still lend it its
/// pictures; else why not.
pub(in crate::natives) fn lends() -> Result<(), &'static str> {
    if REFUSED.load(Ordering::Acquire) {
        return Err(REFUSAL);
    }
    Ok(())
}

/// The buffer of `picture` (a frame of decoder `stream`, its dmabufs open for the call) as
/// an image of the app's EGL display that converts to RGB when an external texture samples
/// it, made at the buffer's first picture, and whether it is the decoder's first; or why the
/// app's GL does not take the decoder's pictures. The decoding thread.
pub(in crate::natives) fn lend(
    picture: &Picture,
    stream: u64,
) -> Result<(Key, Arc<Shared>, bool), &'static str> {
    lends()?;
    let key = Key::of(picture).ok_or("its pictures are not two dmabuf planes")?;
    let colours = (picture.standard, picture.range);
    let mut lent = LENT.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(l) = lent
        .iter()
        .find(|l| l.stream == stream && l.key == key && l.colours == colours)
    {
        return Ok((key, l.image.clone(), false));
    }
    let gl = FNS.as_ref().ok_or("the app has no EGL images")?;
    let display = default_display() as Dpy;
    let attrs = external_attributes(picture).ok_or("its pictures are not two dmabuf planes")?;
    // SAFETY: a NONE-terminated attribute list for a dmabuf image, which takes no context
    // and duplicates the descriptors; EGL rejects a display that is not initialized.
    let image = unsafe {
        (gl.create_image)(
            display,
            std::ptr::null_mut(),
            LINUX_DMA_BUF_EXT,
            std::ptr::null_mut(),
            attrs.as_ptr(),
        )
    };
    if image.is_null() {
        // SAFETY: the calling thread's last EGL error.
        let error = fns().map_or(0, |egl| unsafe { (egl.eglGetError)() });
        if NO_DISPLAY.contains(&error) {
            return Err("the app has no EGL display yet");
        }
        // The display's answer, the same for every picture: later decoders are not asked.
        REFUSED.store(true, Ordering::Release);
        return Err("the app's EGL display imports no picture of them");
    }
    // SAFETY: a live image of `display`, freed by `eglDestroyImageKHR`.
    let image = Arc::new(unsafe { Shared::new(display, image, gl.destroy_image) });
    // A buffer the decoder gave up: its image goes with the last frame that shows it.
    let held = lent.iter().filter(|l| l.stream == stream).count();
    let old = (held >= LENT_PER_STREAM)
        .then(|| lent.iter().position(|l| l.stream == stream))
        .flatten()
        .map(|at| lent.remove(at));
    lent.push(Lent {
        stream,
        key,
        colours,
        image: image.clone(),
    });
    drop(lent);
    drop(old);
    Ok((key, image, held == 0))
}

/// Decoder `stream` is gone: its images go, each with the last frame that shows it.
pub(in crate::natives) fn forget(stream: u64) {
    let mut gone = Vec::new();
    {
        let mut lent = LENT.lock().unwrap_or_else(|e| e.into_inner());
        if !lent.iter().any(|l| l.stream == stream) {
            return;
        }
        let mut i = 0;
        while i < lent.len() {
            if lent[i].stream == stream {
                gone.push(lent.remove(i));
            } else {
                i += 1;
            }
        }
    }
    // Destroyed outside the lock.
    drop(gone);
}

/// A SurfaceTexture's GL objects.
struct Latch {
    display: Dpy,
    context: Handle,
    /// Our 2D texture, the image's source; 0 before the first frame.
    texture: u32,
    image: *mut c_void,
    size: (i32, i32),
    /// The app texture the image was bound to.
    bound: u32,
    /// The frame number last uploaded or sampled.
    frame: u64,
    rgba: Vec<u8>,
    /// The decoder's picture the app's texture samples as it is.
    held: Option<Arc<Frame>>,
}

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let n = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            n("nLatch", "(JIJ)J", latch as *mut c_void),
            n("nFreeLatch", "(J)V", free_latch as *mut c_void),
            n("nSetDrawn", "(JZ)V", set_drawn as *mut c_void),
            n("nSetLatched", "(JZ)V", set_latched as *mut c_void),
            n("nReleaseFrame", "(J)V", release_frame as *mut c_void),
        ],
    )
}

/// A view draws the frames of surface `handle` with the window renderer from now on, or
/// does not any more: decoders configured for it meanwhile may give it their pictures as
/// they are.
extern "system" fn set_drawn(_: JNIEnv, _: JClass, handle: jlong, drawn: jboolean) {
    if let Some(sub) = subsurface(handle) {
        sub.set_drawn(drawn != 0);
        if drawn != 0 && frames::renderer().is_some() {
            hwdec::warm_ahead();
        }
    }
}

/// An app's GLES latches the frames of surface `handle` from now on (the SurfaceTexture is
/// attached to a GL context), or does not any more: decoders configured for it meanwhile
/// may give it their pictures as they are.
extern "system" fn set_latched(_: JNIEnv, _: JClass, handle: jlong, latched: jboolean) {
    if let Some(sub) = subsurface(handle) {
        sub.set_latched(latched != 0);
    }
}

/// Drops the latest frame of surface `handle` (`releaseTexImage`).
extern "system" fn release_frame(_: JNIEnv, _: JClass, handle: jlong) {
    if let Some(sub) = subsurface(handle) {
        sub.release_frame();
    }
}

/// Makes the newest frame of surface `handle` what texture `tex_name` of the current context
/// samples: a decoder's picture on the GPU as it is, any other uploaded. `state` is the
/// previous call's result (0 at first). Returns the state to keep, 0 when there is no
/// current context or GL can't do it.
extern "system" fn latch(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    tex_name: jint,
    state: jlong,
) -> jlong {
    let (Some(gl), Some(egl)) = (FNS.as_ref(), fns()) else {
        return state;
    };
    // SAFETY: plain EGL queries of the calling thread's state.
    let (display, context) =
        unsafe { ((egl.eglGetCurrentDisplay)(), (egl.eglGetCurrentContext)()) };
    if context.is_null() {
        return state;
    }
    let mut latch = if state == 0 {
        Box::new(Latch {
            display,
            context,
            texture: 0,
            image: std::ptr::null_mut(),
            size: (0, 0),
            bound: 0,
            frame: 0,
            rgba: Vec::new(),
            held: None,
        })
    } else {
        // SAFETY: a state this function returned, owned by the Java object, which calls in
        // from one GL thread at a time.
        unsafe { Box::from_raw(state as *mut Latch) }
    };
    if let Some(sub) = subsurface(handle)
        // SAFETY: GL calls on the current context, which owns the texture.
        && !unsafe { sample(gl, &mut latch, &sub, tex_name as u32) }
    {
        sub.read_frame(|data, (w, h), n| {
            if n != latch.frame && w > 0 && h > 0 {
                latch.frame = n;
                // SAFETY: GL calls on the current context, which owns `latch`'s objects.
                unsafe { upload(gl, &mut latch, data, (w, h), tex_name as u32) };
                latch.held = None;
            }
        });
    }
    Box::into_raw(latch) as jlong
}

/// Makes the newest frame of `sub` the storage of `tex_name` if it is a decoder's picture
/// lent to the latch's display ([`lend`]), and leaves the texture bound; false for any other
/// frame, and for one the GLES refuses (said once: decoders stop lending).
///
/// # Safety
/// The latch's context is current.
unsafe fn sample(gl: &Fns, latch: &mut Latch, sub: &Subsurface, tex_name: u32) -> bool {
    let Some((frame, n)) = sub.gpu_frame() else {
        return false;
    };
    let Some(image) = frame.external().filter(|i| i.display() == latch.display) else {
        return false;
    };
    if REFUSED.load(Ordering::Acquire) {
        return false;
    }
    if n == latch.frame && latch.held.is_some() {
        return true;
    }
    // SAFETY: per the contract; the image lives as long as the frame.
    unsafe {
        while (gl.get_error)() != GL_NO_ERROR {}
        (gl.bind_texture)(GL_TEXTURE_EXTERNAL_OES, tex_name);
        (gl.image_target)(GL_TEXTURE_EXTERNAL_OES, image.image());
        let error = (gl.get_error)();
        if error != GL_NO_ERROR {
            if !REFUSED.swap(true, Ordering::AcqRel) {
                eprintln!(
                    "W/droiduin: SurfaceTexture: the app's GLES takes no decoder picture as \
                     an external texture ({error:#x}); they are uploaded, and decoders for \
                     it decode in software"
                );
            }
            return false;
        }
    }
    latch.frame = n;
    // The uploaded image is bound again when a frame is uploaded next.
    latch.bound = 0;
    latch.held = Some(frame);
    true
}

/// # Safety
/// The latch's context is current; `data` holds `w * h` BGRA pixels.
unsafe fn upload(gl: &Fns, latch: &mut Latch, data: &[u8], (w, h): (i32, i32), tex_name: u32) {
    // SAFETY: per the contract; every pointer passed is live for the call.
    unsafe {
        while (gl.get_error)() != GL_NO_ERROR {}
        let mut old_2d = 0;
        (gl.get_integerv)(GL_TEXTURE_BINDING_2D, &mut old_2d);
        if latch.texture == 0 || latch.size != (w, h) {
            drop_objects(gl, latch);
            (gl.gen_textures)(1, &mut latch.texture);
            (gl.bind_texture)(GL_TEXTURE_2D, latch.texture);
            for (p, v) in [
                (GL_TEXTURE_MIN_FILTER, GL_LINEAR),
                (GL_TEXTURE_MAG_FILTER, GL_LINEAR),
                (GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE),
                (GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE),
            ] {
                (gl.tex_parameteri)(GL_TEXTURE_2D, p, v);
            }
            (gl.tex_image_2d)(
                GL_TEXTURE_2D,
                0,
                GL_RGBA as i32,
                w,
                h,
                0,
                GL_RGBA,
                GL_UNSIGNED_BYTE,
                std::ptr::null(),
            );
            let attrs = [NONE];
            latch.image = (gl.create_image)(
                latch.display,
                latch.context,
                EGL_GL_TEXTURE_2D_KHR,
                latch.texture as usize as *mut c_void,
                attrs.as_ptr(),
            );
            latch.size = (w, h);
            latch.bound = 0;
            if latch.image.is_null() {
                eprintln!("W/droiduin: SurfaceTexture: eglCreateImageKHR failed");
            }
        }
        if latch.image.is_null() {
            (gl.bind_texture)(GL_TEXTURE_2D, old_2d as u32);
            return;
        }
        // BGRA rows to RGBA (GLES takes no BGRA source into an RGBA texture).
        let len = w as usize * h as usize * 4;
        latch.rgba.resize(len, 0);
        for (o, i) in latch
            .rgba
            .as_chunks_mut::<4>()
            .0
            .iter_mut()
            .zip(data[..len].as_chunks::<4>().0)
        {
            o[0] = i[2];
            o[1] = i[1];
            o[2] = i[0];
            o[3] = i[3];
        }
        let (mut align, mut row, mut unpack) = (4, 0, 0);
        (gl.get_integerv)(GL_UNPACK_ALIGNMENT, &mut align);
        (gl.pixel_storei)(GL_UNPACK_ALIGNMENT, 4);
        // GLES 3 only; GLES 2 rejects the query and the error is cleared.
        (gl.get_integerv)(GL_PIXEL_UNPACK_BUFFER_BINDING, &mut unpack);
        let es3 = (gl.get_error)() == GL_NO_ERROR;
        if es3 {
            (gl.get_integerv)(GL_UNPACK_ROW_LENGTH, &mut row);
            (gl.pixel_storei)(GL_UNPACK_ROW_LENGTH, 0);
            (gl.bind_buffer)(GL_PIXEL_UNPACK_BUFFER, 0);
        }
        (gl.bind_texture)(GL_TEXTURE_2D, latch.texture);
        (gl.tex_sub_image_2d)(
            GL_TEXTURE_2D,
            0,
            0,
            0,
            w,
            h,
            GL_RGBA,
            GL_UNSIGNED_BYTE,
            latch.rgba.as_ptr().cast(),
        );
        (gl.bind_texture)(GL_TEXTURE_2D, old_2d as u32);
        (gl.pixel_storei)(GL_UNPACK_ALIGNMENT, align);
        if es3 {
            (gl.pixel_storei)(GL_UNPACK_ROW_LENGTH, row);
            (gl.bind_buffer)(GL_PIXEL_UNPACK_BUFFER, unpack as u32);
        }
        (gl.bind_texture)(GL_TEXTURE_EXTERNAL_OES, tex_name);
        if latch.bound != tex_name {
            (gl.image_target)(GL_TEXTURE_EXTERNAL_OES, latch.image);
            latch.bound = tex_name;
        }
    }
}

/// # Safety
/// The latch's context is current.
unsafe fn drop_objects(gl: &Fns, latch: &mut Latch) {
    // SAFETY: per the contract; the objects are the latch's own.
    unsafe {
        if !latch.image.is_null() {
            (gl.destroy_image)(latch.display, latch.image);
            latch.image = std::ptr::null_mut();
        }
        if latch.texture != 0 {
            (gl.delete_textures)(1, &latch.texture);
            latch.texture = 0;
        }
    }
}

/// Frees a latch state; its GL objects too when their context is current (else they go with
/// the context).
extern "system" fn free_latch(_: JNIEnv, _: JClass, state: jlong) {
    if state == 0 {
        return;
    }
    // SAFETY: a state `latch` returned, handed back once.
    let mut latch = unsafe { Box::from_raw(state as *mut Latch) };
    if let (Some(gl), Some(egl)) = (FNS.as_ref(), fns()) {
        // SAFETY: an EGL query, then GL calls only on the latch's own current context.
        unsafe {
            if (egl.eglGetCurrentContext)() == latch.context {
                drop_objects(gl, &mut latch);
            }
        }
    }
}
