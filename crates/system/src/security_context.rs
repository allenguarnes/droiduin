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
//! socket, as before.
//!
//! Spec: staging/security-context/security-context-v1.xml.

use std::{
    io,
    os::{
        fd::{AsFd as _, FromRawFd as _, OwnedFd},
        unix::net::{UnixListener, UnixStream},
    },
    path::{Path, PathBuf},
};

use wayland_client::{
    Connection, Dispatch, Proxy, QueueHandle, delegate_noop,
    globals::{GlobalListContents, registry_queue_init},
    protocol::wl_registry::WlRegistry,
};
use wayland_protocols::wp::security_context::v1::client::{
    wp_security_context_manager_v1::WpSecurityContextManagerV1,
    wp_security_context_v1::WpSecurityContextV1,
};

/// The engine name the compositor is told.
const ENGINE: &str = "Droiduin";

/// A security context's socket, listened on by the compositor while this is alive.
pub struct Context {
    pub socket: PathBuf,
    /// The write end of the context's close pipe: the compositor stops listening when it is
    /// closed.
    _close: OwnedFd,
}

struct State;

impl Dispatch<WlRegistry, GlobalListContents> for State {
    fn event(
        _: &mut State,
        _: &WlRegistry,
        _: <WlRegistry as Proxy>::Event,
        _: &GlobalListContents,
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
    }
}

delegate_noop!(State: ignore WpSecurityContextManagerV1);
delegate_noop!(State: ignore WpSecurityContextV1);

/// Makes `socket` (a new path) a security-context socket of the compositor at `display` for
/// the app whose desktop id is `app_id`, instance `instance`. `None` when the compositor has
/// no `wp_security_context_manager_v1`.
pub fn restrict(
    display: &Path,
    socket: &Path,
    app_id: &str,
    instance: &str,
) -> io::Result<Option<Context>> {
    let conn = Connection::from_socket(UnixStream::connect(display)?).map_err(io::Error::other)?;
    let (globals, mut queue) = registry_queue_init::<State>(&conn).map_err(io::Error::other)?;
    let qh = queue.handle();
    let Ok(manager) = globals.bind::<WpSecurityContextManagerV1, _, _>(&qh, 1..=1, ()) else {
        return Ok(None);
    };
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
    queue.roundtrip(&mut State).map_err(io::Error::other)?;
    Ok(Some(Context {
        socket: socket.to_owned(),
        _close: write,
    }))
}
