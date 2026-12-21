//! Running apps' x86_64 NDK libraries (arm64-v8a ones on an AArch64 host: the loader is ported,
//! not supported yet): our own ELF loader for bionic-linked shared objects,
//! a bionic compatibility shim over the host glibc, and the bridge to the JVM's JNI.
//!
//! # Design
//!
//! **Loader: ours, not glibc's `dlopen`.** NDK libraries link against bionic (`libc.so`,
//! `libm.so`, `libdl.so`, `liblog.so`, `libandroid.so`, ...). Loading them with glibc's
//! `dlopen` and shim libraries named after bionic's would put glibc's `libc.so.6` ahead of
//! the shim in the global lookup scope, so glibc's `sysconf`, `setjmp`, `strerror_r` and
//! `strtold` (all ABI-incompatible with bionic's, below) would win over the shim, and the
//! bionic version references (`malloc@LIBC`) depend on glibc's version-matching rules. So
//! [`library`] maps the objects itself (segments read-write or read-execute, never both;
//! RELRO made read-only after relocation), applies RELA/RELR relocations
//! (`R_X86_64_{RELATIVE,64,GLOB_DAT,JUMP_SLOT,IRELATIVE}`, the same `R_AARCH64_*`), and runs
//! `DT_INIT` / `DT_INIT_ARRAY` dependencies first. Symbols bind as bionic binds them: first in the
//! global group (libraries `dlopen`ed with `RTLD_GLOBAL`, with the libraries they needed, in
//! load order), then breadth-first over the local group of the library the load started from
//! (the root, then its `DT_NEEDED` tree), ignoring symbol versions. (Android's global group
//! starts with `app_process` and its libc, which our virtual system libraries can't precede
//! the global libraries in; no app library seen exports libc's names.) `DT_NEEDED` entries match loaded libraries
//! by `DT_SONAME` or file name (MjPdfReader's `libmodpdfium.so` is `libpdfium.so`), else a
//! file in the needing library's directory or an earlier load's.
//!
//! **Bionic system libraries are virtual** ([`shim`]): a `DT_NEEDED` of `libc.so` or
//! `liblog.so` becomes a scope entry that asks the shim, which answers from its table of
//! translated functions first, then from the host library with the same ABI (glibc for
//! libc/libm/libdl, `libz.so.1` for libz, ...). On x86_64 most of libc matches glibc
//! (kernel-defined struct `stat`/`dirent`/`timespec`/`statvfs`, errno values, open flags,
//! LP64 sizes of `pthread_mutex_t` 40 / `pthread_cond_t` 48 / `pthread_rwlock_t` 56 with
//! all-zero static initializers, `struct tm`, `struct lconv`, `mbstate_t` 8 bytes, the
//! `va_list` ABI), so those forward 1:1. What does not:
//! - `errno`: bionic's `__errno()` is glibc's `__errno_location()`.
//! - `FILE`: `stdin`/`stdout`/`stderr` bind to glibc's `FILE*` variables, but code built for
//!   API < 23 uses `&__sF[n]` (bionic's 152-byte `FILE` array). The shim exports a dummy
//!   `__sF` and its stdio functions map pointers into it to glibc's streams.
//! - `sysconf` / `pathconf`: bionic's `_SC_*` / `_PC_*` numbers differ; translated.
//! - `setjmp`/`longjmp`: bionic's `jmp_buf` is 88 bytes, glibc's `setjmp` saves the
//!   signal mask past that; bionic `setjmp` binds to glibc `_setjmp` (68 bytes used), and
//!   `sigsetjmp`/`siglongjmp` keep the mask in the rest of bionic's buffer.
//! - `long double` is IEEE binary128 on bionic x86_64 (x87 80-bit on glibc): `strtold`,
//!   `wcstold`, `strtold_l` are reimplemented over `strtod`.
//! - `strerror_r` is POSIX on bionic (`__xpg_strerror_r`), `__gnu_strerror_r` the GNU one;
//!   likewise `basename` (and bionic's `dirname` leaves its argument alone). `fnmatch` swaps
//!   two flag bits, `struct termios` is the kernel's 36 bytes (glibc's is 60), and `signal`
//!   goes through the translated `sigaction`.
//! - Bionic-only fortify checks (`__strlen_chk`, `__strncpy_chk2`, ...), `__assert2`,
//!   the `__system_property_*` reads and `foreach`, `android_set_abort_message`,
//!   `android_get_device_api_level`.
//! - `dl*` and `dl_iterate_phdr` answer for our libraries (`dl_iterate_phdr` then chains to
//!   glibc's, so libc++'s unwinder finds every `PT_GNU_EH_FRAME`). The executable's own
//!   exported `dladdr` answers for them to host code too, so the JVM's fatal error report
//!   names a crashing library and function. Bionic's `_Unwind_*`
//!   exports are the host's libgcc_s, with our libraries' `.eh_frame`s registered with it.
//! - `sigset_t` is 8 bytes on bionic (128 on glibc): `sigaction` and every function taking
//!   a set are translated; `struct addrinfo` swaps two fields and `AI_*`/`NI_*`/`EAI_*`
//!   differ (`getaddrinfo`); `sem_t` is 16 bytes (32 on glibc), so semaphores are our own
//!   futex words; `regex_t`/`regmatch_t` and `glob_t` are NetBSD's.
//! - Known mismatches with no translation yet fail to bind instead of corrupting memory:
//!   `posix_spawn*` (pointer-sized attribute objects on bionic).
//!
//! **TLS:** bionic's TLS slots sit behind `%fs` as glibc's TCB does, and both keep the
//! stack guard at `%fs:0x28`, so `-fstack-protector` code works unchanged (on AArch64 the
//! executable reserves bionic's slots after glibc's TCB, see [`tls`]). NDK code
//! before API 29 uses emulated TLS (pthread keys, in the library itself); ELF TLS
//! (`PT_TLS`, API 29+) is dynamic TLS of our own ([`tls`]): `__tls_get_addr` and TLSDESC,
//! with initial exec refused as bionic refuses it for `dlopen`ed libraries. Bionic's
//! `TLS_SLOT_APP` (`%fs:0x10`) is glibc's thread self pointer here, so Go's runtime, which
//! keeps its `g` there on Android 10+, is steered to its pthread-key slot ([`shim::go`]).
//!
//! **JNI** (`natives/ndk.rs`, `droiduin.runtime.NativeLoader`): dex2class rewrites the
//! app's `System.loadLibrary`/`System.load`/`Runtime.load*` calls to `NativeLoader`, which
//! finds the file through the caller's class loader (`BaseDexClassLoader.findLibrary`) and
//! loads it here. HotSpot's own loader would `dlopen` the file. The exported `Java_*`
//! functions of the library and its dependencies are bound with `RegisterNatives`, once each
//! and also when native code `dlopen`ed them before (decoded by
//! [`jni_names`]; a short name binds every native overload of that name), then the root's
//! `JNI_OnLoad` runs with the real `JavaVM*`. It runs from a native method of a trampoline
//! class defined into the app's class loader, so `FindClass` in `JNI_OnLoad` sees the app's
//! classes, as Android's `FindClass` does there. ART-only member names those libraries look
//! up (`FileDescriptor.descriptor`) resolve through [`jni_env`]'s patched function table,
//! which also finds `allocateDirect`'s array-backed buffers ([`pinned_buffers`]).

pub(crate) mod elf;
pub(crate) mod exec;
pub(crate) mod jni_env;
pub(crate) mod jni_names;
mod jni_strings;
mod library;
pub(crate) mod pinned_buffers;
#[cfg(test)]
mod scan;
pub(crate) mod shim;
mod tls;

use std::{
    fs::File,
    mem::ManuallyDrop,
    os::{
        fd::{FromRawFd, RawFd},
        unix::fs::MetadataExt,
    },
    path::{Path, PathBuf},
    sync::{Mutex, MutexGuard, RwLock},
};

use library::Scope;
pub(crate) use library::{Library, Reservation};

/// Every library loaded, in load order. Never shrinks.
static LIBS: RwLock<Vec<&'static Library>> = RwLock::new(Vec::new());
/// Serializes mapping and relocation (not the initializers, which may load more).
static LOAD_LOCK: Mutex<()> = Mutex::new(());
/// Directories of the libraries loaded so far (and of `exec-native`'s `LD_LIBRARY_PATH`):
/// where `dlopen("libfoo.so")` and later `DT_NEEDED` entries look.
static SEARCH: RwLock<Vec<PathBuf>> = RwLock::new(Vec::new());
/// The global group: libraries `dlopen`ed with `RTLD_GLOBAL` and their dependencies, in the
/// order they became global. Never shrinks.
static GLOBAL: RwLock<Vec<&'static Library>> = RwLock::new(Vec::new());

/// A library loaded by [`load`]: the one asked for, and every one this call mapped (the
/// root first; none when it was loaded already).
pub(crate) struct Loaded {
    pub root: &'static Library,
    pub new: Vec<&'static Library>,
}

/// Loads the library at `path` and its dependencies, relocates and initializes them.
pub(crate) fn load(path: &Path) -> Result<Loaded, String> {
    load_in(path, None)
}

/// [`load`], the library itself (not its dependencies) into the caller's reservation `at`
/// if any (a library loaded already stays where it is, as bionic's).
fn load_in(path: &Path, at: Option<Reservation>) -> Result<Loaded, String> {
    let guard = LOAD_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let extracted = in_apk(path);
    let path = extracted.as_deref().unwrap_or(path);
    let canon = path
        .canonicalize()
        .map_err(|e| format!("{}: {e}", path.display()))?;
    if let Some(l) = loaded(|l| l.path == canon) {
        return Ok(Loaded {
            root: l,
            new: Vec::new(),
        });
    }
    let root = Library::map_in(&canon, at).map_err(|e| format!("{}: {e}", canon.display()))?;
    finish_load(guard, root, canon.parent())
}

/// Loads the ELF file at `offset` in the open file `fd` (borrowed), as `name`
/// (`android_dlopen_ext` with `ANDROID_DLEXT_USE_LIBRARY_FD`: Instagram's superpack and
/// Gramophone load decompressed libraries from memfds and libraries inside APKs this way). As
/// bionic, a library loaded under `name` or from the same file and offset is that library,
/// unless `force` (`ANDROID_DLEXT_FORCE_LOAD`). Its directory is no search directory. It
/// goes into the caller's reservation `at`, if any, as with [`find_or_load_in`].
pub(crate) fn load_fd(
    name: &str,
    fd: RawFd,
    offset: u64,
    force: bool,
    at: Option<Reservation>,
) -> Result<&'static Library, String> {
    if let Some(l) = find_loaded(name).filter(|_| !force) {
        return Ok(l);
    }
    let guard = LOAD_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    // SAFETY: the caller's open descriptor, borrowed for this call and never closed here.
    let file = ManuallyDrop::new(unsafe { File::from_raw_fd(fd) });
    let meta = file.metadata().map_err(|e| format!("{name}: {e}"))?;
    let id = (meta.dev(), meta.ino(), offset);
    if let Some(l) = loaded(|l| l.file_id == id).filter(|_| !force) {
        return Ok(l);
    }
    // What bionic names it: the descriptor's file (`/memfd:name (deleted)` for a memfd).
    let path =
        std::fs::read_link(format!("/proc/self/fd/{fd}")).unwrap_or_else(|_| PathBuf::from(name));
    let base = name.rsplit('/').next().unwrap_or(name);
    let root = Library::map_file(&file, offset, &path, base.to_owned(), at)
        .map_err(|e| format!("{name}: {e}"))?;
    finish_load(guard, root, None).map(|l| l.root)
}

/// Maps the dependencies of a newly mapped `root`, relocates and registers them all, adds
/// `search_dir` to the search directories, then (after releasing the load lock) runs their
/// initializers.
fn finish_load(
    guard: MutexGuard<'_, ()>,
    root: Library,
    search_dir: Option<&Path>,
) -> Result<Loaded, String> {
    let mut new: Vec<&'static Library> = vec![Box::leak(Box::new(root))];
    let result = map_tree(&mut new);
    if let Err(e) = result {
        for lib in &new {
            lib.unmap();
        }
        return Err(e);
    }
    let root = new[0];
    {
        let mut libs = LIBS.write().unwrap_or_else(|e| e.into_inner());
        libs.extend(&new);
        // Before any initializer can throw.
        shim::register_frames(&libs);
    }
    if let Some(dir) = search_dir {
        let mut search = SEARCH.write().unwrap_or_else(|e| e.into_inner());
        if !search.iter().any(|d| d == dir) {
            search.push(dir.to_owned());
        }
    }
    drop(guard);
    // ponytail: another thread may see these libraries before their initializers finish
    // (bionic holds a recursive lock across them); add one if apps race loads.
    let mut done = Vec::new();
    init_order(root, &new, &mut done);
    for lib in done {
        lib.run_init();
    }
    Ok(Loaded { root, new })
}

/// The extracted copy of a library Android's linker would load straight from an APK
/// (`<app dir>/<name>.apk!/lib/<abi>/<lib>.so`, what apps with uncompressed libraries, such
/// as SoLoader's, pass to `System.load`): install extracts this ABI's libraries of every
/// APK of the app to `<app dir>/lib/<isa>/` (`install`), and the `arm64-v8a` ones an app
/// runs through the arm64 bridge to `lib/arm64/` (`crate::arm64_bridge`). `None` for any
/// other path.
pub(crate) fn in_apk(path: &Path) -> Option<PathBuf> {
    use crate::arm64_bridge::{ABI as ARM64, ISA as ARM64_ISA};
    let s = path.to_str()?;
    let (apk, inner) = s.split_once("!/")?;
    let (dir, apk_name) = apk.rsplit_once('/')?;
    let (abi, name) = inner.strip_prefix("lib/")?.split_once('/')?;
    (apk_name.ends_with(".apk") && !name.contains('/')).then_some(())?;
    let lib = Path::new(dir).join(prefix::native_code::LIB_ROOT);
    match abi {
        crate::device::ABI => Some(lib.join(crate::device::ISA).join(name)),
        ARM64 => Some(lib.join(ARM64_ISA).join(name)).filter(|p| crate::arm64_bridge::is_guest(p)),
        _ => None,
    }
}

/// Maps the libraries `new[0]` (the root, mapped) needs that are not loaded yet (into `new`),
/// then relocates them all in the root's lookup scope.
fn map_tree(new: &mut Vec<&'static Library>) -> Result<(), String> {
    let mut i = 0;
    while i < new.len() {
        let lib = new[i];
        let dir = lib.path.parent().map(Path::to_owned);
        let mut deps = Vec::with_capacity(lib.needed.len());
        for name in &lib.needed {
            deps.push(
                resolve_needed(name, dir.as_deref(), new)
                    .map_err(|e| format!("{}: {e}", lib.file_name))?,
            );
        }
        let _ = lib.deps.set(deps);
        i += 1;
    }
    let mut group: Vec<Scope> = GLOBAL
        .read()
        .unwrap_or_else(|e| e.into_inner())
        .iter()
        .map(|&l| Scope::Lib(l))
        .collect();
    group.extend(local_group(new[0]));
    for lib in new.iter() {
        let go = shim::go::is_runtime(lib);
        lib.relocate(
            &mut |name| {
                go.then(|| shim::go::bind(name))
                    .flatten()
                    .or_else(|| lookup_in(&group, name))
            },
            &mut |name| lookup_tls_in(&group, name),
        )
        .map_err(|e| format!("{}: {e}", lib.file_name))?;
    }
    Ok(())
}

fn map_one(path: &Path, new: &mut Vec<&'static Library>) -> Result<&'static Library, String> {
    let lib = Library::map(path).map_err(|e| format!("{}: {e}", path.display()))?;
    let lib: &'static Library = Box::leak(Box::new(lib));
    new.push(lib);
    Ok(lib)
}

/// The scope entry for a `DT_NEEDED` name: a system library, a loaded one, or a file.
fn resolve_needed(
    name: &str,
    dir: Option<&Path>,
    new: &mut Vec<&'static Library>,
) -> Result<Scope, String> {
    let base = name.rsplit('/').next().unwrap_or(name);
    if let Some(sys) = shim::system_lib(base) {
        return Ok(Scope::System(sys));
    }
    let matches = |l: &'static Library| l.soname == base || l.file_name == base;
    if let Some(l) = new
        .iter()
        .copied()
        .find(|&l| matches(l))
        .or_else(|| loaded(matches))
    {
        return Ok(Scope::Lib(l));
    }
    match find_file(base, dir) {
        Some(p) => Ok(Scope::Lib(map_one(&p, new)?)),
        None => Err(format!("library \"{name}\" not found")),
    }
}

/// Adds the directories of a `:`-separated search path (`LD_LIBRARY_PATH`) to where
/// `DT_NEEDED` entries and `dlopen` by name look. Empty entries are skipped.
pub(crate) fn add_search_dirs(path: &std::ffi::OsStr) {
    let mut search = SEARCH.write().unwrap_or_else(|e| e.into_inner());
    for dir in std::env::split_paths(path).filter(|d| !d.as_os_str().is_empty()) {
        if !search.contains(&dir) {
            search.push(dir);
        }
    }
}

/// `name` in `dir`, else in the directories of earlier loads.
fn find_file(name: &str, dir: Option<&Path>) -> Option<PathBuf> {
    let search = SEARCH.read().unwrap_or_else(|e| e.into_inner());
    dir.into_iter()
        .chain(search.iter().map(PathBuf::as_path))
        .map(|d| d.join(name))
        .find(|p| p.is_file())
}

/// The first loaded library matching `f`.
fn loaded(f: impl Fn(&'static Library) -> bool) -> Option<&'static Library> {
    LIBS.read()
        .unwrap_or_else(|e| e.into_inner())
        .iter()
        .copied()
        .find(|&l| f(l))
}

/// The library at index `i` of the registry, if any (no lock held after it returns).
pub(crate) fn library(i: usize) -> Option<&'static Library> {
    LIBS.read()
        .unwrap_or_else(|e| e.into_inner())
        .get(i)
        .copied()
}

/// Whether a loaded library's mapping contains `addr`, without blocking: false while a load
/// holds the registry. For signal handlers ([`shim`]'s JVM signal chaining).
pub(crate) fn in_library_nonblocking(addr: usize) -> bool {
    library_at_nonblocking(addr).is_some()
}

/// The loaded library whose mapping contains `addr`, without blocking: `None` while a load
/// holds the registry. For code that may run in a signal handler.
pub(crate) fn library_at_nonblocking(addr: usize) -> Option<&'static Library> {
    LIBS.try_read()
        .ok()?
        .iter()
        .copied()
        .find(|l| l.contains(addr))
}

/// The loaded library whose mapping contains `addr`.
pub(crate) fn library_at(addr: usize) -> Option<&'static Library> {
    loaded(|l| l.contains(addr))
}

/// A loaded library by path, `DT_SONAME` or file name, else a file (a path, an APK path's
/// extracted copy, or a name in a search directory), loaded now: what `dlopen` from native
/// code finds.
pub(crate) fn find_or_load(name: &str) -> Result<&'static Library, String> {
    find_or_load_in(name, None)
}

/// [`find_or_load`], a library not loaded yet into the caller's reservation `at` if any.
pub(crate) fn find_or_load_in(
    name: &str,
    at: Option<Reservation>,
) -> Result<&'static Library, String> {
    if let Some(l) = find_loaded(name) {
        return Ok(l);
    }
    if let Some(extracted) = in_apk(Path::new(name)) {
        return load_in(&extracted, at).map(|l| l.root);
    }
    let base = name.rsplit('/').next().unwrap_or(name);
    let path = if name.contains('/') && Path::new(name).is_file() {
        PathBuf::from(name)
    } else {
        find_file(base, None).ok_or_else(|| format!("library \"{name}\" not found"))?
    };
    load_in(&path, at).map(|l| l.root)
}

/// A loaded library by path, `DT_SONAME` or file name (`dlopen` with `RTLD_NOLOAD`).
pub(crate) fn find_loaded(name: &str) -> Option<&'static Library> {
    let base = name.rsplit('/').next().unwrap_or(name);
    loaded(|l| l.path.as_os_str() == name || l.soname == base || l.file_name == base)
}

/// Adds `lib` and the app libraries of its local group to the global group (`RTLD_GLOBAL`):
/// libraries loaded later bind to their symbols first.
pub(crate) fn make_global(lib: &'static Library) {
    let mut global = GLOBAL.write().unwrap_or_else(|e| e.into_inner());
    for l in with_dependencies(lib) {
        if !global.iter().any(|&g| std::ptr::eq(g, l)) {
            global.push(l);
        }
    }
}

/// `root` and the app libraries in its dependency tree, breadth-first, each once.
pub(crate) fn with_dependencies(root: &'static Library) -> Vec<&'static Library> {
    local_group(root)
        .into_iter()
        .filter_map(|s| match s {
            Scope::Lib(l) => Some(l),
            Scope::System(_) => None,
        })
        .collect()
}

/// The local group of `root`: itself, then its dependency tree breadth-first, each library
/// once.
fn local_group(root: &'static Library) -> Vec<Scope> {
    let mut out = vec![Scope::Lib(root)];
    let mut i = 0;
    while i < out.len() {
        if let Scope::Lib(lib) = out[i] {
            for &d in lib.deps.get().map(Vec::as_slice).unwrap_or(&[]) {
                let seen = out.iter().any(|s| match (s, d) {
                    (Scope::Lib(a), Scope::Lib(b)) => std::ptr::eq(*a, b),
                    (Scope::System(a), Scope::System(b)) => std::ptr::eq(*a, b),
                    _ => false,
                });
                if !seen {
                    out.push(d);
                }
            }
        }
        i += 1;
    }
    out
}

/// The address `name` binds to in `scope`.
fn lookup_in(scope: &[Scope], name: &[u8]) -> Option<usize> {
    let (gnu, sysv) = (elf::gnu_hash(name), elf::sysv_hash(name));
    scope.iter().find_map(|s| match s {
        Scope::Lib(l) => l.find(name, gnu, sysv).map(|sym| l.sym_addr(sym)),
        Scope::System(sys) => shim::lookup(sys, name),
    })
}

/// The TLS variable `name` in `scope`: its library's module id and its offset.
fn lookup_tls_in(scope: &[Scope], name: &[u8]) -> Option<(usize, u64)> {
    let (gnu, sysv) = (elf::gnu_hash(name), elf::sysv_hash(name));
    scope.iter().find_map(|s| match s {
        Scope::Lib(l) => l
            .find_tls(name, gnu, sysv)
            .map(|sym| (l.tls_module, sym.value)),
        Scope::System(_) => None,
    })
}

/// `name` in the local group of `lib` (`dlsym(handle, name)`).
pub(crate) fn lookup_from(lib: &'static Library, name: &[u8]) -> Option<usize> {
    lookup_in(&local_group(lib), name)
}

/// `name` in every loaded library in load order, then bionic's libc (`dlsym(RTLD_DEFAULT)`);
/// with `after`, only in the libraries loaded after it (`RTLD_NEXT` from `after`).
pub(crate) fn lookup_default(after: Option<&'static Library>, name: &[u8]) -> Option<usize> {
    let (gnu, sysv) = (elf::gnu_hash(name), elf::sysv_hash(name));
    let mut i = 0;
    if let Some(after) = after {
        while let Some(l) = library(i) {
            i += 1;
            if std::ptr::eq(l, after) {
                break;
            }
        }
    }
    while let Some(l) = library(i) {
        if let Some(s) = l.find(name, gnu, sysv) {
            return Some(l.sym_addr(s));
        }
        i += 1;
    }
    shim::lookup(shim::system_lib("libc.so")?, name)
}

/// Appends `lib`'s not-yet-initialized dependencies (among `new`), then `lib`, to `out`.
fn init_order(lib: &'static Library, new: &[&'static Library], out: &mut Vec<&'static Library>) {
    if out.iter().any(|&l| std::ptr::eq(l, lib)) || !new.iter().any(|&l| std::ptr::eq(l, lib)) {
        return;
    }
    out.push(lib); // marks it visited; moved to its place below
    let at = out.len() - 1;
    for &d in lib.deps.get().map(Vec::as_slice).unwrap_or(&[]) {
        if let Scope::Lib(dep) = d {
            init_order(dep, new, out);
        }
    }
    let me = out.remove(at);
    out.push(me);
}

#[cfg(test)]
mod tests {
    #[test]
    fn apk_paths_load_the_extracted_library() {
        let (abi, isa) = (crate::device::ABI, crate::device::ISA);
        assert_eq!(
            in_apk(Path::new(&format!(
                "/data/app/p/split_config.x86_64.apk!/lib/{abi}/libc++_shared.so"
            ))),
            Some(PathBuf::from(format!(
                "/data/app/p/lib/{isa}/libc++_shared.so"
            )))
        );
        assert_eq!(in_apk(Path::new("/data/app/p/lib/liba.so")), None);
        assert_eq!(
            in_apk(Path::new("/data/app/p/base.apk!/lib/other-abi/liba.so")),
            None
        );
        assert_eq!(
            in_apk(Path::new(&format!(
                "/data/app/p/base.apk!/lib/{abi}/x/liba.so"
            ))),
            None
        );
        assert_eq!(
            in_apk(Path::new(&format!(
                "/data/app/p/base.zip!/lib/{abi}/liba.so"
            ))),
            None
        );
    }

    use std::process::Command;

    use super::*;

    /// Builds the fixture libraries under target/ndk-fixtures with clang, or `None` (the
    /// test is skipped) when clang or lld is missing.
    fn build_fixtures() -> Option<PathBuf> {
        static BUILT: std::sync::OnceLock<Option<PathBuf>> = std::sync::OnceLock::new();
        BUILT.get_or_init(build).clone()
    }

    fn build() -> Option<PathBuf> {
        let root = Path::new(env!("CARGO_MANIFEST_DIR"));
        let src = root.join("tests/fixtures/ndk");
        let target = format!("--target={}-linux-android24", std::env::consts::ARCH);
        let out = root.join(if cfg!(target_arch = "x86_64") {
            "../../target/ndk-fixtures/loader"
        } else {
            "../../target/ndk-fixtures/loader-aarch64"
        });
        fs_create(&out);
        let clang = |args: &[&str]| -> bool {
            Command::new("clang")
                .args([target.as_str(), "-fuse-ld=lld", "-shared", "-nostdlib"])
                .args([
                    "-fPIC",
                    "-O1",
                    "-fno-builtin",
                    "-Wno-builtin-requires-header",
                ])
                .args(args)
                .status()
                .is_ok_and(|s| s.success())
        };
        let p = |n: &str| out.join(n).display().to_string();
        let s = |n: &str| src.join(n).display().to_string();
        let ok = clang(&[
            "-x",
            "c",
            "/dev/null",
            "-Wl,-soname,libc.so",
            "-o",
            &p("libc.so"),
        ]) && clang(&[
            &s("dep.c"),
            "-Wl,-soname,libdep.so",
            "-Wl,--hash-style=sysv",
            "-o",
            &p("libmoddep.so"),
        ]) && clang(&[
            // The same library under a SONAME no other fixture needs, for the dlopen tests
            // (which must not satisfy libt1's libdep.so).
            &s("dep.c"),
            "-Wl,-soname,libanydep.so",
            "-o",
            &p("libanydep.so"),
        ]) && clang(&[
            &s("global.c"),
            "-Wl,-soname,libglobaluser.so",
            "-o",
            &p("libglobaluser.so"),
        ]) && clang(&[
            &s("loader.c"),
            "-Wl,-z,pack-relative-relocs",
            "-Wl,--hash-style=gnu",
            &p("libmoddep.so"),
            &format!("-L{}", out.display()),
            "-lc",
            "-o",
            &p("libt1.so"),
        ]);
        // An app's native library directory and a library loaded from elsewhere (a superpack
        // extraction) that needs one in it.
        fs_create(&out.join("applib"));
        fs_create(&out.join("extracted"));
        let ok =
            ok && clang(&[
                &s("dep.c"),
                "-Wl,-soname,libappdep.so",
                "-o",
                &p("applib/libappdep.so"),
            ]) && clang(&[
                &s("dep.c"),
                &p("applib/libappdep.so"),
                "-Wl,-soname,libappuser.so",
                "-o",
                &p("extracted/libappuser.so"),
            ]);
        if !ok {
            eprintln!("skipped: clang with lld for {target} is not available");
            return None;
        }
        // The stub libc must not be found: libc.so is the shim.
        let _ = std::fs::remove_file(out.join("libc.so"));
        Some(out)
    }

    fn fs_create(dir: &Path) {
        std::fs::create_dir_all(dir).unwrap();
    }

    #[test]
    fn loads_relocates_and_initializes_a_bionic_library() {
        let Some(dir) = build_fixtures() else { return };
        // As on Android, libt1's DT_NEEDED libdep.so is found only once the file that has
        // that SONAME (libmoddep.so) is loaded.
        assert!(
            load(&dir.join("libt1.so"))
                .err()
                .unwrap()
                .contains("\"libdep.so\" not found")
        );
        let dep = load(&dir.join("libmoddep.so")).unwrap().root;
        let loaded = load(&dir.join("libt1.so")).unwrap();
        let names: Vec<&str> = loaded.new.iter().map(|l| l.soname.as_str()).collect();
        assert_eq!(names, ["libt1.so"]);
        let check = lookup_from(loaded.root, b"t1_check").unwrap();
        let mut out = [0u8; 64];
        // SAFETY: t1_check(char *out, size_t n) from the fixture.
        let n = unsafe {
            std::mem::transmute::<usize, extern "C" fn(*mut u8, usize) -> i32>(check)(
                out.as_mut_ptr(),
                out.len(),
            )
        };
        assert_eq!(
            std::str::from_utf8(&out[..n as usize]).unwrap(),
            "42 9 relr-works 4096 1 3 4000400000000000"
        );
        // Loaded once; later loads (and DT_NEEDED by SONAME) reuse it.
        let again = load(&dir.join("libt1.so")).unwrap();
        assert!(std::ptr::eq(again.root, loaded.root) && again.new.is_empty());
        assert!(std::ptr::eq(find_or_load("libdep.so").unwrap(), dep));
        assert!(library_at(check).is_some_and(|l| std::ptr::eq(l, loaded.root)));
    }

    #[test]
    fn dt_needed_looks_in_added_search_dirs() {
        let Some(dir) = build_fixtures() else { return };
        let user = dir.join("extracted/libappuser.so");
        // Nothing from the app's library directory is loaded yet: not found, until the
        // directory is a search directory (the app process adds its nativeLibraryDir).
        assert!(
            load(&user)
                .err()
                .unwrap()
                .contains("\"libappdep.so\" not found")
        );
        add_search_dirs(dir.join("applib").as_os_str());
        let loaded = load(&user).unwrap();
        let names: Vec<&str> = loaded.new.iter().map(|l| l.soname.as_str()).collect();
        assert_eq!(names, ["libappuser.so", "libappdep.so"]);
    }

    #[test]
    fn dlopen_of_an_apk_path_loads_the_extracted_copy() {
        let Some(dir) = build_fixtures() else { return };
        let app = dir.join("app");
        let (abi, isa) = (crate::device::ABI, crate::device::ISA);
        let extracted = app.join("lib").join(isa).join("libapkdep.so");
        fs_create(extracted.parent().unwrap());
        std::fs::copy(dir.join("libanydep.so"), &extracted).unwrap();
        // Not in a search directory: found only through the APK path.
        let name = format!("{}/base.apk!/lib/{abi}/libapkdep.so", app.display());
        let lib = find_or_load(&name).unwrap();
        assert_eq!(lib.path, extracted.canonicalize().unwrap());
    }

    #[test]
    fn rtld_noload_finds_only_loaded_libraries_and_rtld_next_skips_the_caller() {
        let Some(dir) = build_fixtures() else { return };
        type Dlopen = unsafe extern "C" fn(*const std::ffi::c_char, i32) -> usize;
        type Dlsym = unsafe extern "C" fn(usize, *const std::ffi::c_char) -> usize;
        type LoaderDlsym = unsafe extern "C" fn(usize, *const std::ffi::c_char, usize) -> usize;
        let libdl = shim::system_lib("libdl.so").unwrap();
        let bind = |n: &[u8]| shim::lookup(libdl, n).unwrap();
        // SAFETY: the shim's dlopen, dlsym and __loader_dlsym, with their signatures.
        let (dlopen, dlsym, loader_dlsym) = unsafe {
            (
                std::mem::transmute::<usize, Dlopen>(bind(b"dlopen")),
                std::mem::transmute::<usize, Dlsym>(bind(b"dlsym")),
                std::mem::transmute::<usize, LoaderDlsym>(bind(b"__loader_dlsym")),
            )
        };
        let copy = |n: &str| {
            let p = dir.join(n);
            std::fs::copy(dir.join("libanydep.so"), &p).unwrap();
            std::ffi::CString::new(p.to_str().unwrap()).unwrap()
        };
        let (a, b) = (copy("libnexta.so"), copy("libnextb.so"));
        // SAFETY: NUL-terminated names; RTLD_NOLOAD is 4, RTLD_NOW 2, RTLD_NEXT -1.
        unsafe {
            assert_eq!(dlopen(a.as_ptr(), 4), 0);
            let ha = dlopen(a.as_ptr(), 2);
            assert_ne!(ha, 0);
            assert_eq!(dlopen(a.as_ptr(), 4), ha);
            assert_ne!(dlopen(b.as_ptr(), 2), 0);
            let in_a = dlsym(ha, c"dep_value".as_ptr());
            assert_ne!(in_a, 0);
            // From inside libnexta, the next dep_value is a later library's.
            let next = loader_dlsym(usize::MAX, c"dep_value".as_ptr(), in_a);
            assert!(next != 0 && next != in_a);
            // From outside every library (this test), the first one's.
            assert_ne!(dlsym(usize::MAX, c"dep_value".as_ptr()), 0);
        }
    }

    #[test]
    fn android_dlopen_ext_loads_from_a_descriptor_and_offset() {
        use std::{ffi::CString, io::Write, os::fd::AsRawFd, os::unix::ffi::OsStringExt};
        let Some(dir) = build_fixtures() else { return };
        #[repr(C)]
        #[derive(Default)]
        struct Info {
            flags: u64,
            reserved_addr: usize,
            reserved_size: usize,
            relro_fd: i32,
            library_fd: i32,
            library_fd_offset: i64,
            library_namespace: usize,
        }
        type DlopenExt = unsafe extern "C" fn(*const std::ffi::c_char, i32, *const Info) -> usize;
        type Dlsym = unsafe extern "C" fn(usize, *const std::ffi::c_char) -> usize;
        let libdl = shim::system_lib("libdl.so").unwrap();
        let bind = |n: &[u8]| shim::lookup(libdl, n).unwrap();
        // SAFETY: the shim's android_dlopen_ext and dlsym, with their signatures.
        let (open, dlsym) = unsafe {
            (
                std::mem::transmute::<usize, DlopenExt>(bind(b"android_dlopen_ext")),
                std::mem::transmute::<usize, Dlsym>(bind(b"dlsym")),
            )
        };
        let elf = std::fs::read(dir.join("libanydep.so")).unwrap();
        // A memfd, as superpack decompresses into (no file name to find it by).
        // SAFETY: a fresh memfd, owned by the File.
        let mut memfd = unsafe { File::from_raw_fd(libc::memfd_create(c"superpack".as_ptr(), 0)) };
        memfd.write_all(&elf).unwrap();
        // The same library a page into a file (an uncompressed library inside an APK).
        let apk = dir.join("fd-offset.apk");
        std::fs::write(&apk, [vec![0u8; 4096], elf].concat()).unwrap();
        let apk = File::open(&apk).unwrap();
        let ext = |name: &std::ffi::CStr, info: &Info| {
            // SAFETY: NUL-terminated name, a valid info; RTLD_NOW is 2.
            unsafe { open(name.as_ptr(), 2, info) }
        };
        let fd = Info {
            flags: 0x10,
            library_fd: memfd.as_raw_fd(),
            ..Info::default()
        };
        let h = ext(c"libfdmem.so", &fd);
        assert_ne!(h, 0);
        // SAFETY: a handle from android_dlopen_ext, a NUL-terminated name.
        assert_ne!(unsafe { dlsym(h, c"dep_value".as_ptr()) }, 0);
        let lib = find_loaded("libfdmem.so").unwrap();
        assert!(lib.path.to_string_lossy().starts_with("/memfd:superpack"));
        // Loaded again by name or by file; FORCE_LOAD maps a second copy.
        assert_eq!(ext(c"libfdmem.so", &fd), h);
        assert_eq!(ext(c"libfdother.so", &fd), h);
        let forced = Info {
            flags: 0x10 | 0x40,
            ..fd
        };
        let h2 = ext(c"libfdforced.so", &forced);
        assert!(h2 != 0 && h2 != h);
        let at = |offset, flags| Info {
            flags,
            library_fd: apk.as_raw_fd(),
            library_fd_offset: offset,
            ..Info::default()
        };
        let h3 = ext(c"libfdapk.so", &at(4096, 0x30));
        // SAFETY: as above.
        assert!(h3 != 0 && unsafe { dlsym(h3, c"dep_value".as_ptr()) } != 0);
        // Refused as bionic refuses them: a misaligned offset, an offset without a descriptor.
        assert_eq!(ext(c"libfdbad.so", &at(100, 0x30)), 0);
        assert_eq!(ext(c"libfdbad.so", &at(4096, 0x20)), 0);

        // RESERVED_ADDRESS: the library starts at the caller's reservation (Chromium's linker
        // reads its ELF header there); too small a reservation fails, unless only a hint.
        let size = 16 << 20;
        // SAFETY: a fresh PROT_NONE reservation of the test's own.
        let region = unsafe {
            libc::mmap(
                std::ptr::null_mut(),
                size,
                libc::PROT_NONE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                -1,
                0,
            )
        } as usize;
        assert_ne!(region, libc::MAP_FAILED as usize);
        let reserved = |flags: u64, reserved_size| Info {
            flags: 0x10 | 0x40 | flags,
            library_fd: memfd.as_raw_fd(),
            reserved_addr: region,
            reserved_size,
            ..Info::default()
        };
        let h4 = ext(c"libfdreserved.so", &reserved(0x1, size));
        assert_ne!(h4, 0);
        // SAFETY: the library's first page, mapped readable at the reservation's start.
        assert_eq!(unsafe { *(region as *const [u8; 4]) }, *b"\x7fELF");
        // SAFETY: as above.
        let value = unsafe { dlsym(h4, c"dep_value".as_ptr()) };
        assert!(value > region && value < region + size);
        assert_eq!(ext(c"libfdsmall.so", &reserved(0x1, 4096)), 0);
        let h5 = ext(c"libfdhint.so", &reserved(0x2, 4096));
        assert!(h5 != 0 && h5 != h4);
        // SAFETY: as above.
        let elsewhere = unsafe { dlsym(h5, c"dep_value".as_ptr()) };
        assert!(elsewhere < region || elsewhere >= region + size);
        assert_eq!(ext(c"libfdboth.so", &reserved(0x1 | 0x2, size)), 0);
        // By path, without a descriptor: the same.
        let copy = dir.join("reserved");
        fs_create(&copy);
        std::fs::copy(dir.join("libanydep.so"), copy.join("libbyname.so")).unwrap();
        let path = CString::new(copy.join("libbyname.so").into_os_string().into_vec()).unwrap();
        // SAFETY: a second PROT_NONE reservation of the test's own.
        let second = unsafe {
            libc::mmap(
                std::ptr::null_mut(),
                size,
                libc::PROT_NONE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                -1,
                0,
            )
        } as usize;
        let by_name = Info {
            flags: 0x1,
            reserved_addr: second,
            reserved_size: size,
            ..Info::default()
        };
        assert_ne!(ext(&path, &by_name), 0);
        // SAFETY: as above.
        assert_eq!(unsafe { *(second as *const [u8; 4]) }, *b"\x7fELF");
    }

    #[test]
    fn rtld_global_libraries_answer_later_loads() {
        let Some(dir) = build_fixtures() else { return };
        type Dlopen = unsafe extern "C" fn(*const std::ffi::c_char, i32) -> usize;
        // SAFETY: the shim's dlopen, with its signature.
        let dlopen = unsafe {
            std::mem::transmute::<usize, Dlopen>(
                shim::lookup(shim::system_lib("libdl.so").unwrap(), b"dlopen").unwrap(),
            )
        };
        let cpath = |p: PathBuf| std::ffi::CString::new(p.to_str().unwrap()).unwrap();
        let user = cpath(dir.join("libglobaluser.so"));
        let local = dir.join("libgloballocal.so");
        std::fs::copy(dir.join("libanydep.so"), &local).unwrap();
        let global = dir.join("libglobaldep.so");
        std::fs::copy(dir.join("libanydep.so"), &global).unwrap();
        // SAFETY: NUL-terminated paths; RTLD_NOW is 2, RTLD_GLOBAL 0x100.
        unsafe {
            // dep_value is in no library libglobaluser needs.
            assert_eq!(dlopen(user.as_ptr(), 2), 0);
            // A library loaded without RTLD_GLOBAL doesn't answer other loads...
            assert_ne!(dlopen(cpath(local).as_ptr(), 2), 0);
            assert_eq!(dlopen(user.as_ptr(), 2), 0);
            // ...one loaded with it does.
            assert_ne!(dlopen(cpath(global).as_ptr(), 2 | 0x100), 0);
            assert_ne!(dlopen(user.as_ptr(), 2), 0);
        }
        let lib = find_loaded("libglobaluser.so").unwrap();
        let f = lookup_from(lib, b"global_user").unwrap();
        // SAFETY: global_user(void) from the fixture.
        assert_eq!(
            unsafe { std::mem::transmute::<usize, extern "C" fn() -> i32>(f)() },
            42
        );
    }

    #[test]
    fn reports_missing_libraries() {
        let Some(dir) = build_fixtures() else { return };
        let missing = dir.join("libnothere.so");
        assert!(load(&missing).err().unwrap().contains("libnothere.so"));
    }
}
