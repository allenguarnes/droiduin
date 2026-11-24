//! Wayland display layer: `xdg_toplevel` windows drawn with Skia, paced by `wl_surface.frame`,
//! with pointer/touch/keyboard input surfaced as [`Event`]s.
//!
//! Drawing is record, then replay: [`Display::begin_frame`] hands out a recording canvas and
//! [`Display::present`] passes the finished `Picture` to the render thread (see `render`), which
//! replays it on the GPU (Vulkan, else GL) or into `wl_shm` buffers and commits. The main
//! thread never waits for the GPU.
//!
//! Besides Activity toplevels there are sub-windows (`window`): dialogs (`wl_subsurface`s of
//! their parent's surface, placed by the framework as Android places a dialog in its parent
//! window) and popups (`xdg_popup`, positioned by an `xdg_positioner` relative to the parent,
//! with or without a grab). Every surface is a window here: it has its own id, size, scale,
//! frame callbacks and render-thread state, and input is reported surface-local. Keyboard
//! focus is a toplevel's (or grabbing popup's): the framework routes keys to its topmost
//! focusable window, a dialog included.
//!
//! SurfaceViews get `wl_subsurface`s of their window (`subsurface`), which app threads fill
//! directly; reads of the socket off the main thread signal [`Display::wake_fd`].
//!
//! The seat's clipboard (`wl_data_device` selection) is in `clipboard`: set on the main
//! thread, read from any thread through a [`Selection`] handle.
//!
//! The caller owns the event loop: register [`Display::fd`] with epoll, call [`Display::flush`]
//! before sleeping and [`Display::dispatch`] when the fd is readable, then drain
//! [`Display::next_event`]. Nothing here blocks.
//!
//! Scaling: with `wp_fractional_scale_v1` + `wp_viewporter`, buffers are rendered at the
//! fractional scale and mapped to the logical size by the viewport; otherwise the integer
//! `wl_surface` buffer scale is used: `preferred_buffer_scale` (`wl_compositor` v6), else the
//! largest scale of the outputs the surface is on (both tracked by sctk). The compositor only
//! names a surface's scale once it is mapped, so the first configure assumes the largest output
//! scale (`metrics::initial_scale_120`). See `metrics` for the density formula.
//!
//! A window that keeps the screen on carries an idle inhibitor (`idle`). Input methods reach
//! the focused editor through `zwp_text_input_v3` (`text_input`).
//!
//! Desktop identity: a toplevel's `app_id` is the app's desktop file id (`desktop::app_id`),
//! so the compositor groups its windows under the launcher entry and icon.
//! Toplevels request server-side decorations (`zxdg_decoration_manager_v1`, through sctk),
//! and draw none themselves when the compositor refuses. Focus requests go through
//! xdg-activation (`activation`); output modes for Android's `Display` come from `output`.
//! The pointer's cursor (shapes, theme, bitmap icons) is in `cursor`.

mod activation;
mod clipboard;
mod cursor;
pub mod demo;
mod event;
mod idle;
mod input;
mod metrics;
mod output;
mod render;
mod subsurface;
mod text_input;
mod window;

use std::{
    collections::VecDeque,
    io,
    os::fd::{AsFd, AsRawFd, BorrowedFd, FromRawFd, OwnedFd},
    sync::Arc,
};

use skia_safe::{Canvas, Picture, PictureRecorder, Rect};
use smithay_client_toolkit::{
    activation::ActivationState,
    compositor::{CompositorHandler, CompositorState, Region},
    data_device_manager::DataDeviceManagerState,
    delegate_dispatch2, delegate_registry,
    dispatch2::Dispatch2,
    output::OutputState,
    reexports::protocols::wp::{
        fractional_scale::v1::client::{
            wp_fractional_scale_manager_v1::WpFractionalScaleManagerV1,
            wp_fractional_scale_v1::{self, WpFractionalScaleV1},
        },
        idle_inhibit::zv1::client::{
            zwp_idle_inhibit_manager_v1::ZwpIdleInhibitManagerV1,
            zwp_idle_inhibitor_v1::ZwpIdleInhibitorV1,
        },
        viewporter::client::{wp_viewport::WpViewport, wp_viewporter::WpViewporter},
    },
    registry::{ProvidesRegistryState, RegistryState},
    registry_handlers,
    seat::{
        SeatState,
        keyboard::Modifiers,
        pointer::{CursorIcon, ThemedPointer},
    },
    shell::{
        WaylandSurface,
        xdg::{
            XdgShell,
            window::{DecorationMode, Window, WindowConfigure, WindowDecorations, WindowHandler},
        },
    },
    shm::{Shm, ShmHandler},
};
use wayland_client::{
    Connection, Dispatch, EventQueue, Proxy, QueueHandle,
    backend::WaylandError,
    globals::{GlobalList, GlobalListContents, registry_queue_init},
    protocol::{
        wl_keyboard, wl_output,
        wl_registry::{self, WlRegistry},
        wl_subcompositor::WlSubcompositor,
        wl_surface::WlSurface,
        wl_touch,
    },
};

pub use clipboard::{Selection, SelectionState};
pub use event::{Event, PointerKind, TouchKind, WindowId};
pub use metrics::WindowSize;
use metrics::{SCALE_DENOM, dp_to_logical, initial_scale_120, user_factor};
use render::{Renderer, Target};
pub use subsurface::{SubPlacement, Subsurface};
pub use text_input::Editor;
pub use window::Placement;

/// A Wayland connection and the windows created on it.
pub struct Display {
    /// First field: dropping it joins the render thread before any window is destroyed.
    renderer: Renderer,
    recorder: PictureRecorder,
    /// Window and size of the frame between `begin_frame` and `present`.
    recording: Option<(WindowId, WindowSize)>,
    conn: Connection,
    queue: EventQueue<State>,
    state: State,
    /// Eventfd other threads signal after reading the socket (see `subsurface`).
    wake: Arc<OwnedFd>,
}

struct State {
    registry: RegistryState,
    seat: SeatState,
    output: OutputState,
    compositor: CompositorState,
    xdg: XdgShell,
    shm: Shm,
    /// Both present, or neither: fractional scaling needs the viewport to map the buffer.
    fractional: Option<(WpFractionalScaleManagerV1, WpViewporter)>,
    viewporter: Option<WpViewporter>,
    subcompositor: Option<WlSubcompositor>,
    idle_inhibit: Option<ZwpIdleInhibitManagerV1>,
    /// A window asked for an inhibitor without the global; logged once.
    idle_inhibit_missing_logged: bool,
    factor: f32,
    /// Indexed by [`WindowId`]; `None` once destroyed (ids are not reused).
    windows: Vec<Option<Win>>,
    events: VecDeque<Event>,
    keyboard: Option<wl_keyboard::WlKeyboard>,
    /// With its cursor surface, or cursor-shape device (`cursor`).
    pointer: Option<ThemedPointer>,
    /// What the cursor shows; set again on every pointer enter.
    cursor: cursor::Cursor,
    custom_cursor: Option<cursor::CustomCursor>,
    touch: Option<wl_touch::WlTouch>,
    key_focus: Option<WindowId>,
    modifiers: Modifiers,
    /// Active touch points: id, window, last position in px.
    touches: Vec<(i32, WindowId, f32, f32)>,
    /// Serial of the latest button, key or touch press: popup grabs and the selection need
    /// one.
    input_serial: u32,
    clipboard: clipboard::Clipboard,
    text_input: text_input::TextInput,
    activation: Option<ActivationState>,
    /// `XDG_ACTIVATION_TOKEN` from the launcher, for the first toplevel once it is mapped.
    startup_token: Option<String>,
}

struct Win {
    shell: window::Shell,
    /// The window this one is a dialog or popup of.
    parent: Option<WindowId>,
    /// Kept alive for `preferred_scale` events.
    fractional_scale: Option<WpFractionalScaleV1>,
    size: WindowSize,
    /// The compositor has named this surface's scale; until then `size` uses a guess.
    scale_known: bool,
    configured: bool,
    activated: bool,
    /// Last toplevel state: maximized, and floating (neither maximized, fullscreen nor tiled).
    maximized: bool,
    floating: bool,
    /// The output the surface entered last, if it is still on it.
    output: Option<wl_output::WlOutput>,
    /// Keeps the screen awake while the surface is visible (`idle`).
    idle_inhibitor: Option<ZwpIdleInhibitorV1>,
    /// A popup's surface insets around its content, px: left, top, right, bottom.
    insets: [u32; 4],
    /// A dialog's position in its parent, px. A popup's: its parent's position in the surface
    /// it attaches to (non-zero for a popup of a dialog).
    pos: (i32, i32),
    /// Its frames start from opaque black ([`Display::set_opaque`]).
    opaque: bool,
    /// It has transparent holes a subsurface below shows through: no opaque region.
    holes: bool,
}

/// User data for protocol objects whose events carry nothing we use.
struct NoEvents;

/// User data for a window's `wp_fractional_scale_v1`.
struct ScaleOf(WindowId);

/// Starts GPU renderer setup ahead of the first window, so it overlaps VM startup.
pub(crate) fn prewarm() {
    render::prewarm();
}

/// Whether the compositor takes GPU buffers, asked on a short-lived connection of its own, for
/// renderer setup before the display connects.
fn probe() -> io::Result<bool> {
    let conn = Connection::connect_to_env().map_err(io_err)?;
    let (globals, _) = registry_queue_init::<Probe>(&conn).map_err(io_err)?;
    Ok(takes_gpu_buffers(&globals))
}

/// [`probe`]'s event queue state: it reads the initial global list only.
struct Probe;

impl Dispatch<WlRegistry, GlobalListContents> for Probe {
    fn event(
        _: &mut Probe,
        _: &WlRegistry,
        _: wl_registry::Event,
        _: &GlobalListContents,
        _: &Connection,
        _: &QueueHandle<Probe>,
    ) {
    }
}

/// GPU buffers reach the compositor as dmabufs (or through legacy `wl_drm`). Without either,
/// a GPU backend can only present through a software rasterizer, if at all.
fn takes_gpu_buffers(globals: &GlobalList) -> bool {
    globals.contents().with_list(|list| {
        list.iter()
            .any(|g| g.interface == "zwp_linux_dmabuf_v1" || g.interface == "wl_drm")
    })
}

fn io_err(e: impl std::error::Error + Send + Sync + 'static) -> io::Error {
    io::Error::other(e)
}

impl Display {
    pub fn connect() -> io::Result<Display> {
        let conn = Connection::connect_to_env().map_err(io_err)?;
        let (globals, queue) = registry_queue_init::<State>(&conn).map_err(io_err)?;
        let qh = queue.handle();
        let viewporter: Option<WpViewporter> = globals.bind(&qh, 1..=1, NoEvents).ok();
        let fractional = viewporter.clone().and_then(|v| {
            let m: WpFractionalScaleManagerV1 = globals.bind(&qh, 1..=1, NoEvents).ok()?;
            Some((m, v))
        });
        let gpu_buffers = takes_gpu_buffers(&globals);
        let data_devices = DataDeviceManagerState::bind(&globals, &qh).ok();
        let state = State {
            registry: RegistryState::new(&globals),
            seat: SeatState::new(&globals, &qh),
            output: OutputState::new(&globals, &qh),
            compositor: CompositorState::bind(&globals, &qh).map_err(io_err)?,
            xdg: XdgShell::bind(&globals, &qh).map_err(io_err)?,
            shm: Shm::bind(&globals, &qh).map_err(io_err)?,
            fractional,
            viewporter,
            subcompositor: globals.bind(&qh, 1..=1, NoEvents).ok(),
            idle_inhibit: globals.bind(&qh, 1..=1, NoEvents).ok(),
            idle_inhibit_missing_logged: false,
            factor: user_factor(),
            windows: Vec::new(),
            events: VecDeque::with_capacity(64),
            keyboard: None,
            pointer: None,
            cursor: cursor::Cursor::Icon(CursorIcon::Default),
            custom_cursor: None,
            touch: None,
            key_focus: None,
            modifiers: Modifiers::default(),
            touches: Vec::with_capacity(10),
            input_serial: 0,
            clipboard: clipboard::Clipboard::new(data_devices, &conn),
            text_input: text_input::TextInput::new(globals.bind(&qh, 1..=1, ()).ok()),
            activation: ActivationState::bind(&globals, &qh).ok(),
            startup_token: std::env::var("XDG_ACTIVATION_TOKEN")
                .ok()
                .filter(|t| !t.is_empty()),
        };
        // SAFETY: plain syscall; the result is checked before it is owned.
        let wake = unsafe { libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK) };
        if wake < 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: `wake` is a fresh fd nothing else owns.
        let wake = Arc::new(unsafe { OwnedFd::from_raw_fd(wake) });
        let renderer = Renderer::spawn(&conn, state.shm.wl_shm(), &qh, gpu_buffers);
        Ok(Display {
            renderer,
            recorder: PictureRecorder::new(),
            recording: None,
            conn,
            queue,
            state,
            wake,
        })
    }

    /// Opens a toplevel of `size_dp`, at least `min_dp`, maximized if `maximized`. It becomes
    /// drawable after its first [`Event::Configure`].
    pub fn create_window(
        &mut self,
        title: &str,
        app_id: &str,
        size_dp: (u32, u32),
        min_dp: (u32, u32),
        maximized: bool,
    ) -> io::Result<WindowId> {
        let factor = self.state.factor;
        let logical = (
            dp_to_logical(size_dp.0, factor),
            dp_to_logical(size_dp.1, factor),
        );
        let min = (
            dp_to_logical(min_dp.0, factor),
            dp_to_logical(min_dp.1, factor),
        );
        let qh = self.queue.handle();
        let (surface, fractional_scale, viewport) = self.state.new_surface(&qh);
        let window = self
            .state
            .xdg
            .create_window(surface, WindowDecorations::RequestServer, &qh);
        window.set_title(title);
        window.set_app_id(app_id);
        window.set_min_size(Some(min));
        if maximized {
            window.set_maximized();
        }
        window.commit();
        let shell = window::Shell::Toplevel(window);
        let id = self.add(
            shell,
            None,
            fractional_scale,
            viewport,
            logical,
            SCALE_DENOM,
        );
        eprintln!(
            "I/droiduin: window {id}: toplevel app_id={app_id} title=\"{title}\" size={}x{} \
             min={}x{} logical{}",
            logical.0,
            logical.1,
            min.0,
            min.1,
            if maximized { " maximized" } else { "" }
        );
        Ok(id)
    }

    /// Sets an Activity toplevel's title; dialogs and popups have none.
    pub fn set_title(&mut self, id: WindowId, title: &str) -> io::Result<()> {
        match self.state.win(id).map(|w| &w.shell) {
            Some(window::Shell::Toplevel(window)) => {
                window.set_title(title);
                eprintln!("I/droiduin: window {id}: title \"{title}\"");
                Ok(())
            }
            _ => Err(io::Error::other("not a toplevel")),
        }
    }

    /// Registers a new window with the state and the render thread.
    fn add(
        &mut self,
        shell: window::Shell,
        parent: Option<WindowId>,
        fractional_scale: Option<WpFractionalScaleV1>,
        viewport: Option<WpViewport>,
        logical: (u32, u32),
        scale_120: u32,
    ) -> WindowId {
        let s = &mut self.state;
        let id = s.windows.len() as WindowId;
        self.renderer.add_window(Target {
            surface: shell.wl_surface().clone(),
            viewport,
        });
        s.windows.push(Some(Win {
            shell,
            parent,
            fractional_scale,
            size: WindowSize::new(logical.0, logical.1, scale_120, s.factor),
            scale_known: false,
            configured: false,
            activated: false,
            maximized: false,
            floating: false,
            output: None,
            idle_inhibitor: None,
            insets: [0; 4],
            pos: (0, 0),
            opaque: false,
            holes: false,
        }));
        id
    }

    /// The connection fd, for the caller's epoll set (readable = call [`Self::dispatch`]).
    pub fn fd(&self) -> BorrowedFd<'_> {
        let fd = self.conn.backend().poll_fd().as_raw_fd();
        // SAFETY: the socket is owned by the connection, which lives as long as `self`.
        unsafe { BorrowedFd::borrow_raw(fd) }
    }

    /// An eventfd that turns readable when another thread read the socket, possibly queueing
    /// events for this one: watch it with the connection fd, drain it with
    /// [`Self::drain_wake`], then [`Self::dispatch_pending`].
    pub fn wake_fd(&self) -> BorrowedFd<'_> {
        self.wake.as_fd()
    }

    /// Clears a [`Self::wake_fd`] signal.
    pub fn drain_wake(&self) {
        let mut buf = [0u8; 8];
        // SAFETY: an 8-byte read from our non-blocking eventfd into a local buffer.
        unsafe { libc::read(self.wake.as_raw_fd(), buf.as_mut_ptr().cast(), buf.len()) };
    }

    /// The connection, for clients of the same `wl_display` (the app's EGL).
    pub fn connection(&self) -> &Connection {
        &self.conn
    }

    /// Reads whatever the socket has without blocking and runs the handlers, queueing events.
    pub fn dispatch(&mut self) -> io::Result<()> {
        self.queue
            .dispatch_pending(&mut self.state)
            .map_err(io_err)?;
        if let Some(guard) = self.queue.prepare_read() {
            match guard.read() {
                Ok(_) => {}
                Err(WaylandError::Io(e)) if e.kind() == io::ErrorKind::WouldBlock => {}
                Err(e) => return Err(io_err(e)),
            }
        }
        self.queue
            .dispatch_pending(&mut self.state)
            .map_err(io_err)?;
        Ok(())
    }

    /// Sends queued requests. Call before the epoll wait.
    pub fn flush(&self) -> io::Result<()> {
        match self.conn.flush() {
            // ponytail: socket full; the next flush retries. Poll for EPOLLOUT if this shows up.
            Err(WaylandError::Io(e)) if e.kind() == io::ErrorKind::WouldBlock => Ok(()),
            r => r.map_err(io_err),
        }
    }

    pub fn next_event(&mut self) -> Option<Event> {
        self.state.events.pop_front()
    }

    pub fn size(&self, window: WindowId) -> Option<WindowSize> {
        self.state.win(window).map(|w| w.size)
    }

    /// A recording canvas for the window's next frame at its current pixel size. `None` until
    /// the first configure.
    pub fn begin_frame(&mut self, window: WindowId) -> io::Result<Option<&Canvas>> {
        let Some(w) = self.state.win(window) else {
            return Ok(None);
        };
        if !w.configured {
            return Ok(None);
        }
        let s = w.size;
        self.recording = Some((window, s));
        let bounds = Rect::from_iwh(s.width_px as i32, s.height_px as i32);
        Ok(Some(self.recorder.begin_recording(bounds, false)))
    }

    /// Hands a frame recorded elsewhere (the framework's display list) to the render thread,
    /// like [`Self::present`]. Fails, dropping `picture`, before the window's first configure.
    pub fn submit_picture(
        &mut self,
        window: WindowId,
        picture: Picture,
        damage: &[[i32; 4]],
    ) -> io::Result<()> {
        match self.state.win(window) {
            Some(w) if w.configured => self.renderer.submit(window, picture, w.size, damage),
            _ => Err(io::Error::other("window not configured")),
        }
    }

    /// Runs the handlers for events already read (by any thread), without reading the socket.
    /// Call before sleeping: another thread's read may have queued events without the fd
    /// staying readable.
    pub fn dispatch_pending(&mut self) -> io::Result<()> {
        self.queue
            .dispatch_pending(&mut self.state)
            .map(drop)
            .map_err(io_err)
    }

    /// Logs render-thread frame timings since the last call (stderr).
    pub fn log_render_stats(&self) {
        let s = self.renderer.take_stats();
        let ms = |d: std::time::Duration| d.as_secs_f64() * 1e3;
        eprintln!(
            "I/droiduin: render thread: {} frames, replay+present avg {:.3} ms, max {:.3} ms, \
             first frame {:.1} ms after connect",
            s.frames,
            ms(s.total) / s.frames.max(1) as f64,
            ms(s.max),
            s.first_frame.map_or(f64::NAN, ms)
        );
    }

    /// A handle for reading the selection from any thread.
    pub fn selection(&self) -> Selection {
        self.state.clipboard.selection()
    }

    /// Makes `text` (and `html`) the selection, as of the latest input press. Fails without
    /// a seat or `wl_data_device_manager`.
    pub fn set_selection(&mut self, text: String, html: Option<String>) -> io::Result<()> {
        let qh = self.queue.handle();
        let s = &mut self.state;
        s.clipboard.set(&qh, s.input_serial, text, html)
    }

    /// Withdraws the selection if this process owns it.
    pub fn clear_selection(&mut self) {
        let s = &mut self.state;
        s.clipboard.clear(s.input_serial);
    }

    /// Makes window `id` opaque, or translucent again (the default): an opaque window's frames
    /// start from opaque black instead of transparent, and unless it has `holes` (transparent
    /// ones a subsurface below shows through) its whole surface is its opaque region, so the
    /// compositor skips what is behind it. Takes effect with the next frame.
    pub fn set_opaque(&mut self, id: WindowId, opaque: bool, holes: bool) -> io::Result<()> {
        let w = self
            .state
            .win_mut(id)
            .ok_or_else(|| io::Error::other("no such window"))?;
        if (w.opaque, w.holes) == (opaque, holes) {
            return Ok(());
        }
        if w.opaque != opaque {
            self.renderer.set_opaque(id, opaque);
        }
        (w.opaque, w.holes) = (opaque, holes);
        self.state.apply_opaque_region(id);
        eprintln!(
            "I/droiduin: window {id}: {}{}",
            if opaque { "opaque" } else { "translucent" },
            if holes { " with holes" } else { "" }
        );
        Ok(())
    }

    /// Hands the frame from [`Self::begin_frame`] to the render thread with `damage` (px rects
    /// `[x, y, w, h]`, empty = everything). The render thread presents it and requests the next
    /// [`Event::Frame`]. Never blocks: an unstarted earlier frame is replaced.
    pub fn present(&mut self, window: WindowId, damage: &[[i32; 4]]) -> io::Result<()> {
        let Some((id, size)) = self.recording.take() else {
            return Err(io::Error::other("present without begin_frame"));
        };
        let picture = self.recorder.finish_recording_as_picture(None);
        if id != window {
            return Err(io::Error::other("present for a different window"));
        }
        let picture = picture.ok_or_else(|| io::Error::other("empty recording"))?;
        self.renderer.submit(window, picture, size, damage)
    }
}

impl State {
    fn win(&self, id: WindowId) -> Option<&Win> {
        self.windows.get(id as usize)?.as_ref()
    }

    fn win_mut(&mut self, id: WindowId) -> Option<&mut Win> {
        self.windows.get_mut(id as usize)?.as_mut()
    }

    fn window_of(&self, surface: &WlSurface) -> Option<WindowId> {
        self.windows
            .iter()
            .position(|w| w.as_ref().is_some_and(|w| w.shell.wl_surface() == surface))
            .map(|i| i as WindowId)
    }

    /// A surface with its fractional-scale and viewport objects (when the compositor has them).
    fn new_surface(
        &self,
        qh: &QueueHandle<State>,
    ) -> (WlSurface, Option<WpFractionalScaleV1>, Option<WpViewport>) {
        let id = self.windows.len() as WindowId;
        let surface = self.compositor.create_surface(qh);
        match &self.fractional {
            Some((manager, viewporter)) => {
                let scale = manager.get_fractional_scale(&surface, qh, ScaleOf(id));
                let viewport = viewporter.get_viewport(&surface, qh, NoEvents);
                (surface, Some(scale), Some(viewport))
            }
            None => (surface, None, None),
        }
    }

    /// Applies a scale the compositor named for the window's surface, and to its dialogs,
    /// which follow their parent.
    fn set_scale(&mut self, id: WindowId, scale_120: u32) {
        let Some(w) = self.win_mut(id) else {
            return;
        };
        w.scale_known = true;
        let s = w.size;
        if s.scale_120 == scale_120 {
            return;
        }
        self.resize(id, (s.width_logical, s.height_logical), scale_120);
        for child in 0..self.windows.len() as WindowId {
            if self.win(child).is_some_and(|c| {
                c.parent == Some(id) && matches!(c.shell, window::Shell::Dialog { .. })
            }) {
                self.set_scale(child, scale_120);
            }
        }
    }

    /// Sets window `id`'s opaque region: its whole surface while it is opaque without holes,
    /// else none.
    /// Pending state: it lands with the render thread's next commit.
    fn apply_opaque_region(&self, id: WindowId) {
        let Some(w) = self.win(id) else {
            return;
        };
        let surface = w.shell.wl_surface();
        match Region::new(&self.compositor) {
            Ok(region) if w.opaque && !w.holes => {
                let s = w.size;
                region.add(0, 0, s.width_logical as i32, s.height_logical as i32);
                surface.set_opaque_region(Some(region.wl_region()));
            }
            _ => surface.set_opaque_region(None),
        }
    }

    /// Recomputes the window's size after a configure or scale change.
    fn resize(&mut self, id: WindowId, logical: (u32, u32), scale_120: u32) {
        let factor = self.factor;
        let Some(w) = self.win_mut(id) else {
            return;
        };
        let size = WindowSize::new(logical.0, logical.1, scale_120, factor);
        let region_changed = w.opaque
            && !w.holes
            && (size.width_logical, size.height_logical)
                != (w.size.width_logical, w.size.height_logical);
        w.size = size;
        if w.configured {
            let event = Event::Configure {
                window: id,
                size: w.size,
                activated: w.activated,
                maximized: w.maximized,
                floating: w.floating,
            };
            self.events.push_back(event);
        }
        if region_changed {
            self.apply_opaque_region(id);
        }
    }
}

impl CompositorHandler for State {
    fn scale_factor_changed(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        surface: &WlSurface,
        factor: i32,
    ) {
        if self.fractional.is_some() {
            return;
        }
        if let Some(id) = self.window_of(surface) {
            self.set_scale(id, factor.max(1) as u32 * SCALE_DENOM);
        }
    }

    fn transform_changed(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlSurface,
        _: wl_output::Transform,
    ) {
    }

    fn frame(&mut self, _: &Connection, _: &QueueHandle<Self>, surface: &WlSurface, time: u32) {
        if let Some(window) = self.window_of(surface) {
            self.activate_at_startup(window);
            self.events.push_back(Event::Frame {
                window,
                time_ms: time,
            });
        }
    }

    fn surface_enter(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        surface: &WlSurface,
        output: &wl_output::WlOutput,
    ) {
        if let Some(id) = self.window_of(surface)
            && let Some(w) = self.win_mut(id)
        {
            w.output = Some(output.clone());
            self.events.push_back(Event::Outputs);
        }
    }

    fn surface_leave(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        surface: &WlSurface,
        output: &wl_output::WlOutput,
    ) {
        if let Some(id) = self.window_of(surface)
            && let Some(w) = self.win_mut(id)
            && w.output.as_ref() == Some(output)
        {
            w.output = None;
        }
    }
}

impl WindowHandler for State {
    fn request_close(&mut self, _: &Connection, _: &QueueHandle<Self>, window: &Window) {
        if let Some(window) = self.window_of(window.wl_surface()) {
            self.events.push_back(Event::Close { window });
        }
    }

    fn configure(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        window: &Window,
        configure: WindowConfigure,
        _: u32,
    ) {
        let Some(id) = self.window_of(window.wl_surface()) else {
            return;
        };
        let Some(w) = self.win(id) else {
            return;
        };
        let guess = (!w.scale_known).then(|| {
            let output = &self.output;
            initial_scale_120(
                output
                    .outputs()
                    .filter_map(|o| output.info(&o))
                    .map(|i| i.scale_factor),
            )
        });
        let Some(w) = self.win_mut(id) else {
            return;
        };
        let s = w.size;
        let logical = (
            configure.new_size.0.map_or(s.width_logical, |v| v.get()),
            configure.new_size.1.map_or(s.height_logical, |v| v.get()),
        );
        if !w.configured {
            let mode = match configure.decoration_mode {
                DecorationMode::Server => "server",
                DecorationMode::Client => "client (none drawn)",
            };
            eprintln!("I/droiduin: window {id}: decorations {mode}");
        }
        w.configured = true;
        w.activated = configure.is_activated();
        w.maximized = configure.is_maximized();
        w.floating = !(w.maximized || configure.is_fullscreen() || configure.is_tiled());
        self.resize(id, logical, guess.unwrap_or(s.scale_120));
    }
}

impl Dispatch2<WpFractionalScaleV1, State> for ScaleOf {
    fn event(
        &self,
        state: &mut State,
        _: &WpFractionalScaleV1,
        event: wp_fractional_scale_v1::Event,
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
        if let wp_fractional_scale_v1::Event::PreferredScale { scale } = event {
            state.set_scale(self.0, scale);
        }
    }
}

impl<I: Proxy> Dispatch2<I, State> for NoEvents {
    fn event(&self, _: &mut State, _: &I, _: I::Event, _: &Connection, _: &QueueHandle<State>) {}
}

impl ShmHandler for State {
    fn shm_state(&mut self) -> &mut Shm {
        &mut self.shm
    }
}

impl ProvidesRegistryState for State {
    fn registry(&mut self) -> &mut RegistryState {
        &mut self.registry
    }
    registry_handlers![OutputState, SeatState];
}

delegate_registry!(State);
delegate_dispatch2!(State);
