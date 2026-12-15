//! `AAssetManager_*` / `AAsset_*` / `AAssetDir_*` (libandroid) over the app's Java
//! `AssetManager` through JNI, and the process's `JavaVM` the other libandroid pieces
//! attach with (native windows are in [`super::window`], configurations in
//! [`super::configuration`]):
//! - An asset is read whole through `AssetManager.open`; `AAsset_getBuffer` is that copy,
//!   and `AAsset_openFileDescriptor` a sealed memfd holding it (offset 0), since the bytes
//!   may come from a compressed entry.
//! - A directory is `AssetManager.list`; its next file name skips subdirectories (entries
//!   that list children), as Android's does.
//!
//! Spec reference: NDK `android/asset_manager.h`, `android/asset_manager_jni.h` @
//! android-15.0.0_r36.

use std::{
    ffi::{CStr, CString, c_char, c_int, c_void},
    ptr,
    sync::OnceLock,
};

use jni::{
    JNIEnv, JavaVM,
    objects::{GlobalRef, JByteArray, JObject, JObjectArray, JString, JValue},
    sys,
};

use ::libc::off_t;

pub(super) static VM: OnceLock<JavaVM> = OnceLock::new();

/// Records the VM, for the functions that get no `JNIEnv` (`AAssetManager_open`).
pub(crate) fn set_vm(vm: JavaVM) {
    let _ = VM.set(vm);
}

/// `<class>.<method>()I` in the framework, from any thread; `None` without a VM or when it
/// throws.
pub(super) fn call_static_int(class: &str, method: &str) -> Option<i32> {
    let vm = VM.get()?;
    let mut env = vm.attach_current_thread_permanently().ok()?;
    let r = env
        .call_static_method(class, method, "()I", &[])
        .and_then(|v| v.i());
    if r.is_err() {
        let _ = env.exception_clear();
    }
    r.ok()
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AAssetManager_fromJava" => asset_manager_from_java as *const () as usize,
        b"AAssetManager_open" => asset_manager_open as *const () as usize,
        b"AAsset_read" => asset_read as *const () as usize,
        b"AAsset_seek" => asset_seek as *const () as usize,
        b"AAsset_seek64" => asset_seek as *const () as usize,
        b"AAsset_getLength" | b"AAsset_getLength64" => asset_length as *const () as usize,
        b"AAsset_getRemainingLength" | b"AAsset_getRemainingLength64" => {
            asset_remaining as *const () as usize
        }
        b"AAsset_getBuffer" => asset_buffer as *const () as usize,
        b"AAsset_isAllocated" => asset_is_allocated as *const () as usize,
        b"AAsset_openFileDescriptor" | b"AAsset_openFileDescriptor64" => {
            asset_fd as *const () as usize
        }
        b"AAsset_close" => asset_close as *const () as usize,
        b"AAssetManager_openDir" => open_dir as *const () as usize,
        b"AAssetDir_getNextFileName" => dir_next as *const () as usize,
        b"AAssetDir_rewind" => dir_rewind as *const () as usize,
        b"AAssetDir_close" => dir_close as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `env` is the calling thread's `JNIEnv`.
pub(super) unsafe fn env<'a>(env: *mut sys::JNIEnv) -> Option<JNIEnv<'a>> {
    // SAFETY: per the contract.
    unsafe { JNIEnv::from_raw(env) }.ok()
}

/// Clears a pending Java exception after a failed call, logging it.
pub(super) fn clear(env: &mut JNIEnv) {
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
}

// ---- assets ----

/// An `AAssetManager*`: the Java `AssetManager`.
struct AssetManager(GlobalRef);

/// An `AAsset*`: the asset's bytes and read position.
struct Asset {
    data: Vec<u8>,
    pos: usize,
}

/// # Safety
/// JNI calling convention.
unsafe extern "C" fn asset_manager_from_java(
    env: *mut sys::JNIEnv,
    mgr: sys::jobject,
) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(env) = (unsafe { self::env(env) }) else {
        return ptr::null_mut();
    };
    // SAFETY: `mgr` is a live local or global reference from the caller.
    let mgr = unsafe { JObject::from_raw(mgr) };
    // SAFETY: as above.
    unsafe { asset_manager(&env, &mgr) }
}

/// An `AAssetManager*` for the Java `AssetManager` `mgr`, or null.
///
/// # Safety
/// `mgr` is a live reference.
pub(super) unsafe fn asset_manager(env: &JNIEnv, mgr: &JObject) -> *mut c_void {
    // ponytail: one global ref per call, never freed; apps call this once per manager.
    match env.new_global_ref(mgr) {
        Ok(g) => Box::into_raw(Box::new(AssetManager(g))).cast(),
        Err(_) => ptr::null_mut(),
    }
}

/// # Safety
/// `mgr` is from [`asset_manager_from_java`]; `name` is NUL-terminated.
unsafe extern "C" fn asset_manager_open(
    mgr: *mut c_void,
    name: *const c_char,
    _mode: c_int,
) -> *mut c_void {
    let (Some(vm), false) = (VM.get(), mgr.is_null()) else {
        return ptr::null_mut();
    };
    // SAFETY: per the contract.
    let (mgr, name) = unsafe { (&*(mgr as *const AssetManager), CStr::from_ptr(name)) };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return ptr::null_mut();
    };
    let data = (|| -> jni::errors::Result<Vec<u8>> {
        let name = env.new_string(name.to_string_lossy())?;
        let stream = env
            .call_method(
                mgr.0.as_obj(),
                "open",
                "(Ljava/lang/String;)Ljava/io/InputStream;",
                &[JValue::Object(&name)],
            )?
            .l()?;
        let bytes = JByteArray::from(env.call_method(&stream, "readAllBytes", "()[B", &[])?.l()?);
        let _ = env.call_method(&stream, "close", "()V", &[]);
        env.convert_byte_array(bytes)
    })();
    match data {
        Ok(data) => Box::into_raw(Box::new(Asset { data, pos: 0 })).cast(),
        Err(_) => {
            // FileNotFoundException: a missing asset is a null return, not an error.
            let _ = env.exception_clear();
            ptr::null_mut()
        }
    }
}

/// # Safety
/// `a` is a live asset from [`asset_manager_open`].
unsafe fn asset<'a>(a: *mut c_void) -> &'a mut Asset {
    // SAFETY: per the contract.
    unsafe { &mut *(a as *mut Asset) }
}

/// The bytes of a live asset from its read position on.
///
/// # Safety
/// `a` is a live asset, not closed while the bytes are used.
pub(super) unsafe fn asset_rest<'a>(a: *mut c_void) -> &'a [u8] {
    // SAFETY: per the contract.
    let a = unsafe { asset(a) };
    &a.data[a.pos.min(a.data.len())..]
}

/// # Safety
/// `a` is a live asset; `buf` holds `count` bytes.
unsafe extern "C" fn asset_read(a: *mut c_void, buf: *mut c_void, count: usize) -> c_int {
    // SAFETY: per the contract.
    let a = unsafe { asset(a) };
    let n = count.min(a.data.len() - a.pos).min(c_int::MAX as usize);
    // SAFETY: n bytes fit in both buffers.
    unsafe { ptr::copy_nonoverlapping(a.data.as_ptr().add(a.pos), buf.cast(), n) };
    a.pos += n;
    n as c_int
}

/// # Safety
/// `a` is a live asset.
unsafe extern "C" fn asset_seek(a: *mut c_void, off: off_t, whence: c_int) -> off_t {
    // SAFETY: per the contract.
    let a = unsafe { asset(a) };
    let base = match whence {
        ::libc::SEEK_SET => 0,
        ::libc::SEEK_CUR => a.pos as off_t,
        ::libc::SEEK_END => a.data.len() as off_t,
        _ => return -1,
    };
    match base.checked_add(off) {
        Some(p) if (0..=a.data.len() as off_t).contains(&p) => {
            a.pos = p as usize;
            p
        }
        _ => -1,
    }
}

/// # Safety
/// `a` is a live asset.
unsafe extern "C" fn asset_length(a: *mut c_void) -> off_t {
    // SAFETY: per the contract.
    unsafe { asset(a) }.data.len() as off_t
}

/// # Safety
/// `a` is a live asset.
unsafe extern "C" fn asset_remaining(a: *mut c_void) -> off_t {
    // SAFETY: per the contract.
    let a = unsafe { asset(a) };
    (a.data.len() - a.pos) as off_t
}

/// # Safety
/// `a` is a live asset.
unsafe extern "C" fn asset_buffer(a: *mut c_void) -> *const c_void {
    // SAFETY: per the contract.
    unsafe { asset(a) }.data.as_ptr().cast()
}

extern "C" fn asset_is_allocated(_a: *mut c_void) -> c_int {
    1
}

/// A sealed memfd holding the asset, at offset 0 (the caller closes it).
///
/// # Safety
/// `a` is a live asset; `start` and `len` writable.
unsafe extern "C" fn asset_fd(a: *mut c_void, start: *mut off_t, len: *mut off_t) -> c_int {
    // SAFETY: per the contract.
    let a = unsafe { asset(a) };
    // SAFETY: a new memfd, written whole, then sealed against changes.
    unsafe {
        let fd = ::libc::memfd_create(
            c"asset".as_ptr(),
            ::libc::MFD_CLOEXEC | ::libc::MFD_ALLOW_SEALING,
        );
        if fd < 0 {
            return -1;
        }
        let mut done = 0;
        while done < a.data.len() {
            let n = ::libc::write(fd, a.data[done..].as_ptr().cast(), a.data.len() - done);
            if n <= 0 {
                ::libc::close(fd);
                return -1;
            }
            done += n as usize;
        }
        if ::libc::lseek(fd, 0, ::libc::SEEK_SET) != 0 {
            ::libc::close(fd);
            return -1;
        }
        ::libc::fcntl(
            fd,
            ::libc::F_ADD_SEALS,
            ::libc::F_SEAL_SHRINK
                | ::libc::F_SEAL_GROW
                | ::libc::F_SEAL_WRITE
                | ::libc::F_SEAL_SEAL,
        );
        *start = 0;
        *len = a.data.len() as off_t;
        fd
    }
}

/// # Safety
/// `a` is a live asset, not used afterwards.
unsafe extern "C" fn asset_close(a: *mut c_void) {
    if !a.is_null() {
        // SAFETY: per the contract; it came from Box::into_raw.
        drop(unsafe { Box::from_raw(a as *mut Asset) });
    }
}

/// An `AAssetDir*`: the files of an asset directory and the next to return.
struct AssetDir {
    files: Vec<CString>,
    next: usize,
}

/// `AssetManager.list(path)`.
fn list(env: &mut JNIEnv, mgr: &AssetManager, path: &str) -> jni::errors::Result<Vec<String>> {
    let path = env.new_string(path)?;
    let names = env
        .call_method(
            mgr.0.as_obj(),
            "list",
            "(Ljava/lang/String;)[Ljava/lang/String;",
            &[JValue::Object(&path)],
        )?
        .l()?;
    if names.is_null() {
        return Ok(Vec::new());
    }
    let names = JObjectArray::from(names);
    let n = env.get_array_length(&names)?;
    let mut out = Vec::with_capacity(n as usize);
    for i in 0..n {
        let s = JString::from(env.get_object_array_element(&names, i)?);
        out.push(env.get_string(&s)?.into());
    }
    Ok(out)
}

/// # Safety
/// `mgr` is from [`asset_manager_from_java`]; `dir` is NUL-terminated.
unsafe extern "C" fn open_dir(mgr: *mut c_void, dir: *const c_char) -> *mut c_void {
    let (Some(vm), false) = (VM.get(), mgr.is_null()) else {
        return ptr::null_mut();
    };
    // SAFETY: per the contract.
    let (mgr, dir) = unsafe { (&*(mgr as *const AssetManager), CStr::from_ptr(dir)) };
    let dir = dir.to_string_lossy();
    let dir = dir.trim_end_matches('/');
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return ptr::null_mut();
    };
    let files = (|| -> jni::errors::Result<Vec<CString>> {
        let mut files = Vec::new();
        for name in list(&mut env, mgr, dir)? {
            let child = if dir.is_empty() {
                name.clone()
            } else {
                format!("{dir}/{name}")
            };
            if list(&mut env, mgr, &child)?.is_empty() {
                files.extend(CString::new(name).ok());
            }
        }
        Ok(files)
    })();
    match files {
        Ok(files) => Box::into_raw(Box::new(AssetDir { files, next: 0 })).cast(),
        Err(_) => {
            clear(&mut env);
            ptr::null_mut()
        }
    }
}

/// # Safety
/// `d` is a live directory from [`open_dir`]; the name lives until it closes.
unsafe extern "C" fn dir_next(d: *mut c_void) -> *const c_char {
    // SAFETY: per the contract.
    let d = unsafe { &mut *(d as *mut AssetDir) };
    let Some(name) = d.files.get(d.next) else {
        return ptr::null();
    };
    d.next += 1;
    name.as_ptr()
}

/// # Safety
/// `d` is a live directory from [`open_dir`].
unsafe extern "C" fn dir_rewind(d: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { &mut *(d as *mut AssetDir) }.next = 0;
}

/// # Safety
/// `d` is null or a live directory from [`open_dir`], not used afterwards.
unsafe extern "C" fn dir_close(d: *mut c_void) {
    if !d.is_null() {
        // SAFETY: per the contract; it came from Box::into_raw.
        drop(unsafe { Box::from_raw(d as *mut AssetDir) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn asset_fd_starts_at_offset_zero() {
        let mut a = Asset {
            data: b"superpack".to_vec(),
            pos: 0,
        };
        let (mut start, mut len) = (-1, -1);
        // SAFETY: `a` is live and `start`/`len` are writable.
        let fd = unsafe { asset_fd((&mut a as *mut Asset).cast(), &mut start, &mut len) };
        assert!(fd >= 0);
        assert_eq!(start, 0);
        assert_eq!(len, a.data.len() as off_t);
        let mut buf = [0u8; 16];
        // SAFETY: `fd` is open and `buf` is writable.
        let (pos, n) = unsafe {
            let pos = ::libc::lseek(fd, 0, ::libc::SEEK_CUR);
            let n = ::libc::read(fd, buf.as_mut_ptr().cast(), buf.len());
            ::libc::close(fd);
            (pos, n)
        };
        assert_eq!(pos, 0);
        assert_eq!(n, a.data.len() as isize);
        assert_eq!(&buf[..a.data.len()], a.data.as_slice());
    }
}
