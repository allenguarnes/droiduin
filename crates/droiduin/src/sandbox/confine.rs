//! `droiduin confine [--ro <path>]... [--rw <path>]... -- <program> [<arg>...]` (internal):
//! runs a host-side helper that reads what an app wrote, or untrusted APK content, out of
//! reach of the user's files, so that a bug the input hits in it can't become code running
//! with the user's access outside the app sandbox. Its users: the creation of an app's AOT
//! cache (`crate::cds`), which maps the training data the app's own VM wrote, and the icons
//! an install draws from the APK's resources (`crate::install`).
//!
//! The program runs in new user, mount, network, IPC and PID namespaces (PID 1 of its own,
//! with a fresh `/proc`): the homes (`/home` and `$HOME`), the prefix, `/tmp`, `/var/tmp`,
//! `/run`, `/mnt` and `/media` are empty tmpfs mounts, `/dev` has only `null`, `zero`,
//! `full`, `random` and `urandom`, and the only network interface is `lo`, down. The paths
//! given are bound back at their own paths, `--ro` read-only and `--rw` writable (a path
//! through a symlink shows what it leads to; missing ones are skipped). The rest of the file
//! system is the host's, read-only (the user may own some of it: programs in `/opt`). The
//! mounts are sealed ([`mounts::lock`]) and the program gets `no_new_privs` and the app
//! sandbox's syscall filter (`super::syscalls`).
//!
//! Without user namespaces the program runs unconfined, with a warning: installs (icons) and
//! the AOT cache need it, also for apps with Full access, the only ones that run there (the
//! app sandbox fails closed, `super`).

use std::{
    env,
    fs::{self, File},
    io,
    os::{
        fd::AsRawFd as _,
        unix::{fs::OpenOptionsExt as _, process::CommandExt as _},
    },
    path::{Path, PathBuf},
    process::Command,
};

use super::mounts;
use crate::{Result, USAGE};

/// Hidden behind empty tmpfs mounts, besides `$HOME` and the prefix.
const HIDDEN: [&str; 6] = ["/home", "/tmp", "/var/tmp", "/run", "/mnt", "/media"];
/// What system libraries can live in under `/run` (NixOS), bound back read-only.
const RUN_SYSTEM: [&str; 2] = ["/run/current-system", "/run/opengl-driver"];
const DEV_NODES: [&str; 5] = ["null", "zero", "full", "random", "urandom"];

/// A command that runs `program` confined, reading `ro` and writing `rw`; arguments added to
/// it go to `program`.
pub(crate) fn command(program: &Path, ro: &[PathBuf], rw: &[PathBuf]) -> io::Result<Command> {
    let mut cmd = Command::new(crate::self_exe()?);
    cmd.arg("confine");
    for (flag, paths) in [("--ro", ro), ("--rw", rw)] {
        for path in paths {
            cmd.arg(flag).arg(path);
        }
    }
    cmd.arg("--").arg(program);
    Ok(cmd)
}

pub fn run(args: &[String]) -> Result<()> {
    let mut binds: Vec<(PathBuf, bool)> = RUN_SYSTEM.iter().map(|p| (p.into(), false)).collect();
    let mut rest = args;
    let (program, program_args) = loop {
        match rest {
            [flag, path, more @ ..] if flag == "--ro" || flag == "--rw" => {
                binds.push((PathBuf::from(path), flag == "--rw"));
                rest = more;
            }
            [dashes, program, more @ ..] if dashes == "--" => break (program, more),
            _ => return Err(USAGE.into()),
        }
    };
    let mut cmd = Command::new(program);
    cmd.args(program_args);
    let unshared = match super::no_userns() {
        true => Err(io::Error::other(
            "user namespaces turned off (DROIDUIN_NO_USERNS)",
        )),
        false => mounts::try_unshare_user(
            libc::CLONE_NEWNS | libc::CLONE_NEWNET | libc::CLONE_NEWPID | libc::CLONE_NEWIPC,
        ),
    };
    if let Err(e) = unshared {
        eprintln!("W/droiduin: {program} runs unconfined: {e}");
        return Err(cmd.exec().into());
    }
    confine(binds).map_err(|e| format!("confining {program}: {e}"))?;
    // SAFETY: fork(2) in a process with one thread; the child is PID 1 of the new namespace.
    match unsafe { libc::fork() } {
        -1 => Err(io::Error::last_os_error().into()),
        0 => {
            let sealed = mounts::proc(Path::new("/")).and_then(|()| mounts::lock());
            // SAFETY: prctl(2) with integer arguments.
            let no_new_privs = || unsafe { libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) };
            let e = match sealed {
                Ok(()) if no_new_privs() == 0 => match super::syscalls::install() {
                    Ok(()) => cmd.exec(),
                    Err(e) => e,
                },
                Ok(()) => io::Error::last_os_error(),
                Err(e) => e,
            };
            eprintln!("E/droiduin: confining {program}: {e}");
            // SAFETY: ends the child without running the parent's exit handlers.
            unsafe { libc::_exit(127) }
        }
        child => std::process::exit(mounts::wait(child)?),
    }
}

/// Builds the view in this (new, private) mount namespace: see the module docs.
fn confine(binds: Vec<(PathBuf, bool)>) -> io::Result<()> {
    // Opened first: hiding covers many of them.
    let open = |path: &Path| {
        fs::OpenOptions::new()
            .read(true)
            .custom_flags(libc::O_PATH | libc::O_CLOEXEC)
            .open(path)
    };
    let mut binds: Vec<(PathBuf, bool, File)> = binds
        .into_iter()
        .filter_map(|(path, writable)| Some((open(&path).ok()?, path, writable)))
        .map(|(file, path, writable)| (path, writable, file))
        .collect();
    let nodes: Vec<(&str, File)> = DEV_NODES
        .iter()
        .filter_map(|n| Some((*n, open(&Path::new("/dev").join(n)).ok()?)))
        .collect();

    mounts::mount(
        None,
        Path::new("/"),
        None,
        libc::MS_REC | libc::MS_PRIVATE,
        None,
    )?;
    mounts::read_only_tree(Path::new("/"))?;
    let mut hidden: Vec<PathBuf> = HIDDEN.iter().map(PathBuf::from).collect();
    hidden.extend(env::var_os("HOME").map(PathBuf::from));
    hidden.extend(prefix::Prefix::from_env().map(|p| p.root));
    let mut hidden: Vec<PathBuf> = hidden
        .iter()
        .filter_map(|p| fs::canonicalize(p).ok())
        .filter(|p| p.is_dir() && p != Path::new("/"))
        .collect();
    hidden.sort_by_key(|p| p.components().count());
    hidden.dedup();
    for i in 0..hidden.len() {
        if !hidden[..i].iter().any(|h| hidden[i].starts_with(h)) {
            mounts::tmpfs(&hidden[i], c"mode=0755")?;
        }
    }

    let dev = Path::new("/dev");
    mounts::tmpfs(dev, c"mode=0755")?;
    for (name, file) in &nodes {
        let dst = dev.join(name);
        File::create(&dst)?;
        mounts::bind(&fd_path(file), &dst)?;
    }
    let shm = dev.join("shm");
    fs::create_dir(&shm)?;
    mounts::tmpfs(&shm, c"mode=1777")?;
    std::os::unix::fs::symlink("/proc/self/fd", dev.join("fd"))?;

    // Parents before children, so a child isn't covered by its parent's bind.
    binds.sort_by_key(|(path, ..)| path.components().count());
    for (path, writable, file) in &binds {
        let src = fd_path(file);
        mounts::mountpoint(&src, path)?;
        match writable {
            // A bind of a read-only mount is read-only: made writable again.
            true => mounts::bind(&src, path).and_then(|()| mounts::writable(path))?,
            false => mounts::bind_ro(&src, path)?,
        }
    }
    Ok(())
}

/// The path that names what `file` (an `O_PATH` descriptor) was opened on, wherever it is.
fn fd_path(file: &File) -> PathBuf {
    PathBuf::from(format!("/proc/self/fd/{}", file.as_raw_fd()))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Inside an unsandboxed app (`confine_unsandboxed`), seccomp allows `unshare` but blocks
    /// `mount`. `try_unshare_user` with `CLONE_NEWNS` must report that failure so `confine`
    /// falls back to running the helper unconfined instead of failing inside `confine()`.
    #[test]
    fn try_unshare_user_detects_blocked_mount_under_unsandboxed_seccomp() {
        // SAFETY: fork(2); the child installs the unsandboxed seccomp filter, probes
        // `try_unshare_user`, and exits immediately via `_exit`.
        let child = unsafe { libc::fork() };
        assert!(child >= 0, "fork failed");
        if child == 0 {
            let ok = super::super::syscalls::confine_unsandboxed().is_ok()
                && mounts::try_unshare_user(libc::CLONE_NEWNS)
                    .is_err_and(|e| e.kind() == io::ErrorKind::PermissionDenied);
            // SAFETY: ends the fork without running test-harness exit handlers.
            unsafe { libc::_exit(if ok { 0 } else { 1 }) }
        }
        assert_eq!(mounts::wait(child).unwrap(), 0);
    }
}
