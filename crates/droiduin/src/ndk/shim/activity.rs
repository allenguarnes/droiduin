//! `ANativeActivity` (libandroid's native side of `android.app.NativeActivity`): the
//! natives of `NativeActivity` that build the `ANativeActivity`, call the library's
//! `ANativeActivity_onCreate` and then its callbacks, and the `ANativeActivity_*` functions
//! the library calls back.
//!
//! Every callback runs on the main thread, from the Java lifecycle method, surface callback
//! or input-queue callback that causes it, as on Android; `activity->env` is the main
//! thread's `JNIEnv`. Libraries that run their own thread (android_native_app_glue) hand
//! the work over from there. The main thread also gets an `ALooper` ([`super::looper`])
//! whose callbacks run between the main `MessageQueue`'s messages.
//!
//! Windows are our `ANativeWindow` over the content `SurfaceView`'s subsurface
//! ([`super::window`]); input queues are [`super::input`]'s. `ANativeActivity_finish` and
//! the window/IME requests may come from any thread: they call `NativeActivity.fromNative`,
//! which posts them to the main thread.
//!
//! Spec reference: NDK `android/native_activity.h` @ android-15.0.0_r36; AOSP
//! `frameworks/base/core/jni/android_app_NativeActivity.cpp` for the call order.

use std::{
    ffi::{CString, c_char, c_int, c_void},
    ptr,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{GlobalRef, JByteArray, JObject, JString, JValue},
    sys::{self, jbyteArray, jint, jlong},
};

use super::{
    android::{VM, asset_manager, clear},
    input::InputQueue,
    looper,
    window::{self, release as release_window},
};

const NATIVE_ACTIVITY: &str = "android/app/NativeActivity";

// `NativeActivity.nEvent` codes (mirrored in NativeActivity.java).
const EV_START: jint = 0;
const EV_RESUME: jint = 1;
const EV_PAUSE: jint = 2;
const EV_STOP: jint = 3;
const EV_LOW_MEMORY: jint = 4;
const EV_CONFIGURATION: jint = 5;
const EV_FOCUS: jint = 6;
const EV_REDRAW: jint = 7;
const EV_SURFACE_DESTROYED: jint = 8;
const EV_INPUT_QUEUE_DESTROYED: jint = 9;

// `NativeActivity.fromNative` requests (mirrored in NativeActivity.java).
const REQ_FINISH: jint = 0;
const REQ_WINDOW_FORMAT: jint = 1;
const REQ_WINDOW_FLAGS: jint = 2;
const REQ_SHOW_IME: jint = 3;
const REQ_HIDE_IME: jint = 4;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ANativeActivity_finish" => finish as *const () as usize,
        b"ANativeActivity_setWindowFormat" => set_window_format as *const () as usize,
        b"ANativeActivity_setWindowFlags" => set_window_flags as *const () as usize,
        b"ANativeActivity_showSoftInput" => show_soft_input as *const () as usize,
        b"ANativeActivity_hideSoftInput" => hide_soft_input as *const () as usize,
        _ => return None,
    })
}

/// Binds `NativeActivity`'s natives (its `nLoad` is `natives/ndk.rs`'s).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let m = |name: &str, sig: &str, f: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr: f,
    };
    env.register_native_methods(
        NATIVE_ACTIVITY,
        &[
            m(
                "nCreate",
                "(JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ILandroid/content/res/AssetManager;[B)J",
                create as *mut c_void,
            ),
            m("nEvent", "(JII)V", event as *mut c_void),
            m("nDestroy", "(J)V", destroy as *mut c_void),
            m("nSaveInstanceState", "(J)[B", save_state as *mut c_void),
            m(
                "nSurfaceCreated",
                "(JLandroid/view/Surface;)V",
                surface_created as *mut c_void,
            ),
            m("nSurfaceChanged", "(J)V", surface_changed as *mut c_void),
            m(
                "nInputQueueCreated",
                "(JLjava/lang/Object;)J",
                input_queue_created as *mut c_void,
            ),
            m(
                "nContentRectChanged",
                "(JIIII)V",
                content_rect as *mut c_void,
            ),
        ],
    )
}

type Cb = Option<unsafe extern "C" fn(*mut ANativeActivity)>;
type WindowCb = Option<unsafe extern "C" fn(*mut ANativeActivity, *mut c_void)>;

/// `ANativeActivityCallbacks`, filled in by the library.
#[repr(C)]
struct Callbacks {
    on_start: Cb,
    on_resume: Cb,
    on_save_instance_state:
        Option<unsafe extern "C" fn(*mut ANativeActivity, *mut usize) -> *mut c_void>,
    on_pause: Cb,
    on_stop: Cb,
    on_destroy: Cb,
    on_window_focus_changed: Option<unsafe extern "C" fn(*mut ANativeActivity, c_int)>,
    on_native_window_created: WindowCb,
    on_native_window_resized: WindowCb,
    on_native_window_redraw_needed: WindowCb,
    on_native_window_destroyed: WindowCb,
    on_input_queue_created: WindowCb,
    on_input_queue_destroyed: WindowCb,
    on_content_rect_changed: Option<unsafe extern "C" fn(*mut ANativeActivity, *const [i32; 4])>,
    on_configuration_changed: Cb,
    on_low_memory: Cb,
}

/// `ANativeActivity`.
#[repr(C)]
struct ANativeActivity {
    callbacks: *mut Callbacks,
    vm: *mut sys::JavaVM,
    env: *mut sys::JNIEnv,
    clazz: sys::jobject,
    internal_data_path: *const c_char,
    external_data_path: *const c_char,
    sdk_version: i32,
    instance: *mut c_void,
    asset_manager: *mut c_void,
    obb_path: *const c_char,
}

/// The `NativeActivity` handle: the struct the library sees (first, so the library's
/// `ANativeActivity*` is the handle), and what it points into.
#[repr(C)]
struct Activity {
    native: ANativeActivity,
    callbacks: Callbacks,
    java: GlobalRef,
    _paths: [CString; 3],
    window: *mut c_void,
    window_size: (i32, i32),
    queue: Option<Box<InputQueue>>,
}

/// # Safety
/// `h` is a live handle from [`create`], used on the main thread.
unsafe fn activity<'a>(h: jlong) -> &'a mut Activity {
    // SAFETY: per the contract.
    unsafe { &mut *(h as *mut Activity) }
}

impl Activity {
    fn native(&mut self) -> *mut ANativeActivity {
        &raw mut self.native
    }

    /// Calls a plain callback, if set.
    fn call(&mut self, f: Cb) {
        if let Some(f) = f {
            // SAFETY: the library's callback with its activity.
            unsafe { f(self.native()) };
        }
    }

    fn call_window(&mut self, f: WindowCb, arg: *mut c_void) {
        if let Some(f) = f {
            // SAFETY: as above, with a live window or queue.
            unsafe { f(self.native(), arg) };
        }
    }

    fn destroy_window(&mut self) {
        if self.window.is_null() {
            return;
        }
        let w = std::mem::replace(&mut self.window, ptr::null_mut());
        self.call_window(self.callbacks.on_native_window_destroyed, w);
        // SAFETY: our reference to a live window.
        unsafe { release_window(w) };
    }

    fn destroy_queue(&mut self) {
        if let Some(mut q) = self.queue.take() {
            let p = ptr::from_mut(&mut *q).cast();
            self.call_window(self.callbacks.on_input_queue_destroyed, p);
        }
    }
}

fn string_or_empty(env: &mut JNIEnv, s: &JString) -> CString {
    if s.is_null() {
        return CString::default();
    }
    env.get_string(s)
        .ok()
        .and_then(|s| CString::new(String::from(s)).ok())
        .unwrap_or_default()
}

/// `NativeActivity.nCreate`: builds the `ANativeActivity` and calls `func` of the library
/// `lib` (from `nLoad`). Returns the handle, or 0 (with an exception) on failure.
#[allow(clippy::too_many_arguments)]
extern "system" fn create<'l>(
    mut env: JNIEnv<'l>,
    this: JObject<'l>,
    lib: jlong,
    func: JString<'l>,
    internal: JString<'l>,
    external: JString<'l>,
    obb: JString<'l>,
    sdk: jint,
    assets: JObject<'l>,
    saved: JByteArray<'l>,
) -> jlong {
    let func: String = match env.get_string(&func) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    let on_create = if crate::arm64_bridge::is_activity_handle(lib) {
        // An arm64 library: host code that runs the guest's function.
        crate::arm64_bridge::activity_on_create(lib, &func).ok_or("the ARM library")
    } else {
        // SAFETY: `nLoad` returned this library, and libraries are never unloaded.
        let lib = unsafe { &*(lib as *const crate::ndk::Library) };
        crate::ndk::lookup_from(lib, func.as_bytes()).ok_or(&*lib.file_name)
    };
    let on_create = match on_create {
        Ok(f) => f,
        Err(file) => {
            let _ = env.throw_new(
                "java/lang/UnsatisfiedLinkError",
                format!("{file}: {func} not found"),
            );
            return 0;
        }
    };
    // The main thread's looper, watched by the main MessageQueue, for the activity's
    // input queue and the app's own fds.
    looper::java_thread_looper();
    let Ok(java) = env.new_global_ref(&this) else {
        return 0;
    };
    let paths = [
        string_or_empty(&mut env, &internal),
        string_or_empty(&mut env, &external),
        string_or_empty(&mut env, &obb),
    ];
    // SAFETY: the caller's live AssetManager reference.
    let assets = unsafe { asset_manager(&env, &assets) };
    let saved = if saved.is_null() {
        None
    } else {
        env.convert_byte_array(&saved).ok()
    };
    let vm = VM
        .get()
        .map_or(ptr::null_mut(), |vm| vm.get_java_vm_pointer());
    let mut a = Box::new(Activity {
        native: ANativeActivity {
            callbacks: ptr::null_mut(),
            vm,
            env: env.get_raw(),
            clazz: java.as_obj().as_raw(),
            internal_data_path: paths[0].as_ptr(),
            external_data_path: paths[1].as_ptr(),
            sdk_version: sdk,
            instance: ptr::null_mut(),
            asset_manager: assets,
            obb_path: paths[2].as_ptr(),
        },
        // SAFETY: all-None callbacks (null function pointers).
        callbacks: unsafe { std::mem::zeroed() },
        java,
        _paths: paths,
        window: ptr::null_mut(),
        window_size: (0, 0),
        queue: None,
    });
    a.native.callbacks = &raw mut a.callbacks;
    type OnCreate = unsafe extern "C" fn(*mut ANativeActivity, *mut c_void, usize);
    let (state, len) = saved.as_ref().map_or((ptr::null_mut(), 0), |s| {
        (s.as_ptr().cast_mut().cast(), s.len())
    });
    // SAFETY: the library's ANativeActivity_onCreate (by name) with our activity; the
    // saved state stays valid for the call.
    unsafe { std::mem::transmute::<usize, OnCreate>(on_create)(a.native(), state, len) };
    Box::into_raw(a) as jlong
}

/// `NativeActivity.nEvent`: a lifecycle change with no data.
extern "system" fn event(_: JNIEnv, _: JObject, h: jlong, what: jint, arg: jint) {
    if h == 0 {
        return;
    }
    // SAFETY: a live handle on the main thread.
    let a = unsafe { activity(h) };
    let c = &a.callbacks;
    match what {
        EV_START => a.call(c.on_start),
        EV_RESUME => a.call(c.on_resume),
        EV_PAUSE => a.call(c.on_pause),
        EV_STOP => a.call(c.on_stop),
        EV_LOW_MEMORY => a.call(c.on_low_memory),
        EV_CONFIGURATION => a.call(c.on_configuration_changed),
        EV_FOCUS => {
            if let Some(f) = c.on_window_focus_changed {
                // SAFETY: the library's callback with its activity.
                unsafe { f(a.native(), arg) };
            }
        }
        EV_REDRAW if !a.window.is_null() => {
            a.call_window(c.on_native_window_redraw_needed, a.window)
        }
        EV_SURFACE_DESTROYED => a.destroy_window(),
        EV_INPUT_QUEUE_DESTROYED => a.destroy_queue(),
        _ => {}
    }
}

/// `NativeActivity.nDestroy`: the window and queue go first, then `onDestroy`; the handle
/// is freed.
extern "system" fn destroy(_: JNIEnv, _: JObject, h: jlong) {
    if h == 0 {
        return;
    }
    // SAFETY: a live handle on the main thread, not used afterwards.
    let mut a = unsafe { Box::from_raw(h as *mut Activity) };
    a.destroy_window();
    a.destroy_queue();
    let f = a.callbacks.on_destroy;
    a.call(f);
}

/// `NativeActivity.nSaveInstanceState`: the library's saved state, or null.
extern "system" fn save_state<'l>(env: JNIEnv<'l>, _: JObject<'l>, h: jlong) -> jbyteArray {
    if h == 0 {
        return ptr::null_mut();
    }
    // SAFETY: a live handle on the main thread.
    let a = unsafe { activity(h) };
    let Some(f) = a.callbacks.on_save_instance_state else {
        return ptr::null_mut();
    };
    let mut len = 0usize;
    // SAFETY: the library's callback; it returns a malloc'd buffer of `len` bytes or null.
    let p = unsafe { f(a.native(), &mut len) };
    if p.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: as above.
    let bytes = unsafe { std::slice::from_raw_parts(p.cast::<u8>(), len) };
    let out = env.byte_array_from_slice(bytes);
    // SAFETY: the library allocated it with malloc (glibc's, through the shim).
    unsafe { ::libc::free(p) };
    out.map_or(ptr::null_mut(), |a| a.into_raw())
}

/// `NativeActivity.nSurfaceCreated`: a window on the content surface.
extern "system" fn surface_created<'l>(
    env: JNIEnv<'l>,
    _: JObject<'l>,
    h: jlong,
    surface: JObject<'l>,
) {
    if h == 0 {
        return;
    }
    // SAFETY: a live handle on the main thread.
    let a = unsafe { activity(h) };
    a.destroy_window();
    // SAFETY: the calling thread's env and a live Surface reference.
    let w = unsafe { window::from_surface(env.get_raw(), surface.as_raw()) };
    if w.is_null() {
        return;
    }
    a.window = w;
    // SAFETY: a live window.
    a.window_size = unsafe { window::size_of(w) };
    a.call_window(a.callbacks.on_native_window_created, w);
}

/// `NativeActivity.nSurfaceChanged`: the content surface may have a new size.
extern "system" fn surface_changed(_: JNIEnv, _: JObject, h: jlong) {
    if h == 0 {
        return;
    }
    // SAFETY: a live handle on the main thread.
    let a = unsafe { activity(h) };
    if a.window.is_null() {
        return;
    }
    // SAFETY: a live window.
    let size = unsafe { window::size_of(a.window) };
    if size != a.window_size {
        a.window_size = size;
        a.call_window(a.callbacks.on_native_window_resized, a.window);
    }
}

/// `NativeActivity.nInputQueueCreated`: a queue fed by `view` (the content view); returns
/// it for the view.
extern "system" fn input_queue_created<'l>(
    env: JNIEnv<'l>,
    _: JObject<'l>,
    h: jlong,
    view: JObject<'l>,
) -> jlong {
    if h == 0 {
        return 0;
    }
    // SAFETY: a live handle on the main thread.
    let a = unsafe { activity(h) };
    a.destroy_queue();
    let Ok(view) = env.new_global_ref(&view) else {
        return 0;
    };
    let mut q = match InputQueue::new(view) {
        Ok(q) => Box::new(q),
        Err(e) => {
            eprintln!("E/droiduin: NativeActivity input queue: {e}");
            return 0;
        }
    };
    let p: *mut InputQueue = &mut *q;
    a.queue = Some(q);
    a.call_window(a.callbacks.on_input_queue_created, p.cast());
    p as jlong
}

/// `NativeActivity.nContentRectChanged`.
extern "system" fn content_rect(
    _: JNIEnv,
    _: JObject,
    h: jlong,
    left: jint,
    top: jint,
    right: jint,
    bottom: jint,
) {
    if h == 0 {
        return;
    }
    // SAFETY: a live handle on the main thread.
    let a = unsafe { activity(h) };
    if let Some(f) = a.callbacks.on_content_rect_changed {
        let rect = [left, top, right, bottom];
        // SAFETY: the library's callback; the rect lives for the call.
        unsafe { f(a.native(), &rect) };
    }
}

/// Asks the main thread for `what` through `NativeActivity.fromNative`.
///
/// # Safety
/// `a` is a live `ANativeActivity*` from [`create`].
unsafe fn request(a: *mut ANativeActivity, what: jint, x: jint, y: jint) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    // SAFETY: per the contract: `Activity` starts with the `ANativeActivity`.
    let java = unsafe { &(*(a as *const Activity)).java };
    let r = env.call_method(
        java.as_obj(),
        "fromNative",
        "(III)V",
        &[JValue::Int(what), JValue::Int(x), JValue::Int(y)],
    );
    if r.is_err() {
        clear(&mut env);
    }
}

/// # Safety
/// `a` is a live activity.
unsafe extern "C" fn finish(a: *mut ANativeActivity) {
    // SAFETY: per the contract.
    unsafe { request(a, REQ_FINISH, 0, 0) };
}

/// # Safety
/// `a` is a live activity.
unsafe extern "C" fn set_window_format(a: *mut ANativeActivity, format: i32) {
    // SAFETY: per the contract.
    unsafe { request(a, REQ_WINDOW_FORMAT, format, 0) };
}

/// # Safety
/// `a` is a live activity.
unsafe extern "C" fn set_window_flags(a: *mut ANativeActivity, add: u32, remove: u32) {
    // SAFETY: per the contract.
    unsafe { request(a, REQ_WINDOW_FLAGS, add as jint, remove as jint) };
}

/// # Safety
/// `a` is a live activity.
unsafe extern "C" fn show_soft_input(a: *mut ANativeActivity, flags: u32) {
    // SAFETY: per the contract.
    unsafe { request(a, REQ_SHOW_IME, flags as jint, 0) };
}

/// # Safety
/// `a` is a live activity.
unsafe extern "C" fn hide_soft_input(a: *mut ANativeActivity, flags: u32) {
    // SAFETY: per the contract.
    unsafe { request(a, REQ_HIDE_IME, flags as jint, 0) };
}
