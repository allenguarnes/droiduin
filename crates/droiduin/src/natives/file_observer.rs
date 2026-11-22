//! `android.os.FileObserver` natives: one Linux inotify instance per process, read by the
//! framework's single watcher thread (`FileObserver$ObserverThread`).
//!
//! Android's event constants are inotify's `IN_*` bits, so masks and events pass through
//! unchanged (plus `IN_ISDIR`/`IN_IGNORED` on events, as on Android). Watches always add to
//! the inode's existing mask (`IN_MASK_ADD`) because observers of the same file share one
//! watch descriptor; the Java side filters events per observer. Spec: inotify(7).

use std::{ffi::c_void, mem::MaybeUninit, sync::OnceLock};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JObject, JString, JValue},
    sys::jint,
};
use rustix::{
    fd::OwnedFd,
    fs::inotify::{self, CreateFlags, WatchFlags},
    io::Errno,
};

const OBSERVER_THREAD: &str = "android/os/FileObserver$ObserverThread";

/// The process's inotify instance, created on first use (`None` if that failed).
static INOTIFY: OnceLock<Option<OwnedFd>> = OnceLock::new();

fn inotify() -> Option<&'static OwnedFd> {
    INOTIFY
        .get_or_init(|| inotify::init(CreateFlags::CLOEXEC).ok())
        .as_ref()
}

/// Binds the natives, if `android.os.FileObserver` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(OBSERVER_THREAD) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native(
                "nAddWatch",
                "(Ljava/lang/String;I)I",
                add_watch as *mut c_void,
            ),
            native("nRemoveWatch", "(I)V", remove_watch as *mut c_void),
            native("nObserve", "()V", observe as *mut c_void),
        ],
    )
}

/// Watches `path` for `mask` (added to the inode's current mask): the watch descriptor, or
/// -1 when the path can't be watched or inotify is unavailable.
extern "system" fn add_watch(mut env: JNIEnv, _: JObject, path: JString, mask: jint) -> jint {
    let Some(fd) = inotify() else { return -1 };
    let Ok(path) = env.get_string(&path) else {
        return -1;
    };
    let path: String = path.into();
    let flags = WatchFlags::from_bits_retain(mask as u32) | WatchFlags::MASK_ADD;
    inotify::add_watch(fd, path.as_str(), flags).unwrap_or(-1)
}

extern "system" fn remove_watch(_: JNIEnv, _: JObject, wd: jint) {
    if let Some(fd) = inotify() {
        // EINVAL: already gone (the file was deleted, so the kernel dropped the watch).
        let _ = inotify::remove_watch(fd, wd);
    }
}

/// The watcher thread's body: reads events forever and calls
/// `onEvent(int wd, int mask, String name)` on the thread object for each; `name` is null
/// for events on the watched path itself. Returns only if inotify fails.
extern "system" fn observe(mut env: JNIEnv, this: JObject) {
    let Some(fd) = inotify() else { return };
    // Room for many events; one is at most 16 bytes + NAME_MAX + 1.
    let mut buf = [MaybeUninit::<u8>::uninit(); 8192];
    let mut reader = inotify::Reader::new(fd, &mut buf);
    loop {
        let event = match reader.next() {
            Ok(event) => event,
            Err(Errno::INTR) => continue,
            Err(_) => return,
        };
        let (wd, mask) = (event.wd(), event.events().bits() as jint);
        let name = match event.file_name().map(|n| n.to_string_lossy()) {
            Some(n) if !n.is_empty() => match env.new_string(n) {
                Ok(s) => JObject::from(s),
                Err(_) => return,
            },
            _ => JObject::null(),
        };
        let called = env.call_method(
            &this,
            "onEvent",
            "(IILjava/lang/String;)V",
            &[JValue::Int(wd), JValue::Int(mask), JValue::Object(&name)],
        );
        if called.is_err() {
            // onEvent catches observers' exceptions itself; anything left is fatal for it.
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
        let _ = env.delete_local_ref(name);
    }
}
