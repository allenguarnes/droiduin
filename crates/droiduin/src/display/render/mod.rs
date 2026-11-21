//! Render thread: replays recorded frames (Skia `Picture`s) onto each window's GPU surface and
//! presents them, so the main thread (the future Looper) only records.
//!
//! Handoff is one slot per window under a mutex: the main thread overwrites the slot (latest
//! frame wins, it never waits) and the render thread takes it. The render thread also requests
//! the window's next `wl_surface.frame` and applies viewport/buffer scale right before its
//! commit, so surface state always matches the buffer it ships with.
//!
//! Backends, chosen once on the render thread (`DROIDUIN_RENDERER=vulkan|gl|raster`, default
//! auto = Vulkan, then GL, then raster): [`vulkan`] (Ganesh on `VK_KHR_wayland_surface`),
//! [`gl`] (Ganesh on GLES 3 over EGL/`wl_egl_window`), [`raster`] (`wl_shm`). Raster is always
//! the last resort, including after a GPU backend fails mid-run.

mod gl;
mod raster;
mod vulkan;

use std::{
    io,
    sync::{Arc, Condvar, Mutex, MutexGuard},
    thread::JoinHandle,
    time::{Duration, Instant},
};

use skia_safe::{Canvas, ConditionallySend, Picture, Sendable};
use smithay_client_toolkit::{
    compositor::FrameCallbackData, reexports::protocols::wp::viewporter::client::wp_viewport,
    shm::Shm,
};
use wayland_client::{
    Connection, QueueHandle,
    protocol::{wl_shm::WlShm, wl_surface::WlSurface},
};

use super::{State, WindowId, WindowSize, metrics::SCALE_DENOM};

/// One way to put pixels on a window. Three implementations, picked at runtime.
trait Backend {
    /// A canvas over the next buffer of `window` at `width × height` px, resizing the swapchain
    /// if needed. `None`: no buffer is free right now; skip this frame.
    fn canvas(
        &mut self,
        window: usize,
        surface: &WlSurface,
        width: i32,
        height: i32,
    ) -> io::Result<Option<&Canvas>>;

    /// Finishes the frame from [`Backend::canvas`] and commits it with `damage` (buffer px
    /// `[x, y, w, h]`, empty = everything). `false`: the swapchain went out of date and nothing
    /// was shown; call `canvas` again.
    fn present(
        &mut self,
        window: usize,
        surface: &WlSurface,
        damage: &[[i32; 4]],
    ) -> io::Result<bool>;
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Vulkan,
    Gl,
    Raster,
}

/// Backends to try, in order, for a `DROIDUIN_RENDERER` value. Raster always comes last.
fn order(choice: Option<&str>) -> Result<&'static [Kind], ()> {
    match choice {
        None | Some("" | "auto") => Ok(&[Kind::Vulkan, Kind::Gl, Kind::Raster]),
        Some("vulkan") => Ok(&[Kind::Vulkan, Kind::Raster]),
        Some("gl") => Ok(&[Kind::Gl, Kind::Raster]),
        Some("raster") => Ok(&[Kind::Raster]),
        Some(_) => Err(()),
    }
}

/// Surface objects a window's frames are presented on.
#[derive(Clone)]
pub(super) struct Target {
    pub(super) surface: WlSurface,
    pub(super) viewport: Option<wp_viewport::WpViewport>,
}

/// Render-thread timings, read and reset by the caller.
#[derive(Debug, Default, Clone, Copy)]
pub(super) struct Stats {
    pub(super) frames: u32,
    pub(super) total: Duration,
    pub(super) max: Duration,
    /// From `Display::connect` to the end of the first present.
    pub(super) first_frame: Option<Duration>,
}

struct Slot {
    target: Target,
    frame: Option<Sendable<Picture>>,
    size: Option<WindowSize>,
    /// Reused both ways: swapped with the render thread's buffer on take.
    damage: Vec<[i32; 4]>,
}

#[derive(Default)]
struct Queue {
    windows: Vec<Slot>,
    quit: bool,
    stats: Stats,
}

#[derive(Default)]
struct Shared {
    queue: Mutex<Queue>,
    wake: Condvar,
}

impl Shared {
    fn lock(&self) -> MutexGuard<'_, Queue> {
        // A panic on the other thread leaves plain data behind; keep going with it.
        self.queue.lock().unwrap_or_else(|e| e.into_inner())
    }
}

/// Main-thread handle to the render thread. Dropping it stops and joins the thread.
pub(super) struct Renderer {
    shared: Arc<Shared>,
    thread: Option<JoinHandle<()>>,
}

impl Renderer {
    pub(super) fn spawn(conn: &Connection, shm: &WlShm, qh: &QueueHandle<State>) -> Renderer {
        let shared = Arc::new(Shared::default());
        let ctx = Ctx {
            shared: shared.clone(),
            conn: conn.clone(),
            shm: shm.clone(),
            qh: qh.clone(),
            started: Instant::now(),
        };
        let thread = std::thread::Builder::new()
            .name("droiduin-render".into())
            .spawn(move || ctx.run())
            .expect("spawn render thread");
        Renderer {
            shared,
            thread: Some(thread),
        }
    }

    pub(super) fn add_window(&self, target: Target) {
        self.shared.lock().windows.push(Slot {
            target,
            frame: None,
            size: None,
            damage: Vec::with_capacity(8),
        });
    }

    /// Hands `picture` to the render thread, replacing a frame it has not started yet.
    pub(super) fn submit(
        &self,
        window: WindowId,
        picture: Picture,
        size: WindowSize,
        damage: &[[i32; 4]],
    ) -> io::Result<()> {
        // The recorder keeps no reference, so this only fails if the caller kept one.
        let picture = picture
            .wrap_send()
            .map_err(|_| io::Error::other("frame picture is shared"))?;
        let mut q = self.shared.lock();
        let slot = &mut q.windows[window as usize];
        slot.frame = Some(picture);
        slot.size = Some(size);
        slot.damage.clear();
        slot.damage.extend_from_slice(damage);
        drop(q);
        self.shared.wake.notify_one();
        Ok(())
    }

    /// Render-thread timings since the last call.
    pub(super) fn take_stats(&self) -> Stats {
        let mut q = self.shared.lock();
        let s = q.stats;
        q.stats = Stats {
            first_frame: s.first_frame,
            ..Stats::default()
        };
        s
    }
}

impl Drop for Renderer {
    fn drop(&mut self) {
        self.shared.lock().quit = true;
        self.shared.wake.notify_one();
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

/// Everything the render thread owns.
struct Ctx {
    shared: Arc<Shared>,
    conn: Connection,
    shm: WlShm,
    qh: QueueHandle<State>,
    started: Instant,
}

/// Render-thread view of a window.
struct Win {
    target: Target,
    /// `(logical w, logical h, scale)` last applied to the surface.
    applied: (u32, u32, u32),
}

impl Ctx {
    fn run(self) {
        let mut backend = self.select();
        let mut wins: Vec<Win> = Vec::new();
        let mut damage: Vec<[i32; 4]> = Vec::with_capacity(8);
        loop {
            let (id, picture, size) = {
                let mut q = self.shared.lock();
                loop {
                    if q.quit {
                        return;
                    }
                    for slot in &q.windows[wins.len()..] {
                        wins.push(Win {
                            target: slot.target.clone(),
                            applied: (0, 0, 0),
                        });
                    }
                    if let Some(i) = q.windows.iter().position(|s| s.frame.is_some()) {
                        let slot = &mut q.windows[i];
                        std::mem::swap(&mut damage, &mut slot.damage);
                        let frame = slot.frame.take().map(Sendable::into_inner);
                        break (i, frame, slot.size);
                    }
                    q = self.shared.wake.wait(q).unwrap_or_else(|e| e.into_inner());
                }
            };
            let (Some(picture), Some(size)) = (picture, size) else {
                continue;
            };
            let start = Instant::now();
            let win = &mut wins[id];
            if let Err(e) = self.draw(&mut *backend, win, id, &picture, size, &damage) {
                eprintln!("droiduin: render failed ({e}); falling back to raster");
                backend = Box::new(raster::Raster::new(Shm::from(self.shm.clone())));
                if let Err(e) = self.draw(&mut *backend, win, id, &picture, size, &damage) {
                    eprintln!("droiduin: raster render failed: {e}");
                }
            }
            // The GPU WSIs flush their own commits; the shm path and bare commits need this.
            // The main thread may already be asleep in epoll. A full socket (WouldBlock) is
            // flushed by the main thread's next `Display::flush`.
            let _ = self.conn.flush();
            let took = start.elapsed();
            let mut q = self.shared.lock();
            let s = &mut q.stats;
            s.frames += 1;
            s.total += took;
            s.max = s.max.max(took);
            s.first_frame.get_or_insert_with(|| self.started.elapsed());
        }
    }

    /// Picks the first backend that initializes and logs it.
    fn select(&self) -> Box<dyn Backend> {
        let env = std::env::var("DROIDUIN_RENDERER").ok();
        let kinds = order(env.as_deref()).unwrap_or_else(|()| {
            eprintln!("droiduin: unknown DROIDUIN_RENDERER={env:?}; using auto");
            order(None).unwrap()
        });
        let display = self.conn.backend().display_ptr().cast();
        for &kind in kinds {
            let start = Instant::now();
            let made: Result<(Box<dyn Backend>, String), String> = match kind {
                Kind::Vulkan => vulkan::Vulkan::new(display).map(|(b, d)| (Box::new(b) as _, d)),
                Kind::Gl => gl::Gl::new(display).map(|(b, d)| (Box::new(b) as _, d)),
                Kind::Raster => Ok((
                    Box::new(raster::Raster::new(Shm::from(self.shm.clone()))),
                    "wl_shm".into(),
                )),
            };
            match made {
                Ok((backend, device)) => {
                    eprintln!(
                        "droiduin: renderer {kind:?} on {device} (init {:.1} ms)",
                        start.elapsed().as_secs_f64() * 1e3
                    );
                    return backend;
                }
                Err(e) => eprintln!("droiduin: renderer {kind:?} unavailable: {e}"),
            }
        }
        unreachable!("raster always initializes")
    }

    fn draw(
        &self,
        backend: &mut dyn Backend,
        win: &mut Win,
        id: usize,
        picture: &Picture,
        size: WindowSize,
        damage: &[[i32; 4]],
    ) -> io::Result<()> {
        let (w, h) = (size.width_px as i32, size.height_px as i32);
        // Second pass only after the swapchain went out of date at present.
        for _ in 0..2 {
            let drawn = match backend.canvas(id, &win.target.surface, w, h)? {
                Some(canvas) => {
                    canvas.draw_picture(picture, None, None);
                    true
                }
                None => false,
            };
            self.apply(win, size);
            let surface = &win.target.surface;
            if !drawn {
                // ponytail: every shm buffer is held; commit just the frame request so pacing
                // continues and the next frame retries. Add a buffer-release wakeup if this shows.
                surface.commit();
                return Ok(());
            }
            if backend.present(id, surface, damage)? {
                return Ok(());
            }
        }
        Ok(())
    }

    /// Requests the next frame callback and maps the buffer to the logical size. Pending state:
    /// it lands with the backend's commit.
    fn apply(&self, win: &mut Win, s: WindowSize) {
        let surface = &win.target.surface;
        surface.frame(&self.qh, FrameCallbackData(surface.clone()));
        let wanted = (s.width_logical, s.height_logical, s.scale_120);
        if win.applied != wanted {
            match &win.target.viewport {
                Some(v) => v.set_destination(s.width_logical as i32, s.height_logical as i32),
                None => surface.set_buffer_scale((s.scale_120 / SCALE_DENOM) as i32),
            }
            win.applied = wanted;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn auto_tries_vulkan_then_gl_then_raster() {
        let auto = [Kind::Vulkan, Kind::Gl, Kind::Raster];
        assert_eq!(order(None), Ok(&auto[..]));
        assert_eq!(order(Some("")), Ok(&auto[..]));
        assert_eq!(order(Some("auto")), Ok(&auto[..]));
    }

    #[test]
    fn forced_backend_keeps_raster_as_last_resort() {
        assert_eq!(order(Some("vulkan")), Ok(&[Kind::Vulkan, Kind::Raster][..]));
        assert_eq!(order(Some("gl")), Ok(&[Kind::Gl, Kind::Raster][..]));
        assert_eq!(order(Some("raster")), Ok(&[Kind::Raster][..]));
        assert_eq!(order(Some("metal")), Err(()));
    }
}
