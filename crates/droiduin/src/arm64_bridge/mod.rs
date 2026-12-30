//! ARM translation for apps whose native code is for ARM only: their `arm64-v8a` libraries
//! run through the arm64 bridge, an optional component (`components/arm64-bridge`, built by
//! `bridge/` in the source tree: Berberis' arm64 -> x86_64 runtime with a glibc host layer,
//! and the guest's arm64 bionic system).
//!
//! **Separate paths.** An app whose native code for this device's ABI is complete never
//! gets here: which libraries an install extracts decides it
//! ([`crate::install::extract_native_libs`], by `crate::native_libs::plan`), and the library
//! dir's stamp records it: the app's `arm64-v8a` libraries alone when it has none for the
//! device's ([`STAMP`]), or the device's with only the arm64 ones the device's set lacks
//! ([`HYBRID_STAMP`]: those load through the bridge, the others natively). Either way they are
//! in `lib/arm64/` ([`ISA`]), as Android keeps an app's `arm64-v8a` libraries. Only such an app's sandbox shows the component and the guest system
//! ([`for_app`], [`system_binds`]), only its process looks at what a library file is
//! ([`enable`], [`is_guest`]). Such a process loads the runtime's library before the JVM
//! starts, which only reserves the address range of the code it will translate ([`enable`]);
//! the runtime starts when the process first loads an arm64 library ([`load`]), never before.
//!
//! **The switch.** Experimental, so off by default: the Hub's Advanced page turns ARM
//! translation on (`settings::Store::arm_translation`), and the environment variable
//! [`SWITCH`] overrides the setting (tests). Off, or without the component, [`installed`] is
//! `None`: installs of ARM-only apps are refused, and nothing here is reached.
//!
//! **In the process.** The guest linker (`/system/bin/arm64/linker64`, started by the
//! runtime with the guest `app_process64`) loads the library and its dependencies, in a
//! namespace that searches the app's library directory first, as the classloader namespace
//! libnativeloader makes on Android (`droiduin_bridge_load`); guest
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
//! libjnigraphics, libnativewindow, libaaudio, libOpenSLES, libmediandk, libvulkan) are
//! Berberis' stubs,
//! whose proxies call the NDK shim, as an x86_64 library of the app would ([`host_symbol`]):
//! guest functions handed to them (looper and debug callbacks) are wrapped by the proxies' own
//! trampolines. The guest libc proxy takes system properties, name resolution and the
//! allocator from the shim too, and the guest liblog logs through the shim's logger. Guest
//! stub libraries without a proxy (libandroid_runtime, libcamera2ndk, ...) load, and their
//! functions abort, named, when called. libvulkan's proxy is Berberis' generated one (every
//! Vulkan type and function, from the Vulkan registry), over the shim's Vulkan.
//!
//! **NativeActivity.** A `NativeActivity` whose library is arm64 gets a handle for it
//! ([`activity_handle`]) and host code for its `ANativeActivity_onCreate`
//! ([`activity_on_create`]): Berberis gives the guest its own `ANativeActivity` and wraps the
//! callbacks it sets into the host one's.
//!
//! **Identity.** The device stays x86_64 first (`crate::device`): with the bridge usable
//! every process lists `x86_64,arm64-v8a`, as an x86 Android device with a native bridge, so
//! stores deliver x86_64 builds where they exist. A process whose app runs wholly through the
//! bridge differs as ART's native bridge makes it differ (`SetupEnvironment` in
//! `art/libnativebridge/native_bridge.cc`): `Build.CPU_ABI` is `arm64-v8a` and `os.arch`
//! `aarch64`, while `Build.SUPPORTED_ABIS` and the system properties stay the device's (a
//! phone profile's are arm64's alone, `crate::device`); its `ApplicationInfo.primaryCpuAbi`
//! is `arm64-v8a` (`crate::run` tells the framework with `droiduin.app_abi`). Its
//! `/proc/cpuinfo` shows the guest's CPU ([`cpuinfo`]), and its view has the guest system at
//! Android's standard paths too ([`system_links`]). An app installed to use the bridge
//! doesn't start without it ([`UNAVAILABLE`]); its libraries stay.
//!
//! A bridged process reserves tens of GB of address space, which makes a core dump take
//! many seconds: its core size limit is set to 0 when the runtime starts.

pub(crate) mod build;
pub(crate) mod cpuinfo;
mod guest_elf;

use std::{
    collections::BTreeSet,
    ffi::{CStr, CString, c_char, c_void},
    path::{Path, PathBuf},
    ptr,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, AtomicUsize, Ordering},
    },
};

use jni::sys::{JNIEnv, JavaVM, jint, jmethodID};
use prefix::Prefix;

/// The ABI whose libraries run through the bridge.
pub(crate) const ABI: &str = "arm64-v8a";

/// The VM option of every process of an app that uses the bridge ([`for_app`]): the Java heap
/// at 4 GiB or above, out of the code window [`open`] reserves. Such a process's VM finds
/// [2 GiB, 4 GiB) taken and places the heap there anyway, so it compresses object pointers
/// zero-based (shifted by 3) where other apps' are unscaled. The AOT cache's creation, a
/// `java` of its own that reserves nothing (`crate::cds`), gets the option too, or it would
/// record unscaled pointers that every run then rewrites in the cache's archived heap ("heap
/// data quick relocation not possible"). It names its own cache, so turning the bridge on
/// or off never maps a cache made for the other placement.
pub(crate) const HEAP_BASE: &str = "-XX:HeapBaseMinAddress=4g";

/// Overrides the setting (tests): `0` turns ARM translation off, anything else on.
const SWITCH: &str = "DROIDUIN_ARM64_BRIDGE";

/// The first lines of a library dir's stamp when its libraries are [`ABI`]'s, or the device's
/// with the [`ABI`] ones the device's set lacks; and [`ABI`]'s instruction set, the dir in
/// the app's `lib/` of those libraries.
pub(crate) use prefix::native_code::{ARM64_ISA as ISA, BRIDGED_STAMP as STAMP, HYBRID_STAMP};

/// Why an app installed to use the bridge doesn't start without it.
pub(crate) const UNAVAILABLE: &str = "the app has native code for ARM (arm64-v8a) that runs \
    through ARM translation, which is not available: turn it on in the Hub (Advanced → \
    Experimental → ARM translation) and install its component (Components → ARM translation)";

/// Why a component older than this Droiduin's bridge interface is not used.
const TOO_OLD: &str = "the ARM translation component is older than this Droiduin needs (0.4.0): \
    build it again (sh bridge/build.sh && sh bridge/package.sh) and install it";

/// The component's entry library, in its `lib/`.
const ENTRY: &str = "lib/libdroiduin_arm64_bridge.so";

/// The guest system's parts in the component's `system/`, shown at the same paths under
/// `/system`.
const SYSTEM: [&str; 3] = ["bin/arm64", "lib64/arm64", "etc/ld.config.arm64.txt"];

/// Whether ARM translation is on: [`SWITCH`] when set, else the setting in `store` (read from
/// the prefix when not given).
pub(crate) fn switch_on(prefix: &Prefix, store: Option<&settings::Store>) -> bool {
    match std::env::var_os(SWITCH).filter(|v| !v.is_empty()) {
        Some(v) => v != "0",
        None => match store {
            Some(s) => s.arm_translation(),
            None => settings::Store::load(&settings::store_path(&prefix.root))
                .is_ok_and(|s| s.arm_translation()),
        },
    }
}

/// The installed bridge (its active version's directory), when it may be used: on an x86_64
/// host, with ARM translation on.
pub(crate) fn installed() -> Option<PathBuf> {
    installed_with(None)
}

/// [`installed`], with the settings already read.
pub(crate) fn installed_with(store: Option<&settings::Store>) -> Option<PathBuf> {
    if !cfg!(target_arch = "x86_64") {
        return None;
    }
    let prefix = Prefix::from_env().ok()?;
    if !switch_on(&prefix, store) {
        return None;
    }
    let dir = prefix.arm64_bridge().current_dir()?;
    dir.join(ENTRY).is_file().then_some(dir)
}

/// The bridge for one app.
pub(crate) struct ForApp {
    /// The installed bridge ([`installed`]).
    pub dir: PathBuf,
    /// All the app's native code runs through it ([`STAMP`]), not only the libraries the
    /// device's set lacks ([`HYBRID_STAMP`]).
    pub whole: bool,
}

/// The installed bridge, when the app at `app_dir` uses it (its library dir's stamp says so).
/// For any other app this reads its stamp, no more.
pub(crate) fn for_app(app_dir: &Path) -> Option<ForApp> {
    let code = prefix::native_code::NativeCode::installed(app_dir);
    code.translated().then_some(())?;
    Some(ForApp {
        dir: installed()?,
        whole: code == prefix::native_code::NativeCode::Bridged,
    })
}

/// What an install reads of the library file `data` (64-bit ELF, of any ABI): the libraries
/// it needs, and whether Java binds to it (`Java_*` functions or `JNI_OnLoad`). `None` when it
/// is not such a file.
pub(crate) fn library(data: &[u8]) -> Option<(Vec<String>, bool)> {
    let symbols = guest_elf::parse(data)?;
    Some((symbols.needed, symbols.on_load || !symbols.jni.is_empty()))
}

/// Whether this process's app uses the bridge ([`enable`]).
static ENABLED: AtomicBool = AtomicBool::new(false);

/// Lets this process load arm64 libraries: its app uses the bridge ([`for_app`]). Call before
/// the JVM starts: the runtime reserves where its translated code goes now (`open`).
pub(crate) fn enable() {
    ENABLED.store(true, Ordering::Relaxed);
    if let Err(e) = open() {
        eprintln!("W/droiduin: arm64 bridge: {e}");
    }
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

/// Android's standard paths of the guest system of the bridge at `dir`, for an app whose
/// native code all runs through it: (link, target) in the view. Code opens or `dlopen`s
/// these where [`system_binds`] shows the files under `arm64/`.
pub(crate) fn system_links(dir: &Path) -> Vec<(PathBuf, PathBuf)> {
    const BIONIC: [&str; 3] = ["libc.so", "libdl.so", "libm.so"];
    const APEX: &str = "/apex/com.android.runtime";
    let mut links: Vec<(PathBuf, PathBuf)> = vec![
        ("/system/bin/linker64".into(), "arm64/linker64".into()),
        (
            Path::new(APEX).join("bin/linker64"),
            "/system/bin/arm64/linker64".into(),
        ),
    ];
    let libraries = std::fs::read_dir(dir.join("system/lib64/arm64"));
    for entry in libraries.into_iter().flatten().flatten() {
        let name = entry.file_name();
        let Some(name) = name.to_str().filter(|n| n.ends_with(".so")) else {
            continue;
        };
        links.push((
            Path::new("/system/lib64").join(name),
            Path::new("arm64").join(name),
        ));
        if BIONIC.contains(&name) {
            links.push((
                Path::new(APEX).join("lib64/bionic").join(name),
                Path::new("/system/lib64/arm64").join(name),
            ));
        }
    }
    links.sort_unstable();
    links
}

/// Whether the library at `path` is arm64 code. In a process whose app doesn't use the bridge
/// this reads nothing, so apps with native code for this device pay no file read per library.
pub(crate) fn is_guest(path: &Path) -> bool {
    ENABLED.load(Ordering::Relaxed) && guest_elf::is_arm64(path)
}

/// The arm64 library file `path` names, if it names one: the file itself, or the extracted
/// copy of a library in an APK (`crate::ndk::in_apk`).
pub(crate) fn guest_file(path: &Path) -> Option<PathBuf> {
    match is_guest(path) {
        true => Some(path.to_owned()),
        false if ENABLED.load(Ordering::Relaxed) => {
            crate::ndk::in_apk(path).filter(|p| is_guest(p))
        }
        false => None,
    }
}

type IsGuestCode = unsafe extern "C" fn(u64) -> bool;
type IsGuestFault = unsafe extern "C" fn(u64) -> bool;
type Load = unsafe extern "C" fn(*const c_char, *mut *const c_char) -> *mut c_void;
type Symbol = unsafe extern "C" fn(*mut c_void, *const c_char) -> u64;
type JniFunction = unsafe extern "C" fn(u64, *const c_char, *const c_char, bool) -> *const c_void;
type JniOnLoad = unsafe extern "C" fn(u64) -> *const c_void;
type ActivityOnCreate = unsafe extern "C" fn(u64) -> *const c_void;

/// The entry library's functions (`jni_bridge.h`).
struct Api {
    is_guest_code: IsGuestCode,
    load: Load,
    symbol: Symbol,
    jni_function: JniFunction,
    jni_on_load: JniOnLoad,
    activity_on_create: ActivityOnCreate,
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

/// Library files [`load`] was asked for: their `JNI_OnLoad` runs on the first, as ART's
/// `LoadNativeLibrary` runs it for a library no `loadLibrary` loaded before, one already
/// loaded as another's dependency included.
static LOADED: Mutex<Vec<PathBuf>> = Mutex::new(Vec::new());

/// A library loaded by [`load`].
pub(crate) struct Loaded {
    /// The `Java_*` exports of the library files not seen before (the library's and its
    /// dependencies' beside it): guest addresses and names.
    pub natives: Vec<(usize, String)>,
    /// Host code for its `JNI_OnLoad`, `jint (*)(JavaVM*, void*)`, if it has one that has
    /// not run yet; else 0.
    pub on_load: usize,
    /// The guest linker's handle of the library.
    handle: usize,
}

/// The guest libraries `NativeActivity.nLoad` loaded, by [`activity_handle`].
static ACTIVITY_LIBS: Mutex<Vec<usize>> = Mutex::new(Vec::new());

/// What `NativeActivity.nLoad` returns for a guest library, for `nCreate`: odd, where a
/// host library's handle (an address) is even ([`is_activity_handle`]).
pub(crate) fn activity_handle(loaded: &Loaded) -> i64 {
    let mut libs = ACTIVITY_LIBS.lock().unwrap_or_else(|e| e.into_inner());
    let i = match libs.iter().position(|&h| h == loaded.handle) {
        Some(i) => i,
        None => {
            libs.push(loaded.handle);
            libs.len() - 1
        }
    };
    ((i as i64) << 1) | 1
}

/// Whether `nLoad`'s result `h` is a guest library's ([`activity_handle`]). False in every
/// process that loaded no arm64 library.
pub(crate) fn is_activity_handle(h: i64) -> bool {
    h & 1 == 1 && matches!(API.get(), Some(Ok(_)))
}

/// Host code for the function `func` (`ANativeActivity_onCreate` or the one the activity
/// names) of the guest library behind `h` ([`activity_handle`]): `void (*)(ANativeActivity*,
/// void*, size_t)`, the guest getting its own `ANativeActivity` and its callbacks wrapped
/// into the host one's (Berberis' native_activity). `None` without such a function.
pub(crate) fn activity_on_create(h: i64, func: &str) -> Option<usize> {
    let Some(Ok(api)) = API.get() else {
        return None;
    };
    let handle = *ACTIVITY_LIBS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .get((h >> 1) as usize)?;
    let name = CString::new(func).ok()?;
    // SAFETY: `handle` is a loaded guest library's, `name` a C string.
    let pc = unsafe { (api.symbol)(handle as *mut c_void, name.as_ptr()) };
    // SAFETY: `pc` is the guest address of that function.
    (pc != 0).then(|| unsafe { (api.activity_on_create)(pc) } as usize)
}

/// Loads the arm64 library at `path` with the guest linker, starting the runtime first.
pub(crate) fn load(vm: *mut JavaVM, path: &Path) -> Result<Loaded, String> {
    let api = API
        .get_or_init(|| start(vm))
        .as_ref()
        .map_err(|e| format!("ARM translation unavailable: {e}"))?;
    let open = |path: &Path| {
        let c_path =
            CString::new(path.as_os_str().as_encoded_bytes()).map_err(|e| e.to_string())?;
        let mut error: *const c_char = ptr::null();
        // SAFETY: the runtime is started; `c_path` is a C string and `error` a valid out
        // pointer.
        let handle = unsafe { (api.load)(c_path.as_ptr(), &mut error) };
        match handle.is_null() {
            // SAFETY: on failure `error` is a C string valid until this thread's next call.
            true => Err(unsafe { CStr::from_ptr(error) }
                .to_string_lossy()
                .into_owned()),
            false => Ok(handle),
        }
    };
    let handle = open(path)?;
    let symbol = |name: &str| {
        let name = CString::new(name).ok()?;
        // SAFETY: `handle` is a loaded guest library's, `name` a C string.
        let addr = unsafe { (api.symbol)(handle, name.as_ptr()) } as usize;
        (addr != 0).then_some(addr)
    };
    let first_load = {
        let mut loaded = LOADED.lock().unwrap_or_else(|e| e.into_inner());
        let first = !loaded.iter().any(|p| p == path);
        if first {
            loaded.push(path.to_owned());
        }
        first
    };
    let mut bound = BOUND.lock().unwrap_or_else(|e| e.into_inner());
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
    Ok(Loaded {
        natives,
        on_load,
        handle: handle as usize,
    })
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

/// Loads the installed component's entry library (once: later calls get the same handle) and
/// has the runtime reserve the address range its translated code needs, [2 GiB, 4 GiB) as far
/// as it is free: the JVM, started later, would otherwise take most of it for its heap, AOT
/// cache and class space, and a large app (Shopee: 350 MB of code) would run out of it.
/// Components older than 0.4.2 reserve it when the runtime starts.
fn open() -> Result<(PathBuf, *mut c_void), String> {
    let dir = installed().ok_or("the arm64 bridge component is not installed")?;
    let entry = dir.join(ENTRY);
    let c_entry = CString::new(entry.as_os_str().as_encoded_bytes()).map_err(|e| e.to_string())?;
    // SAFETY: plain libc calls with valid arguments; the reserve function has the type
    // jni_bridge.h declares.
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
        let reserve = libc::dlsym(lib, c"droiduin_bridge_reserve_code_window".as_ptr());
        if !reserve.is_null() {
            std::mem::transmute::<*mut c_void, unsafe extern "C" fn()>(reserve)();
        }
        Ok((entry, lib))
    }
}

/// Starts the runtime from the installed component.
fn start(vm: *mut JavaVM) -> Result<Api, String> {
    let (entry, lib) = open()?;
    jvmti(vm)?;
    // SAFETY: plain libc calls with valid arguments; the symbols have the types
    // jni_bridge.h declares, and `method_shorty` is ready (`jvmti` succeeded).
    unsafe {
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
            // New in 0.4.0, whose libraries also load in the app's namespace: an older
            // component is refused whole.
            activity_on_create: std::mem::transmute::<*mut c_void, ActivityOnCreate>(
                sym(c"droiduin_bridge_native_activity_on_create").map_err(|_| TOO_OLD)?,
            ),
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

/// The shorty of `method`, for the runtime (`droiduin_bridge_method_shorty_fn`): valid for the
/// process's life, so also from a guest thread's exit-time callbacks, after its Rust
/// thread-locals are gone. Empty if the JVM doesn't know the method.
unsafe extern "C" fn method_shorty(_env: *mut JNIEnv, method: jmethodID) -> *const c_char {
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
    found.map_or(c"".as_ptr(), |s| intern_shorty(&s))
}

/// `shorty` as a C string kept for the process's life: one copy of each, and there are few
/// (each a return type and parameter types out of nine letters).
fn intern_shorty(shorty: &str) -> *const c_char {
    static SHORTIES: Mutex<BTreeSet<&'static CStr>> = Mutex::new(BTreeSet::new());
    let Ok(owned) = CString::new(shorty) else {
        return c"".as_ptr();
    };
    let mut set = SHORTIES.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(known) = set.get(owned.as_c_str()) {
        return known.as_ptr();
    }
    let kept: &'static CStr = Box::leak(owned.into_boxed_c_str());
    set.insert(kept);
    kept.as_ptr()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn standard_paths_link_to_the_guest_system() {
        let dir = std::env::temp_dir().join(format!("droiduin-links-{}", std::process::id()));
        let libraries = dir.join("system/lib64/arm64");
        std::fs::create_dir_all(&libraries).unwrap();
        for name in ["libc.so", "liblog.so", "notes.txt"] {
            std::fs::write(libraries.join(name), "").unwrap();
        }
        let links = system_links(&dir);
        std::fs::remove_dir_all(&dir).unwrap();
        let target = |link: &str| {
            let found = links.iter().find(|(l, _)| l == Path::new(link));
            found.map(|(_, t)| t.to_str().unwrap())
        };
        assert_eq!(target("/system/lib64/libc.so"), Some("arm64/libc.so"));
        assert_eq!(target("/system/lib64/liblog.so"), Some("arm64/liblog.so"));
        assert_eq!(
            target("/apex/com.android.runtime/lib64/bionic/libc.so"),
            Some("/system/lib64/arm64/libc.so")
        );
        assert_eq!(
            target("/apex/com.android.runtime/lib64/bionic/liblog.so"),
            None
        );
        assert_eq!(target("/system/bin/linker64"), Some("arm64/linker64"));
        assert_eq!(links.len(), 5);
    }

    /// Every name the bridge's proxy libraries ask the host for (`$DROIDUIN_PROXIED`: lines of
    /// `library<TAB>name`, which `tests/framework/arm64-bridge.sh` extracts from the proxies'
    /// trampoline tables) resolves through [`host_symbol`], except the known gaps listed in
    /// `bridge/proxy-gaps.txt`. A guest call of a gap aborts naming it; a new gap, or a listed
    /// one that now resolves, fails here with the list to update.
    #[test]
    #[ignore = "reads $DROIDUIN_PROXIED; run through tests/framework/arm64-bridge.sh"]
    fn proxied_names_resolve() {
        let proxied = std::fs::read_to_string(
            std::env::var("DROIDUIN_PROXIED").expect("set DROIDUIN_PROXIED"),
        )
        .unwrap();
        let gaps_file = concat!(env!("CARGO_MANIFEST_DIR"), "/../../bridge/proxy-gaps.txt");
        let listed = std::fs::read_to_string(gaps_file).unwrap();
        let listed: BTreeSet<&str> = listed
            .lines()
            .filter(|l| !l.is_empty() && !l.starts_with('#'))
            .collect();
        let mut gaps = BTreeSet::new();
        for line in proxied.lines() {
            let (library, name) = line.split_once('\t').unwrap();
            let (library, name) = (CString::new(library).unwrap(), CString::new(name).unwrap());
            // SAFETY: two C strings.
            if unsafe { host_symbol(library.as_ptr(), name.as_ptr()) }.is_null() {
                gaps.insert(line);
            }
        }
        let new: Vec<_> = gaps.difference(&listed).collect();
        let fixed: Vec<_> = listed.difference(&gaps).collect();
        assert!(
            new.is_empty() && fixed.is_empty(),
            "{} proxied names resolve to nothing ({gaps_file}: {} listed)\nnew gaps: {new:#?}\n\
             listed but resolved now: {fixed:#?}",
            gaps.len(),
            listed.len()
        );
    }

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
    fn shorties_are_kept_once() {
        let a = intern_shorty("VLI");
        assert_eq!(a, intern_shorty(&String::from("VLI")));
        assert_ne!(a, intern_shorty("VL"));
        // SAFETY: interned shorties live for the process.
        assert_eq!(unsafe { CStr::from_ptr(a) }, c"VLI");
    }

    #[test]
    fn the_switch_overrides_the_setting() {
        // The gate and every user run without the variable: the setting decides.
        if std::env::var_os(SWITCH).is_none() {
            let prefix = Prefix {
                root: "/nonexistent".into(),
            };
            let mut store = settings::Store::default();
            assert!(!switch_on(&prefix, Some(&store)));
            assert!(!switch_on(&prefix, None));
            store.set_arm_translation(true);
            assert!(switch_on(&prefix, Some(&store)));
        }
    }
}
