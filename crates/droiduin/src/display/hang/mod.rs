//! "Not responding": Droiduin's own prompt over a window whose app does not answer, as a
//! desktop shows one ("‹App› isn't responding", Wait / Force quit; `caption::prompt` draws
//! it). It comes up when the user closed a window and the app is still there
//! [`CLOSE_GRACE`] later (its main thread hung, or the app ignored the close), and when the
//! main thread has been stalled past the ANR threshold (`reader`) and the user clicks the
//! window. Wait hides it (a close that is still unanswered brings it back after another
//! grace); Force quit asks the supervisor to kill every process of the app at once
//! (`supervisor::stop`); a stall that ends hides a prompt it brought up.
//!
//! Nothing here may depend on the main thread, which may be the one that hangs: a thread of
//! its own (the watchdog) runs the prompt on its own event queue, with its own `wl_seat`
//! pointer for clicks, its own `wl_shm` buffers, and a desynchronized subsurface over each
//! toplevel, made when the toplevel is (so it exists before any hang: adding or restacking a
//! subsurface only lands with a commit of its parent, which a hung app no longer makes). The
//! main thread keeps that subsurface on top of the window's others ([`Hang::raise`]) and
//! placed over the window geometry ([`Hang::update`]). Its surface has no buffer until the
//! prompt shows, so it takes no input before; while shown it takes all the window's pointer
//! input (the main thread's pointer sees the prompt's surface as no window of its own).
//!
//! A toplevel the user closed is hidden at once (`Display::hide`), its prompt subsurface with
//! it. Should its app not answer that close, the prompt comes up in a toplevel of its own
//! (`alone`: the card, titled and grouped as the app), which the watchdog makes, configures
//! and draws on its own queue: showing the closed window again would need the main thread,
//! which may be the one that hangs, to answer its configure. A new window is raised and
//! focused as any new window is; for compositors that don't focus new windows by
//! themselves, it asks for focus through xdg-activation when the compositor offers it, with
//! a token for the last button press the watchdog saw (the Close click). Closing it is Wait.
//!
//! The watchdog sees a click on the title bar's Close on its own pointer too, and hides the
//! window itself (the render thread's `Hider`) unless the main thread did already: a main
//! thread that hung before the click never would. Should the main thread leave that click
//! (and what came before it) undispatched for [`UNANSWERED`], the prompt comes up at once,
//! without waiting for [`CLOSE_GRACE`]. A close the compositor asks for
//! (`xdg_toplevel.close`: Alt+F4, a taskbar's Close) takes the same path: toplevels' events
//! have a queue of their own (`toplevel`) that the watchdog dispatches too after each read,
//! leaving the events for the main thread; it hides the window and starts the same clocks
//! for each close among them.
//!
//! The watchdog reads the socket like the subsurface producers do: it polls before reading,
//! and wakes the main thread after a read, which may have queued events for it. It looks at
//! the clocks every [`TICK_MS`] only while a close is pending or a prompt is shown; otherwise
//! it sleeps until an event, or a close the main thread reports, wakes it.
//!
//! Force quit needs the watchdog itself to run, and nothing in the process can promise that:
//! the whole process may be frozen (stopped, or ptrace-suspended while a crash reporter
//! writes a minidump), or the watchdog blocked on a read or a lock. So while a close the user
//! asked for is unanswered (pending, or its prompt shown), the watchdog tells the supervisor
//! so every `supervisor::CLOSING_EVERY` from its loop, and that it is over once it is; the
//! supervisor stops the app when those notices stop coming while a close is pending.

use std::{
    fs::File,
    io::{self, Write as _},
    os::fd::{AsFd, AsRawFd, FromRawFd, OwnedFd},
    sync::{Arc, Mutex, MutexGuard},
    thread::JoinHandle,
    time::{Duration, Instant},
};

use smithay_client_toolkit::reexports::protocols::{
    wp::viewporter::client::{wp_viewport::WpViewport, wp_viewporter::WpViewporter},
    xdg::{
        activation::v1::client::xdg_activation_v1::XdgActivationV1,
        shell::client::xdg_wm_base::XdgWmBase,
    },
};
use wayland_client::{
    Connection, Dispatch, EventQueue, Proxy, QueueHandle, WEnum,
    backend::WaylandError,
    globals::GlobalList,
    protocol::{
        wl_buffer::WlBuffer,
        wl_compositor::WlCompositor,
        wl_pointer::{self, WlPointer},
        wl_seat::{self, WlSeat},
        wl_shm::{self, WlShm},
        wl_shm_pool::WlShmPool,
        wl_subcompositor::WlSubcompositor,
        wl_subsurface::WlSubsurface,
        wl_surface::WlSurface,
    },
};

mod alone;

use alone::Alone;

use super::{
    WindowId,
    caption::prompt::{self, Hit, Reason},
    metrics::SCALE_DENOM,
    reader::{self, ANR_AFTER, Stall},
    render::Hider,
    toplevel::Toplevels,
};

/// How long after a close an app that is still there gets the prompt.
pub(super) const CLOSE_GRACE: Duration = Duration::from_secs(5);
/// How long the main thread may leave a close (title bar, compositor) undispatched (with what
/// came before it) before the prompt comes up.
const UNANSWERED: Duration = Duration::from_millis(500);
/// Clock rounding allowed when telling whether a stall began before a click.
const SLACK: Duration = Duration::from_millis(5);
/// How often the watchdog looks at the clocks while a close is pending or a prompt shown.
const TICK_MS: i32 = 200;
/// `BTN_LEFT`.
const BTN_LEFT: u32 = 0x110;

/// The main thread's handle: registers toplevels, reports closes; stops the watchdog when
/// dropped.
pub(super) struct Hang {
    shared: Arc<Shared>,
    qh: QueueHandle<Watch>,
    compositor: WlCompositor,
    subcompositor: WlSubcompositor,
    viewporter: Option<WpViewporter>,
    stop: OwnedFd,
    thread: Option<JoinHandle<()>>,
}

struct Shared {
    prompts: Mutex<Prompts>,
    stall: Stall,
    /// Signalled when a close is reported, to start the watchdog's clock.
    wake: OwnedFd,
}

impl Shared {
    fn lock(&self) -> MutexGuard<'_, Prompts> {
        self.prompts.lock().unwrap_or_else(|e| e.into_inner())
    }
}

#[derive(Default)]
struct Prompts {
    /// The app's name, from its first toplevel's title, and its `app_id`.
    label: String,
    app_id: String,
    windows: Vec<Entry>,
    /// The last close the user asked for, and when.
    close: Option<(WindowId, Instant)>,
    /// A close of a window (title bar, compositor), and since when the main thread has left events
    /// undispatched (that click among them), until it takes it.
    unanswered: Option<(WindowId, Instant)>,
    shown: Option<Shown>,
    /// Wait was clicked on a busy prompt: no click brings it back before [`ANR_AFTER`].
    waited: Option<Instant>,
}

/// A toplevel's prompt surface.
struct Entry {
    id: WindowId,
    parent: WlSurface,
    surface: WlSurface,
    role: WlSubsurface,
    viewport: Option<WpViewport>,
    /// The toplevel's scale (120ths) and window geometry in its surface, logical.
    scale_120: u32,
    geometry: [i32; 4],
    /// The title bar's Close button (x, y, width, height), when the window has one.
    close: Option<[f32; 4]>,
    /// The user closed it: it is unmapped, and so is the prompt surface.
    hidden: bool,
}

struct Shown {
    window: WindowId,
    reason: Reason,
    /// What it was drawn for (scale, geometry), and the buffer on screen.
    drawn: (u32, [i32; 4]),
    buffer: Option<WlBuffer>,
    /// The prompt's own toplevel, when its window is hidden.
    alone: Option<Alone>,
}

impl Shown {
    /// Takes the prompt off the screen and frees what showed it.
    fn destroy(self, windows: &[Entry]) {
        match self.alone {
            Some(a) => a.destroy(),
            None => {
                if let Some(e) = windows.iter().find(|e| e.id == self.window) {
                    e.surface.attach(None, 0, 0);
                    e.surface.commit();
                }
            }
        }
        if let Some(b) = self.buffer {
            b.destroy();
        }
    }
}

impl Hang {
    /// Binds the watchdog's seat and shm on a queue of its own and starts it; `None` without
    /// a subcompositor (no prompt then).
    #[allow(clippy::too_many_arguments)]
    pub(super) fn new(
        conn: &Connection,
        globals: &GlobalList,
        compositor: WlCompositor,
        subcompositor: Option<WlSubcompositor>,
        viewporter: Option<WpViewporter>,
        stall: Stall,
        hider: Hider,
        toplevels: Arc<Toplevels>,
    ) -> Option<Hang> {
        let subcompositor = subcompositor?;
        let queue = conn.new_event_queue::<Watch>();
        let qh = queue.handle();
        let seat: WlSeat = globals.bind(&qh, 1..=5, ()).ok()?;
        let shm: WlShm = globals.bind(&qh, 1..=1, ()).ok()?;
        let shared = Arc::new(Shared {
            prompts: Mutex::new(Prompts::default()),
            stall,
            wake: reader::eventfd().ok()?,
        });
        let stop = reader::eventfd().ok()?;
        // Without xdg_wm_base (there are toplevels, so never), a hidden window gets no prompt.
        let wm_base: Option<XdgWmBase> = globals.bind(&qh, 1..=6, ()).ok();
        let activation: Option<XdgActivationV1> = globals.bind(&qh, 1..=1, ()).ok();
        let watch = Watch {
            shared: shared.clone(),
            compositor: compositor.clone(),
            viewporter: viewporter.clone(),
            wm_base,
            activation,
            shm,
            qh: qh.clone(),
            hider,
            toplevels,
            seat,
            pointer: None,
            focus: None,
            press: None,
            pos: (0.0, 0.0),
            pressed_close: None,
            closing: None,
        };
        let thread = {
            let conn = conn.clone();
            let stop = stop.try_clone().ok()?;
            std::thread::Builder::new()
                .name("droiduin-hang".into())
                .spawn(move || run(&conn, queue, watch, &stop))
                .ok()?
        };
        Some(Hang {
            shared,
            qh,
            compositor,
            subcompositor,
            viewporter,
            stop,
            thread: Some(thread),
        })
    }

    /// A new toplevel `id` with surface `parent`, titled `title`, of app `app_id`: its prompt
    /// surface, above everything the window has so far.
    pub(super) fn add(&self, id: WindowId, parent: &WlSurface, title: &str, app_id: &str) {
        let surface = self.compositor.create_surface(&self.qh, ());
        let role = self
            .subcompositor
            .get_subsurface(&surface, parent, &self.qh, ());
        role.set_desync();
        let viewport = self
            .viewporter
            .as_ref()
            .map(|v| v.get_viewport(&surface, &self.qh, ()));
        let mut p = self.shared.lock();
        if p.label.is_empty() {
            p.label = title.to_owned();
            p.app_id = app_id.to_owned();
        }
        p.windows.push(Entry {
            id,
            parent: parent.clone(),
            surface,
            role,
            viewport,
            scale_120: SCALE_DENOM,
            geometry: [0, 0, 0, 0],
            close: None,
            hidden: false,
        });
    }

    /// Window `id`'s scale, window geometry and title bar Close button (logical, in its
    /// surface) now. The prompt's place lands with the window's next commit; a shown prompt
    /// is redrawn to fit.
    pub(super) fn update(
        &self,
        id: WindowId,
        scale_120: u32,
        geometry: [i32; 4],
        close: Option<[f32; 4]>,
    ) {
        let mut p = self.shared.lock();
        let Some(e) = p.windows.iter_mut().find(|e| e.id == id) else {
            return;
        };
        if e.geometry[..2] != geometry[..2] {
            e.role.set_position(geometry[0], geometry[1]);
        }
        e.scale_120 = scale_120;
        e.geometry = geometry;
        e.close = close;
    }

    /// A subsurface `above` was just added to window `id` (or restacked): keeps the prompt
    /// over it. Lands with the window's next commit.
    pub(super) fn raise(&self, id: WindowId, above: &WlSurface) {
        let p = self.shared.lock();
        if let Some(e) = p.windows.iter().find(|e| e.id == id) {
            e.role.place_above(above);
        }
    }

    /// Toplevel `id` is going away.
    pub(super) fn remove(&self, id: WindowId) {
        let mut p = self.shared.lock();
        if p.shown.as_ref().is_some_and(|s| s.window == id)
            && let Some(s) = p.shown.take()
        {
            s.destroy(&p.windows);
        }
        if let Some(i) = p.windows.iter().position(|e| e.id == id) {
            let e = p.windows.swap_remove(i);
            if let Some(v) = e.viewport {
                v.destroy();
            }
            e.role.destroy();
            e.surface.destroy();
        }
        if p.close.is_some_and(|(w, _)| w == id) {
            p.close = None;
        }
        if p.unanswered.is_some_and(|(w, _)| w == id) {
            p.unanswered = None;
        }
    }

    /// The user asked to close toplevel `id` (title bar, compositor): if the app is still
    /// there [`CLOSE_GRACE`] later, the prompt comes up.
    pub(super) fn close_requested(&self, id: WindowId) {
        let mut p = self.shared.lock();
        if p.close.is_none_or(|(w, _)| w != id) {
            p.close = Some((id, Instant::now()));
            reader::signal(&self.shared.wake);
        }
        // The main thread took it.
        if p.unanswered.is_some_and(|(w, _)| w == id) {
            p.unanswered = None;
        }
    }

    /// Toplevel `id` was closed and is being unmapped (`Display::hide`): a prompt for it
    /// shows in a window of its own from now on. One shown over it now (the app hung before
    /// the close reached the main thread) moves there.
    pub(super) fn hide(&self, id: WindowId) {
        let mut p = self.shared.lock();
        let Some(e) = p.windows.iter_mut().find(|e| e.id == id) else {
            return;
        };
        e.hidden = true;
        if p.shown
            .as_ref()
            .is_some_and(|s| s.window == id && s.alone.is_none())
            && let Some(s) = p.shown.take()
        {
            let reason = s.reason;
            s.destroy(&p.windows);
            if reason == Reason::Close {
                // Due now: the watchdog's next look shows it.
                let now = Instant::now();
                p.close = Some((id, now.checked_sub(CLOSE_GRACE).unwrap_or(now)));
            }
        }
    }
}

impl Drop for Hang {
    fn drop(&mut self) {
        reader::signal(&self.stop);
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

/// The watchdog thread's state, the dispatch target of its queue.
struct Watch {
    shared: Arc<Shared>,
    compositor: WlCompositor,
    viewporter: Option<WpViewporter>,
    wm_base: Option<XdgWmBase>,
    shm: WlShm,
    qh: QueueHandle<Watch>,
    activation: Option<XdgActivationV1>,
    hider: Hider,
    /// Toplevels' events, for the closes the compositor asks for.
    toplevels: Arc<Toplevels>,
    seat: WlSeat,
    pointer: Option<WlPointer>,
    /// The surface the pointer is on, and where (surface-local, logical).
    focus: Option<WlSurface>,
    pos: (f64, f64),
    /// The last left button press: its serial and surface, for an activation token.
    press: Option<(u32, WlSurface)>,
    /// The window whose title bar Close the left button went down on.
    pressed_close: Option<WindowId>,
    /// When the supervisor last heard that a close is pending here; `None` when none is.
    closing: Option<Instant>,
}

fn run(conn: &Connection, mut queue: EventQueue<Watch>, mut watch: Watch, stop: &OwnedFd) {
    loop {
        if let Err(e) = queue.dispatch_pending(&mut watch) {
            eprintln!("W/droiduin: not-responding prompt stopped: {e}");
            return;
        }
        for surface in watch.toplevels.closes(watch.shared.stall.answers_pings()) {
            watch.compositor_close(&surface);
        }
        let timeout = watch.tick();
        let _ = conn.flush();
        let Some(guard) = queue.prepare_read() else {
            continue; // events arrived meanwhile: dispatch them first
        };
        let mut fds = [
            libc::pollfd {
                fd: guard.connection_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: stop.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: watch.shared.wake.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
        ];
        // SAFETY: three valid pollfds over open fds (the socket lives as long as `conn`).
        let n = unsafe { libc::poll(fds.as_mut_ptr(), 3, timeout) };
        if fds[1].revents != 0 {
            return; // dropping the guard cancels the read
        }
        if fds[2].revents != 0 {
            reader::drain(&watch.shared.wake);
        }
        if n > 0 && fds[0].revents != 0 {
            match guard.read() {
                Ok(_) => watch.shared.stall.read_done(),
                Err(WaylandError::Io(e)) if e.kind() == io::ErrorKind::WouldBlock => {}
                Err(e) => {
                    eprintln!("W/droiduin: not-responding prompt stopped: {e}");
                    return;
                }
            }
        }
    }
}

impl Watch {
    /// Looks at the clocks: a close past its grace brings up the prompt, a stall that ended
    /// hides a busy one, and a shown prompt follows its window's size. Returns the `poll`
    /// timeout until the next look: [`TICK_MS`] (less when an unanswered close comes
    /// due sooner) while a close is pending or a prompt shown, none (-1) otherwise.
    fn tick(&mut self) -> i32 {
        let mut p = self.shared.lock();
        self.check_unanswered(&mut p);
        if p.shown.is_none()
            && let Some((window, at)) = p.close
            && at.elapsed() >= CLOSE_GRACE
        {
            p.close = None;
            self.show(&mut p, window, Reason::Close);
        }
        let busy = self.shared.stall.busy_for();
        if p.shown.as_ref().is_some_and(|s| s.reason == Reason::Busy) && busy.is_none() {
            eprintln!("I/droiduin: the app responds again: not-responding prompt hidden");
            hide(&mut p);
        }
        if let Some(s) = &p.shown
            && s.alone.is_none()
            && let Some(e) = p.windows.iter().find(|e| e.id == s.window)
            && s.drawn != (e.scale_120, e.geometry)
        {
            let (window, reason) = (s.window, s.reason);
            self.show(&mut p, window, reason);
        }
        let closing =
            p.close.is_some() || p.shown.as_ref().is_some_and(|s| s.reason == Reason::Close);
        let shown = p.shown.is_some();
        // An unanswered close comes due sooner than the next tick, maybe.
        let due = p
            .unanswered
            .map(|(_, since)| UNANSWERED.saturating_sub(since.elapsed()).as_millis() as i32 + 1);
        drop(p);
        self.tell_supervisor(closing);
        if shown || self.closing.is_some() {
            due.map_or(TICK_MS, |d| d.min(TICK_MS))
        } else {
            -1
        }
    }

    /// A close the main thread has not taken for [`UNANSWERED`] brings up the prompt
    /// (in a window of its own: the window is hidden). One it took is forgotten.
    fn check_unanswered(&self, p: &mut Prompts) {
        let Some((window, since)) = p.unanswered else {
            return;
        };
        let waited = since.elapsed();
        let behind = self
            .shared
            .stall
            .busy_for()
            .is_some_and(|b| b + SLACK >= waited);
        if !behind {
            p.unanswered = None;
            return;
        }
        if waited < UNANSWERED || p.shown.is_some() {
            return;
        }
        eprintln!(
            "W/droiduin: window {window}: Close not taken by the main thread in {} ms",
            waited.as_millis()
        );
        p.unanswered = None;
        p.close = None;
        self.show(p, window, Reason::Close);
    }

    /// Keeps the supervisor's view of a pending close current (see the module docs).
    fn tell_supervisor(&mut self, closing: bool) {
        match (closing, self.closing) {
            (true, Some(t)) if t.elapsed() < crate::supervisor::CLOSING_EVERY => return,
            (false, None) => return,
            _ => {}
        }
        // Without a supervisor (or with its socket full) there is no one else to tell.
        let _ = crate::supervisor::closing(closing);
        self.closing = closing.then(Instant::now);
    }

    /// Draws the prompt on `window`'s surface (again, when shown), or opens it in a window
    /// of its own when that one is hidden.
    fn show(&self, p: &mut Prompts, window: WindowId, reason: Reason) {
        let Some(e) = p.windows.iter().find(|e| e.id == window) else {
            return;
        };
        if e.hidden {
            self.open_alone(p, window, reason);
            return;
        }
        let [_, _, gw, gh] = e.geometry;
        let scale = e.scale_120 as f32 / SCALE_DENOM as f32;
        let int_scale = (e.scale_120 / SCALE_DENOM).max(1);
        let raster_scale = if e.viewport.is_some() {
            scale
        } else {
            int_scale as f32
        };
        let dark =
            crate::live_settings::with(|s| s.effective.night_mode == settings::NightMode::Dark)
                .unwrap_or(false);
        let Some((pixels, w, h)) = prompt::rasterize(
            &p.label,
            reason,
            dark,
            (gw as f32, gh as f32),
            raster_scale,
            true,
        ) else {
            return;
        };
        let buffer = match self.buffer(&pixels, w, h) {
            Ok(b) => b,
            Err(e) => {
                eprintln!("W/droiduin: not-responding prompt not shown: {e}");
                return;
            }
        };
        e.surface.attach(Some(&buffer), 0, 0);
        if e.surface.version() >= 4 {
            e.surface.damage_buffer(0, 0, w, h);
        } else {
            e.surface.damage(0, 0, i32::MAX, i32::MAX);
        }
        match &e.viewport {
            Some(v) => v.set_destination(gw.max(1), gh.max(1)),
            None => e.surface.set_buffer_scale(int_scale as i32),
        }
        e.surface.commit();
        let drawn = (e.scale_120, e.geometry);
        let again = p.shown.as_ref().is_some_and(|s| s.window == window);
        if !again {
            log_shown(window, reason);
        }
        let old = p.shown.replace(Shown {
            window,
            reason,
            drawn,
            buffer: Some(buffer),
            alone: None,
        });
        if let Some(b) = old.and_then(|s| s.buffer) {
            b.destroy();
        }
    }

    /// A `wl_shm` buffer holding `pixels` (`w` x `h`, BGRA rows), in a memfd of its own.
    fn buffer(&self, pixels: &[u8], w: i32, h: i32) -> io::Result<WlBuffer> {
        // SAFETY: memfd_create(2) with a static name; the result is checked before use.
        let fd = unsafe { libc::memfd_create(c"droiduin-prompt".as_ptr(), libc::MFD_CLOEXEC) };
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: a fresh descriptor nothing else owns.
        let mut file = File::from(unsafe { OwnedFd::from_raw_fd(fd) });
        file.write_all(pixels)?;
        let pool = self
            .shm
            .create_pool(file.as_fd(), pixels.len() as i32, &self.qh, ());
        let buffer = pool.create_buffer(0, w, h, w * 4, wl_shm::Format::Argb8888, &self.qh, ());
        pool.destroy();
        Ok(buffer)
    }

    /// A left button press at `pos` on `surface`.
    fn click(&mut self, surface: &WlSurface, (x, y): (f64, f64)) {
        self.pressed_close = None;
        let mut p = self.shared.lock();
        let on_prompt = p.shown.as_ref().and_then(|s| {
            if let Some(a) = &s.alone {
                let (w, h) = a.size;
                return (a.surface == *surface).then_some((s.window, s.reason, [0, 0, w, h]));
            }
            let e = p.windows.iter().find(|e| e.id == s.window)?;
            (e.surface == *surface).then_some((s.window, s.reason, e.geometry))
        });
        if let Some((window, reason, [_, _, gw, gh])) = on_prompt {
            match prompt::layout(gw as f32, gh as f32).hit((x as f32, y as f32)) {
                Hit::Wait => wait(&mut p, window, reason),
                Hit::Quit => {
                    eprintln!("I/droiduin: window {window}: not-responding prompt: Force quit");
                    drop(p);
                    force_quit();
                }
                Hit::Nothing => {}
            }
            return;
        }
        let Some((window, on_close)) = window_at(&p, surface, (x, y)) else {
            return;
        };
        let stalled = self
            .shared
            .stall
            .busy_for()
            .is_some_and(|b| b >= self.shared.stall.anr_after());
        if p.shown.is_some() {
            return;
        }
        if on_close {
            // A close when the button comes up on it too, as the title bar has it.
            self.pressed_close = Some(window);
        } else if stalled && p.waited.is_none_or(|t| t.elapsed() >= ANR_AFTER) {
            // A click on a window whose app is stalled past the ANR threshold.
            self.show(&mut p, window, Reason::Busy);
        }
    }

    /// A left button release at `pos` on `surface`: a title bar Close click when it went down
    /// there too ([`Self::closed`]).
    fn release(&mut self, surface: &WlSurface, pos: (f64, f64)) {
        let Some(pressed) = self.pressed_close.take() else {
            return;
        };
        let mut p = self.shared.lock();
        if window_at(&p, surface, pos) != Some((pressed, true)) || p.shown.is_some() {
            return;
        }
        self.closed(&mut p, pressed);
    }

    /// The compositor asked to close the toplevel whose surface `surface` is
    /// ([`Self::closed`]), unless a prompt is up.
    fn compositor_close(&mut self, surface: &WlSurface) {
        let mut p = self.shared.lock();
        let Some(window) = p
            .windows
            .iter()
            .find(|e| e.parent == *surface)
            .map(|e| e.id)
        else {
            return;
        };
        if p.shown.is_none() {
            self.closed(&mut p, window);
        }
    }

    /// The user closed `window` (title bar, compositor). The main thread may be the one that
    /// hangs and never sees it: the window is hidden here, the grace starts here too, and a
    /// main thread that leaves the close (and what came before it) undispatched gets the
    /// prompt ([`Self::check_unanswered`]; at once when it was stalled already).
    fn closed(&self, p: &mut Prompts, window: WindowId) {
        let now = Instant::now();
        if p.close.is_none_or(|(w, _)| w != window) {
            p.close = Some((window, now));
        }
        if let Some(e) = p.windows.iter_mut().find(|e| e.id == window)
            && !e.hidden
        {
            // As `Display::hide` does, but for the size menu, a popup the main thread owns:
            // it goes once the main thread hides the window too.
            e.hidden = true;
            self.hider.hide(window);
        }
        let behind = self.shared.stall.busy_for().unwrap_or_default();
        p.unanswered = Some((window, now.checked_sub(behind).unwrap_or(now)));
        self.check_unanswered(p);
    }
}

/// The window whose toplevel surface `surface` is, and whether `(x, y)` is on its title bar's
/// Close button.
fn window_at(p: &Prompts, surface: &WlSurface, (x, y): (f64, f64)) -> Option<(WindowId, bool)> {
    let e = p.windows.iter().find(|e| e.parent == *surface)?;
    let (x, y) = (x as f32, y as f32);
    let on = e
        .close
        .is_some_and(|[cx, cy, cw, ch]| x >= cx && x < cx + cw && y >= cy && y < cy + ch);
    Some((e.id, on))
}

impl Drop for Watch {
    /// The watchdog ends with the display (or a connection error): no notices after this.
    fn drop(&mut self) {
        self.tell_supervisor(false);
    }
}

/// Takes the shown prompt off the screen.
fn hide(p: &mut Prompts) {
    if let Some(s) = p.shown.take() {
        s.destroy(&p.windows);
    }
}

/// Wait on the prompt for `window`: hidden, and a close still unanswered after another grace
/// brings it back.
fn wait(p: &mut Prompts, window: WindowId, reason: Reason) {
    eprintln!("I/droiduin: window {window}: not-responding prompt: Wait");
    hide(p);
    match reason {
        Reason::Close => p.close = Some((window, Instant::now())),
        Reason::Busy => p.waited = Some(Instant::now()),
    }
}

fn log_shown(window: WindowId, reason: Reason) {
    let why = match reason {
        Reason::Busy => "main thread busy",
        Reason::Close => "still running after close",
    };
    eprintln!("W/droiduin: window {window}: not-responding prompt shown ({why})");
    crate::natives::display::log_main_stack();
}

/// Ends the app now: every process of it, through the supervisor, else this one.
fn force_quit() -> ! {
    if let Err(e) = crate::supervisor::stop(true) {
        eprintln!("W/droiduin: the supervisor did not take the force quit ({e}): exiting");
    }
    // The supervisor kills this process; until it does (or without one), end it here.
    std::thread::sleep(Duration::from_secs(2));
    // SAFETY: _exit(2) ends the process without running anything of it.
    unsafe { libc::_exit(128 + libc::SIGKILL) }
}

impl Dispatch<WlSeat, ()> for Watch {
    fn event(
        state: &mut Self,
        seat: &WlSeat,
        event: wl_seat::Event,
        _: &(),
        _: &Connection,
        qh: &QueueHandle<Self>,
    ) {
        if let wl_seat::Event::Capabilities {
            capabilities: WEnum::Value(caps),
        } = event
        {
            let has = caps.contains(wl_seat::Capability::Pointer);
            match (has, &state.pointer) {
                (true, None) => state.pointer = Some(seat.get_pointer(qh, ())),
                (false, Some(_)) => {
                    if let Some(p) = state.pointer.take()
                        && p.version() >= 3
                    {
                        p.release();
                    }
                    state.focus = None;
                }
                _ => {}
            }
        }
    }
}

impl Dispatch<WlPointer, ()> for Watch {
    fn event(
        state: &mut Self,
        _: &WlPointer,
        event: wl_pointer::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match event {
            wl_pointer::Event::Enter {
                surface,
                surface_x,
                surface_y,
                ..
            } => {
                state.focus = Some(surface);
                state.pos = (surface_x, surface_y);
            }
            wl_pointer::Event::Leave { .. } => state.focus = None,
            wl_pointer::Event::Motion {
                surface_x,
                surface_y,
                ..
            } => state.pos = (surface_x, surface_y),
            wl_pointer::Event::Button {
                serial,
                button: BTN_LEFT,
                state: WEnum::Value(wl_pointer::ButtonState::Pressed),
                ..
            } => {
                if let Some(surface) = state.focus.clone() {
                    state.press = Some((serial, surface.clone()));
                    state.click(&surface, state.pos);
                }
            }
            wl_pointer::Event::Button {
                button: BTN_LEFT,
                state: WEnum::Value(wl_pointer::ButtonState::Released),
                ..
            } => match state.focus.clone() {
                Some(surface) => state.release(&surface, state.pos),
                None => state.pressed_close = None,
            },
            _ => {}
        }
    }
}

/// Objects whose events the prompt does not use.
macro_rules! ignore_events {
    ($($t:ty),*) => {$(
        impl Dispatch<$t, ()> for Watch {
            fn event(
                _: &mut Self,
                _: &$t,
                _: <$t as Proxy>::Event,
                _: &(),
                _: &Connection,
                _: &QueueHandle<Self>,
            ) {
            }
        }
    )*};
}

ignore_events!(
    XdgActivationV1,
    WlShm,
    WlShmPool,
    WlBuffer,
    WlSurface,
    WlSubsurface,
    WpViewport
);
