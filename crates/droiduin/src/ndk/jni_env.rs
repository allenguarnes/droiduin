//! ART behavior on HotSpot's JNI, where native code written for Android depends on it:
//! - names: native code looks up members by their ART names, some of which HotSpot's
//!   `java.*` classes spell differently (Conscrypt's `JNI_OnLoad` reads
//!   `FileDescriptor.descriptor`, which HotSpot calls `fd`, and aborts when the lookup
//!   fails). [`FIELDS`] maps those names.
//! - `FindClass` loads a class without initializing it on ART; HotSpot's initializes it. A
//!   `JNI_OnLoad` that finds a class to register its natives must not run its static
//!   initializer then (YouTube's libgoogle3 finds Yoga's `YogaNative`, whose initializer loads
//!   `libyoga`, a library the app maps to libgoogle3 only once `JNI_OnLoad` has returned). For
//!   a caller in an app's class loader, `FindClass` is `Class.forName(name, false, loader)`
//!   with that loader (ART's choice: the calling native method's class's loader), and a
//!   missing class throws `NoClassDefFoundError` as both JVMs do, and an exception already
//!   pending stays pending (comScore's JUCE helpers call `FindClass` with a failed
//!   `GetMethodID`'s error uncleared, then use the class). Callers in the boot loader
//!   (the JDK, the framework's own natives) and threads with no Java frame keep HotSpot's
//!   `FindClass`.
//! - `@CriticalNative` methods (static, primitive arguments and result) are called on ART
//!   without `JNIEnv*` and `jclass`: their functions take the Java arguments first. HotSpot
//!   would pass both, which such a function reads as its first two arguments (μpb's natives in
//!   YouTube then wrote through the `jclass` into a class object, corrupting the heap).
//!   `RegisterNatives` binds them through an adapter ([`THUNK`]); the translator
//!   marks them with the run-time visible `droiduin.runtime.CriticalNative`, which
//!   `NativeLoader.isCriticalNative` looks up. Every native, `Java_*` functions included, is
//!   bound through `RegisterNatives` (`natives/ndk.rs`).
//! - `RegisterNatives` accepts a descriptor with a leading `!`, the legacy fast-JNI marker
//!   ART skips; HotSpot finds no such method (androidx.graphics.path's `"!(J)Z"`, Chromium's
//!   older Cronet). The marker is dropped.
//! - `GetVersion` is `JNI_VERSION_1_6` on ART; HotSpot's names its own (JNI 24), which
//!   `NativeLoader` refuses when a `JNI_OnLoad` returns it, as Play's PairIP runtime does.
//!   App callers (as `FindClass` tells them) get ART's answer; the JVM's own keep HotSpot's.
//!
//! - `GetDirectBufferAddress`/`GetDirectBufferCapacity` answer for `allocateDirect`'s buffers,
//!   which are direct and array-backed on ART, and `isDirect()` called through
//!   `CallBooleanMethod` (`...V`, `...A`) is true for them ([`super::pinned_buffers`]).
//! - `GetStringUTFChars`, `GetStringUTFLength`, `GetStringUTFRegion` and `NewStringUTF` use
//!   4-byte UTF-8 for supplementary characters, as ART's do against the JNI specification
//!   ([`super::jni_strings`]).
//!
//! [`install`] makes HotSpot's JNI do all of these.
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
//! `GetFieldID`, `FindClass`, `RegisterNatives`, `GetVersion`, the two direct buffer
//! functions with `GetMethodID` and the three `CallBooleanMethod` forms, and the four UTF-8
//! string functions are patched: every mapped member is an instance field. The
//! `FindClass` path costs three JVMTI queries for the caller's loader and a `Class.forName`
//! call (a few microseconds; apps cache the classes they find). Members left unmapped on
//! purpose:
//! - `Reference.referent` and `Throwable.backtrace`: same name and type on HotSpot.
//! - `String.count`/`value`: ART stores the length with a compression flag and the
//!   characters inline; HotSpot has `byte[] value` plus `coder`. A mapping would hand out
//!   fields with different meanings, so the lookup fails as before.
//!
//! Spec references: JNI specification ch. 4 (`GetFieldID`, `FindClass`); JVMTI specification,
//! "JNI Function Interception" (`GetJNIFunctionTable`, `SetJNIFunctionTable`),
//! `GetFrameLocation`, `GetMethodDeclaringClass`, `GetClassLoader`; ART
//! `runtime/jni/jni_internal.cc` (`FindClass`, `GetClassLoader`, `GetVersion`) @
//! android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char, c_void},
    ptr,
    sync::OnceLock,
};

use jni::sys::{
    JNINativeInterface_, JNINativeMethod, JavaVM, jclass, jfieldID, jint, jmethodID, jobject,
    jvalue,
};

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

type GetVersion = unsafe extern "system" fn(*mut jni::sys::JNIEnv) -> jint;

/// HotSpot's own `GetVersion`.
static GET_VERSION: OnceLock<GetVersion> = OnceLock::new();

type FindClass = unsafe extern "system" fn(*mut jni::sys::JNIEnv, *const c_char) -> jclass;

/// HotSpot's own `FindClass`.
static FIND_CLASS: OnceLock<FindClass> = OnceLock::new();

type RegisterNatives =
    unsafe extern "system" fn(*mut jni::sys::JNIEnv, jclass, *const JNINativeMethod, jint) -> jint;

/// HotSpot's own `RegisterNatives`.
static REGISTER_NATIVES: OnceLock<RegisterNatives> = OnceLock::new();

const NATIVE_LOADER: &CStr = c"droiduin/runtime/NativeLoader";

// JVMTI functions (jvmti.h).
type GetFrameLocation =
    unsafe extern "system" fn(*mut c_void, jobject, jint, *mut jmethodID, *mut i64) -> jint;
type GetMethodDeclaringClass =
    unsafe extern "system" fn(*mut c_void, jmethodID, *mut jclass) -> jint;
type GetClassLoader = unsafe extern "system" fn(*mut c_void, jclass, *mut jobject) -> jint;

/// What the `FindClass` path needs: the JVMTI env it keeps for the process, its three
/// queries, and `java.lang.Class` with `forName(String, boolean, ClassLoader)`.
struct Finder {
    jvmti: *mut c_void,
    frame_location: GetFrameLocation,
    declaring_class: GetMethodDeclaringClass,
    class_loader: GetClassLoader,
    /// `java.lang.Class` (a global reference) and `forName`, set on first use.
    for_name: OnceLock<(usize, usize)>,
}

// SAFETY: a JVMTI env may be used from any thread; the rest are function pointers and a
// global reference.
unsafe impl Send for Finder {}
// SAFETY: as above.
unsafe impl Sync for Finder {}

static FINDER: OnceLock<Finder> = OnceLock::new();

const JVMTI_VERSION_1_2: jint = 0x3001_0200;
// jvmtiInterface_1 slots: function number (jvmti.h) minus one.
const JVMTI_GET_FRAME_LOCATION: usize = 18;
const JVMTI_GET_CLASS_LOADER: usize = 56;
const JVMTI_GET_METHOD_DECLARING_CLASS: usize = 64;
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
            let r = match (
                (*table).GetFieldID,
                (*table).FindClass,
                (*table).RegisterNatives,
                (*table).GetVersion,
            ) {
                (Some(get_field), Some(find_class), Some(register), Some(version)) => {
                    let _ = GET_VERSION.set(version);
                    let _ = GET_FIELD_ID.set(get_field);
                    let _ = FIND_CLASS.set(find_class);
                    let _ = REGISTER_NATIVES.set(register);
                    let _ = FINDER.set(Finder {
                        jvmti: env,
                        frame_location: std::mem::transmute::<*const c_void, GetFrameLocation>(
                            slot(JVMTI_GET_FRAME_LOCATION),
                        ),
                        declaring_class: std::mem::transmute::<
                            *const c_void,
                            GetMethodDeclaringClass,
                        >(slot(
                            JVMTI_GET_METHOD_DECLARING_CLASS,
                        )),
                        class_loader: std::mem::transmute::<*const c_void, GetClassLoader>(slot(
                            JVMTI_GET_CLASS_LOADER,
                        )),
                        for_name: OnceLock::new(),
                    });
                    (*table).GetFieldID = Some(get_field_id);
                    (*table).FindClass = Some(find_class_art);
                    (*table).RegisterNatives = Some(register_natives);
                    (*table).GetVersion = Some(get_version);
                    let patched = super::pinned_buffers::patch(&mut *table)
                        .and_then(|()| super::jni_strings::patch(&mut *table));
                    match patched {
                        Ok(()) => match set_table(env, table) {
                            0 => Ok(()),
                            e => Err(format!("SetJNIFunctionTable failed ({e})")),
                        },
                        Err(e) => Err(e),
                    }
                }
                _ => Err("no GetFieldID, FindClass, RegisterNatives or GetVersion".into()),
            };
            deallocate(env, table.cast());
            r
        };
        // The env stays for `FindClass` once installed.
        if result.is_err() {
            dispose(env);
        }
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

/// `FindClass` as ART's: the class from the calling native method's class loader, not
/// initialized (see the module docs); HotSpot's for boot-loader callers and frameless threads.
unsafe extern "system" fn find_class_art(
    env: *mut jni::sys::JNIEnv,
    name: *const c_char,
) -> jclass {
    // SAFETY: installed only after both were set.
    let (orig, finder) = unsafe {
        (
            *FIND_CLASS.get().unwrap_unchecked(),
            FINDER.get().unwrap_unchecked(),
        )
    };
    if name.is_null() {
        // SAFETY: HotSpot's own handles (and reports) a null name.
        return unsafe { orig(env, name) };
    }
    // SAFETY: `env` is the calling thread's env; local references made here are deleted.
    unsafe {
        let f = &**env;
        let loader = caller_loader(env, finder);
        if loader.is_null() {
            return orig(env, name);
        }
        // An exception already pending (a failed lookup the caller never cleared) would read
        // as `forName`'s own failure. ART's and HotSpot's FindClass find the class and leave
        // it pending, so the lookup runs without it and it is thrown again on success.
        let pending = f.ExceptionOccurred.unwrap_unchecked()(env);
        if !pending.is_null() {
            f.ExceptionClear.unwrap_unchecked()(env);
        }
        let found = for_name(env, finder, orig, name, loader);
        f.DeleteLocalRef.unwrap_unchecked()(env, loader);
        if !pending.is_null() {
            if !found.is_null() {
                f.Throw.unwrap_unchecked()(env, pending);
            }
            f.DeleteLocalRef.unwrap_unchecked()(env, pending);
        }
        found
    }
}

/// The class loader of the native method running on this thread (a local reference), or
/// null for the boot loader and for threads with no Java frame.
///
/// # Safety
/// `env` is the calling thread's env.
unsafe fn caller_loader(env: *mut jni::sys::JNIEnv, finder: &Finder) -> jobject {
    // SAFETY: JVMTI queries on the current thread with out pointers to locals; the class's
    // local reference is deleted.
    unsafe {
        let mut method: jmethodID = ptr::null_mut();
        let mut location = 0i64;
        let mut class: jclass = ptr::null_mut();
        let mut loader: jobject = ptr::null_mut();
        if (finder.frame_location)(finder.jvmti, ptr::null_mut(), 0, &mut method, &mut location)
            != 0
            || method.is_null()
            || (finder.declaring_class)(finder.jvmti, method, &mut class) != 0
            || class.is_null()
        {
            return ptr::null_mut();
        }
        let found = (finder.class_loader)(finder.jvmti, class, &mut loader);
        (**env).DeleteLocalRef.unwrap_unchecked()(env, class);
        if found != 0 { ptr::null_mut() } else { loader }
    }
}

/// `GetVersion` as ART's for app code: always `JNI_VERSION_1_6` (PairIP's `JNI_OnLoad`
/// returns it, and Android accepts no newer version); HotSpot's own for boot-loader callers
/// and frameless threads.
unsafe extern "system" fn get_version(env: *mut jni::sys::JNIEnv) -> jint {
    // SAFETY: installed only after both were set.
    let (orig, finder) = unsafe {
        (
            *GET_VERSION.get().unwrap_unchecked(),
            FINDER.get().unwrap_unchecked(),
        )
    };
    // SAFETY: `env` is the calling thread's env; the loader's local reference is deleted.
    unsafe {
        let loader = caller_loader(env, finder);
        if loader.is_null() {
            return orig(env);
        }
        (**env).DeleteLocalRef.unwrap_unchecked()(env, loader);
    }
    jni::sys::JNI_VERSION_1_6
}

/// `Class.forName(name with dots, false, loader)`, a missing class as `NoClassDefFoundError`.
///
/// # Safety
/// `env` is the calling thread's env; `name` a C string; `loader` a live reference.
unsafe fn for_name(
    env: *mut jni::sys::JNIEnv,
    finder: &Finder,
    orig: FindClass,
    name: *const c_char,
    loader: jobject,
) -> jclass {
    // SAFETY: per the contract; every table entry HotSpot fills is non-null.
    unsafe {
        let f = &**env;
        let &(class, method) = match finder.for_name.get() {
            Some(c) => c,
            None => {
                let class = orig(env, c"java/lang/Class".as_ptr());
                let method = f.GetStaticMethodID.unwrap_unchecked()(
                    env,
                    class,
                    c"forName".as_ptr(),
                    c"(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;".as_ptr(),
                );
                if class.is_null() || method.is_null() {
                    f.ExceptionClear.unwrap_unchecked()(env);
                    return orig(env, name);
                }
                let global = f.NewGlobalRef.unwrap_unchecked()(env, class);
                f.DeleteLocalRef.unwrap_unchecked()(env, class);
                finder
                    .for_name
                    .get_or_init(|| (global as usize, method as usize))
            }
        };
        // The binary name: dots for slashes (arrays keep their descriptor form).
        let jni_name = CStr::from_ptr(name).to_bytes();
        let mut dotted = [0u8; 256];
        let mut heap = Vec::new();
        let buf: &mut [u8] = if jni_name.len() < dotted.len() {
            &mut dotted[..=jni_name.len()]
        } else {
            heap.resize(jni_name.len() + 1, 0);
            &mut heap
        };
        for (d, &c) in buf.iter_mut().zip(jni_name) {
            *d = if c == b'/' { b'.' } else { c };
        }
        let jname = f.NewStringUTF.unwrap_unchecked()(env, buf.as_ptr().cast());
        if jname.is_null() {
            return ptr::null_mut();
        }
        let args = [jvalue { l: jname }, jvalue { z: 0 }, jvalue { l: loader }];
        let found = f.CallStaticObjectMethodA.unwrap_unchecked()(
            env,
            class as jclass,
            method as jmethodID,
            args.as_ptr(),
        );
        f.DeleteLocalRef.unwrap_unchecked()(env, jname);
        let error = f.ExceptionOccurred.unwrap_unchecked()(env);
        if error.is_null() {
            return found;
        }
        // ClassNotFoundException becomes NoClassDefFoundError naming the class, as FindClass
        // throws; linkage errors pass through.
        f.ExceptionClear.unwrap_unchecked()(env);
        let cnfe = orig(env, c"java/lang/ClassNotFoundException".as_ptr());
        let replace = !cnfe.is_null() && f.IsInstanceOf.unwrap_unchecked()(env, error, cnfe) != 0;
        if replace {
            let ncdfe = orig(env, c"java/lang/NoClassDefFoundError".as_ptr());
            f.ThrowNew.unwrap_unchecked()(env, ncdfe, name);
            f.DeleteLocalRef.unwrap_unchecked()(env, ncdfe);
        } else {
            f.Throw.unwrap_unchecked()(env, error);
        }
        if !cnfe.is_null() {
            f.DeleteLocalRef.unwrap_unchecked()(env, cnfe);
        }
        f.DeleteLocalRef.unwrap_unchecked()(env, error);
        ptr::null_mut()
    }
}

/// `RegisterNatives`: HotSpot's, with ART's fast-JNI `!` dropped from descriptors, each
/// `@CriticalNative` method's function behind an adapter that drops `JNIEnv*` and `jclass`,
/// and each arm64 function behind the arm64 bridge's host code for it.
unsafe extern "system" fn register_natives(
    env: *mut jni::sys::JNIEnv,
    class: jclass,
    methods: *const JNINativeMethod,
    count: jint,
) -> jint {
    // SAFETY: installed only after REGISTER_NATIVES was set.
    let orig = unsafe { *REGISTER_NATIVES.get().unwrap_unchecked() };
    if methods.is_null() || count <= 0 {
        // SAFETY: the caller's arguments, passed on unchanged.
        return unsafe { orig(env, class, methods, count) };
    }
    // SAFETY: JNI passes `count` entries with C-string names and descriptors.
    let list = unsafe { std::slice::from_raw_parts(methods, count as usize) };
    let primitive = |m: &JNINativeMethod| {
        // SAFETY: as above.
        !m.signature.is_null() && primitive_only(unsafe { CStr::from_ptr(m.signature) }.to_bytes())
    };
    // SAFETY: as above.
    let fast =
        |m: &JNINativeMethod| !m.signature.is_null() && unsafe { *m.signature } == b'!' as c_char;
    let guest = |m: &JNINativeMethod| crate::arm64_bridge::is_guest_code(m.fnPtr as usize);
    if !list.iter().any(|m| primitive(m) || fast(m) || guest(m)) {
        // SAFETY: the caller's arguments, passed on unchanged.
        return unsafe { orig(env, class, methods, count) };
    }
    let mut adapted = list.to_vec();
    for m in adapted.iter_mut().filter(|m| fast(m)) {
        // SAFETY: past the `!`, still inside the caller's C string.
        m.signature = unsafe { m.signature.add(1) };
    }
    // arm64 functions (`crate::arm64_bridge`) are called through host code made for their
    // signatures, as ART's native bridge trampolines.
    for m in adapted.iter_mut().filter(|m| guest(m)) {
        if m.name.is_null() || m.signature.is_null() {
            return jni::sys::JNI_ERR;
        }
        // SAFETY: `env` is the calling thread's env; the strings are the caller's.
        let (name, sig, critical) = unsafe {
            let critical = primitive(m) && is_critical(env, class, m.name, m.signature);
            (
                CStr::from_ptr(m.name),
                CStr::from_ptr(m.signature),
                critical,
            )
        };
        match crate::arm64_bridge::wrap(m.fnPtr as usize, name, sig, !critical) {
            Some(code) => m.fnPtr = code,
            None => return jni::sys::JNI_ERR,
        }
    }
    let mut thunks = Thunks::default();
    for m in adapted.iter_mut().filter(|m| primitive(m)) {
        // SAFETY: `env` is the calling thread's env; the strings are the caller's.
        if !unsafe { is_critical(env, class, m.name, m.signature) } {
            continue;
        }
        // SAFETY: as above.
        let sig = unsafe { CStr::from_ptr(m.signature) }.to_bytes();
        match fits_adapter(sig).then(|| thunks.add(m.fnPtr)).flatten() {
            Some(thunk) => m.fnPtr = thunk,
            None => eprintln!(
                "W/droiduin: @CriticalNative {}{} has no adapter; called as a JNI native",
                // SAFETY: as above.
                unsafe { CStr::from_ptr(m.name) }.to_string_lossy(),
                String::from_utf8_lossy(sig),
            ),
        }
    }
    thunks.seal();
    // SAFETY: the caller's class and the adapted copy of its methods.
    unsafe { orig(env, class, adapted.as_ptr(), count) }
}

/// Whether descriptor `sig` has only primitive arguments and result (what `@CriticalNative`
/// allows).
fn primitive_only(sig: &[u8]) -> bool {
    let Some(rest) = sig.strip_prefix(b"(") else {
        return false;
    };
    let Some(close) = rest.iter().position(|&c| c == b')') else {
        return false;
    };
    let (args, ret) = (&rest[..close], &rest[close + 1..]);
    args.iter().all(|c| b"ZBCSIJFD".contains(c))
        && matches!(
            ret,
            [b'Z' | b'B' | b'C' | b'S' | b'I' | b'J' | b'F' | b'D' | b'V']
        )
}

/// Whether `NativeLoader.isCriticalNative(class, name, sig)` says so (false without the
/// framework, or on any failure).
///
/// # Safety
/// `env` is the calling thread's env; `name` and `sig` are C strings.
unsafe fn is_critical(
    env: *mut jni::sys::JNIEnv,
    class: jclass,
    name: *const c_char,
    sig: *const c_char,
) -> bool {
    static LOOKUP: OnceLock<Option<(usize, usize)>> = OnceLock::new();
    // SAFETY: per the contract; every table entry HotSpot fills is non-null.
    unsafe {
        let f = &**env;
        if f.ExceptionCheck.unwrap_unchecked()(env) != 0 {
            return false;
        }
        let lookup = LOOKUP.get_or_init(|| {
            let orig = *FIND_CLASS.get()?;
            let loader = orig(env, NATIVE_LOADER.as_ptr());
            if loader.is_null() {
                f.ExceptionClear.unwrap_unchecked()(env);
                return None;
            }
            let method = f.GetStaticMethodID.unwrap_unchecked()(
                env,
                loader,
                c"isCriticalNative".as_ptr(),
                c"(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/String;)Z".as_ptr(),
            );
            if method.is_null() {
                f.ExceptionClear.unwrap_unchecked()(env);
                return None;
            }
            let global = f.NewGlobalRef.unwrap_unchecked()(env, loader);
            f.DeleteLocalRef.unwrap_unchecked()(env, loader);
            Some((global as usize, method as usize))
        });
        let Some((loader, method)) = *lookup else {
            return false;
        };
        let jname = f.NewStringUTF.unwrap_unchecked()(env, name);
        let jsig = f.NewStringUTF.unwrap_unchecked()(env, sig);
        let args = [jvalue { l: class }, jvalue { l: jname }, jvalue { l: jsig }];
        let critical = !jname.is_null()
            && !jsig.is_null()
            && f.CallStaticBooleanMethodA.unwrap_unchecked()(
                env,
                loader as jclass,
                method as jmethodID,
                args.as_ptr(),
            ) != 0;
        if f.ExceptionCheck.unwrap_unchecked()(env) != 0 {
            f.ExceptionClear.unwrap_unchecked()(env);
        }
        f.DeleteLocalRef.unwrap_unchecked()(env, jname);
        f.DeleteLocalRef.unwrap_unchecked()(env, jsig);
        critical
    }
}

/// Whether the one adapter ([`THUNK`]) serves a `@CriticalNative` of descriptor `sig`
/// (primitive only): its integer arguments move down two registers, the last two from the
/// caller's stack into registers, and floating-point ones stay in their vector registers
/// (System V AMD64 ABI §3.2.3: six integer registers, `r8`/`r9` last; AAPCS64 §6.8.2: eight,
/// `x6`/`x7` last; eight floating-point ones on both). That holds while it takes at most as
/// many integer arguments as there are registers, and either
/// - two fewer, so `JNIEnv*` and `jclass` still leave every integer one in a register
///   and the stack holds the same arguments for both (floating-point ones past the eighth,
///   in order): Google Maps' `glUniformMatrix4fv(int, boolean, 16 floats)`; or
/// - at most eight floating-point ones, so the stack holds only the last two integer ones,
///   which move into registers.
fn fits_adapter(sig: &[u8]) -> bool {
    const INT_REGS: usize = if cfg!(target_arch = "x86_64") { 6 } else { 8 };
    let close = sig.iter().position(|&c| c == b')').unwrap_or(sig.len());
    let args = sig.get(1..close).unwrap_or_default();
    let floats = args.iter().filter(|c| b"FD".contains(c)).count();
    let ints = args.len() - floats;
    ints <= INT_REGS - 2 || (ints <= INT_REGS && floats <= 8)
}

/// The adapter: `JNIEnv*` and `jclass` dropped, then a jump to the function (patched into
/// bytes [`THUNK_TARGET`]..+8).
#[cfg(target_arch = "x86_64")]
const THUNK: [u8; 38] = [
    0x48, 0x89, 0xd7, // mov rdi, rdx
    0x48, 0x89, 0xce, // mov rsi, rcx
    0x4c, 0x89, 0xc2, // mov rdx, r8
    0x4c, 0x89, 0xc9, // mov rcx, r9
    0x4c, 0x8b, 0x44, 0x24, 0x08, // mov r8, [rsp + 8]
    0x4c, 0x8b, 0x4c, 0x24, 0x10, // mov r9, [rsp + 16]
    0x49, 0xbb, 0, 0, 0, 0, 0, 0, 0, 0, // movabs r11, function
    0x41, 0xff, 0xe3, // jmp r11
    0xcc, 0xcc, 0xcc, // int3 padding
];
#[cfg(target_arch = "x86_64")]
const THUNK_TARGET: usize = 24;
#[cfg(target_arch = "aarch64")]
const THUNK: [u8; 48] = {
    const CODE: [u32; 10] = [
        0xaa0203e0, // mov x0, x2
        0xaa0303e1, // mov x1, x3
        0xaa0403e2, // mov x2, x4
        0xaa0503e3, // mov x3, x5
        0xaa0603e4, // mov x4, x6
        0xaa0703e5, // mov x5, x7
        0xf94003e6, // ldr x6, [sp]
        0xf94007e7, // ldr x7, [sp, #8]
        0x58000050, // ldr x16, function (pc + 8)
        0xd61f0200, // br x16
    ];
    let mut bytes = [0; 48];
    let mut i = 0;
    while i < CODE.len() {
        let w = CODE[i].to_le_bytes();
        bytes[i * 4] = w[0];
        bytes[i * 4 + 1] = w[1];
        bytes[i * 4 + 2] = w[2];
        bytes[i * 4 + 3] = w[3];
        i += 1;
    }
    bytes
};
#[cfg(target_arch = "aarch64")]
const THUNK_TARGET: usize = 40;
/// Bytes per adapter, 16-aligned.
const THUNK_SIZE: usize = 48;

/// The adapters one `RegisterNatives` call makes: pages written, then made executable
/// ([`Thunks::seal`]) before the functions are registered, so no page is ever writable and
/// executable at once. They are never freed (natives stay registered with their class).
#[derive(Default)]
struct Thunks {
    pages: Vec<*mut u8>,
    /// Bytes used in the last page.
    used: usize,
}

impl Thunks {
    const PAGE: usize = 4096;

    /// An adapter for `function`, or `None` when no memory can be mapped.
    fn add(&mut self, function: *mut c_void) -> Option<*mut c_void> {
        if self.pages.is_empty() || self.used + THUNK_SIZE > Self::PAGE {
            // SAFETY: a fresh anonymous private mapping.
            let page = unsafe {
                ::libc::mmap(
                    ptr::null_mut(),
                    Self::PAGE,
                    ::libc::PROT_READ | ::libc::PROT_WRITE,
                    ::libc::MAP_PRIVATE | ::libc::MAP_ANONYMOUS,
                    -1,
                    0,
                )
            };
            if page == ::libc::MAP_FAILED {
                return None;
            }
            self.pages.push(page.cast());
            self.used = 0;
        }
        let mut code = THUNK;
        code[THUNK_TARGET..THUNK_TARGET + 8].copy_from_slice(&(function as u64).to_le_bytes());
        // SAFETY: `used + THUNK_SIZE` fits in the last page, mapped writable above.
        let at = unsafe { self.pages.last()?.add(self.used) };
        // SAFETY: as above; the page is not executable yet.
        unsafe { ptr::copy_nonoverlapping(code.as_ptr(), at, code.len()) };
        self.used += THUNK_SIZE;
        Some(at.cast())
    }

    /// Makes the pages read-only and executable.
    fn seal(self) {
        for page in self.pages {
            // AArch64's instruction fetch does not see data writes until the lines are
            // cleaned to the point of unification and the instruction cache is invalidated.
            #[cfg(target_arch = "aarch64")]
            sync_icache(page, Self::PAGE);
            // SAFETY: a page `add` mapped.
            unsafe {
                ::libc::mprotect(
                    page.cast(),
                    Self::PAGE,
                    ::libc::PROT_READ | ::libc::PROT_EXEC,
                )
            };
        }
    }
}

/// Makes the instructions written to `start..start + len` visible to instruction fetch, as
/// `__builtin___clear_cache` does (Arm ARM B2.4.4, "Concurrent modification and execution
/// of instructions").
#[cfg(target_arch = "aarch64")]
fn sync_icache(start: *mut u8, len: usize) {
    let ctr: usize;
    // SAFETY: CTR_EL0 is readable at EL0 on Linux.
    unsafe { std::arch::asm!("mrs {}, ctr_el0", out(reg) ctr, options(nomem, nostack)) };
    let (dline, iline) = (4 << ((ctr >> 16) & 0xf), 4 << (ctr & 0xf));
    let (start, end) = (start as usize, start as usize + len);
    // SAFETY: cache maintenance of a range this process has mapped; no memory changes.
    unsafe {
        for line in (start & !(dline - 1)..end).step_by(dline) {
            std::arch::asm!("dc cvau, {}", in(reg) line, options(nostack));
        }
        std::arch::asm!("dsb ish", options(nostack));
        for line in (start & !(iline - 1)..end).step_by(iline) {
            std::arch::asm!("ic ivau, {}", in(reg) line, options(nostack));
        }
        std::arch::asm!("dsb ish", "isb", options(nostack));
    }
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

    extern "C" fn sum6(a: i64, b: i64, c: i64, d: i64, e: i64, f: i64) -> i64 {
        a + 10 * b + 100 * c + 1000 * d + 10_000 * e + 100_000 * f
    }

    extern "C" fn mixed(a: i32, x: f64, b: i64, y: f32) -> f64 {
        a as f64 + x * 10.0 + b as f64 * 100.0 + y as f64 * 1000.0
    }

    #[test]
    fn critical_adapter_drops_env_and_class() {
        let mut thunks = Thunks::default();
        let six = thunks.add(sum6 as *mut c_void).unwrap();
        let mix = thunks.add(mixed as *mut c_void).unwrap();
        thunks.seal();
        // Called as HotSpot calls a static JNI native: env and class first.
        type Jni6 = extern "C" fn(usize, usize, i64, i64, i64, i64, i64, i64) -> i64;
        type JniMixed = extern "C" fn(usize, usize, i32, f64, i64, f32) -> f64;
        // SAFETY: the adapters forward to functions of these argument lists, minus two.
        let (six, mix) = unsafe {
            (
                std::mem::transmute::<*mut c_void, Jni6>(six),
                std::mem::transmute::<*mut c_void, JniMixed>(mix),
            )
        };
        assert_eq!(six(0xe, 0xc, 1, 2, 3, 4, 5, 6), 654_321);
        assert_eq!(mix(0xe, 0xc, 1, 2.0, 3, 4.0), 4321.0);
    }

    /// An int, then ten floats: the ninth and tenth on the stack, as Google Maps'
    /// `glUniformMatrix4fv(int, boolean, 16 floats)` passes its last eight.
    #[allow(clippy::too_many_arguments)]
    extern "C" fn floats10(
        n: i32,
        a: f32,
        b: f32,
        c: f32,
        d: f32,
        e: f32,
        f: f32,
        g: f32,
        h: f32,
        i: f32,
        j: f32,
    ) -> f32 {
        let sum: f32 = [a, b, c, d, e, f, g, h].iter().sum();
        n as f32 * 1000.0 + sum + i * 10.0 + j * 100.0
    }

    #[cfg(target_arch = "aarch64")]
    #[test]
    fn critical_adapter_moves_the_last_two_integers_from_the_stack() {
        #[allow(clippy::too_many_arguments)]
        extern "C" fn sum8(a: i64, b: i64, c: i64, d: i64, e: i64, f: i64, g: i64, h: i64) -> i64 {
            sum6(a, b, c, d, e, f) + 1_000_000 * g + 10_000_000 * h
        }
        let mut thunks = Thunks::default();
        let adapter = thunks.add(sum8 as *mut c_void).unwrap();
        thunks.seal();
        type Jni = extern "C" fn(usize, usize, i64, i64, i64, i64, i64, i64, i64, i64) -> i64;
        // SAFETY: the adapter forwards to `sum8`, whose arguments are these minus two.
        let call = unsafe { std::mem::transmute::<*mut c_void, Jni>(adapter) };
        assert_eq!(call(0xe, 0xc, 1, 2, 3, 4, 5, 6, 7, 8), 87_654_321);
    }

    #[test]
    fn critical_adapter_keeps_floats_past_the_eighth_on_the_stack() {
        assert!(fits_adapter(b"(IZFFFFFFFFFFFFFFFF)V"));
        let mut thunks = Thunks::default();
        let adapter = thunks.add(floats10 as *mut c_void).unwrap();
        thunks.seal();
        type Jni = extern "C" fn(
            usize,
            usize,
            i32,
            f32,
            f32,
            f32,
            f32,
            f32,
            f32,
            f32,
            f32,
            f32,
            f32,
        ) -> f32;
        // SAFETY: the adapter forwards to `floats10`, whose arguments are these minus two.
        let call = unsafe { std::mem::transmute::<*mut c_void, Jni>(adapter) };
        let r = call(
            0xe, 0xc, 3, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 2.0, 4.0,
        );
        assert_eq!(r, 3428.0);
    }

    #[test]
    fn critical_natives_the_adapter_serves() {
        assert!(primitive_only(b"(JJ)V"));
        assert!(primitive_only(b"()Z"));
        assert!(!primitive_only(b"(J[I)V"));
        assert!(!primitive_only(b"(J)Ljava/lang/String;"));
        assert!(fits_adapter(b"(JJJJJJ)J"));
        assert!(fits_adapter(b"(IDDDDDDDDJ)V"));
        assert!(fits_adapter(b"(FFFFFFFFF)V"));
        let x86 = cfg!(target_arch = "x86_64");
        assert_eq!(fits_adapter(b"(JJJJJJJ)J"), !x86);
        assert_eq!(fits_adapter(b"(JJJJJFFFFFFFFF)V"), !x86);
        assert!(!fits_adapter(b"(JJJJJJJJJ)J"));
        assert!(!fits_adapter(b"(JJJJJJJFFFFFFFFF)V"));
    }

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
