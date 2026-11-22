//! JNI argument marshalling for the GLES bindings: Java arrays (with an offset) and `java.nio`
//! buffers become C pointers, `String`s become modified-UTF-8 C strings.
//!
//! Two phases, because `GetPrimitiveArrayCritical` forbids other JNI calls until release:
//! [`array`] / [`buffer`] read everything they need through JNI (length, buffer position,
//! direct address or backing array) into a [`Mem`] and check sizes; then [`Mem::pin`] pins it
//! for the C call, and dropping the [`Pin`] releases it (copying writes back only for
//! outputs). Buffer element sizes come from the buffer's class (`ByteBuffer`, `IntBuffer`, …);
//! heap buffers use their backing array, read from the JDK's `hb`/`offset` fields.
//!
//! Errors throw the exception AOSP's bindings throw (`IllegalArgumentException`) and return
//! `None`; the caller returns at once.

use std::{
    ffi::{CStr, CString, c_char, c_void},
    sync::OnceLock,
};

use jni::sys::{self, jarray, jclass, jfieldID, jint, jobject};

pub(crate) type Env = *mut sys::JNIEnv;

/// Calls a JNI function through the env's table.
macro_rules! jni_call {
    ($env:expr, $f:ident $(, $a:expr)*) => {
        ((**$env).$f.expect(concat!("JNI ", stringify!($f))))($env $(, $a)*)
    };
}

/// Throws `class(msg)`.
///
/// # Safety
/// `env` is the calling thread's JNIEnv, with no exception pending and no critical pin held.
pub(crate) unsafe fn throw(env: Env, class: &CStr, msg: &str) {
    let msg = CString::new(msg).unwrap_or_default();
    // SAFETY: per the contract; FindClass of a system class.
    unsafe {
        let c = jni_call!(env, FindClass, class.as_ptr());
        if !c.is_null() {
            jni_call!(env, ThrowNew, c, msg.as_ptr());
            jni_call!(env, DeleteLocalRef, c);
        }
    }
}

const IAE: &CStr = c"java/lang/IllegalArgumentException";

/// Memory behind a pointer argument.
enum Src {
    Null,
    Direct(*mut u8),
    /// A primitive array, `offset` bytes in.
    Array {
        array: jarray,
        offset: usize,
    },
}

/// A pointer argument after phase 1: where it is and how many bytes remain.
pub(crate) struct Mem {
    src: Src,
    remaining: i64,
}

/// The `java.nio` classes and fields buffers are read through.
struct Nio {
    position: jfieldID,
    limit: jfieldID,
    /// Typed buffer classes with their element size shift and `hb` / `offset` fields.
    types: [(jclass, u32, jfieldID, jfieldID); 7],
}

// SAFETY: global class references and field ids are valid on every thread.
unsafe impl Send for Nio {}
// SAFETY: as above; never mutated.
unsafe impl Sync for Nio {}

static NIO: OnceLock<Option<Nio>> = OnceLock::new();

/// # Safety
/// `env` is the calling thread's JNIEnv.
unsafe fn nio(env: Env) -> Option<&'static Nio> {
    NIO.get_or_init(|| {
        // SAFETY: lookups of JDK classes and fields that exist in every JDK 21.
        unsafe {
            let field = |c: jclass, name: &CStr, sig: &CStr| {
                let f = jni_call!(env, GetFieldID, c, name.as_ptr(), sig.as_ptr());
                (!f.is_null()).then_some(f)
            };
            let class = |name: &CStr| {
                let local = jni_call!(env, FindClass, name.as_ptr());
                if local.is_null() {
                    return None;
                }
                let global = jni_call!(env, NewGlobalRef, local);
                jni_call!(env, DeleteLocalRef, local);
                Some(global as jclass)
            };
            let typed = |name: &CStr, shift: u32, arr: &CStr| {
                let c = class(name)?;
                Some((c, shift, field(c, c"hb", arr)?, field(c, c"offset", c"I")?))
            };
            let buffer = class(c"java/nio/Buffer")?;
            let made = Nio {
                position: field(buffer, c"position", c"I")?,
                limit: field(buffer, c"limit", c"I")?,
                types: [
                    typed(c"java/nio/ByteBuffer", 0, c"[B")?,
                    typed(c"java/nio/FloatBuffer", 2, c"[F")?,
                    typed(c"java/nio/IntBuffer", 2, c"[I")?,
                    typed(c"java/nio/ShortBuffer", 1, c"[S")?,
                    typed(c"java/nio/CharBuffer", 1, c"[C")?,
                    typed(c"java/nio/LongBuffer", 3, c"[J")?,
                    typed(c"java/nio/DoubleBuffer", 3, c"[D")?,
                ],
            };
            if jni_call!(env, ExceptionCheck) != 0 {
                jni_call!(env, ExceptionClear);
                return None;
            }
            Some(made)
        }
    })
    .as_ref()
}

/// `array[offset..]` of `elem`-byte elements; null passes only with `null_ok`.
///
/// # Safety
/// `env` is the calling thread's JNIEnv; `arr` is null or a primitive array reference.
pub(crate) unsafe fn array(
    env: Env,
    arr: jobject,
    offset: jint,
    elem: u32,
    name: &str,
    null_ok: bool,
) -> Option<Mem> {
    if arr.is_null() {
        if null_ok {
            return Some(Mem {
                src: Src::Null,
                remaining: 0,
            });
        }
        // SAFETY: per the contract.
        unsafe { throw(env, IAE, &format!("{name} == null")) };
        return None;
    }
    if offset < 0 {
        // SAFETY: per the contract.
        unsafe { throw(env, IAE, "offset < 0") };
        return None;
    }
    // SAFETY: per the contract.
    let len = unsafe { jni_call!(env, GetArrayLength, arr) };
    if offset > len {
        // SAFETY: per the contract.
        unsafe { throw(env, IAE, "length - offset < 0") };
        return None;
    }
    Some(Mem {
        src: Src::Array {
            array: arr,
            offset: offset as usize * elem as usize,
        },
        remaining: (len - offset) as i64 * elem as i64,
    })
}

/// The remaining part of a `java.nio` buffer. `direct_only`: the pointer outlives the call
/// (vertex attribute pointers), so heap buffers are refused.
///
/// # Safety
/// `env` is the calling thread's JNIEnv; `buf` is null or a `java.nio.Buffer` reference.
pub(crate) unsafe fn buffer(
    env: Env,
    buf: jobject,
    name: &str,
    null_ok: bool,
    direct_only: bool,
) -> Option<Mem> {
    if buf.is_null() {
        if null_ok {
            return Some(Mem {
                src: Src::Null,
                remaining: 0,
            });
        }
        // SAFETY: per the contract.
        unsafe { throw(env, IAE, &format!("{name} == null")) };
        return None;
    }
    // SAFETY: per the contract.
    let Some(nio) = (unsafe { nio(env) }) else {
        // SAFETY: per the contract.
        unsafe { throw(env, IAE, "java.nio is unavailable") };
        return None;
    };
    // SAFETY: `buf` is a Buffer; the field ids belong to java.nio.Buffer and its subclasses.
    unsafe {
        let pos = jni_call!(env, GetIntField, buf, nio.position);
        let lim = jni_call!(env, GetIntField, buf, nio.limit);
        let Some(&(_, shift, hb, off)) = nio
            .types
            .iter()
            .find(|t| jni_call!(env, IsInstanceOf, buf, t.0) != 0)
        else {
            throw(env, IAE, &format!("{name}: unsupported buffer type"));
            return None;
        };
        let remaining = ((lim - pos) as i64) << shift;
        let addr = jni_call!(env, GetDirectBufferAddress, buf);
        if !addr.is_null() {
            let at = addr.cast::<u8>().add((pos as usize) << shift);
            return Some(Mem {
                src: Src::Direct(at),
                remaining,
            });
        }
        if direct_only {
            throw(env, IAE, "Must use a native order direct Buffer");
            return None;
        }
        let array = jni_call!(env, GetObjectField, buf, hb);
        if array.is_null() {
            // A view (e.g. a heap ByteBuffer's asFloatBuffer) has no array of its own.
            throw(env, IAE, &format!("{name}: buffer has no accessible array"));
            return None;
        }
        let base = jni_call!(env, GetIntField, buf, off);
        Some(Mem {
            src: Src::Array {
                array,
                offset: ((base + pos) as usize) << shift,
            },
            remaining,
        })
    }
}

impl Mem {
    /// Throws `exception` unless `needed` bytes remain (null always passes).
    ///
    /// # Safety
    /// `env` is the calling thread's JNIEnv, with no critical pin held.
    pub(crate) unsafe fn check(&self, env: Env, needed: i64, exception: &CStr) -> bool {
        if matches!(self.src, Src::Null) || self.remaining >= needed {
            return true;
        }
        // SAFETY: per the contract.
        unsafe { throw(env, exception, "remaining() < needed") };
        false
    }

    /// Pins the memory for the call; `write`: the callee writes it.
    ///
    /// # Safety
    /// `env` is the calling thread's JNIEnv; no other JNI calls until the pin drops.
    pub(crate) unsafe fn pin(self, env: Env, write: bool) -> Pin {
        let (array, base, ptr) = match self.src {
            Src::Null => (
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            ),
            Src::Direct(p) => (std::ptr::null_mut(), std::ptr::null_mut(), p.cast()),
            Src::Array { array, offset } => {
                // SAFETY: per the contract; `array` is a live primitive array.
                let base = unsafe {
                    jni_call!(env, GetPrimitiveArrayCritical, array, std::ptr::null_mut())
                };
                let ptr = if base.is_null() {
                    base
                } else {
                    // SAFETY: `offset` is within the array (checked in phase 1).
                    unsafe { base.cast::<u8>().add(offset).cast() }
                };
                (array, base, ptr)
            }
        };
        Pin {
            env,
            array,
            base,
            ptr,
            write,
            scratch: None,
        }
    }

    /// Pins an output the driver fills to a size it alone knows (`glGet*v` with no size rule):
    /// the call writes a scratch copy, and only what fits goes back.
    ///
    /// # Safety
    /// As for [`Mem::pin`].
    pub(crate) unsafe fn pin_scratch(self, env: Env) -> Pin {
        const SCRATCH: usize = 1024;
        let keep = (self.remaining.max(0) as usize).min(SCRATCH);
        // SAFETY: per the contract.
        let mut pin = unsafe { self.pin(env, true) };
        if pin.ptr.is_null() {
            return pin;
        }
        let mut scratch = vec![0u8; SCRATCH].into_boxed_slice();
        // SAFETY: `keep` bytes remain at `ptr` (phase 1).
        unsafe { std::ptr::copy_nonoverlapping(pin.ptr.cast(), scratch.as_mut_ptr(), keep) };
        pin.scratch = Some((scratch, keep));
        pin
    }
}

/// A pinned pointer argument; released (and for outputs, written back) on drop.
pub(crate) struct Pin {
    env: Env,
    array: jarray,
    base: *mut c_void,
    ptr: *mut c_void,
    write: bool,
    scratch: Option<(Box<[u8]>, usize)>,
}

impl Pin {
    pub(crate) fn ptr(&mut self) -> *mut c_void {
        match &mut self.scratch {
            Some((s, _)) => s.as_mut_ptr().cast(),
            None => self.ptr,
        }
    }
}

impl Drop for Pin {
    fn drop(&mut self) {
        if let Some((s, keep)) = &self.scratch {
            // SAFETY: `keep` bytes remain at `ptr`, which is still pinned.
            unsafe { std::ptr::copy_nonoverlapping(s.as_ptr(), self.ptr.cast(), *keep) };
        }
        if !self.base.is_null() {
            let mode = if self.write { 0 } else { sys::JNI_ABORT };
            // SAFETY: releases the pin made in `Mem::pin` on the same thread.
            unsafe {
                jni_call!(
                    self.env,
                    ReleasePrimitiveArrayCritical,
                    self.array,
                    self.base,
                    mode
                )
            };
        }
    }
}

/// A Java string as modified UTF-8, released on drop.
pub(crate) struct Utf {
    env: Env,
    string: jobject,
    chars: *const c_char,
}

impl Utf {
    /// # Safety
    /// `env` is the calling thread's JNIEnv; `s` is null or a String reference.
    pub(crate) unsafe fn new(env: Env, s: jobject, name: &str) -> Option<Utf> {
        if s.is_null() {
            // SAFETY: per the contract.
            unsafe { throw(env, IAE, &format!("{name} == null")) };
            return None;
        }
        // SAFETY: per the contract.
        let chars = unsafe { jni_call!(env, GetStringUTFChars, s, std::ptr::null_mut()) };
        (!chars.is_null()).then_some(Utf {
            env,
            string: s,
            chars,
        })
    }

    pub(crate) fn ptr(&mut self) -> *mut c_void {
        self.chars.cast_mut().cast()
    }
}

impl Drop for Utf {
    fn drop(&mut self) {
        // SAFETY: releases the chars got in `Utf::new` on the same thread.
        unsafe { jni_call!(self.env, ReleaseStringUTFChars, self.string, self.chars) };
    }
}
