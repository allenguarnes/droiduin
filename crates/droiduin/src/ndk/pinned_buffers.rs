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
//! Native code also asks the buffer itself: Conscrypt's `getDirectBufferAddress` returns 0
//! unless `CallBooleanMethod(buffer, Buffer.isDirect)` is true, and HotSpot's heap buffers say
//! false. So `isDirect()Z` is answered as ART's for every buffer with such a tag (the
//! translator does it for app bytecode, `DirectBuffers.isDirect`): `GetMethodID` gives
//! `java.nio.Buffer.isDirect`'s id for `isDirect()Z` of any buffer class (one id, whichever
//! class native code looked it up on: `Buffer`, `ByteBuffer`, its `GetObjectClass`), and
//! `CallBooleanMethod`, `...V` and `...A` take that id to [`is_direct`] (true for a buffer
//! with a native segment tag, field reads only and no lock; else HotSpot's call).
//! `CallBooleanMethod` is variadic, so a trampoline compares the id and jumps on to HotSpot's
//! with the caller's registers and stack untouched: every other method costs one compare.
//! `CallNonvirtualBooleanMethod` of the abstract `Buffer.isDirect` would throw
//! `AbstractMethodError`; nothing calls `isDirect` nonvirtually.
//!
//! Pinned arrays are recorded by address ([`PINNED`]), so a tag is trusted only while its array
//! is pinned. The lookup reads fields only (six JNI calls and a read lock; a critical hold to
//! find the array's address cost three times as much). Only G1 may pin across calls: Serial
//! and Parallel block every collection while a critical hold lasts, and ZGC every relocation.
//!
//! Spec references: JNI specification ch. 4 (`GetDirectBufferAddress`,
//! `GetPrimitiveArrayCritical`, `GetMethodID`, `Call<type>Method`); Conscrypt
//! `common/src/jni/main/cpp/conscrypt/jniutil.cc` (`isDirectByteBufferImpl`); JEP 423
//! "Region Pinning for G1"; libcore
//! `ojluni/src/main/java/java/nio/DirectByteBuffer.java` @ android-15.0.0_r36; JDK 25
//! `java.nio.Buffer` (`address`, `segment`) and `jdk.internal.foreign.NativeMemorySegmentImpl`
//! (`min`).

use std::{
    collections::HashSet,
    ffi::{CStr, c_char, c_void},
    ptr,
    sync::{
        LazyLock, OnceLock, RwLock,
        atomic::{AtomicBool, AtomicUsize, Ordering::Relaxed},
    },
};

use jni::sys::{
    JNIEnv, JNINativeInterface_, jboolean, jbyteArray, jclass, jfieldID, jlong, jmethodID, jobject,
    jvalue, va_list,
};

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
type GetMethodId =
    unsafe extern "system" fn(*mut JNIEnv, jclass, *const c_char, *const c_char) -> jmethodID;
type CallBooleanV = unsafe extern "system" fn(*mut JNIEnv, jobject, jmethodID, va_list) -> jboolean;
type CallBooleanA =
    unsafe extern "system" fn(*mut JNIEnv, jobject, jmethodID, *const jvalue) -> jboolean;
type CallBoolean = unsafe extern "C" fn(*mut JNIEnv, jobject, jmethodID, ...) -> jboolean;

/// HotSpot's own functions.
static GET_ADDRESS: OnceLock<GetAddress> = OnceLock::new();
static GET_CAPACITY: OnceLock<GetCapacity> = OnceLock::new();
static GET_METHOD_ID: OnceLock<GetMethodId> = OnceLock::new();
static CALL_BOOLEAN_V: OnceLock<CallBooleanV> = OnceLock::new();
static CALL_BOOLEAN_A: OnceLock<CallBooleanA> = OnceLock::new();
/// HotSpot's `CallBooleanMethod`, which [`call_boolean_method`] jumps to.
static CALL_BOOLEAN: AtomicUsize = AtomicUsize::new(0);

/// `java.nio.Buffer` (a global reference) and its `isDirect()Z`, looked up by the first
/// `GetMethodID` of an `isDirect()Z`; `None` if that failed.
static BUFFER_IS_DIRECT: OnceLock<Option<(usize, usize)>> = OnceLock::new();
/// `Buffer.isDirect`'s method id once [`BUFFER_IS_DIRECT`] has it, else 0: what
/// [`call_boolean_method`] compares with.
static IS_DIRECT: AtomicUsize = AtomicUsize::new(0);

/// Points `table`'s `GetDirectBufferAddress`, `GetDirectBufferCapacity`, `GetMethodID` and
/// `CallBooleanMethod`, `...V`, `...A` at ours.
///
/// # Safety
/// `table` is the JVM's function table, about to be installed.
pub(super) unsafe fn patch(table: &mut JNINativeInterface_) -> Result<(), String> {
    let (Some(address), Some(capacity), Some(method), Some(call), Some(call_v), Some(call_a)) = (
        table.GetDirectBufferAddress,
        table.GetDirectBufferCapacity,
        table.GetMethodID,
        table.CallBooleanMethod,
        table.CallBooleanMethodV,
        table.CallBooleanMethodA,
    ) else {
        return Err("no direct buffer, GetMethodID or CallBooleanMethod functions".into());
    };
    let _ = GET_ADDRESS.set(address);
    let _ = GET_CAPACITY.set(capacity);
    let _ = GET_METHOD_ID.set(method);
    let _ = CALL_BOOLEAN_V.set(call_v);
    let _ = CALL_BOOLEAN_A.set(call_a);
    CALL_BOOLEAN.store(call as usize, Relaxed);
    table.GetDirectBufferAddress = Some(get_direct_buffer_address);
    table.GetDirectBufferCapacity = Some(get_direct_buffer_capacity);
    table.GetMethodID = Some(get_method_id);
    // SAFETY: the trampoline takes the variadic call's registers and stack as they are and
    // jumps on with them (see [`call_boolean_method`]).
    table.CallBooleanMethod = Some(unsafe {
        std::mem::transmute::<
            unsafe extern "C" fn(*mut JNIEnv, jobject, jmethodID) -> jboolean,
            CallBoolean,
        >(call_boolean_method)
    });
    table.CallBooleanMethodV = Some(call_boolean_method_v);
    table.CallBooleanMethodA = Some(call_boolean_method_a);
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

/// `GetMethodID`: HotSpot's; `Buffer.isDirect`'s id for a buffer class's `isDirect()Z`.
unsafe extern "system" fn get_method_id(
    env: *mut JNIEnv,
    class: jclass,
    name: *const c_char,
    sig: *const c_char,
) -> jmethodID {
    // SAFETY: installed only after GET_METHOD_ID was set.
    let orig = unsafe { *GET_METHOD_ID.get().unwrap_unchecked() };
    // SAFETY: the caller's arguments, passed on unchanged.
    let id = unsafe { orig(env, class, name, sig) };
    // SAFETY: a found method's name and descriptor are NUL-terminated modified UTF-8.
    if id.is_null()
        || unsafe { CStr::from_ptr(name) } != c"isDirect"
        || unsafe { CStr::from_ptr(sig) } != c"()Z"
    {
        return id;
    }
    // SAFETY: `env` is the calling thread's env, with no exception pending (the lookup
    // succeeded); `class` the caller's live class.
    unsafe {
        let Some((buffer, canonical)) =
            *BUFFER_IS_DIRECT.get_or_init(|| buffer_is_direct(env, orig))
        else {
            return id;
        };
        let f = &**env;
        if f.IsAssignableFrom.unwrap_unchecked()(env, class, buffer as jclass) != 0 {
            canonical as jmethodID
        } else {
            id
        }
    }
}

/// Looks up `java.nio.Buffer` and its `isDirect()Z` with HotSpot's `GetMethodID` (`orig`),
/// and publishes the id in [`IS_DIRECT`].
///
/// # Safety
/// `env` is the calling thread's env, with no exception pending.
unsafe fn buffer_is_direct(env: *mut JNIEnv, orig: GetMethodId) -> Option<(usize, usize)> {
    // SAFETY: per the contract; every table entry HotSpot fills is non-null.
    unsafe {
        let f = &**env;
        let local = f.FindClass.unwrap_unchecked()(env, c"java/nio/Buffer".as_ptr());
        if local.is_null() {
            f.ExceptionClear.unwrap_unchecked()(env);
            return None;
        }
        let buffer = f.NewGlobalRef.unwrap_unchecked()(env, local);
        f.DeleteLocalRef.unwrap_unchecked()(env, local);
        if buffer.is_null() {
            return None;
        }
        let id = orig(env, buffer, c"isDirect".as_ptr(), c"()Z".as_ptr());
        if id.is_null() {
            f.ExceptionClear.unwrap_unchecked()(env);
            return None;
        }
        IS_DIRECT.store(id as usize, Relaxed);
        Some((buffer as usize, id as usize))
    }
}

/// `CallBooleanMethod`: [`is_direct`] for [`IS_DIRECT`], else HotSpot's with the caller's
/// arguments as they are (a tail jump: the varargs stay in their registers and on the stack).
#[unsafe(naked)]
unsafe extern "C" fn call_boolean_method(
    env: *mut JNIEnv,
    obj: jobject,
    method: jmethodID,
) -> jboolean {
    // x86_64 keeps al (the count of vector registers); aarch64's x16 carries no argument.
    #[cfg(target_arch = "x86_64")]
    std::arch::naked_asm!(
        "cmp rdx, [rip + {id}]",
        "je {is_direct}",
        "jmp qword ptr [rip + {orig}]",
        id = sym IS_DIRECT,
        orig = sym CALL_BOOLEAN,
        is_direct = sym is_direct,
    );
    #[cfg(target_arch = "aarch64")]
    std::arch::naked_asm!(
        "adrp x16, {id}",
        "ldr x16, [x16, :lo12:{id}]",
        "cmp x2, x16",
        "b.ne 2f",
        "b {is_direct}",
        "2:",
        "adrp x16, {orig}",
        "ldr x16, [x16, :lo12:{orig}]",
        "br x16",
        id = sym IS_DIRECT,
        orig = sym CALL_BOOLEAN,
        is_direct = sym is_direct,
    );
}

/// `CallBooleanMethodV`: [`is_direct`] for [`IS_DIRECT`], else HotSpot's.
unsafe extern "system" fn call_boolean_method_v(
    env: *mut JNIEnv,
    obj: jobject,
    method: jmethodID,
    args: va_list,
) -> jboolean {
    if method as usize == IS_DIRECT.load(Relaxed) {
        // SAFETY: the caller's arguments; `isDirect` takes none.
        return unsafe { is_direct(env, obj, method) };
    }
    // SAFETY: installed only after CALL_BOOLEAN_V was set; the caller's arguments.
    unsafe { CALL_BOOLEAN_V.get().unwrap_unchecked()(env, obj, method, args) }
}

/// `CallBooleanMethodA`: [`is_direct`] for [`IS_DIRECT`], else HotSpot's.
unsafe extern "system" fn call_boolean_method_a(
    env: *mut JNIEnv,
    obj: jobject,
    method: jmethodID,
    args: *const jvalue,
) -> jboolean {
    if method as usize == IS_DIRECT.load(Relaxed) {
        // SAFETY: the caller's arguments; `isDirect` takes none.
        return unsafe { is_direct(env, obj, method) };
    }
    // SAFETY: installed only after CALL_BOOLEAN_A was set; the caller's arguments.
    unsafe { CALL_BOOLEAN_A.get().unwrap_unchecked()(env, obj, method, args) }
}

/// `obj.isDirect()` (`method`, `Buffer.isDirect`) as on ART: true for a buffer tagged as
/// `allocateDirect`'s or one derived from it, as `DirectBuffers.isDirect` answers app
/// bytecode (the tag is read first: no call into Java), else HotSpot's answer.
///
/// # Safety
/// `env` is the calling thread's env; `obj` and `method` a `Call<type>Method`'s.
unsafe extern "C" fn is_direct(env: *mut JNIEnv, obj: jobject, method: jmethodID) -> jboolean {
    // SAFETY: `env` is the calling thread's env and `obj` a live, non-null reference.
    if !obj.is_null() && ANY.load(Relaxed) && unsafe { tag(env, obj) }.is_some() {
        return 1;
    }
    // SAFETY: installed only after CALL_BOOLEAN_A was set; `isDirect` takes no arguments.
    unsafe { CALL_BOOLEAN_A.get().unwrap_unchecked()(env, obj, method, ptr::null()) }
}

/// The address `buf`'s native segment tag holds, if it is a `java.nio.Buffer` with one.
///
/// # Safety
/// `env` is the calling thread's env; `buf` a live, non-null reference.
unsafe fn tag(env: *mut JNIEnv, buf: jobject) -> Option<usize> {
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
        data
    }
}

/// The address and capacity of `buf` if it is a buffer over a pinned array.
///
/// # Safety
/// `env` is the calling thread's env; `buf` a live, non-null reference.
unsafe fn pinned(env: *mut JNIEnv, buf: jobject) -> Option<(*mut c_void, jlong)> {
    let ids = IDS.get()?.as_ref()?;
    // SAFETY: per the contract; `buf` is a `java.nio.Buffer` once it has a tag.
    unsafe {
        let f = &**env;
        let data = tag(env, buf)
            .filter(|d| PINNED.read().unwrap_or_else(|e| e.into_inner()).contains(d))?;
        let at = f.GetLongField.unwrap_unchecked()(env, buf, ids.address) - ids.array_base;
        let capacity = f.GetIntField.unwrap_unchecked()(env, buf, ids.capacity);
        Some((
            (data as *mut u8).offset(at as isize).cast(),
            capacity.into(),
        ))
    }
}
