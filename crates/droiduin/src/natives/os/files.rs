//! `Os` calls on descriptors and file metadata: open, read/write (arrays and direct buffers,
//! positional too), lseek, stat/lstat/fstat, statvfs/fstatvfs, sync and size calls, fcntl,
//! dup/dup2, pipe, owner and mode, sendfile, memfd_create and poll.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{
        JByteArray, JByteBuffer, JClass, JLongArray, JObject, JObjectArray, JShortArray, JString,
    },
    sys::{jboolean, jint, jlong, jobject},
};

use super::{c_string, check, errno, fd_num, method, new_fd, retry, set_pair, throw_errno};

const FD: &str = "Ljava/io/FileDescriptor;";

pub(super) fn methods() -> Vec<NativeMethod> {
    vec![
        method(
            "nOpen",
            &format!("(Ljava/lang/String;II){FD}"),
            open as *mut c_void,
        ),
        method(
            "nIo",
            &format!("(I{FD}Ljava/lang/Object;ZIIJ)I"),
            io as *mut c_void,
        ),
        method("nLseek", &format!("({FD}JI)J"), lseek as *mut c_void),
        method("nStat", "(Ljava/lang/String;Z[J)V", stat as *mut c_void),
        method("nFstat", &format!("({FD}[J)V"), fstat as *mut c_void),
        method(
            "nStatvfs",
            &format!("(Ljava/lang/String;{FD}[J)V"),
            statvfs as *mut c_void,
        ),
        method("nFsync", &format!("({FD}Z)V"), fsync as *mut c_void),
        method("nFtruncate", &format!("({FD}J)V"), ftruncate as *mut c_void),
        method(
            "nPosixFallocate",
            &format!("({FD}JJ)V"),
            posix_fallocate as *mut c_void,
        ),
        method("nFcntl", &format!("({FD}II)I"), fcntl as *mut c_void),
        method("nDup", &format!("({FD}I){FD}"), dup as *mut c_void),
        method("nPipe", &format!("({FD}{FD})V"), pipe as *mut c_void),
        method("nFchmod", &format!("({FD}I)V"), fchmod as *mut c_void),
        method("nFchown", &format!("({FD}II)V"), fchown as *mut c_void),
        method("nChown", "(Ljava/lang/String;IIZ)V", chown as *mut c_void),
        method("nIsatty", &format!("({FD})Z"), isatty as *mut c_void),
        method(
            "nSendfile",
            &format!("({FD}{FD}[JJ)J"),
            sendfile as *mut c_void,
        ),
        method(
            "nMemfdCreate",
            &format!("(Ljava/lang/String;I){FD}"),
            memfd_create as *mut c_void,
        ),
        method("nPoll", &format!("([{FD}[S[SI)I"), poll as *mut c_void),
    ]
}

/// open(2) of a host path: the new descriptor.
extern "system" fn open<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    flags: jint,
    mode: jint,
) -> jobject {
    let Some(path) = c_string(&mut env, "open", &path) else {
        return std::ptr::null_mut();
    };
    // SAFETY: `path` is a NUL-terminated string that outlives the call.
    let fd = retry(|| unsafe { libc::open(path.as_ptr(), flags, mode as libc::c_uint) });
    match check(&mut env, "open", fd) {
        Some(fd) => new_fd(&mut env, fd).into_raw(),
        None => std::ptr::null_mut(),
    }
}

/// `Os` read/write operations of [`io`].
const READ: jint = 0;
const WRITE: jint = 1;
const PREAD: jint = 2;
const PWRITE: jint = 3;

/// read/write/pread/pwrite of `count` bytes at `offset` in `buffer` (a `byte[]`, or a direct
/// `ByteBuffer` when `direct`), at file `position` for the positional ones: the bytes moved.
#[allow(clippy::too_many_arguments)] // the JNI signature
extern "system" fn io<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    op: jint,
    fd: JObject<'l>,
    buffer: JObject<'l>,
    direct: jboolean,
    offset: jint,
    count: jint,
    position: jlong,
) -> jint {
    let function = match op {
        READ => "read",
        WRITE => "write",
        PREAD => "pread",
        PWRITE => "pwrite",
        _ => return 0,
    };
    let fd = fd_num(&mut env, &fd);
    let (offset, count) = (offset.max(0) as usize, count.max(0) as usize);
    let call = |ptr: *mut u8| {
        // SAFETY: `ptr` points at `count` bytes the caller owns for the duration of the call
        // (a direct buffer's memory, or a local copy of the array's range).
        retry(|| unsafe {
            match op {
                READ => libc::read(fd, ptr.cast(), count),
                WRITE => libc::write(fd, ptr.cast(), count),
                PREAD => libc::pread(fd, ptr.cast(), count, position),
                _ => libc::pwrite(fd, ptr.cast(), count, position),
            }
        })
    };
    let done = if direct != 0 {
        let buffer = JByteBuffer::from(buffer);
        let Ok(base) = env.get_direct_buffer_address(&buffer) else {
            throw_errno(&mut env, function, libc::EINVAL);
            return 0;
        };
        // SAFETY: Java checked `offset + count` against the buffer's limit.
        call(unsafe { base.add(offset) })
    } else {
        let array = JByteArray::from(buffer);
        let mut bytes = vec![0i8; count];
        let reading = op == READ || op == PREAD;
        if !reading
            && env
                .get_byte_array_region(&array, offset as i32, &mut bytes)
                .is_err()
        {
            return 0;
        }
        let done = call(bytes.as_mut_ptr().cast());
        if reading && done > 0 {
            let _ = env.set_byte_array_region(&array, offset as i32, &bytes[..done as usize]);
        }
        done
    };
    check(&mut env, function, done).unwrap_or(0) as jint
}

/// lseek(2): the new position.
extern "system" fn lseek<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    offset: jlong,
    whence: jint,
) -> jlong {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: lseek(2) on a number; an invalid one fails with EBADF.
    let pos = unsafe { libc::lseek(fd, offset, whence) };
    check(&mut env, "lseek", pos).unwrap_or(0)
}

/// Copies a `struct stat` into the 16 longs `Os` builds its `StructStat` from: dev, ino, mode,
/// nlink, uid, gid, rdev, size, atime (s, ns), mtime (s, ns), ctime (s, ns), blksize, blocks.
fn put_stat(env: &mut JNIEnv, st: &libc::stat, out: &JLongArray) {
    #[allow(clippy::unnecessary_cast)] // st_blksize is i64 on x86_64, i32 on AArch64
    let fields = [
        st.st_dev as i64,
        st.st_ino as i64,
        st.st_mode as i64,
        st.st_nlink as i64,
        st.st_uid as i64,
        st.st_gid as i64,
        st.st_rdev as i64,
        st.st_size,
        st.st_atime,
        st.st_atime_nsec,
        st.st_mtime,
        st.st_mtime_nsec,
        st.st_ctime,
        st.st_ctime_nsec,
        st.st_blksize as i64,
        st.st_blocks,
    ];
    let _ = env.set_long_array_region(out, 0, &fields);
}

/// stat(2), or lstat(2) unless `follow`, into `out` ([`put_stat`]).
extern "system" fn stat<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    follow: jboolean,
    out: JLongArray<'l>,
) {
    let function = if follow != 0 { "stat" } else { "lstat" };
    let Some(path) = c_string(&mut env, function, &path) else {
        return;
    };
    // SAFETY: an all-zero `struct stat` is valid; the call fills it.
    let mut st: libc::stat = unsafe { std::mem::zeroed() };
    // SAFETY: `path` is NUL-terminated and `st` is a writable `struct stat`.
    let rc = retry(|| unsafe {
        if follow != 0 {
            libc::stat(path.as_ptr(), &mut st)
        } else {
            libc::lstat(path.as_ptr(), &mut st)
        }
    });
    if check(&mut env, function, rc).is_some() {
        put_stat(&mut env, &st, &out);
    }
}

/// fstat(2) into `out` ([`put_stat`]).
extern "system" fn fstat<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    out: JLongArray<'l>,
) {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: an all-zero `struct stat` is valid; the call fills it.
    let mut st: libc::stat = unsafe { std::mem::zeroed() };
    // SAFETY: `st` is a writable `struct stat`.
    let rc = retry(|| unsafe { libc::fstat(fd, &mut st) });
    if check(&mut env, "fstat", rc).is_some() {
        put_stat(&mut env, &st, &out);
    }
}

/// statvfs(3) of `path`, or fstatvfs(3) of `fd` when `path` is null, into the 11 longs of
/// `StructStatVfs`'s constructor (bsize, frsize, blocks, bfree, bavail, files, ffree, favail,
/// fsid, flag, namemax).
extern "system" fn statvfs<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    fd: JObject<'l>,
    out: JLongArray<'l>,
) {
    // SAFETY: an all-zero `struct statvfs` is valid; the call fills it.
    let mut st: libc::statvfs = unsafe { std::mem::zeroed() };
    let (function, rc) = if path.is_null() {
        let fd = fd_num(&mut env, &fd);
        // SAFETY: `st` is a writable `struct statvfs`.
        ("fstatvfs", retry(|| unsafe { libc::fstatvfs(fd, &mut st) }))
    } else {
        let Some(path) = c_string(&mut env, "statvfs", &path) else {
            return;
        };
        // SAFETY: `path` is NUL-terminated and `st` is a writable `struct statvfs`.
        (
            "statvfs",
            retry(|| unsafe { libc::statvfs(path.as_ptr(), &mut st) }),
        )
    };
    if check(&mut env, function, rc).is_none() {
        return;
    }
    let fields = [
        st.f_bsize as i64,
        st.f_frsize as i64,
        st.f_blocks as i64,
        st.f_bfree as i64,
        st.f_bavail as i64,
        st.f_files as i64,
        st.f_ffree as i64,
        st.f_favail as i64,
        st.f_fsid as i64,
        st.f_flag as i64,
        st.f_namemax as i64,
    ];
    let _ = env.set_long_array_region(&out, 0, &fields);
}

/// fsync(2), or fdatasync(2) when `data_only`.
extern "system" fn fsync<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    data_only: jboolean,
) {
    let fd = fd_num(&mut env, &fd);
    let (function, rc) = if data_only != 0 {
        // SAFETY: fdatasync(2) on a number; an invalid one fails with EBADF.
        ("fdatasync", retry(|| unsafe { libc::fdatasync(fd) }))
    } else {
        // SAFETY: as above.
        ("fsync", retry(|| unsafe { libc::fsync(fd) }))
    };
    check(&mut env, function, rc);
}

/// ftruncate(2).
extern "system" fn ftruncate<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>, len: jlong) {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: ftruncate(2) on a number; an invalid one fails with EBADF.
    let rc = retry(|| unsafe { libc::ftruncate(fd, len) });
    check(&mut env, "ftruncate", rc);
}

/// posix_fallocate(3), which returns its error instead of setting errno.
extern "system" fn posix_fallocate<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    offset: jlong,
    len: jlong,
) {
    let fd = fd_num(&mut env, &fd);
    loop {
        // SAFETY: posix_fallocate(3) on a number; an invalid one fails with EBADF.
        match unsafe { libc::posix_fallocate(fd, offset, len) } {
            0 => return,
            libc::EINTR => continue,
            e => return throw_errno(&mut env, "posix_fallocate", e),
        }
    }
}

/// fcntl(2) with an int argument: its result.
extern "system" fn fcntl<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    cmd: jint,
    arg: jint,
) -> jint {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: the int-argument fcntl(2) commands take no pointers.
    let rc = retry(|| unsafe { libc::fcntl(fd, cmd, arg) });
    check(&mut env, "fcntl", rc).unwrap_or(0)
}

/// dup(2), or dup2(2) onto `target` when it isn't negative: the new descriptor.
extern "system" fn dup<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    target: jint,
) -> jobject {
    let fd = fd_num(&mut env, &fd);
    let (function, rc) = if target < 0 {
        // SAFETY: dup(2) on a number; an invalid one fails with EBADF.
        ("dup", retry(|| unsafe { libc::dup(fd) }))
    } else {
        // SAFETY: as above.
        ("dup2", retry(|| unsafe { libc::dup2(fd, target) }))
    };
    match check(&mut env, function, rc) {
        Some(copy) => new_fd(&mut env, copy).into_raw(),
        None => std::ptr::null_mut(),
    }
}

/// pipe2(2) without flags, as Android's `Os.pipe`: the read end into `read`, the write end
/// into `write`.
extern "system" fn pipe<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    read: JObject<'l>,
    write: JObject<'l>,
) {
    let mut fds = [-1; 2];
    // SAFETY: `fds` is the two-int array pipe2(2) fills.
    let rc = unsafe { libc::pipe2(fds.as_mut_ptr(), 0) };
    if check(&mut env, "pipe", rc).is_some() {
        set_pair(&mut env, fds, &read, &write);
    }
}

/// fchmod(2).
extern "system" fn fchmod<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>, mode: jint) {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: fchmod(2) on a number; an invalid one fails with EBADF.
    let rc = retry(|| unsafe { libc::fchmod(fd, mode as libc::mode_t) });
    check(&mut env, "fchmod", rc);
}

/// fchown(2).
extern "system" fn fchown<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    uid: jint,
    gid: jint,
) {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: fchown(2) on a number; an invalid one fails with EBADF.
    let rc = retry(|| unsafe { libc::fchown(fd, uid as libc::uid_t, gid as libc::gid_t) });
    check(&mut env, "fchown", rc);
}

/// chown(2), or lchown(2) unless `follow`.
extern "system" fn chown<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    uid: jint,
    gid: jint,
    follow: jboolean,
) {
    let function = if follow != 0 { "chown" } else { "lchown" };
    let Some(path) = c_string(&mut env, function, &path) else {
        return;
    };
    let (uid, gid) = (uid as libc::uid_t, gid as libc::gid_t);
    // SAFETY: `path` is NUL-terminated.
    let rc = retry(|| unsafe {
        if follow != 0 {
            libc::chown(path.as_ptr(), uid, gid)
        } else {
            libc::lchown(path.as_ptr(), uid, gid)
        }
    });
    check(&mut env, function, rc);
}

/// isatty(3); false for an invalid descriptor, as Android.
extern "system" fn isatty<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, fd: JObject<'l>) -> jboolean {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: isatty(3) on a number; an invalid one returns 0.
    (unsafe { libc::isatty(fd) } == 1) as jboolean
}

/// sendfile(2) of up to `count` bytes from `in_fd` to `out_fd`, from and advancing
/// `offset[0]` when `offset` isn't null: the bytes sent.
extern "system" fn sendfile<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    out_fd: JObject<'l>,
    in_fd: JObject<'l>,
    offset: JLongArray<'l>,
    count: jlong,
) -> jlong {
    let (out_fd, in_fd) = (fd_num(&mut env, &out_fd), fd_num(&mut env, &in_fd));
    let mut pos = [0i64];
    if !offset.is_null() && env.get_long_array_region(&offset, 0, &mut pos).is_err() {
        return 0;
    }
    let pos_ptr: *mut libc::off_t = if offset.is_null() {
        std::ptr::null_mut()
    } else {
        &mut pos[0]
    };
    // SAFETY: `pos_ptr` is null or points at a live off_t sendfile(2) updates.
    let sent = retry(|| unsafe { libc::sendfile(out_fd, in_fd, pos_ptr, count.max(0) as usize) });
    let sent = check(&mut env, "sendfile", sent);
    if sent.is_some() && !offset.is_null() {
        let _ = env.set_long_array_region(&offset, 0, &pos);
    }
    sent.unwrap_or(0) as jlong
}

/// memfd_create(2): the new descriptor.
extern "system" fn memfd_create<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    name: JString<'l>,
    flags: jint,
) -> jobject {
    let Some(name) = c_string(&mut env, "memfd_create", &name) else {
        return std::ptr::null_mut();
    };
    // SAFETY: `name` is NUL-terminated.
    let fd = unsafe { libc::memfd_create(name.as_ptr(), flags as libc::c_uint) };
    match check(&mut env, "memfd_create", fd) {
        Some(fd) => new_fd(&mut env, fd).into_raw(),
        None => std::ptr::null_mut(),
    }
}

/// poll(2) of `fds` (a null one is -1, which poll skips) for `events`, the results into
/// `revents`: the number of ready descriptors. Interrupted by a signal, it waits again for the
/// time left, as AOSP's `Linux_poll`.
extern "system" fn poll<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fds: JObjectArray<'l>,
    events: JShortArray<'l>,
    revents: JShortArray<'l>,
    timeout_ms: jint,
) -> jint {
    let Ok(count) = env.get_array_length(&fds) else {
        return -1;
    };
    let mut wanted = vec![0i16; count as usize];
    if env.get_short_array_region(&events, 0, &mut wanted).is_err() {
        return -1;
    }
    let mut pollfds = Vec::with_capacity(count as usize);
    for (i, events) in wanted.into_iter().enumerate() {
        let Ok(fd) = env.get_object_array_element(&fds, i as jint) else {
            return -1;
        };
        let fd = fd_num(&mut env, &fd);
        pollfds.push(libc::pollfd {
            fd,
            events,
            revents: 0,
        });
    }
    let deadline = (timeout_ms > 0)
        .then(|| std::time::Instant::now() + std::time::Duration::from_millis(timeout_ms as u64));
    let mut timeout = timeout_ms;
    let rc = loop {
        // SAFETY: `pollfds` holds `count` initialized structs.
        let rc =
            unsafe { libc::poll(pollfds.as_mut_ptr(), pollfds.len() as libc::nfds_t, timeout) };
        if rc >= 0 || errno() != libc::EINTR {
            break rc;
        }
        if let Some(deadline) = deadline {
            let left = deadline.saturating_duration_since(std::time::Instant::now());
            if left.is_zero() {
                break 0;
            }
            timeout = left.as_millis().clamp(1, i32::MAX as u128) as i32;
        }
    };
    let Some(rc) = check(&mut env, "poll", rc) else {
        return -1;
    };
    let ready: Vec<i16> = pollfds.iter().map(|p| p.revents).collect();
    let _ = env.set_short_array_region(&revents, 0, &ready);
    rc
}
