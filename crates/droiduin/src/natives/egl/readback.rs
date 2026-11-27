//! SurfaceTexture consumers of GL frames: each swap of a texture's window surface reads
//! the frame back to the CPU ([`read_back`]) and tells the SurfaceTexture
//! ([`notify_frame`]). See the parent module.
//!
//! The read back asks for BGRA (`GL_EXT_read_format_bgra`; Mesa has it), so the only CPU
//! pass left is the row flip, done with row copies; a driver that refuses BGRA gets RGBA and
//! an extra swizzle pass. Encoder input Surfaces pay this once per frame.

use std::{
    cell::RefCell,
    ffi::{CStr, c_void},
    sync::{
        Arc, LazyLock, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};

use jni::{JNIEnv, objects::JClass, sys::jlong};

use super::display::proc_address;
use crate::display::Subsurface;

// GL enums for the read back.
const GL_RGBA: u32 = 0x1908;
const GL_BGRA_EXT: u32 = 0x80E1;
const GL_UNSIGNED_BYTE: u32 = 0x1401;
const GL_FRAMEBUFFER: u32 = 0x8D40;
const GL_READ_FRAMEBUFFER: u32 = 0x8CA8;
const GL_FRAMEBUFFER_BINDING: u32 = 0x8CA6;
const GL_READ_FRAMEBUFFER_BINDING: u32 = 0x8CAA;
const GL_PIXEL_PACK_BUFFER: u32 = 0x88EB;
const GL_PIXEL_PACK_BUFFER_BINDING: u32 = 0x88ED;
const GL_PACK_ALIGNMENT: u32 = 0x0D05;
const GL_PACK_ROW_LENGTH: u32 = 0x0D02;
const GL_NO_ERROR: u32 = 0;

/// The GL entry points the read back uses, from `eglGetProcAddress`.
struct ReadFns {
    get_error: unsafe extern "C" fn() -> u32,
    get_integerv: unsafe extern "C" fn(u32, *mut i32),
    bind_framebuffer: unsafe extern "C" fn(u32, u32),
    bind_buffer: unsafe extern "C" fn(u32, u32),
    pixel_storei: unsafe extern "C" fn(u32, i32),
    read_pixels: unsafe extern "C" fn(i32, i32, i32, i32, u32, u32, *mut c_void),
}

/// The driver refused a BGRA read once; RGBA from then on.
static NO_BGRA: AtomicBool = AtomicBool::new(false);

static READ_FNS: LazyLock<Option<ReadFns>> = LazyLock::new(|| {
    fn get<F: Copy>(name: &CStr) -> Option<F> {
        let ptr = proc_address(name);
        // SAFETY: `F` is the C signature of `name` (see the uses below).
        (!ptr.is_null()).then(|| unsafe { std::mem::transmute_copy::<*mut c_void, F>(&ptr) })
    }
    Some(ReadFns {
        get_error: get(c"glGetError")?,
        get_integerv: get(c"glGetIntegerv")?,
        bind_framebuffer: get(c"glBindFramebuffer")?,
        bind_buffer: get(c"glBindBuffer")?,
        pixel_storei: get(c"glPixelStorei")?,
        read_pixels: get(c"glReadPixels")?,
    })
});

/// Reads the current context's default framebuffer (`w` x `h`) into `buf` as BGRA rows, top
/// first, leaving the app's framebuffer and pack state as they were. False if GL is missing.
pub(super) fn read_back(buf: &mut [u8], w: usize, h: usize) -> bool {
    let Some(gl) = READ_FNS.as_ref() else {
        return false;
    };
    if buf.len() < w * h * 4 {
        return false;
    }
    let bgra;
    // SAFETY: GL calls on the calling thread's current context (the swap's), with
    // `w * h * 4` bytes of room checked above.
    unsafe {
        // GLES 3 has a separate read binding and pack buffers; GLES 2 rejects the query.
        let mut read_fbo = 0;
        while (gl.get_error)() != GL_NO_ERROR {}
        (gl.get_integerv)(GL_READ_FRAMEBUFFER_BINDING, &mut read_fbo);
        let es3 = (gl.get_error)() == GL_NO_ERROR;
        let (mut pack_buffer, mut row_length, mut alignment) = (0, 0, 4);
        (gl.get_integerv)(GL_PACK_ALIGNMENT, &mut alignment);
        (gl.pixel_storei)(GL_PACK_ALIGNMENT, 4);
        if es3 {
            (gl.get_integerv)(GL_PIXEL_PACK_BUFFER_BINDING, &mut pack_buffer);
            (gl.get_integerv)(GL_PACK_ROW_LENGTH, &mut row_length);
            (gl.bind_buffer)(GL_PIXEL_PACK_BUFFER, 0);
            (gl.pixel_storei)(GL_PACK_ROW_LENGTH, 0);
            (gl.bind_framebuffer)(GL_READ_FRAMEBUFFER, 0);
        } else {
            (gl.get_integerv)(GL_FRAMEBUFFER_BINDING, &mut read_fbo);
            (gl.bind_framebuffer)(GL_FRAMEBUFFER, 0);
        }
        let dst = buf.as_mut_ptr().cast();
        let read = |format| {
            (gl.read_pixels)(0, 0, w as i32, h as i32, format, GL_UNSIGNED_BYTE, dst);
            (gl.get_error)() == GL_NO_ERROR
        };
        bgra = !NO_BGRA.load(Ordering::Relaxed) && read(GL_BGRA_EXT);
        if !bgra {
            NO_BGRA.store(true, Ordering::Relaxed);
            read(GL_RGBA);
        }
        if es3 {
            (gl.bind_framebuffer)(GL_READ_FRAMEBUFFER, read_fbo as u32);
            (gl.bind_buffer)(GL_PIXEL_PACK_BUFFER, pack_buffer as u32);
            (gl.pixel_storei)(GL_PACK_ROW_LENGTH, row_length);
        } else {
            (gl.bind_framebuffer)(GL_FRAMEBUFFER, read_fbo as u32);
        }
        (gl.pixel_storei)(GL_PACK_ALIGNMENT, alignment);
    }
    flip_rows(&mut buf[..w * h * 4], w * 4, !bgra);
    true
}

/// GL's bottom-up rows to top-down, in place, swapping R and B with `swizzle` (RGBA reads).
/// Row copies through a per-thread row buffer: memcpy speed in every build.
fn flip_rows(buf: &mut [u8], row: usize, swizzle: bool) {
    thread_local! {
        static ROW: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
    }
    if swizzle {
        for px in buf.as_chunks_mut::<4>().0 {
            px.swap(0, 2);
        }
    }
    ROW.with_borrow_mut(|tmp| {
        tmp.resize(row, 0);
        let rows = buf.len() / row;
        for y in 0..rows / 2 {
            let (top, bottom) = buf.split_at_mut((rows - 1 - y) * row);
            let a = &mut top[y * row..(y + 1) * row];
            let b = &mut bottom[..row];
            tmp.copy_from_slice(a);
            a.copy_from_slice(b);
            b.copy_from_slice(tmp);
        }
    });
}

/// `android.graphics.SurfaceTexture.onNativeFrame(long)`, resolved once.
static ON_FRAME: OnceLock<Option<(jni::objects::GlobalRef, jni::objects::JStaticMethodID)>> =
    OnceLock::new();

/// Tells the SurfaceTexture of `sub` that a frame is ready (from the producing thread).
pub(in crate::natives) fn notify_frame(env: &mut JNIEnv, sub: &Arc<Subsurface>) {
    let target = ON_FRAME.get_or_init(|| {
        let class = env.find_class("android/graphics/SurfaceTexture").ok()?;
        let method = env
            .get_static_method_id(&class, "onNativeFrame", "(J)V")
            .ok()?;
        Some((env.new_global_ref(class).ok()?, method))
    });
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
    }
    let Some((class, method)) = target else {
        return;
    };
    let handle = jni::sys::jvalue {
        j: Arc::as_ptr(sub) as jlong,
    };
    let class: &JClass = class.as_obj().into();
    // SAFETY: `method` is `onNativeFrame(J)V` of `class`, called with one long.
    let _ = unsafe {
        env.call_static_method_unchecked(
            class,
            *method,
            jni::signature::ReturnType::Primitive(jni::signature::Primitive::Void),
            &[handle],
        )
    };
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn read_back_flips_and_swizzles() {
        // Two rows of two RGBA pixels, bottom row first.
        let mut buf = vec![1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16];
        flip_rows(&mut buf, 8, true);
        assert_eq!(buf, [11, 10, 9, 12, 15, 14, 13, 16, 3, 2, 1, 4, 7, 6, 5, 8]);
        let mut odd = vec![1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];
        flip_rows(&mut odd, 4, false);
        assert_eq!(odd, [9, 10, 11, 12, 5, 6, 7, 8, 1, 2, 3, 4]);
    }
}
