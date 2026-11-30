//! `AInputQueue` and the `AInputEvent` / `AMotionEvent` / `AKeyEvent` accessors
//! (libandroid), fed by a `NativeActivity`'s content view (`droiduin.ndk.NativeContentView`)
//! with the same `MotionEvent`s and `KeyEvent`s Java views get.
//!
//! The view copies each event's fields into one native call ([`motion`] / [`key`]), which
//! queues an [`InputEvent`] and signals the queue's eventfd; the app's thread watches that
//! fd through `AInputQueue_attachLooper` and takes events with `AInputQueue_getEvent`, as
//! from Android's input channel. Events are independent of the queue (`AInputEvent*` is a
//! boxed [`InputEvent`]), freed by `AInputQueue_finishEvent`. A key the app finishes
//! unhandled goes back to the view on the main thread, which applies the framework's
//! fallbacks (Escape as Back, Back finishing the Activity), as Android's dispatcher does
//! after the app's input stage. No IME stage: `AInputQueue_preDispatchEvent` returns 0.
//!
//! No batching: motion events carry no history (`getHistorySize` 0).
//!
//! Spec reference: NDK `android/input.h` @ android-15.0.0_r36.

use std::{
    collections::VecDeque,
    ffi::{c_int, c_void},
    os::fd::{AsRawFd, FromRawFd, OwnedFd},
    sync::Mutex,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{GlobalRef, JClass, JFloatArray, JIntArray, JValue},
    sys::{jfloat, jint, jlong},
};

use super::{
    android::{VM, clear},
    looper::{Callback, EVENT_INPUT, looper},
};

const CONTENT_VIEW: &str = "droiduin/ndk/NativeContentView";

const TYPE_KEY: i32 = 1;
const TYPE_MOTION: i32 = 2;
/// Axes per pointer from Java: `AXIS_X` (0) through `AXIS_RELATIVE_Y` (28, a captured
/// pointer's delta), by axis id.
const AXES: usize = 29;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AInputQueue_attachLooper" => attach_looper as *const () as usize,
        b"AInputQueue_detachLooper" => detach_looper as *const () as usize,
        b"AInputQueue_hasEvents" => has_events as *const () as usize,
        b"AInputQueue_getEvent" => get_event as *const () as usize,
        b"AInputQueue_preDispatchEvent" => pre_dispatch as *const () as usize,
        b"AInputQueue_finishEvent" => finish_event as *const () as usize,
        b"AInputEvent_getType" => event_type as *const () as usize,
        b"AInputEvent_getDeviceId" => device_id as *const () as usize,
        b"AInputEvent_getSource" => source as *const () as usize,
        b"AInputEvent_release" => release as *const () as usize,
        b"AKeyEvent_getAction" => key_action as *const () as usize,
        b"AKeyEvent_getFlags" => key_flags as *const () as usize,
        b"AKeyEvent_getKeyCode" => key_code as *const () as usize,
        b"AKeyEvent_getScanCode" => key_scan_code as *const () as usize,
        b"AKeyEvent_getMetaState" => key_meta as *const () as usize,
        b"AKeyEvent_getRepeatCount" => key_repeat as *const () as usize,
        b"AKeyEvent_getDownTime" => key_down_time as *const () as usize,
        b"AKeyEvent_getEventTime" => key_event_time as *const () as usize,
        b"AMotionEvent_getAction" => motion_action as *const () as usize,
        b"AMotionEvent_getActionButton" => motion_action_button as *const () as usize,
        b"AMotionEvent_getFlags" => motion_flags as *const () as usize,
        b"AMotionEvent_getMetaState" => motion_meta as *const () as usize,
        b"AMotionEvent_getButtonState" => motion_buttons as *const () as usize,
        b"AMotionEvent_getEdgeFlags" => motion_edges as *const () as usize,
        b"AMotionEvent_getDownTime" => motion_down_time as *const () as usize,
        b"AMotionEvent_getEventTime" => motion_event_time as *const () as usize,
        b"AMotionEvent_getXOffset" => x_offset as *const () as usize,
        b"AMotionEvent_getYOffset" => y_offset as *const () as usize,
        b"AMotionEvent_getXPrecision" => x_precision as *const () as usize,
        b"AMotionEvent_getYPrecision" => y_precision as *const () as usize,
        b"AMotionEvent_getPointerCount" => pointer_count as *const () as usize,
        b"AMotionEvent_getPointerId" => pointer_id as *const () as usize,
        b"AMotionEvent_getToolType" => tool_type as *const () as usize,
        b"AMotionEvent_getRawX" => raw_x as *const () as usize,
        b"AMotionEvent_getRawY" => raw_y as *const () as usize,
        b"AMotionEvent_getX" => axis_x as *const () as usize,
        b"AMotionEvent_getY" => axis_y as *const () as usize,
        b"AMotionEvent_getPressure" => axis_pressure as *const () as usize,
        b"AMotionEvent_getSize" => axis_size as *const () as usize,
        b"AMotionEvent_getTouchMajor" => axis_touch_major as *const () as usize,
        b"AMotionEvent_getTouchMinor" => axis_touch_minor as *const () as usize,
        b"AMotionEvent_getToolMajor" => axis_tool_major as *const () as usize,
        b"AMotionEvent_getToolMinor" => axis_tool_minor as *const () as usize,
        b"AMotionEvent_getOrientation" => axis_orientation as *const () as usize,
        b"AMotionEvent_getAxisValue" => axis_value as *const () as usize,
        b"AMotionEvent_getClassification" => classification as *const () as usize,
        b"AMotionEvent_getHistorySize" => history_size as *const () as usize,
        // No history: every historical sample is out of range.
        b"AMotionEvent_getHistoricalEventTime" => no_history_time as *const () as usize,
        b"AMotionEvent_getHistoricalRawX"
        | b"AMotionEvent_getHistoricalRawY"
        | b"AMotionEvent_getHistoricalX"
        | b"AMotionEvent_getHistoricalY"
        | b"AMotionEvent_getHistoricalPressure"
        | b"AMotionEvent_getHistoricalSize"
        | b"AMotionEvent_getHistoricalTouchMajor"
        | b"AMotionEvent_getHistoricalTouchMinor"
        | b"AMotionEvent_getHistoricalToolMajor"
        | b"AMotionEvent_getHistoricalToolMinor"
        | b"AMotionEvent_getHistoricalOrientation"
        | b"AMotionEvent_getHistoricalAxisValue" => no_history_value as *const () as usize,
        _ => return None,
    })
}

/// Binds `NativeContentView`'s natives.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    env.register_native_methods(
        CONTENT_VIEW,
        &[
            NativeMethod {
                name: "nMotion".into(),
                sig: "(JIIIIIIIIJJFFFFI[I[F)V".into(),
                fn_ptr: motion as *mut c_void,
            },
            NativeMethod {
                name: "nKey".into(),
                sig: "(JIIIIIIIIJJ)V".into(),
                fn_ptr: key as *mut c_void,
            },
        ],
    )
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Key {
    device_id: i32,
    source: i32,
    action: i32,
    flags: i32,
    key_code: i32,
    scan_code: i32,
    meta_state: i32,
    repeat_count: i32,
    down_time: i64,
    event_time: i64,
}

pub(super) struct Pointer {
    id: i32,
    tool_type: i32,
    axes: [f32; AXES],
}

pub(super) struct Motion {
    device_id: i32,
    source: i32,
    action: i32,
    action_button: i32,
    flags: i32,
    edge_flags: i32,
    meta_state: i32,
    button_state: i32,
    /// Window minus raw (screen) coordinates.
    x_offset: f32,
    y_offset: f32,
    x_precision: f32,
    y_precision: f32,
    down_time: i64,
    event_time: i64,
    pointers: Vec<Pointer>,
}

/// An `AInputEvent*`.
pub(super) enum InputEvent {
    Key(Key),
    Motion(Motion),
}

/// An `AInputQueue*`: events from the main thread for the app's thread.
pub(super) struct InputQueue {
    /// Readable while events are pending.
    fd: OwnedFd,
    pending: Mutex<VecDeque<Box<InputEvent>>>,
    /// The `NativeContentView`, for keys the app did not handle.
    view: GlobalRef,
}

impl InputQueue {
    pub(super) fn new(view: GlobalRef) -> std::io::Result<InputQueue> {
        // SAFETY: a new eventfd, owned from here on.
        let fd = unsafe { ::libc::eventfd(0, ::libc::EFD_NONBLOCK | ::libc::EFD_CLOEXEC) };
        if fd < 0 {
            return Err(std::io::Error::last_os_error());
        }
        Ok(InputQueue {
            // SAFETY: just created.
            fd: unsafe { OwnedFd::from_raw_fd(fd) },
            pending: Mutex::new(VecDeque::new()),
            view,
        })
    }

    fn pending(&self) -> std::sync::MutexGuard<'_, VecDeque<Box<InputEvent>>> {
        self.pending.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub(super) fn push(&self, e: InputEvent) {
        let mut q = self.pending();
        q.push_back(Box::new(e));
        let one = 1u64;
        // SAFETY: 8 bytes to our eventfd. Under the lock, so `pop` cannot drain this
        // signal without seeing the event.
        unsafe { ::libc::write(self.fd.as_raw_fd(), (&raw const one).cast(), 8) };
    }

    fn pop(&self) -> Option<Box<InputEvent>> {
        let mut q = self.pending();
        let e = q.pop_front();
        if q.is_empty() {
            let mut n = 0u64;
            // SAFETY: reads our nonblocking eventfd: the fd stops being readable.
            unsafe { ::libc::read(self.fd.as_raw_fd(), (&raw mut n).cast(), 8) };
        }
        e
    }
}

/// # Safety
/// `q` is a live queue.
unsafe fn queue<'a>(q: *const c_void) -> &'a InputQueue {
    // SAFETY: per the contract.
    unsafe { &*(q as *const InputQueue) }
}

/// # Safety
/// `l` is a live looper, `q` a live queue.
unsafe extern "C" fn attach_looper(
    q: *mut c_void,
    l: *mut c_void,
    ident: c_int,
    callback: Option<Callback>,
    data: *mut c_void,
) {
    // SAFETY: per the contract.
    let (q, l) = unsafe { (queue(q), looper(l)) };
    l.add(q.fd.as_raw_fd(), ident, EVENT_INPUT, callback, data);
}

/// # Safety
/// `q` is a live queue, attached to the calling thread's looper.
unsafe extern "C" fn detach_looper(q: *mut c_void) {
    let l = super::looper::current();
    if !l.is_null() {
        // SAFETY: per the contract; the thread's live looper.
        unsafe { (*l).remove(queue(q).fd.as_raw_fd(), None) };
    }
}

/// # Safety
/// `q` is a live queue.
unsafe extern "C" fn has_events(q: *mut c_void) -> i32 {
    // SAFETY: per the contract.
    !unsafe { queue(q) }.pending().is_empty() as i32
}

/// # Safety
/// `q` is a live queue; `out` writable.
unsafe extern "C" fn get_event(q: *mut c_void, out: *mut *mut InputEvent) -> i32 {
    // SAFETY: per the contract.
    let e = unsafe { queue(q) }.pop();
    let found = e.is_some();
    // SAFETY: per the contract.
    unsafe { *out = e.map_or(std::ptr::null_mut(), Box::into_raw) };
    if found { 0 } else { -::libc::EAGAIN }
}

extern "C" fn pre_dispatch(_q: *mut c_void, _e: *mut InputEvent) -> i32 {
    0
}

/// # Safety
/// `q` is a live queue; `e` an event from it, not used afterwards.
unsafe extern "C" fn finish_event(q: *mut c_void, e: *mut InputEvent, handled: c_int) {
    if e.is_null() {
        return;
    }
    // SAFETY: per the contract; it came from Box::into_raw.
    let e = unsafe { Box::from_raw(e) };
    if let (InputEvent::Key(k), 0) = (&*e, handled) {
        // SAFETY: per the contract.
        unhandled_key(unsafe { queue(q) }, k);
    }
}

/// Hands a key the app did not handle back to the view, for the framework's fallbacks.
fn unhandled_key(q: &InputQueue, k: &Key) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    let i = JValue::Int;
    let r = env.call_method(
        q.view.as_obj(),
        "onUnhandledKey",
        "(IIIIIIIIJJ)V",
        &[
            i(k.action),
            i(k.key_code),
            i(k.scan_code),
            i(k.meta_state),
            i(k.repeat_count),
            i(k.flags),
            i(k.device_id),
            i(k.source),
            JValue::Long(k.down_time / 1_000_000),
            JValue::Long(k.event_time),
        ],
    );
    if r.is_err() {
        clear(&mut env);
    }
}

/// # Safety
/// `e` is a live event from [`get_event`].
unsafe fn ev<'a>(e: *const InputEvent) -> &'a InputEvent {
    // SAFETY: per the contract.
    unsafe { &*e }
}

/// # Safety
/// As [`ev`].
unsafe extern "C" fn event_type(e: *const InputEvent) -> i32 {
    // SAFETY: per the contract.
    match unsafe { ev(e) } {
        InputEvent::Key(_) => TYPE_KEY,
        InputEvent::Motion(_) => TYPE_MOTION,
    }
}

/// # Safety
/// As [`ev`].
unsafe extern "C" fn device_id(e: *const InputEvent) -> i32 {
    // SAFETY: per the contract.
    match unsafe { ev(e) } {
        InputEvent::Key(k) => k.device_id,
        InputEvent::Motion(m) => m.device_id,
    }
}

/// # Safety
/// As [`ev`].
unsafe extern "C" fn source(e: *const InputEvent) -> i32 {
    // SAFETY: per the contract.
    match unsafe { ev(e) } {
        InputEvent::Key(k) => k.source,
        InputEvent::Motion(m) => m.source,
    }
}

/// `AInputEvent_release`: for events from `A*Event_fromJava`, which are not made here, so
/// only a queue's events can reach it; those belong to `finishEvent`.
extern "C" fn release(_e: *const InputEvent) {}

/// Accessors of one kind's field: a key or motion field, 0 for the other kind.
macro_rules! getters {
    ($kind:ident: $($name:ident -> $t:ty = $f:ident;)*) => {$(
        /// # Safety
        /// `e` is a live event.
        unsafe extern "C" fn $name(e: *const InputEvent) -> $t {
            // SAFETY: per the contract.
            match unsafe { ev(e) } {
                InputEvent::$kind(x) => x.$f as $t,
                #[allow(unreachable_patterns)]
                _ => <$t>::default(),
            }
        }
    )*};
}

getters! { Key:
    key_action -> i32 = action;
    key_flags -> i32 = flags;
    key_code -> i32 = key_code;
    key_scan_code -> i32 = scan_code;
    key_meta -> i32 = meta_state;
    key_repeat -> i32 = repeat_count;
    key_down_time -> i64 = down_time;
    key_event_time -> i64 = event_time;
}

getters! { Motion:
    motion_action -> i32 = action;
    motion_action_button -> i32 = action_button;
    motion_flags -> i32 = flags;
    motion_meta -> i32 = meta_state;
    motion_buttons -> i32 = button_state;
    motion_edges -> i32 = edge_flags;
    motion_down_time -> i64 = down_time;
    motion_event_time -> i64 = event_time;
    x_offset -> f32 = x_offset;
    y_offset -> f32 = y_offset;
    x_precision -> f32 = x_precision;
    y_precision -> f32 = y_precision;
}

/// # Safety
/// `e` is a live event.
unsafe fn pointer<'a>(e: *const InputEvent, i: usize) -> Option<(&'a Motion, &'a Pointer)> {
    // SAFETY: per the contract.
    match unsafe { ev(e) } {
        InputEvent::Motion(m) => m.pointers.get(i).map(|p| (m, p)),
        InputEvent::Key(_) => None,
    }
}

/// # Safety
/// `e` is a live event.
unsafe extern "C" fn pointer_count(e: *const InputEvent) -> usize {
    // SAFETY: per the contract.
    match unsafe { ev(e) } {
        InputEvent::Motion(m) => m.pointers.len(),
        InputEvent::Key(_) => 0,
    }
}

/// # Safety
/// `e` is a live event.
unsafe extern "C" fn pointer_id(e: *const InputEvent, i: usize) -> i32 {
    // SAFETY: per the contract.
    unsafe { pointer(e, i) }.map_or(-1, |(_, p)| p.id)
}

/// # Safety
/// `e` is a live event.
unsafe extern "C" fn tool_type(e: *const InputEvent, i: usize) -> i32 {
    // SAFETY: per the contract.
    unsafe { pointer(e, i) }.map_or(0, |(_, p)| p.tool_type)
}

/// # Safety
/// `e` is a live event.
unsafe extern "C" fn axis_value(e: *const InputEvent, axis: i32, i: usize) -> f32 {
    // SAFETY: per the contract.
    unsafe { pointer(e, i) }
        .and_then(|(_, p)| p.axes.get(usize::try_from(axis).ok()?).copied())
        .unwrap_or(0.0)
}

/// # Safety
/// `e` is a live event.
unsafe extern "C" fn raw_x(e: *const InputEvent, i: usize) -> f32 {
    // SAFETY: per the contract.
    unsafe { pointer(e, i) }.map_or(0.0, |(m, p)| p.axes[0] - m.x_offset)
}

/// # Safety
/// `e` is a live event.
unsafe extern "C" fn raw_y(e: *const InputEvent, i: usize) -> f32 {
    // SAFETY: per the contract.
    unsafe { pointer(e, i) }.map_or(0.0, |(m, p)| p.axes[1] - m.y_offset)
}

/// Per-pointer accessors of one axis.
macro_rules! axes {
    ($($name:ident = $axis:expr;)*) => {$(
        /// # Safety
        /// `e` is a live event.
        unsafe extern "C" fn $name(e: *const InputEvent, i: usize) -> f32 {
            // SAFETY: per the contract.
            unsafe { axis_value(e, $axis, i) }
        }
    )*};
}

axes! {
    axis_x = 0;
    axis_y = 1;
    axis_pressure = 2;
    axis_size = 3;
    axis_touch_major = 4;
    axis_touch_minor = 5;
    axis_tool_major = 6;
    axis_tool_minor = 7;
    axis_orientation = 8;
}

extern "C" fn classification(_e: *const InputEvent) -> i32 {
    0 // AMOTION_EVENT_CLASSIFICATION_NONE
}

extern "C" fn history_size(_e: *const InputEvent) -> usize {
    0
}

extern "C" fn no_history_time() -> i64 {
    0
}

extern "C" fn no_history_value() -> f32 {
    0.0
}

// ---- from the content view ----

/// `NativeContentView.nMotion`: queues a motion event of `count` pointers. `pointers` holds
/// (id, tool type) per pointer, `axes` [`AXES`] values per pointer.
#[allow(clippy::too_many_arguments)]
extern "system" fn motion<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    q: jlong,
    action: jint,
    action_button: jint,
    flags: jint,
    edge_flags: jint,
    meta_state: jint,
    button_state: jint,
    device_id: jint,
    source: jint,
    down_time_ms: jlong,
    event_time: jlong,
    x_offset: jfloat,
    y_offset: jfloat,
    x_precision: jfloat,
    y_precision: jfloat,
    count: jint,
    pointers: JIntArray<'l>,
    axes: JFloatArray<'l>,
) {
    if q == 0 || count <= 0 {
        return;
    }
    let n = count as usize;
    let mut ids = vec![0; n * 2];
    let mut values = vec![0.0; n * AXES];
    if env.get_int_array_region(&pointers, 0, &mut ids).is_err()
        || env.get_float_array_region(&axes, 0, &mut values).is_err()
    {
        return;
    }
    let pointers = (0..n)
        .map(|i| Pointer {
            id: ids[2 * i],
            tool_type: ids[2 * i + 1],
            axes: values[i * AXES..(i + 1) * AXES]
                .try_into()
                .expect("AXES values"),
        })
        .collect();
    // SAFETY: the view's live queue (it drops its pointer before the queue is freed).
    unsafe { queue(q as *const c_void) }.push(InputEvent::Motion(Motion {
        device_id,
        source,
        action,
        action_button,
        flags,
        edge_flags,
        meta_state,
        button_state,
        x_offset,
        y_offset,
        x_precision,
        y_precision,
        down_time: down_time_ms.saturating_mul(1_000_000),
        event_time,
        pointers,
    }));
}

/// `NativeContentView.nKey`: queues a key event.
#[allow(clippy::too_many_arguments)]
extern "system" fn key<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    q: jlong,
    action: jint,
    key_code: jint,
    scan_code: jint,
    meta_state: jint,
    repeat_count: jint,
    flags: jint,
    device_id: jint,
    source: jint,
    down_time_ms: jlong,
    event_time: jlong,
) {
    if q == 0 {
        return;
    }
    // SAFETY: as in `motion`.
    unsafe { queue(q as *const c_void) }.push(InputEvent::Key(Key {
        device_id,
        source,
        action,
        flags,
        key_code,
        scan_code,
        meta_state,
        repeat_count,
        down_time: down_time_ms.saturating_mul(1_000_000),
        event_time,
    }));
}
