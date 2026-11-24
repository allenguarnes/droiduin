//! SurfaceView surfaces: one `wl_subsurface` per Android `Surface`, placed in its window's
//! surface, that an app thread fills without going through the main thread or the render
//! thread: a software canvas replayed into `wl_shm` buffers ([`Subsurface::post`]), or the
//! app's own EGL through a `wl_egl_window` ([`Subsurface::egl_window`]).
//!
//! Threads: the main thread creates, places and unmaps a subsurface through [`Display`]
//! (position and stacking are parent state, so they land with the window's next frame, which
//! also moves the transparent hole a below-parent surface shows through). Producers commit the
//! child surface from any thread; the subsurface is desynchronized, so their commits show
//! right away. Each subsurface has its own event queue for its buffer releases and frame
//! callbacks, dispatched by the producing thread under the subsurface's lock. Reading the
//! socket there may queue events for the main thread's queue without leaving the fd readable,
//! so every such read also signals the display's wake eventfd ([`Display::wake_fd`]), which
//! the main Looper watches.
//!
//! Pacing: a producer waits for the frame callback of its previous commit (at most
//! [`FRAME_TIMEOUT`], so a hidden surface still ticks) before it commits again, the Wayland
//! counterpart of Android's BufferQueue blocking in `dequeueBuffer`.
//!
//! Sizes: producers draw at the buffer size (the view's size in px, or
//! `SurfaceHolder.setFixedSize`); `wp_viewport` maps the buffer to the view's size in logical
//! units, else the integer buffer scale is used. Headless subsurfaces have no protocol objects:
//! software frames go to a heap buffer and EGL uses a pbuffer, each swap read back into it;
//! their placement is kept ([`Subsurface::placement`]) so a window snapshot can composite
//! them.
//!
//! A SurfaceTexture's surface ([`Subsurface::texture`]) is headless too, with a consumer: the
//! TextureView drawing it. Its frames count up ([`Subsurface::frames`]), EGL swaps read the
//! pbuffer back into the heap buffer ([`Subsurface::store_frame`]), and the consumer copies
//! the latest frame out ([`Subsurface::read_frame`]).
//!
//! Spec: wayland.xml (`wl_subcompositor`, `wl_subsurface`, `wl_shm`), viewporter.xml.

use std::{
    ffi::c_void,
    io,
    os::fd::{AsFd, AsRawFd, FromRawFd, OwnedFd},
    ptr::NonNull,
    sync::{
        Arc, Mutex, MutexGuard,
        atomic::{AtomicBool, AtomicI64, AtomicU8, AtomicU64, Ordering},
    },
    time::{Duration, Instant},
};

use skia_safe::{AlphaType, ColorType, Contains, IRect, ISize, ImageInfo, Picture, surfaces};
use smithay_client_toolkit::{
    compositor::Region, reexports::protocols::wp::viewporter::client::wp_viewport::WpViewport,
};
use wayland_client::{
    Connection, Dispatch, EventQueue, Proxy, QueueHandle,
    backend::WaylandError,
    delegate_noop,
    protocol::{
        wl_buffer::{self, WlBuffer},
        wl_callback::{self, WlCallback},
        wl_shm::{self, WlShm},
        wl_shm_pool::WlShmPool,
        wl_subsurface::WlSubsurface,
        wl_surface::WlSurface,
    },
};
use wayland_egl::WlEglSurface;

use super::{
    Display, NoEvents, WindowId,
    metrics::{SCALE_DENOM, px_to_logical},
    window::px_to_logical_signed,
};

/// Longest wait for the previous commit's frame callback.
const FRAME_TIMEOUT: Duration = Duration::from_millis(100);
/// Longest wait for a buffer the compositor still holds.
const RELEASE_TIMEOUT: Duration = Duration::from_millis(100);
const BUFFERS: usize = 2;
/// No presentation time set for the next frame.
pub const NO_TIMESTAMP: i64 = i64::MIN;

/// An Android `Surface` backed by a subsurface (or, headless, by nothing). Shared by the main
/// thread and the producing thread.
pub struct Subsurface {
    wl: Option<Wl>,
    /// Buffer size producers draw at, px: `width << 32 | height`.
    size: AtomicU64,
    /// Unmapped by the main thread: producers draw nothing more.
    dead: AtomicBool,
    /// Last stacking applied: 0 none, 1 above the parent, 2 below.
    z: AtomicU8,
    /// Last opacity placed ([`SubPlacement::opaque`]): EGL window surfaces present without
    /// alpha and shm buffers are XRGB when set.
    opaque: AtomicBool,
    /// A SurfaceTexture's surface: EGL frames are read back into the heap buffer.
    texture: bool,
    /// Headless EGL swaps wait out a display frame; off for a consumer that takes every
    /// frame (a MediaCodec input Surface).
    paced: AtomicBool,
    /// Frames stored so far (texture surfaces).
    frames: AtomicU64,
    /// The next frame's presentation time, ns (`eglPresentationTimeANDROID`), or
    /// [`NO_TIMESTAMP`].
    timestamp: AtomicI64,
    /// Headless: where the view put it, until unmapped.
    placed: Mutex<Option<SubPlacement>>,
    io: Mutex<Io>,
}

struct Wl {
    conn: Connection,
    surface: WlSurface,
    /// Main thread only; destroyed when the surface is unmapped.
    role: Mutex<Option<WlSubsurface>>,
    viewport: Option<WpViewport>,
    shm: WlShm,
    qh: QueueHandle<Events>,
    wake: Arc<OwnedFd>,
}

/// Producer state, under the subsurface's lock.
struct Io {
    /// Some iff the subsurface has protocol objects.
    queue: Option<EventQueue<Events>>,
    events: Events,
    pixels: Option<Pixels>,
    egl: Option<WlEglSurface>,
}

/// What the subsurface's event queue reports.
#[derive(Default)]
struct Events {
    /// A commit's frame callback has not fired yet.
    frame_pending: bool,
    /// The compositor holds the shm buffer.
    busy: [bool; BUFFERS],
}

/// Software frame storage.
enum Pixels {
    Shm(Box<ShmBuffers>),
    /// Headless: one buffer that keeps the last frame.
    Heap {
        data: Vec<u8>,
        size: (i32, i32),
    },
}

struct ShmBuffers {
    pool: WlShmPool,
    buffers: [WlBuffer; BUFFERS],
    map: NonNull<u8>,
    len: usize,
    size: (i32, i32),
    /// XRGB (opaque surface) rather than ARGB.
    opaque: bool,
    /// The buffer of the last commit.
    front: Option<usize>,
}

// SAFETY: `map` is a private shared mapping only touched under the subsurface's lock.
unsafe impl Send for ShmBuffers {}

impl Drop for ShmBuffers {
    fn drop(&mut self) {
        for b in &self.buffers {
            b.destroy();
        }
        self.pool.destroy();
        // SAFETY: `map` is the live mapping of `len` bytes made in `ShmBuffers::new`.
        unsafe { libc::munmap(self.map.as_ptr().cast(), self.len) };
    }
}

impl ShmBuffers {
    fn new(
        shm: &WlShm,
        qh: &QueueHandle<Events>,
        size: (i32, i32),
        opaque: bool,
    ) -> io::Result<ShmBuffers> {
        let format = if opaque {
            wl_shm::Format::Xrgb8888
        } else {
            wl_shm::Format::Argb8888
        };
        let stride = size.0 as usize * 4;
        let one = stride * size.1 as usize;
        let len = one * BUFFERS;
        // SAFETY: plain syscalls on a fd we own; the mapping is checked before use.
        let (fd, map) = unsafe {
            let raw = libc::memfd_create(c"droiduin-surface".as_ptr(), libc::MFD_CLOEXEC);
            if raw < 0 {
                return Err(io::Error::last_os_error());
            }
            let fd = OwnedFd::from_raw_fd(raw);
            if libc::ftruncate(raw, len as libc::off_t) < 0 {
                return Err(io::Error::last_os_error());
            }
            let map = libc::mmap(
                std::ptr::null_mut(),
                len,
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_SHARED,
                raw,
                0,
            );
            if map == libc::MAP_FAILED {
                return Err(io::Error::last_os_error());
            }
            (fd, NonNull::new_unchecked(map.cast::<u8>()))
        };
        let pool = shm.create_pool(fd.as_fd(), len as i32, qh, ());
        let buffers = std::array::from_fn(|i| {
            pool.create_buffer(
                (i * one) as i32,
                size.0,
                size.1,
                stride as i32,
                format,
                qh,
                i,
            )
        });
        Ok(ShmBuffers {
            pool,
            buffers,
            map,
            len,
            size,
            opaque,
            front: None,
        })
    }

    fn pixels(&mut self, i: usize) -> &mut [u8] {
        let one = self.len / BUFFERS;
        // SAFETY: buffer `i` is bytes `[i * one, (i + 1) * one)` of the live mapping, and
        // `&mut self` makes this the only reference.
        unsafe { std::slice::from_raw_parts_mut(self.map.as_ptr().add(i * one), one) }
    }
}

impl Subsurface {
    /// A surface with nothing on screen: software frames go to memory and EGL uses pbuffers.
    pub fn headless(width: u32, height: u32) -> Arc<Subsurface> {
        Self::offscreen(width, height, false)
    }

    /// A SurfaceTexture's surface: headless, its frames read by a consumer.
    pub fn texture(width: u32, height: u32) -> Arc<Subsurface> {
        Self::offscreen(width, height, true)
    }

    fn offscreen(width: u32, height: u32, texture: bool) -> Arc<Subsurface> {
        let s = Subsurface {
            wl: None,
            size: AtomicU64::new(0),
            dead: AtomicBool::new(false),
            z: AtomicU8::new(0),
            opaque: AtomicBool::new(false),
            texture,
            paced: AtomicBool::new(true),
            frames: AtomicU64::new(0),
            timestamp: AtomicI64::new(NO_TIMESTAMP),
            placed: Mutex::new(None),
            io: Mutex::new(Io {
                queue: None,
                events: Events::default(),
                pixels: None,
                egl: None,
            }),
        };
        s.set_size(width, height);
        Arc::new(s)
    }

    pub fn is_headless(&self) -> bool {
        self.wl.is_none()
    }

    pub fn is_texture(&self) -> bool {
        self.texture
    }

    /// The surface was last placed opaque ([`SubPlacement::opaque`]).
    pub fn is_opaque(&self) -> bool {
        self.opaque.load(Ordering::Acquire)
    }

    /// Frames posted or stored so far.
    pub fn frames(&self) -> u64 {
        self.frames.load(Ordering::Acquire)
    }

    /// Whether headless EGL swaps are paced to the display rate.
    pub fn is_paced(&self) -> bool {
        self.paced.load(Ordering::Acquire)
    }

    pub fn set_paced(&self, paced: bool) {
        self.paced.store(paced, Ordering::Release);
    }

    /// Sets the presentation time (ns) of the next frame.
    pub fn set_timestamp(&self, ns: i64) {
        self.timestamp.store(ns, Ordering::Release);
    }

    /// Takes the presentation time set for the frame just produced, [`NO_TIMESTAMP`] if none.
    pub fn take_timestamp(&self) -> i64 {
        self.timestamp.swap(NO_TIMESTAMP, Ordering::AcqRel)
    }

    /// Stores a `width` x `height` frame into the heap buffer: `fill` writes it as BGRA
    /// premultiplied rows, top first, and returns whether it did. Headless surfaces only.
    pub fn store_frame(&self, width: i32, height: i32, fill: impl FnOnce(&mut [u8]) -> bool) {
        if self.wl.is_some() || width <= 0 || height <= 0 {
            return;
        }
        let mut io = self.lock();
        let data = heap(&mut io.pixels, (width, height));
        if fill(data) {
            self.frames.fetch_add(1, Ordering::AcqRel);
        }
    }

    /// Runs `f` on the last frame of a headless surface (BGRA premultiplied rows, its size)
    /// and the frame count; `None` before the first frame.
    pub fn read_frame<R>(&self, f: impl FnOnce(&[u8], (i32, i32), u64) -> R) -> Option<R> {
        let io = self.lock();
        match &io.pixels {
            Some(Pixels::Heap { data, size }) => Some(f(data, *size, self.frames())),
            _ => None,
        }
    }

    /// Buffer size producers draw at, px.
    pub fn size(&self) -> (u32, u32) {
        let v = self.size.load(Ordering::Acquire);
        ((v >> 32) as u32, v as u32)
    }

    /// Sets the buffer size (headless surfaces: their only geometry).
    pub fn set_size(&self, width: u32, height: u32) {
        let v = (width.max(1) as u64) << 32 | height.max(1) as u64;
        self.size.store(v, Ordering::Release);
    }

    /// Places a headless surface: its buffer size, and where a snapshot draws it.
    pub fn place_headless(&self, place: &SubPlacement) {
        self.set_size(place.buffer.0, place.buffer.1);
        *self.placed.lock().unwrap_or_else(|e| e.into_inner()) = Some(*place);
    }

    /// Unmaps a headless surface for good: producers draw nothing more, and it has no
    /// placement.
    pub fn unmap_headless(&self) {
        self.dead.store(true, Ordering::Release);
        *self.placed.lock().unwrap_or_else(|e| e.into_inner()) = None;
    }

    /// Where a headless surface is placed; `None` before placing and after unmapping.
    pub fn placement(&self) -> Option<SubPlacement> {
        *self.placed.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn lock(&self) -> MutexGuard<'_, Io> {
        self.io.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Replays `picture` into the next buffer and commits it. With `dirty`, only that rect
    /// (px) is drawn and damaged, and the rest keeps the last frame. `Ok(false)`: the surface
    /// is gone or no buffer came free; the frame is dropped.
    pub fn post(&self, picture: &Picture, dirty: Option<IRect>) -> io::Result<bool> {
        self.post_with(dirty, |pixels, size, dirty| {
            draw(pixels, size, picture, dirty)
        })
    }

    /// Writes the next frame's pixels (BGRA premultiplied rows of the buffer size, top first;
    /// `fill` gets the rows and the size) and commits it, as [`Subsurface::post`] does with a
    /// picture (camera frames).
    pub fn post_pixels(&self, fill: impl FnOnce(&mut [u8], (i32, i32))) -> io::Result<bool> {
        self.post_with(None, |pixels, size, _| fill(pixels, size))
    }

    fn post_with(
        &self,
        dirty: Option<IRect>,
        paint: impl FnOnce(&mut [u8], (i32, i32), Option<IRect>),
    ) -> io::Result<bool> {
        if self.dead.load(Ordering::Acquire) {
            return Ok(false);
        }
        let (w, h) = self.size();
        let size = (w as i32, h as i32);
        let mut io = self.lock();
        let io = &mut *io;
        let Some(wl) = &self.wl else {
            paint(heap(&mut io.pixels, size), size, dirty);
            self.frames.fetch_add(1, Ordering::AcqRel);
            return Ok(true);
        };
        let queue = io.queue.as_mut().expect("wl subsurface has a queue");
        wait(wl, queue, &mut io.events, FRAME_TIMEOUT, |e| {
            !e.frame_pending
        })?;
        let opaque = self.is_opaque();
        let fresh =
            !matches!(&io.pixels, Some(Pixels::Shm(b)) if b.size == size && b.opaque == opaque);
        if fresh {
            io.pixels = None; // frees the old buffers before allocating new ones
            io.events.busy = [false; BUFFERS];
            io.pixels = Some(Pixels::Shm(Box::new(ShmBuffers::new(
                &wl.shm, &wl.qh, size, opaque,
            )?)));
        }
        let Some(Pixels::Shm(bufs)) = &mut io.pixels else {
            unreachable!("shm pixels were just made");
        };
        let free = |e: &Events| e.busy.iter().position(|b| !b);
        if free(&io.events).is_none() {
            wait(wl, queue, &mut io.events, RELEASE_TIMEOUT, |e| {
                free(e).is_some()
            })?;
        }
        let Some(i) = free(&io.events) else {
            return Ok(false);
        };
        let full = IRect::from_wh(size.0, size.1);
        let dirty = dirty.filter(|d| !d.contains(full));
        if let (Some(_), Some(front)) = (dirty, bufs.front)
            && front != i
        {
            let one = bufs.len / BUFFERS;
            // SAFETY: two disjoint `one`-byte buffers of the live mapping.
            unsafe {
                let base = bufs.map.as_ptr();
                std::ptr::copy_nonoverlapping(base.add(front * one), base.add(i * one), one);
            }
        }
        paint(bufs.pixels(i), size, dirty);
        let s = &wl.surface;
        s.attach(Some(&bufs.buffers[i]), 0, 0);
        match dirty {
            Some(d) => s.damage_buffer(d.left, d.top, d.width(), d.height()),
            None => s.damage_buffer(0, 0, size.0, size.1),
        }
        s.frame(&wl.qh, ());
        s.commit();
        io.events.busy[i] = true;
        io.events.frame_pending = true;
        bufs.front = Some(i);
        flush(&wl.conn);
        Ok(true)
    }

    /// The `wl_egl_window` of this surface at the current buffer size: made on first use,
    /// resized for a new EGL surface on it (GLSurfaceView makes one per size). `None` when
    /// headless (EGL uses a pbuffer then) or unmapped.
    pub fn egl_window(&self) -> io::Result<Option<*mut c_void>> {
        let Some(wl) = &self.wl else {
            return Ok(None);
        };
        if self.dead.load(Ordering::Acquire) {
            return Ok(None);
        }
        let (w, h) = self.size();
        let (w, h) = (w as i32, h as i32);
        let mut io = self.lock();
        match &io.egl {
            Some(win) if win.get_size() != (w, h) => win.resize(w, h, 0, 0),
            Some(_) => {}
            None => {
                let win = WlEglSurface::new(wl.surface.id(), w, h).map_err(io::Error::other)?;
                io.egl = Some(win);
            }
        }
        Ok(io.egl.as_ref().map(|w| w.ptr().cast_mut()))
    }

    /// Before an EGL swap: resizes the `wl_egl_window` to the buffer size, and with `paced`
    /// waits for the previous swap's frame callback and requests the next one (it lands with
    /// the swap's commit).
    pub fn before_swap(&self, paced: bool) {
        let Some(wl) = &self.wl else {
            return;
        };
        let (w, h) = self.size();
        let mut io = self.lock();
        let io = &mut *io;
        if let Some(win) = &io.egl
            && win.get_size() != (w as i32, h as i32)
        {
            win.resize(w as i32, h as i32, 0, 0);
        }
        if !paced || self.dead.load(Ordering::Acquire) {
            return;
        }
        let queue = io.queue.as_mut().expect("wl subsurface has a queue");
        if let Err(e) = wait(wl, queue, &mut io.events, FRAME_TIMEOUT, |e| {
            !e.frame_pending
        }) {
            eprintln!("W/droiduin: surface frame wait: {e}");
        }
        wl.surface.frame(&wl.qh, ());
        io.events.frame_pending = true;
    }

    /// After a swap that may have read the socket (a driver waiting on its own queue).
    pub fn after_swap(&self) {
        if let Some(wl) = &self.wl {
            signal(&wl.wake);
        }
    }

    /// Center pixel of the last software frame (ARGB), for headless self-tests.
    pub fn probe_center(&self) -> Option<u32> {
        let mut io = self.lock();
        let (data, (w, h)) = match io.pixels.as_mut()? {
            Pixels::Heap { data, size } => (&data[..], *size),
            Pixels::Shm(b) => {
                let (i, size) = (b.front?, b.size);
                (&b.pixels(i)[..], size)
            }
        };
        let at = ((h / 2) as usize * w as usize + (w / 2) as usize) * 4;
        let px = data.get(at..at + 4)?;
        Some(u32::from_le_bytes([px[0], px[1], px[2], px[3]]))
    }
}

impl Drop for Subsurface {
    fn drop(&mut self) {
        let io = self.io.get_mut().unwrap_or_else(|e| e.into_inner());
        // The EGL window and buffers go before the surface they belong to.
        io.egl = None;
        io.pixels = None;
        if let Some(wl) = &self.wl {
            if let Some(role) = wl.role.lock().unwrap_or_else(|e| e.into_inner()).take() {
                role.destroy();
            }
            if let Some(v) = &wl.viewport {
                v.destroy();
            }
            wl.surface.destroy();
            flush(&wl.conn);
        }
    }
}

/// The heap buffer of a headless surface at `size`, made (cleared) when the size changes.
fn heap(pixels: &mut Option<Pixels>, size: (i32, i32)) -> &mut [u8] {
    let fresh = !matches!(pixels, Some(Pixels::Heap { size: s, .. }) if *s == size);
    if fresh {
        *pixels = Some(Pixels::Heap {
            data: vec![0; size.0 as usize * size.1 as usize * 4],
            size,
        });
    }
    match pixels {
        Some(Pixels::Heap { data, .. }) => data,
        _ => unreachable!("heap pixels were just made"),
    }
}

/// Replays `picture` into BGRA premultiplied `pixels` of `size`, clipped to `dirty`.
fn draw(pixels: &mut [u8], size: (i32, i32), picture: &Picture, dirty: Option<IRect>) {
    let info = ImageInfo::new(
        ISize::new(size.0, size.1),
        ColorType::BGRA8888,
        AlphaType::Premul,
        None,
    );
    let row_bytes = size.0 as usize * 4;
    let Some(mut surface) = surfaces::wrap_pixels(&info, pixels, row_bytes, None) else {
        return;
    };
    let canvas = surface.canvas();
    if let Some(d) = dirty {
        canvas.clip_irect(d, None);
    }
    canvas.draw_picture(picture, None, None);
}

/// Dispatches the subsurface's queue until `done` holds or `timeout` passes, reading the
/// socket as needed (and signalling the main thread after each read).
fn wait(
    wl: &Wl,
    queue: &mut EventQueue<Events>,
    events: &mut Events,
    timeout: Duration,
    done: impl Fn(&Events) -> bool,
) -> io::Result<()> {
    let deadline = Instant::now() + timeout;
    loop {
        queue.dispatch_pending(events).map_err(io::Error::other)?;
        if done(events) {
            return Ok(());
        }
        flush(&wl.conn);
        let Some(guard) = queue.prepare_read() else {
            continue; // events arrived meanwhile: dispatch them first
        };
        let left = deadline.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Ok(());
        }
        let mut p = libc::pollfd {
            fd: guard.connection_fd().as_raw_fd(),
            events: libc::POLLIN,
            revents: 0,
        };
        // SAFETY: one valid pollfd over the connection's open socket.
        let n = unsafe { libc::poll(&mut p, 1, left.as_millis().max(1) as i32) };
        if n <= 0 {
            continue; // timeout (checked above) or EINTR; dropping the guard cancels the read
        }
        match guard.read() {
            Ok(_) => {}
            Err(WaylandError::Io(e)) if e.kind() == io::ErrorKind::WouldBlock => {}
            Err(e) => return Err(io::Error::other(e)),
        }
        signal(&wl.wake);
    }
}

fn flush(conn: &Connection) {
    // A full socket (WouldBlock) is flushed by the main thread's next flush.
    let _ = conn.flush();
}

/// Wakes the main thread so it dispatches events another thread read.
fn signal(wake: &OwnedFd) {
    let one = 1u64.to_ne_bytes();
    // SAFETY: an 8-byte write to the eventfd we own; EAGAIN means a wake is already pending.
    unsafe { libc::write(wake.as_raw_fd(), one.as_ptr().cast(), one.len()) };
}

impl Dispatch<WlBuffer, usize> for Events {
    fn event(
        state: &mut Events,
        _: &WlBuffer,
        event: wl_buffer::Event,
        i: &usize,
        _: &Connection,
        _: &QueueHandle<Events>,
    ) {
        if let wl_buffer::Event::Release = event {
            state.busy[*i] = false;
        }
    }
}

impl Dispatch<WlCallback, ()> for Events {
    fn event(
        state: &mut Events,
        _: &WlCallback,
        event: wl_callback::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Events>,
    ) {
        if let wl_callback::Event::Done { .. } = event {
            state.frame_pending = false;
        }
    }
}

delegate_noop!(Events: ignore WlSurface);
delegate_noop!(Events: WlShmPool);
delegate_noop!(Events: WpViewport);

/// Where a subsurface goes in its window, px.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SubPlacement {
    /// The view's rect in the window: x, y, width, height.
    pub rect: [i32; 4],
    /// Buffer size producers draw at.
    pub buffer: (u32, u32),
    /// Above the window (`setZOrderOnTop`), else below it, seen through a hole.
    pub above: bool,
    /// The SurfaceView's format has no alpha (Android's default): the compositor is told the
    /// surface is opaque and the alpha producers leave in its pixels is not shown.
    pub opaque: bool,
}

impl Display {
    /// A desynchronized subsurface of window `parent`, unmapped until its first commit.
    pub fn create_subsurface(&mut self, parent: WindowId) -> io::Result<Arc<Subsurface>> {
        let s = &self.state;
        let Some(sub) = &s.subcompositor else {
            return Err(io::Error::other("compositor has no wl_subcompositor"));
        };
        let parent = s
            .win(parent)
            .ok_or_else(|| io::Error::other("subsurface parent is gone"))?
            .shell
            .wl_surface();
        let queue = self.conn.new_event_queue::<Events>();
        let qh = queue.handle();
        let surface = s.compositor.wl_compositor().create_surface(&qh, ());
        let role = sub.get_subsurface(&surface, parent, &self.queue.handle(), NoEvents);
        role.set_desync();
        let viewport = s
            .viewporter
            .as_ref()
            .map(|v| v.get_viewport(&surface, &qh, ()));
        Ok(Arc::new(Subsurface {
            wl: Some(Wl {
                conn: self.conn.clone(),
                surface,
                role: Mutex::new(Some(role)),
                viewport,
                shm: s.shm.wl_shm().clone(),
                qh,
                wake: self.wake.clone(),
            }),
            size: AtomicU64::new(1 << 32 | 1),
            dead: AtomicBool::new(false),
            z: AtomicU8::new(0),
            opaque: AtomicBool::new(false),
            texture: false,
            paced: AtomicBool::new(true),
            frames: AtomicU64::new(0),
            timestamp: AtomicI64::new(NO_TIMESTAMP),
            placed: Mutex::new(None),
            io: Mutex::new(Io {
                queue: Some(queue),
                events: Events::default(),
                pixels: None,
                egl: None,
            }),
        }))
    }

    /// Moves, resizes and restacks a subsurface of window `parent`. Position and stacking
    /// apply with the window's next commit; the size with the producer's next one.
    pub fn place_subsurface(&mut self, sub: &Subsurface, parent: WindowId, place: &SubPlacement) {
        sub.set_size(place.buffer.0, place.buffer.1);
        let (Some(wl), Some(win)) = (&sub.wl, self.state.win(parent)) else {
            return;
        };
        let scale = win.size.scale_120;
        let [x, y, w, h] = place.rect;
        if let Some(role) = wl.role.lock().unwrap_or_else(|e| e.into_inner()).as_ref() {
            role.set_position(
                px_to_logical_signed(x, scale),
                px_to_logical_signed(y, scale),
            );
            let z = if place.above { 1 } else { 2 };
            if sub.z.swap(z, Ordering::AcqRel) != z {
                let parent = win.shell.wl_surface();
                if place.above {
                    role.place_above(parent);
                } else {
                    role.place_below(parent);
                }
            }
        }
        let (lw, lh) = (
            px_to_logical(w.max(1) as u32, scale).max(1) as i32,
            px_to_logical(h.max(1) as u32, scale).max(1) as i32,
        );
        // The opaque region is surface-local (logical) and applies with the producer's next
        // commit; compositors then draw the surface without blending.
        sub.opaque.store(place.opaque, Ordering::Release);
        match Region::new(&self.state.compositor) {
            Ok(region) if place.opaque => {
                region.add(0, 0, lw, lh);
                wl.surface.set_opaque_region(Some(region.wl_region()));
            }
            _ => wl.surface.set_opaque_region(None),
        }
        match &wl.viewport {
            Some(v) => v.set_destination(lw, lh),
            None => wl
                .surface
                .set_buffer_scale((scale / SCALE_DENOM).max(1) as i32),
        }
    }

    /// Unmaps a subsurface for good. Its protocol objects go when the last handle drops (after
    /// any EGL surface on it).
    pub fn destroy_subsurface(&mut self, sub: &Subsurface) {
        sub.dead.store(true, Ordering::Release);
        if let Some(wl) = &sub.wl
            && let Some(role) = wl.role.lock().unwrap_or_else(|e| e.into_inner()).take()
        {
            role.destroy();
        }
    }
}
