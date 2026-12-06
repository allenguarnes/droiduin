//! GL backend: Skia Ganesh on a GLES 3 context over EGL, one `wl_egl_window` per window.
//!
//! `eglSwapInterval(0)`: both Mesa and NVIDIA's EGL otherwise wait for their own
//! `wl_surface.frame` inside `eglSwapBuffers`, throttling on top of ours. Damage goes through
//! `EGL_KHR_swap_buffers_with_damage` when the driver has it.

use std::{ffi::c_void, io, mem::ManuallyDrop, ptr};

use khronos_egl as egl;
use skia_safe::{
    Canvas, Color, ColorType,
    gpu::{
        self, DirectContext, SurfaceOrigin, backend_render_targets, direct_contexts,
        gl::FramebufferInfo, surfaces,
    },
};
use wayland_client::{Proxy, protocol::wl_surface::WlSurface};
use wayland_egl::WlEglSurface;

use super::{Backend, shaders::ShaderCache};
use crate::display::import::{self, Importer};

type Egl = egl::DynamicInstance<egl::EGL1_5>;
type SwapWithDamage = unsafe extern "system" fn(
    egl::EGLDisplay,
    egl::EGLSurface,
    *const egl::Int,
    egl::Int,
) -> egl::Boolean;

const PLATFORM_WAYLAND_KHR: egl::Enum = 0x31D8;
const GL_RGBA8: u32 = 0x8058;
const GL_RENDERER: u32 = 0x1F01;
const GL_VERSION: u32 = 0x1F02;

fn egl_err(e: egl::Error) -> io::Error {
    io::Error::other(format!("egl: {e}"))
}

pub(super) struct Gl {
    windows: Vec<Option<Window>>,
    /// Dropped by hand in `Drop`, while the EGL context is still current.
    skia: ManuallyDrop<DirectContext>,
    egl: Egl,
    display: egl::Display,
    config: egl::Config,
    context: egl::Context,
    swap_with_damage: Option<SwapWithDamage>,
    rects: Vec<egl::Int>,
    /// Outlives the Skia context (dropped by hand in `Drop`).
    shaders: ShaderCache,
    /// Imports decoder pictures, where EGL and GLES have the entry points for it.
    importer: Option<import::egl::Importer>,
}

struct Window {
    skia: Option<skia_safe::Surface>,
    surface: egl::Surface,
    /// Declared after `surface`, destroyed after it (see `Drop for Gl`).
    native: WlEglSurface,
    size: (i32, i32),
}

impl Gl {
    /// EGL display, GLES 3 context and Skia context for `wl_display` (`wl_display*`). Returns
    /// the backend and a renderer description for the log. The context is current on no
    /// thread: the thread that draws adopts it (`Backend::adopt`).
    pub(super) fn new(wl_display: *mut c_void) -> Result<(Gl, String), String> {
        // SAFETY: loads the system libEGL, which follows the EGL 1.5 ABI.
        let egl = unsafe { Egl::load_required() }.map_err(|e| e.to_string())?;
        // SAFETY: `wl_display` is the live connection's display.
        let display = unsafe {
            egl.get_platform_display(PLATFORM_WAYLAND_KHR, wl_display, &[egl::ATTRIB_NONE])
        }
        .map_err(|e| e.to_string())?;
        let made = Self::with_display(&egl, display);
        match made {
            Ok((config, context, skia, swap_with_damage, name, shaders)) => {
                // Released, so the thread that draws can make it current (`adopt`).
                egl.make_current(display, None, None, None).ok();
                let importer = import::egl::Importer::load(|name| {
                    name.to_str()
                        .ok()
                        .and_then(|name| egl.get_proc_address(name))
                        .map_or(ptr::null(), |f| f as *const c_void)
                });
                Ok((
                    Gl {
                        windows: Vec::new(),
                        skia: ManuallyDrop::new(skia),
                        egl,
                        display,
                        config,
                        context,
                        swap_with_damage,
                        rects: Vec::with_capacity(32),
                        shaders,
                        importer,
                    },
                    name,
                ))
            }
            Err(e) => {
                egl.terminate(display).ok();
                Err(e)
            }
        }
    }

    #[allow(clippy::type_complexity)]
    fn with_display(
        egl: &Egl,
        display: egl::Display,
    ) -> Result<
        (
            egl::Config,
            egl::Context,
            DirectContext,
            Option<SwapWithDamage>,
            String,
            ShaderCache,
        ),
        String,
    > {
        let s = |e: egl::Error| e.to_string();
        egl.initialize(display).map_err(s)?;
        egl.bind_api(egl::OPENGL_ES_API).map_err(s)?;
        #[rustfmt::skip]
        let attrs = [
            egl::SURFACE_TYPE, egl::WINDOW_BIT,
            egl::RENDERABLE_TYPE, egl::OPENGL_ES3_BIT,
            egl::RED_SIZE, 8, egl::GREEN_SIZE, 8, egl::BLUE_SIZE, 8, egl::ALPHA_SIZE, 8,
            egl::STENCIL_SIZE, 8,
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
        // Surfaceless (EGL_KHR_surfaceless_context, on Mesa and NVIDIA) until the first window.
        egl.make_current(display, None, None, Some(context))
            .map_err(s)?;
        let proc = |name: &str| {
            egl.get_proc_address(name)
                .map_or(ptr::null(), |f| f as *const c_void)
        };
        let gl_string = |which: u32| -> String {
            let Some(f) = egl.get_proc_address("glGetString") else {
                return "?".into();
            };
            // SAFETY: glGetString's signature; the context is current and returns a static string.
            let f: extern "system" fn(u32) -> *const std::ffi::c_char =
                unsafe { std::mem::transmute(f) };
            let p = f(which);
            if p.is_null() {
                return "?".into();
            }
            // SAFETY: non-null NUL-terminated string owned by the driver.
            unsafe { std::ffi::CStr::from_ptr(p) }
                .to_string_lossy()
                .into_owned()
        };
        let name = format!("{} ({})", gl_string(GL_RENDERER), gl_string(GL_VERSION));
        let shaders = ShaderCache::open("gl", &name);
        let made = gpu::gl::Interface::new_load_with(proc)
            .and_then(|i| direct_contexts::make_gl(i, &shaders.options()))
            .ok_or_else(|| "Skia rejected the GLES context".to_string());
        let skia = match made {
            Ok(skia) => skia,
            Err(e) => {
                egl.make_current(display, None, None, None).ok();
                egl.destroy_context(display, context).ok();
                return Err(e);
            }
        };
        let extensions = egl
            .query_string(Some(display), egl::EXTENSIONS)
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_default();
        let swap_with_damage = ["KHR", "EXT"].into_iter().find_map(|v| {
            let ext = format!("EGL_{v}_swap_buffers_with_damage");
            let has = extensions.split(' ').any(|e| e == ext);
            let f = egl.get_proc_address(&format!("eglSwapBuffersWithDamage{v}"))?;
            // SAFETY: the extension defines this signature.
            has.then(|| unsafe { std::mem::transmute::<extern "system" fn(), SwapWithDamage>(f) })
        });
        Ok((config, context, skia, swap_with_damage, name, shaders))
    }

    fn make_current(&self, surface: egl::Surface) -> io::Result<()> {
        self.egl
            .make_current(
                self.display,
                Some(surface),
                Some(surface),
                Some(self.context),
            )
            .map_err(egl_err)
    }

    fn open(&self, surface: &WlSurface, width: i32, height: i32) -> io::Result<Window> {
        let native = WlEglSurface::new(surface.id(), width, height).map_err(io::Error::other)?;
        // SAFETY: `native` is a live `wl_egl_window`, kept alive by `Window` past the surface.
        let egl_surface = unsafe {
            self.egl
                .create_window_surface(self.display, self.config, native.ptr() as _, None)
        }
        .map_err(egl_err)?;
        self.make_current(egl_surface)?;
        // Applies to the current draw surface: never block in eglSwapBuffers.
        self.egl.swap_interval(self.display, 0).map_err(egl_err)?;
        Ok(Window {
            skia: None,
            surface: egl_surface,
            native,
            size: (width, height),
        })
    }
}

impl Backend for Gl {
    fn canvas(
        &mut self,
        window: usize,
        surface: &WlSurface,
        width: i32,
        height: i32,
        clear: Color,
    ) -> io::Result<Option<&Canvas>> {
        if self.windows.len() <= window {
            self.windows.resize_with(window + 1, || None);
        }
        if self.windows[window].is_none() {
            self.windows[window] = Some(self.open(surface, width, height)?);
        }
        let win = self.windows[window].as_mut().unwrap();
        self.egl
            .make_current(
                self.display,
                Some(win.surface),
                Some(win.surface),
                Some(self.context),
            )
            .map_err(egl_err)?;
        if win.size != (width, height) {
            win.native.resize(width, height, 0, 0);
            win.size = (width, height);
            win.skia = None;
        }
        let skia = match &mut win.skia {
            Some(s) => s,
            slot => {
                let info = FramebufferInfo {
                    fboid: 0,
                    format: GL_RGBA8,
                    ..Default::default()
                };
                let rt = backend_render_targets::make_gl((width, height), 0, 8, info);
                let s = surfaces::wrap_backend_render_target(
                    &mut self.skia,
                    &rt,
                    SurfaceOrigin::BottomLeft,
                    ColorType::RGBA8888,
                    None,
                    Some(&crate::natives::graphics::surface_props()),
                )
                .ok_or_else(|| io::Error::other("gl: Skia rejected the window framebuffer"))?;
                slot.insert(s)
            }
        };
        let canvas = skia.canvas();
        // Back buffer contents are undefined after a swap; the frame is a full redraw.
        canvas.clear(clear);
        Ok(Some(canvas))
    }

    fn present(&mut self, window: usize, _: &WlSurface, damage: &[[i32; 4]]) -> io::Result<bool> {
        let win = self.windows[window]
            .as_mut()
            .ok_or_else(|| io::Error::other("present without canvas"))?;
        if let Some(s) = &mut win.skia {
            self.skia.flush_and_submit_surface(s, None).ok();
        }
        match self.swap_with_damage {
            Some(swap) if !damage.is_empty() => {
                // EGL rects are bottom-left based.
                self.rects.clear();
                for &[x, y, w, h] in damage {
                    self.rects.extend([x, win.size.1 - y - h, w, h]);
                }
                // SAFETY: live display/surface; `rects` holds `damage.len()` rects.
                let ok = unsafe {
                    swap(
                        self.display.as_ptr(),
                        win.surface.as_ptr(),
                        self.rects.as_ptr(),
                        damage.len() as egl::Int,
                    )
                };
                if ok != egl::TRUE {
                    return Err(io::Error::other("gl: eglSwapBuffersWithDamage failed"));
                }
            }
            _ => self
                .egl
                .swap_buffers(self.display, win.surface)
                .map_err(egl_err)?,
        }
        Ok(true)
    }

    fn remove(&mut self, window: usize) {
        let Some(win) = self.windows.get_mut(window).and_then(Option::take) else {
            return;
        };
        // The Skia surface goes while its EGL surface is current, then the EGL objects.
        let current = self.egl.make_current(
            self.display,
            Some(win.surface),
            Some(win.surface),
            Some(self.context),
        );
        drop(win.skia);
        if current.is_ok() {
            self.skia.flush_and_submit().ok();
        }
        self.egl
            .make_current(self.display, None, None, Some(self.context))
            .ok();
        self.egl.destroy_surface(self.display, win.surface).ok();
        drop(win.native);
    }

    fn gpu(&mut self) -> Option<&mut DirectContext> {
        Some(&mut self.skia)
    }

    fn importer(&mut self) -> Option<(&mut DirectContext, Importer<'_>)> {
        let importer = self.importer.as_ref()?;
        let display = self.display.as_ptr();
        Some((&mut self.skia, Importer::Egl(importer, display)))
    }

    fn save_shaders(&mut self) {
        self.shaders.save();
    }

    fn adopt(&mut self) {
        // Surfaceless until the first window, as when made.
        self.egl
            .make_current(self.display, None, None, Some(self.context))
            .ok();
    }
}

impl Drop for Gl {
    fn drop(&mut self) {
        // Skia objects go first, while the context is current (on this thread, also when it
        // was never adopted); then EGL objects.
        self.adopt();
        for win in self.windows.iter_mut().flatten() {
            win.skia = None;
        }
        // SAFETY: no Skia surface remains; the context is current on this thread.
        unsafe { ManuallyDrop::drop(&mut self.skia) };
        self.egl.make_current(self.display, None, None, None).ok();
        for win in self.windows.drain(..).flatten() {
            self.egl.destroy_surface(self.display, win.surface).ok();
            drop(win.native);
        }
        self.egl.destroy_context(self.display, self.context).ok();
        self.egl.terminate(self.display).ok();
    }
}
