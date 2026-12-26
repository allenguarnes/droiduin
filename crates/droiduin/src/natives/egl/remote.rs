//! EGL window surfaces on a Surface whose consumer is another process
//! (`display/remote.rs`): the app draws into a pbuffer, and each swap hands the frame over.
//!
//! Where it can, without the pixels leaving the GPU: a [`Ring`] of textures of the surface's
//! size, each exported as dmabufs (`EGL_MESA_image_dma_buf_export` of an image of the
//! texture) that the consumer attaches to its Wayland surface as they are. A swap blits the
//! pbuffer into the next texture the compositor doesn't hold (flipped: a dmabuf's first row
//! is the top one), flushes, and posts that slot; the descriptors go over the first time a
//! slot is used. Mesa's dmabufs carry their own fences, so the compositor waits for the
//! blit; other drivers finish it first.
//!
//! The textures and framebuffers are the app's context's (the one current at the swap, whose
//! bindings and scissor test are put back). The ring is made again for another context or
//! surface size.
//!
//! Everything else falls back to reading the frame back into the shared pixel memory (the
//! caller's part, for good once a ring failed): a context without `glBlitFramebuffer`
//! (GLES 2), a driver that exports no dmabufs (llvmpipe, some proprietary ones), a consumer
//! whose compositor takes none or refuses these, a multisampled pbuffer (which can't be
//! blitted flipped).

use std::{
    collections::HashMap,
    ffi::{CStr, c_void},
    os::fd::{AsRawFd, FromRawFd, OwnedFd},
    sync::{LazyLock, Mutex, MutexGuard, Once},
};

use super::{
    B, DRAW, Dpy, HEIGHT, Handle, NONE, WIDTH,
    display::{Fns, has_extension, proc_address},
};
use crate::display::{
    Subsurface,
    dmabuf::{self, Picture, Plane},
    remote::{RING, Status},
};

const GL_NO_ERROR: u32 = 0;
const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_TEXTURE_BINDING_2D: u32 = 0x8069;
const GL_RGBA: u32 = 0x1908;
const GL_UNSIGNED_BYTE: u32 = 0x1401;
const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
const GL_NEAREST: u32 = 0x2600;
const GL_SCISSOR_TEST: u32 = 0x0C11;
const GL_COLOR_BUFFER_BIT: u32 = 0x4000;
const GL_FRAMEBUFFER: u32 = 0x8D40;
const GL_READ_FRAMEBUFFER: u32 = 0x8CA8;
const GL_DRAW_FRAMEBUFFER: u32 = 0x8CA9;
const GL_DRAW_FRAMEBUFFER_BINDING: u32 = 0x8CA6;
const GL_READ_FRAMEBUFFER_BINDING: u32 = 0x8CAA;
const GL_COLOR_ATTACHMENT0: u32 = 0x8CE0;
const GL_FRAMEBUFFER_COMPLETE: u32 = 0x8CD5;
/// `EGL_GL_TEXTURE_2D_KHR` (EGL_KHR_gl_texture_2D_image).
const EGL_GL_TEXTURE_2D: u32 = 0x30B1;
const EGL_VENDOR: i32 = 0x3053;

/// The GL and EGL extension entry points a ring uses, from `eglGetProcAddress`.
struct Api {
    get_error: unsafe extern "C" fn() -> u32,
    get_integerv: unsafe extern "C" fn(u32, *mut i32),
    is_enabled: unsafe extern "C" fn(u32) -> u8,
    enable: unsafe extern "C" fn(u32),
    disable: unsafe extern "C" fn(u32),
    gen_textures: unsafe extern "C" fn(i32, *mut u32),
    delete_textures: unsafe extern "C" fn(i32, *const u32),
    bind_texture: unsafe extern "C" fn(u32, u32),
    tex_parameteri: unsafe extern "C" fn(u32, u32, i32),
    #[allow(clippy::type_complexity)] // glTexImage2D's signature
    tex_image_2d: unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void),
    gen_framebuffers: unsafe extern "C" fn(i32, *mut u32),
    delete_framebuffers: unsafe extern "C" fn(i32, *const u32),
    bind_framebuffer: unsafe extern "C" fn(u32, u32),
    framebuffer_texture_2d: unsafe extern "C" fn(u32, u32, u32, u32, i32),
    check_framebuffer_status: unsafe extern "C" fn(u32) -> u32,
    #[allow(clippy::type_complexity)] // glBlitFramebuffer's signature
    blit_framebuffer: unsafe extern "C" fn(i32, i32, i32, i32, i32, i32, i32, i32, u32, u32),
    flush: unsafe extern "C" fn(),
    finish: unsafe extern "C" fn(),
    create_image: unsafe extern "C" fn(Dpy, Handle, u32, *mut c_void, *const i32) -> Handle,
    destroy_image: unsafe extern "C" fn(Dpy, Handle) -> B,
    export_query: unsafe extern "C" fn(Dpy, Handle, *mut i32, *mut i32, *mut u64) -> B,
    export: unsafe extern "C" fn(Dpy, Handle, *mut i32, *mut i32, *mut i32) -> B,
}

static API: LazyLock<Option<Api>> = LazyLock::new(|| {
    fn get<F: Copy>(name: &CStr) -> Option<F> {
        let ptr = proc_address(name);
        // SAFETY: `F` is the C signature of `name` (see `Api`).
        (!ptr.is_null()).then(|| unsafe { std::mem::transmute_copy::<*mut c_void, F>(&ptr) })
    }
    Some(Api {
        get_error: get(c"glGetError")?,
        get_integerv: get(c"glGetIntegerv")?,
        is_enabled: get(c"glIsEnabled")?,
        enable: get(c"glEnable")?,
        disable: get(c"glDisable")?,
        gen_textures: get(c"glGenTextures")?,
        delete_textures: get(c"glDeleteTextures")?,
        bind_texture: get(c"glBindTexture")?,
        tex_parameteri: get(c"glTexParameteri")?,
        tex_image_2d: get(c"glTexImage2D")?,
        gen_framebuffers: get(c"glGenFramebuffers")?,
        delete_framebuffers: get(c"glDeleteFramebuffers")?,
        bind_framebuffer: get(c"glBindFramebuffer")?,
        framebuffer_texture_2d: get(c"glFramebufferTexture2D")?,
        check_framebuffer_status: get(c"glCheckFramebufferStatus")?,
        blit_framebuffer: get(c"glBlitFramebuffer")?,
        flush: get(c"glFlush")?,
        finish: get(c"glFinish")?,
        create_image: get(c"eglCreateImageKHR")?,
        destroy_image: get(c"eglDestroyImageKHR")?,
        export_query: get(c"eglExportDMABUFImageQueryMESA")?,
        export: get(c"eglExportDMABUFImageMESA")?,
    })
});

/// One texture of the ring and its dmabufs.
struct Slot {
    texture: u32,
    framebuffer: u32,
    image: usize,
    fds: Vec<OwnedFd>,
    /// Each plane's offset and stride.
    layout: Vec<(u32, u32)>,
}

/// The textures and framebuffers rings left in contexts that weren't current when the ring
/// was released: an app that resizes its window lets go of the context before it destroys the
/// surface, and goes on using the context, so they would pile up there. The next ring used
/// in the context deletes them ([`Contexts::enter`]).
#[derive(Default)]
struct Contexts {
    /// How many contexts had each handle: the driver hands a destroyed one's out again, and
    /// the old names mean something else there.
    births: HashMap<usize, u64>,
    left: HashMap<usize, Vec<(u32, u32)>>,
}

impl Contexts {
    fn born(&mut self, ctx: usize) {
        *self.births.entry(ctx).or_default() += 1;
        self.left.remove(&ctx);
    }

    fn birth(&self, ctx: usize) -> u64 {
        self.births.get(&ctx).copied().unwrap_or(0)
    }

    /// Keeps the names of a texture and its framebuffer until `ctx` is current again, unless
    /// `ctx` is another context by now.
    fn leave(&mut self, ctx: usize, birth: u64, names: (u32, u32)) {
        if self.birth(ctx) == birth {
            self.left.entry(ctx).or_default().push(names);
        }
    }

    /// `ctx` is current: its birth, and the names to delete in it.
    fn enter(&mut self, ctx: usize) -> (u64, Vec<(u32, u32)>) {
        (self.birth(ctx), self.left.remove(&ctx).unwrap_or_default())
    }
}

static CONTEXTS: LazyLock<Mutex<Contexts>> = LazyLock::new(Mutex::default);

fn contexts() -> MutexGuard<'static, Contexts> {
    CONTEXTS.lock().unwrap_or_else(|e| e.into_inner())
}

/// The app made EGL context `ctx`. For the NDK shim too.
pub(in crate::natives) fn context_made(ctx: usize) {
    if ctx != 0 {
        contexts().born(ctx);
    }
}

/// The dmabuf frames of one EGL window surface on a remote Surface.
#[derive(Default)]
pub(super) struct Ring {
    dpy: usize,
    /// The context the textures belong to, and its [`birth`].
    ctx: usize,
    birth: u64,
    size: (i32, i32),
    /// Empty until the first swap, and after [`Ring::release`].
    slots: Vec<Slot>,
    format: u32,
    modifier: u64,
    /// The driver's dmabufs carry no fences: the blit is finished before the post.
    finish: bool,
    /// Slots whose descriptors the consumer has.
    sent: u8,
    /// Slots the compositor held at the consumer's last answer.
    busy: u8,
    /// Dmabufs failed here: frames are read back from now on.
    pixels_only: bool,
}

impl Ring {
    /// Hands the frame of `surface` (the calling thread's draw surface on `dpy`, a pbuffer)
    /// to the consumer of `sub` as a dmabuf. False when that can't be done: the caller
    /// reads the frame back instead.
    pub(super) fn present(
        &mut self,
        f: &Fns,
        dpy: Dpy,
        surface: Handle,
        sub: &Subsurface,
        paced: bool,
    ) -> bool {
        let Some(api) = API.as_ref().filter(|_| !self.pixels_only) else {
            return false;
        };
        let (mut w, mut h) = (0, 0);
        // SAFETY: plain EGL queries of the calling thread's bindings and its live surface.
        let ctx = unsafe {
            if (f.eglGetCurrentSurface)(DRAW) != surface {
                return false;
            }
            (f.eglQuerySurface)(dpy, surface, WIDTH, &mut w);
            (f.eglQuerySurface)(dpy, surface, HEIGHT, &mut h);
            (f.eglGetCurrentContext)() as usize
        };
        if ctx == 0 || w <= 0 || h <= 0 {
            return false;
        }
        let (birth, left) = contexts().enter(ctx);
        for (texture, framebuffer) in left {
            // SAFETY: names a released ring made in this context, current on this thread.
            unsafe {
                (api.delete_framebuffers)(1, &framebuffer);
                (api.delete_textures)(1, &texture);
            }
        }
        if self.slots.is_empty()
            || (self.dpy, self.ctx, self.birth, self.size) != (dpy as usize, ctx, birth, (w, h))
        {
            self.release();
            self.birth = birth;
            let why = if !sub.remote_state(false).is_some_and(|s| s.dmabuf) {
                Some("the consumer's compositor takes none on this surface")
            } else if !has_extension(f, dpy, b"EGL_MESA_image_dma_buf_export")
                || !has_extension(f, dpy, b"EGL_KHR_gl_texture_2D_image")
            {
                Some("the EGL driver exports none")
            } else {
                // SAFETY: `ctx` is current on this thread, on `dpy`.
                unsafe { self.build(api, f, dpy, ctx, (w, h)) }.err()
            };
            if let Some(why) = why {
                return self.give_up(why);
            }
        }
        let free = |busy: u8| (0..RING).find(|i| busy >> i & 1 == 0);
        let slot = match free(self.busy) {
            Some(slot) => slot,
            None => {
                // The display holds every slot: its answer comes once it lets go of one.
                let Some(state) = sub.remote_state(true) else {
                    return true;
                };
                self.busy = state.busy;
                match free(state.busy) {
                    Some(slot) => slot,
                    // Still none after a frame time: this frame is dropped.
                    None => return true,
                }
            }
        };
        // SAFETY: the ring's context is current on this thread.
        if !unsafe { self.blit(api, slot) } {
            return self.give_up("the frame can't be copied into a texture");
        }
        let s = &self.slots[slot];
        let planes: Vec<Plane> = s
            .fds
            .iter()
            .zip(&s.layout)
            .map(|(fd, &(offset, stride))| Plane {
                fd: fd.as_raw_fd(),
                offset,
                stride,
            })
            .collect();
        let picture = Picture {
            format: self.format,
            modifier: self.modifier,
            size: self.size,
            planes: &planes,
            standard: 0,
            range: 0,
        };
        let fds = self.sent >> slot & 1 == 0;
        match sub.post_remote_dmabuf(slot, fds, &picture, paced) {
            // The consumer is gone, and the surface with it.
            None => true,
            Some(state) if state.status == Status::Unsupported => {
                self.give_up("the consumer's compositor refused them")
            }
            Some(state) => {
                self.sent |= 1 << slot;
                self.busy = state.busy;
                static LOGGED: Once = Once::new();
                LOGGED.call_once(|| {
                    eprintln!("I/droiduin: remote Surface: EGL frames go as dmabufs")
                });
                true
            }
        }
    }

    /// Frames are read back from now on; false, for [`Ring::present`]'s caller to do so.
    fn give_up(&mut self, why: &str) -> bool {
        self.release();
        self.pixels_only = true;
        static LOGGED: Once = Once::new();
        LOGGED.call_once(|| {
            eprintln!("I/droiduin: remote Surface: EGL frames are read back, not dmabufs: {why}")
        });
        false
    }

    /// Makes the ring's textures of `size` in `ctx` and exports them; the reason if the
    /// context or the driver can't.
    ///
    /// # Safety
    /// `ctx` is the calling thread's current context, on `dpy`.
    unsafe fn build(
        &mut self,
        api: &Api,
        f: &Fns,
        dpy: Dpy,
        ctx: usize,
        size: (i32, i32),
    ) -> Result<(), &'static str> {
        (self.dpy, self.ctx, self.size) = (dpy as usize, ctx, size);
        // SAFETY: a display's vendor string, NUL-terminated and owned by libEGL.
        self.finish = unsafe {
            let vendor = (f.eglQueryString)(dpy, EGL_VENDOR);
            vendor.is_null() || !CStr::from_ptr(vendor).to_bytes().starts_with(b"Mesa")
        };
        // SAFETY: GL and EGL calls on the current context per the contract; every out
        // parameter has room for `dmabuf::PLANES` planes.
        unsafe {
            while (api.get_error)() != GL_NO_ERROR {}
            let (mut texture, mut read, mut draw) = (0, 0, 0);
            (api.get_integerv)(GL_READ_FRAMEBUFFER_BINDING, &mut read);
            if (api.get_error)() != GL_NO_ERROR {
                return Err("the context has no glBlitFramebuffer");
            }
            (api.get_integerv)(GL_DRAW_FRAMEBUFFER_BINDING, &mut draw);
            (api.get_integerv)(GL_TEXTURE_BINDING_2D, &mut texture);
            let mut made = Ok(());
            for _ in 0..RING {
                made = self.add_slot(api, dpy, ctx);
                if made.is_err() {
                    break;
                }
            }
            (api.bind_texture)(GL_TEXTURE_2D, texture as u32);
            (api.bind_framebuffer)(GL_READ_FRAMEBUFFER, read as u32);
            (api.bind_framebuffer)(GL_DRAW_FRAMEBUFFER, draw as u32);
            made
        }
    }

    /// Adds one texture with its framebuffer, image and dmabufs (kept even when it fails
    /// halfway, for [`Ring::release`]).
    ///
    /// # Safety
    /// As [`Ring::build`]; texture and framebuffer bindings are the caller's to restore.
    unsafe fn add_slot(&mut self, api: &Api, dpy: Dpy, ctx: usize) -> Result<(), &'static str> {
        let (w, h) = self.size;
        // SAFETY: per the contract; see `build`.
        unsafe {
            let (mut texture, mut framebuffer) = (0, 0);
            (api.gen_textures)(1, &mut texture);
            (api.bind_texture)(GL_TEXTURE_2D, texture);
            (api.tex_parameteri)(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST as i32);
            (api.tex_parameteri)(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST as i32);
            let null = std::ptr::null();
            (api.tex_image_2d)(
                GL_TEXTURE_2D,
                0,
                GL_RGBA as i32,
                w,
                h,
                0,
                GL_RGBA,
                GL_UNSIGNED_BYTE,
                null,
            );
            (api.gen_framebuffers)(1, &mut framebuffer);
            (api.bind_framebuffer)(GL_FRAMEBUFFER, framebuffer);
            (api.framebuffer_texture_2d)(
                GL_FRAMEBUFFER,
                GL_COLOR_ATTACHMENT0,
                GL_TEXTURE_2D,
                texture,
                0,
            );
            let complete =
                (api.check_framebuffer_status)(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
            let image = (api.create_image)(
                dpy,
                ctx as Handle,
                EGL_GL_TEXTURE_2D,
                texture as usize as *mut c_void,
                [NONE].as_ptr(),
            ) as usize;
            self.slots.push(Slot {
                texture,
                framebuffer,
                image,
                fds: Vec::new(),
                layout: Vec::new(),
            });
            if !complete || image == 0 || (api.get_error)() != GL_NO_ERROR {
                return Err("no image of a texture");
            }
            let (mut format, mut planes) = (0, 0);
            let mut modifiers = [0u64; dmabuf::PLANES];
            let mut fds = [-1; dmabuf::PLANES];
            let (mut strides, mut offsets) = ([0; dmabuf::PLANES], [0; dmabuf::PLANES]);
            let image = image as Handle;
            if (api.export_query)(dpy, image, &mut format, &mut planes, modifiers.as_mut_ptr()) == 0
                || planes < 1
                || planes as usize > dmabuf::PLANES
                || !dmabuf::is_rgb(format as u32)
            {
                return Err("no dmabuf of an RGBA texture");
            }
            let exported = (api.export)(
                dpy,
                image,
                fds.as_mut_ptr(),
                strides.as_mut_ptr(),
                offsets.as_mut_ptr(),
            ) != 0;
            let slot = self.slots.last_mut().expect("the slot was just pushed");
            for i in 0..planes as usize {
                if fds[i] >= 0 {
                    slot.fds.push(OwnedFd::from_raw_fd(fds[i]));
                    slot.layout.push((offsets[i] as u32, strides[i] as u32));
                }
            }
            if !exported || slot.fds.len() != planes as usize {
                return Err("the texture's dmabufs were not exported");
            }
            (self.format, self.modifier) = (format as u32, modifiers[0]);
        }
        Ok(())
    }

    /// Copies the default framebuffer into `slot`'s texture, top row first, and sends the
    /// commands to the GPU; false if GL refused.
    ///
    /// # Safety
    /// The ring's context is the calling thread's current one.
    unsafe fn blit(&self, api: &Api, slot: usize) -> bool {
        let (w, h) = self.size;
        // SAFETY: GL calls on the current context per the contract.
        unsafe {
            while (api.get_error)() != GL_NO_ERROR {}
            let (mut read, mut draw) = (0, 0);
            (api.get_integerv)(GL_READ_FRAMEBUFFER_BINDING, &mut read);
            (api.get_integerv)(GL_DRAW_FRAMEBUFFER_BINDING, &mut draw);
            // A blit is clipped by the scissor box.
            let scissor = (api.is_enabled)(GL_SCISSOR_TEST) != 0;
            if scissor {
                (api.disable)(GL_SCISSOR_TEST);
            }
            (api.bind_framebuffer)(GL_READ_FRAMEBUFFER, 0);
            (api.bind_framebuffer)(GL_DRAW_FRAMEBUFFER, self.slots[slot].framebuffer);
            (api.blit_framebuffer)(0, 0, w, h, 0, h, w, 0, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            let ok = (api.get_error)() == GL_NO_ERROR;
            (api.bind_framebuffer)(GL_READ_FRAMEBUFFER, read as u32);
            (api.bind_framebuffer)(GL_DRAW_FRAMEBUFFER, draw as u32);
            if scissor {
                (api.enable)(GL_SCISSOR_TEST);
            }
            if self.finish {
                (api.finish)();
            } else {
                (api.flush)();
            }
            ok
        }
    }

    /// Drops the ring's images and descriptors, and its textures and framebuffers: now if
    /// their context is the calling thread's current one, else when a ring next uses it
    /// (or with the context).
    pub(super) fn release(&mut self) {
        let (Some(api), Some(f)) = (API.as_ref(), super::display::fns()) else {
            return;
        };
        // SAFETY: plain EGL call.
        let current = unsafe { (f.eglGetCurrentContext)() } as usize == self.ctx
            && contexts().birth(self.ctx) == self.birth;
        for slot in self.slots.drain(..) {
            // SAFETY: the image is this ring's, on its display; the GL names are its
            // context's, current here when deleted.
            unsafe {
                if slot.image != 0 {
                    (api.destroy_image)(self.dpy as Dpy, slot.image as Handle);
                }
                if current {
                    (api.delete_framebuffers)(1, &slot.framebuffer);
                    (api.delete_textures)(1, &slot.texture);
                } else {
                    contexts().leave(self.ctx, self.birth, (slot.texture, slot.framebuffer));
                }
            }
        }
        (self.sent, self.busy) = (0, 0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_left_in_a_context_are_deleted_in_it_only() {
        let mut c = Contexts::default();
        c.born(7);
        let (birth, left) = c.enter(7);
        assert!(left.is_empty());
        c.leave(7, birth, (1, 2));
        c.leave(7, birth, (3, 4));
        assert_eq!(c.enter(8).1, []);
        assert_eq!(c.enter(7), (birth, vec![(1, 2), (3, 4)]));
        assert_eq!(c.enter(7).1, []);
        // The context goes and another gets its handle: neither what was left before nor
        // what a ring of the old one leaves later is deleted there.
        c.leave(7, birth, (5, 6));
        c.born(7);
        c.leave(7, birth, (8, 9));
        let (reborn, left) = c.enter(7);
        assert_ne!(reborn, birth);
        assert_eq!(left, []);
    }
}
