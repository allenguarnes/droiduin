//! Bionic's `libdl` (also exported by its `libc`): `dlopen`, `dlsym`, `dladdr`, `dlerror`,
//! `dlclose` and `dl_iterate_phdr` over the libraries our loader mapped, falling back to
//! glibc's for host objects (so libc++'s unwinder also sees the JVM's frames' objects), and
//! `android_get_exported_namespace` (no linker namespaces here: always null). The process's
//! own `dladdr` (exported by the executable, in place of glibc's) answers for our libraries
//! too, for host code such as the JVM's fatal error report.
//!
//! Handles are a `Library` or a `SystemLib` address, or [`DEFAULT`] for `dlopen(NULL)`.
//! `RTLD_DEFAULT` is 0 and `RTLD_NEXT` -1 on bionic LP64, as on glibc. `RTLD_NEXT` searches
//! the libraries loaded after the caller's (load order standing in for bionic's global then
//! local group order), so an interposer's `dlsym(RTLD_NEXT, "open")` never finds itself;
//! `dlsym` and `dlvsym` find their caller through its return address. `RTLD_NOLOAD` only
//! finds what is loaded. Libraries never unload, so `RTLD_NODELETE` holds for all.
//! `RTLD_GLOBAL` puts the library and the ones it needed in the global group, where every
//! later load's imports look first (`ndk::make_global`), also when it was loaded already.
//!
//! `android_dlopen_ext` loads from the descriptor (and offset) of its extended info with
//! `ANDROID_DLEXT_USE_LIBRARY_FD` (`_OFFSET`), mapped straight from it, and honors
//! `ANDROID_DLEXT_FORCE_LOAD`. The rest load by name as `dlopen` does. A library loaded with
//! `ANDROID_DLEXT_RESERVED_ADDRESS` goes at the start of the caller's reserved space (failing
//! when it needs more; `_HINT`: anywhere then), as Chromium's linker and WebView's shared-RELRO
//! region place it; its dependencies go wherever the kernel maps them
//! (`RESERVED_ADDRESS_RECURSIVE` is not followed). There are no linker namespaces
//! (`USE_NAMESPACE`), and RELRO sharing (`WRITE_RELRO`, `USE_RELRO`) is skipped, which only
//! costs that memory saving.
//!
//! Spec references: POSIX `dlopen`/`dlsym`/`dlerror`; bionic `libc/include/dlfcn.h`,
//! `android/dlext.h`, `link.h` (`struct dl_phdr_info`, the same 64 bytes as glibc's),
//! `linker/linker.cpp` (`do_dlopen`'s checks of the extended info) @ android-15.0.0_r36.

use std::{
    cell::RefCell,
    ffi::{CStr, CString, c_char, c_int, c_void},
    ptr,
    sync::OnceLock,
};

use crate::ndk::{self, Reservation, library::Library};

use super::{system_lib, system_lib_at};

/// `dlopen(NULL)`: the global scope.
static DEFAULT: u8 = 0;

/// Bionic's LP64 `RTLD_NOLOAD` and `RTLD_GLOBAL`, as glibc's.
const RTLD_NOLOAD: c_int = 4;
const RTLD_GLOBAL: c_int = 0x100;

/// `android_dlextinfo` (LP64).
#[repr(C)]
struct DlextInfo {
    flags: u64,
    reserved_addr: *mut c_void,
    reserved_size: usize,
    relro_fd: c_int,
    library_fd: c_int,
    library_fd_offset: i64,
    library_namespace: *mut c_void,
}

/// `ANDROID_DLEXT_*` flags.
const RESERVED_ADDRESS: u64 = 0x1;
const RESERVED_ADDRESS_HINT: u64 = 0x2;
const USE_LIBRARY_FD: u64 = 0x10;
const USE_LIBRARY_FD_OFFSET: u64 = 0x20;
const FORCE_LOAD: u64 = 0x40;

thread_local! {
    static ERROR: RefCell<Option<CString>> = const { RefCell::new(None) };
}

pub(super) fn set_error(msg: String) {
    ERROR.with(|e| *e.borrow_mut() = Some(CString::new(msg).unwrap_or_default()));
}

/// `struct dl_phdr_info`.
#[repr(C)]
struct PhdrInfo {
    addr: usize,
    name: *const c_char,
    phdr: *const c_void,
    phnum: u16,
    adds: u64,
    subs: u64,
    tls_modid: usize,
    tls_data: *mut c_void,
}

/// `Dl_info`.
#[repr(C)]
struct DlInfo {
    fname: *const c_char,
    fbase: *mut c_void,
    sname: *const c_char,
    saddr: *mut c_void,
}

type PhdrCallback = unsafe extern "C" fn(*mut PhdrInfo, usize, *mut c_void) -> c_int;

unsafe extern "C" {
    fn dl_iterate_phdr(cb: PhdrCallback, data: *mut c_void) -> c_int;
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"dlopen" => b_dlopen as *const () as usize,
        b"android_dlopen_ext" => b_android_dlopen_ext as *const () as usize,
        // The version is ignored, so the trampoline may overwrite dlvsym's in %rdx.
        b"dlsym" | b"dlvsym" => b_dlsym as *const () as usize,
        b"dladdr" => b_dladdr as *const () as usize,
        b"dlerror" => b_dlerror as *const () as usize,
        b"dlclose" => b_dlclose as *const () as usize,
        b"dl_iterate_phdr" => b_dl_iterate_phdr as *const () as usize,
        b"android_get_exported_namespace" => get_exported_namespace as *const () as usize,
        // The linker's own entry points behind libdl, which take the caller's address
        // (namespace selection on Android, ignored here); Meta's loaders call them directly.
        b"__loader_dlopen" => b_dlopen as *const () as usize,
        b"__loader_android_dlopen_ext" => b_android_dlopen_ext as *const () as usize,
        b"__loader_dlsym" => dlsym_from as *const () as usize,
        b"__loader_dlvsym" => loader_dlvsym as *const () as usize,
        b"__loader_dladdr" => b_dladdr as *const () as usize,
        b"__loader_dlerror" => b_dlerror as *const () as usize,
        b"__loader_dlclose" => b_dlclose as *const () as usize,
        b"__loader_dl_iterate_phdr" => b_dl_iterate_phdr as *const () as usize,
        b"__loader_android_get_exported_namespace" => get_exported_namespace as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `name` is null or NUL-terminated.
unsafe extern "C" fn b_dlopen(name: *const c_char, flags: c_int) -> *mut c_void {
    if name.is_null() {
        return ptr::from_ref(&DEFAULT) as *mut c_void;
    }
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) }.to_string_lossy();
    let base = name.rsplit('/').next().unwrap_or(&name);
    if let Some(sys) = system_lib(base) {
        return ptr::from_ref(sys) as *mut c_void;
    }
    if flags & RTLD_NOLOAD != 0 {
        let found = ndk::find_loaded(&name).ok_or_else(|| {
            format!("library \"{name}\" wasn't loaded and RTLD_NOLOAD prevented it")
        });
        return opened(found, flags);
    }
    opened(ndk::find_or_load(&name), flags)
}

/// The handle for a `dlopen` result, made global with `RTLD_GLOBAL`; null with the error set.
fn opened(lib: Result<&'static Library, String>, flags: c_int) -> *mut c_void {
    match lib {
        Ok(lib) => {
            if flags & RTLD_GLOBAL != 0 {
                ndk::make_global(lib);
            }
            ptr::from_ref(lib) as *mut c_void
        }
        Err(e) => {
            set_error(format!("dlopen failed: {e}"));
            ptr::null_mut()
        }
    }
}

/// # Safety
/// As [`b_dlopen`]; `info` is null or an `android_dlextinfo`.
unsafe extern "C" fn b_android_dlopen_ext(
    name: *const c_char,
    flags: c_int,
    info: *const DlextInfo,
) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(info) = (unsafe { info.as_ref() }) else {
        // SAFETY: per the contract.
        return unsafe { b_dlopen(name, flags) };
    };
    if info.flags & RESERVED_ADDRESS != 0 && info.flags & RESERVED_ADDRESS_HINT != 0 {
        set_error(
            "dlopen failed: invalid extended flag combination (ANDROID_DLEXT_RESERVED_ADDRESS \
             + ANDROID_DLEXT_RESERVED_ADDRESS_HINT)"
                .into(),
        );
        return ptr::null_mut();
    }
    let at =
        (info.flags & (RESERVED_ADDRESS | RESERVED_ADDRESS_HINT) != 0).then_some(Reservation {
            addr: info.reserved_addr as usize,
            size: info.reserved_size,
            hint: info.flags & RESERVED_ADDRESS_HINT != 0,
        });
    if info.flags & USE_LIBRARY_FD == 0 || name.is_null() {
        if info.flags & USE_LIBRARY_FD_OFFSET != 0 {
            set_error(
                "dlopen failed: invalid extended flag combination \
                 (ANDROID_DLEXT_USE_LIBRARY_FD_OFFSET without ANDROID_DLEXT_USE_LIBRARY_FD)"
                    .into(),
            );
            return ptr::null_mut();
        }
        if at.is_none() || name.is_null() {
            // SAFETY: per the contract.
            return unsafe { b_dlopen(name, flags) };
        }
        // SAFETY: per the contract.
        let name = unsafe { CStr::from_ptr(name) }.to_string_lossy();
        let base = name.rsplit('/').next().unwrap_or(&name);
        if let Some(sys) = system_lib(base) {
            return ptr::from_ref(sys) as *mut c_void;
        }
        return opened(ndk::find_or_load_in(&name, at), flags);
    }
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) }.to_string_lossy();
    let offset = if info.flags & USE_LIBRARY_FD_OFFSET != 0 {
        info.library_fd_offset
    } else {
        0
    };
    if offset < 0 {
        set_error(format!(
            "dlopen failed: file offset for the library \"{name}\" is negative: {offset}"
        ));
        return ptr::null_mut();
    }
    let base = name.rsplit('/').next().unwrap_or(&name);
    if let Some(sys) = system_lib(base) {
        return ptr::from_ref(sys) as *mut c_void;
    }
    let force = info.flags & FORCE_LOAD != 0;
    opened(
        ndk::load_fd(&name, info.library_fd, offset as u64, force, at),
        flags,
    )
}

/// There are no linker namespaces here: every name is unknown, which bionic answers with
/// null, and callers then load without one (`android_dlopen_ext` ignores it anyway).
extern "C" fn get_exported_namespace(_name: *const c_char) -> *mut c_void {
    ptr::null_mut()
}

/// The library a handle from [`b_dlopen`] refers to, if it is one of ours.
fn handle_lib(handle: usize) -> Option<&'static Library> {
    let mut i = 0;
    while let Some(l) = ndk::library(i) {
        if ptr::from_ref(l) as usize == handle {
            return Some(l);
        }
        i += 1;
    }
    None
}

/// `dlsym(handle, name)`: [`dlsym_from`] with the caller's return address.
///
/// # Safety
/// `name` is NUL-terminated.
#[unsafe(naked)]
pub(super) unsafe extern "C" fn b_dlsym(handle: *mut c_void, name: *const c_char) -> *mut c_void {
    #[cfg(target_arch = "x86_64")]
    std::arch::naked_asm!("mov rdx, [rsp]", "jmp {f}", f = sym dlsym_from);
    #[cfg(target_arch = "aarch64")]
    std::arch::naked_asm!("mov x2, x30", "b {f}", f = sym dlsym_from);
}

/// `__loader_dlvsym(handle, name, version, caller)`; the version is ignored.
///
/// # Safety
/// As [`dlsym_from`].
unsafe extern "C" fn loader_dlvsym(
    handle: *mut c_void,
    name: *const c_char,
    _version: *const c_char,
    caller: usize,
) -> *mut c_void {
    // SAFETY: per the contract.
    unsafe { dlsym_from(handle, name, caller) }
}

/// `dlsym` called from the code at `caller` (`__loader_dlsym`).
///
/// # Safety
/// `name` is NUL-terminated.
unsafe extern "C" fn dlsym_from(
    handle: *mut c_void,
    name: *const c_char,
    caller: usize,
) -> *mut c_void {
    // SAFETY: per the contract.
    let sym = unsafe { CStr::from_ptr(name) }.to_bytes();
    let h = handle as usize;
    let found = if h == usize::MAX {
        // A caller outside our libraries (the JVM, the shim) has every library after it.
        ndk::lookup_default(ndk::library_at(caller), sym)
    } else if h == 0 || h == ptr::from_ref(&DEFAULT) as usize {
        ndk::lookup_default(None, sym)
    } else if let Some(sys) = system_lib_at(h) {
        super::lookup(sys, sym)
    } else if let Some(lib) = handle_lib(h) {
        ndk::lookup_from(lib, sym)
    } else {
        set_error("dlsym: invalid handle".into());
        return ptr::null_mut();
    };
    match found {
        Some(a) => a as *mut c_void,
        None => {
            set_error(format!(
                "undefined symbol: {}",
                String::from_utf8_lossy(sym)
            ));
            ptr::null_mut()
        }
    }
}

/// Bionic's `dladdr`, for the app's libraries.
///
/// # Safety
/// `info` points to a writable `Dl_info`.
unsafe extern "C" fn b_dladdr(addr: *const c_void, info: *mut DlInfo) -> c_int {
    match ndk::library_at(addr as usize) {
        // SAFETY: per the contract.
        Some(lib) => unsafe { describe(lib, addr as usize, info) },
        // SAFETY: per the contract.
        None => unsafe { host_dladdr(addr, info) },
    }
}

/// The process's `dladdr`: the executable exports it (`build.rs`), so it takes the place of
/// glibc's for host libraries too, and answers for our libraries as well. The JVM's fatal
/// error report names a native frame's library and symbol through `dladdr` ("Problematic
/// frame: C [libfoo.so+0x1234] foo+0x12", its native stack and register mapping), and runs
/// in a signal handler, so this never waits for a load in progress (glibc's answer then).
///
/// # Safety
/// `info` points to a writable `Dl_info`.
#[unsafe(no_mangle)]
unsafe extern "C" fn dladdr(addr: *const c_void, info: *mut DlInfo) -> c_int {
    match ndk::library_at_nonblocking(addr as usize) {
        // SAFETY: per the contract.
        Some(lib) => unsafe { describe(lib, addr as usize, info) },
        // SAFETY: per the contract.
        None => unsafe { host_dladdr(addr, info) },
    }
}

/// Fills `info` for `addr` in `lib`: its path and load bias, and the nearest exported symbol
/// at or below `addr`.
///
/// # Safety
/// `info` points to a writable `Dl_info`.
unsafe fn describe(lib: &'static Library, addr: usize, info: *mut DlInfo) -> c_int {
    let (sname, saddr) = lib
        .symbol_at(addr)
        .map_or((ptr::null(), 0), |(n, a)| (n.as_ptr(), a));
    // SAFETY: per the contract; the strings live as long as the library (forever).
    unsafe {
        *info = DlInfo {
            fname: lib.c_path.as_ptr(),
            fbase: lib.bias as *mut c_void,
            sname,
            saddr: saddr as *mut c_void,
        };
    }
    1
}

/// glibc's `dladdr`, the next definition after ours ([`dladdr`] shadows it in this
/// executable): it answers for host objects.
///
/// # Safety
/// `info` points to a writable `Dl_info`.
unsafe fn host_dladdr(addr: *const c_void, info: *mut DlInfo) -> c_int {
    static HOST: OnceLock<usize> = OnceLock::new();
    // SAFETY: dlsym(RTLD_NEXT) of a libc function by name.
    let f = *HOST
        .get_or_init(|| unsafe { ::libc::dlsym(::libc::RTLD_NEXT, c"dladdr".as_ptr()) } as usize);
    if f == 0 {
        return 0;
    }
    // SAFETY: glibc's dladdr, whose Dl_info has the same layout; per the contract.
    unsafe {
        let f: unsafe extern "C" fn(*const c_void, *mut DlInfo) -> c_int = std::mem::transmute(f);
        f(addr, info)
    }
}

/// The pending error message, cleared by reading it. The string stays valid until the
/// thread's next `dl*` error, as POSIX allows.
extern "C" fn b_dlerror() -> *const c_char {
    thread_local! {
        static LAST: RefCell<Option<CString>> = const { RefCell::new(None) };
    }
    let e = ERROR.with(|e| e.borrow_mut().take());
    LAST.with(|l| {
        let mut l = l.borrow_mut();
        *l = e;
        l.as_ref().map_or(ptr::null(), |s| s.as_ptr())
    })
}

extern "C" fn b_dlclose(_handle: *mut c_void) -> c_int {
    // Libraries stay loaded, as most do on Android.
    0
}

/// # Safety
/// `cb` is a valid callback; it is called with our libraries, then glibc's objects.
unsafe extern "C" fn b_dl_iterate_phdr(cb: PhdrCallback, data: *mut c_void) -> c_int {
    let mut i = 0;
    while let Some(lib) = ndk::library(i) {
        let mut info = PhdrInfo {
            addr: lib.bias,
            name: lib.c_path.as_ptr(),
            phdr: lib.phdrs.as_ptr().cast(),
            phnum: lib.phdrs.len() as u16,
            adds: 0,
            subs: 0,
            tls_modid: lib.tls_module,
            tls_data: ptr::null_mut(),
        };
        // SAFETY: per the contract.
        let r = unsafe { cb(&mut info, size_of::<PhdrInfo>(), data) };
        if r != 0 {
            return r;
        }
        i += 1;
    }
    // SAFETY: glibc's dl_iterate_phdr with the same callback and struct layout.
    unsafe { dl_iterate_phdr(cb, data) }
}
