//! A dmabuf picture as EGL images: plane by plane as `GL_TEXTURE_2D` textures for the window
//! renderer's Skia context ([`Importer::plane`]).
//!
//! An [`Importer`] is the entry points of one EGL and GLES library; its calls need the
//! context that owns the textures current. The probe's [`Offscreen`] context has no window.
//!
//! Spec: EGL_EXT_image_dma_buf_import, EGL_EXT_image_dma_buf_import_modifiers,
//! EGL_KHR_image_base, OES_EGL_image.

use std::{
    ffi::{CStr, c_void},
    mem::ManuallyDrop,
    os::fd::RawFd,
    ptr,
};

use khronos_egl as egl;
use skia_safe::gpu::{
    self, BackendTexture, DirectContext, Mipmapped, backend_textures, direct_contexts,
    gl::TextureInfo,
};

use super::PlaneFormat;
use crate::ffmpeg::hwdec::frames::{R8, R16};

const LINUX_DMA_BUF_EXT: u32 = 0x3270;
const LINUX_DRM_FOURCC_EXT: i32 = 0x3271;
/// `EGL_DMA_BUF_PLANE<n>_{FD,OFFSET,PITCH}_EXT` and `_MODIFIER_{LO,HI}_EXT`.
const PLANE_FD: [i32; 2] = [0x3272, 0x3275];
const PLANE_OFFSET: [i32; 2] = [0x3273, 0x3276];
const PLANE_PITCH: [i32; 2] = [0x3274, 0x3277];
const PLANE_MODIFIER_LO: [i32; 2] = [0x3443, 0x3445];
const PLANE_MODIFIER_HI: [i32; 2] = [0x3444, 0x3446];
const PLATFORM_DEVICE_EXT: egl::Enum = 0x313F;
const PLATFORM_SURFACELESS_MESA: egl::Enum = 0x31DD;

const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_TEXTURE_BINDING_2D: u32 = 0x8069;
const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
const GL_TEXTURE_WRAP_S: u32 = 0x2802;
const GL_TEXTURE_WRAP_T: u32 = 0x2803;
const GL_LINEAR: i32 = 0x2601;
const GL_CLAMP_TO_EDGE: i32 = 0x812F;
const GL_NO_ERROR: u32 = 0;
const GL_R8: u32 = 0x8229;
const GL_RG8: u32 = 0x822B;
const GL_R16: u32 = 0x822A;
const GL_RG16: u32 = 0x822C;

/// The DRM format and GL internal format of a luma plane on its own, or the GL one of a
/// chroma plane (whose DRM format is the driver's word).
fn plane_format(format: PlaneFormat) -> (u32, u32) {
    match format {
        PlaneFormat::R8 => (R8, GL_R8),
        PlaneFormat::Rg8 => (0, GL_RG8),
        PlaneFormat::R16 => (R16, GL_R16),
        PlaneFormat::Rg16 => (0, GL_RG16),
    }
}

/// `EGLDisplay`.
pub(crate) type Display = *mut c_void;
/// `EGLImageKHR`.
pub(crate) type Image = *mut c_void;

/// An imported plane: the EGL image and the texture it is the storage of.
pub(crate) struct Plane {
    image: Image,
    texture: u32,
    format: u32,
    size: (u32, u32),
}

impl Plane {
    /// The plane as a texture Skia samples; it must outlive every Skia image made of it.
    pub(crate) fn texture(&self) -> BackendTexture {
        let info = TextureInfo {
            target: GL_TEXTURE_2D,
            id: self.texture,
            format: self.format,
            protected: gpu::Protected::No,
        };
        // SAFETY: a live texture of the context Skia draws with (the caller keeps it alive).
        unsafe {
            backend_textures::make_gl(
                (self.size.0 as i32, self.size.1 as i32),
                Mipmapped::No,
                info,
                "",
            )
        }
    }
}

/// The EGL and GLES entry points an import uses.
pub(crate) struct Importer {
    create_image: unsafe extern "C" fn(Display, *mut c_void, u32, *mut c_void, *const i32) -> Image,
    destroy_image: unsafe extern "C" fn(Display, Image) -> u32,
    image_target: unsafe extern "C" fn(u32, Image),
    gen_textures: unsafe extern "C" fn(i32, *mut u32),
    delete_textures: unsafe extern "C" fn(i32, *const u32),
    bind_texture: unsafe extern "C" fn(u32, u32),
    tex_parameteri: unsafe extern "C" fn(u32, u32, i32),
    get_integerv: unsafe extern "C" fn(u32, *mut i32),
    get_error: unsafe extern "C" fn() -> u32,
}

impl Importer {
    /// From `proc` (`eglGetProcAddress`); `None` when the libraries lack an entry point.
    /// Whether the display takes dmabufs shows when one is imported.
    pub(crate) fn load(proc: impl Fn(&CStr) -> *const c_void) -> Option<Importer> {
        fn get<F: Copy>(proc: &impl Fn(&CStr) -> *const c_void, name: &CStr) -> Option<F> {
            let ptr = proc(name);
            // SAFETY: `F` is the C signature of `name` (the fields above).
            (!ptr.is_null()).then(|| unsafe { std::mem::transmute_copy::<*const c_void, F>(&ptr) })
        }
        Some(Importer {
            create_image: get(&proc, c"eglCreateImageKHR")?,
            destroy_image: get(&proc, c"eglDestroyImageKHR")?,
            image_target: get(&proc, c"glEGLImageTargetTexture2DOES")?,
            gen_textures: get(&proc, c"glGenTextures")?,
            delete_textures: get(&proc, c"glDeleteTextures")?,
            bind_texture: get(&proc, c"glBindTexture")?,
            tex_parameteri: get(&proc, c"glTexParameteri")?,
            get_integerv: get(&proc, c"glGetIntegerv")?,
            get_error: get(&proc, c"glGetError")?,
        })
    }

    /// The plane of `size` px at `offset` of dmabuf `fd` (borrowed), rows `pitch` bytes
    /// apart, laid out as `modifier`, as a `GL_TEXTURE_2D` texture of the current context;
    /// or what the driver refused. A chroma plane is imported as DRM format `chroma`. The
    /// context's 2D texture binding is left as it was.
    ///
    /// # Safety
    /// A GLES context of `display` is current.
    #[allow(clippy::too_many_arguments)]
    pub(crate) unsafe fn plane(
        &self,
        display: Display,
        fd: RawFd,
        offset: u32,
        pitch: u32,
        modifier: u64,
        format: PlaneFormat,
        chroma: u32,
        size: (u32, u32),
    ) -> Result<Plane, String> {
        let (luma, gl_format) = plane_format(format);
        let drm = if luma != 0 { luma } else { chroma };
        #[rustfmt::skip]
        let attrs = [
            egl::WIDTH, size.0 as i32,
            egl::HEIGHT, size.1 as i32,
            LINUX_DRM_FOURCC_EXT, drm as i32,
            PLANE_FD[0], fd,
            PLANE_OFFSET[0], offset as i32,
            PLANE_PITCH[0], pitch as i32,
            PLANE_MODIFIER_LO[0], modifier as u32 as i32,
            PLANE_MODIFIER_HI[0], (modifier >> 32) as u32 as i32,
            egl::NONE,
        ];
        // SAFETY: per the contract; the attribute list is NONE-terminated, and the image
        // duplicates the descriptor.
        unsafe {
            let image = (self.create_image)(
                display,
                ptr::null_mut(),
                LINUX_DMA_BUF_EXT,
                ptr::null_mut(),
                attrs.as_ptr(),
            );
            if image.is_null() {
                return Err(format!(
                    "eglCreateImageKHR refused a {format:?} plane with modifier {modifier:#x}"
                ));
            }
            while (self.get_error)() != GL_NO_ERROR {}
            let mut old = 0;
            (self.get_integerv)(GL_TEXTURE_BINDING_2D, &mut old);
            let mut texture = 0;
            (self.gen_textures)(1, &mut texture);
            (self.bind_texture)(GL_TEXTURE_2D, texture);
            for (p, v) in [
                (GL_TEXTURE_MIN_FILTER, GL_LINEAR),
                (GL_TEXTURE_MAG_FILTER, GL_LINEAR),
                (GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE),
                (GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE),
            ] {
                (self.tex_parameteri)(GL_TEXTURE_2D, p, v);
            }
            (self.image_target)(GL_TEXTURE_2D, image);
            let error = (self.get_error)();
            (self.bind_texture)(GL_TEXTURE_2D, old as u32);
            if error != GL_NO_ERROR {
                (self.delete_textures)(1, &texture);
                (self.destroy_image)(display, image);
                return Err(format!(
                    "glEGLImageTargetTexture2DOES: {error:#x} for a {format:?} plane"
                ));
            }
            Ok(Plane {
                image,
                texture,
                format: gl_format,
                size,
            })
        }
    }

    /// Frees `plane`. No Skia image of it is left.
    ///
    /// # Safety
    /// The context the plane was made in is current.
    pub(crate) unsafe fn destroy(&self, display: Display, plane: Plane) {
        // SAFETY: per the contract; the plane's own objects.
        unsafe {
            (self.delete_textures)(1, &plane.texture);
            (self.destroy_image)(display, plane.image);
        }
    }
}

type Egl = egl::DynamicInstance<egl::EGL1_5>;

/// A GLES 3 context with a Skia context and no window: where the codec probe proves the
/// import. Current on the thread that made it until dropped there.
pub(crate) struct Offscreen {
    egl: Egl,
    display: egl::Display,
    context: egl::Context,
    /// Dropped by hand, while the context is current.
    skia: ManuallyDrop<DirectContext>,
    importer: Importer,
}

impl Offscreen {
    /// On the first display that gives a context: Mesa's surfaceless platform, an EGL device,
    /// the default display. Why not, when there is none.
    pub(crate) fn new() -> Result<Offscreen, String> {
        // SAFETY: loads the system libEGL, which follows the EGL 1.5 ABI.
        let egl = unsafe { Egl::load_required() }.map_err(|e| e.to_string())?;
        let client = egl
            .query_string(None, egl::EXTENSIONS)
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_default();
        let has = |ext: &str| client.split(' ').any(|e| e == ext);
        let mut displays = Vec::new();
        if has("EGL_MESA_platform_surfaceless") {
            // SAFETY: the platform takes no native display.
            displays.extend(unsafe {
                egl.get_platform_display(
                    PLATFORM_SURFACELESS_MESA,
                    ptr::null_mut(),
                    &[egl::ATTRIB_NONE],
                )
            });
        }
        if has("EGL_EXT_platform_device")
            && let Some(query) = egl.get_proc_address("eglQueryDevicesEXT")
        {
            type QueryDevices =
                unsafe extern "system" fn(i32, *mut *mut c_void, *mut i32) -> egl::Boolean;
            // SAFETY: `eglQueryDevicesEXT` has this signature (EGL_EXT_device_enumeration).
            let query: QueryDevices = unsafe { std::mem::transmute(query) };
            let (mut device, mut n) = (ptr::null_mut(), 0);
            // SAFETY: room for one device, which the platform takes as its native display.
            unsafe {
                if query(1, &mut device, &mut n) != 0 && n > 0 {
                    displays.extend(egl.get_platform_display(
                        PLATFORM_DEVICE_EXT,
                        device,
                        &[egl::ATTRIB_NONE],
                    ));
                }
            }
        }
        // SAFETY: EGL_DEFAULT_DISPLAY.
        displays.extend(unsafe { egl.get_display(egl::DEFAULT_DISPLAY) });
        let mut why = "no EGL display".to_owned();
        for display in displays {
            match Self::context(&egl, display) {
                Ok((context, skia, importer)) => {
                    return Ok(Offscreen {
                        egl,
                        display,
                        context,
                        skia: ManuallyDrop::new(skia),
                        importer,
                    });
                }
                Err(e) => why = e,
            }
        }
        Err(why)
    }

    fn context(
        egl: &Egl,
        display: egl::Display,
    ) -> Result<(egl::Context, DirectContext, Importer), String> {
        let s = |e: egl::Error| e.to_string();
        egl.initialize(display).map_err(s)?;
        egl.bind_api(egl::OPENGL_ES_API).map_err(s)?;
        let extensions = egl
            .query_string(Some(display), egl::EXTENSIONS)
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_default();
        if !extensions
            .split(' ')
            .any(|e| e == "EGL_EXT_image_dma_buf_import_modifiers")
        {
            return Err("the EGL display imports no dmabufs with modifiers".into());
        }
        #[rustfmt::skip]
        let attrs = [
            egl::SURFACE_TYPE, egl::PBUFFER_BIT,
            egl::RENDERABLE_TYPE, egl::OPENGL_ES3_BIT,
            egl::RED_SIZE, 8, egl::GREEN_SIZE, 8, egl::BLUE_SIZE, 8, egl::ALPHA_SIZE, 8,
            egl::NONE,
        ];
        let config = egl
            .choose_first_config(display, &attrs)
            .map_err(s)?
            .ok_or("no RGBA8 GLES 3 config")?;
        let context = egl
            .create_context(
                display,
                config,
                None,
                &[egl::CONTEXT_MAJOR_VERSION, 3, egl::NONE],
            )
            .map_err(s)?;
        let made = egl
            .make_current(display, None, None, Some(context))
            .map_err(s)
            .and_then(|()| {
                let proc = |name: &str| {
                    egl.get_proc_address(name)
                        .map_or(ptr::null(), |f| f as *const c_void)
                };
                let skia = gpu::gl::Interface::new_load_with(proc)
                    .and_then(|i| direct_contexts::make_gl(i, None))
                    .ok_or("Skia rejected the GLES context")?;
                let importer = Importer::load(|name| proc(name.to_str().unwrap_or_default()))
                    .ok_or("the GLES library has no EGL image entry points")?;
                Ok((context, skia, importer))
            });
        if made.is_err() {
            egl.make_current(display, None, None, None).ok();
            egl.destroy_context(display, context).ok();
        }
        made
    }

    pub(crate) fn skia(&mut self) -> &mut DirectContext {
        &mut self.skia
    }

    pub(crate) fn importer(&self) -> &Importer {
        &self.importer
    }

    pub(crate) fn display(&self) -> Display {
        self.display.as_ptr()
    }
}

impl Drop for Offscreen {
    fn drop(&mut self) {
        // SAFETY: the Skia context goes while its GL context is current, then that.
        unsafe { ManuallyDrop::drop(&mut self.skia) };
        self.egl.make_current(self.display, None, None, None).ok();
        self.egl.destroy_context(self.display, self.context).ok();
    }
}
