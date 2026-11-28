//! Android's direct byte buffers on HotSpot: buffers that are direct and array-backed at once.
//!
//! ART allocates `ByteBuffer.allocateDirect`'s memory as a non-movable `byte[]` (libcore
//! `DirectByteBuffer.MemoryRef`), so `array()` and `GetDirectBufferAddress` see the same bytes:
//! Cronet writes a response into the address on its network thread and Google Maps then copies
//! it out through `array()`. HotSpot has no non-movable arrays, but G1 pins the region of a
//! primitive array held by `GetPrimitiveArrayCritical` (JEP 423, JDK 22): the collector keeps
//! running and evacuates everything else, and a region's pin count may be released from any
//! thread. So `droiduin.runtime.DirectBuffers` (the translator's stand-in for
//! `allocateDirect`) allocates the array, [`pin`]s it for as long as the buffer is reachable,
//! and wraps it in a heap `ByteBuffer` tagged with a zero-length native memory segment at the
//! array's address; slices, duplicates and typed views keep that `segment` field.
//!
//! Native code finds such a buffer through the patched `GetDirectBufferAddress` and
//! `GetDirectBufferCapacity` ([`patch`], installed with the rest of `jni_env`): HotSpot's own
//! answer first, unchanged for real direct buffers; when it has none, a `java.nio.Buffer`
//! whose `segment` is a native segment at a pinned array's address gives that address plus the
//! buffer's offset in the array, and its capacity, as ART's do. Every other buffer (a plain
//! heap buffer, one tagged with an address nothing pinned) still gets null and -1.
//!
//! Pinned arrays are recorded by address ([`PINNED`]), so a tag is trusted only while its array
//! is pinned. The lookup reads fields only (six JNI calls and a read lock; a critical hold to
//! find the array's address cost three times as much). Only G1 may pin across calls: Serial
//! and Parallel block every collection while a critical hold lasts, and ZGC every relocation.
//!
//! Spec references: JNI specification ch. 4 (`GetDirectBufferAddress`,
//! `GetPrimitiveArrayCritical`); JEP 423 "Region Pinning for G1"; libcore
//! `ojluni/src/main/java/java/nio/DirectByteBuffer.java` @ android-15.0.0_r36; JDK 25
//! `java.nio.Buffer` (`address`, `segment`) and `jdk.internal.foreign.NativeMemorySegmentImpl`
//! (`min`).

use std::{
    collections::HashSet,
    ffi::{CStr, c_void},
    ptr,
    sync::{
        LazyLock, OnceLock, RwLock,
        atomic::{AtomicBool, Ordering::Relaxed},
    },
};

use jni::sys::{JNIEnv, JNINativeInterface_, jbyteArray, jclass, jfieldID, jlong, jobject};

/// Addresses of the first elements of the arrays pinned by [`pin`].
static PINNED: LazyLock<RwLock<HashSet<usize>>> = LazyLock::new(RwLock::default);
/// Whether anything was ever pinned: until then the lookup is skipped.
static ANY: AtomicBool = AtomicBool::new(false);

/// The classes (global references) and fields the lookup reads.
struct Ids {
    buffer: jclass,
    native_segment: jclass,
    /// `Buffer.segment`, `Buffer.address` (for a heap buffer, the array's base offset plus the
    /// buffer's byte offset in it), `Buffer.capacity`.
    segment: jfieldID,
    address: jfieldID,
    capacity: jfieldID,
    /// `NativeMemorySegmentImpl.min`: the segment's address.
    min: jfieldID,
    /// `byte[]`'s base offset (`Unsafe.ARRAY_BYTE_BASE_OFFSET`).
    array_base: jlong,
}

// SAFETY: global references and field ids are valid on every thread.
unsafe impl Send for Ids {}
// SAFETY: as above.
unsafe impl Sync for Ids {}

static IDS: OnceLock<Option<Ids>> = OnceLock::new();

type GetAddress = unsafe extern "system" fn(*mut JNIEnv, jobject) -> *mut c_void;
type GetCapacity = unsafe extern "system" fn(*mut JNIEnv, jobject) -> jlong;

/// HotSpot's own functions.
static GET_ADDRESS: OnceLock<GetAddress> = OnceLock::new();
static GET_CAPACITY: OnceLock<GetCapacity> = OnceLock::new();

/// Points `table`'s `GetDirectBufferAddress` and `GetDirectBufferCapacity` at ours.
///
/// # Safety
/// `table` is the JVM's function table, about to be installed.
pub(super) unsafe fn patch(table: &mut JNINativeInterface_) -> Result<(), String> {
    let (Some(address), Some(capacity)) =
        (table.GetDirectBufferAddress, table.GetDirectBufferCapacity)
    else {
        return Err("no GetDirectBufferAddress or GetDirectBufferCapacity".into());
    };
    let _ = GET_ADDRESS.set(address);
    let _ = GET_CAPACITY.set(capacity);
    table.GetDirectBufferAddress = Some(get_direct_buffer_address);
    table.GetDirectBufferCapacity = Some(get_direct_buffer_capacity);
    Ok(())
}

/// Looks up the classes and fields; false if this JDK lacks one (nothing may be pinned then).
///
/// # Safety
/// `env` is the calling thread's env, with no exception pending.
pub(crate) unsafe fn init(env: *mut JNIEnv) -> bool {
    // SAFETY: per the contract.
    IDS.get_or_init(|| unsafe { lookup(env) }).is_some()
}

/// # Safety
/// As [`init`].
unsafe fn lookup(env: *mut JNIEnv) -> Option<Ids> {
    // SAFETY: per the contract; every table entry HotSpot fills is non-null.
    unsafe {
        let f = &**env;
        let class = |name: &CStr| {
            let local = f.FindClass.unwrap_unchecked()(env, name.as_ptr());
            (!local.is_null()).then_some(local)
        };
        let global = |local: jclass| {
            let global = f.NewGlobalRef.unwrap_unchecked()(env, local);
            f.DeleteLocalRef.unwrap_unchecked()(env, local);
            (!global.is_null()).then_some(global)
        };
        let field = |class: jclass, name: &CStr, sig: &CStr| {
            let id = f.GetFieldID.unwrap_unchecked()(env, class, name.as_ptr(), sig.as_ptr());
            (!id.is_null()).then_some(id)
        };
        let ids = (|| {
            let unsafe_class = class(c"sun/misc/Unsafe")?;
            let base_id = f.GetStaticFieldID.unwrap_unchecked()(
                env,
                unsafe_class,
                c"ARRAY_BYTE_BASE_OFFSET".as_ptr(),
                c"I".as_ptr(),
            );
            let array_base = (!base_id.is_null())
                .then(|| f.GetStaticIntField.unwrap_unchecked()(env, unsafe_class, base_id));
            f.DeleteLocalRef.unwrap_unchecked()(env, unsafe_class);
            let buffer = global(class(c"java/nio/Buffer")?)?;
            let native_segment = global(class(c"jdk/internal/foreign/NativeMemorySegmentImpl")?)?;
            Some(Ids {
                buffer,
                native_segment,
                segment: field(buffer, c"segment", c"Ljava/lang/foreign/MemorySegment;")?,
                address: field(buffer, c"address", c"J")?,
                capacity: field(buffer, c"capacity", c"I")?,
                min: field(native_segment, c"min", c"J")?,
                array_base: array_base?.into(),
            })
        })();
        if ids.is_none() {
            f.ExceptionClear.unwrap_unchecked()(env);
        }
        ids
    }
}

/// Pins `array` and returns its first element's address (null if it cannot be pinned).
///
/// # Safety
/// `env` is the calling thread's env; `array` a live `byte[]`; [`init`] succeeded.
pub(crate) unsafe fn pin(env: *mut JNIEnv, array: jbyteArray) -> *mut c_void {
    // SAFETY: per the contract. The hold is released by [`unpin`], from whichever thread.
    let data = unsafe {
        (**env).GetPrimitiveArrayCritical.unwrap_unchecked()(env, array, ptr::null_mut())
    };
    if !data.is_null() {
        PINNED
            .write()
            .unwrap_or_else(|e| e.into_inner())
            .insert(data as usize);
        ANY.store(true, Relaxed);
    }
    data
}

/// Releases [`pin`]'s hold on `array`, whose first element is at `data`.
///
/// # Safety
/// `env` is the calling thread's env; `array` was pinned at `data` and is not used as a
/// buffer any more.
pub(crate) unsafe fn unpin(env: *mut JNIEnv, array: jbyteArray, data: *mut c_void) {
    if !PINNED
        .write()
        .unwrap_or_else(|e| e.into_inner())
        .remove(&(data as usize))
    {
        return;
    }
    // SAFETY: per the contract; mode 0 (HotSpot never copies).
    unsafe { (**env).ReleasePrimitiveArrayCritical.unwrap_unchecked()(env, array, data, 0) };
}

/// `GetDirectBufferAddress`: HotSpot's, else a pinned buffer's (see the module docs).
unsafe extern "system" fn get_direct_buffer_address(env: *mut JNIEnv, buf: jobject) -> *mut c_void {
    // SAFETY: installed only after GET_ADDRESS was set.
    let orig = unsafe { *GET_ADDRESS.get().unwrap_unchecked() };
    // SAFETY: the caller's arguments, passed on unchanged.
    let addr = unsafe { orig(env, buf) };
    if !addr.is_null() || buf.is_null() || !ANY.load(Relaxed) {
        return addr;
    }
    // SAFETY: `env` is the calling thread's env and `buf` a live reference.
    unsafe { pinned(env, buf) }.map_or(addr, |(p, _)| p)
}

/// `GetDirectBufferCapacity`: HotSpot's, else a pinned buffer's (see the module docs).
unsafe extern "system" fn get_direct_buffer_capacity(env: *mut JNIEnv, buf: jobject) -> jlong {
    // SAFETY: installed only after GET_CAPACITY was set.
    let orig = unsafe { *GET_CAPACITY.get().unwrap_unchecked() };
    // SAFETY: the caller's arguments, passed on unchanged.
    let cap = unsafe { orig(env, buf) };
    if cap != -1 || buf.is_null() || !ANY.load(Relaxed) {
        return cap;
    }
    // SAFETY: `env` is the calling thread's env and `buf` a live reference.
    unsafe { pinned(env, buf) }.map_or(cap, |(_, c)| c)
}

/// The address and capacity of `buf` if it is a buffer over a pinned array.
///
/// # Safety
/// `env` is the calling thread's env; `buf` a live, non-null reference.
unsafe fn pinned(env: *mut JNIEnv, buf: jobject) -> Option<(*mut c_void, jlong)> {
    let ids = IDS.get()?.as_ref()?;
    // SAFETY: per the contract; field ids are read only from instances of their classes; the
    // local reference made here is deleted.
    unsafe {
        let f = &**env;
        if f.ExceptionCheck.unwrap_unchecked()(env) != 0
            || f.IsInstanceOf.unwrap_unchecked()(env, buf, ids.buffer) == 0
        {
            return None;
        }
        let segment = f.GetObjectField.unwrap_unchecked()(env, buf, ids.segment);
        if segment.is_null() {
            return None;
        }
        let data = (f.IsInstanceOf.unwrap_unchecked()(env, segment, ids.native_segment) != 0)
            .then(|| f.GetLongField.unwrap_unchecked()(env, segment, ids.min) as usize);
        f.DeleteLocalRef.unwrap_unchecked()(env, segment);
        let data = data.filter(|d| PINNED.read().unwrap_or_else(|e| e.into_inner()).contains(d))?;
        let at = f.GetLongField.unwrap_unchecked()(env, buf, ids.address) - ids.array_base;
        let capacity = f.GetIntField.unwrap_unchecked()(env, buf, ids.capacity);
        Some((
            (data as *mut u8).offset(at as isize).cast(),
            capacity.into(),
        ))
    }
}
