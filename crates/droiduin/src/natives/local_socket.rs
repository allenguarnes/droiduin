//! `android.net.LocalSocketImpl` natives: Unix domain sockets named in the abstract
//! namespace, Android's reserved `/dev/socket` or the file system, with descriptors passed as
//! `SCM_RIGHTS`. A failed call throws `IOException` with the error's text, as AOSP's
//! `android_net_LocalSocketImpl.cpp` does; `EINTR` is retried. Also the calls AOSP makes
//! through `Os` methods our `Os` lacks (hidden ones, and `socket`, `listen`, `accept`,
//! `shutdown`): the socket, options, `FIONREAD` and the connection check.
//!
//! Spec: unix(7), socket(7); AOSP frameworks/base/core/jni/android_net_LocalSocketImpl.cpp,
//! system/core/libcutils/socket_local_{client,server}_unix.cpp and
//! system/libbase/include/android-base/cmsg.h @ android-15.0.0_r36.

use std::{ffi::c_void, mem, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JClass, JObject, JObjectArray, JString, JValue},
    sys::{jboolean, jint, jobject},
};

use super::os::{errno, fd_num, new_fd, retry};

/// `LocalSocketAddress.Namespace` ids (cutils' `ANDROID_SOCKET_NAMESPACE_*`).
const RESERVED: jint = 1;
const FILESYSTEM: jint = 2;
/// Where reserved names live (cutils' `ANDROID_RESERVED_SOCKET_PREFIX`).
const RESERVED_PREFIX: &[u8] = b"/dev/socket/";
/// The most descriptors one read takes (AOSP's `ReceiveFileDescriptorVector(..., 64, ...)`).
const MAX_FDS: usize = 64;

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("android/net/LocalSocketImpl") {
        Ok(class) => class,
        // No framework on the class path (`droiduin exec` of plain classes).
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let m = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    const FD: &str = "Ljava/io/FileDescriptor;";
    let methods = [
        m(
            "connectLocal",
            "(Ljava/io/FileDescriptor;Ljava/lang/String;I)V",
            connect_local as *mut c_void,
        ),
        m(
            "bindLocal",
            "(Ljava/io/FileDescriptor;Ljava/lang/String;I)V",
            bind_local as *mut c_void,
        ),
        m("read_native", &format!("({FD})I"), read as *mut c_void),
        m(
            "readba_native",
            &format!("([BII{FD})I"),
            read_bytes as *mut c_void,
        ),
        m("write_native", &format!("(I{FD})V"), write as *mut c_void),
        m(
            "writeba_native",
            &format!("([BII{FD})V"),
            write_bytes as *mut c_void,
        ),
        m(
            "getPeerCredentials_native",
            &format!("({FD})Landroid/net/Credentials;"),
            peer_credentials as *mut c_void,
        ),
        m("socket_native", &format!("(I){FD}"), socket as *mut c_void),
        m("listen_native", &format!("({FD}I)V"), listen as *mut c_void),
        m(
            "accept_native",
            &format!("({FD}){FD}"),
            accept as *mut c_void,
        ),
        m(
            "shutdown_native",
            &format!("({FD}I)V"),
            shutdown as *mut c_void,
        ),
        m(
            "available_native",
            &format!("({FD})I"),
            available as *mut c_void,
        ),
        m(
            "getsockopt_native",
            &format!("({FD}II)I"),
            get_option as *mut c_void,
        ),
        m(
            "setsockopt_native",
            &format!("({FD}IIII)V"),
            set_option as *mut c_void,
        ),
        m(
            "connected_native",
            &format!("({FD})Z"),
            connected as *mut c_void,
        ),
    ];
    env.register_native_methods(class, &methods)
}

/// Throws `IOException` with `errno`'s text (JNIHelp's `jniThrowIOException`), unless an
/// exception is already pending.
fn throw_io(env: &mut JNIEnv, errno: i32) {
    if env.exception_check().unwrap_or(true) {
        return;
    }
    let text = std::io::Error::from_raw_os_error(errno).to_string();
    // "<strerror> (os error N)": strerror's part.
    let text = text.rsplit_once(" (os error").map_or(&*text, |(t, _)| t);
    let _ = env.throw_new("java/io/IOException", text);
}

/// `rc`, or `None` with `IOException` thrown when it is -1.
fn check<T: Copy + PartialEq + From<i8>>(env: &mut JNIEnv, rc: T) -> Option<T> {
    if rc == T::from(-1) {
        throw_io(env, errno());
        None
    } else {
        Some(rc)
    }
}

/// The descriptor's number, or `None` with `NullPointerException` thrown for null.
fn fd_or_throw(env: &mut JNIEnv, fd: &JObject) -> Option<i32> {
    if fd.is_null() {
        let _ = env.throw_new("java/lang/NullPointerException", "fd");
        return None;
    }
    Some(fd_num(env, fd))
}

/// The address of `name` in `namespace` (cutils' `socket_make_sockaddr_un`): `None` with
/// `ENAMETOOLONG` when it doesn't fit.
fn address(name: &[u8], namespace: jint) -> Option<(libc::sockaddr_un, libc::socklen_t)> {
    // SAFETY: sockaddr_un is plain data; all zeros is a valid value.
    let mut addr: libc::sockaddr_un = unsafe { mem::zeroed() };
    addr.sun_family = libc::AF_UNIX as libc::sa_family_t;
    let path: Vec<u8> = match namespace {
        RESERVED => [RESERVED_PREFIX, name].concat(),
        FILESYSTEM => name.to_vec(),
        // Abstract: a NUL, then the name.
        _ => [&[0][..], name].concat(),
    };
    // cutils keeps one byte spare in every namespace (a path's NUL).
    if path.len() >= addr.sun_path.len() {
        return None;
    }
    for (d, &s) in addr.sun_path.iter_mut().zip(&path) {
        *d = s as libc::c_char;
    }
    let base = mem::offset_of!(libc::sockaddr_un, sun_path);
    let len = base + path.len() + usize::from(path.first() != Some(&0));
    Some((addr, len as libc::socklen_t))
}

/// The fd and the address of a `connectLocal`/`bindLocal` call, or `None` with an exception
/// thrown.
fn local_args(
    env: &mut JNIEnv,
    fd: &JObject,
    name: &JString,
    namespace: jint,
) -> Option<(i32, libc::sockaddr_un, libc::socklen_t)> {
    if name.is_null() {
        let _ = env.throw_new("java/lang/NullPointerException", "name");
        return None;
    }
    let fd = fd_or_throw(env, fd)?;
    let name: String = env.get_string(name).ok()?.into();
    match address(name.as_bytes(), namespace) {
        Some((addr, len)) => Some((fd, addr, len)),
        None => {
            throw_io(env, libc::ENAMETOOLONG);
            None
        }
    }
}

/// `connectLocal(fd, name, namespace)` (cutils' `socket_local_client_connect`).
extern "system" fn connect_local<'l>(
    mut env: JNIEnv<'l>,
    _: JObject<'l>,
    fd: JObject<'l>,
    name: JString<'l>,
    namespace: jint,
) {
    let Some((fd, addr, len)) = local_args(&mut env, &fd, &name, namespace) else {
        return;
    };
    // SAFETY: `addr` is a sockaddr_un of `len` meaningful bytes.
    let rc = retry(|| unsafe { libc::connect(fd, ptr::from_ref(&addr).cast(), len) });
    check(&mut env, rc);
}

/// `bindLocal(fd, name, namespace)` (cutils' `socket_local_server_bind`): a path in the file
/// system or under `/dev/socket` is unlinked first; the address may be reused.
extern "system" fn bind_local<'l>(
    mut env: JNIEnv<'l>,
    _: JObject<'l>,
    fd: JObject<'l>,
    name: JString<'l>,
    namespace: jint,
) {
    let Some((fd, addr, len)) = local_args(&mut env, &fd, &name, namespace) else {
        return;
    };
    if addr.sun_path[0] != 0 {
        // SAFETY: a path within `sun_path`, NUL-terminated (`address` keeps room).
        unsafe { libc::unlink(addr.sun_path.as_ptr()) };
    }
    let one: libc::c_int = 1;
    // SAFETY: an int option of the right size.
    unsafe {
        libc::setsockopt(
            fd,
            libc::SOL_SOCKET,
            libc::SO_REUSEADDR,
            ptr::from_ref(&one).cast(),
            mem::size_of_val(&one) as libc::socklen_t,
        )
    };
    // SAFETY: `addr` is a sockaddr_un of `len` meaningful bytes.
    let rc = unsafe { libc::bind(fd, ptr::from_ref(&addr).cast(), len) };
    check(&mut env, rc);
}

/// Reads into `buf`, storing the descriptors the peer sent with it in `this`'s
/// `inboundFileDescriptors` (`socket_read_all`). The count read (0 at the end of the stream,
/// which `EPIPE` also is), or `None` with an exception thrown.
fn read_all(env: &mut JNIEnv, this: &JObject, fd: i32, buf: &mut [u8]) -> Option<usize> {
    // SAFETY: CMSG_SPACE only computes a size.
    let space = unsafe { libc::CMSG_SPACE((MAX_FDS * mem::size_of::<i32>()) as u32) } as usize;
    let mut control = vec![0u64; space.div_ceil(8)];
    let mut iov = libc::iovec {
        iov_base: buf.as_mut_ptr().cast(),
        iov_len: buf.len(),
    };
    // SAFETY: msghdr is plain data; all zeros is a valid value.
    let mut msg: libc::msghdr = unsafe { mem::zeroed() };
    msg.msg_iov = &mut iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control.as_mut_ptr().cast();
    msg.msg_controllen = space;
    // SAFETY: `msg` points at `buf` and `control`, both alive and of the sizes given.
    let n = retry(|| unsafe { libc::recvmsg(fd, &mut msg, libc::MSG_CMSG_CLOEXEC) });
    if n < 0 {
        return match errno() {
            libc::EPIPE => Some(0),
            e => {
                throw_io(env, e);
                None
            }
        };
    }
    let mut fds = Vec::new();
    // SAFETY: walks the control messages recvmsg wrote into `control`, as CMSG_* define.
    unsafe {
        let mut c = libc::CMSG_FIRSTHDR(&msg);
        while !c.is_null() {
            if (*c).cmsg_level == libc::SOL_SOCKET && (*c).cmsg_type == libc::SCM_RIGHTS {
                let data = libc::CMSG_DATA(c).cast::<i32>();
                let count = ((*c).cmsg_len as usize - libc::CMSG_LEN(0) as usize) / 4;
                fds.extend((0..count).map(|i| data.add(i).read_unaligned()));
            }
            c = libc::CMSG_NXTHDR(&msg, c);
        }
    }
    let close_all = |fds: &[i32]| {
        for &fd in fds {
            // SAFETY: descriptors this call received and nothing else owns.
            unsafe { libc::close(fd) };
        }
    };
    if msg.msg_flags & libc::MSG_CTRUNC != 0 {
        close_all(&fds);
        throw_io(env, libc::EPROTO);
        return None;
    }
    if !fds.is_empty() {
        let stored = (|| {
            let array =
                env.new_object_array(fds.len() as jint, "java/io/FileDescriptor", JObject::null())?;
            for (i, &fd) in fds.iter().enumerate() {
                let obj = new_fd(env, fd);
                if obj.is_null() {
                    return Err(jni::errors::Error::JavaException);
                }
                env.set_object_array_element(&array, i as jint, obj)?;
            }
            env.set_field(
                this,
                "inboundFileDescriptors",
                "[Ljava/io/FileDescriptor;",
                JValue::Object(&array),
            )
        })();
        if stored.is_err() {
            close_all(&fds);
            return None;
        }
    }
    Some(n as usize)
}

/// Writes all of `buf`, the descriptors in `this`'s `outboundFileDescriptors` with its first
/// part (`socket_write_all`); `None` with an exception thrown.
fn write_all(env: &mut JNIEnv, this: &JObject, fd: i32, mut buf: &[u8]) -> Option<()> {
    let outbound = env
        .get_field(this, "outboundFileDescriptors", "[Ljava/io/FileDescriptor;")
        .and_then(|v| v.l())
        .ok()?;
    let mut fds = Vec::new();
    if !outbound.is_null() {
        let outbound = JObjectArray::from(outbound);
        for i in 0..env.get_array_length(&outbound).ok()? {
            let obj = env.get_object_array_element(&outbound, i).ok()?;
            fds.push(fd_num(env, &obj));
        }
    }
    let mut iov = libc::iovec {
        iov_base: buf.as_ptr().cast_mut().cast(),
        iov_len: buf.len(),
    };
    // SAFETY: msghdr is plain data; all zeros is a valid value.
    let mut msg: libc::msghdr = unsafe { mem::zeroed() };
    msg.msg_iov = &mut iov;
    msg.msg_iovlen = 1;
    let mut control = Vec::new();
    if !fds.is_empty() {
        let bytes = (fds.len() * mem::size_of::<i32>()) as u32;
        // SAFETY: CMSG_SPACE only computes a size.
        let space = unsafe { libc::CMSG_SPACE(bytes) } as usize;
        control = vec![0u64; space.div_ceil(8)];
        msg.msg_control = control.as_mut_ptr().cast();
        msg.msg_controllen = space;
        // SAFETY: one control message of `bytes` descriptors, in `control`'s `space` bytes.
        unsafe {
            let c = libc::CMSG_FIRSTHDR(&msg);
            (*c).cmsg_level = libc::SOL_SOCKET;
            (*c).cmsg_type = libc::SCM_RIGHTS;
            (*c).cmsg_len = libc::CMSG_LEN(bytes) as _;
            ptr::copy_nonoverlapping(fds.as_ptr(), libc::CMSG_DATA(c).cast(), fds.len());
        }
    }
    // SAFETY: `msg` points at `buf` and `control`, both alive and of the sizes given.
    let mut sent = retry(|| unsafe { libc::sendmsg(fd, &msg, libc::MSG_NOSIGNAL) });
    drop(control);
    loop {
        if sent < 0 {
            throw_io(env, errno());
            return None;
        }
        buf = &buf[sent as usize..];
        if buf.is_empty() {
            return Some(());
        }
        // SAFETY: the rest of `buf`.
        sent =
            retry(|| unsafe { libc::send(fd, buf.as_ptr().cast(), buf.len(), libc::MSG_NOSIGNAL) });
    }
}

/// `read_native(fd)`: one byte, or -1 at the end of the stream.
extern "system" fn read<'l>(mut env: JNIEnv<'l>, this: JObject<'l>, fd: JObject<'l>) -> jint {
    let Some(fd) = fd_or_throw(&mut env, &fd) else {
        return -1;
    };
    let mut b = [0u8];
    match read_all(&mut env, &this, fd, &mut b) {
        Some(0) => -1,
        Some(_) => jint::from(b[0]),
        None => 0,
    }
}

/// Whether `off` and `len` lie in `array`; `ArrayIndexOutOfBoundsException` thrown if not.
fn in_bounds(env: &mut JNIEnv, array: &JByteArray, off: jint, len: jint) -> bool {
    let size = env.get_array_length(array).unwrap_or(0);
    let ok = off >= 0 && len >= 0 && off.checked_add(len).is_some_and(|end| end <= size);
    if !ok {
        let _ = env.throw_new("java/lang/ArrayIndexOutOfBoundsException", "");
    }
    ok
}

/// `readba_native(b, off, len, fd)`: the count read, or -1 at the end of the stream.
extern "system" fn read_bytes<'l>(
    mut env: JNIEnv<'l>,
    this: JObject<'l>,
    array: JByteArray<'l>,
    off: jint,
    len: jint,
    fd: JObject<'l>,
) -> jint {
    if array.is_null() {
        let _ = env.throw_new("java/lang/NullPointerException", "buffer");
        return -1;
    }
    let Some(fd) = fd_or_throw(&mut env, &fd) else {
        return -1;
    };
    if !in_bounds(&mut env, &array, off, len) {
        return -1;
    }
    if len == 0 {
        return 0;
    }
    let mut buf = vec![0u8; len as usize];
    match read_all(&mut env, &this, fd, &mut buf) {
        Some(0) => -1,
        Some(n) => {
            // SAFETY: i8 and u8 have the same layout.
            let bytes = unsafe { &*(ptr::from_ref(&buf[..n]) as *const [i8]) };
            let _ = env.set_byte_array_region(&array, off, bytes);
            n as jint
        }
        None => -1,
    }
}

/// `write_native(b, fd)`: one byte (the int's lowest).
extern "system" fn write<'l>(mut env: JNIEnv<'l>, this: JObject<'l>, b: jint, fd: JObject<'l>) {
    if let Some(fd) = fd_or_throw(&mut env, &fd) {
        write_all(&mut env, &this, fd, &[b as u8]);
    }
}

/// `writeba_native(b, off, len, fd)`.
extern "system" fn write_bytes<'l>(
    mut env: JNIEnv<'l>,
    this: JObject<'l>,
    array: JByteArray<'l>,
    off: jint,
    len: jint,
    fd: JObject<'l>,
) {
    if array.is_null() {
        let _ = env.throw_new("java/lang/NullPointerException", "buffer");
        return;
    }
    let Some(fd) = fd_or_throw(&mut env, &fd) else {
        return;
    };
    if !in_bounds(&mut env, &array, off, len) {
        return;
    }
    let mut buf = vec![0i8; len as usize];
    if env.get_byte_array_region(&array, off, &mut buf).is_err() {
        return;
    }
    // SAFETY: i8 and u8 have the same layout.
    let bytes = unsafe { &*(ptr::from_ref(&buf[..]) as *const [u8]) };
    write_all(&mut env, &this, fd, bytes);
}

/// `getPeerCredentials_native(fd)`: the peer's `SO_PEERCRED`, the user's ids as the app's uid.
extern "system" fn peer_credentials<'l>(
    mut env: JNIEnv<'l>,
    _: JObject<'l>,
    fd: JObject<'l>,
) -> jobject {
    let Some(fd) = fd_or_throw(&mut env, &fd) else {
        return ptr::null_mut();
    };
    // SAFETY: ucred is plain data; all zeros is a valid value.
    let mut cred: libc::ucred = unsafe { mem::zeroed() };
    let mut len = mem::size_of_val(&cred) as libc::socklen_t;
    // SAFETY: `cred` has `len` bytes.
    let rc = unsafe {
        libc::getsockopt(
            fd,
            libc::SOL_SOCKET,
            libc::SO_PEERCRED,
            ptr::from_mut(&mut cred).cast(),
            &mut len,
        )
    };
    if check(&mut env, rc).is_none() || len == 0 {
        return ptr::null_mut();
    }
    // The app's processes run as the user, whose ids `Os.getuid()` and `getgid()` report as
    // the app's uid: a peer that is the user is the app.
    let Ok(app) = env
        .call_static_method("android/os/Process", "myUid", "()I", &[])
        .and_then(|v| v.i())
    else {
        return ptr::null_mut();
    };
    // SAFETY: getuid/getgid cannot fail.
    let (uid, gid) = unsafe { (libc::getuid(), libc::getgid()) };
    let ids = |id: u32, own: u32| if id == own { app } else { id as jint };
    let (uid, gid) = (ids(cred.uid, uid), ids(cred.gid, gid));
    env.new_object(
        "android/net/Credentials",
        "(III)V",
        &[JValue::Int(cred.pid), JValue::Int(uid), JValue::Int(gid)],
    )
    .map_or(ptr::null_mut(), JObject::into_raw)
}

/// `socket_native(type)`: a new `AF_UNIX` socket of `type`.
extern "system" fn socket<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, ty: jint) -> jobject {
    // SAFETY: socket(2) with plain arguments.
    let fd = unsafe { libc::socket(libc::AF_UNIX, ty | libc::SOCK_CLOEXEC, 0) };
    match check(&mut env, fd) {
        Some(fd) => new_fd(&mut env, fd).into_raw(),
        None => ptr::null_mut(),
    }
}

/// `listen_native(fd, backlog)`.
extern "system" fn listen<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>, backlog: jint) {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: listen(2) on a number; an invalid one fails with EBADF.
    let rc = unsafe { libc::listen(fd, backlog) };
    check(&mut env, rc);
}

/// `accept_native(fd)`: the next connection; blocks until one arrives.
extern "system" fn accept<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) -> jobject {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: accept4(2) without the peer's address.
    let conn = retry(|| unsafe {
        libc::accept4(fd, ptr::null_mut(), ptr::null_mut(), libc::SOCK_CLOEXEC)
    });
    match check(&mut env, conn) {
        Some(conn) => new_fd(&mut env, conn).into_raw(),
        None => ptr::null_mut(),
    }
}

/// `shutdown_native(fd, how)`.
extern "system" fn shutdown<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>, how: jint) {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: shutdown(2) on a number; an invalid one fails with EBADF.
    let rc = unsafe { libc::shutdown(fd, how) };
    check(&mut env, rc);
}

/// `available_native(fd)`: the bytes readable without blocking (`FIONREAD`).
extern "system" fn available<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) -> jint {
    let fd = fd_num(&mut env, &fd);
    let mut n: libc::c_int = 0;
    // SAFETY: FIONREAD writes one int.
    let rc = unsafe { libc::ioctl(fd, libc::FIONREAD, &mut n) };
    check(&mut env, rc).map_or(0, |_| n)
}

/// The `T` value of an option, or `None` with an exception thrown.
fn getsockopt<T>(env: &mut JNIEnv, fd: i32, level: jint, option: jint) -> Option<T> {
    // SAFETY: the option types read here (int, timeval, linger) are plain data.
    let mut value: T = unsafe { mem::zeroed() };
    let mut len = mem::size_of::<T>() as libc::socklen_t;
    // SAFETY: `value` has `len` bytes.
    let rc = unsafe {
        libc::getsockopt(
            fd,
            level,
            option,
            ptr::from_mut(&mut value).cast(),
            &mut len,
        )
    };
    check(env, rc).map(|_| value)
}

/// Sets an option to `value`; an exception thrown on failure.
fn setsockopt<T>(env: &mut JNIEnv, fd: i32, level: jint, option: jint, value: &T) {
    // SAFETY: `value` has size_of::<T>() bytes.
    let rc = unsafe {
        libc::setsockopt(
            fd,
            level,
            option,
            ptr::from_ref(value).cast(),
            mem::size_of::<T>() as libc::socklen_t,
        )
    };
    check(env, rc);
}

fn is_timeout(level: jint, option: jint) -> bool {
    level == libc::SOL_SOCKET && (option == libc::SO_RCVTIMEO || option == libc::SO_SNDTIMEO)
}

/// `getsockopt_native(fd, level, option)`: an int option; a timeout in milliseconds
/// (`StructTimeval.toMillis`), `SO_LINGER`'s seconds or -1 when it is off.
extern "system" fn get_option<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    level: jint,
    option: jint,
) -> jint {
    let fd = fd_num(&mut env, &fd);
    if is_timeout(level, option) {
        return getsockopt::<libc::timeval>(&mut env, fd, level, option)
            .map_or(0, |t| (t.tv_sec * 1000 + t.tv_usec / 1000) as jint);
    }
    if level == libc::SOL_SOCKET && option == libc::SO_LINGER {
        return getsockopt::<libc::linger>(&mut env, fd, level, option)
            .map_or(0, |l| if l.l_onoff == 0 { -1 } else { l.l_linger });
    }
    getsockopt::<libc::c_int>(&mut env, fd, level, option).unwrap_or(0)
}

/// `setsockopt_native(fd, level, option, value, linger)`: an int option; a timeout in
/// milliseconds (`StructTimeval.fromMillis`); `SO_LINGER` as `(l_onoff, l_linger)`.
extern "system" fn set_option<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    level: jint,
    option: jint,
    value: jint,
    linger: jint,
) {
    let fd = fd_num(&mut env, &fd);
    if is_timeout(level, option) {
        let t = libc::timeval {
            tv_sec: (value / 1000).into(),
            tv_usec: ((value % 1000) * 1000).into(),
        };
        setsockopt(&mut env, fd, level, option, &t);
    } else if level == libc::SOL_SOCKET && option == libc::SO_LINGER {
        let l = libc::linger {
            l_onoff: value,
            l_linger: linger,
        };
        setsockopt(&mut env, fd, level, option, &l);
    } else {
        setsockopt(&mut env, fd, level, option, &value);
    }
}

/// `connected_native(fd)`: whether getpeername(2) succeeds.
extern "system" fn connected<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) -> jboolean {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: sockaddr_storage is plain data; all zeros is a valid value.
    let mut addr: libc::sockaddr_storage = unsafe { mem::zeroed() };
    let mut len = mem::size_of_val(&addr) as libc::socklen_t;
    // SAFETY: `addr` has `len` bytes.
    let rc = unsafe { libc::getpeername(fd, ptr::from_mut(&mut addr).cast(), &mut len) };
    jboolean::from(rc == 0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn addresses() {
        let base = mem::offset_of!(libc::sockaddr_un, sun_path);
        let (a, len) = address(b"x", 0).unwrap();
        assert_eq!(
            (a.sun_path[0], a.sun_path[1], len as usize),
            (0, b'x' as _, base + 2)
        );
        let (a, len) = address(b"adbd", RESERVED).unwrap();
        assert_eq!(len as usize, base + b"/dev/socket/adbd".len() + 1);
        assert_eq!(a.sun_path[12], b'a' as libc::c_char);
        assert!(address(&[b'a'; 108], FILESYSTEM).is_none());
        assert!(address(&[b'a'; 107], FILESYSTEM).is_some());
        assert!(address(&[b'a'; 107], 0).is_none());
        assert!(address(&[b'a'; 106], 0).is_some());
    }
}
