//! Toplevel windows' shell objects (`xdg_surface`, `xdg_toplevel`, and their
//! `zxdg_toplevel_decoration_v1`), on an event queue of their own that any thread may
//! dispatch: the main thread, and the "not responding" watchdog (`hang`), which must see a
//! close the compositor asks for (`xdg_toplevel.close`: Alt+F4, a taskbar's Close) while the
//! main thread hangs, as it sees a click on the title bar's Close on its own pointer.
//!
//! Dispatching only records: whichever thread dispatches, each event is kept, in order, for
//! the main thread ([`Toplevels::take`]), which acks a configure and applies it back to back,
//! as smithay-client-toolkit's windows did on the main queue (no commit can come between
//! them); of a toplevel's configures read together, only the newest. The watchdog leaves
//! what it dispatched for the main thread, wakes it, and acts on the closes among them
//! ([`Toplevels::closes`]). Popups stay on the main queue.
//!
//! `xdg_wm_base` (with the decoration manager, both bound by [`Toplevels::bind_shell`]) is on
//! this queue too, but its pings are only recorded: the main thread answers them
//! ([`Toplevels::take`]), and the watchdog only while the app starts (`reader::Stall::
//! answers_pings`), so that a slow cold start behind the starting window doesn't look hung to
//! the compositor (GNOME's "not responding" dialog) while a hang afterwards still does: a
//! compositor's own check must see the main thread.
//!
//! Events of one window on two queues: `wl_surface` events (scale, outputs) and input stay on
//! the main queue, which the main thread dispatches first; a configure read with them applies
//! after them.
//!
//! Spec: xdg-shell (`xdg_surface.configure`/`ack_configure`, `xdg_toplevel.configure`,
//! `close`, `configure_bounds`, `wm_capabilities`, `xdg_wm_base.ping`), xdg-decoration-unstable-v1.

use std::{
    convert::TryFrom,
    io,
    num::NonZeroU32,
    os::fd::OwnedFd,
    sync::{Arc, Mutex, MutexGuard},
};

use smithay_client_toolkit::{
    globals::{GlobalData, ProvidesBoundGlobal},
    reexports::{
        csd_frame::{WindowManagerCapabilities, WindowState},
        protocols::xdg::{
            decoration::zv1::client::{
                zxdg_decoration_manager_v1::{self, ZxdgDecorationManagerV1},
                zxdg_toplevel_decoration_v1::{self, Mode, ZxdgToplevelDecorationV1},
            },
            dialog::v1::client::xdg_wm_dialog_v1::{self, XdgWmDialogV1},
            shell::client::{
                xdg_surface::{self, XdgSurface},
                xdg_toplevel::{self, ResizeEdge, XdgToplevel},
                xdg_wm_base::{self, XdgWmBase},
            },
        },
    },
    shell::{
        WaylandSurface,
        xdg::{
            XdgShell, XdgShellSurface,
            window::{DecorationMode, WindowConfigure},
        },
    },
};
use wayland_client::{
    Connection, Dispatch, DispatchError, EventQueue, Proxy, QueueHandle, WEnum,
    globals::{BindError, GlobalList},
    protocol::{wl_seat::WlSeat, wl_surface::WlSurface},
};

use super::reader;

/// A toplevel's shell objects; destroyed (with its `wl_surface`) when the last clone goes.
#[derive(Clone)]
pub(super) struct Toplevel(Arc<Objects>);

struct Objects {
    toplevel: XdgToplevel,
    decoration: Option<ZxdgToplevelDecorationV1>,
    /// Destroys the `xdg_surface`, then the `wl_surface`, when dropped.
    shell: XdgShellSurface,
}

impl Drop for Objects {
    fn drop(&mut self) {
        // The decoration goes before its toplevel, the role before the xdg_surface.
        if let Some(d) = &self.decoration {
            d.destroy();
        }
        self.toplevel.destroy();
    }
}

impl Toplevel {
    pub(super) fn set_title(&self, title: &str) {
        self.0.toplevel.set_title(title.to_owned());
    }

    pub(super) fn set_app_id(&self, app_id: &str) {
        self.0.toplevel.set_app_id(app_id.to_owned());
    }

    pub(super) fn set_maximized(&self) {
        self.0.toplevel.set_maximized();
    }

    /// Fullscreen on the output the compositor picks.
    pub(super) fn set_fullscreen(&self) {
        self.0.toplevel.set_fullscreen(None);
    }

    pub(super) fn unset_maximized(&self) {
        self.0.toplevel.unset_maximized();
    }

    pub(super) fn set_minimized(&self) {
        self.0.toplevel.set_minimized();
    }

    /// Minimum size (logical, window geometry); `None` is none.
    pub(super) fn set_min_size(&self, size: Option<(u32, u32)>) {
        let (w, h) = size.unwrap_or_default();
        self.0.toplevel.set_min_size(w as i32, h as i32);
    }

    /// Maximum size (logical, window geometry); `None` is none.
    pub(super) fn set_max_size(&self, size: Option<(u32, u32)>) {
        let (w, h) = size.unwrap_or_default();
        self.0.toplevel.set_max_size(w as i32, h as i32);
    }

    /// Starts the compositor's interactive move, for the press `serial`.
    pub(super) fn move_(&self, seat: &WlSeat, serial: u32) {
        self.0.toplevel._move(seat, serial);
    }

    /// Starts the compositor's interactive resize from `edge`, for the press `serial`.
    pub(super) fn resize(&self, seat: &WlSeat, serial: u32, edge: ResizeEdge) {
        self.0.toplevel.resize(seat, serial, edge);
    }

    /// Acks the configure `serial` ([`ToplevelEvent::Configure`]).
    pub(super) fn ack(&self, serial: u32) {
        self.0.shell.xdg_surface().ack_configure(serial);
    }

    pub(super) fn xdg_toplevel(&self) -> &XdgToplevel {
        &self.0.toplevel
    }

    pub(super) fn show_window_menu(&self, seat: &WlSeat, serial: u32, (x, y): (i32, i32)) {
        self.0.toplevel.show_window_menu(seat, serial, x, y);
    }
}

impl WaylandSurface for Toplevel {
    fn wl_surface(&self) -> &WlSurface {
        self.0.shell.wl_surface()
    }
}

impl smithay_client_toolkit::shell::xdg::XdgSurface for Toplevel {
    fn xdg_surface(&self) -> &XdgSurface {
        self.0.shell.xdg_surface()
    }
}

impl PartialEq for Toplevel {
    fn eq(&self, other: &Self) -> bool {
        Arc::ptr_eq(&self.0, &other.0)
    }
}

/// What a toplevel's shell objects reported, in order.
pub(super) enum ToplevelEvent {
    /// `xdg_surface.configure`, with the toplevel state that came before it; to be acked
    /// with `serial` ([`Toplevel::ack`]) when applied.
    Configure {
        surface: WlSurface,
        serial: u32,
        configure: WindowConfigure,
    },
    /// `xdg_toplevel.close`.
    Close(WlSurface),
}

/// The toplevels' event queue, shared by the threads that dispatch it.
pub(super) struct Toplevels {
    queue: Mutex<Queue>,
    qh: QueueHandle<Inbox>,
    /// The main thread's wake eventfd.
    wake: Arc<OwnedFd>,
}

struct Queue {
    events: EventQueue<Inbox>,
    inbox: Inbox,
}

/// The dispatch target: events recorded for the main thread, and pings not answered yet.
#[derive(Default)]
struct Inbox(Vec<ToplevelEvent>, Vec<(XdgWmBase, u32)>);

impl Inbox {
    fn pong(&mut self) {
        for (wm_base, serial) in self.1.drain(..) {
            wm_base.pong(serial);
        }
    }
}

/// Each object's user data: its toplevel's surface and the state its configures build up.
struct Pending {
    surface: WlSurface,
    configure: Mutex<WindowConfigure>,
}

impl Pending {
    fn configure(&self) -> MutexGuard<'_, WindowConfigure> {
        self.configure.lock().unwrap_or_else(|e| e.into_inner())
    }
}

impl Toplevels {
    /// `wake` is the main thread's wake eventfd, signalled when another thread leaves events
    /// for it.
    pub(super) fn new(conn: &Connection, wake: Arc<OwnedFd>) -> Toplevels {
        let events = conn.new_event_queue();
        Toplevels {
            qh: events.handle(),
            queue: Mutex::new(Queue {
                events,
                inbox: Inbox::default(),
            }),
            wake,
        }
    }

    /// Binds `xdg_wm_base` (and the decoration manager) on this queue.
    pub(super) fn bind_shell(&self, globals: &GlobalList) -> Result<XdgShell, BindError> {
        XdgShell::bind(globals, &self.qh)
    }

    fn lock(&self) -> MutexGuard<'_, Queue> {
        self.queue.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Gives `surface` the toplevel role, with a decoration object asking for `decoration`
    /// when the compositor has the manager (`None`: no decoration object).
    pub(super) fn create(
        &self,
        xdg: &XdgShell,
        surface: WlSurface,
        decoration: Option<DecorationMode>,
    ) -> io::Result<Toplevel> {
        let data = Arc::new(Pending {
            surface: surface.clone(),
            configure: Mutex::new(WindowConfigure::default()),
        });
        let shell =
            XdgShellSurface::new(xdg, &self.qh, surface, data.clone()).map_err(io::Error::other)?;
        let toplevel = shell.xdg_surface().get_toplevel(&self.qh, data.clone());
        let manager: Option<ZxdgDecorationManagerV1> =
            ProvidesBoundGlobal::<ZxdgDecorationManagerV1, 1>::bound_global(xdg).ok();
        let decoration = decoration.zip(manager).map(|(mode, manager)| {
            let d = manager.get_toplevel_decoration(&toplevel, &self.qh, data);
            d.set_mode(match mode {
                DecorationMode::Client => Mode::ClientSide,
                DecorationMode::Server => Mode::ServerSide,
            });
            d
        });
        Ok(Toplevel(Arc::new(Objects {
            toplevel,
            decoration,
            shell,
        })))
    }

    /// The main thread: everything the toplevels reported since the last call, in order,
    /// less each configure a later one of the same toplevel supersedes ([`keep_latest`]).
    /// Answers the compositor's pings.
    pub(super) fn take(&self) -> Result<Vec<ToplevelEvent>, DispatchError> {
        let mut q = self.lock();
        let Queue { events, inbox } = &mut *q;
        events.dispatch_pending(inbox)?;
        inbox.pong();
        let mut taken = std::mem::take(&mut inbox.0);
        keep_latest(&mut taken, |e| match e {
            ToplevelEvent::Configure { surface, .. } => Some(surface.id()),
            ToplevelEvent::Close(_) => None,
        });
        Ok(taken)
    }

    /// Another thread (the watchdog), after a read: dispatches what was read and leaves it
    /// for the main thread, waking it when there is any. Returns the surfaces of toplevels the
    /// compositor asked to close meanwhile. Answers the pings read so far with `pong` (the app
    /// is starting). A dispatch error is the main thread's to report.
    pub(super) fn closes(&self, pong: bool) -> Vec<WlSurface> {
        let mut q = self.lock();
        let Queue { events, inbox } = &mut *q;
        let before = inbox.0.len();
        if events.dispatch_pending(inbox).is_err() {
            reader::signal(&*self.wake);
            return Vec::new();
        }
        if pong {
            inbox.pong();
        }
        let new = &inbox.0[before..];
        if new.is_empty() {
            return Vec::new();
        }
        reader::signal(&*self.wake);
        new.iter()
            .filter_map(|e| match e {
                ToplevelEvent::Close(s) => Some(s.clone()),
                ToplevelEvent::Configure { .. } => None,
            })
            .collect()
    }
}

impl Dispatch<XdgSurface, Arc<Pending>> for Inbox {
    fn event(
        inbox: &mut Self,
        _: &XdgSurface,
        event: xdg_surface::Event,
        data: &Arc<Pending>,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = event {
            inbox.0.push(ToplevelEvent::Configure {
                surface: data.surface.clone(),
                serial,
                configure: data.configure().clone(),
            });
        }
    }
}

impl Dispatch<XdgToplevel, Arc<Pending>> for Inbox {
    fn event(
        inbox: &mut Self,
        _: &XdgToplevel,
        event: xdg_toplevel::Event,
        data: &Arc<Pending>,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match event {
            xdg_toplevel::Event::Configure {
                width,
                height,
                states,
            } => {
                // Negative sizes are the compositor's mistake: no size, as 0 is.
                let size = |v: i32| u32::try_from(v).ok().and_then(NonZeroU32::new);
                let mut c = data.configure();
                c.new_size = (size(width), size(height));
                c.state = window_state(&states);
            }
            xdg_toplevel::Event::Close => inbox.0.push(ToplevelEvent::Close(data.surface.clone())),
            xdg_toplevel::Event::ConfigureBounds { width, height } => {
                data.configure().suggested_bounds =
                    (width != 0 || height != 0).then_some((width as u32, height as u32));
            }
            xdg_toplevel::Event::WmCapabilities { capabilities } => {
                data.configure().capabilities = wm_capabilities(&capabilities);
            }
            _ => {}
        }
    }
}

impl Dispatch<ZxdgToplevelDecorationV1, Arc<Pending>> for Inbox {
    fn event(
        _: &mut Self,
        _: &ZxdgToplevelDecorationV1,
        event: zxdg_toplevel_decoration_v1::Event,
        data: &Arc<Pending>,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let zxdg_toplevel_decoration_v1::Event::Configure {
            mode: WEnum::Value(mode),
        } = event
        {
            data.configure().decoration_mode = match mode {
                Mode::ServerSide => DecorationMode::Server,
                _ => DecorationMode::Client,
            };
        }
    }
}

impl Dispatch<XdgWmBase, GlobalData> for Inbox {
    fn event(
        inbox: &mut Self,
        wm_base: &XdgWmBase,
        event: xdg_wm_base::Event,
        _: &GlobalData,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = event {
            inbox.1.push((wm_base.clone(), serial));
        }
    }
}

impl Dispatch<ZxdgDecorationManagerV1, GlobalData> for Inbox {
    fn event(
        _: &mut Self,
        _: &ZxdgDecorationManagerV1,
        _: zxdg_decoration_manager_v1::Event,
        _: &GlobalData,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<XdgWmDialogV1, GlobalData> for Inbox {
    fn event(
        _: &mut Self,
        _: &XdgWmDialogV1,
        _: xdg_wm_dialog_v1::Event,
        _: &GlobalData,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }
}

/// The `u32` values of a wl_array (native endian).
fn array_values(array: &[u8]) -> impl Iterator<Item = u32> + '_ {
    array
        .as_chunks::<4>()
        .0
        .iter()
        .map(|c| u32::from_ne_bytes(*c))
}

/// `xdg_toplevel.configure`'s states; unknown ones are left out.
fn window_state(states: &[u8]) -> WindowState {
    use xdg_toplevel::State as S;
    array_values(states)
        .filter_map(|v| S::try_from(v).ok())
        .fold(WindowState::empty(), |acc, s| {
            acc | match s {
                S::Maximized => WindowState::MAXIMIZED,
                S::Fullscreen => WindowState::FULLSCREEN,
                S::Resizing => WindowState::RESIZING,
                S::Activated => WindowState::ACTIVATED,
                S::TiledLeft => WindowState::TILED_LEFT,
                S::TiledRight => WindowState::TILED_RIGHT,
                S::TiledTop => WindowState::TILED_TOP,
                S::TiledBottom => WindowState::TILED_BOTTOM,
                S::Suspended => WindowState::SUSPENDED,
                _ => WindowState::empty(),
            }
        })
}

/// Keeps, of the items sharing a key, only the last; items without a key all stay. Order is
/// kept.
///
/// Configures read together are acked and applied as one, the newest: each carries the
/// toplevel's whole state so far, and xdg-shell lets a client skip acking older ones. Acking
/// each in turn trips Hyprland (0.56): an ack of an older serial, once newer sizes are
/// queued under one later serial, drops all but the first of them (`CWindow::onAck` erases
/// with a predicate that reads an iterator into the vector being compacted), so the ack of
/// the later serial records a stale size and the compositor crops the window to it.
fn keep_latest<T, K: PartialEq>(items: &mut Vec<T>, key: impl Fn(&T) -> Option<K>) {
    let keys: Vec<Option<K>> = items.iter().map(key).collect();
    let mut i = 0;
    items.retain(|_| {
        let later = &keys[i + 1..];
        let keep = keys[i]
            .as_ref()
            .is_none_or(|k| !later.iter().any(|l| l.as_ref() == Some(k)));
        i += 1;
        keep
    });
}

/// `xdg_toplevel.wm_capabilities`; unknown ones are left out.
fn wm_capabilities(caps: &[u8]) -> WindowManagerCapabilities {
    use xdg_toplevel::WmCapabilities as C;
    array_values(caps).filter_map(|v| C::try_from(v).ok()).fold(
        WindowManagerCapabilities::empty(),
        |acc, c| {
            acc | match c {
                C::WindowMenu => WindowManagerCapabilities::WINDOW_MENU,
                C::Maximize => WindowManagerCapabilities::MAXIMIZE,
                C::Fullscreen => WindowManagerCapabilities::FULLSCREEN,
                C::Minimize => WindowManagerCapabilities::MINIMIZE,
                _ => WindowManagerCapabilities::empty(),
            }
        },
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_latest_configure_of_each_toplevel_is_kept() {
        // (toplevel, serial); `None`: a close, which always stays.
        let mut events = vec![
            (Some(1), 14),
            (Some(2), 15),
            (None, 0),
            (Some(1), 16),
            (Some(2), 17),
            (Some(1), 18),
        ];
        keep_latest(&mut events, |e| e.0);
        assert_eq!(events, [(None, 0), (Some(2), 17), (Some(1), 18)]);
    }

    fn array(values: &[u32]) -> Vec<u8> {
        values.iter().flat_map(|v| v.to_ne_bytes()).collect()
    }

    #[test]
    fn states_and_capabilities_decode_and_skip_unknown_values() {
        let states = array(&[1, 4, 9, 999]); // maximized, activated, suspended, unknown
        assert_eq!(
            window_state(&states),
            WindowState::MAXIMIZED | WindowState::ACTIVATED | WindowState::SUSPENDED
        );
        assert_eq!(
            window_state(&[1, 0, 0]),
            WindowState::empty(),
            "partial value"
        );
        let caps = array(&[1, 4, 77]); // window menu, minimize, unknown
        assert_eq!(
            wm_capabilities(&caps),
            WindowManagerCapabilities::WINDOW_MENU | WindowManagerCapabilities::MINIMIZE
        );
    }
}
