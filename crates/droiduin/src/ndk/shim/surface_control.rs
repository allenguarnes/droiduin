//! `ASurfaceControl` / `ASurfaceTransaction` (libandroid, API 29): not supported. A surface
//! control is a compositor layer an app fills with `AHardwareBuffer`s itself; Droiduin's
//! windows have no such layers yet, so `ASurfaceControl_createFromWindow` fails (null, as the
//! NDK documents for failure) and apps keep to their `ANativeWindow`/EGL path. Transactions
//! still work as objects with nothing to carry: `apply` reports completion at once (on a thread
//! of its own, as Android reports it from a binder thread), with no release fences.
//!
//! Spec reference: NDK `android/surface_control.h` @ android-15.0.0_r36.

use std::{
    ffi::{c_char, c_int, c_void},
    ptr,
};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASurfaceControl_createFromWindow" | b"ASurfaceControl_create" => {
            create as *const () as usize
        }
        b"ASurfaceControl_release" | b"ASurfaceControl_acquire" => nothing as *const () as usize,
        b"ASurfaceTransaction_create" => transaction_create as *const () as usize,
        b"ASurfaceTransaction_delete" => transaction_delete as *const () as usize,
        b"ASurfaceTransaction_apply" => apply as *const () as usize,
        b"ASurfaceTransaction_setOnComplete" => set_on_complete as *const () as usize,
        b"ASurfaceTransaction_setBuffer" => set_buffer as *const () as usize,
        b"ASurfaceTransaction_reparent"
        | b"ASurfaceTransaction_setBufferDataSpace"
        | b"ASurfaceTransaction_setGeometry" => nothing as *const () as usize,
        b"ASurfaceTransactionStats_getPreviousReleaseFenceFd" => no_fence as *const () as usize,
        _ => return None,
    })
}

/// No surface control can be made.
extern "C" fn create(_parent: *mut c_void, debug_name: *const c_char) -> *mut c_void {
    let _ = debug_name;
    eprintln!("W/droiduin: ASurfaceControl is not supported");
    ptr::null_mut()
}

extern "C" fn nothing() {}

type OnComplete = unsafe extern "C" fn(*mut c_void, *mut c_void);

/// An `ASurfaceTransaction*`: its completion callback, if set.
#[derive(Default)]
struct Transaction {
    on_complete: Option<(OnComplete, usize)>,
}

extern "C" fn transaction_create() -> *mut c_void {
    Box::into_raw(Box::<Transaction>::default()).cast()
}

/// # Safety
/// `t` is null or a live `ASurfaceTransaction*`, not used afterwards.
unsafe extern "C" fn transaction_delete(t: *mut c_void) {
    if !t.is_null() {
        // SAFETY: per the contract; made by `transaction_create`.
        drop(unsafe { Box::from_raw(t.cast::<Transaction>()) });
    }
}

/// # Safety
/// `t` is a live `ASurfaceTransaction*`; `f` null or a function taking `context`.
unsafe extern "C" fn set_on_complete(t: *mut c_void, context: *mut c_void, f: Option<OnComplete>) {
    // SAFETY: per the contract.
    let t = unsafe { &mut *t.cast::<Transaction>() };
    t.on_complete = f.map(|f| (f, context as usize));
}

/// The transaction's buffer is never shown: its acquire fence (owned by the call) is closed.
extern "C" fn set_buffer(_t: *mut c_void, _sc: *mut c_void, _buffer: *mut c_void, fence: c_int) {
    if fence >= 0 {
        // SAFETY: the caller hands the fence over.
        unsafe { ::libc::close(fence) };
    }
}

/// The stats a completion callback gets (no fields are read: every query answers "none").
static STATS: u8 = 0;

/// # Safety
/// `t` is a live `ASurfaceTransaction*`.
unsafe extern "C" fn apply(t: *mut c_void) {
    // SAFETY: per the contract.
    let t = unsafe { &mut *t.cast::<Transaction>() };
    if let Some((f, context)) = t.on_complete {
        let stats = ptr::from_ref(&STATS) as usize;
        // SAFETY: the app's callback with its context and the stats object.
        let run = move || unsafe { f(context as *mut c_void, stats as *mut c_void) };
        if std::thread::Builder::new()
            .name("SurfaceTxn".into())
            .spawn(run)
            .is_err()
        {
            run();
        }
    }
}

extern "C" fn no_fence(_stats: *mut c_void, _sc: *mut c_void) -> c_int {
    -1
}
