//! `android.system.Os` natives: the system calls the JDK has no API for (the rest of `Os` is
//! Java over the JDK). Today `socketpair(2)`, whose descriptors apps hand to their own native
//! code (Material Files wakes its file watcher's poll loop through one). Android's
//! `OsConstants` values are Linux's, so arguments pass through unchanged.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JValue},
    sys::jint,
};

/// Binds the natives of `android.system.Os`; nothing when the class path has no framework
/// (`droiduin exec` of plain classes).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("android/system/Os") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[NativeMethod {
            name: "nSocketpair".into(),
            sig: "(IIILjava/io/FileDescriptor;Ljava/io/FileDescriptor;)I".into(),
            fn_ptr: socketpair as *mut c_void,
        }],
    )
}

/// `Os.nSocketpair(domain, type, protocol, fd0, fd1)`: 0 with the two connected sockets set
/// into `fd0` and `fd1` (the JDK's `FileDescriptor.fd`), else the errno.
extern "system" fn socketpair<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    domain: jint,
    ty: jint,
    protocol: jint,
    fd0: JObject<'l>,
    fd1: JObject<'l>,
) -> jint {
    let mut sv = [-1; 2];
    // SAFETY: `sv` is the two-int array socketpair(2) fills.
    if unsafe { libc::socketpair(domain, ty, protocol, sv.as_mut_ptr()) } != 0 {
        return std::io::Error::last_os_error()
            .raw_os_error()
            .unwrap_or(libc::EIO);
    }
    let set = |env: &mut JNIEnv, obj: &JObject, fd: jint| {
        env.set_field(obj, "fd", "I", JValue::Int(fd)).is_ok()
    };
    if set(&mut env, &fd0, sv[0]) && set(&mut env, &fd1, sv[1]) {
        return 0;
    }
    // A null FileDescriptor (the NullPointerException is pending): don't leak the pair.
    for fd in sv {
        // SAFETY: both descriptors were just created here and are owned by nothing else.
        unsafe { libc::close(fd) };
    }
    libc::EBADF
}
