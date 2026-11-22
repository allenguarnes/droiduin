//! The `libandroid` / `libjnigraphics` / `libnativewindow` pieces NDK libraries use, over
//! the framework's Java objects through JNI:
//! - `AAssetManager_*` / `AAsset_*`: an asset is read whole through `AssetManager.open`.
//! - `AndroidBitmap_*`: `lockPixels` copies the bitmap's pixels out (`getPixels`) as
//!   premultiplied RGBA bytes, `unlockPixels` copies them back (`setPixels`).
//! - `ANativeWindow_*`: no native windows yet; `ANativeWindow_fromSurface` returns null
//!   (callers treat that as failure).
//!
//! Spec references: NDK `android/asset_manager.h`, `android/bitmap.h`,
//! `android/native_window.h` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char, c_int, c_void},
    ptr,
    sync::{Mutex, OnceLock},
};

use jni::{
    JNIEnv, JavaVM,
    objects::{GlobalRef, JByteArray, JIntArray, JObject, JValue},
    sys,
};

use ::libc::off_t;

static VM: OnceLock<JavaVM> = OnceLock::new();

/// Records the VM, for the functions that get no `JNIEnv` (`AAssetManager_open`).
pub(crate) fn set_vm(vm: JavaVM) {
    let _ = VM.set(vm);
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
        b"AndroidBitmap_getInfo" => bitmap_get_info as *const () as usize,
        b"AndroidBitmap_lockPixels" => bitmap_lock as *const () as usize,
        b"AndroidBitmap_unlockPixels" => bitmap_unlock as *const () as usize,
        b"ANativeWindow_fromSurface" => window_from_surface as *const () as usize,
        b"ANativeWindow_acquire" | b"ANativeWindow_release" => window_noop as *const () as usize,
        b"ANativeWindow_getWidth"
        | b"ANativeWindow_getHeight"
        | b"ANativeWindow_getFormat"
        | b"ANativeWindow_setBuffersGeometry"
        | b"ANativeWindow_lock"
        | b"ANativeWindow_unlockAndPost" => window_error as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `env` is the calling thread's `JNIEnv`.
unsafe fn env<'a>(env: *mut sys::JNIEnv) -> Option<JNIEnv<'a>> {
    // SAFETY: per the contract.
    unsafe { JNIEnv::from_raw(env) }.ok()
}

/// Clears a pending Java exception after a failed call, logging it.
fn clear(env: &mut JNIEnv) {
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
    // ponytail: one global ref per call, never freed; apps call this once per manager.
    match env.new_global_ref(&mgr) {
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

extern "C" fn asset_fd(_a: *mut c_void, _start: *mut off_t, _len: *mut off_t) -> c_int {
    -1
}

/// # Safety
/// `a` is a live asset, not used afterwards.
unsafe extern "C" fn asset_close(a: *mut c_void) {
    if !a.is_null() {
        // SAFETY: per the contract; it came from Box::into_raw.
        drop(unsafe { Box::from_raw(a as *mut Asset) });
    }
}

// ---- bitmaps ----

const RESULT_SUCCESS: c_int = 0;
const RESULT_BAD_PARAMETER: c_int = -1;
const RESULT_JNI_EXCEPTION: c_int = -2;
const FORMAT_RGBA_8888: i32 = 1;

/// `AndroidBitmapInfo`.
#[repr(C)]
struct BitmapInfo {
    width: u32,
    height: u32,
    stride: u32,
    format: i32,
    flags: u32,
}

/// A bitmap's dimensions and NDK format.
fn bitmap_info(env: &mut JNIEnv, bitmap: &JObject) -> jni::errors::Result<BitmapInfo> {
    let width = env.call_method(bitmap, "getWidth", "()I", &[])?.i()? as u32;
    let height = env.call_method(bitmap, "getHeight", "()I", &[])?.i()? as u32;
    let stride = env.call_method(bitmap, "getRowBytes", "()I", &[])?.i()? as u32;
    let opaque = !env.call_method(bitmap, "hasAlpha", "()Z", &[])?.z()?;
    let config = env
        .call_method(
            bitmap,
            "getConfig",
            "()Landroid/graphics/Bitmap$Config;",
            &[],
        )?
        .l()?;
    let name = env
        .call_method(&config, "name", "()Ljava/lang/String;", &[])?
        .l()?;
    let name: String = env.get_string(&name.into())?.into();
    let format = match name.as_str() {
        "ARGB_8888" => FORMAT_RGBA_8888,
        "RGB_565" => 4,
        "ARGB_4444" => 7,
        "ALPHA_8" => 8,
        "RGBA_F16" => 9,
        "RGBA_1010102" => 10,
        _ => 0,
    };
    Ok(BitmapInfo {
        width,
        height,
        stride,
        format,
        flags: opaque as u32, // ANDROID_BITMAP_FLAGS_ALPHA_OPAQUE, else premultiplied
    })
}

/// # Safety
/// JNI calling convention; `info` is null or writable.
unsafe extern "C" fn bitmap_get_info(
    env: *mut sys::JNIEnv,
    bitmap: sys::jobject,
    info: *mut BitmapInfo,
) -> c_int {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return RESULT_BAD_PARAMETER;
    };
    if bitmap.is_null() {
        return RESULT_BAD_PARAMETER;
    }
    // SAFETY: a live reference from the caller.
    let bitmap = unsafe { JObject::from_raw(bitmap) };
    match bitmap_info(&mut env, &bitmap) {
        Ok(i) => {
            if !info.is_null() {
                // SAFETY: per the contract.
                unsafe { *info = i };
            }
            RESULT_SUCCESS
        }
        Err(_) => {
            clear(&mut env);
            RESULT_JNI_EXCEPTION
        }
    }
}

/// A locked bitmap's pixel copy.
struct Locked {
    bitmap: GlobalRef,
    width: u32,
    height: u32,
    pixels: Box<[u8]>,
}

// ponytail: pixels are copied through getPixels/setPixels (a few ms per screen-sized
// page); direct access to the Skia pixels needs a hook in the graphics natives.
static LOCKED: Mutex<Vec<Locked>> = Mutex::new(Vec::new());

/// # Safety
/// JNI calling convention; `addr` is null or writable.
unsafe extern "C" fn bitmap_lock(
    env: *mut sys::JNIEnv,
    bitmap: sys::jobject,
    addr: *mut *mut c_void,
) -> c_int {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return RESULT_BAD_PARAMETER;
    };
    if bitmap.is_null() {
        return RESULT_BAD_PARAMETER;
    }
    // SAFETY: a live reference from the caller.
    let bitmap = unsafe { JObject::from_raw(bitmap) };
    let result = (|| -> jni::errors::Result<Option<Locked>> {
        let info = bitmap_info(&mut env, &bitmap)?;
        if info.format != FORMAT_RGBA_8888 {
            return Ok(None);
        }
        let (w, h) = (info.width as i32, info.height as i32);
        let argb = env.new_int_array(w * h)?;
        env.call_method(
            &bitmap,
            "getPixels",
            "([IIIIIII)V",
            &[
                JValue::Object(&argb),
                0.into(),
                w.into(),
                0.into(),
                0.into(),
                w.into(),
                h.into(),
            ],
        )?;
        let mut ints = vec![0i32; (w * h) as usize];
        env.get_int_array_region(&argb, 0, &mut ints)?;
        Ok(Some(Locked {
            bitmap: env.new_global_ref(&bitmap)?,
            width: info.width,
            height: info.height,
            pixels: argb_to_rgba_premul(&ints).into_boxed_slice(),
        }))
    })();
    match result {
        Ok(Some(mut locked)) => {
            if !addr.is_null() {
                // SAFETY: per the contract.
                unsafe { *addr = locked.pixels.as_mut_ptr().cast() };
            }
            LOCKED
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .push(locked);
            RESULT_SUCCESS
        }
        Ok(None) => {
            eprintln!("W/droiduin: AndroidBitmap_lockPixels: only ARGB_8888 bitmaps are supported");
            RESULT_BAD_PARAMETER
        }
        Err(_) => {
            clear(&mut env);
            RESULT_JNI_EXCEPTION
        }
    }
}

/// # Safety
/// JNI calling convention.
unsafe extern "C" fn bitmap_unlock(env: *mut sys::JNIEnv, bitmap: sys::jobject) -> c_int {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return RESULT_BAD_PARAMETER;
    };
    // SAFETY: a live reference from the caller.
    let bitmap = unsafe { JObject::from_raw(bitmap) };
    let locked = {
        let mut all = LOCKED.lock().unwrap_or_else(|e| e.into_inner());
        let Some(i) = all.iter().position(|l| {
            env.is_same_object(l.bitmap.as_obj(), &bitmap)
                .unwrap_or(false)
        }) else {
            return RESULT_BAD_PARAMETER;
        };
        all.swap_remove(i)
    };
    let result = (|| -> jni::errors::Result<()> {
        let (w, h) = (locked.width as i32, locked.height as i32);
        let ints = rgba_premul_to_argb(&locked.pixels);
        let argb: JIntArray = env.new_int_array(w * h)?;
        env.set_int_array_region(&argb, 0, &ints)?;
        env.call_method(
            &bitmap,
            "setPixels",
            "([IIIIIII)V",
            &[
                JValue::Object(&argb),
                0.into(),
                w.into(),
                0.into(),
                0.into(),
                w.into(),
                h.into(),
            ],
        )?;
        Ok(())
    })();
    match result {
        Ok(()) => RESULT_SUCCESS,
        Err(_) => {
            clear(&mut env);
            RESULT_JNI_EXCEPTION
        }
    }
}

/// Unpremultiplied ARGB ints (`getPixels`) to premultiplied RGBA bytes (Android's
/// `ARGB_8888` memory layout).
fn argb_to_rgba_premul(argb: &[i32]) -> Vec<u8> {
    let mut out = Vec::with_capacity(argb.len() * 4);
    for &c in argb {
        let [b, g, r, a] = (c as u32).to_le_bytes();
        let m = |v: u8| ((v as u32 * a as u32 + 127) / 255) as u8;
        out.extend_from_slice(&[m(r), m(g), m(b), a]);
    }
    out
}

/// The inverse of [`argb_to_rgba_premul`].
fn rgba_premul_to_argb(rgba: &[u8]) -> Vec<i32> {
    rgba.chunks_exact(4)
        .map(|p| {
            let a = p[3] as u32;
            let u = |v: u8| {
                if a == 0 {
                    0
                } else {
                    ((v as u32 * 255 + a / 2) / a).min(255)
                }
            };
            ((a << 24) | (u(p[0]) << 16) | (u(p[1]) << 8) | u(p[2])) as i32
        })
        .collect()
}

// ---- native windows ----

extern "C" fn window_from_surface(_env: *mut sys::JNIEnv, _surface: sys::jobject) -> *mut c_void {
    eprintln!("W/droiduin: ANativeWindow_fromSurface: native windows are not supported yet");
    ptr::null_mut()
}

extern "C" fn window_noop(_w: *mut c_void) {}

extern "C" fn window_error(_w: *mut c_void) -> c_int {
    -::libc::EINVAL
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pixels_round_trip_through_premultiplied_rgba() {
        let argb = [0xff11_2233u32 as i32, 0x8040_80c0u32 as i32, 0];
        let rgba = argb_to_rgba_premul(&argb);
        assert_eq!(&rgba[..4], &[0x11, 0x22, 0x33, 0xff]);
        assert_eq!(&rgba[4..8], &[0x20, 0x40, 0x60, 0x80]);
        // Opaque and transparent pixels round-trip exactly; translucent ones lose a bit.
        let back = rgba_premul_to_argb(&rgba);
        assert_eq!((back[0], back[2]), (argb[0], argb[2]));
        assert_eq!(back[1] as u32, 0x8040_80bf);
    }
}
