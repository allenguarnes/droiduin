//! What each process of a sandboxed app does to enter the sandbox (see the module docs of
//! `super`): PID 1 of its namespace ([`run_init`]), which supervises the app's processes,
//! an app process ([`enter_app`]) and an isolated service's process ([`enter_isolated`]),
//! the last steps (descriptors, capabilities, the syscall filter) of both.

use std::{
    env, fs, io,
    os::fd::OwnedFd,
    path::{Path, PathBuf},
};

use super::{
    HOST_SOCKET_ENV, PROXIED, Setup, app_process, exposed, mounts, net, request_fd, syscalls,
};
use crate::supervisor::{self, Isolation, Role};

/// PID 1 of the namespace of app `package`: see the module docs; `internet`: the app holds the
/// INTERNET permission, `net` is its end of the network broker's channel, `isolated` what
/// isolated processes don't see, `sealed` the view's mounts each process makes read-only
/// ([`mounts::seal`]), `cpuinfo` what `/proc/cpuinfo` shows when not the host's
/// (`exposed::finish_proc`). Returns in app processes only.
#[allow(clippy::too_many_arguments)]
pub(super) fn run_init(
    root: &Path,
    package: &str,
    setup: &Setup,
    internet: bool,
    net: OwnedFd,
    isolated: &mounts::IsolatedView,
    sealed: &[PathBuf],
    cpuinfo: Option<&str>,
) -> Role {
    // SAFETY: prctl(2) with integer arguments.
    unsafe {
        libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL);
        libc::prctl(libc::PR_SET_DUMPABLE, 0);
    }
    // One for all the app's processes, its isolated ones too.
    let boot_id = exposed::boot_id().unwrap_or_default();
    let entered = proc(root, &boot_id, cpuinfo).and_then(|()| net::init(root, net));
    if let Err(e) = entered {
        eprintln!("E/droiduin: entering the sandbox failed: {e}");
        std::process::exit(1);
    }
    supervisor::supervise(
        setup.processes,
        (setup.first, setup.background),
        setup.isolated.clone(),
        Isolation::Namespaces,
        setup.listener,
        |uid| match uid {
            Some(uid) => enter_isolated(root, uid, isolated, sealed, &boot_id, cpuinfo),
            None => enter_app(root, internet, sealed, package),
        },
    )
}

/// An app process of `package` (`internet`: holding the INTERNET permission): see the
/// module docs.
fn enter_app(root: &Path, internet: bool, sealed: &[PathBuf], package: &str) -> io::Result<()> {
    // SAFETY: unshare(2) of the mount namespace; single-threaded.
    if unsafe { libc::unshare(libc::CLONE_NEWNS) } != 0 {
        return Err(io::Error::last_os_error());
    }
    mounts::seal(sealed)?;
    mounts::pivot(root)?;
    // Dumpable again only now that the process sees nothing but the view (sealing it writes
    // the process's own uid map, which needs it).
    // SAFETY: prctl(2) with integer arguments.
    unsafe { libc::prctl(libc::PR_SET_DUMPABLE, 1) };
    // Before the user namespace of the app process's own, so that it has one of its own
    // too, and keeps its mount table.
    let launcher = crate::webview::launcher::fork()?;
    let entered = finish_app(internet, launcher.is_none());
    match (launcher, entered) {
        (None, entered) => entered,
        (Some(twin), Ok(())) => crate::webview::launcher::serve(twin, package),
        (Some(_), Err(e)) => {
            // The app process goes on, without WebView: its requests find the launcher gone.
            eprintln!("E/droiduin: the WebView launcher could not enter the sandbox: {e}");
            // SAFETY: ends this process, a fork, without the app process's exit handlers.
            unsafe { libc::_exit(1) }
        }
    }
}

/// The rest of [`enter_app`], in the app process (`app`) or its launcher, which keeps its
/// mount table.
fn finish_app(internet: bool, app: bool) -> io::Result<()> {
    mounts::lock()?;
    if app {
        crate::proc_view::keep_mounts()?;
        mounts::leave_table()?;
        name_program();
    }
    // SAFETY: setsid(2) and prctl(2) take no pointers.
    unsafe {
        libc::setsid();
        libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
    }
    net::enter(internet)?;
    close_host_fds();
    drop_capabilities()?;
    syscalls::install()
}

/// An isolated process (isolated uid `uid`, the run's boot id `boot_id`, `cpuinfo` as in
/// [`run_init`]): see the module docs.
fn enter_isolated(
    root: &Path,
    uid: u32,
    view: &mounts::IsolatedView,
    sealed: &[PathBuf],
    boot_id: &str,
    cpuinfo: Option<&str>,
) -> io::Result<()> {
    // Before the host socket is out of sight.
    let binder = request_fd(&["binder", &uid.to_string()])?;
    crate::natives::binder::set_isolated(binder);
    // SAFETY: the process is single-threaded here (no other thread reads the environment).
    unsafe {
        env::remove_var(HOST_SOCKET_ENV);
        for (var, ..) in PROXIED {
            env::remove_var(var);
        }
    }
    // SAFETY: unshare(2) of the mount namespace; single-threaded.
    if unsafe { libc::unshare(libc::CLONE_NEWNS) } != 0 {
        return Err(io::Error::last_os_error());
    }
    mounts::seal(sealed)?;
    mounts::isolate(root, view)?;
    // Its own PID namespace's: the app's processes are not in it.
    proc(root, boot_id, cpuinfo)?;
    mounts::pivot(root)?;
    // SAFETY: prctl(2) with integer arguments.
    unsafe { libc::prctl(libc::PR_SET_DUMPABLE, 1) };
    mounts::lock()?;
    crate::proc_view::keep_mounts()?;
    mounts::leave_table()?;
    name_program();
    // SAFETY: setsid(2) and prctl(2) take no pointers.
    unsafe {
        libc::setsid();
        libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
    }
    net::leave()?;
    close_host_fds();
    drop_capabilities()?;
    syscalls::install()
}

/// Names the process's program as Android does ([`app_process`]), once it has left its mount
/// table (the file it opens is then the kept view's) and while it holds its capabilities.
/// The app runs either way: without, the kernel still names the binary's host path.
fn name_program() {
    if let Err(e) = app_process::adopt() {
        eprintln!(
            "W/droiduin: the app's process is not named {}: {e}",
            app_process::PATH
        );
    }
}

/// Mounts a fresh `/proc` in the view at `root`, with what names the machine covered, the
/// run's boot id `boot_id` and `cpuinfo` (`exposed::finish_proc`).
fn proc(root: &Path, boot_id: &str, cpuinfo: Option<&str>) -> io::Result<()> {
    mounts::proc(root)?;
    exposed::finish_proc(root, boot_id, cpuinfo)
}

/// Drops every capability the process holds in its user namespace (all of them, as the
/// namespace's creator), as an Android app process has none: they would let it pass file
/// permissions in the view (list the unlisted `/home`, `mounts::View::unlisted`).
pub(in crate::sandbox) fn drop_capabilities() -> io::Result<()> {
    #[repr(C)]
    struct Header {
        version: u32,
        pid: libc::c_int,
    }
    #[repr(C)]
    #[derive(Clone, Copy)]
    struct Data {
        effective: u32,
        permitted: u32,
        inheritable: u32,
    }
    // _LINUX_CAPABILITY_VERSION_3: two `Data`, for capabilities 0-31 and 32-63.
    let header = Header {
        version: 0x2008_0522,
        pid: 0,
    };
    let none = [Data {
        effective: 0,
        permitted: 0,
        inheritable: 0,
    }; 2];
    // SAFETY: capset(2) of this process with a version 3 header and two data structs.
    match unsafe { libc::syscall(libc::SYS_capset, &header, none.as_ptr()) } {
        0 => Ok(()),
        _ => Err(io::Error::last_os_error()),
    }
}

/// Takes the host's files from the descriptors the process inherited (but its standard
/// ones): closes those of directories, as one opened on the host's tree would lead out of
/// the view, and points those of files at `/dev/null`, as their links in `/proc/<pid>/fd`
/// name the host's paths (the prefix's lock files, which the waiting `run` holds for the
/// app; a file the process needs it opens again in the view, as `run` does the instance
/// lock). Their owners in this process still close a descriptor of theirs.
fn close_host_fds() {
    let fds: Vec<i32> = fs::read_dir("/proc/self/fd")
        .map(|d| {
            d.flatten()
                .filter_map(|e| e.file_name().to_str()?.parse().ok())
                .collect()
        })
        .unwrap_or_default();
    for fd in fds.into_iter().filter(|&fd| fd > 2) {
        // SAFETY: fstat(2) into a zeroed stat; a closed fd just fails.
        let mut st: libc::stat = unsafe { std::mem::zeroed() };
        if unsafe { libc::fstat(fd, &mut st) } != 0 {
            continue;
        }
        match st.st_mode & libc::S_IFMT {
            // SAFETY: closing a descriptor nothing in this process uses yet.
            libc::S_IFDIR => drop(unsafe { libc::close(fd) }),
            // (A memfd is a file of no path.)
            libc::S_IFREG if !is_memfd(fd) => supervisor::close_in_place(fd),
            _ => {}
        }
    }
}

/// Whether descriptor `fd` is of a memfd.
fn is_memfd(fd: i32) -> bool {
    fs::read_link(format!("/proc/self/fd/{fd}"))
        .is_ok_and(|link| link.as_os_str().as_encoded_bytes().starts_with(b"/memfd:"))
}
