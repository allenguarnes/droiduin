//! Namespaces and mounts: everything that changes what the app process sees of the file
//! system. [`View`] describes it; [`build`] assembles it under a tmpfs root in the current
//! mount namespace, [`pivot`] makes it the root, [`lock`] seals it.
//!
//! The view's root holds recursive binds of the host's top-level directories and copies of
//! its top-level symlinks, minus the Android roots, then:
//! - sandboxed: the host's directories read-only (their mounts too), tmpfs over
//!   [`View::hide`] (the home, `/mnt`, `/media`, the runtime dir, the prefix, ...), `/etc`,
//!   `/var`, `/opt` and `/sys` reduced to what apps use (`super::exposed`), a private
//!   `/tmp`, a `/dev` with only the basic and GPU nodes, a fresh `/proc` (mounted from
//!   inside the app's PID namespace, without the processes the reader could not trace
//!   ([`proc`]: the supervisor), what names the machine covered: `super::exposed`),
//!   and [`View::ro`]/[`View::rw`] bound back at their own paths; the prefix's `data/app`
//!   is a shared tmpfs holding the
//!   app's own app dir and, read-only, those of the packages it sees ([`View::packages`],
//!   [`bind_package`]), so packages it installs later can be bound in from outside; the
//!   prefix's `data/system` shows the app's own view of it ([`View::system`]);
//! - the host's `su` programs covered ([`hide_su`]), sandboxed or not;
//! - the host's cpufreq policies as a phone's kernel lists them, one per cluster
//!   ([`cpufreq_clusters`]), sandboxed or not;
//! - the app's shared storage ([`Storage`]) at `/storage/emulated/0`, which `/sdcard` and
//!   `/storage/self/primary` show too, and `/data` from the prefix (as the view sees it, so
//!   other apps' data stays hidden), with Android's `/data/user/0` link to `/data/data`, an
//!   empty `/data/media` a sandboxed app can't enter (Android's belongs to `media_rw`: since
//!   Android 11 an app reaches shared storage only through `/storage`),
//!   and an empty, read-only `/data/local/tmp` of the app's own it can't list (Android's is
//!   the shell's, which apps can't write but find: libc++'s `temp_directory_path` names it
//!   when `TMPDIR` is unset); sandboxed, `/data` and the dirs in it that list the installed
//!   apps can be passed through but not listed ([`View::unlisted`]), as on Android;
//! - a read-only `/system` of the view's own: the prefix's `system/framework` (writable with
//!   Full access), links to the host's shell and the plain tools apps start by path
//!   ([`SYSTEM_BIN`]), a `getprop` that answers the app's properties ([`getprop`]), and what [`View::elsewhere`] puts there (the bundled fonts and their
//!   `fonts.xml` at `/system/fonts` and `/system/etc/fonts.xml`, the time zone database at
//!   `/system/usr/share/zoneinfo/tzdata`), and a `build.prop` of the same properties, also
//!   at a read-only `/vendor` of its own ([`build_prop`]);
//! - [`View::elsewhere`]: host paths shown at other paths, such as the JDK at
//!   `/apex/com.android.art`;
//! - [`View::links`]: Android's standard paths of an ARM-only app's guest system.
//!
//! An isolated process's view ([`isolate`]) is the app's without its data, storage and
//! sockets.
//!
//! Locking: mounts copied into a mount namespace owned by a less privileged user namespace
//! are locked together and can't be unmounted one by one, so [`lock`] (a nested user and
//! mount namespace) keeps the app's native code from peeling a tmpfs off to reveal what is
//! under it.
//!
//! Leaving the mount table ([`leave_table`]): the kernel tells a process the mounts of its
//! mount namespace that lie under its root (`/proc/<pid>/mountinfo`, `mounts`, `mountstats`,
//! `listmount(2)`, `statmount(2)`), each bind with its source's path in its file system,
//! which names the user's home and the prefix whatever the path it is bound at. So a
//! sandboxed process keeps the view as its root but is a member of another mount namespace,
//! which holds nothing under that root: its list is empty, for it and the programs it
//! starts, read by any means. What Java and native code of the app read as their mounts is
//! `crate::proc_view`'s list, kept from before. Such a process can create no user namespace
//! (user_namespaces(7): `EPERM` when the root is not the mount namespace's), as an Android
//! app can't.
//!
//! Spec: mount_namespaces(7), user_namespaces(7), pivot_root(2), setns(2), chroot(2).

use std::{
    ffi::{CStr, CString},
    fs,
    io::{self, Error},
    os::{fd::AsRawFd as _, unix::ffi::OsStrExt},
    path::{Path, PathBuf},
};

/// The app's shared storage (`/sdcard`).
pub(super) struct Storage {
    /// `<prefix>/data/media/0`, the prefix's shared storage, where the app's own dirs are.
    pub media0: PathBuf,
    /// The host directory shown there: `media0` itself (storage Allow) or the app's own.
    pub root: PathBuf,
    /// The app's own dirs (`Android/data/<pkg>`, `Android/obb/<pkg>`, `Android/media/<pkg>`),
    /// relative: always kept in `media0` and shown in every mode.
    pub own: Vec<PathBuf>,
    /// Hide other apps' dirs beside them (when `root` is the shared one), but `shown`.
    pub hide_others: bool,
    /// Other apps' dirs in `media0` the app sees, relative ([`super::shared_media`]).
    pub shown: Vec<PathBuf>,
    /// Host folders shown as `<name>` under the storage root (storage Allow).
    pub folders: Vec<(&'static str, PathBuf)>,
}

/// What the app sees.
pub(super) struct View {
    /// The tmpfs the view is built on (`<prefix>/.root`).
    pub root: PathBuf,
    /// The prefix, canonical.
    pub prefix: PathBuf,
    /// Hide the host's personal data (else only the Android paths change).
    pub sandboxed: bool,
    /// Host directories covered with an empty tmpfs.
    pub hide: Vec<PathBuf>,
    /// Host paths bound back read-only / read-write (missing ones are skipped).
    pub ro: Vec<PathBuf>,
    pub rw: Vec<PathBuf>,
    /// A directory bound read-only and made a shared mount, so files bound under it later
    /// (from outside the app) reach the app; read-only, so the app can't plant links where
    /// `run` makes their mount points.
    pub shared: Option<PathBuf>,
    /// App dirs of other installed packages the app sees (sandboxed only).
    pub packages: Vec<PathBuf>,
    /// Shown read-only at the prefix's `data/system` (sandboxed only): the app's view of it
    /// (`super::system_view`).
    pub system: Option<PathBuf>,
    pub storage: Storage,
    /// The app's system properties, sorted by name, which `/system/bin/getprop` answers.
    pub properties: Vec<(String, &'static str)>,
    /// What `/system/bin/uname` names the CPU, when the app does not run on the host's
    /// (`None`: the app finds the host's `uname`).
    pub machine: Option<&'static str>,
    /// Host paths bound read-only at another path in the view (missing ones are skipped),
    /// after the Android roots: the VM's JDK and framework at Android's paths, the desktop's
    /// settings under a neutral home, the app's `/etc/passwd`.
    pub elsewhere: Vec<(PathBuf, PathBuf)>,
    /// Symlinks `(link, target)` made in the view's own `/system` and `/apex`
    /// (`crate::arm64_bridge::system_links`).
    pub links: Vec<(PathBuf, PathBuf)>,
    /// Directories made traversable only (mode 0111), and read-only where each is a mount,
    /// once everything under them is bound: their entries (`/home`'s: the users' names;
    /// `/data/data`'s: the installed apps) can't be listed, as an Android app can't list
    /// `/data`.
    pub unlisted: Vec<PathBuf>,
}

fn c(path: &Path) -> CString {
    CString::new(path.as_os_str().as_bytes()).unwrap_or_default()
}

fn check(r: libc::c_int, what: impl FnOnce() -> String) -> io::Result<()> {
    if r == 0 {
        Ok(())
    } else {
        let e = Error::last_os_error();
        Err(Error::new(e.kind(), format!("{}: {e}", what())))
    }
}

pub(super) fn mount(
    src: Option<&Path>,
    dst: &Path,
    fstype: Option<&CStr>,
    flags: libc::c_ulong,
    data: Option<&CStr>,
) -> io::Result<()> {
    let src = src.map(c);
    // SAFETY: mount(2) with NUL-terminated strings (or null) that outlive the call.
    let r = unsafe {
        libc::mount(
            src.as_ref().map_or(std::ptr::null(), |s| s.as_ptr()),
            c(dst).as_ptr(),
            fstype.map_or(std::ptr::null(), CStr::as_ptr),
            flags,
            data.map_or(std::ptr::null(), |d| d.as_ptr().cast()),
        )
    };
    check(r, || format!("mount {}", dst.display()))
}

pub(super) fn bind(src: &Path, dst: &Path) -> io::Result<()> {
    mount(Some(src), dst, None, libc::MS_BIND | libc::MS_REC, None)
}

/// Binds `src` at `dst` read-only, keeping the flags the source mount has (a user
/// namespace may not drop `nosuid`, `nodev`, `noexec` or the atime flags of a mount it got).
pub(super) fn bind_ro(src: &Path, dst: &Path) -> io::Result<()> {
    bind(src, dst)?;
    remount_ro(dst)
}

/// Makes the mount at `dst` read-only, keeping its other flags (see [`bind_ro`]).
fn remount_ro(dst: &Path) -> io::Result<()> {
    // SAFETY: statvfs(2) into a zeroed struct of the right type.
    let mut st: libc::statvfs = unsafe { std::mem::zeroed() };
    // SAFETY: as above; the path is NUL-terminated.
    check(unsafe { libc::statvfs(c(dst).as_ptr(), &mut st) }, || {
        format!("statvfs {}", dst.display())
    })?;
    let mut flags = libc::MS_BIND | libc::MS_REMOUNT | libc::MS_RDONLY;
    for (st_flag, ms_flag) in [
        (libc::ST_NOSUID, libc::MS_NOSUID),
        (libc::ST_NODEV, libc::MS_NODEV),
        (libc::ST_NOEXEC, libc::MS_NOEXEC),
        (libc::ST_NOATIME, libc::MS_NOATIME),
        (libc::ST_NODIRATIME, libc::MS_NODIRATIME),
        (libc::ST_RELATIME, libc::MS_RELATIME),
    ] {
        if st.f_flag & st_flag != 0 {
            flags |= ms_flag;
        }
    }
    mount(None, dst, None, flags, None)
}

/// Makes the mount at `dst` and every mount under it read-only (`mount_setattr(2)`, Linux
/// 5.12; before it, the top one only). `MOUNT_ATTR_RDONLY` is 1.
pub(super) fn read_only_tree(dst: &Path) -> io::Result<()> {
    const AT_RECURSIVE: libc::c_uint = 0x8000;
    match set_attr(dst, AT_RECURSIVE, 1, 0) {
        Err(e) if e.raw_os_error() == Some(libc::ENOSYS) => remount_ro(dst),
        r => r,
    }
}

/// `mount_setattr(2)` on `dst` with `flags`, setting and clearing `MOUNT_ATTR_*` bits.
fn set_attr(dst: &Path, flags: libc::c_uint, set: u64, clear: u64) -> io::Result<()> {
    #[repr(C)]
    struct MountAttr {
        attr_set: u64,
        attr_clr: u64,
        propagation: u64,
        userns_fd: u64,
    }
    let attr = MountAttr {
        attr_set: set,
        attr_clr: clear,
        propagation: 0,
        userns_fd: 0,
    };
    // SAFETY: mount_setattr(2) with a NUL-terminated path and an attribute struct of the
    // size given.
    let r = unsafe {
        libc::syscall(
            libc::SYS_mount_setattr,
            libc::AT_FDCWD,
            c(dst).as_ptr(),
            flags,
            &attr,
            size_of::<MountAttr>(),
        )
    };
    check(r as libc::c_int, || {
        format!("mount_setattr {}", dst.display())
    })
}

/// Makes the mount at `dst` (only) writable again: one bound from a read-only tree
/// ([`read_only_tree`]) this namespace made read-only itself.
pub(super) fn writable(dst: &Path) -> io::Result<()> {
    set_attr(dst, 0, 0, 1)
}

pub(super) fn tmpfs(dst: &Path, mode: &CStr) -> io::Result<()> {
    mount(
        Some(Path::new("tmpfs")),
        dst,
        Some(c"tmpfs"),
        libc::MS_NOSUID | libc::MS_NODEV,
        Some(mode),
    )
}

/// Covers `dst` (created when missing) with an empty, read-only tmpfs of `mode`.
pub(super) fn sealed_tmpfs(dst: &Path, mode: &CStr) -> io::Result<()> {
    fs::create_dir_all(dst)?;
    mount(
        Some(Path::new("tmpfs")),
        dst,
        Some(c"tmpfs"),
        libc::MS_NOSUID | libc::MS_NODEV | libc::MS_NOEXEC | libc::MS_RDONLY,
        Some(mode),
    )
}

/// Creates `dst` (a directory, or an empty file when `src` is not one) to mount on.
pub(super) fn mountpoint(src: &Path, dst: &Path) -> io::Result<()> {
    if src.is_dir() {
        fs::create_dir_all(dst)
    } else {
        if let Some(parent) = dst.parent() {
            fs::create_dir_all(parent)?;
        }
        if !dst.exists() {
            fs::File::create(dst)?;
        }
        Ok(())
    }
}

/// `path` inside the view's root.
pub(super) fn at(root: &Path, path: &Path) -> PathBuf {
    root.join(path.strip_prefix("/").unwrap_or(path))
}

/// Enters a new user namespace with `extra` namespaces, keeping our uid and gid (identity
/// maps), so files keep their owner and sockets their peer credentials. Must run while the
/// process has one thread.
pub(super) fn unshare_user(extra: libc::c_int) -> io::Result<()> {
    // SAFETY: getuid/getgid cannot fail.
    let (uid, gid) = unsafe { (libc::getuid(), libc::getgid()) };
    // SAFETY: unshare(2) with namespace flags only; the caller has a single thread.
    check(
        unsafe { libc::unshare(libc::CLONE_NEWUSER | extra) },
        || "unshare".into(),
    )?;
    fs::write("/proc/self/setgroups", "deny")
        .and_then(|()| fs::write("/proc/self/uid_map", format!("{uid} {uid} 1")))
        .and_then(|()| fs::write("/proc/self/gid_map", format!("{gid} {gid} 1")))
        .map_err(userns_refused)
}

/// The error of a user namespace the system refused, naming Ubuntu's AppArmor restriction
/// (24.04 and later: the unshare succeeds, the ID maps are refused) where it applies.
fn userns_refused(e: Error) -> Error {
    let apparmor = fs::read("/proc/sys/kernel/apparmor_restrict_unprivileged_userns")
        .is_ok_and(|v| v.starts_with(b"1"));
    let why = match apparmor {
        true => format!(
            "AppArmor restricts unprivileged user namespaces ({e}); the .deb package's \
             AppArmor profile allows them for Droiduin"
        ),
        false => format!("user namespace: {e}"),
    };
    Error::new(e.kind(), why)
}

/// [`unshare_user`] for callers that carry on without the namespaces when it fails: a forked
/// child tries it first. Where `unshare` succeeds but the ID maps are refused (Ubuntu's
/// AppArmor restriction), trying it in this process would leave it in an unmapped user
/// namespace, and a PID namespace it can't start threads in. Must run while the process has
/// one thread.
pub(super) fn try_unshare_user(extra: libc::c_int) -> io::Result<()> {
    // SAFETY: fork(2) in a single-threaded process; the child only tries the namespaces.
    match unsafe { libc::fork() } {
        -1 => return Err(Error::last_os_error()),
        0 => {
            let mut result = unshare_user(extra);
            if result.is_ok() && (extra & libc::CLONE_NEWNS) != 0 {
                // Inside an unsandboxed app (`confine_unsandboxed`), seccomp allows `unshare`
                // but refuses `mount`; verify mounting works before the parent enters the new
                // namespaces.
                result = mount(
                    None,
                    Path::new("/"),
                    None,
                    libc::MS_REC | libc::MS_PRIVATE,
                    None,
                );
            }
            let code = match result {
                Ok(()) => 0,
                Err(e) => e.raw_os_error().unwrap_or(libc::EPERM),
            };
            // SAFETY: ends the child without running the parent's exit handlers.
            unsafe { libc::_exit(code) }
        }
        child => match wait(child)? {
            0 => {}
            code => return Err(userns_refused(Error::from_raw_os_error(code))),
        },
    }
    unshare_user(extra)
}

/// Waits for `child` and returns its exit code (128 + the signal's number when killed).
pub(super) fn wait(child: libc::pid_t) -> io::Result<i32> {
    let mut status = 0;
    loop {
        // SAFETY: waitpid(2) into a local.
        if unsafe { libc::waitpid(child, &mut status, 0) } == child {
            break;
        }
        let e = Error::last_os_error();
        if e.kind() != io::ErrorKind::Interrupted {
            return Err(e);
        }
    }
    Ok(match libc::WIFSIGNALED(status) {
        true => 128 + libc::WTERMSIG(status),
        false => libc::WEXITSTATUS(status),
    })
}

/// Where hosts keep `su`, relative to the root.
const SU: [&str; 4] = ["usr/bin/su", "usr/sbin/su", "bin/su", "sbin/su"];

/// Covers the host's `su` programs under `root` with `/dev/null`. Android without root has
/// no `su`, and root libraries (libsu) probe for root by running it, from Java or a shell,
/// expecting it to fail at once; the host's would wait for a password, hanging the probe.
/// Shells and `which` skip a PATH entry that is not an executable regular file, and running
/// it by path is refused (`EACCES`). (`droiduin.runtime.ProcessLauncher` also refuses `su`
/// from Java, with Android's error, where no view is built.)
fn hide_su(root: &Path) -> io::Result<()> {
    let root = fs::canonicalize(root)?;
    let mut covered: Vec<PathBuf> = Vec::new();
    for rel in SU {
        // `bin` and `sbin` are often symlinks into `usr`: cover each program once.
        let Ok(path) = fs::canonicalize(root.join(rel)) else {
            continue;
        };
        if !path.starts_with(&root) || !path.is_file() || covered.contains(&path) {
            continue;
        }
        bind(Path::new("/dev/null"), &path)?;
        covered.push(path);
    }
    Ok(())
}

/// The programs of Android's `/system/bin` that apps start by path and the host has: the
/// shell (ConnectBot's local shell, AnkiDroid, Fossify File Manager), `cat`, `ps`, and
/// toybox's plain file tools, which take the same common options on the host (file managers
/// and cleanup code run `rm -rf`, `chmod 755`, `ls`...). Not `su`, `which` or `busybox`,
/// which a phone without root lacks; not tools whose output names the host (`id`, `df`,
/// `mount`); nor Android's own tools (`getprop` is the view's own, [`getprop`]; `logcat` and
/// `pm` run in the app's VM from Java, `droiduin.runtime.ProcessLauncher`; `am` and `cmd`
/// have no counterpart).
const SYSTEM_BIN: [&str; 12] = [
    "sh", "cat", "ps", "ls", "rm", "cp", "mv", "mkdir", "rmdir", "chmod", "ln", "touch",
];

/// Makes `bin` (the view's `/system/bin`) with links to the host's [`SYSTEM_BIN`] programs,
/// where it has them: the ones the app already reaches by name through `PATH`, which the
/// view shows read-only, so the links widen nothing; [`getprop`] of `properties`; and, with
/// a `machine`, [`uname`], which `PATH` finds before the host's.
fn system_bin(
    bin: &Path,
    properties: &[(String, &'static str)],
    machine: Option<&str>,
) -> io::Result<()> {
    use std::os::unix::fs::PermissionsExt as _;
    fs::create_dir_all(bin)?;
    for name in SYSTEM_BIN {
        let Some(host) = ["/bin", "/usr/bin"]
            .iter()
            .map(|dir| Path::new(dir).join(name))
            .find(|p| p.is_file())
        else {
            continue;
        };
        std::os::unix::fs::symlink(host, bin.join(name))?;
    }
    let script = |name: &str, text: String| {
        let path = bin.join(name);
        fs::write(&path, text)?;
        fs::set_permissions(&path, fs::Permissions::from_mode(0o755))
    };
    script("getprop", getprop(properties))?;
    match machine {
        Some(machine) => script("uname", uname(machine)),
        None => Ok(()),
    }
}

/// Android's `uname [-asnrvmo]` as a shell script for a CPU named `machine`, with the kernel
/// the view reports (`crate::device::KERNEL_RELEASE`). Only shell builtins.
fn uname(machine: &str) -> String {
    let machine = quoted(machine);
    let release = quoted(crate::device::KERNEL_RELEASE);
    let version = quoted(crate::device::KERNEL_VERSION);
    format!(
        "#!/system/bin/sh\n\
         want=\n\
         for arg; do\n\
         case $arg in\n\
         --all) want=snrvmo ;;\n\
         -*[!asnrvmo]*|[!-]*|-) echo \"uname: Unknown option $arg\" >&2; exit 1 ;;\n\
         *a*) want=snrvmo ;;\n\
         -*) want=$want${{arg#-}} ;;\n\
         esac\n\
         done\n\
         [ \"$want\" ] || want=s\n\
         out=\n\
         add() {{ case $want in *$1*) out=\"$out${{out:+ }}$2\" ;; esac; }}\n\
         add s Linux\n\
         add n localhost\n\
         add r {release}\n\
         add v {version}\n\
         add m {machine}\n\
         add o Toybox\n\
         printf '%s\\n' \"$out\"\n"
    )
}

/// Makes [`View::links`] under `root`, keeping what is there. Never into a host dir bound
/// into the view: `/system` is the view's own, `/apex` only when the host has none.
fn make_links(root: &Path, links: &[(PathBuf, PathBuf)]) -> io::Result<()> {
    let own_apex = !Path::new("/apex").exists();
    for (link, target) in links {
        if !(link.starts_with("/system") || own_apex && link.starts_with("/apex")) {
            continue;
        }
        let link = at(root, link);
        if let Some(dir) = link.parent() {
            fs::create_dir_all(dir)?;
        }
        if link.symlink_metadata().is_err() {
            std::os::unix::fs::symlink(target, &link)?;
        }
    }
    Ok(())
}

/// Android's `getprop [NAME [DEFAULT]]` as a shell script that holds `properties` (sorted by
/// name), for the shells and native code that run it: without arguments it lists them, one
/// `[name]: [value]` line each, else it prints NAME's value, or DEFAULT (else an empty line)
/// when that is unset or empty. Only shell builtins, and every name and value is
/// [`quoted`]. (What Java starts as `getprop` runs in the app's VM, with the same output:
/// `droiduin.runtime.Getprop`.) The time zone and locale are unset here: they are the running
/// VM's, and the locale can change while the app runs (`crate::device`).
fn getprop(properties: &[(String, &'static str)]) -> String {
    let mut list = String::new();
    let mut values = String::new();
    for (name, value) in properties {
        list += &format!(" \\\n{}", quoted(&format!("[{name}]: [{value}]")));
        values += &format!("{}) value={} ;;\n", quoted(name), quoted(value));
    }
    format!(
        "#!/system/bin/sh\n\
         if [ $# -eq 0 ]; then\n\
         printf '%s\\n'{list}\n\
         exit\n\
         fi\n\
         value=\n\
         case $1 in\n\
         {values}\
         esac\n\
         printf '%s\\n' \"${{value:-$2}}\"\n"
    )
}

/// Writes Android's `build.prop` of `properties` (sorted by name) at `path`, read-only: one
/// `name=value` line each, the same properties `getprop` answers ([`getprop`]), for native
/// code and SDKs that read `/system/build.prop` or `/vendor/build.prop` themselves.
fn build_prop(path: &Path, properties: &[(String, &'static str)]) -> io::Result<()> {
    use std::os::unix::fs::PermissionsExt as _;
    let text: String = (properties.iter())
        .map(|(name, value)| format!("{name}={value}\n"))
        .collect();
    fs::write(path, text)?;
    fs::set_permissions(path, fs::Permissions::from_mode(0o444))
}

/// `text` as one literal word of a shell script.
fn quoted(text: &str) -> String {
    format!("'{}'", text.replace('\'', r"'\''"))
}

/// Host top-level directories the sandboxed view builds itself.
const BUILT: [&str; 3] = ["proc", "dev", "tmp"];
/// Host top-level entries hidden behind the Android roots (and `/system`, built here).
const ANDROID: [&str; 5] = ["data", "sdcard", "storage", "system", "vendor"];

/// Builds `view` under `view.root` in the current mount namespace (see the module docs).
///
/// Sandboxed, the hidden dirs, the paths bound back, what the covered system dirs show
/// (`super::exposed`) and the prefix's own mounts are applied by depth ([`steps`]). Returns
/// the view's own tmpfs mounts that each app process makes read-only ([`seal`]): the root,
/// `/dev`, the hidden dirs (the covered ones too), the GPUs' covered connectors, the cpufreq
/// policies' dir ([`cpufreq_clusters`]), `/data` and the prefix's `data/app`, so an
/// app writes nothing outside what the view binds back writable but its own `/tmp` and
/// `/dev/shm`, as an Android app has no writable `/`, `/dev`, `/data` or host dirs. They stay
/// writable in this namespace, where `run` binds packages installed later into `data/app`
/// and the network's sysfs is staged at the root.
pub(super) fn build(view: &View) -> io::Result<Vec<PathBuf>> {
    let root = &view.root;
    // Nothing done here propagates back to the host's mounts.
    mount(
        None,
        Path::new("/"),
        None,
        libc::MS_REC | libc::MS_PRIVATE,
        None,
    )?;
    fs::create_dir_all(root)?;
    tmpfs(root, c"mode=0755")?;
    for entry in fs::read_dir("/")? {
        let entry = entry?;
        let name = entry.file_name();
        let skip = |list: &[&str]| list.iter().any(|a| name.as_bytes() == a.as_bytes());
        if skip(&ANDROID) {
            continue;
        }
        let (src, dst) = (entry.path(), root.join(&name));
        let kind = entry.file_type()?;
        if kind.is_symlink() {
            std::os::unix::fs::symlink(fs::read_link(&src)?, &dst)?;
        } else if kind.is_dir() {
            fs::create_dir(&dst)?;
            if !(view.sandboxed && skip(&BUILT)) {
                bind(&src, &dst)?;
                // Sandboxed, nothing of the host's is written but what the view binds back
                // read-write: the user's writable dirs outside the home (programs in `/opt`
                // or `/usr/local`, say) would let the app plant code the user runs.
                if view.sandboxed {
                    read_only_tree(&dst)?;
                }
            }
        }
        // Top-level files (a swap file) are left out.
    }
    let mut sealed = Vec::new();
    if view.sandboxed {
        tmpfs(&root.join("tmp"), c"mode=1777")?;
        dev(&root.join("dev"))?;
        sealed.extend([own(root.clone())?, own(root.join("dev"))?]);
        for step in steps(view) {
            match step {
                Step::Back(path, writable) => {
                    if !path.exists() {
                        continue;
                    }
                    let dst = at(root, path);
                    mountpoint(path, &dst)?;
                    match writable {
                        true => bind(path, &dst)?,
                        false => bind_ro(path, &dst)?,
                    }
                }
                Step::Hide(path) => {
                    // Hidden already when a shallower hide covers it (nothing bound back there),
                    // or under another name (`/var/mail`, a link to `/var/spool/mail`).
                    let dst = at(root, &path);
                    if dst.is_dir() && !sealed.iter().any(|(s, _)| *s == dst) {
                        tmpfs(&dst, c"mode=0755")?;
                        sealed.push(own(dst)?);
                    }
                }
                Step::Apps(path) => {
                    let dst = at(root, &path);
                    fs::create_dir_all(&dst)?;
                    tmpfs(&dst, c"mode=0755")?;
                    mount(None, &dst, None, libc::MS_SHARED, None)?;
                    sealed.push(own(dst)?);
                }
                Step::System(path, src) => {
                    let dst = at(root, &path);
                    fs::create_dir_all(&dst)?;
                    bind_ro(src, &dst)?;
                }
                Step::Expose(shown) => super::exposed::show(root, &shown)?,
            }
        }
        for made in super::exposed::finish_sys(root)? {
            sealed.push(own(made)?);
        }
    }
    let cpufreq = cpufreq_clusters(root);
    if view.sandboxed {
        sealed.extend(cpufreq.map(own).transpose()?);
    }
    for dir in &view.packages {
        bind_package(root, dir)?;
    }
    if let Some(shared) = &view.shared {
        let dst = at(root, shared);
        fs::create_dir_all(&dst)?;
        bind_ro(shared, &dst)?;
        mount(None, &dst, None, libc::MS_SHARED, None)?;
    }
    hide_su(root)?;
    let emulated = root.join("storage/emulated/0");
    storage(root, &emulated, &view.storage)?;

    let mut android = vec![(at(root, &view.prefix.join("data")), "data", true)];
    for to in ["sdcard", "storage/self/primary"] {
        android.push((emulated.clone(), to, true));
    }
    let framework = view.prefix.join("system/framework");
    if framework.is_dir() {
        android.push((framework, "system/framework", !view.sandboxed));
    }
    fs::create_dir(root.join("system"))?;
    tmpfs(&root.join("system"), c"mode=0755")?;
    for (src, to, writable) in android {
        let dst = root.join(to);
        fs::create_dir_all(&dst)?;
        match writable {
            true => bind(&src, &dst)?,
            false => bind_ro(&src, &dst)?,
        }
    }
    // The prefix's `data/media` (every app's shared storage, and the app-only storages)
    // that `/data` shows: empty, and mode 0, closed to a sandboxed app (it has no
    // capabilities).
    sealed_tmpfs(&root.join("data/media"), c"mode=0000")?;
    // A sandboxed view's prefix is a tmpfs without it.
    super::paths::user_link(&root.join("data"))?;
    // Mode 0111: Android's (0771, of `shell`) an app passes through but can't list.
    sealed_tmpfs(&root.join("data/local/tmp"), c"mode=0111")?;
    if view.sandboxed {
        // `/data` binds the hidden prefix's `data`, with its `data/app` under it.
        sealed.extend([own(root.join("data"))?, own(root.join("data/app"))?]);
    }
    for (src, dst) in &view.elsewhere {
        if src.exists() {
            let dst = at(root, dst);
            mountpoint(src, &dst)?;
            bind_ro(src, &dst)?;
        }
    }
    system_bin(&root.join("system/bin"), &view.properties, view.machine)?;
    build_prop(&root.join("system/build.prop"), &view.properties)?;
    make_links(root, &view.links)?;
    // Read-only as Android's; the framework bound in keeps its own flags.
    remount_ro(&root.join("system"))?;
    let vendor = root.join("vendor");
    fs::create_dir(&vendor)?;
    tmpfs(&vendor, c"mode=0755")?;
    build_prop(&vendor.join("build.prop"), &view.properties)?;
    remount_ro(&vendor)?;
    let unlisted: Vec<PathBuf> = (view.unlisted.iter())
        .map(|dir| at(root, dir))
        .filter(|dst| dst.symlink_metadata().is_ok_and(|m| m.is_dir()))
        .collect();
    // All first: a mount made read-only next holds some (`/data/data` in `/data`).
    for dst in &unlisted {
        use std::os::unix::fs::PermissionsExt as _;
        fs::set_permissions(dst, fs::Permissions::from_mode(0o111))?;
    }
    for dst in &unlisted {
        // A dir in a mount (`/data/data`) is sealed with it.
        if !mount_of(dst)?.1 {
            continue;
        }
        let flags = libc::MS_BIND | libc::MS_REMOUNT | libc::MS_RDONLY;
        match mount(
            None,
            dst,
            None,
            flags | libc::MS_NOSUID | libc::MS_NODEV,
            None,
        ) {
            // Not a mount after all (a kernel without `STATX_ATTR_MOUNT_ROOT`).
            Err(e) if e.kind() == io::ErrorKind::InvalidInput => {}
            r => r?,
        }
    }
    // Each is still the mount made for it: covered, `seal` would make what covers it
    // read-only (or fail), and leave the view's own writable under it.
    for (path, id) in &sealed {
        let (now, _) = mount_of(path)?;
        if now != *id {
            return Err(Error::other(format!(
                "{}: the view's own mount is covered by {}",
                path.display(),
                describe_mount(now)
            )));
        }
    }
    Ok(sealed.into_iter().map(|(path, _)| path).collect())
}

/// What [`build`] mounts at a host path of a sandboxed view, besides its built dirs.
enum Step<'a> {
    /// A path bound back at its own path, read-write or not ([`View::ro`], [`View::rw`]).
    Back(&'a Path, bool),
    /// A host dir covered with an empty tmpfs ([`View::hide`]), by its canonical path: a
    /// mount follows links, and the view's mount is then at the path they lead to.
    Hide(PathBuf),
    /// The prefix's `data/app`: the shared tmpfs of app dirs.
    Apps(PathBuf),
    /// The prefix's `data/system`: the app's view of it ([`View::system`]).
    System(PathBuf, &'a Path),
    /// What the view shows of a dir the reduction covers (`super::exposed`).
    Expose(super::exposed::Shown),
}

/// `view`'s [`Step`]s in the one order that keeps each where it belongs: by depth, so a path
/// bound back under a hidden dir lands on its tmpfs, and a hidden dir or the prefix's own
/// mounts under a path bound back (an output path in a folder that holds the prefix) land on
/// that bind; at one depth, binds first, so none covers a hide or the prefix's own mounts at
/// its path.
fn steps(view: &View) -> Vec<Step<'_>> {
    let mut steps: Vec<Step> = (view.hide.iter())
        .map(|p| Step::Hide(p.canonicalize().unwrap_or_else(|_| p.clone())))
        .collect();
    steps.extend(view.ro.iter().map(|p| Step::Back(p, false)));
    steps.extend(view.rw.iter().map(|p| Step::Back(p, true)));
    steps.push(Step::Apps(view.prefix.join("data/app")));
    if let Some(system) = &view.system {
        steps.push(Step::System(view.prefix.join("data/system"), system));
    }
    // Never under a hidden dir but the covered dir itself: it would uncover part of it.
    let hidden: Vec<PathBuf> = (steps.iter())
        .filter_map(|s| match s {
            Step::Hide(p) if !super::exposed::COVERED.iter().any(|c| p == Path::new(c)) => {
                Some(p.clone())
            }
            _ => None,
        })
        .collect();
    steps.extend(
        (super::exposed::shown().into_iter())
            .filter(|s| !hidden.iter().any(|h| s.path().starts_with(h)))
            .map(Step::Expose),
    );
    steps.sort_by_key(|step| match step {
        Step::Back(p, _) => (p.components().count(), 0),
        Step::Expose(s) => (s.path().components().count(), 0),
        Step::Hide(p) | Step::Apps(p) | Step::System(p, _) => (p.components().count(), 1),
    });
    steps
}

/// `path` with the id of the mount it was made on, for [`build`]'s check.
fn own(path: PathBuf) -> io::Result<(PathBuf, u64)> {
    let (id, _) = mount_of(&path)?;
    Ok((path, id))
}

/// The id of the mount `path` lies on, and whether `path` is that mount's root (`statx(2)`,
/// Linux 5.8; before it, `(0, true)`: nothing to check).
fn mount_of(path: &Path) -> io::Result<(u64, bool)> {
    // SAFETY: statx(2) into a zeroed struct of the right type, with a NUL-terminated path.
    let mut st: libc::statx = unsafe { std::mem::zeroed() };
    // SAFETY: as above.
    let r = unsafe {
        libc::statx(
            libc::AT_FDCWD,
            c(path).as_ptr(),
            libc::AT_SYMLINK_NOFOLLOW,
            libc::STATX_MNT_ID,
            &mut st,
        )
    };
    check(r, || format!("statx {}", path.display()))?;
    let id = match st.stx_mask & libc::STATX_MNT_ID {
        0 => 0,
        _ => st.stx_mnt_id,
    };
    let root_attr = libc::STATX_ATTR_MOUNT_ROOT as u64;
    let is_root = st.stx_attributes_mask & root_attr == 0 || st.stx_attributes & root_attr != 0;
    Ok((id, is_root))
}

/// Mount `id` as `/proc/self/mountinfo` lists it: its file system, source, the dir of it
/// mounted and where.
fn describe_mount(id: u64) -> String {
    let info = fs::read_to_string("/proc/self/mountinfo").unwrap_or_default();
    let want = id.to_string();
    let Some(line) = info.lines().find(|l| l.split(' ').next() == Some(&want)) else {
        return format!("mount {id}");
    };
    let fields: Vec<&str> = line.split(' ').collect();
    let after = fields
        .iter()
        .position(|f| *f == "-")
        .map_or(&[][..], |i| &fields[i + 1..]);
    format!(
        "mount {id}: {} {} ({} of it) at {}",
        after.first().unwrap_or(&"?"),
        after.get(1).unwrap_or(&"?"),
        fields.get(3).unwrap_or(&"?"),
        fields.get(4).unwrap_or(&"?"),
    )
}

/// Makes `mounts` ([`build`]'s) read-only in the current mount namespace, an app process's
/// own, before it pivots; what is mounted on them keeps its own flags. Each must be a mount
/// of its own ([`build`] checks it is the one made for it): one that is not is a bug in
/// [`build`], and fails here, naming the mount it lies on, rather than staying writable.
pub(super) fn seal(mounts: &[PathBuf]) -> io::Result<()> {
    mounts.iter().try_for_each(|m| {
        let (id, is_root) = mount_of(m)?;
        if !is_root {
            return Err(Error::other(format!(
                "seal {}: not a mount of its own, it lies on {}",
                m.display(),
                describe_mount(id)
            )));
        }
        remount_ro(m)
    })
}

/// The host's cpufreq policies, relative to the root.
const CPUFREQ: &str = "sys/devices/system/cpu/cpufreq";

/// Shows one of the host's cpufreq policies per cluster (CPUs of one maximum frequency) at
/// [`CPUFREQ`] in the view at `root`, the first of each. A phone's kernel has one policy per
/// cluster (a few); a desktop's has one per CPU, and native code sized for a phone's overruns
/// its arrays on many (TikTok's `libzoin.so` keeps 16 on its stack, then aborts on 24).
/// Failing, the app still starts, with a warning. Returns the tmpfs mounted there, if any
/// (also when a step after it failed), which a sandboxed app's processes seal ([`seal`]).
fn cpufreq_clusters(root: &Path) -> Option<PathBuf> {
    let mut made = None;
    if let Err(e) = cluster_policies(root, &mut made) {
        eprintln!("W/droiduin: native code sees one cpufreq policy per CPU: {e}");
    }
    made
}

fn cluster_policies(root: &Path, made: &mut Option<PathBuf>) -> io::Result<()> {
    let host = Path::new("/").join(CPUFREQ);
    let Ok(entries) = fs::read_dir(&host) else {
        return Ok(());
    };
    let mut policies: Vec<(u32, PathBuf)> = entries
        .filter_map(|e| {
            let path = e.ok()?.path();
            let n = path
                .file_name()?
                .to_str()?
                .strip_prefix("policy")?
                .parse()
                .ok()?;
            Some((n, path))
        })
        .collect();
    policies.sort_unstable();
    let dst = root.join(CPUFREQ);
    if !dst.is_dir() {
        return Ok(());
    }
    tmpfs(&dst, c"mode=0755")?;
    *made = Some(dst.clone());
    let mut clusters = Vec::new();
    for (_, policy) in policies {
        let max = fs::read_to_string(policy.join("cpuinfo_max_freq")).unwrap_or_default();
        if clusters.contains(&max) {
            continue;
        }
        clusters.push(max);
        let to = dst.join(policy.file_name().unwrap_or_default());
        fs::create_dir(&to)?;
        bind_ro(&policy, &to)?;
    }
    remount_ro(&dst)
}

/// Binds another installed package's app dir `dir` (missing: nothing) at its own path in
/// the view at `root`, read-only, with its process's cache dir (`host-cache`) covered.
///
/// A bind made earlier in the run stays when the package is uninstalled, holding its
/// removed dir; nothing mounts on a removed dir (`ENOENT`), so that one is detached first,
/// and a reinstall then binds the new dir.
pub(super) fn bind_package(root: &Path, dir: &Path) -> io::Result<()> {
    if !dir.is_dir() {
        return Ok(());
    }
    let dst = at(root, dir);
    // SAFETY: umount2(2) with a NUL-terminated path; it fails (EINVAL) where nothing is
    // mounted, which is fine.
    unsafe { libc::umount2(c(&dst).as_ptr(), libc::MNT_DETACH) };
    fs::create_dir_all(&dst)?;
    bind_ro(dir, &dst)?;
    let cache = dst.join(super::APP_CACHE);
    if cache.is_dir() {
        tmpfs(&cache, c"mode=0755")?;
    }
    Ok(())
}

/// A `/dev` with the basic nodes, the GPU's, a private `/dev/shm` and the fd links; no
/// terminals, cameras, input or raw USB devices.
fn dev(dev: &Path) -> io::Result<()> {
    tmpfs(dev, c"mode=0755")?;
    let mut nodes: Vec<PathBuf> = ["null", "zero", "full", "random", "urandom", "dri"]
        .iter()
        .map(|n| Path::new("/dev").join(n))
        .collect();
    for entry in fs::read_dir("/dev")?.flatten() {
        if entry.file_name().as_bytes().starts_with(b"nvidia") {
            nodes.push(entry.path());
        }
    }
    for src in nodes {
        if src.exists() {
            let dst = dev.join(src.file_name().unwrap_or_default());
            mountpoint(&src, &dst)?;
            bind(&src, &dst)?;
        }
    }
    let shm = dev.join("shm");
    fs::create_dir(&shm)?;
    tmpfs(&shm, c"mode=1777")?;
    for (name, target) in [
        ("fd", "/proc/self/fd"),
        ("stdin", "/proc/self/fd/0"),
        ("stdout", "/proc/self/fd/1"),
        ("stderr", "/proc/self/fd/2"),
    ] {
        std::os::unix::fs::symlink(target, dev.join(name))?;
    }
    Ok(())
}

/// Shows the app's storage ([`Storage`]) at `media` in the view at `root`.
fn storage(root: &Path, media: &Path, s: &Storage) -> io::Result<()> {
    fs::create_dir_all(&s.root)?;
    for rel in &s.own {
        fs::create_dir_all(s.media0.join(rel))?;
    }
    // The apps' dirs are staged first: what is mounted next may cover them.
    let stage = root.join(".stage");
    let staged: Vec<(&PathBuf, PathBuf)> = (s.own.iter().chain(&s.shown).enumerate())
        .map(|(i, rel)| (rel, stage.join(i.to_string())))
        .collect();
    for (rel, dir) in &staged {
        fs::create_dir_all(dir)?;
        bind(&s.media0.join(rel), dir)?;
    }
    fs::create_dir_all(media)?;
    bind(&s.root, media)?;
    if s.hide_others {
        for others in s.own.iter().filter_map(|rel| rel.parent()) {
            let others = media.join(others);
            fs::create_dir_all(&others)?;
            tmpfs(&others, c"mode=0755")?;
        }
    }
    for (rel, dir) in &staged {
        let dst = media.join(rel);
        fs::create_dir_all(&dst)?;
        bind(dir, &dst)?;
        // SAFETY: umount2(2) of the stage mounted above.
        check(
            unsafe { libc::umount2(c(dir).as_ptr(), libc::MNT_DETACH) },
            || "unmount the stage".into(),
        )?;
    }
    fs::remove_dir_all(&stage)?;
    if s.hide_others {
        // What an app writes beside the dirs shown would be lost with the tmpfs: refuse it.
        remount_ro(&media.join(super::MEDIA_DIR))?;
    }
    for (name, host) in &s.folders {
        let dst = media.join(name);
        fs::create_dir_all(&dst)?;
        bind(host, &dst)?;
    }
    Ok(())
}

/// What an isolated process's view loses ([`isolate`]); paths as the view shows them.
pub(super) struct IsolatedView {
    /// The app's data dir, at each of its paths: emptied, but for its `lib` link.
    pub data: Vec<PathBuf>,
    /// Covered with an empty tmpfs: shared storage, the runtime and per-run dirs (the host
    /// socket, the bus proxies, the display's sockets), `/tmp`, `/dev/shm`.
    pub hide: Vec<PathBuf>,
    /// Made read-only: the app dir (its code stays readable).
    pub ro: Vec<PathBuf>,
}

/// Takes from the view at `root` what an isolated process must not reach (`view`), in a
/// mount namespace of its own whose mounts no longer propagate to the app's.
pub(super) fn isolate(root: &Path, view: &IsolatedView) -> io::Result<()> {
    mount(
        None,
        Path::new("/"),
        None,
        libc::MS_REC | libc::MS_PRIVATE,
        None,
    )?;
    for dir in &view.data {
        let dst = at(root, dir);
        if !dst.is_dir() {
            continue;
        }
        let lib = fs::read_link(dst.join("lib")).ok();
        tmpfs(&dst, c"mode=0700")?;
        if let Some(target) = lib {
            std::os::unix::fs::symlink(target, dst.join("lib"))?;
        }
    }
    for dir in &view.hide {
        let dst = at(root, dir);
        if dst.is_dir() {
            tmpfs(&dst, c"mode=1777")?;
        }
    }
    for dir in &view.ro {
        let dst = at(root, dir);
        if dst.is_dir() {
            bind_ro(&dst, &dst)?;
        }
    }
    Ok(())
}

/// Mounts a fresh `/proc` in the view; the caller must be in the app's PID namespace.
///
/// It shows a process only the processes it could trace (`hidepid=ptraceable`, Linux 5.8):
/// itself and the children it starts, not the supervisor (PID 1, not dumpable), whose command
/// line names the host's paths and whose mounts are the host's, nor the app's other processes
/// (each in a user namespace of its own, [`lock`]). An Android app finds no `/proc/1` either:
/// its `/proc` hides the processes of other uids.
pub(super) fn proc(root: &Path) -> io::Result<()> {
    mount(
        Some(Path::new("proc")),
        &root.join("proc"),
        Some(c"proc"),
        libc::MS_NOSUID | libc::MS_NODEV | libc::MS_NOEXEC,
        Some(c"hidepid=ptraceable"),
    )
}

/// Makes `root` the root of the current mount namespace and detaches the old one; the
/// working directory is then `/`, as an Android app process's is.
pub(super) fn pivot(root: &Path) -> io::Result<()> {
    std::env::set_current_dir(root)?;
    // SAFETY: pivot_root(".", ".") stacks the old root under the new one; it is detached next.
    let pivoted = check(
        unsafe { libc::syscall(libc::SYS_pivot_root, c".".as_ptr(), c".".as_ptr()) } as i32,
        || "pivot_root".into(),
    );
    if pivoted.is_err() {
        std::env::set_current_dir("/")?;
        return pivoted;
    }
    // SAFETY: umount2(2) on the old root stacked at ".".
    check(
        unsafe { libc::umount2(c".".as_ptr(), libc::MNT_DETACH) },
        || "detach the old root".into(),
    )?;
    // Binds of the root's ancestors carry a copy of the root at its own path; a sandboxed
    // view covers it already.
    // SAFETY: as above; failure (nothing mounted there) is fine.
    unsafe { libc::umount2(c(root).as_ptr(), libc::MNT_DETACH) };
    std::env::set_current_dir("/")
}

/// Seals the current mounts (see the module docs). Single-threaded callers only.
pub(super) fn lock() -> io::Result<()> {
    unshare_user(libc::CLONE_NEWNS)
}

/// Moves the process out of the view's mount namespace while the view stays its root (see
/// the module docs). Single-threaded callers that hold `CAP_SYS_ADMIN` and `CAP_SYS_CHROOT`
/// over the current mount namespace only; the working directory is then `/`.
///
/// The process ends in the namespace it was in, emptied: a tmpfs it can't reach, holding
/// the file of a new copy of the view (which keeps that copy alive, and receiving what is
/// bound into the view later, for as long as a process is in the emptied one). The copy must
/// be the younger of the two: a mount namespace takes only the files of namespaces made
/// after it (mount_namespaces(7)).
pub(super) fn leave_table() -> io::Result<()> {
    let namespace = || fs::File::open("/proc/self/ns/mnt");
    let emptied = namespace()?;
    // SAFETY: unshare(2) of the mount namespace; single-threaded.
    check(unsafe { libc::unshare(libc::CLONE_NEWNS) }, || {
        "unshare".into()
    })?;
    let (view, root) = (namespace()?, fs::File::open("/")?);
    // SAFETY: setns(2) with a descriptor of a mount namespace, open for the call.
    check(
        unsafe { libc::setns(emptied.as_raw_fd(), libc::CLONE_NEWNS) },
        || "setns".into(),
    )?;
    let stage = Path::new("/tmp");
    tmpfs(stage, c"mode=0700")?;
    let held = stage.join("view");
    fs::File::create(&held)?;
    let file = PathBuf::from(format!("/proc/self/fd/{}", view.as_raw_fd()));
    mount(Some(&file), &held, None, libc::MS_BIND, None)?;
    pivot(stage)?;
    // SAFETY: fchdir(2) to the view's root, open for the call, then chroot(2) to it.
    check(unsafe { libc::fchdir(root.as_raw_fd()) }, || {
        "fchdir".into()
    })?;
    check(unsafe { libc::chroot(c".".as_ptr()) }, || "chroot".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// What `sh` prints running the `getprop` script of `properties` with `args`.
    fn run(properties: &[(String, &'static str)], args: &[&str]) -> String {
        let out = std::process::Command::new("sh")
            .args(["-c", &getprop(properties), "getprop"])
            .args(args)
            .output()
            .unwrap();
        assert!(out.status.success() && out.stderr.is_empty(), "{out:?}");
        String::from_utf8(out.stdout).unwrap()
    }

    #[test]
    fn uname_names_the_phones_cpu() {
        let script = uname("aarch64");
        let run = |args: &[&str]| {
            let out = std::process::Command::new("sh")
                .args(["-c", &script, "uname"])
                .args(args)
                .output()
                .unwrap();
            let text = String::from_utf8(out.stdout).unwrap();
            out.status.success().then(|| text.trim_end().to_owned())
        };
        let release = crate::device::KERNEL_RELEASE;
        let version = crate::device::KERNEL_VERSION;
        assert_eq!(run(&[]).unwrap(), "Linux");
        assert_eq!(run(&["-m"]).unwrap(), "aarch64");
        assert_eq!(run(&["-mr"]).unwrap(), format!("{release} aarch64"));
        assert_eq!(run(&["-s", "-m"]).unwrap(), "Linux aarch64");
        let all = format!("Linux localhost {release} {version} aarch64 Toybox");
        assert_eq!(run(&["-a"]).unwrap(), all);
        assert_eq!(run(&["--all"]).unwrap(), all);
        for bad in ["-x", "-mx", "name", "-"] {
            assert_eq!(run(&[bad]), None, "{bad}");
        }
    }

    #[test]
    fn getprop_lists_and_reads() {
        let props = [
            ("ro.build.version.base_os".to_owned(), ""),
            ("ro.product.model".to_owned(), "Pixel 9"),
        ];
        assert_eq!(
            run(&props, &[]),
            "[ro.build.version.base_os]: []\n[ro.product.model]: [Pixel 9]\n"
        );
        assert_eq!(run(&props, &["ro.product.model"]), "Pixel 9\n");
        assert_eq!(run(&props, &["ro.product.model", "x"]), "Pixel 9\n");
        // An empty value reads as an unset one.
        for name in ["ro.build.version.base_os", "nope", "", "ro.product.*"] {
            assert_eq!(run(&props, &[name]), "\n", "{name}");
            assert_eq!(run(&props, &[name, "a  $b"]), "a  $b\n", "{name}");
        }
    }

    #[test]
    fn links_stay_in_the_views_own_dirs() {
        let root = std::env::temp_dir().join(format!("droiduin-view-{}", std::process::id()));
        let links = [
            ("/system/bin/linker64".into(), "arm64/linker64".into()),
            ("/opt/link".into(), "target".into()),
        ];
        make_links(&root, &links).unwrap();
        make_links(&root, &links).unwrap();
        let made = fs::read_link(root.join("system/bin/linker64"));
        let outside = root.join("opt").exists();
        fs::remove_dir_all(&root).unwrap();
        assert_eq!(made.unwrap(), Path::new("arm64/linker64"));
        assert!(!outside);
    }

    /// Names and values reach the output as they are, never the shell.
    #[test]
    fn getprop_quotes() {
        let values = [
            "it's '$(echo no)' `echo no`",
            "a  \"b\" \\n %s $HOME ${1} ;; esac",
            "*) ]: [ \\",
            "two\nlines; exit 1",
            "'; exit 1; '",
            "é 日本",
        ];
        for value in values {
            let props = [("a'b) *".to_owned(), value)];
            assert_eq!(run(&props, &["a'b) *"]), format!("{value}\n"));
            assert_eq!(run(&props, &[]), format!("[a'b) *]: [{value}]\n"));
        }
    }

    /// The script answers each property of a device, a phone profile's here, as the app's
    /// own reads do.
    #[test]
    fn getprop_of_a_profile() {
        let pixel = settings::Identity::from_key("pixel_9").unwrap();
        let props = crate::device::Device::new(pixel, true).properties();
        let lines: String = (props.iter())
            .map(|(k, v)| format!("[{k}]: [{v}]\n"))
            .collect();
        assert_eq!(run(&props, &[]), lines);
        assert_eq!(run(&props, &["ro.product.model"]), "Pixel 9\n");
        assert_eq!(run(&props, &["ro.build.version.sdk"]), "35\n");
    }
}
