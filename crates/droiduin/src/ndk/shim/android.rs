//! The `libandroid` pieces NDK libraries use over the framework's Java objects through JNI
//! (native windows are in [`super::window`]):
//! - `AAssetManager_*` / `AAsset_*`: an asset is read whole through `AssetManager.open`.
//! - `AConfiguration_*`: a snapshot of `Resources.getSystem().getConfiguration()` (density,
//!   orientation, screen size, locale, UI mode).
//!
//! Spec references: NDK `android/asset_manager.h`, `android/configuration.h` @
//! android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char, c_int, c_void},
    ptr,
    sync::OnceLock,
};

use jni::{
    JNIEnv, JavaVM,
    objects::{GlobalRef, JByteArray, JObject, JString, JValue},
    sys,
};

use ::libc::off_t;

pub(super) static VM: OnceLock<JavaVM> = OnceLock::new();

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
        b"AConfiguration_new" => config_new as *const () as usize,
        b"AConfiguration_delete" => config_delete as *const () as usize,
        b"AConfiguration_fromAssetManager" => config_from_assets as *const () as usize,
        b"AConfiguration_copy" => config_copy as *const () as usize,
        b"AConfiguration_getDensity" => config_density as *const () as usize,
        b"AConfiguration_getOrientation" => config_orientation as *const () as usize,
        b"AConfiguration_getSdkVersion" => config_sdk as *const () as usize,
        b"AConfiguration_getScreenWidthDp" => config_width_dp as *const () as usize,
        b"AConfiguration_getScreenHeightDp" => config_height_dp as *const () as usize,
        b"AConfiguration_getSmallestScreenWidthDp" => config_smallest_dp as *const () as usize,
        b"AConfiguration_getUiModeType" => config_ui_type as *const () as usize,
        b"AConfiguration_getUiModeNight" => config_ui_night as *const () as usize,
        b"AConfiguration_getTouchscreen" => config_touchscreen as *const () as usize,
        b"AConfiguration_getLanguage" => config_language as *const () as usize,
        b"AConfiguration_getCountry" => config_country as *const () as usize,
        b"AConfiguration_getLayoutDirection" => config_layout_direction as *const () as usize,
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

// ---- configuration ----

/// An `AConfiguration*`.
#[derive(Clone, Copy)]
struct Config {
    density: i32,
    orientation: i32,
    width_dp: i32,
    height_dp: i32,
    smallest_dp: i32,
    ui_mode: i32,
    language: [u8; 2],
    country: [u8; 2],
    rtl: bool,
}

const DEFAULT_CONFIG: Config = Config {
    density: 160,
    orientation: 1,
    width_dp: 0,
    height_dp: 0,
    smallest_dp: 0,
    ui_mode: 0x11, // UI_MODE_TYPE_NORMAL | UI_MODE_NIGHT_NO
    language: [0; 2],
    country: [0; 2],
    rtl: false,
};

extern "C" fn config_new() -> *mut Config {
    Box::into_raw(Box::new(DEFAULT_CONFIG))
}

/// # Safety
/// `c` is null or from [`config_new`], not used afterwards.
unsafe extern "C" fn config_delete(c: *mut Config) {
    if !c.is_null() {
        // SAFETY: per the contract.
        drop(unsafe { Box::from_raw(c) });
    }
}

/// # Safety
/// `dst` and `src` are live configurations.
unsafe extern "C" fn config_copy(dst: *mut Config, src: *const Config) {
    // SAFETY: per the contract.
    unsafe { *dst = *src };
}

/// The process configuration, read through `Resources.getSystem().getConfiguration()`.
fn read_config(env: &mut JNIEnv) -> jni::errors::Result<Config> {
    let res = env
        .call_static_method(
            "android/content/res/Resources",
            "getSystem",
            "()Landroid/content/res/Resources;",
            &[],
        )?
        .l()?;
    let c = env
        .call_method(
            &res,
            "getConfiguration",
            "()Landroid/content/res/Configuration;",
            &[],
        )?
        .l()?;
    let mut int = |name: &str| env.get_field(&c, name, "I").and_then(|v| v.i());
    let mut out = Config {
        density: int("densityDpi")?,
        orientation: int("orientation")?,
        width_dp: int("screenWidthDp")?,
        height_dp: int("screenHeightDp")?,
        smallest_dp: int("smallestScreenWidthDp")?,
        ui_mode: int("uiMode")?,
        ..DEFAULT_CONFIG
    };
    let locale = env
        .call_static_method(
            "java/util/Locale",
            "getDefault",
            "()Ljava/util/Locale;",
            &[],
        )?
        .l()?;
    let mut two = |method: &str| -> jni::errors::Result<[u8; 2]> {
        let s = env
            .call_method(&locale, method, "()Ljava/lang/String;", &[])?
            .l()?;
        let s: String = env.get_string(&JString::from(s))?.into();
        Ok(match s.as_bytes() {
            [a, b] => [*a, *b],
            _ => [0; 2],
        })
    };
    out.language = two("getLanguage")?;
    out.country = two("getCountry")?;
    out.rtl = env.call_method(&c, "getLayoutDirection", "()I", &[])?.i()? == 1;
    Ok(out)
}

/// # Safety
/// `c` is a live configuration; `_mgr` an asset manager (the process has one configuration).
unsafe extern "C" fn config_from_assets(c: *mut Config, _mgr: *mut c_void) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    match read_config(&mut env) {
        // SAFETY: per the contract.
        Ok(read) => unsafe { *c = read },
        Err(_) => clear(&mut env),
    }
}

/// # Safety (all getters)
/// `c` is a live configuration.
unsafe fn cfg<'a>(c: *const Config) -> &'a Config {
    // SAFETY: per the contract.
    unsafe { &*c }
}

unsafe extern "C" fn config_density(c: *const Config) -> i32 {
    unsafe { cfg(c) }.density
}

unsafe extern "C" fn config_orientation(c: *const Config) -> i32 {
    unsafe { cfg(c) }.orientation
}

extern "C" fn config_sdk(_c: *const Config) -> i32 {
    35
}

unsafe extern "C" fn config_width_dp(c: *const Config) -> i32 {
    unsafe { cfg(c) }.width_dp
}

unsafe extern "C" fn config_height_dp(c: *const Config) -> i32 {
    unsafe { cfg(c) }.height_dp
}

unsafe extern "C" fn config_smallest_dp(c: *const Config) -> i32 {
    unsafe { cfg(c) }.smallest_dp
}

unsafe extern "C" fn config_ui_type(c: *const Config) -> i32 {
    unsafe { cfg(c) }.ui_mode & 0x0f
}

unsafe extern "C" fn config_ui_night(c: *const Config) -> i32 {
    (unsafe { cfg(c) }.ui_mode & 0x30) >> 4
}

extern "C" fn config_touchscreen(_c: *const Config) -> i32 {
    3 // ACONFIGURATION_TOUCHSCREEN_FINGER
}

unsafe extern "C" fn config_layout_direction(c: *const Config) -> i32 {
    if unsafe { cfg(c) }.rtl { 2 } else { 1 } // ACONFIGURATION_LAYOUTDIR_RTL / LTR
}

/// # Safety
/// `c` is a live configuration; `out` holds 2 bytes.
unsafe extern "C" fn config_language(c: *const Config, out: *mut u8) {
    // SAFETY: per the contract.
    unsafe { ptr::copy_nonoverlapping(cfg(c).language.as_ptr(), out, 2) };
}

/// # Safety
/// As [`config_language`].
unsafe extern "C" fn config_country(c: *const Config, out: *mut u8) {
    // SAFETY: per the contract.
    unsafe { ptr::copy_nonoverlapping(cfg(c).country.as_ptr(), out, 2) };
}
