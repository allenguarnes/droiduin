//! `android.graphics.SurfaceTexture` as a GL texture: `updateTexImage` on the app's GL
//! thread uploads the surface's newest frame (camera frames, software posts, EGL swaps read
//! back: BGRA rows in memory) into a `GL_TEXTURE_2D` of ours, which an `EGLImage` makes the
//! storage of the app's `GL_TEXTURE_EXTERNAL_OES` texture, so `samplerExternalOES` shaders
//! (WebRTC, camera apps) read it. One upload per new frame, through a reused RGBA scratch
//! buffer; the app's 2D binding and unpack state are left as they were, and its external
//! texture stays bound, as Android leaves it.
//!
//! State per SurfaceTexture is a boxed [`Latch`] the Java object holds; it belongs to the GL
//! context current at the first latch, and is freed (with its GL objects, when that context
//! is current) on detach or release.
//!
//! Spec: EGL_KHR_image_base, EGL_KHR_gl_texture_2D_image, OES_EGL_image_external.

use std::ffi::{CStr, c_void};

use jni::{
    JNIEnv, NativeMethod,
    objects::JClass,
    sys::{jboolean, jint, jlong},
};

use super::{Dpy, Handle, NONE, display::fns, display::proc_address};
use crate::{display::import::frames, ffmpeg::hwdec, natives::surface::subsurface};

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
    /// The frame number last uploaded.
    frame: u64,
    rgba: Vec<u8>,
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
        if drawn != 0
            && let Some(renderer) = frames::renderer()
        {
            hwdec::warm_for(renderer);
        }
    }
}

/// Drops the latest frame of surface `handle` (`releaseTexImage`).
extern "system" fn release_frame(_: JNIEnv, _: JClass, handle: jlong) {
    if let Some(sub) = subsurface(handle) {
        sub.release_frame();
    }
}

/// Uploads the newest frame of surface `handle` into texture `tex_name` of the current
/// context; `state` is the previous call's result (0 at first). Returns the state to keep, 0
/// when there is no current context or GL can't do it.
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
        })
    } else {
        // SAFETY: a state this function returned, owned by the Java object, which calls in
        // from one GL thread at a time.
        unsafe { Box::from_raw(state as *mut Latch) }
    };
    if let Some(sub) = subsurface(handle) {
        sub.read_frame(|data, (w, h), n| {
            if n != latch.frame && w > 0 && h > 0 {
                latch.frame = n;
                // SAFETY: GL calls on the current context, which owns `latch`'s objects.
                unsafe { upload(gl, &mut latch, data, (w, h), tex_name as u32) };
            }
        });
    }
    Box::into_raw(latch) as jlong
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
