//! The bionic compatibility shim: the system libraries an NDK library may name in
//! `DT_NEEDED`, and what each of their symbols binds to.
//!
//! A lookup asks the translated functions first ([`bionic`], [`stdio`], [`signal`],
//! [`netdb`], [`sem`], [`pattern`], [`dl`], [`log`], [`android`]), refuses the names whose bionic ABI differs from glibc's and that have no
//! translation yet ([`UNSUPPORTED`]), then forwards to the host library with the same ABI
//! (`dlsym` on its own handle, never `RTLD_DEFAULT`, so nothing else in the process, such
//! as libjvm or Skia, answers). See the parent module for which ABIs match and why.

mod android;
mod bionic;
mod dl;
mod log;
mod netdb;
mod pattern;
mod sem;
mod signal;
mod stdio;

use std::{ffi::CString, sync::OnceLock};

pub(crate) use android::set_vm;

/// A bionic system library, and the host library that implements its ABI, if any.
pub(crate) struct SystemLib {
    pub name: &'static str,
    host: Option<&'static str>,
    handle: OnceLock<usize>,
}

const fn sys(name: &'static str, host: Option<&'static str>) -> SystemLib {
    SystemLib {
        name,
        host,
        handle: OnceLock::new(),
    }
}

/// The NDK's stable system libraries that apps link against and we provide.
static SYSTEM_LIBS: [SystemLib; 9] = [
    sys("libc.so", Some("libc.so.6")),
    sys("libm.so", Some("libm.so.6")),
    // glibc 2.34+ has dlopen and friends in libc; ours come from the translated table.
    sys("libdl.so", Some("libc.so.6")),
    sys("liblog.so", None),
    sys("libandroid.so", None),
    sys("libjnigraphics.so", None),
    sys("libnativewindow.so", None),
    sys("libz.so", Some("libz.so.1")),
    // Bionic's minimal libstdc++ (operator new/delete, __cxa_guard_*): Itanium C++ ABI,
    // the same in the host's.
    sys("libstdc++.so", Some("libstdc++.so.6")),
];

/// The system library named `name` (a file name such as `libc.so`).
pub(crate) fn system_lib(name: &str) -> Option<&'static SystemLib> {
    SYSTEM_LIBS.iter().find(|l| l.name == name)
}

/// The system library `handle` points at, if it is one (for `dlsym`).
fn system_lib_at(handle: usize) -> Option<&'static SystemLib> {
    SYSTEM_LIBS
        .iter()
        .find(|l| std::ptr::from_ref(*l) as usize == handle)
}

/// Bionic functions whose ABI differs from glibc's and that have no translation yet: they
/// fail to bind (naming the symbol) instead of corrupting memory at run time.
const UNSUPPORTED: &[&[u8]] = &[
    // posix_spawnattr_t / posix_spawn_file_actions_t are pointers on bionic, structs of 336
    // and 80 bytes on glibc.
    b"posix_spawn",
    b"posix_spawnp",
    b"posix_spawnattr_init",
    b"posix_spawnattr_destroy",
    b"posix_spawnattr_setflags",
    b"posix_spawnattr_setsigmask",
    b"posix_spawnattr_setsigdefault",
    b"posix_spawn_file_actions_init",
    b"posix_spawn_file_actions_destroy",
    b"posix_spawn_file_actions_addopen",
    b"posix_spawn_file_actions_addclose",
    b"posix_spawn_file_actions_adddup2",
    // struct mallinfo has size_t fields on bionic, int on glibc (returned by value).
    b"mallinfo",
];

/// What `name` binds to in system library `lib`.
pub(crate) fn lookup(lib: &SystemLib, name: &[u8]) -> Option<usize> {
    if let Some(a) = bionic::lookup(name)
        .or_else(|| stdio::lookup(name))
        .or_else(|| signal::lookup(name))
        .or_else(|| netdb::lookup(name))
        .or_else(|| sem::lookup(name))
        .or_else(|| pattern::lookup(name))
        .or_else(|| dl::lookup(name))
        .or_else(|| log::lookup(name))
        .or_else(|| android::lookup(name))
    {
        return Some(a);
    }
    if UNSUPPORTED.contains(&name) {
        return None;
    }
    host_symbol(lib, name)
}

/// `name` in `lib`'s host library.
fn host_symbol(lib: &SystemLib, name: &[u8]) -> Option<usize> {
    let handle = *lib.handle.get_or_init(|| {
        let Some(host) = lib.host else { return 0 };
        let host = CString::new(host).unwrap_or_default();
        // SAFETY: dlopen of a host system library by soname; it stays loaded.
        unsafe { ::libc::dlopen(host.as_ptr(), ::libc::RTLD_NOW | ::libc::RTLD_LOCAL) as usize }
    });
    if handle == 0 {
        return None;
    }
    let name = CString::new(name).ok()?;
    // SAFETY: dlsym on a handle dlopen returned.
    let a = unsafe { ::libc::dlsym(handle as *mut _, name.as_ptr()) } as usize;
    (a != 0).then_some(a)
}

/// The glibc function `name` (for the translations that call a differently named one).
fn glibc(name: &str) -> usize {
    host_symbol(&SYSTEM_LIBS[0], name.as_bytes()).unwrap_or(0)
}
