//! `AHardwareBuffer_*` (libnativewindow, libandroid) and the natives of
//! `android.hardware.HardwareBuffer`: one buffer object both sides share, in plain memory.
//!
//! There is no gralloc: a buffer is zeroed CPU memory with Android's layout (stride = width;
//! `YCBCR_420_888` as I420: Y, then U, then V, chroma rounded up), reference counted, freed at
//! the last `release`. Color formats (`RGBA_8888`, `RGBX_8888`, `RGB_888`, `RGB_565`,
//! `RGBA_FP16`, `RGBA_1010102`, `R_8`), `BLOB` and `YCBCR_420_888` allocate with any usage
//! but protected content; depth and stencil formats, which only a GPU can use, do not.
//! `lock` hands out the memory itself (the whole buffer: the rect only names what the caller
//! touches), `lockPlanes` the three YUV planes, and `unlock` has nothing to flush. The Java
//! `HardwareBuffer` holds one reference and reaches the bytes as a direct `ByteBuffer`.
//!
//! ponytail: CPU memory only. The host's EGL cannot import it (`eglGetNativeClientBufferANDROID`
//! still fails in [`super::egl`]), so GL pipelines that render into a buffer through an
//! `EGLImage` (Instagram's thumbnail decoder) don't get one. Upgrade path: back buffers with
//! linear dmabufs (GBM) and import them with `EGL_EXT_image_dma_buf_import`.
//!
//! Spec reference: NDK `android/hardware_buffer.h`, `android/hardware_buffer_jni.h` @
//! android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    sync::atomic::{AtomicU32, AtomicU64, Ordering},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject},
    sys::{self, jint, jlong, jobject},
};

use super::android::{clear, env};

/// Android's `BAD_VALUE`.
const BAD_VALUE: c_int = -::libc::EINVAL;
const OK: c_int = 0;

const CLASS: &str = "android/hardware/HardwareBuffer";

// `AHARDWAREBUFFER_FORMAT_*` with CPU layouts.
const RGBA_8888: u32 = 1;
const RGBX_8888: u32 = 2;
const RGB_888: u32 = 3;
const RGB_565: u32 = 4;
const RGBA_FP16: u32 = 0x16;
const BLOB: u32 = 0x21;
const YCBCR_420_888: u32 = 0x23;
const RGBA_1010102: u32 = 0x2b;
const R_8: u32 = 0x38;
const USAGE_PROTECTED_CONTENT: u64 = 1 << 14;

/// `AHardwareBuffer_Desc`.
#[repr(C)]
#[derive(Clone, Copy, Default, Debug, PartialEq)]
struct Desc {
    width: u32,
    height: u32,
    layers: u32,
    format: u32,
    usage: u64,
    stride: u32,
    rfu0: u32,
    rfu1: u64,
}

/// `AHardwareBuffer_Plane`.
#[repr(C)]
struct Plane {
    data: *mut c_void,
    pixel_stride: u32,
    row_stride: u32,
}

/// `AHardwareBuffer_Planes`.
#[repr(C)]
struct Planes {
    count: u32,
    planes: [Plane; 4],
}

/// An `AHardwareBuffer*`.
struct Buffer {
    desc: Desc,
    id: u64,
    refs: AtomicU32,
    /// 16-byte aligned, as SIMD row loops expect.
    data: Box<[u128]>,
}

impl Buffer {
    fn ptr(&self) -> *mut u8 {
        self.data.as_ptr().cast_mut().cast()
    }
}

/// Bytes per pixel of a single-plane format, `None` for `YCBCR_420_888` (planar).
fn pixel_bytes(format: u32) -> Option<Option<u32>> {
    Some(match format {
        RGBA_8888 | RGBX_8888 | RGBA_1010102 => Some(4),
        RGB_888 => Some(3),
        RGB_565 => Some(2),
        RGBA_FP16 => Some(8),
        R_8 | BLOB => Some(1),
        YCBCR_420_888 => None,
        _ => return None,
    })
}

/// The bytes one layer of `desc` takes, if it can be allocated here.
fn layer_bytes(desc: &Desc) -> Option<usize> {
    let (w, h) = (desc.width as usize, desc.height as usize);
    if w == 0
        || h == 0
        || desc.layers == 0
        || desc.usage & USAGE_PROTECTED_CONTENT != 0
        || (desc.format == BLOB && h != 1)
    {
        return None;
    }
    match pixel_bytes(desc.format)? {
        Some(bpp) => w.checked_mul(h)?.checked_mul(bpp as usize),
        None => {
            let chroma = w.div_ceil(2).checked_mul(h.div_ceil(2))?;
            w.checked_mul(h)?.checked_add(chroma * 2)
        }
    }
}

/// A new buffer with one reference, or `None` for a description we can't allocate.
fn new_buffer(desc: &Desc) -> Option<*mut Buffer> {
    // Past 1 GiB something is wrong; Android's allocators fail far earlier.
    let size = layer_bytes(desc)?.checked_mul(desc.layers as usize)?;
    if size > 1 << 30 {
        return None;
    }
    static NEXT_ID: AtomicU64 = AtomicU64::new(1);
    let desc = Desc {
        stride: desc.width,
        rfu0: 0,
        rfu1: 0,
        ..*desc
    };
    Some(Box::into_raw(Box::new(Buffer {
        desc,
        id: NEXT_ID.fetch_add(1, Ordering::Relaxed),
        refs: AtomicU32::new(1),
        data: vec![0u128; size.div_ceil(16)].into_boxed_slice(),
    })))
}

/// # Safety
/// `b` is a live buffer from [`new_buffer`].
unsafe fn acquire_ref(b: *const Buffer) {
    // SAFETY: per the contract.
    unsafe { &*b }.refs.fetch_add(1, Ordering::Relaxed);
}

/// # Safety
/// `b` is a live buffer from [`new_buffer`] whose reference the caller gives up.
unsafe fn release_ref(b: *mut Buffer) {
    // SAFETY: per the contract.
    if unsafe { &*b }.refs.fetch_sub(1, Ordering::AcqRel) == 1 {
        // SAFETY: the last reference: nothing else uses it.
        drop(unsafe { Box::from_raw(b) });
    }
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AHardwareBuffer_allocate" => allocate as *const () as usize,
        b"AHardwareBuffer_isSupported" => is_supported as *const () as usize,
        b"AHardwareBuffer_acquire" => acquire as *const () as usize,
        b"AHardwareBuffer_release" => release as *const () as usize,
        b"AHardwareBuffer_describe" => describe as *const () as usize,
        b"AHardwareBuffer_getId" => get_id as *const () as usize,
        b"AHardwareBuffer_lock" => lock as *const () as usize,
        b"AHardwareBuffer_lockAndGetInfo" => lock_and_get_info as *const () as usize,
        b"AHardwareBuffer_lockPlanes" => lock_planes as *const () as usize,
        b"AHardwareBuffer_unlock" => unlock as *const () as usize,
        b"AHardwareBuffer_fromHardwareBuffer" => from_hardware_buffer as *const () as usize,
        b"AHardwareBuffer_toHardwareBuffer" => to_hardware_buffer as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `desc` is null or readable, `out` null or writable.
unsafe extern "C" fn allocate(desc: *const Desc, out: *mut *mut Buffer) -> c_int {
    if desc.is_null() || out.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    let b = new_buffer(unsafe { &*desc });
    // SAFETY: per the contract.
    unsafe { *out = b.unwrap_or(std::ptr::null_mut()) };
    if b.is_some() { OK } else { BAD_VALUE }
}

/// # Safety
/// `desc` is null or readable.
unsafe extern "C" fn is_supported(desc: *const Desc) -> c_int {
    // SAFETY: per the contract.
    (!desc.is_null() && layer_bytes(unsafe { &*desc }).is_some()) as c_int
}

/// # Safety
/// `b` is null or a live buffer.
unsafe extern "C" fn acquire(b: *mut Buffer) {
    if !b.is_null() {
        // SAFETY: per the contract.
        unsafe { acquire_ref(b) };
    }
}

/// # Safety
/// `b` is null or a live buffer whose reference the caller gives up.
unsafe extern "C" fn release(b: *mut Buffer) {
    if !b.is_null() {
        // SAFETY: per the contract.
        unsafe { release_ref(b) };
    }
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn describe(b: *const Buffer, out: *mut Desc) {
    if !b.is_null() && !out.is_null() {
        // SAFETY: per the contract.
        unsafe { *out = (*b).desc };
    }
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn get_id(b: *const Buffer, out: *mut u64) -> c_int {
    if b.is_null() || out.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    unsafe { *out = (*b).id };
    OK
}

/// Takes ownership of an acquire fence: there is no GPU work to wait for here.
fn drop_fence(fence: i32) {
    if fence >= 0 {
        // SAFETY: the caller handed us the descriptor.
        unsafe { libc::close(fence) };
    }
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn lock(
    b: *mut Buffer,
    _usage: u64,
    fence: i32,
    _rect: *const c_void,
    out: *mut *mut c_void,
) -> c_int {
    drop_fence(fence);
    // SAFETY: per the contract.
    if b.is_null() || out.is_null() || unsafe { (*b).desc.format } == YCBCR_420_888 {
        // Android too refuses `lock` on a multi-plane buffer: that's `lockPlanes`.
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    unsafe { *out = (*b).ptr().cast() };
    OK
}

/// # Safety
/// As [`lock`]; `bpp` and `stride` are null or writable.
unsafe extern "C" fn lock_and_get_info(
    b: *mut Buffer,
    usage: u64,
    fence: i32,
    rect: *const c_void,
    out: *mut *mut c_void,
    bpp: *mut i32,
    stride: *mut i32,
) -> c_int {
    // SAFETY: per the contract.
    let r = unsafe { lock(b, usage, fence, rect, out) };
    if r == OK {
        // SAFETY: `lock` succeeded, so `b` is live and single-plane.
        let desc = unsafe { (*b).desc };
        let pb = pixel_bytes(desc.format).flatten().unwrap_or(1);
        if !bpp.is_null() {
            // SAFETY: per the contract.
            unsafe { *bpp = pb as i32 };
        }
        if !stride.is_null() {
            // SAFETY: per the contract.
            unsafe { *stride = (desc.stride * pb) as i32 };
        }
    }
    r
}

/// # Safety
/// `b` is null or a live buffer; `out` null or writable.
unsafe extern "C" fn lock_planes(
    b: *mut Buffer,
    _usage: u64,
    fence: i32,
    _rect: *const c_void,
    out: *mut Planes,
) -> c_int {
    drop_fence(fence);
    if b.is_null() || out.is_null() {
        return BAD_VALUE;
    }
    // SAFETY: per the contract.
    let b = unsafe { &*b };
    let d = b.desc;
    let plane = |at: usize, pixel_stride: u32, row_stride: u32| Plane {
        // SAFETY: `at` is within the buffer (see `layer_bytes`).
        data: unsafe { b.ptr().add(at) }.cast(),
        pixel_stride,
        row_stride,
    };
    let none = || Plane {
        data: std::ptr::null_mut(),
        pixel_stride: 0,
        row_stride: 0,
    };
    let planes = match pixel_bytes(d.format).flatten() {
        Some(bpp) => Planes {
            count: 1,
            planes: [plane(0, bpp, d.stride * bpp), none(), none(), none()],
        },
        None => {
            let (w, h) = (d.width as usize, d.height as usize);
            let cw = w.div_ceil(2);
            let u = w * h;
            let v = u + cw * h.div_ceil(2);
            Planes {
                count: 3,
                planes: [
                    plane(0, 1, d.stride),
                    plane(u, 1, cw as u32),
                    plane(v, 1, cw as u32),
                    none(),
                ],
            }
        }
    };
    // SAFETY: per the contract.
    unsafe { *out = planes };
    OK
}

/// # Safety
/// `fence` is null or writable.
unsafe extern "C" fn unlock(b: *mut Buffer, fence: *mut i32) -> c_int {
    if b.is_null() {
        return BAD_VALUE;
    }
    if !fence.is_null() {
        // SAFETY: per the contract.
        unsafe { *fence = -1 };
    }
    OK
}

/// The `HardwareBuffer`'s buffer, not acquired (as Android's); null for null or a closed one.
///
/// # Safety
/// JNI calling convention.
unsafe extern "C" fn from_hardware_buffer(env: *mut sys::JNIEnv, obj: jobject) -> *mut Buffer {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return std::ptr::null_mut();
    };
    if obj.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: a live reference from the caller.
    let obj = unsafe { JObject::from_raw(obj) };
    match env
        .call_method(&obj, "nativeHandle", "()J", &[])
        .and_then(|v| v.j())
    {
        Ok(h) => h as *mut Buffer,
        Err(_) => {
            clear(&mut env);
            std::ptr::null_mut()
        }
    }
}

/// A new `HardwareBuffer` holding its own reference to `b`.
///
/// # Safety
/// JNI calling convention; `b` is null or a live buffer.
unsafe extern "C" fn to_hardware_buffer(env: *mut sys::JNIEnv, b: *mut Buffer) -> jobject {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return std::ptr::null_mut();
    };
    if b.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: per the contract; the Java object owns this reference.
    unsafe { acquire_ref(b) };
    let made = env.call_static_method(
        CLASS,
        "fromNative",
        "(J)Landroid/hardware/HardwareBuffer;",
        &[(b as jlong).into()],
    );
    match made.and_then(|v| v.l()) {
        Ok(o) => o.into_raw(),
        Err(_) => {
            clear(&mut env);
            // SAFETY: the reference taken above.
            unsafe { release_ref(b) };
            std::ptr::null_mut()
        }
    }
}

// ---- android.hardware.HardwareBuffer natives ----

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let n = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        CLASS,
        &[
            n("nAllocate", "(IIIIJ)J", n_allocate as *mut c_void),
            n("nSupported", "(IIIIJ)Z", n_supported as *mut c_void),
            n("nRelease", "(J)V", n_release as *mut c_void),
            n("nDescribe", "(J[J)V", n_describe as *mut c_void),
            n(
                "nBuffer",
                "(J)Ljava/nio/ByteBuffer;",
                n_buffer as *mut c_void,
            ),
        ],
    )
}

fn java_desc(width: jint, height: jint, format: jint, layers: jint, usage: jlong) -> Desc {
    Desc {
        width: width as u32,
        height: height as u32,
        layers: layers as u32,
        format: format as u32,
        usage: usage as u64,
        ..Desc::default()
    }
}

extern "system" fn n_supported(
    _: JNIEnv,
    _: JClass,
    width: jint,
    height: jint,
    format: jint,
    layers: jint,
    usage: jlong,
) -> jni::sys::jboolean {
    layer_bytes(&java_desc(width, height, format, layers, usage)).is_some() as jni::sys::jboolean
}

/// A new buffer (one reference), 0 when the description can't be allocated.
extern "system" fn n_allocate(
    _: JNIEnv,
    _: JClass,
    width: jint,
    height: jint,
    format: jint,
    layers: jint,
    usage: jlong,
) -> jlong {
    new_buffer(&java_desc(width, height, format, layers, usage)).map_or(0, |b| b as jlong)
}

extern "system" fn n_release(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: the Java object's own reference, given up once.
    unsafe { release(handle as *mut Buffer) };
}

/// out = {width, height, format, layers, usage, id}.
extern "system" fn n_describe(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    out: jni::objects::JLongArray,
) {
    // SAFETY: a live buffer the Java object holds a reference to.
    let b = unsafe { &*(handle as *const Buffer) };
    let d = b.desc;
    let v = [
        d.width.into(),
        d.height.into(),
        d.format.into(),
        d.layers.into(),
        d.usage as i64,
        b.id as i64,
    ];
    let _ = env.set_long_array_region(&out, 0, &v);
}

/// The buffer's bytes as a direct `ByteBuffer`, valid while the Java object holds its reference.
extern "system" fn n_buffer(mut env: JNIEnv, _: JClass, handle: jlong) -> jobject {
    // SAFETY: a live buffer the Java object holds a reference to.
    let b = unsafe { &*(handle as *const Buffer) };
    let len = b.data.len() * 16;
    // SAFETY: the allocation outlives the ByteBuffer's use (see above).
    match unsafe { env.new_direct_byte_buffer(b.ptr(), len) } {
        Ok(buf) => buf.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn desc(width: u32, height: u32, format: u32) -> Desc {
        Desc {
            width,
            height,
            layers: 1,
            format,
            usage: 0x300 | 0x33, // GPU sampled + color output, CPU read/write often
            ..Desc::default()
        }
    }

    #[test]
    fn allocates_locks_and_frees() {
        let mut b = std::ptr::null_mut();
        // SAFETY: valid pointers throughout.
        unsafe {
            assert_eq!(allocate(&desc(3, 2, RGBA_8888), &mut b), OK);
            let mut d = Desc::default();
            describe(b, &mut d);
            assert_eq!(
                (d.width, d.height, d.stride, d.format),
                (3, 2, 3, RGBA_8888)
            );
            let (mut px, mut bpp, mut stride) = (std::ptr::null_mut(), 0, 0);
            assert_eq!(
                lock_and_get_info(b, 3, -1, std::ptr::null(), &mut px, &mut bpp, &mut stride),
                OK
            );
            assert_eq!((bpp, stride), (4, 12));
            px.cast::<u8>().add(23).write(7);
            let mut fence = 5;
            assert_eq!(unlock(b, &mut fence), OK);
            assert_eq!(fence, -1);
            acquire(b);
            release(b);
            assert_eq!(
                *(*b).ptr().add(23),
                7,
                "still alive after a balanced acquire"
            );
            release(b);
        }
    }

    #[test]
    fn yuv_has_three_planes_and_no_plain_lock() {
        let mut b = std::ptr::null_mut();
        // SAFETY: valid pointers throughout.
        unsafe {
            assert_eq!(allocate(&desc(5, 3, YCBCR_420_888), &mut b), OK);
            let mut px = std::ptr::null_mut();
            assert_eq!(lock(b, 3, -1, std::ptr::null(), &mut px), BAD_VALUE);
            let mut p: Planes = std::mem::zeroed();
            assert_eq!(lock_planes(b, 3, -1, std::ptr::null(), &mut p), OK);
            assert_eq!(p.count, 3);
            let base = (*b).ptr();
            assert_eq!(p.planes[1].data.cast::<u8>().offset_from(base), 15);
            assert_eq!(p.planes[2].data.cast::<u8>().offset_from(base), 15 + 3 * 2);
            assert_eq!(p.planes[1].row_stride, 3);
            release(b);
        }
    }

    #[test]
    fn refuses_what_needs_a_gpu_or_a_bad_shape() {
        let blob = desc(64, 2, BLOB);
        let depth = desc(4, 4, 0x30); // D_16
        let protected = Desc {
            usage: USAGE_PROTECTED_CONTENT,
            ..desc(4, 4, RGBA_8888)
        };
        for d in [blob, depth, protected, desc(0, 4, RGBA_8888)] {
            // SAFETY: a valid description.
            assert_eq!(unsafe { is_supported(&d) }, 0, "{d:?}");
        }
        // SAFETY: as above.
        assert_eq!(unsafe { is_supported(&desc(64, 1, BLOB)) }, 1);
    }
}
