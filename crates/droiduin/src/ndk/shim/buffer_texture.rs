//! The GL side of an `AHardwareBuffer` ([`super::hardware_buffer`]): a host texture that
//! `eglCreateImageKHR(EGL_NATIVE_BUFFER_ANDROID)` hands out as an `EGLImage`.
//!
//! Each display that buffers are imported into gets a helper GLES 3 context (surfaceless, in
//! its own share group). It owns one texture per imported buffer, and images are made from
//! that texture (`EGL_KHR_gl_texture_2D_image`), so any app context on the display can sample
//! it or render into it. The CPU memory `AHardwareBuffer_lock` returns stays the buffer's own;
//! the two copies meet on the helper context: a CPU-read lock of a GPU-writable buffer reads
//! the texture back (`glReadPixels`), and unlocking a CPU-write lock uploads the memory
//! (`glTexSubImage2D`, then `glFinish` so other contexts see it). Before a read back, the
//! calling thread's own context, if any, is finished: a lock without a fence (-1) promises the
//! producer is done, and on the producing thread this makes it so. The helper is made current
//! on the calling thread for each transfer, and the thread's own context restored after.
//!
//! Formats map to their sized GL twins. `RGBX_8888` uploads with opaque alpha;
//! `YCBCR_420_888` is converted to RGBA (BT.601, limited range) on upload and never read
//! back; `BLOB` has no image.
//!
//! Why not linear dmabufs (`EGL_EXT_image_dma_buf_import`, zero-copy CPU access)? NVIDIA's
//! GBM refuses `GBM_BO_USE_LINEAR` and its EGL imports `LINEAR` as external-only (sampling
//! only, no rendering), so one texture path serves NVIDIA and Mesa alike.
//! ponytail: a full copy per lock and unlock (1080p RGBA: ~0.7 ms read, ~2 ms upload on an
//! RTX 5070 Ti). Upgrade path: dmabuf-backed buffers where the driver renders to linear (Mesa).
//!
//! Spec: EGL_KHR_image_base, EGL_KHR_gl_texture_2D_image, EGL_KHR_surfaceless_context,
//! EGL_ANDROID_image_native_buffer.

use std::{
    ffi::c_void,
    sync::{LazyLock, Mutex, PoisonError},
};

use super::{
    egl::host,
    hardware_buffer::{
        R_8, RGB_565, RGB_888, RGBA_8888, RGBA_1010102, RGBA_FP16, RGBX_8888, YCBCR_420_888,
    },
};

type Dpy = usize;

const NONE: i32 = 0x3038;
const RENDERABLE_TYPE: i32 = 0x3040;
const OPENGL_ES3_BIT: i32 = 0x40;
const SURFACE_TYPE: i32 = 0x3033;
const CONTEXT_MAJOR_VERSION: i32 = 0x3098;
const OPENGL_ES_API: u32 = 0x30A0;
const DRAW: i32 = 0x3059;
const READ: i32 = 0x305A;
const GL_TEXTURE_2D_KHR: u32 = 0x30B1;
const IMAGE_PRESERVED_KHR: i32 = 0x30D2;

const TEXTURE_2D: u32 = 0x0DE1;
const FRAMEBUFFER: u32 = 0x8D40;
const COLOR_ATTACHMENT0: u32 = 0x8CE0;
const TEXTURE_MIN_FILTER: u32 = 0x2801;
const TEXTURE_MAG_FILTER: u32 = 0x2800;
const TEXTURE_WRAP_S: u32 = 0x2802;
const TEXTURE_WRAP_T: u32 = 0x2803;
const LINEAR: i32 = 0x2601;
const CLAMP_TO_EDGE: i32 = 0x812F;
const PACK_ALIGNMENT: u32 = 0x0D05;
const UNPACK_ALIGNMENT: u32 = 0x0CF5;

/// The EGL and GLES entry points the helper context uses.
struct Fns {
    get_current_display: unsafe extern "C" fn() -> Dpy,
    get_current_context: unsafe extern "C" fn() -> usize,
    get_current_surface: unsafe extern "C" fn(i32) -> usize,
    query_api: unsafe extern "C" fn() -> u32,
    bind_api: unsafe extern "C" fn(u32) -> u32,
    make_current: unsafe extern "C" fn(Dpy, usize, usize, usize) -> u32,
    choose_config: unsafe extern "C" fn(Dpy, *const i32, *mut usize, i32, *mut i32) -> u32,
    create_context: unsafe extern "C" fn(Dpy, usize, usize, *const i32) -> usize,
    create_image: unsafe extern "C" fn(Dpy, usize, u32, usize, *const i32) -> usize,
    finish: unsafe extern "C" fn(),
    gen_textures: unsafe extern "C" fn(i32, *mut u32),
    delete_textures: unsafe extern "C" fn(i32, *const u32),
    bind_texture: unsafe extern "C" fn(u32, u32),
    tex_parameteri: unsafe extern "C" fn(u32, u32, i32),
    tex_image_2d: unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void),
    tex_sub_image_2d: unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void),
    gen_framebuffers: unsafe extern "C" fn(i32, *mut u32),
    bind_framebuffer: unsafe extern "C" fn(u32, u32),
    framebuffer_texture_2d: unsafe extern "C" fn(u32, u32, u32, u32, i32),
    read_pixels: unsafe extern "C" fn(i32, i32, i32, i32, u32, u32, *mut c_void),
    pixel_storei: unsafe extern "C" fn(u32, i32),
}

static FNS: LazyLock<Option<Fns>> = LazyLock::new(|| {
    Some(Fns {
        get_current_display: host(c"eglGetCurrentDisplay")?,
        get_current_context: host(c"eglGetCurrentContext")?,
        get_current_surface: host(c"eglGetCurrentSurface")?,
        query_api: host(c"eglQueryAPI")?,
        bind_api: host(c"eglBindAPI")?,
        make_current: host(c"eglMakeCurrent")?,
        choose_config: host(c"eglChooseConfig")?,
        create_context: host(c"eglCreateContext")?,
        create_image: host(c"eglCreateImageKHR")?,
        finish: host(c"glFinish")?,
        gen_textures: host(c"glGenTextures")?,
        delete_textures: host(c"glDeleteTextures")?,
        bind_texture: host(c"glBindTexture")?,
        tex_parameteri: host(c"glTexParameteri")?,
        tex_image_2d: host(c"glTexImage2D")?,
        tex_sub_image_2d: host(c"glTexSubImage2D")?,
        gen_framebuffers: host(c"glGenFramebuffers")?,
        bind_framebuffer: host(c"glBindFramebuffer")?,
        framebuffer_texture_2d: host(c"glFramebufferTexture2D")?,
        read_pixels: host(c"glReadPixels")?,
        pixel_storei: host(c"glPixelStorei")?,
    })
});

/// A display's helper context and the framebuffer it reads textures back through.
struct Helper {
    dpy: Dpy,
    ctx: usize,
    fbo: u32,
}

static HELPERS: Mutex<Vec<Helper>> = Mutex::new(Vec::new());

/// A new helper context on `dpy`, left current. The GLES API is bound.
///
/// # Safety
/// `dpy` is an initialized display.
unsafe fn new_helper(gl: &Fns, dpy: Dpy) -> Option<Helper> {
    let attrs = [RENDERABLE_TYPE, OPENGL_ES3_BIT, SURFACE_TYPE, 0, NONE];
    let (mut config, mut n) = (0, 0);
    let ctx_attrs = [CONTEXT_MAJOR_VERSION, 3, NONE];
    // SAFETY: NONE-terminated lists and live out-pointers.
    unsafe {
        if (gl.choose_config)(dpy, attrs.as_ptr(), &mut config, 1, &mut n) == 0 || n < 1 {
            return None;
        }
        let ctx = (gl.create_context)(dpy, config, 0, ctx_attrs.as_ptr());
        if ctx == 0 || (gl.make_current)(dpy, 0, 0, ctx) == 0 {
            eprintln!("W/droiduin: AHardwareBuffer: no GLES 3 helper context");
            return None;
        }
        let mut fbo = 0;
        (gl.gen_framebuffers)(1, &mut fbo);
        (gl.pixel_storei)(PACK_ALIGNMENT, 1);
        (gl.pixel_storei)(UNPACK_ALIGNMENT, 1);
        Some(Helper { dpy, ctx, fbo })
    }
}

/// Runs `f` with `dpy`'s helper context current on this thread, then gives the thread back
/// its own context. With `finish_own`, the thread's own context is finished first.
fn with_helper<R>(dpy: Dpy, finish_own: bool, f: impl FnOnce(&Fns, &Helper) -> R) -> Option<R> {
    let gl = FNS.as_ref()?;
    let mut helpers = HELPERS.lock().unwrap_or_else(PoisonError::into_inner);
    // SAFETY: EGL and GL calls on this thread; the helper is only ever current under the lock.
    unsafe {
        let own = (
            (gl.get_current_display)(),
            (gl.get_current_surface)(DRAW),
            (gl.get_current_surface)(READ),
            (gl.get_current_context)(),
        );
        let api = (gl.query_api)();
        if own.3 != 0 && finish_own {
            (gl.finish)();
        }
        (gl.bind_api)(OPENGL_ES_API);
        let i = match helpers.iter().position(|h| h.dpy == dpy) {
            Some(i) => (gl.make_current)(dpy, 0, 0, helpers[i].ctx)
                .ne(&0)
                .then_some(i),
            None => new_helper(gl, dpy).map(|h| {
                helpers.push(h);
                helpers.len() - 1
            }),
        };
        let r = i.map(|i| f(gl, &helpers[i]));
        // Release the helper (other threads may need it), then restore the thread's own.
        (gl.make_current)(dpy, 0, 0, 0);
        (gl.bind_api)(api);
        if own.3 != 0 {
            (gl.make_current)(own.0, own.1, own.2, own.3);
        }
        r
    }
}

/// (sized internal format, format, type) of a buffer format's texture.
fn gl_format(format: u32) -> Option<(i32, u32, u32)> {
    Some(match format {
        RGBA_8888 | RGBX_8888 | YCBCR_420_888 => (0x8058, 0x1908, 0x1401),
        RGB_888 => (0x8051, 0x1907, 0x1401),
        RGB_565 => (0x8D62, 0x1907, 0x8363),
        RGBA_FP16 => (0x881A, 0x1908, 0x140B),
        RGBA_1010102 => (0x8059, 0x1908, 0x8368),
        R_8 => (0x8229, 0x1903, 0x1401),
        _ => return None,
    })
}

/// A buffer's texture on its display's helper context, deleted on drop.
pub(super) struct Mirror {
    dpy: Dpy,
    tex: u32,
    size: (i32, i32),
    format: u32,
    pixels: (u32, u32),
}

impl Mirror {
    /// A texture of a `w`x`h` `format` buffer on `dpy`, holding `data` (its first layer).
    pub(super) fn new(dpy: Dpy, (w, h): (u32, u32), format: u32, data: &mut [u8]) -> Option<Self> {
        let (internal, fmt, ty) = gl_format(format)?;
        let size = (w as i32, h as i32);
        // SAFETY: GL calls on the current helper context, on its own texture.
        let tex = with_helper(dpy, false, |gl, _| unsafe {
            let mut tex = 0;
            (gl.gen_textures)(1, &mut tex);
            (gl.bind_texture)(TEXTURE_2D, tex);
            for (p, v) in [
                (TEXTURE_MIN_FILTER, LINEAR),
                (TEXTURE_MAG_FILTER, LINEAR),
                (TEXTURE_WRAP_S, CLAMP_TO_EDGE),
                (TEXTURE_WRAP_T, CLAMP_TO_EDGE),
            ] {
                (gl.tex_parameteri)(TEXTURE_2D, p, v);
            }
            let null = std::ptr::null();
            (gl.tex_image_2d)(TEXTURE_2D, 0, internal, size.0, size.1, 0, fmt, ty, null);
            tex
        })?;
        let m = Self {
            dpy,
            tex,
            size,
            format,
            pixels: (fmt, ty),
        };
        m.upload(data);
        Some(m)
    }

    /// A new `EGLImage` of the texture on `dpy` (the texture's own display), 0 if none.
    pub(super) fn image(&self, dpy: Dpy) -> usize {
        if dpy != self.dpy {
            return 0;
        }
        // Preserve the texture's pixels: without EGL_IMAGE_PRESERVED_KHR, NVIDIA is allowed to
        // discard pixels uploaded before eglCreateImageKHR (such as AImageReader frames).
        let attrs = [IMAGE_PRESERVED_KHR, 1, NONE];
        // SAFETY: a texture of the helper context, a NONE-terminated list.
        // NVIDIA makes no image of a texture whose context isn't current.
        with_helper(dpy, false, |gl, h| unsafe {
            (gl.create_image)(
                dpy,
                h.ctx,
                GL_TEXTURE_2D_KHR,
                self.tex as usize,
                attrs.as_ptr(),
            )
        })
        .unwrap_or(0)
    }

    /// Copies the texture into `data` (the buffer's first layer). YUV stays as the CPU wrote it.
    pub(super) fn read_back(&self, data: &mut [u8]) {
        if self.format == YCBCR_420_888 {
            return;
        }
        let ((w, h), (fmt, ty)) = (self.size, self.pixels);
        // SAFETY: GL calls on the current helper context; `data` holds a whole layer.
        with_helper(self.dpy, true, |gl, helper| unsafe {
            (gl.bind_framebuffer)(FRAMEBUFFER, helper.fbo);
            (gl.framebuffer_texture_2d)(FRAMEBUFFER, COLOR_ATTACHMENT0, TEXTURE_2D, self.tex, 0);
            (gl.read_pixels)(0, 0, w, h, fmt, ty, data.as_mut_ptr().cast());
        });
    }

    /// Copies `data` (the buffer's first layer) into the texture and waits until it's there.
    pub(super) fn upload(&self, data: &mut [u8]) {
        let ((w, h), (fmt, ty)) = (self.size, self.pixels);
        let rgba;
        let pixels: &[u8] = match self.format {
            YCBCR_420_888 => {
                rgba = i420_to_rgba(data, w as usize, h as usize);
                &rgba
            }
            RGBX_8888 => {
                data.as_chunks_mut::<4>()
                    .0
                    .iter_mut()
                    .for_each(|p| p[3] = 0xff);
                data
            }
            _ => data,
        };
        // SAFETY: GL calls on the current helper context; `pixels` holds a whole layer.
        with_helper(self.dpy, false, |gl, _| unsafe {
            (gl.bind_texture)(TEXTURE_2D, self.tex);
            (gl.tex_sub_image_2d)(TEXTURE_2D, 0, 0, 0, w, h, fmt, ty, pixels.as_ptr().cast());
            (gl.finish)();
        });
    }
}

impl Drop for Mirror {
    fn drop(&mut self) {
        // SAFETY: the helper's own texture; images made from it keep their storage.
        with_helper(self.dpy, false, |gl, _| unsafe {
            (gl.delete_textures)(1, &self.tex)
        });
    }
}

/// An I420 layer (Y, then U, then V, chroma rounded up) as RGBA, BT.601 limited range.
fn i420_to_rgba(data: &[u8], w: usize, h: usize) -> Vec<u8> {
    let cw = w.div_ceil(2);
    let (u0, v0) = (w * h, w * h + cw * h.div_ceil(2));
    let clamp = |n: i32| ((n + 128) >> 8).clamp(0, 255) as u8;
    let mut out = Vec::with_capacity(w * h * 4);
    for y in 0..h {
        for x in 0..w {
            let c = y / 2 * cw + x / 2;
            let l = (data[y * w + x] as i32 - 16) * 298;
            let (u, v) = (data[u0 + c] as i32 - 128, data[v0 + c] as i32 - 128);
            out.extend([
                clamp(l + 409 * v),
                clamp(l - 100 * u - 208 * v),
                clamp(l + 516 * u),
                0xff,
            ]);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn i420_converts_limited_range_bt601() {
        // 2x2 with neutral chroma: white, black, then a 3x1 (two chroma columns) red.
        let gray = i420_to_rgba(&[235, 16, 16, 235, 128, 128], 2, 2);
        assert_eq!(gray[..8], [255, 255, 255, 255, 0, 0, 0, 255]);
        let red = i420_to_rgba(&[81, 81, 81, 90, 90, 240, 240], 3, 1);
        assert_eq!(red[8..12], [255, 0, 0, 255]);
    }
}
