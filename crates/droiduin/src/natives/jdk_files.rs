//! Java code's reads of the process's own `/proc` files that name host paths (`maps`,
//! `mountinfo`, ...): `crate::proc_view`'s view, as native code gets it
//! (`crate::ndk::shim::procfs`).
//!
//! The JDK's own natives that open a file by path are bound again here, each to a function
//! that, for a file the view covers opened for reading, has the JDK's open the view instead
//! (its copy, through `/proc/self/fd/<n>`) and otherwise calls the JDK's function as it is:
//! `java.io.FileInputStream.open0` and `RandomAccessFile.open0` (`java.io`, `FileReader`,
//! Kotlin's `readText`), `sun.nio.fs.UnixNativeDispatcher.open0` (`java.nio.file.Files`), and
//! `sun.nio.fs.LinuxNativeDispatcher.setmntent0`, glibc's `setmntent` through which the
//! JDK's `FileStore`s read the mounts (`/proc/mounts` to find a path's store, `/etc/mtab`,
//! a link to `/proc/self/mounts`, to list them all).
//! Where the JDK's functions can't be found (another JDK's library names), nothing is bound
//! and Java code reads the kernel's files.

use std::{
    ffi::{CStr, CString, OsStr, c_char, c_int, c_void},
    os::unix::ffi::OsStrExt as _,
    path::Path,
    sync::OnceLock,
};

use jni::{
    JNIEnv, NativeMethod,
    sys::{self, jint, jlong, jobject, jstring},
};

type StreamOpen = unsafe extern "system" fn(*mut sys::JNIEnv, jobject, jstring);
type RandomOpen = unsafe extern "system" fn(*mut sys::JNIEnv, jobject, jstring, jint);
type NioOpen = unsafe extern "system" fn(*mut sys::JNIEnv, jobject, jlong, jint, jint) -> jint;
type SetMntEnt = unsafe extern "system" fn(*mut sys::JNIEnv, jobject, jlong, jlong) -> jlong;

/// The JDK's functions, found at registration.
struct Jdk {
    stream: StreamOpen,
    random: RandomOpen,
    nio: NioOpen,
    setmntent: SetMntEnt,
}

static JDK: OnceLock<Jdk> = OnceLock::new();

/// `symbol` of the loaded JDK library `lib` (by its soname).
fn jdk_symbol(lib: &CStr, symbol: &CStr) -> Option<*mut c_void> {
    // SAFETY: dlopen of a library already loaded (RTLD_NOLOAD loads nothing); the handle is
    // never closed, so the library stays as long as the VM does anyway.
    let handle = unsafe { libc::dlopen(lib.as_ptr(), libc::RTLD_NOW | libc::RTLD_NOLOAD) };
    if handle.is_null() {
        return None;
    }
    // SAFETY: a valid handle and a NUL-terminated name.
    let f = unsafe { libc::dlsym(handle, symbol.as_ptr()) };
    (!f.is_null()).then_some(f)
}

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    // Initializing the dispatcher loads libnio.
    env.find_class("sun/nio/fs/UnixNativeDispatcher")?;
    let found = || -> Option<Jdk> {
        let java = c"libjava.so";
        let stream = jdk_symbol(java, c"Java_java_io_FileInputStream_open0")?;
        let random = jdk_symbol(java, c"Java_java_io_RandomAccessFile_open0")?;
        let nio = jdk_symbol(c"libnio.so", c"Java_sun_nio_fs_UnixNativeDispatcher_open0")?;
        let setmntent = jdk_symbol(
            c"libnio.so",
            c"Java_sun_nio_fs_LinuxNativeDispatcher_setmntent0",
        )?;
        // SAFETY: the JDK's JNI functions of these methods, whose signatures they have.
        unsafe {
            Some(Jdk {
                stream: std::mem::transmute::<*mut c_void, StreamOpen>(stream),
                random: std::mem::transmute::<*mut c_void, RandomOpen>(random),
                nio: std::mem::transmute::<*mut c_void, NioOpen>(nio),
                setmntent: std::mem::transmute::<*mut c_void, SetMntEnt>(setmntent),
            })
        }
    };
    let Some(jdk) = found() else {
        eprintln!("W/droiduin: the JDK's file natives were not found: /proc views not bound");
        return Ok(());
    };
    let _ = JDK.set(jdk);
    let bind = |name: &str, sig: &str, f: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr: f,
    };
    env.register_native_methods(
        "java/io/FileInputStream",
        &[bind(
            "open0",
            "(Ljava/lang/String;)V",
            stream_open as *mut c_void,
        )],
    )?;
    env.register_native_methods(
        "java/io/RandomAccessFile",
        &[bind(
            "open0",
            "(Ljava/lang/String;I)V",
            random_open as *mut c_void,
        )],
    )?;
    env.register_native_methods(
        "sun/nio/fs/UnixNativeDispatcher",
        &[bind("open0", "(JII)I", nio_open as *mut c_void)],
    )?;
    env.register_native_methods(
        "sun/nio/fs/LinuxNativeDispatcher",
        &[bind("setmntent0", "(JJ)J", setmntent_open as *mut c_void)],
    )
}

/// A view of `path` (see the module docs): its descriptor and the path that opens it again.
fn view_of(path: &[u8]) -> Option<(c_int, String)> {
    let file = crate::proc_view::own_file(path)?;
    let fd = crate::proc_view::open(Path::new(OsStr::from_bytes(path)), file, true)?;
    Some((fd, format!("/proc/self/fd/{fd}")))
}

/// [`view_of`] for a Java path string.
///
/// # Safety
/// `env` is the current thread's and `path` a live local reference (or null).
unsafe fn java_view(env: *mut sys::JNIEnv, path: jstring) -> Option<(c_int, jstring)> {
    if path.is_null() {
        return None;
    }
    // Most opens are of other files: look at the first chars only, copying nothing.
    const PROC: [u16; 6] = [
        b'/' as u16,
        b'p' as u16,
        b'r' as u16,
        b'o' as u16,
        b'c' as u16,
        b'/' as u16,
    ];
    let mut head = [0u16; 6];
    // SAFETY: JNI's GetStringLength and GetStringRegion on a live string, into a buffer of
    // the length asked for (which the length check keeps in range).
    let proc = unsafe {
        let functions = &**env;
        let len = (functions.GetStringLength?)(env, path);
        len >= 6 && {
            (functions.GetStringRegion?)(env, path, 0, 6, head.as_mut_ptr());
            head == PROC
        }
    };
    if !proc {
        return None;
    }
    // SAFETY: per the contract.
    let mut env = unsafe { JNIEnv::from_raw(env) }.ok()?;
    // SAFETY: as above; the reference is the caller's.
    let path = unsafe { jni::objects::JString::from_raw(path) };
    let bytes: String = env.get_string(&path).ok()?.into();
    let (fd, view) = view_of(bytes.as_bytes())?;
    match env.new_string(view) {
        Ok(s) => Some((fd, s.into_raw())),
        Err(_) => {
            // SAFETY: closing the view's descriptor, which nothing else holds.
            unsafe { libc::close(fd) };
            None
        }
    }
}

/// Closes a view's descriptor and drops its path string, once the JDK opened it.
///
/// # Safety
/// As [`java_view`]; `view` came from it.
unsafe fn done(env: *mut sys::JNIEnv, (fd, view): (c_int, jstring)) {
    // SAFETY: per the contract.
    unsafe {
        libc::close(fd);
        if let Ok(env) = JNIEnv::from_raw(env) {
            let _ = env.delete_local_ref(jni::objects::JObject::from_raw(view));
        }
    }
}

extern "system" fn stream_open(env: *mut sys::JNIEnv, this: jobject, path: jstring) {
    let Some(jdk) = JDK.get() else { return };
    // SAFETY: called by the VM with its arguments, forwarded as they are or with the view's
    // path in place of `path`.
    unsafe {
        match java_view(env, path) {
            Some(view) => {
                (jdk.stream)(env, this, view.1);
                done(env, view);
            }
            None => (jdk.stream)(env, this, path),
        }
    }
}

extern "system" fn random_open(env: *mut sys::JNIEnv, this: jobject, path: jstring, mode: jint) {
    let Some(jdk) = JDK.get() else { return };
    // `RandomAccessFile`'s read-only mode (`O_RDONLY` in the JDK's `java_io_RandomAccessFile.h`).
    const O_RDONLY: jint = 1;
    // SAFETY: as in `stream_open`.
    unsafe {
        match (mode == O_RDONLY).then(|| java_view(env, path)).flatten() {
            Some(view) => {
                (jdk.random)(env, this, view.1, mode);
                done(env, view);
            }
            None => (jdk.random)(env, this, path, mode),
        }
    }
}

extern "system" fn nio_open(
    env: *mut sys::JNIEnv,
    class: jobject,
    address: jlong,
    flags: jint,
    mode: jint,
) -> jint {
    let Some(jdk) = JDK.get() else { return -1 };
    let reads = flags & libc::O_ACCMODE == libc::O_RDONLY && address != 0;
    // SAFETY: the dispatcher passes a NUL-terminated path at `address`.
    let path = reads.then(|| unsafe { CStr::from_ptr(address as *const c_char) });
    let view = path
        .and_then(|p| view_of(p.to_bytes()))
        .and_then(|(fd, v)| Some((fd, CString::new(v).ok()?)));
    // SAFETY: as in `stream_open`, with the view's path in a C string that outlives the call.
    unsafe {
        match view {
            Some((fd, view)) => {
                let r = (jdk.nio)(env, class, view.as_ptr() as jlong, flags, mode);
                libc::close(fd);
                r
            }
            None => (jdk.nio)(env, class, address, flags, mode),
        }
    }
}

/// `setmntent(path, type)`: of the view, when this process is sandboxed (its mounts were
/// kept: unsandboxed, its paths are the host's, whose mounts the view leaves out) and `path`
/// (or, like `/etc/mtab`, the file it links to) is a file the view covers. glibc opens the
/// view's path itself (a descriptor of its own, which `endmntent` closes), so the view's
/// descriptor is closed once it has.
extern "system" fn setmntent_open(
    env: *mut sys::JNIEnv,
    class: jobject,
    path: jlong,
    kind: jlong,
) -> jlong {
    let Some(jdk) = JDK.get() else { return 0 };
    // SAFETY: the dispatcher passes a NUL-terminated path at `path`.
    let given = (path != 0 && crate::proc_view::mounts_kept())
        .then(|| unsafe { CStr::from_ptr(path as *const c_char) });
    let view = given
        .and_then(|p| {
            let p = p.to_bytes();
            view_of(p).or_else(|| {
                let real = std::fs::canonicalize(OsStr::from_bytes(p)).ok()?;
                view_of(real.as_os_str().as_bytes())
            })
        })
        .and_then(|(fd, v)| Some((fd, CString::new(v).ok()?)));
    // SAFETY: as in `stream_open`, with the view's path in a C string that outlives the call.
    unsafe {
        match view {
            Some((fd, view)) => {
                let r = (jdk.setmntent)(env, class, view.as_ptr() as jlong, kind);
                libc::close(fd);
                r
            }
            None => (jdk.setmntent)(env, class, path, kind),
        }
    }
}
