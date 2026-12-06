//! `Os` calls on the process: memory maps (mmap, munmap, msync, mlock, munlock), prctl, kill,
//! umask and sysconf.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject},
    sys::{jint, jlong},
};

use super::{check, fd_num, method, retry};

pub(super) fn methods() -> Vec<NativeMethod> {
    vec![
        method(
            "nMmap",
            "(JJIILjava/io/FileDescriptor;J)J",
            mmap as *mut c_void,
        ),
        method("nMemory", "(IJJI)V", memory as *mut c_void),
        method("nPrctl", "(IJJJJ)I", prctl as *mut c_void),
        method("nKill", "(II)V", kill as *mut c_void),
        method("nUmask", "(I)I", umask as *mut c_void),
        method("nSysconf", "(I)J", sysconf as *mut c_void),
    ]
}

/// mmap(2): the mapping's address.
#[allow(clippy::too_many_arguments)] // the JNI signature
extern "system" fn mmap<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    address: jlong,
    len: jlong,
    prot: jint,
    flags: jint,
    fd: JObject<'l>,
    offset: jlong,
) -> jlong {
    let fd = fd_num(&mut env, &fd);
    // SAFETY: the app asks for the mapping and owns it, as with mmap(2) from its native code;
    // a hint address is only a hint unless the app passes MAP_FIXED itself.
    let ptr = unsafe {
        libc::mmap(
            address as *mut c_void,
            len as usize,
            prot,
            flags,
            fd,
            offset,
        )
    };
    if ptr == libc::MAP_FAILED {
        check(&mut env, "mmap", -1);
        return 0;
    }
    ptr as jlong
}

/// `Os` memory calls of [`memory`].
const MUNMAP: jint = 0;
const MSYNC: jint = 1;
const MLOCK: jint = 2;
const MUNLOCK: jint = 3;

/// munmap/msync/mlock/munlock(2) of `len` bytes at `address` (`flags` for msync).
extern "system" fn memory<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    op: jint,
    address: jlong,
    len: jlong,
    flags: jint,
) {
    let (ptr, len) = (address as *mut c_void, len as usize);
    // SAFETY: the range is the app's own mapping, as from its native code; the kernel rejects
    // ranges that aren't mapped.
    let (function, rc) = unsafe {
        match op {
            MUNMAP => ("munmap", libc::munmap(ptr, len)),
            MSYNC => ("msync", libc::msync(ptr, len, flags)),
            MLOCK => ("mlock", libc::mlock(ptr, len)),
            MUNLOCK => ("munlock", libc::munlock(ptr, len)),
            _ => return,
        }
    };
    check(&mut env, function, rc);
}

/// prctl(2) with integer arguments: its result.
extern "system" fn prctl<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    option: jint,
    a2: jlong,
    a3: jlong,
    a4: jlong,
    a5: jlong,
) -> jint {
    // SAFETY: the arguments pass through as unsigned longs, as Android's `Os.prctl` does.
    let rc = unsafe {
        libc::prctl(
            option,
            a2 as libc::c_ulong,
            a3 as libc::c_ulong,
            a4 as libc::c_ulong,
            a5 as libc::c_ulong,
        )
    };
    check(&mut env, "prctl", rc).unwrap_or(0)
}

/// kill(2).
extern "system" fn kill<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, pid: jint, signal: jint) {
    // SAFETY: kill(2) takes no pointers.
    let rc = retry(|| unsafe { libc::kill(pid, signal) });
    check(&mut env, "kill", rc);
}

/// umask(2): the previous mask.
extern "system" fn umask<'l>(_: JNIEnv<'l>, _: JClass<'l>, mask: jint) -> jint {
    // SAFETY: umask(2) takes no pointers and cannot fail.
    unsafe { libc::umask(mask as libc::mode_t) as jint }
}

/// sysconf(3) of a glibc `_SC_*` name: what the app's native code gets through the bionic
/// shim's sysconf, so Java and native code agree (the CPU counts from
/// `/sys/devices/system/cpu`, which the JDK's `availableProcessors` narrows to the affinity
/// mask and cgroup limit).
extern "system" fn sysconf<'l>(_: JNIEnv<'l>, _: JClass<'l>, name: jint) -> jlong {
    // SAFETY: sysconf(3) takes no pointers; an unknown name gives -1 (EINVAL).
    unsafe { libc::sysconf(name) as jlong }
}
