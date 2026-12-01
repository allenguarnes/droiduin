//! Wayland sockets with a security context (`wp_security_context_v1`): the compositor knows
//! connections on one come from a sandbox and withholds its privileged globals from them. KWin, for one, offers every ordinary
//! client input injection (`org_kde_kwin_fake_input`), screen capture
//! (`zkde_screencast_unstable_v1`), clipboard reads at any time (`ext_data_control_manager_v1`)
//! and the other windows (`org_kde_plasma_window_management`); a sandboxed client gets none
//! (Flatpak uses the same protocol).
//!
//! Every display connection an app gets is one: `droiduin run` makes a socket in the per-run
//! dir before entering the sandbox and keeps the context's close descriptor open while the
//! app runs (the app's `WAYLAND_DISPLAY` names it, and the desktop's own socket stays out of
//! the view), and the broker keeps one per package and display for the connections it hands
//! to an app started without a display. Where the compositor lacks the protocol (cage, older
//! GNOME, which offers no privileged globals to begin with) the app gets the desktop's
//! socket, as before; where it has it but making the context fails (or the compositor
//! doesn't answer within [`TIMEOUT`]), the app gets no display at all, never the desktop's
//! socket.
//!
//! Spec: staging/security-context/security-context-v1.xml.

use std::{
    io,
    os::{
        fd::{AsFd as _, AsRawFd as _, FromRawFd as _, OwnedFd},
        unix::net::{UnixListener, UnixStream},
    },
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use wayland_client::{
    Connection, Dispatch, EventQueue, Proxy, QueueHandle, delegate_noop,
    protocol::{wl_callback::WlCallback, wl_registry::WlRegistry},
};
use wayland_protocols::wp::security_context::v1::client::{
    wp_security_context_manager_v1::WpSecurityContextManagerV1,
    wp_security_context_v1::WpSecurityContextV1,
};

/// The engine name the compositor is told.
const ENGINE: &str = "Droiduin";

/// How long the compositor has to answer each round trip: a caller (the broker's one
/// thread) never waits on it for good, yet a desktop under heavy load (a build running) gets
/// time to answer; at 1 s apps sometimes opened with no display.
pub const TIMEOUT: Duration = Duration::from_secs(3);

/// A security context's socket, listened on by the compositor while this is alive.
pub struct Context {
    pub socket: PathBuf,
    /// The write end of the context's close pipe: the compositor stops listening when it is
    /// closed.
    _close: OwnedFd,
}

/// The registry's globals of the manager's interface, and whether a round trip is done.
#[derive(Default)]
struct State {
    manager: Option<u32>,
    done: bool,
}

impl Dispatch<WlRegistry, ()> for State {
    fn event(
        state: &mut State,
        _: &WlRegistry,
        event: <WlRegistry as Proxy>::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
        if let wayland_client::protocol::wl_registry::Event::Global {
            name, interface, ..
        } = event
            && interface == WpSecurityContextManagerV1::interface().name
        {
            state.manager = Some(name);
        }
    }
}

impl Dispatch<WlCallback, ()> for State {
    fn event(
        state: &mut State,
        _: &WlCallback,
        _: <WlCallback as Proxy>::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
        state.done = true;
    }
}

delegate_noop!(State: ignore WpSecurityContextManagerV1);
delegate_noop!(State: ignore WpSecurityContextV1);

/// Makes `socket` (a new path) a security-context socket of the compositor at `display` for
/// the app whose desktop id is `app_id`, instance `instance`. `None` when the compositor has
/// no `wp_security_context_manager_v1`; an error when making it failed or the compositor
/// didn't answer within [`TIMEOUT`].
pub fn restrict(
    display: &Path,
    socket: &Path,
    app_id: &str,
    instance: &str,
) -> io::Result<Option<Context>> {
    let conn = Connection::from_socket(UnixStream::connect(display)?).map_err(io::Error::other)?;
    let mut queue = conn.new_event_queue();
    let qh = queue.handle();
    let mut state = State::default();
    let registry = conn.display().get_registry(&qh, ());
    roundtrip(&conn, &mut queue, &mut state)?;
    let Some(name) = state.manager else {
        return Ok(None);
    };
    let manager: WpSecurityContextManagerV1 = registry.bind(name, 1, &qh, ());
    let listener = UnixListener::bind(socket)?;
    let mut fds = [0; 2];
    // SAFETY: pipe2(2) into a two-int array.
    if unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) } != 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: two new descriptors nothing else owns.
    let (read, write) = unsafe { (OwnedFd::from_raw_fd(fds[0]), OwnedFd::from_raw_fd(fds[1])) };
    let context = manager.create_listener(listener.as_fd(), read.as_fd(), &qh, ());
    context.set_sandbox_engine(ENGINE.to_owned());
    context.set_app_id(app_id.to_owned());
    context.set_instance_id(instance.to_owned());
    context.commit();
    context.destroy();
    manager.destroy();
    // Any protocol error (a nested context, a refused id) surfaces here.
    roundtrip(&conn, &mut queue, &mut state)?;
    Ok(Some(Context {
        socket: socket.to_owned(),
        _close: write,
    }))
}

/// A `wl_display.sync` round trip, waiting at most [`TIMEOUT`] for the compositor.
fn roundtrip(
    conn: &Connection,
    queue: &mut EventQueue<State>,
    state: &mut State,
) -> io::Result<()> {
    let deadline = Instant::now() + TIMEOUT;
    state.done = false;
    conn.display().sync(&queue.handle(), ());
    loop {
        queue.dispatch_pending(state).map_err(io::Error::other)?;
        if state.done {
            return Ok(());
        }
        conn.flush().map_err(io::Error::other)?;
        let Some(guard) = queue.prepare_read() else {
            continue;
        };
        let left = deadline.saturating_duration_since(Instant::now());
        let mut fd = libc::pollfd {
            fd: guard.connection_fd().as_raw_fd(),
            events: libc::POLLIN,
            revents: 0,
        };
        // SAFETY: poll(2) on one live pollfd.
        let ready = unsafe { libc::poll(&mut fd, 1, left.as_millis() as libc::c_int) };
        if ready == 0 {
            return Err(io::Error::new(
                io::ErrorKind::TimedOut,
                "the compositor did not answer",
            ));
        }
        if ready < 0 {
            let e = io::Error::last_os_error();
            if e.kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return Err(e);
        }
        match guard.read() {
            Ok(_) => {}
            Err(wayland_client::backend::WaylandError::Io(e))
                if e.kind() == io::ErrorKind::WouldBlock => {}
            Err(e) => return Err(io::Error::other(e)),
        }
    }
}
