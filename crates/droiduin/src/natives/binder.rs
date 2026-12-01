//! Natives of `android.os.BinderTransport`: the app's connection to the `droiduin-system`
//! broker (`crate::broker`; through the sandbox host when sandboxed) and sending and
//! receiving its frames (`system::protocol`); an isolated process's one connection, opened
//! for it as it started. The framework builds and reads the frames;
//! these move them, with their descriptors, and inline data a sender put in a memfd.

use std::{
    cell::RefCell,
    ffi::c_void,
    os::fd::{BorrowedFd, FromRawFd as _, IntoRawFd as _, OwnedFd},
    ptr,
    sync::Mutex,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JClass, JIntArray, JString},
    sys::{jbyteArray, jint},
};
use prefix::Prefix;
use system::{
    client,
    protocol::{self, FLAG_DATA_IN_FD, HEADER_LEN, Header},
};

use crate::sandbox;

const CLASS: &str = "android/os/BinderTransport";

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CLASS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let method = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        CLASS,
        &[
            method("nativeOpen", "(Ljava/lang/String;)I", open as *mut c_void),
            method("nativeSend", "(I[BI[BI[II)I", send as *mut c_void),
            method("nativeRecv", "(I[I)[B", recv as *mut c_void),
        ],
    )
}

/// An isolated process's connection (`crate::supervisor`): opened as it started, with the
/// isolated uid droiduin-system gave it; `Some(None)` once the framework took it.
static ISOLATED: Mutex<Option<Option<OwnedFd>>> = Mutex::new(None);

/// Makes `conn` the one connection this isolated process gets: it never opens another (one
/// would carry the app's identity).
pub(crate) fn set_isolated(conn: OwnedFd) {
    if let Ok(mut isolated) = ISOLATED.lock() {
        *isolated = Some(Some(conn));
    }
}

/// `nativeOpen(package)`: a connection's descriptor, or -1 (the reason is logged).
extern "system" fn open(mut env: JNIEnv, _: JClass, package: JString) -> jint {
    let isolated = ISOLATED
        .lock()
        .ok()
        .and_then(|mut i| i.as_mut().map(Option::take));
    let opened = match isolated {
        Some(Some(conn)) => Ok(conn),
        Some(None) => Err(std::io::Error::other(
            "an isolated process's connection does not come back",
        )),
        None => open_own(&mut env, &package),
    };
    match opened {
        Ok(fd) => {
            let fd = fd.into_raw_fd();
            crate::crash::set_broker(fd);
            fd
        }
        Err(e) => {
            eprintln!("W/droiduin: no connection to droiduin-system: {e}");
            -1
        }
    }
}

/// A connection with the app's identity: from the sandbox host, else opened here.
fn open_own(env: &mut JNIEnv, package: &JString) -> std::io::Result<OwnedFd> {
    match sandbox::host_socket() {
        Some(_) => sandbox::request_fd(&["binder"]),
        None => {
            let package: Option<String> = env.get_string(package).ok().map(Into::into);
            match (Prefix::from_env(), package) {
                (Ok(prefix), Some(package)) => crate::broker::open(&prefix, &package),
                (Err(e), _) => Err(e),
                (_, None) => Err(std::io::Error::other("no package")),
            }
        }
    }
}

thread_local! {
    /// Each thread's send buffer: header and objects, then data.
    static SEND: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
    /// The reader thread's receive buffer.
    static RECV: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
}

/// `nativeSend(fd, head, headLen, data, dataLen, fds, fdCount)`: 0, or minus errno.
#[allow(clippy::too_many_arguments)]
extern "system" fn send(
    env: JNIEnv,
    _: JClass,
    fd: jint,
    head: JByteArray,
    head_len: jint,
    data: JByteArray,
    data_len: jint,
    fds: JIntArray,
    fd_count: jint,
) -> jint {
    let (head_len, data_len) = (head_len.max(0) as usize, data_len.max(0) as usize);
    let n = (fd_count.max(0) as usize).min(protocol::MAX_FDS);
    let mut raw = [0i32; protocol::MAX_FDS];
    if n > 0 && env.get_int_array_region(&fds, 0, &mut raw[..n]).is_err() {
        return -libc::EINVAL;
    }
    // A closed descriptor (-1) can't be borrowed: refuse the frame, not abort the VM.
    if raw[..n].iter().any(|&f| f < 0) || fd < 0 {
        return -libc::EBADF;
    }
    SEND.with_borrow_mut(|buf| {
        buf.clear();
        buf.resize(head_len + data_len, 0);
        let (h, d) = buf.split_at_mut(head_len);
        let copied =
            env.get_byte_array_region(&head, 0, as_jbytes(h))
                .and_then(|()| match data_len {
                    0 => Ok(()),
                    _ => env.get_byte_array_region(&data, 0, as_jbytes(d)),
                });
        if copied.is_err() {
            return -libc::EINVAL;
        }
        let borrowed: Vec<BorrowedFd> = raw[..n]
            .iter()
            // SAFETY: the framework keeps these open for the call (its Parcel holds them).
            .map(|&f| unsafe { BorrowedFd::borrow_raw(f) })
            .collect();
        // SAFETY: the framework's open connection, kept open while the transport lives.
        let conn = unsafe { BorrowedFd::borrow_raw(fd) };
        match client::send(conn, h, d, &borrowed) {
            Ok(()) => 0,
            Err(e) => -e.raw_os_error().unwrap_or(libc::EIO),
        }
    })
}

/// `nativeRecv(fd, fdsOut)`: the next frame, its data inline (a memfd's read and closed), its
/// descriptors' numbers in `fdsOut` after their count; null when the connection ended.
extern "system" fn recv(env: JNIEnv, _: JClass, fd: jint, fds_out: JIntArray) -> jbyteArray {
    // SAFETY: the framework's open connection, read by its reader thread only.
    let conn = unsafe { BorrowedFd::borrow_raw(fd) };
    let mut fds: Vec<OwnedFd> = Vec::new();
    let frame = RECV.with_borrow_mut(|buf| -> std::io::Result<Vec<u8>> {
        let n = client::recv(conn, buf, &mut fds)?;
        let mut header = Header::decode(&buf[..n]).map_err(std::io::Error::other)?;
        let mut out = buf[..n].to_vec();
        if header.flags & FLAG_DATA_IN_FD != 0 {
            let memfd = fds
                .pop()
                .ok_or_else(|| std::io::Error::other("no data descriptor"))?;
            client::read_data_fd(&memfd, header.data_len as usize, &mut out)?;
            header.flags &= !FLAG_DATA_IN_FD;
            let mut head = [0; HEADER_LEN];
            header.encode(&mut head);
            out[..HEADER_LEN].copy_from_slice(&head);
        }
        Ok(out)
    });
    let frame = match frame {
        Ok(f) => f,
        Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof => return ptr::null_mut(),
        Err(e) => {
            eprintln!("W/droiduin: droiduin-system connection: {e}");
            return ptr::null_mut();
        }
    };
    let mut numbers = Vec::with_capacity(fds.len() + 1);
    numbers.push(fds.len() as i32);
    numbers.extend(fds.into_iter().map(|f| f.into_raw_fd()));
    let len = env.get_array_length(&fds_out).unwrap_or(0) as usize;
    if numbers.len() > len {
        for &f in &numbers[1..] {
            // SAFETY: received descriptors nobody else owns yet.
            drop(unsafe { OwnedFd::from_raw_fd(f) });
        }
        return ptr::null_mut();
    }
    let result = env
        .set_int_array_region(&fds_out, 0, &numbers)
        .and_then(|()| env.byte_array_from_slice(&frame));
    match result {
        Ok(a) => a.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

/// `u8` bytes as the `i8` JNI copies into.
fn as_jbytes(b: &mut [u8]) -> &mut [i8] {
    // SAFETY: u8 and i8 have the same size and alignment, and every bit pattern is valid.
    unsafe { std::slice::from_raw_parts_mut(b.as_mut_ptr().cast(), b.len()) }
}
