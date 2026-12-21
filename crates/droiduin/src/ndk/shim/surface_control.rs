//! `ASurfaceControl` / `ASurfaceTransaction` (libandroid, API 29): not supported. A surface
//! control is a compositor layer an app fills with `AHardwareBuffer`s itself; Droiduin's
//! windows have no such layers yet, so `ASurfaceControl_createFromWindow` fails (null, as the
//! NDK documents for failure) and apps keep to their `ANativeWindow`/EGL path. Transactions
//! still work as objects with nothing to carry: `apply` reports the commit and then completion
//! at once (on a thread of its own, as Android reports them from a binder thread), with no
//! latch time, fences or surface controls in its stats; the per-layer setters have no layer to
//! change.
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
        b"ASurfaceControl_fromJava" => from_java as *const () as usize,
        b"ASurfaceControl_release" | b"ASurfaceControl_acquire" => nothing as *const () as usize,
        b"ASurfaceTransaction_create" => transaction_create as *const () as usize,
        b"ASurfaceTransaction_delete" => transaction_delete as *const () as usize,
        b"ASurfaceTransaction_apply" => apply as *const () as usize,
        b"ASurfaceTransaction_setOnComplete" => set_on_complete as *const () as usize,
        b"ASurfaceTransaction_setOnCommit" => set_on_commit as *const () as usize,
        b"ASurfaceTransaction_setBuffer" => set_buffer as *const () as usize,
        // Changes to a surface control's layer: no layer exists to change.
        b"ASurfaceTransaction_reparent"
        | b"ASurfaceTransaction_setBufferDataSpace"
        | b"ASurfaceTransaction_setGeometry"
        | b"ASurfaceTransaction_setVisibility"
        | b"ASurfaceTransaction_setZOrder"
        | b"ASurfaceTransaction_setDamageRegion"
        | b"ASurfaceTransaction_setDesiredPresentTime"
        | b"ASurfaceTransaction_setBufferTransparency"
        | b"ASurfaceTransaction_setBufferAlpha"
        | b"ASurfaceTransaction_setBufferTransform"
        | b"ASurfaceTransaction_setCrop"
        | b"ASurfaceTransaction_setPosition"
        | b"ASurfaceTransaction_setScale"
        | b"ASurfaceTransaction_setEnableBackPressure"
        | b"ASurfaceTransaction_setExtendedRangeBrightness"
        | b"ASurfaceTransaction_setFrameRate"
        | b"ASurfaceTransaction_setFrameRateWithChangeStrategy"
        | b"ASurfaceTransaction_setFrameTimeline"
        | b"ASurfaceTransaction_setHdrMetadata_cta861_3"
        | b"ASurfaceTransaction_setHdrMetadata_smpte2086"
        | b"ASurfaceTransactionStats_releaseASurfaceControls" => nothing as *const () as usize,
        b"ASurfaceTransactionStats_getPreviousReleaseFenceFd" => no_fence as *const () as usize,
        b"ASurfaceTransactionStats_getPresentFenceFd" => no_present_fence as *const () as usize,
        b"ASurfaceTransactionStats_getLatchTime" => no_latch_time as *const () as usize,
        b"ASurfaceTransactionStats_getASurfaceControls" => no_controls as *const () as usize,
        _ => return None,
    })
}

/// No surface control can be made.
extern "C" fn create(_parent: *mut c_void, debug_name: *const c_char) -> *mut c_void {
    let _ = debug_name;
    eprintln!("W/droiduin: ASurfaceControl is not supported");
    ptr::null_mut()
}

/// `ASurfaceControl_fromJava(env, surfaceControl)`: a Java SurfaceControl's layer has no
/// native handle.
extern "C" fn from_java(_env: *mut c_void, _surface_control: *mut c_void) -> *mut c_void {
    eprintln!("W/droiduin: ASurfaceControl is not supported");
    ptr::null_mut()
}

extern "C" fn nothing() {}

/// `ASurfaceTransaction_OnCommit` and `ASurfaceTransaction_OnComplete`: context, stats.
type Callback = unsafe extern "C" fn(*mut c_void, *mut c_void);

/// An `ASurfaceTransaction*`: its callbacks and their contexts, if set.
#[derive(Default)]
struct Transaction {
    on_commit: Option<(Callback, usize)>,
    on_complete: Option<(Callback, usize)>,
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
unsafe extern "C" fn set_on_complete(t: *mut c_void, context: *mut c_void, f: Option<Callback>) {
    // SAFETY: per the contract.
    let t = unsafe { &mut *t.cast::<Transaction>() };
    t.on_complete = f.map(|f| (f, context as usize));
}

/// # Safety
/// `t` is a live `ASurfaceTransaction*`; `f` null or a function taking `context`.
unsafe extern "C" fn set_on_commit(t: *mut c_void, context: *mut c_void, f: Option<Callback>) {
    // SAFETY: per the contract.
    let t = unsafe { &mut *t.cast::<Transaction>() };
    t.on_commit = f.map(|f| (f, context as usize));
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

/// Applying empties the transaction, its callbacks included: one applied again doesn't call
/// them a second time.
///
/// # Safety
/// `t` is a live `ASurfaceTransaction*`.
unsafe extern "C" fn apply(t: *mut c_void) {
    // SAFETY: per the contract.
    let t = std::mem::take(unsafe { &mut *t.cast::<Transaction>() });
    if t.on_commit.is_none() && t.on_complete.is_none() {
        return;
    }
    let run = move || {
        for (f, context) in [t.on_commit, t.on_complete].into_iter().flatten() {
            // SAFETY: the app's callback with its context and the stats object.
            unsafe {
                f(
                    context as *mut c_void,
                    ptr::from_ref(&STATS).cast_mut().cast(),
                )
            };
        }
    };
    if std::thread::Builder::new()
        .name("SurfaceTxn".into())
        .spawn(run)
        .is_err()
    {
        run();
    }
}

extern "C" fn no_fence(_stats: *mut c_void, _sc: *mut c_void) -> c_int {
    -1
}

/// Present fences aren't supported.
extern "C" fn no_present_fence(_stats: *mut c_void) -> c_int {
    -1
}

/// No frame was latched for the transaction.
extern "C" fn no_latch_time(_stats: *mut c_void) -> i64 {
    -1
}

/// `ASurfaceTransactionStats_getASurfaceControls(stats, &controls, &count)`: no surface
/// control took part in a transaction, so none (a null array, which
/// `releaseASurfaceControls` takes).
///
/// # Safety
/// `out` and `count` are null or writable.
unsafe extern "C" fn no_controls(
    _stats: *mut c_void,
    out: *mut *mut *mut c_void,
    count: *mut usize,
) {
    if !out.is_null() {
        // SAFETY: per the contract.
        unsafe { *out = ptr::null_mut() };
    }
    if !count.is_null() {
        // SAFETY: per the contract.
        unsafe { *count = 0 };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transactions_carry_no_layers() {
        assert!(create(ptr::null_mut(), c"x".as_ptr()).is_null());
        let mut controls = ptr::dangling_mut();
        let mut count = 7;
        // SAFETY: valid out pointers.
        unsafe { no_controls(ptr::null_mut(), &mut controls, &mut count) };
        assert!(controls.is_null());
        assert_eq!(count, 0);
        for name in [
            &b"ASurfaceTransaction_setVisibility"[..],
            b"ASurfaceTransaction_setZOrder",
            b"ASurfaceTransaction_setBufferAlpha",
            b"ASurfaceTransactionStats_getASurfaceControls",
            b"ASurfaceTransactionStats_releaseASurfaceControls",
        ] {
            assert!(lookup(name).is_some());
        }
    }

    #[test]
    fn apply_reports_commit_then_completion_once() {
        use std::sync::mpsc::{Sender, channel};
        unsafe extern "C" fn commit(context: *mut c_void, _stats: *mut c_void) {
            // SAFETY: the context set below, alive until both callbacks came.
            unsafe { &*context.cast::<Sender<&str>>() }
                .send("commit")
                .unwrap();
        }
        unsafe extern "C" fn complete(context: *mut c_void, stats: *mut c_void) {
            assert_eq!(no_latch_time(stats), -1);
            assert_eq!(no_present_fence(stats), -1);
            // SAFETY: the sender boxed below, handed to this last callback.
            let done = unsafe { Box::from_raw(context.cast::<Sender<&str>>()) };
            done.send("complete").unwrap();
        }
        let (tx, rx) = channel::<&str>();
        let context = Box::into_raw(Box::new(tx)).cast();
        let t = transaction_create();
        // SAFETY: a live transaction, and callbacks that take the context.
        unsafe {
            set_on_complete(t, context, Some(complete));
            set_on_commit(t, context, Some(commit));
            apply(t);
            apply(t);
            transaction_delete(t);
        }
        assert_eq!(rx.iter().collect::<Vec<_>>(), ["commit", "complete"]);
    }

    /// Chromium looks these up on API 29 to 35 and ends its GPU process without one.
    #[test]
    fn chromium_names_resolve() {
        for name in [
            "ASurfaceControl_fromJava",
            "ASurfaceTransaction_setBufferTransform",
            "ASurfaceTransaction_setCrop",
            "ASurfaceTransaction_setEnableBackPressure",
            "ASurfaceTransaction_setExtendedRangeBrightness",
            "ASurfaceTransaction_setFrameRate",
            "ASurfaceTransaction_setFrameRateWithChangeStrategy",
            "ASurfaceTransaction_setFrameTimeline",
            "ASurfaceTransaction_setHdrMetadata_cta861_3",
            "ASurfaceTransaction_setHdrMetadata_smpte2086",
            "ASurfaceTransaction_setOnCommit",
            "ASurfaceTransaction_setPosition",
            "ASurfaceTransaction_setScale",
            "ASurfaceTransactionStats_getLatchTime",
            "ASurfaceTransactionStats_getPresentFenceFd",
        ] {
            assert!(lookup(name.as_bytes()).is_some(), "{name}");
        }
        assert!(from_java(ptr::null_mut(), ptr::null_mut()).is_null());
    }
}
