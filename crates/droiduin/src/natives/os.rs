//! `android.system.Os` natives: the system calls the JDK has no API for (the rest of `Os` is
//! Java over the JDK); and `ParcelFileDescriptor`'s descriptor numbers (the JDK's
//! `FileDescriptor.fd`). Today `socketpair(2)`, whose descriptors apps hand to their own native
//! code (Material Files wakes its file watcher's poll loop through one). Android's
//! `OsConstants` values are Linux's, so arguments pass through unchanged.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JValue},
    sys::jint,
};

/// Binds the natives of `android.system.Os` and `android.os.ParcelFileDescriptor`; nothing when
/// the class path has no framework (`droiduin exec` of plain classes).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let n = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    for (class, methods) in [
        (
            "android/system/Os",
            vec![n(
                "nSocketpair",
                "(IIILjava/io/FileDescriptor;Ljava/io/FileDescriptor;)I",
                socketpair as *mut c_void,
            )],
        ),
        (
            "android/os/ParcelFileDescriptor",
            vec![
                n("nFd", "(Ljava/io/FileDescriptor;)I", fd_of as *mut c_void),
                n(
                    "nSetFd",
                    "(Ljava/io/FileDescriptor;I)V",
                    set_fd as *mut c_void,
                ),
                n("nDup", "(I)I", dup as *mut c_void),
            ],
        ),
    ] {
        let class = match env.find_class(class) {
            Ok(class) => class,
            Err(jni::errors::Error::JavaException) => {
                env.exception_clear()?;
                continue;
            }
            Err(e) => return Err(e),
        };
        env.register_native_methods(class, &methods)?;
    }
    Ok(())
}

/// The JDK `FileDescriptor`'s number (its `fd` field); -1 for null.
extern "system" fn fd_of<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) -> jint {
    if fd.is_null() {
        return -1;
    }
    env.get_field(&fd, "fd", "I")
        .and_then(|v| v.i())
        .unwrap_or(-1)
}

/// Sets the JDK `FileDescriptor`'s number.
extern "system" fn set_fd<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, target: JObject<'l>, fd: jint) {
    // A null target leaves its NullPointerException pending.
    let _ = env.set_field(&target, "fd", "I", JValue::Int(fd));
}

/// dup(2): the copy, or minus errno.
extern "system" fn dup<'l>(_: JNIEnv<'l>, _: JClass<'l>, fd: jint) -> jint {
    // SAFETY: dup(2) on a number; an invalid one fails with EBADF.
    let copy = unsafe { libc::dup(fd) };
    if copy < 0 {
        -std::io::Error::last_os_error()
            .raw_os_error()
            .unwrap_or(libc::EIO)
    } else {
        copy
    }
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
