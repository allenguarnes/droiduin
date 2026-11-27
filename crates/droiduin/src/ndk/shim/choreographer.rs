//! `AChoreographer` (libandroid) on our frame clock: the main thread's `Choreographer`
//! (`droiduin.view.Frames`, paced by Wayland frame callbacks, else 60 Hz).
//!
//! An `AChoreographer*` belongs to a thread with an `ALooper`. Posting a callback asks the
//! main thread for one frame (`droiduin.ndk.NativeFrames.request`, at most one request in
//! flight); the frame's time comes back through `NativeFrames.nFrame`, which wakes the
//! owner's looper through an eventfd, and the due callbacks run there with that frame
//! time. Delayed callbacks wait for the first frame at or after their due time. Vsync
//! callbacks get one frame timeline: the frame time, its deadline and presentation one
//! frame interval later. Refresh-rate callbacks are accepted and never called (the rate
//! does not change).
//!
//! Choreographers are never freed (one per thread that asks, as Android keeps one per
//! looper thread), so a frame the main thread reports late never finds a dangling one.
//!
//! Spec reference: NDK `android/choreographer.h` @ android-15.0.0_r36.

use std::{
    cell::Cell,
    ffi::{c_int, c_long, c_void},
    os::fd::{AsRawFd, FromRawFd, OwnedFd},
    ptr,
    sync::Mutex,
    time::{Duration, Instant},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JValue},
    sys::jlong,
};

use super::{
    android::{VM, clear},
    looper::{EVENT_INPUT, Looper, current},
};

const NATIVE_FRAMES: &str = "droiduin/ndk/NativeFrames";
/// The frame interval reported to vsync callbacks.
pub(super) const FRAME_NANOS: i64 = 16_666_667;

type FrameCallback = unsafe extern "C" fn(c_long, *mut c_void);
type FrameCallback64 = unsafe extern "C" fn(i64, *mut c_void);
type VsyncCallback = unsafe extern "C" fn(*const FrameData, *mut c_void);

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AChoreographer_getInstance" => get_instance as *const () as usize,
        b"AChoreographer_postFrameCallback" => post_frame as *const () as usize,
        b"AChoreographer_postFrameCallbackDelayed" => post_frame_delayed as *const () as usize,
        b"AChoreographer_postFrameCallback64" => post_frame64 as *const () as usize,
        b"AChoreographer_postFrameCallbackDelayed64" => post_frame_delayed64 as *const () as usize,
        b"AChoreographer_postVsyncCallback" => post_vsync as *const () as usize,
        b"AChoreographer_registerRefreshRateCallback"
        | b"AChoreographer_unregisterRefreshRateCallback" => {
            refresh_rate_callback as *const () as usize
        }
        b"AChoreographerFrameCallbackData_getFrameTimeNanos" => frame_time as *const () as usize,
        b"AChoreographerFrameCallbackData_getFrameTimelinesLength" => {
            timelines as *const () as usize
        }
        b"AChoreographerFrameCallbackData_getPreferredFrameTimelineIndex" => {
            preferred_timeline as *const () as usize
        }
        b"AChoreographerFrameCallbackData_getFrameTimelineVsyncId" => {
            vsync_id as *const () as usize
        }
        b"AChoreographerFrameCallbackData_getFrameTimelineExpectedPresentationTimeNanos"
        | b"AChoreographerFrameCallbackData_getFrameTimelineExpectedPresentTimeNanos" => {
            present_time as *const () as usize
        }
        b"AChoreographerFrameCallbackData_getFrameTimelineDeadlineNanos" => {
            deadline as *const () as usize
        }
        _ => return None,
    })
}

/// Binds `NativeFrames.nFrame`.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    env.register_native_methods(
        NATIVE_FRAMES,
        &[NativeMethod {
            name: "nFrame".into(),
            sig: "(JJ)V".into(),
            fn_ptr: frame as *mut c_void,
        }],
    )
}

#[derive(Clone, Copy)]
enum Kind {
    Frame(FrameCallback),
    Frame64(FrameCallback64),
    Vsync(VsyncCallback),
}

#[derive(Clone, Copy)]
struct Pending {
    kind: Kind,
    data: *mut c_void,
    due: Option<Instant>,
}

#[derive(Default)]
struct State {
    pending: Vec<Pending>,
    /// A frame was asked of the main thread and has not come back.
    requested: bool,
    /// The last frame's time (CLOCK_MONOTONIC ns), 0 before the first.
    frame_nanos: i64,
    vsync_id: i64,
}

/// An `AChoreographer*`.
struct Choreographer {
    /// Readable when a frame came back.
    fd: OwnedFd,
    state: Mutex<State>,
}

// SAFETY: `data` pointers are the app's, handed back to it on the owning thread.
unsafe impl Send for Choreographer {}
// SAFETY: as above; the state is under a mutex.
unsafe impl Sync for Choreographer {}

/// `AChoreographerFrameCallbackData`.
pub(super) struct FrameData {
    frame_nanos: i64,
    vsync_id: i64,
}

thread_local! {
    static INSTANCE: Cell<*const Choreographer> = const { Cell::new(ptr::null()) };
}

impl Choreographer {
    fn state(&self) -> std::sync::MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn post(&'static self, kind: Kind, data: *mut c_void, delay_ms: u64) {
        let due = (delay_ms > 0).then(|| Instant::now() + Duration::from_millis(delay_ms));
        let request = {
            let mut s = self.state();
            s.pending.push(Pending { kind, data, due });
            !std::mem::replace(&mut s.requested, true)
        };
        if request {
            self.request();
        }
    }

    /// Asks the main thread for the next frame.
    fn request(&'static self) {
        let Some(vm) = VM.get() else { return };
        let Ok(mut env) = vm.attach_current_thread_permanently() else {
            return;
        };
        let handle = ptr::from_ref(self) as jlong;
        let r = env.call_static_method(NATIVE_FRAMES, "request", "(J)V", &[JValue::Long(handle)]);
        if r.is_err() {
            clear(&mut env);
            self.state().requested = false;
        }
    }

    /// On the owner's looper: runs the callbacks due at the last frame.
    fn run(&'static self) {
        let mut n = 0u64;
        // SAFETY: drains our nonblocking eventfd.
        unsafe { ::libc::read(self.fd.as_raw_fd(), (&raw mut n).cast(), 8) };
        let now = Instant::now();
        let (due, data, again) = {
            let mut s = self.state();
            let (due, later): (Vec<Pending>, Vec<Pending>) = std::mem::take(&mut s.pending)
                .into_iter()
                .partition(|p| p.due.is_none_or(|d| d <= now));
            s.pending = later;
            let again = !s.pending.is_empty() && !std::mem::replace(&mut s.requested, true);
            let data = FrameData {
                frame_nanos: s.frame_nanos,
                vsync_id: s.vsync_id,
            };
            (due, data, again)
        };
        if again {
            self.request();
        }
        for p in due {
            // SAFETY: the app's callbacks with the data it posted.
            unsafe {
                match p.kind {
                    Kind::Frame(f) => f(data.frame_nanos as c_long, p.data),
                    Kind::Frame64(f) => f(data.frame_nanos, p.data),
                    Kind::Vsync(f) => f(&data, p.data),
                }
            }
        }
    }
}

/// The looper callback of a choreographer's eventfd.
unsafe extern "C" fn on_frame(_fd: c_int, _events: c_int, data: *mut c_void) -> c_int {
    // SAFETY: `data` is a leaked (never freed) choreographer.
    unsafe { &*(data as *const Choreographer) }.run();
    1
}

extern "C" fn get_instance() -> *const Choreographer {
    let have = INSTANCE.get();
    if !have.is_null() {
        return have;
    }
    let looper: *const Looper = current();
    if looper.is_null() {
        return ptr::null();
    }
    // SAFETY: a new eventfd, owned from here on.
    let fd = unsafe { ::libc::eventfd(0, ::libc::EFD_NONBLOCK | ::libc::EFD_CLOEXEC) };
    if fd < 0 {
        return ptr::null();
    }
    let c: &'static Choreographer = Box::leak(Box::new(Choreographer {
        // SAFETY: just created.
        fd: unsafe { OwnedFd::from_raw_fd(fd) },
        state: Mutex::default(),
    }));
    // SAFETY: the thread's live looper.
    let added = unsafe { &*looper }.add(
        fd,
        0,
        EVENT_INPUT,
        Some(on_frame),
        ptr::from_ref(c).cast_mut().cast(),
    );
    if added != 1 {
        return ptr::null();
    }
    INSTANCE.set(c);
    c
}

/// # Safety
/// `c` is from [`get_instance`].
unsafe fn ch(c: *const c_void) -> &'static Choreographer {
    // SAFETY: per the contract; choreographers are leaked.
    unsafe { &*(c as *const Choreographer) }
}

/// # Safety
/// `c` is from [`get_instance`].
unsafe extern "C" fn post_frame(c: *const c_void, f: FrameCallback, data: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { ch(c) }.post(Kind::Frame(f), data, 0);
}

/// # Safety
/// `c` is from [`get_instance`].
unsafe extern "C" fn post_frame_delayed(
    c: *const c_void,
    f: FrameCallback,
    data: *mut c_void,
    delay_ms: c_long,
) {
    // SAFETY: per the contract.
    unsafe { ch(c) }.post(Kind::Frame(f), data, delay_ms.max(0) as u64);
}

/// # Safety
/// `c` is from [`get_instance`].
unsafe extern "C" fn post_frame64(c: *const c_void, f: FrameCallback64, data: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { ch(c) }.post(Kind::Frame64(f), data, 0);
}

/// # Safety
/// `c` is from [`get_instance`].
unsafe extern "C" fn post_frame_delayed64(
    c: *const c_void,
    f: FrameCallback64,
    data: *mut c_void,
    delay_ms: u32,
) {
    // SAFETY: per the contract.
    unsafe { ch(c) }.post(Kind::Frame64(f), data, delay_ms as u64);
}

/// # Safety
/// `c` is from [`get_instance`].
unsafe extern "C" fn post_vsync(c: *const c_void, f: VsyncCallback, data: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    unsafe { ch(c) }.post(Kind::Vsync(f), data, 0);
    0
}

extern "C" fn refresh_rate_callback() {}

/// # Safety (frame data getters)
/// `d` is the data a vsync callback got, during that callback.
unsafe extern "C" fn frame_time(d: *const FrameData) -> i64 {
    unsafe { &*d }.frame_nanos
}

extern "C" fn timelines(_d: *const FrameData) -> usize {
    1
}

extern "C" fn preferred_timeline(_d: *const FrameData) -> usize {
    0
}

unsafe extern "C" fn vsync_id(d: *const FrameData, _i: usize) -> i64 {
    unsafe { &*d }.vsync_id
}

unsafe extern "C" fn present_time(d: *const FrameData, _i: usize) -> i64 {
    unsafe { &*d }.frame_nanos + FRAME_NANOS
}

unsafe extern "C" fn deadline(d: *const FrameData, _i: usize) -> i64 {
    unsafe { &*d }.frame_nanos + FRAME_NANOS
}

/// `NativeFrames.nFrame` (main thread): a frame for choreographer `handle` at
/// `frame_nanos`; wakes its looper.
extern "system" fn frame(_: JNIEnv, _: JClass, handle: jlong, frame_nanos: jlong) {
    if handle == 0 {
        return;
    }
    // SAFETY: a handle `request` passed to Java: a leaked choreographer.
    let c = unsafe { &*(handle as *const Choreographer) };
    {
        let mut s = c.state();
        s.requested = false;
        s.frame_nanos = frame_nanos;
        s.vsync_id += 1;
    }
    let one = 1u64;
    // SAFETY: 8 bytes to our eventfd.
    unsafe { ::libc::write(c.fd.as_raw_fd(), (&raw const one).cast(), 8) };
}
