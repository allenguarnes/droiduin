//! Safe-ish glue over CEF's C API ([`sys`]): loading `libcef.so` from the component
//! directory and checking the API version, strings, reference counting for CEF's objects
//! ([`Ref`]) and ours ([`Object`]), and running closures on CEF threads ([`post`]).
//!
//! Reference rules (CEF `using_the_capi`): objects passed to our callbacks arrive with one
//! reference that the callback owns (wrap them in [`Ref::own`]); objects we return or pass to
//! CEF carry one reference CEF owns.

pub mod sys;

use std::{
    ffi::CString,
    path::Path,
    ptr,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicUsize, Ordering},
    },
};

pub use sys::*;

static CEF: OnceLock<Cef> = OnceLock::new();

/// The loaded library. Panics before [`load`].
pub fn lib() -> &'static Cef {
    CEF.get().expect("libcef is loaded")
}

/// Loads `<dir>/libcef.so` and configures it for our API version (`cef_api_hash`, which must
/// be the first call into CEF). Fails if the library is missing or does not support the
/// version, i.e. the hash differs.
pub fn load(dir: &Path) -> Result<&'static Cef, String> {
    if let Some(cef) = CEF.get() {
        return Ok(cef);
    }
    let path = dir.join("libcef.so");
    // SAFETY: libcef.so's initializers are Chromium's; they do not depend on our state.
    let cef = unsafe { Cef::new(&path) }.map_err(|e| format!("{}: {e}", path.display()))?;
    // SAFETY: cef_api_hash takes a version and an entry index and returns a static string,
    // or null for an unsupported version.
    let hash = unsafe { cef.cef_api_hash(CEF_API_VERSION, 0) };
    let hash = if hash.is_null() {
        String::new()
    } else {
        // SAFETY: a NUL-terminated static string.
        unsafe { std::ffi::CStr::from_ptr(hash) }
            .to_string_lossy()
            .into_owned()
    };
    if hash != CEF_API_HASH {
        return Err(format!(
            "{} does not support CEF API version {CEF_API_VERSION} (hash {hash:?}, expected {CEF_API_HASH})",
            path.display()
        ));
    }
    Ok(CEF.get_or_init(|| cef))
}

/// A UTF-16 string CEF can read for as long as this lives.
pub struct CefStr {
    _data: Vec<u16>,
    raw: cef_string_t,
}

impl CefStr {
    pub fn new(s: &str) -> CefStr {
        let mut data: Vec<u16> = s.encode_utf16().collect();
        let raw = cef_string_t {
            str_: data.as_mut_ptr(),
            length: data.len(),
            dtor: None,
        };
        CefStr { _data: data, raw }
    }

    pub fn as_ptr(&self) -> *const cef_string_t {
        &self.raw
    }
}

/// Copies `s` into a CEF-owned string field (of a settings struct, a cookie, a response).
pub fn set_string(field: &mut cef_string_t, s: &str) {
    let data: Vec<u16> = s.encode_utf16().collect();
    // SAFETY: copies `data` into `field`, freeing what `field` held.
    unsafe { lib().cef_string_utf16_set(data.as_ptr(), data.len(), field, 1) };
}

/// Frees a string field set by [`set_string`].
pub fn clear_string(field: &mut cef_string_t) {
    // SAFETY: `field` holds a string CEF allocated, or is empty.
    unsafe { lib().cef_string_utf16_clear(field) };
}

/// The contents of a CEF string (empty for null).
pub fn string(s: *const cef_string_t) -> String {
    // SAFETY: CEF hands out valid strings; `str_` has `length` code units.
    unsafe {
        match s.as_ref() {
            Some(s) if !s.str_.is_null() => {
                String::from_utf16_lossy(std::slice::from_raw_parts(s.str_, s.length))
            }
            _ => String::new(),
        }
    }
}

/// The contents of a string CEF returned for us to free.
pub fn userfree(s: cef_string_userfree_t) -> String {
    let out = string(s);
    if !s.is_null() {
        // SAFETY: we own the returned string.
        unsafe { lib().cef_string_userfree_utf16_free(s) };
    }
    out
}

/// One reference to a CEF-implemented object (`browser`, `frame`, `request`, ...).
pub struct Ref<T> {
    ptr: *mut T,
}

// SAFETY: CEF's objects are reference counted atomically and callable from any thread unless
// their docs say otherwise; callers respect the documented threads.
unsafe impl<T> Send for Ref<T> {}
unsafe impl<T> Sync for Ref<T> {}

impl<T> Ref<T> {
    /// Takes ownership of one reference to `ptr` (a callback argument or a return value);
    /// `None` for null.
    ///
    /// # Safety
    /// `ptr` is null or a CEF object whose struct begins with `cef_base_ref_counted_t`, and
    /// the caller owns one reference to it.
    pub unsafe fn own(ptr: *mut T) -> Option<Ref<T>> {
        (!ptr.is_null()).then(|| Ref { ptr })
    }

    pub fn get(&self) -> *mut T {
        self.ptr
    }

    fn base(&self) -> &cef_base_ref_counted_t {
        // SAFETY: every CEF object struct starts with its base (see `own`).
        unsafe { &*(self.ptr as *const cef_base_ref_counted_t) }
    }

    /// A new reference, given away (to pass to or return to CEF).
    pub fn to_raw(&self) -> *mut T {
        let base = self.base();
        // SAFETY: add_ref is set on every CEF object.
        unsafe { base.add_ref.expect("add_ref")(base as *const _ as *mut _) };
        self.ptr
    }
}

impl<T> Clone for Ref<T> {
    fn clone(&self) -> Ref<T> {
        Ref { ptr: self.to_raw() }
    }
}

impl<T> Drop for Ref<T> {
    fn drop(&mut self) {
        let base = self.base();
        // SAFETY: releases the reference this `Ref` owns.
        unsafe { base.release.expect("release")(base as *const _ as *mut _) };
    }
}

/// Calls a method of a CEF object: `call!(obj, method, args...)` with `obj` a raw pointer.
macro_rules! call {
    ($obj:expr, $method:ident $(, $arg:expr)* $(,)?) => {{
        let obj = $obj;
        // SAFETY: CEF fills every method of the objects it hands out.
        #[allow(unused_unsafe)]
        let result = unsafe { ((*obj).$method.expect(stringify!($method)))(obj $(, $arg)*) };
        result
    }};
}
pub(crate) use call;

/// One of our objects implementing a CEF interface `T` (a handler, a task), with state `S`:
/// `T` first, so CEF's pointer to the interface is a pointer to the object.
#[repr(C)]
pub struct Object<T, S> {
    iface: T,
    refs: AtomicUsize,
    pub state: S,
}

impl<T, S> Object<T, S> {
    /// A new object with one reference, owned by the caller. `iface` has the methods set; its
    /// `base` is filled in here.
    pub fn create(iface: T, state: S) -> *mut T {
        let object = Box::into_raw(Box::new(Object {
            iface,
            refs: AtomicUsize::new(1),
            state,
        }));
        // SAFETY: `T` is a CEF interface struct and starts with its base.
        let base = unsafe { &mut *(object as *mut cef_base_ref_counted_t) };
        base.size = size_of::<T>();
        base.add_ref = Some(Self::add_ref);
        base.release = Some(Self::release);
        base.has_one_ref = Some(Self::has_one_ref);
        base.has_at_least_one_ref = Some(Self::has_at_least_one_ref);
        object.cast()
    }

    /// The state of the object behind `iface`.
    ///
    /// # Safety
    /// `iface` came from [`Object::create`] with these `T` and `S`, and is alive.
    pub unsafe fn state<'a>(iface: *mut T) -> &'a S {
        // SAFETY: see above; the interface is the object's first field.
        unsafe { &(*(iface as *const Object<T, S>)).state }
    }

    /// A new reference to the object behind `iface`, to hand to CEF.
    ///
    /// # Safety
    /// As for [`Object::state`].
    pub unsafe fn share(iface: *mut T) -> *mut T {
        // SAFETY: see above.
        unsafe { Self::add_ref(iface.cast()) };
        iface
    }

    /// Drops one reference the caller owns.
    ///
    /// # Safety
    /// As for [`Object::state`], and the caller owns a reference.
    pub unsafe fn unref(iface: *mut T) {
        // SAFETY: see above.
        unsafe { Self::release(iface.cast()) };
    }

    unsafe extern "C" fn add_ref(base: *mut cef_base_ref_counted_t) {
        // SAFETY: `base` is the start of a live object.
        let object = unsafe { &*(base as *const Object<T, S>) };
        object.refs.fetch_add(1, Ordering::Relaxed);
    }

    unsafe extern "C" fn release(base: *mut cef_base_ref_counted_t) -> i32 {
        // SAFETY: `base` is the start of a live object.
        let object = unsafe { &*(base as *const Object<T, S>) };
        if object.refs.fetch_sub(1, Ordering::Release) != 1 {
            return 0;
        }
        std::sync::atomic::fence(Ordering::Acquire);
        // SAFETY: the last reference is gone; the object came from Box::into_raw.
        drop(unsafe { Box::from_raw(base as *mut Object<T, S>) });
        1
    }

    unsafe extern "C" fn has_one_ref(base: *mut cef_base_ref_counted_t) -> i32 {
        // SAFETY: `base` is the start of a live object.
        let object = unsafe { &*(base as *const Object<T, S>) };
        i32::from(object.refs.load(Ordering::Acquire) == 1)
    }

    unsafe extern "C" fn has_at_least_one_ref(base: *mut cef_base_ref_counted_t) -> i32 {
        // SAFETY: `base` is the start of a live object.
        let object = unsafe { &*(base as *const Object<T, S>) };
        i32::from(object.refs.load(Ordering::Acquire) >= 1)
    }
}

type Job = Mutex<Option<Box<dyn FnOnce() + Send>>>;

/// Runs `f` on the CEF thread `thread` (`TID_UI`, `TID_IO`). False if CEF refused it (it is
/// shutting down).
pub fn post(thread: cef_thread_id_t, f: impl FnOnce() + Send + 'static) -> bool {
    // SAFETY: cef_post_task takes the reference the task carries.
    unsafe { lib().cef_post_task(thread, task(f)) != 0 }
}

/// [`post`], `delay_ms` milliseconds from now.
pub fn post_delayed(
    thread: cef_thread_id_t,
    delay_ms: i64,
    f: impl FnOnce() + Send + 'static,
) -> bool {
    // SAFETY: cef_post_delayed_task takes the reference the task carries.
    unsafe { lib().cef_post_delayed_task(thread, task(f), delay_ms) != 0 }
}

/// A task running `f`, with one reference.
fn task(f: impl FnOnce() + Send + 'static) -> *mut cef_task_t {
    unsafe extern "C" fn execute(task: *mut cef_task_t) {
        // SAFETY: CEF runs a task it holds a reference to.
        let job = unsafe { Object::<cef_task_t, Job>::state(task) };
        if let Some(f) = job.lock().unwrap_or_else(|e| e.into_inner()).take() {
            f();
        }
    }
    Object::create(
        cef_task_t {
            execute: Some(execute),
            ..Default::default()
        },
        Mutex::new(Some(Box::new(f) as Box<dyn FnOnce() + Send>)),
    )
}

/// `argv` for `cef_main_args_t`, kept alive with it.
pub struct MainArgs {
    _args: Vec<CString>,
    _ptrs: Vec<*mut std::ffi::c_char>,
    pub raw: cef_main_args_t,
}

impl MainArgs {
    pub fn from_env() -> MainArgs {
        let args: Vec<CString> = std::env::args_os()
            .map(|a| CString::new(std::os::unix::ffi::OsStringExt::into_vec(a)).unwrap_or_default())
            .collect();
        let mut ptrs: Vec<*mut std::ffi::c_char> =
            args.iter().map(|a| a.as_ptr() as *mut _).collect();
        ptrs.push(ptr::null_mut());
        let raw = cef_main_args_t {
            argc: args.len() as i32,
            argv: ptrs.as_mut_ptr(),
        };
        MainArgs {
            _args: args,
            _ptrs: ptrs,
            raw,
        }
    }
}
