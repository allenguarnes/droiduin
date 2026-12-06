//! A dmabuf picture as EGL images: plane by plane as `GL_TEXTURE_2D` textures for the window
//! renderer's Skia context ([`Importer::plane`]), or whole as one image that converts to RGB
//! when a `GL_TEXTURE_EXTERNAL_OES` texture samples it ([`external_attributes`]), for an
//! app's own GLES.
//!
//! An [`Importer`] is the entry points of one EGL and GLES library; its calls need the
//! context that owns the textures current. The probe's [`Offscreen`] context has no window.
//!
//! Spec: EGL_EXT_image_dma_buf_import, EGL_EXT_image_dma_buf_import_modifiers,
//! EGL_KHR_image_base, OES_EGL_image, OES_EGL_image_external.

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

use super::{
    PlaneFormat, RANGE_FULL, STANDARD_BT601_625_UNADJUSTED, STANDARD_BT709, STANDARD_BT2020,
    STANDARD_BT2020_CONSTANT, STANDARD_FILM,
};
use crate::{
    display::dmabuf::Picture,
    ffmpeg::hwdec::frames::{R8, R16},
};

pub(crate) const LINUX_DMA_BUF_EXT: u32 = 0x3270;
const LINUX_DRM_FOURCC_EXT: i32 = 0x3271;
/// `EGL_DMA_BUF_PLANE<n>_{FD,OFFSET,PITCH}_EXT` and `_MODIFIER_{LO,HI}_EXT`.
const PLANE_FD: [i32; 2] = [0x3272, 0x3275];
const PLANE_OFFSET: [i32; 2] = [0x3273, 0x3276];
const PLANE_PITCH: [i32; 2] = [0x3274, 0x3277];
const PLANE_MODIFIER_LO: [i32; 2] = [0x3443, 0x3445];
const PLANE_MODIFIER_HI: [i32; 2] = [0x3444, 0x3446];
const YUV_COLOR_SPACE_HINT_EXT: i32 = 0x327B;
const SAMPLE_RANGE_HINT_EXT: i32 = 0x327C;
const ITU_REC601_EXT: i32 = 0x327F;
const ITU_REC709_EXT: i32 = 0x3280;
const ITU_REC2020_EXT: i32 = 0x3281;
const YUV_FULL_RANGE_EXT: i32 = 0x3282;
const YUV_NARROW_RANGE_EXT: i32 = 0x3283;
const PLATFORM_DEVICE_EXT: egl::Enum = 0x313F;
const PLATFORM_SURFACELESS_MESA: egl::Enum = 0x31DD;

const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_TEXTURE_EXTERNAL_OES: u32 = 0x8D65;
const GL_RGBA8: u32 = 0x8058;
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

/// The EGL hints for MediaFormat `standard` and `range` (0: unspecified), as the converting
/// path picks the matrix (`ffmpeg::to_bgra::Matrix::for_color`).
fn hints(standard: i32, range: i32) -> (i32, i32) {
    let space = match standard {
        STANDARD_BT709 | STANDARD_BT601_625_UNADJUSTED => ITU_REC709_EXT,
        STANDARD_BT2020 | STANDARD_BT2020_CONSTANT | STANDARD_FILM => ITU_REC2020_EXT,
        _ => ITU_REC601_EXT,
    };
    let range = if range == RANGE_FULL {
        YUV_FULL_RANGE_EXT
    } else {
        YUV_NARROW_RANGE_EXT
    };
    (space, range)
}

/// The `eglCreateImageKHR` attributes (target `EGL_LINUX_DMA_BUF_EXT`, no context) of
/// `picture` whole, as one image an external texture samples as RGB, converted as its
/// standard and range say where the driver takes the hints; `None` unless it has two planes.
pub(crate) fn external_attributes(picture: &Picture) -> Option<[i32; 31]> {
    let [luma, chroma] = picture.planes else {
        return None;
    };
    let (space, range) = hints(picture.standard, picture.range);
    let (lo, hi) = (
        picture.modifier as u32 as i32,
        (picture.modifier >> 32) as u32 as i32,
    );
    #[rustfmt::skip]
    let attrs = [
        egl::WIDTH, picture.size.0,
        egl::HEIGHT, picture.size.1,
        LINUX_DRM_FOURCC_EXT, picture.format as i32,
        PLANE_FD[0], luma.fd,
        PLANE_OFFSET[0], luma.offset as i32,
        PLANE_PITCH[0], luma.stride as i32,
        PLANE_MODIFIER_LO[0], lo,
        PLANE_MODIFIER_HI[0], hi,
        PLANE_FD[1], chroma.fd,
        PLANE_OFFSET[1], chroma.offset as i32,
        PLANE_PITCH[1], chroma.stride as i32,
        PLANE_MODIFIER_LO[1], lo,
        PLANE_MODIFIER_HI[1], hi,
        YUV_COLOR_SPACE_HINT_EXT, space,
        SAMPLE_RANGE_HINT_EXT, range,
        egl::NONE,
    ];
    Some(attrs)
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

/// A picture imported whole: the EGL image and the external texture it is the storage of.
pub(crate) struct External {
    image: Image,
    texture: u32,
    size: (i32, i32),
}

impl External {
    /// The picture as a texture Skia samples as RGB; it must outlive every Skia image made
    /// of it.
    pub(crate) fn texture(&self) -> BackendTexture {
        let info = TextureInfo {
            target: GL_TEXTURE_EXTERNAL_OES,
            id: self.texture,
            format: GL_RGBA8,
            protected: gpu::Protected::No,
        };
        // SAFETY: a live texture of the context Skia draws with (the caller keeps it alive).
        unsafe { backend_textures::make_gl(self.size, Mipmapped::No, info, "") }
    }
}

/// An EGL image of a display other than the renderer's (an app's), destroyed with its last
/// holder, on any thread.
pub(crate) struct Shared {
    display: Display,
    image: Image,
    destroy: unsafe extern "C" fn(Display, Image) -> u32,
}

// SAFETY: EGL images are display objects, used and destroyed from any thread.
unsafe impl Send for Shared {}
// SAFETY: as above; the handles are only read.
unsafe impl Sync for Shared {}

impl Shared {
    /// # Safety
    /// `image` is a live image of `display` that `destroy` (`eglDestroyImageKHR`) frees.
    pub(crate) unsafe fn new(
        display: Display,
        image: Image,
        destroy: unsafe extern "C" fn(Display, Image) -> u32,
    ) -> Shared {
        Shared {
            display,
            image,
            destroy,
        }
    }

    pub(crate) fn display(&self) -> Display {
        self.display
    }

    pub(crate) fn image(&self) -> Image {
        self.image
    }
}

impl Drop for Shared {
    fn drop(&mut self) {
        // SAFETY: per `new`; a display terminated meanwhile only fails the call.
        unsafe { (self.destroy)(self.display, self.image) };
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
    /// `eglGetError`, where the library gives it by name.
    egl_error: Option<unsafe extern "C" fn() -> i32>,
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
            egl_error: get(&proc, c"eglGetError"),
        })
    }

    /// The calling thread's last EGL error, for a refusal's text (0: unknown).
    fn egl_error(&self) -> i32 {
        // SAFETY: `eglGetError` takes no arguments.
        self.egl_error.map_or(0, |f| unsafe { f() })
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
                    "eglCreateImageKHR refused a {format:?} plane (format {drm:#x}, offset \
                     {offset}, pitch {pitch}) with modifier {modifier:#x}: EGL error {:#x}",
                    self.egl_error()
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

    /// `picture` whole as a new `GL_TEXTURE_EXTERNAL_OES` texture of the current context
    /// (see [`external_attributes`]), for Skia to sample; or what the driver refused. The
    /// context's external texture binding is left at 0.
    ///
    /// # Safety
    /// A GLES context of `display` is current.
    pub(crate) unsafe fn external(
        &self,
        display: Display,
        picture: &Picture,
    ) -> Result<External, String> {
        let attrs = external_attributes(picture).ok_or("not a two-plane picture")?;
        // SAFETY: per the contract; the attribute list is NONE-terminated, and the image
        // duplicates the descriptors.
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
                    "eglCreateImageKHR refused the picture whole (format {:#x}, modifier \
                     {:#x}): EGL error {:#x}",
                    picture.format,
                    picture.modifier,
                    self.egl_error()
                ));
            }
            while (self.get_error)() != GL_NO_ERROR {}
            let mut texture = 0;
            (self.gen_textures)(1, &mut texture);
            (self.bind_texture)(GL_TEXTURE_EXTERNAL_OES, texture);
            (self.image_target)(GL_TEXTURE_EXTERNAL_OES, image);
            let error = (self.get_error)();
            (self.bind_texture)(GL_TEXTURE_EXTERNAL_OES, 0);
            let external = External {
                image,
                texture,
                size: picture.size,
            };
            if error != GL_NO_ERROR {
                self.destroy_external(display, external);
                return Err(format!(
                    "glEGLImageTargetTexture2DOES: {error:#x} for an external texture"
                ));
            }
            Ok(external)
        }
    }

    /// Frees `external`. No Skia image of it is left.
    ///
    /// # Safety
    /// The context it was made in is current.
    pub(crate) unsafe fn destroy_external(&self, display: Display, external: External) {
        // SAFETY: per the contract; its own objects.
        unsafe {
            (self.delete_textures)(1, &external.texture);
            (self.destroy_image)(display, external.image);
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_hints_follow_the_converting_path() {
        assert_eq!(hints(0, 0), (ITU_REC601_EXT, YUV_NARROW_RANGE_EXT));
        assert_eq!(hints(1, 2), (ITU_REC709_EXT, YUV_NARROW_RANGE_EXT));
        assert_eq!(hints(3, 1), (ITU_REC709_EXT, YUV_FULL_RANGE_EXT));
        assert_eq!(hints(4, 1), (ITU_REC601_EXT, YUV_FULL_RANGE_EXT));
        assert_eq!(hints(6, 2), (ITU_REC2020_EXT, YUV_NARROW_RANGE_EXT));
        assert_eq!(hints(9, 2), (ITU_REC2020_EXT, YUV_NARROW_RANGE_EXT));
    }
}
