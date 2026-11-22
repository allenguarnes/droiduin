//! `libjnigraphics`: `AndroidBitmap_*` over the native bitmap's own pixels.
//!
//! `lockPixels` replays the bitmap's pending canvas draws (`Bitmap.syncPending`), then hands
//! out the native pixel memory itself. Android's `ARGB_8888` is premultiplied RGBA in
//! memory; ours is Skia's N32, premultiplied BGRA, so lock swaps red and blue in place and
//! unlock swaps them back (no copy, no conversion of alpha). Other configs (`RGB_565`,
//! `ALPHA_8`, `RGBA_F16`, `RGBA_1010102`) have Android's memory layout already. Unlock
//! drops the bitmap's cached image and bumps its generation (`Bitmap.touched`) so the next
//! draw sees the new pixels. Lock and unlock keep no state, so concurrent locks of
//! different bitmaps never contend.
//!
//! Spec reference: NDK `android/bitmap.h` @ android-15.0.0_r36.

use std::ffi::{c_int, c_void};

use jni::{JNIEnv, objects::JObject, sys};

use super::{
    android::{clear, env},
    platform,
};

const RESULT_SUCCESS: c_int = 0;
const RESULT_BAD_PARAMETER: c_int = -1;
const RESULT_JNI_EXCEPTION: c_int = -2;
const FORMAT_RGBA_8888: i32 = 1;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AndroidBitmap_getInfo" => get_info as *const () as usize,
        b"AndroidBitmap_lockPixels" => lock as *const () as usize,
        b"AndroidBitmap_unlockPixels" => unlock as *const () as usize,
        _ => return None,
    })
}

/// `AndroidBitmapInfo`.
#[repr(C)]
struct Info {
    width: u32,
    height: u32,
    stride: u32,
    format: i32,
    flags: u32,
}

/// A bitmap's dimensions and NDK format.
fn info(env: &mut JNIEnv, bitmap: &JObject) -> jni::errors::Result<Info> {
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
    let ordinal = env.call_method(&config, "ordinal", "()I", &[])?.i()?;
    // Bitmap.Config ordinals (ALPHA_8, RGB_565, ARGB_4444, ARGB_8888, RGBA_F16, HARDWARE,
    // RGBA_1010102) to ANDROID_BITMAP_FORMAT_*; HARDWARE is plain ARGB_8888 here.
    let format = [8, 4, 7, FORMAT_RGBA_8888, 9, FORMAT_RGBA_8888, 10]
        .get(ordinal as usize)
        .copied()
        .unwrap_or(0);
    Ok(Info {
        width,
        height,
        stride,
        format,
        flags: opaque as u32, // ANDROID_BITMAP_FLAGS_ALPHA_OPAQUE, else premultiplied
    })
}

/// # Safety
/// JNI calling convention; `out` is null or writable.
unsafe extern "C" fn get_info(
    env: *mut sys::JNIEnv,
    bitmap: sys::jobject,
    out: *mut Info,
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
    match info(&mut env, &bitmap) {
        Ok(i) => {
            if !out.is_null() {
                // SAFETY: per the contract.
                unsafe { *out = i };
            }
            RESULT_SUCCESS
        }
        Err(_) => {
            clear(&mut env);
            RESULT_JNI_EXCEPTION
        }
    }
}

/// The bitmap's info and native pixels (marked changed), after its pending draws.
fn pixels(env: &mut JNIEnv, bitmap: &JObject) -> jni::errors::Result<Option<(Info, *mut u8)>> {
    env.call_method(bitmap, "syncPending", "()V", &[])?;
    let info = info(env, bitmap)?;
    let handle = env.call_method(bitmap, "nativeHandle", "()J", &[])?.j()?;
    let Some((addr, row)) = platform().and_then(|p| (p.bitmap_pixels)(handle)) else {
        return Ok(None);
    };
    if row != info.stride as usize {
        return Ok(None);
    }
    Ok(Some((info, addr)))
}

/// Swaps bytes 0 and 2 of every pixel of a 32-bit `width` x `height` image: BGRA and RGBA
/// into each other.
///
/// # Safety
/// `px` holds `height` rows of `stride` bytes, each with `width` 4-byte pixels.
unsafe fn swap_red_blue(px: *mut u8, width: usize, height: usize, stride: usize) {
    for y in 0..height {
        // SAFETY: per the contract; pixel rows are 4-byte aligned (Skia allocates them so).
        let row =
            unsafe { std::slice::from_raw_parts_mut(px.add(y * stride).cast::<u32>(), width) };
        for p in row {
            let v = *p;
            *p = (v & 0xff00_ff00) | ((v >> 16) & 0xff) | ((v & 0xff) << 16);
        }
    }
}

/// # Safety
/// JNI calling convention; `addr` is null or writable.
unsafe extern "C" fn lock(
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
    match pixels(&mut env, &bitmap) {
        Ok(Some((info, px))) => {
            if info.format == FORMAT_RGBA_8888 {
                // SAFETY: the bitmap's own N32 pixels, `stride` bytes per row.
                unsafe {
                    swap_red_blue(
                        px,
                        info.width as usize,
                        info.height as usize,
                        info.stride as usize,
                    )
                };
            }
            if !addr.is_null() {
                // SAFETY: per the contract.
                unsafe { *addr = px.cast() };
            }
            RESULT_SUCCESS
        }
        Ok(None) => RESULT_BAD_PARAMETER,
        Err(_) => {
            clear(&mut env);
            RESULT_JNI_EXCEPTION
        }
    }
}

/// # Safety
/// JNI calling convention.
unsafe extern "C" fn unlock(env: *mut sys::JNIEnv, bitmap: sys::jobject) -> c_int {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return RESULT_BAD_PARAMETER;
    };
    if bitmap.is_null() {
        return RESULT_BAD_PARAMETER;
    }
    // SAFETY: a live reference from the caller.
    let bitmap = unsafe { JObject::from_raw(bitmap) };
    let result = pixels(&mut env, &bitmap).and_then(|p| {
        if let Some((info, px)) = &p
            && info.format == FORMAT_RGBA_8888
        {
            // SAFETY: as in `lock`.
            unsafe {
                swap_red_blue(
                    *px,
                    info.width as usize,
                    info.height as usize,
                    info.stride as usize,
                )
            };
        }
        env.call_method(&bitmap, "touched", "()V", &[])?;
        Ok(p.is_some())
    });
    match result {
        Ok(true) => RESULT_SUCCESS,
        Ok(false) => RESULT_BAD_PARAMETER,
        Err(_) => {
            clear(&mut env);
            RESULT_JNI_EXCEPTION
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn red_and_blue_swap_in_place() {
        // Two rows of one pixel with an 8-byte stride; bytes B, G, R, A in memory.
        let mut px = [0x4433_2211u32, 0, 0x0403_0201, 0x0909_0909];
        // SAFETY: 2 rows of 8 bytes, 1 pixel each.
        unsafe { swap_red_blue(px.as_mut_ptr().cast(), 1, 2, 8) };
        assert_eq!(px, [0x4411_2233, 0, 0x0401_0203, 0x0909_0909]);
    }
}
