//! ARM translation for apps whose native code is for ARM only: their `arm64-v8a` libraries
//! run through the arm64 bridge, an optional component (`components/arm64-bridge`, built by
//! `bridge/` in the source tree: Berberis' arm64 -> x86_64 runtime with a glibc host layer,
//! and the guest's arm64 bionic system).
//!
//! **Separate paths.** An app with any native code for this device's ABI never gets here:
//! which libraries an install extracts decides it ([`crate::install::extract_native_libs`]
//! takes [`ABI`]'s only when the APKs have none for the device's, and records that in the
//! library dir's stamp, [`STAMP`]). Only such an app's sandbox shows the component and the
//! guest system ([`for_app`], [`system_binds`]), and the runtime is loaded into a process
//! when it first loads an arm64 library ([`is_guest`], [`load`]), never before.
//!
//! **Not on yet.** The bridge runs pure-compute JNI libraries, no more, so it stays behind
//! the developer switch [`SWITCH`]: without it [`installed`] is `None`, installs of ARM-only
//! apps are refused as before, and nothing here is reached.
//!
//! **In the process.** The guest linker (`/system/bin/arm64/linker64`, started by the
//! runtime with the guest `app_process64`) loads the library and its dependencies; guest
//! code sees the JVM through Berberis' guest `JNIEnv`/`JavaVM`, whose functions trampoline
//! to HotSpot's. The launcher binds natives itself (`natives/ndk.rs`), so what it needs of
//! the bridge is small ([`Api`]: `bridge/glibc_host/jni_bridge/jni_bridge.h`): the `Java_*`
//! exports are read from the library files ([`guest_elf`]), their guest addresses asked of
//! the guest linker, and bound with `RegisterNatives`. Our `RegisterNatives`
//! (`ndk::jni_env`) puts host code in front of every guest function it is given, those a
//! guest library registers itself included, made for the method's shorty ([`wrap`]): ART
//! does that for its native bridge, HotSpot knows none. Methods the guest calls with a `va_list` need the shorty of
//! a `jmethodID`, which JVMTI's `GetMethodName` gives ([`method_shorty`]).
//!
//! **Signals.** The runtime emulates guest signals with host handlers, which must not take
//! the JVM's place (implicit null checks, safepoint polls and stack banging fault on purpose):
//! it sets every host action through the NDK shim's JVM signal chaining
//! (`ndk::shim::bridge_sigaction`), so the JVM's handler sees its own faults first and the
//! runtime's handler gets those the runtime claims ([`is_guest_fault`]) and those sent by a
//! process or thread, and the guest can't block the JVM's signals.
//!
//! **System libraries.** The guest's system libraries (libandroid, libEGL, the GLES ones,
//! libjnigraphics, libnativewindow, libaaudio, libOpenSLES, libmediandk) are Berberis' stubs,
//! whose proxies call the NDK shim, as an x86_64 library of the app would ([`host_symbol`]):
//! guest functions handed to them (looper and debug callbacks) are wrapped by the proxies' own
//! trampolines. The guest libc proxy takes system properties, name resolution and the
//! allocator from the shim too, and the guest liblog logs through the shim's logger. Guest
//! stub libraries without a proxy (libandroid_runtime, libvulkan, libcamera2ndk, ...) load,
//! and their functions abort, named, when called.
//!
//! **Identity.** A bridged process reports `arm64-v8a` first among its ABIs
//! (`crate::device`), so `Build.SUPPORTED_ABIS`, the `ro.product.cpu.abi*` properties and
//! `ApplicationInfo.primaryCpuAbi` agree with the libraries it runs. An app installed bridged
//! doesn't start without the bridge ([`UNAVAILABLE`]); its libraries stay.
//!
//! A bridged process reserves tens of GB of address space, which makes a core dump take
//! many seconds: its core size limit is set to 0 when the runtime starts.

mod guest_elf;

use std::{
    cell::RefCell,
    ffi::{CStr, CString, c_char, c_void},
    fs,
    path::{Path, PathBuf},
    ptr,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicUsize, Ordering},
    },
};

use jni::sys::{JNIEnv, JavaVM, jint, jmethodID};
use prefix::Prefix;

/// The ABI whose libraries run through the bridge.
pub(crate) const ABI: &str = "arm64-v8a";

/// The developer switch: the bridge is used only with this set (to anything but empty).
const SWITCH: &str = "DROIDUIN_ARM64_BRIDGE";

/// The first line of a library dir's stamp when its libraries are [`ABI`]'s.
pub(crate) const STAMP: &str = "abi arm64-v8a\n";

/// Why an app installed to run through the bridge doesn't start without it.
pub(crate) const UNAVAILABLE: &str = "the app's native code is for ARM (arm64-v8a) only and \
    runs through ARM translation, which is not available: the arm64 bridge component is not \
    installed or not enabled";

/// The component's entry library, in its `lib/`.
const ENTRY: &str = "lib/libdroiduin_arm64_bridge.so";

/// The guest system's parts in the component's `system/`, shown at the same paths under
/// `/system`.
const SYSTEM: [&str; 3] = ["bin/arm64", "lib64/arm64", "etc/ld.config.arm64.txt"];

/// The installed bridge (its active version's directory), when it may be used: on an x86_64
/// host, with the developer switch set.
pub(crate) fn installed() -> Option<PathBuf> {
    if !cfg!(target_arch = "x86_64") || std::env::var_os(SWITCH).is_none_or(|v| v.is_empty()) {
        return None;
    }
    let dir = Prefix::from_env().ok()?.arm64_bridge().current_dir()?;
    dir.join(ENTRY).is_file().then_some(dir)
}

/// The installed bridge, when the app at `app_dir` runs through it (its extracted libraries
/// are [`ABI`]'s). Without a usable bridge this reads no file.
pub(crate) fn for_app(app_dir: &Path) -> Option<PathBuf> {
    let dir = installed()?;
    let stamp = fs::read_to_string(app_dir.join("lib/.stamp")).ok()?;
    stamp.starts_with(STAMP).then_some(dir)
}

/// Where a bridged app's view shows the guest system of the bridge at `dir`: (host path,
/// path in the view).
pub(crate) fn system_binds(dir: &Path) -> impl Iterator<Item = (PathBuf, PathBuf)> {
    SYSTEM
        .map(|part| {
            (
                dir.join("system").join(part),
                Path::new("/system").join(part),
            )
        })
        .into_iter()
}

/// Whether the library at `path` is arm64 code. Without a usable bridge this reads nothing,
/// so apps with native code for this device pay no file read per library.
pub(crate) fn is_guest(path: &Path) -> bool {
    static USABLE: OnceLock<bool> = OnceLock::new();
    *USABLE.get_or_init(|| installed().is_some()) && guest_elf::is_arm64(path)
}

type IsGuestCode = unsafe extern "C" fn(u64) -> bool;
type IsGuestFault = unsafe extern "C" fn(u64) -> bool;
type Load = unsafe extern "C" fn(*const c_char, *mut *const c_char) -> *mut c_void;
type Symbol = unsafe extern "C" fn(*mut c_void, *const c_char) -> u64;
type JniFunction = unsafe extern "C" fn(u64, *const c_char, *const c_char, bool) -> *const c_void;
type JniOnLoad = unsafe extern "C" fn(u64) -> *const c_void;

/// The entry library's functions (`jni_bridge.h`).
struct Api {
    is_guest_code: IsGuestCode,
    load: Load,
    symbol: Symbol,
    jni_function: JniFunction,
    jni_on_load: JniOnLoad,
}

type MethodShorty = unsafe extern "C" fn(*mut JNIEnv, jmethodID) -> *const c_char;
type HostSigaction =
    unsafe extern "C" fn(libc::c_int, *const libc::sigaction, *mut libc::sigaction) -> libc::c_int;
type HostSymbol = unsafe extern "C" fn(*const c_char, *const c_char) -> *mut c_void;
type Init = unsafe extern "C" fn(MethodShorty, HostSigaction, u64, HostSymbol) -> *const c_char;

/// The runtime's `droiduin_bridge_is_guest_fault` ([`IsGuestFault`]), set before the runtime
/// starts (its handlers are in place from then on); 0 in every process without the runtime.
static IS_GUEST_FAULT: AtomicUsize = AtomicUsize::new(0);

/// The runtime, once started in this process (or why it could not be).
static API: OnceLock<Result<Api, String>> = OnceLock::new();

/// Library files whose `Java_*` functions were handed out.
static BOUND: Mutex<Vec<PathBuf>> = Mutex::new(Vec::new());

/// A library loaded by [`load`].
pub(crate) struct Loaded {
    /// The `Java_*` exports of the library files not seen before (the library's and its
    /// dependencies' beside it): guest addresses and names.
    pub natives: Vec<(usize, String)>,
    /// Host code for its `JNI_OnLoad`, `jint (*)(JavaVM*, void*)`, if it has one that has
    /// not run yet; else 0.
    pub on_load: usize,
}

/// Loads the arm64 library at `path` with the guest linker, starting the runtime first.
pub(crate) fn load(vm: *mut JavaVM, path: &Path) -> Result<Loaded, String> {
    let api = API
        .get_or_init(|| start(vm))
        .as_ref()
        .map_err(|e| format!("ARM translation unavailable: {e}"))?;
    let c_path = CString::new(path.as_os_str().as_encoded_bytes()).map_err(|e| e.to_string())?;
    let mut error: *const c_char = ptr::null();
    // SAFETY: the runtime is started; `c_path` is a C string and `error` a valid out pointer.
    let handle = unsafe { (api.load)(c_path.as_ptr(), &mut error) };
    if handle.is_null() {
        // SAFETY: on failure `error` is a C string valid until this thread's next call.
        return Err(unsafe { CStr::from_ptr(error) }
            .to_string_lossy()
            .into_owned());
    }
    let symbol = |name: &str| {
        let name = CString::new(name).ok()?;
        // SAFETY: `handle` is a loaded guest library's, `name` a C string.
        let addr = unsafe { (api.symbol)(handle, name.as_ptr()) } as usize;
        (addr != 0).then_some(addr)
    };
    let mut bound = BOUND.lock().unwrap_or_else(|e| e.into_inner());
    let first_load = !bound.contains(&path.to_owned());
    let mut natives = Vec::new();
    // The library, then the dependencies beside it, breadth-first.
    let mut files = vec![path.to_owned()];
    let mut next = 0;
    while let Some(file) = files.get(next).cloned() {
        next += 1;
        let symbols = guest_elf::read(&file).map_err(|e| format!("{}: {e}", file.display()))?;
        for needed in symbols.needed {
            let dep = file.with_file_name(needed);
            if dep.is_file() && !files.contains(&dep) {
                files.push(dep);
            }
        }
        if bound.contains(&file) {
            continue;
        }
        bound.push(file);
        natives.extend(
            symbols
                .jni
                .into_iter()
                .filter_map(|n| Some((symbol(&n)?, n))),
        );
    }
    let on_load = match symbol("JNI_OnLoad") {
        // SAFETY: `pc` is the guest address of the library's JNI_OnLoad.
        Some(pc) if first_load => unsafe { (api.jni_on_load)(pc as u64) as usize },
        _ => 0,
    };
    Ok(Loaded { natives, on_load })
}

/// Whether `addr` is arm64 code: false in every process that loaded no arm64 library.
pub(crate) fn is_guest_code(addr: usize) -> bool {
    // SAFETY: the runtime is started; any address may be asked about.
    matches!(API.get(), Some(Ok(api)) if unsafe { (api.is_guest_code)(addr as u64) })
}

/// Whether a fault at `pc` on the calling thread is the guest's: for the JVM signal chaining's
/// handler. False in every process that loaded no arm64 library. Async-signal-safe.
pub(crate) fn is_guest_fault(pc: usize) -> bool {
    match IS_GUEST_FAULT.load(Ordering::Acquire) {
        0 => false,
        f => {
            // SAFETY: `f` is the runtime's droiduin_bridge_is_guest_fault, which takes any
            // address.
            unsafe { std::mem::transmute::<usize, IsGuestFault>(f)(pc as u64) }
        }
    }
}

/// Host code for `RegisterNatives` calling the guest JNI function at `addr`
/// ([`is_guest_code`]) of the method `name` with descriptor `desc`; `jni_args` unless the
/// function takes no `JNIEnv*` and class (a `@CriticalNative` method's). `None` for a
/// malformed descriptor.
pub(crate) fn wrap(addr: usize, name: &CStr, desc: &CStr, jni_args: bool) -> Option<*mut c_void> {
    let Ok(api) = API.get()? else { return None };
    let shorty = CString::new(shorty(desc.to_str().ok()?)?).ok()?;
    // SAFETY: `addr` is a guest function's address; both strings are C strings.
    let code = unsafe { (api.jni_function)(addr as u64, shorty.as_ptr(), name.as_ptr(), jni_args) };
    Some(code.cast_mut())
}

/// Starts the runtime from the installed component.
fn start(vm: *mut JavaVM) -> Result<Api, String> {
    let dir = installed().ok_or("the arm64 bridge component is not installed")?;
    let entry = dir.join(ENTRY);
    let c_entry = CString::new(entry.as_os_str().as_encoded_bytes()).map_err(|e| e.to_string())?;
    jvmti(vm)?;
    // SAFETY: plain libc calls with valid arguments; the symbols have the types
    // jni_bridge.h declares, and `method_shorty` is ready (`jvmti` succeeded).
    unsafe {
        // No core dumps of the address space the runtime reserves (see the module docs).
        let none = libc::rlimit {
            rlim_cur: 0,
            rlim_max: 0,
        };
        libc::setrlimit(libc::RLIMIT_CORE, &none);
        let lib = libc::dlopen(c_entry.as_ptr(), libc::RTLD_NOW | libc::RTLD_LOCAL);
        if lib.is_null() {
            let e = libc::dlerror();
            return Err(match e.is_null() {
                true => format!("{}: dlopen failed", entry.display()),
                false => CStr::from_ptr(e).to_string_lossy().into_owned(),
            });
        }
        let sym = |name: &CStr| {
            let p = libc::dlsym(lib, name.as_ptr());
            match p.is_null() {
                true => Err(format!("{}: no {name:?}", entry.display())),
                false => Ok(p),
            }
        };
        let init = sym(c"droiduin_bridge_init")?;
        let init = std::mem::transmute::<*mut c_void, Init>(init);
        let api = Api {
            is_guest_code: std::mem::transmute::<*mut c_void, IsGuestCode>(sym(
                c"droiduin_bridge_is_guest_code",
            )?),
            load: std::mem::transmute::<*mut c_void, Load>(sym(c"droiduin_bridge_load")?),
            symbol: std::mem::transmute::<*mut c_void, Symbol>(sym(c"droiduin_bridge_symbol")?),
            jni_function: std::mem::transmute::<*mut c_void, JniFunction>(sym(
                c"droiduin_bridge_jni_function",
            )?),
            jni_on_load: std::mem::transmute::<*mut c_void, JniOnLoad>(sym(
                c"droiduin_bridge_jni_on_load",
            )?),
        };
        let is_guest_fault = sym(c"droiduin_bridge_is_guest_fault")?;
        IS_GUEST_FAULT.store(is_guest_fault as usize, Ordering::Release);
        let error = init(
            method_shorty,
            crate::ndk::shim::bridge_sigaction,
            crate::ndk::shim::jvm_claimed_signals(),
            host_symbol,
        );
        if !error.is_null() {
            return Err(CStr::from_ptr(error).to_string_lossy().into_owned());
        }
        Ok(api)
    }
}

/// The guest system libraries' host side, for the runtime (`droiduin_bridge_host_symbol_fn`):
/// what the NDK shim binds `name` of the system library `library` to, the same binding an
/// x86_64 library of the app gets, or null. With a null `name`, non-null when the shim serves
/// the whole library: every system library it has but libc, libm and libdl, whose proxies are
/// the runtime's own (they ask for single functions: system properties, name resolution, the
/// allocator).
unsafe extern "C" fn host_symbol(library: *const c_char, name: *const c_char) -> *mut c_void {
    // SAFETY: the runtime passes a C string library name.
    let library = unsafe { CStr::from_ptr(library) }.to_bytes();
    let Some(lib) = std::str::from_utf8(library)
        .ok()
        .and_then(crate::ndk::shim::system_lib)
    else {
        return ptr::null_mut();
    };
    if name.is_null() {
        return match lib.name {
            "libc.so" | "libm.so" | "libdl.so" => ptr::null_mut(),
            _ => ptr::from_ref(lib).cast_mut().cast(),
        };
    }
    // SAFETY: a non-null name is a C string.
    let name = unsafe { CStr::from_ptr(name) }.to_bytes();
    crate::ndk::shim::lookup(lib, name).map_or(ptr::null_mut(), |a| a as *mut c_void)
}

/// ART's shorty of a method descriptor: the return type, then the parameters, every
/// reference (class or array) as `L`. `None` for a malformed descriptor.
fn shorty(desc: &str) -> Option<String> {
    let (params, ret) = desc.strip_prefix('(')?.split_once(')')?;
    let mut out = String::with_capacity(params.len() + 1);
    let mut one = |mut rest: &str| -> Option<usize> {
        let start = rest.len();
        let arrays = rest.len() - rest.trim_start_matches('[').len();
        rest = &rest[arrays..];
        let c = rest.chars().next()?;
        match c {
            'L' => rest = &rest[rest.find(';')? + 1..],
            'Z' | 'B' | 'C' | 'S' | 'I' | 'J' | 'F' | 'D' => rest = &rest[1..],
            'V' if arrays == 0 => rest = &rest[1..],
            _ => return None,
        }
        out.push(if arrays > 0 { 'L' } else { c });
        Some(start - rest.len())
    };
    (one(ret)? == ret.len()).then_some(())?;
    let mut rest = params;
    while !rest.is_empty() {
        rest = &rest[one(rest)?..];
    }
    // `void` is a return type only.
    (!out[1..].contains('V')).then_some(out)
}

// JVMTI (jvmti.h): the interface version asked for, and jvmtiInterface_1 slots (function
// number minus one).
const JVMTI_VERSION_1_2: jint = 0x3001_0200;
const JVMTI_DEALLOCATE: usize = 46;
const JVMTI_GET_METHOD_NAME: usize = 63;

/// The process's JVMTI env for [`method_shorty`] (an address: usable from any thread).
static JVMTI: OnceLock<usize> = OnceLock::new();

fn jvmti(vm: *mut JavaVM) -> Result<(), String> {
    let mut env: *mut c_void = ptr::null_mut();
    // SAFETY: `vm` is the process's live JavaVM.
    let got = unsafe { (**vm).GetEnv.ok_or("no GetEnv")?(vm, &mut env, JVMTI_VERSION_1_2) };
    if got != 0 || env.is_null() {
        return Err("JVMTI is not available".into());
    }
    let _ = JVMTI.set(env as usize);
    Ok(())
}

/// The shorty of `method`, for the runtime (`droiduin_bridge_method_shorty_fn`): valid until
/// the calling thread asks again. Empty if the JVM doesn't know the method.
unsafe extern "C" fn method_shorty(_env: *mut JNIEnv, method: jmethodID) -> *const c_char {
    thread_local!(static LAST: RefCell<CString> = RefCell::default());
    type GetMethodName = unsafe extern "system" fn(
        *mut c_void,
        jmethodID,
        *mut *mut c_char,
        *mut *mut c_char,
        *mut *mut c_char,
    ) -> jint;
    type Deallocate = unsafe extern "system" fn(*mut c_void, *mut c_char) -> jint;
    let mut found = None;
    if let Some(&env) = JVMTI.get() {
        let env = env as *mut c_void;
        // SAFETY: `env` is a live JVMTI env, whose first word points at its function table;
        // GetMethodName allocates the descriptor, which is copied and deallocated.
        unsafe {
            let slot = |i: usize| *(*env.cast::<*const *const c_void>()).add(i);
            let name: GetMethodName = std::mem::transmute(slot(JVMTI_GET_METHOD_NAME));
            let deallocate: Deallocate = std::mem::transmute(slot(JVMTI_DEALLOCATE));
            let mut desc: *mut c_char = ptr::null_mut();
            if name(env, method, ptr::null_mut(), &mut desc, ptr::null_mut()) == 0
                && !desc.is_null()
            {
                found = CStr::from_ptr(desc).to_str().ok().and_then(shorty);
                deallocate(env, desc);
            }
        }
    }
    LAST.with(|last| {
        *last.borrow_mut() = found.and_then(|s| CString::new(s).ok()).unwrap_or_default();
        last.borrow().as_ptr()
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shorty_of_descriptors() {
        assert_eq!(shorty("()V").as_deref(), Some("V"));
        assert_eq!(shorty("(II)I").as_deref(), Some("III"));
        assert_eq!(
            shorty("(Ljava/lang/String;[J[[Ljava/lang/Object;DZ)[B").as_deref(),
            Some("LLLLDZ")
        );
        for bad in [
            "", "II)I", "(I", "(V)V", "(Lfoo)V", "(I)", "(I)[V", "(I)II", "(Q)V",
        ] {
            assert_eq!(shorty(bad), None, "{bad:?}");
        }
    }

    #[test]
    fn the_bridge_is_off_without_the_switch() {
        // The gate and every user run without it: nothing may reach the bridge.
        if std::env::var_os(SWITCH).is_none() {
            assert_eq!(installed(), None);
        }
    }
}
