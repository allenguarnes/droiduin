//! ART names on HotSpot's JNI: native code written for Android looks up members by their
//! ART names, some of which HotSpot's `java.*` classes spell differently (Conscrypt's
//! `JNI_OnLoad` reads `FileDescriptor.descriptor`, which HotSpot calls `fd`, and aborts
//! when the lookup fails). [`FIELDS`] maps those names; [`install`] makes HotSpot's JNI
//! answer them.
//!
//! # Design
//!
//! **One patched function table for every thread, installed through JVMTI.** A JNI env
//! is a per-thread pointer to a pointer to the function table. HotSpot embeds the env in
//! its `JavaThread` and every JNI function recovers the thread from the env's address, so
//! a wrapped env of our own (a copy of the table behind a different pointer) cannot be
//! passed on to unpatched functions, and `Java_*` functions bound with `RegisterNatives`
//! receive HotSpot's env directly anyway. Instead, JVMTI's `GetJNIFunctionTable` /
//! `SetJNIFunctionTable` (no capabilities needed, live phase) copy HotSpot's table and
//! write the patched copy over the one every env points to, at a safepoint. So:
//! - threads: every env, including envs of threads attached later and those that
//!   `JavaVM::GetEnv` / `AttachCurrentThread` return, sees the patched table; there is no
//!   per-thread state and the real `JavaVM` is passed through unchanged;
//! - cost: unpatched calls are HotSpot's own function pointers (zero overhead); a patched
//!   call makes one extra direct call to the original and a null check, with no lock or
//!   allocation; the name table is searched only after HotSpot's lookup failed.
//!
//! The table is process-wide, so it also serves the JVM's and our own natives. It only
//! acts where HotSpot's lookup already failed, and only for a member of the declared
//! class (or a subclass), so code that already uses HotSpot's names sees no change. When
//! the HotSpot name fails too, the original `NoSuchFieldError` is thrown again.
//!
//! Only `GetFieldID` is patched: every mapped member is an instance field. Members
//! left unmapped on purpose:
//! - `Reference.referent` and `Throwable.backtrace`: same name and type on HotSpot.
//! - `String.count`/`value`: ART stores the length with a compression flag and the
//!   characters inline; HotSpot has `byte[] value` plus `coder`. A mapping would hand out
//!   fields with different meanings, so the lookup fails as before.
//!
//! Spec references: JNI specification ch. 4 (`GetFieldID`); JVMTI specification, "JNI
//! Function Interception" (`GetJNIFunctionTable`, `SetJNIFunctionTable`).

use std::{
    ffi::{CStr, c_char, c_void},
    ptr,
    sync::OnceLock,
};

use jni::sys::{JNINativeInterface_, JavaVM, jclass, jfieldID, jint};

/// An instance field ART and HotSpot name differently.
struct Field {
    /// Declaring class, internal name.
    class: &'static CStr,
    art: &'static [u8],
    /// The field descriptor, the same on both.
    sig: &'static [u8],
    hotspot: &'static CStr,
}

const FIELDS: &[Field] = &[
    // Conscrypt, ConnectBot's mosh client and process launcher.
    Field {
        class: c"java/io/FileDescriptor",
        art: b"descriptor",
        sig: b"I",
        hotspot: c"fd",
    },
    // Native code reading a direct buffer's address (ART caches the effective address).
    Field {
        class: c"java/nio/Buffer",
        art: b"effectiveDirectAddress",
        sig: b"J",
        hotspot: c"address",
    },
];

/// The mapping for an ART field name and descriptor, if any.
fn mapped_field(name: &[u8], sig: &[u8]) -> Option<&'static Field> {
    FIELDS.iter().find(|f| f.art == name && f.sig == sig)
}

type GetFieldId = unsafe extern "system" fn(
    *mut jni::sys::JNIEnv,
    jclass,
    *const c_char,
    *const c_char,
) -> jfieldID;

/// HotSpot's own `GetFieldID`.
static GET_FIELD_ID: OnceLock<GetFieldId> = OnceLock::new();

const JVMTI_VERSION_1_2: jint = 0x3001_0200;
// jvmtiInterface_1 slots: function number (jvmti.h) minus one.
const JVMTI_DEALLOCATE: usize = 46;
const JVMTI_SET_JNI_FUNCTION_TABLE: usize = 119;
const JVMTI_GET_JNI_FUNCTION_TABLE: usize = 120;
const JVMTI_DISPOSE_ENVIRONMENT: usize = 126;

/// Patches the JVM's JNI function table (once per process).
pub(crate) fn install(vm: *mut JavaVM) -> Result<(), String> {
    if GET_FIELD_ID.get().is_some() {
        return Ok(());
    }
    // SAFETY: `vm` is the process's live JavaVM; the JVMTI env and its interface are
    // used per jvmti.h, and the table HotSpot allocates is read, then deallocated.
    unsafe {
        let mut jvmti: *mut c_void = ptr::null_mut();
        let get_env = (**vm).GetEnv.ok_or("no GetEnv")?;
        if get_env(vm, &mut jvmti, JVMTI_VERSION_1_2) != 0 || jvmti.is_null() {
            return Err("JVMTI is not available".into());
        }
        let jvmti = jvmti.cast::<*const *const c_void>();
        let slot = |i: usize| *(*jvmti).add(i);
        let get_table: unsafe extern "system" fn(
            *mut c_void,
            *mut *mut JNINativeInterface_,
        ) -> jint = std::mem::transmute(slot(JVMTI_GET_JNI_FUNCTION_TABLE));
        let set_table: unsafe extern "system" fn(*mut c_void, *const JNINativeInterface_) -> jint =
            std::mem::transmute(slot(JVMTI_SET_JNI_FUNCTION_TABLE));
        let deallocate: unsafe extern "system" fn(*mut c_void, *mut u8) -> jint =
            std::mem::transmute(slot(JVMTI_DEALLOCATE));
        let dispose: unsafe extern "system" fn(*mut c_void) -> jint =
            std::mem::transmute(slot(JVMTI_DISPOSE_ENVIRONMENT));
        let env = jvmti.cast::<c_void>();

        let mut table: *mut JNINativeInterface_ = ptr::null_mut();
        let err = get_table(env, &mut table);
        // The table is patched in HotSpot's own copy, which has the JVM's size:
        // SetJNIFunctionTable copies that many bytes, more than jni-sys's struct holds
        // (JDK 21 added IsVirtualThread), so a copy of ours would hand it garbage.
        let result = if err != 0 || table.is_null() {
            Err(format!("GetJNIFunctionTable failed ({err})"))
        } else {
            let r = match (*table).GetFieldID {
                Some(orig) => {
                    let _ = GET_FIELD_ID.set(orig);
                    (*table).GetFieldID = Some(get_field_id);
                    match set_table(env, table) {
                        0 => Ok(()),
                        e => Err(format!("SetJNIFunctionTable failed ({e})")),
                    }
                }
                None => Err("no GetFieldID".into()),
            };
            deallocate(env, table.cast());
            r
        };
        dispose(env);
        result
    }
}

/// `GetFieldID`: HotSpot's, then the HotSpot name of a mapped ART field.
unsafe extern "system" fn get_field_id(
    env: *mut jni::sys::JNIEnv,
    class: jclass,
    name: *const c_char,
    sig: *const c_char,
) -> jfieldID {
    // SAFETY: installed only after GET_FIELD_ID was set.
    let orig = unsafe { *GET_FIELD_ID.get().unwrap_unchecked() };
    // SAFETY: the caller's arguments, passed on unchanged.
    let id = unsafe { orig(env, class, name, sig) };
    if !id.is_null() || name.is_null() || sig.is_null() {
        return id;
    }
    // SAFETY: JNI passes NUL-terminated modified UTF-8.
    let (n, s) = unsafe { (CStr::from_ptr(name), CStr::from_ptr(sig)) };
    let Some(field) = mapped_field(n.to_bytes(), s.to_bytes()) else {
        return id;
    };
    // SAFETY: `env` is the calling thread's env, with the NoSuchFieldError pending; every
    // function used here may be called once it is cleared.
    unsafe { retry(env, class, field, sig, orig) }
}

/// Looks `field` up by its HotSpot name if `class` is (a subclass of) its declaring class;
/// rethrows the pending error otherwise.
unsafe fn retry(
    env: *mut jni::sys::JNIEnv,
    class: jclass,
    field: &Field,
    sig: *const c_char,
    orig: GetFieldId,
) -> jfieldID {
    // SAFETY: see the caller; every table entry HotSpot fills is non-null.
    unsafe {
        let f = &**env;
        let error = f.ExceptionOccurred.unwrap_unchecked()(env);
        f.ExceptionClear.unwrap_unchecked()(env);
        let declaring = f.FindClass.unwrap_unchecked()(env, field.class.as_ptr());
        let mut id = ptr::null_mut();
        if declaring.is_null() {
            f.ExceptionClear.unwrap_unchecked()(env);
        } else {
            if f.IsAssignableFrom.unwrap_unchecked()(env, class, declaring) != 0 {
                id = orig(env, class, field.hotspot.as_ptr(), sig);
            }
            f.DeleteLocalRef.unwrap_unchecked()(env, declaring);
        }
        if id.is_null() {
            f.ExceptionClear.unwrap_unchecked()(env);
            f.Throw.unwrap_unchecked()(env, error);
        }
        f.DeleteLocalRef.unwrap_unchecked()(env, error);
        id
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_art_only_fields_by_name_and_descriptor() {
        let fd = mapped_field(b"descriptor", b"I").unwrap();
        assert_eq!((fd.class, fd.hotspot), (c"java/io/FileDescriptor", c"fd"));
        let addr = mapped_field(b"effectiveDirectAddress", b"J").unwrap();
        assert_eq!((addr.class, addr.hotspot), (c"java/nio/Buffer", c"address"));
        // A different descriptor or a name HotSpot already has is not translated.
        assert!(mapped_field(b"descriptor", b"J").is_none());
        assert!(mapped_field(b"fd", b"I").is_none());
        assert!(mapped_field(b"referent", b"Ljava/lang/Object;").is_none());
    }
}
