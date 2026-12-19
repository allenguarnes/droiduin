//! `android.system.Os` natives: the system calls on descriptors, memory and the process, made
//! straight on libc as AOSP's libcore does (`libcore_io_Linux.cpp`): a failed call throws
//! `ErrnoException(function, errno)`, and calls interrupted by a signal (`EINTR`) are retried.
//! Path calls the JDK covers stay Java. Also `ParcelFileDescriptor`'s descriptor numbers (the
//! JDK's `FileDescriptor.fd`). Android's `OsConstants` values are Linux's, so arguments pass
//! through unchanged.

mod files;
mod process;

use std::ffi::{CString, c_void};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JString, JValue},
    sys::jint,
};

/// A native method of a class.
fn method(name: &str, sig: &str, fn_ptr: *mut c_void) -> NativeMethod {
    NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    }
}

/// Binds the natives of `android.system.Os` and `android.os.ParcelFileDescriptor`; nothing when
/// the class path has no framework (`droiduin exec` of plain classes).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let mut os = files::methods();
    os.extend(process::methods());
    os.push(method(
        "nSocketpair",
        "(IIILjava/io/FileDescriptor;Ljava/io/FileDescriptor;)V",
        socketpair as *mut c_void,
    ));
    os.push(method(
        "nGetsockoptInt",
        "(Ljava/io/FileDescriptor;II)I",
        getsockopt_int as *mut c_void,
    ));
    os.push(method(
        "nSetsockoptInt",
        "(Ljava/io/FileDescriptor;III)V",
        setsockopt_int as *mut c_void,
    ));
    for (class, methods) in [
        ("android/system/Os", os),
        (
            "android/os/ParcelFileDescriptor",
            vec![
                method("nFd", "(Ljava/io/FileDescriptor;)I", fd_of as *mut c_void),
                method(
                    "nSetFd",
                    "(Ljava/io/FileDescriptor;I)V",
                    set_fd as *mut c_void,
                ),
                method(
                    "nRelease",
                    "(Ljava/io/FileDescriptor;)I",
                    release_fd as *mut c_void,
                ),
                method(
                    "nCloseUnreachable",
                    "(Ljava/io/FileDescriptor;)V",
                    close_unreachable as *mut c_void,
                ),
                method("nDup", "(I)I", dup as *mut c_void),
                method(
                    "nSocketFd",
                    "(Ljava/lang/Object;)Ljava/io/FileDescriptor;",
                    socket_fd as *mut c_void,
                ),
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

/// The calling thread's errno.
pub(super) fn errno() -> i32 {
    std::io::Error::last_os_error()
        .raw_os_error()
        .unwrap_or(libc::EIO)
}

/// Runs a system call until it isn't interrupted by a signal (bionic's `TEMP_FAILURE_RETRY`).
pub(super) fn retry<T: Copy + PartialEq + From<i8>>(mut call: impl FnMut() -> T) -> T {
    loop {
        let rc = call();
        if rc != T::from(-1) || errno() != libc::EINTR {
            return rc;
        }
    }
}

/// Throws `ErrnoException(function, errno)`, unless an exception is already pending.
fn throw_errno(env: &mut JNIEnv, function: &str, errno: i32) {
    if env.exception_check().unwrap_or(true) {
        return;
    }
    let Ok(name) = env.new_string(function) else {
        return;
    };
    if let Ok(e) = env.new_object(
        "android/system/ErrnoException",
        "(Ljava/lang/String;I)V",
        &[JValue::Object(&name), JValue::Int(errno)],
    ) {
        let _ = env.throw(jni::objects::JThrowable::from(e));
    }
}

/// `rc`, or `None` with `ErrnoException(function, errno)` thrown when it is -1.
fn check<T: Copy + PartialEq + From<i8>>(env: &mut JNIEnv, function: &str, rc: T) -> Option<T> {
    if rc == T::from(-1) {
        throw_errno(env, function, errno());
        None
    } else {
        Some(rc)
    }
}

/// The number of a JDK `FileDescriptor` (its `fd` field); -1 for null or a closed one, which
/// system calls reject with `EBADF` as on Android.
pub(crate) fn fd_num(env: &mut JNIEnv, fd: &JObject) -> i32 {
    if fd.is_null() {
        return -1;
    }
    env.get_field(fd, "fd", "I")
        .and_then(|v| v.i())
        .unwrap_or(-1)
}

/// A new JDK `FileDescriptor` holding `fd`; null with an exception pending if that fails.
pub(super) fn new_fd<'l>(env: &mut JNIEnv<'l>, fd: i32) -> JObject<'l> {
    let Ok(obj) = env.new_object("java/io/FileDescriptor", "()V", &[]) else {
        return JObject::null();
    };
    if env.set_field(&obj, "fd", "I", JValue::Int(fd)).is_err() {
        return JObject::null();
    }
    obj
}

/// A Java string as a C string: `None` with `NullPointerException` thrown for null, or with
/// `ErrnoException(EINVAL)` for one holding NUL.
fn c_string(env: &mut JNIEnv, function: &str, s: &JString) -> Option<CString> {
    if s.is_null() {
        let _ = env.throw_new("java/lang/NullPointerException", function);
        return None;
    }
    let s: String = env.get_string(s).ok()?.into();
    match CString::new(s) {
        Ok(s) => Some(s),
        Err(_) => {
            throw_errno(env, function, libc::EINVAL);
            None
        }
    }
}

/// The JDK `FileDescriptor`'s number (its `fd` field); -1 for null.
extern "system" fn fd_of<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) -> jint {
    fd_num(&mut env, &fd)
}

/// Sets the JDK `FileDescriptor`'s number.
extern "system" fn set_fd<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, target: JObject<'l>, fd: jint) {
    // A null target leaves its NullPointerException pending.
    let _ = env.set_field(&target, "fd", "I", JValue::Int(fd));
}

/// The JDK `FileDescriptor`'s number, which it gives up. Its own `set(-1)` (package-private,
/// which JNI may call) also drops the cleaner a file the JDK opened carries: that one holds the
/// number itself and would close it once the `FileDescriptor` is unreachable.
extern "system" fn release_fd<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, target: JObject<'l>) -> jint {
    let fd = fd_num(&mut env, &target);
    // A failure leaves its exception pending.
    let _ = env.call_method(&target, "set", "(I)V", &[JValue::Int(-1)]);
    fd
}

/// Registers the JDK's cleaner for `fd` (package-private `FileCleanable.register`): it closes
/// the number once the `FileDescriptor` is unreachable, unless that was closed or released.
extern "system" fn close_unreachable<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) {
    // A failure leaves its exception pending.
    let _ = env.call_static_method(
        "java/io/FileCleanable",
        "register",
        "(Ljava/io/FileDescriptor;)V",
        &[JValue::Object(&fd)],
    );
}

/// The `FileDescriptor` inside a JDK `Socket` or `DatagramSocket`, or null when it has none
/// (not created yet, or a JDK whose fields differ). JNI reads the private fields Java's
/// module checks hide: `Socket.impl` (a `SocksSocketImpl` wrapping the `NioSocketImpl` in its
/// `delegate`) or `DatagramSocket.delegate` (`DatagramSocketAdaptor`) and its `dc` channel,
/// then their `fd`.
extern "system" fn socket_fd<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    socket: JObject<'l>,
) -> jni::sys::jobject {
    let mut obj = socket;
    for (name, sig) in [
        ("impl", "Ljava/net/SocketImpl;"),
        ("delegate", "Ljava/net/SocketImpl;"),
        ("delegate", "Ljava/net/DatagramSocket;"),
        ("dc", "Lsun/nio/ch/DatagramChannelImpl;"),
    ] {
        match env.get_field(&obj, name, sig).and_then(|v| v.l()) {
            Ok(inner) if !inner.is_null() => obj = inner,
            Ok(_) => {}
            Err(_) => {
                let _ = env.exception_clear();
            }
        }
    }
    match env
        .get_field(&obj, "fd", "Ljava/io/FileDescriptor;")
        .and_then(|v| v.l())
    {
        Ok(fd) => fd.into_raw(),
        Err(_) => {
            let _ = env.exception_clear();
            std::ptr::null_mut()
        }
    }
}

/// dup(2): the copy, or minus errno.
extern "system" fn dup<'l>(_: JNIEnv<'l>, _: JClass<'l>, fd: jint) -> jint {
    // SAFETY: dup(2) on a number; an invalid one fails with EBADF.
    let copy = unsafe { libc::dup(fd) };
    if copy < 0 { -errno() } else { copy }
}

/// Sets a connected pair of descriptors into `fd0` and `fd1`, closing both when either can't
/// be set (a null `FileDescriptor`: its `NullPointerException` stays pending).
fn set_pair(env: &mut JNIEnv, pair: [i32; 2], fd0: &JObject, fd1: &JObject) {
    let set = |env: &mut JNIEnv, obj: &JObject, fd: jint| {
        env.set_field(obj, "fd", "I", JValue::Int(fd)).is_ok()
    };
    if set(env, fd0, pair[0]) && set(env, fd1, pair[1]) {
        return;
    }
    for fd in pair {
        // SAFETY: both descriptors were just created by the caller and are owned by nothing else.
        unsafe { libc::close(fd) };
    }
}

/// `Os.nSocketpair(domain, type, protocol, fd0, fd1)`: the two connected sockets set into `fd0`
/// and `fd1`.
extern "system" fn socketpair<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    domain: jint,
    ty: jint,
    protocol: jint,
    fd0: JObject<'l>,
    fd1: JObject<'l>,
) {
    let mut sv = [-1; 2];
    // SAFETY: `sv` is the two-int array socketpair(2) fills.
    let rc = unsafe { libc::socketpair(domain, ty, protocol, sv.as_mut_ptr()) };
    if check(&mut env, "socketpair", rc).is_some() {
        set_pair(&mut env, sv, &fd0, &fd1);
    }
}

/// `Os.nGetsockoptInt(fd, level, option)`: getsockopt(2) of an int option.
extern "system" fn getsockopt_int<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    level: jint,
    option: jint,
) -> jint {
    let fd = fd_num(&mut env, &fd);
    let mut value: libc::c_int = 0;
    let mut len = size_of::<libc::c_int>() as libc::socklen_t;
    // SAFETY: getsockopt(2) into an int of the given size; a bad descriptor fails with EBADF.
    let rc = unsafe { libc::getsockopt(fd, level, option, (&raw mut value).cast(), &mut len) };
    check(&mut env, "getsockopt", rc).map_or(0, |_| value)
}

/// `Os.nSetsockoptInt(fd, level, option, value)`: setsockopt(2) of an int option.
extern "system" fn setsockopt_int<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    level: jint,
    option: jint,
    value: jint,
) {
    let fd = fd_num(&mut env, &fd);
    let len = size_of::<libc::c_int>() as libc::socklen_t;
    // SAFETY: setsockopt(2) from an int of the given size; a bad descriptor fails with EBADF.
    let rc = unsafe { libc::setsockopt(fd, level, option, (&raw const value).cast(), len) };
    check(&mut env, "setsockopt", rc);
}
