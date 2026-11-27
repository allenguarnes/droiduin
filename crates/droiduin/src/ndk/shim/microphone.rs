//! The app's microphone permission as native audio inputs see it (OpenSL ES recorders, AAudio
//! input streams), asked of the framework like `AudioRecord` (`NativeAudioRecord`): Allow
//! records the real default source, Allow privately records silence without opening a
//! device, and no grant refuses to open.

/// What the app may record (`NativeAudioRecord.access`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(super) enum Access {
    Denied,
    Private,
    Allowed,
}

/// The app's microphone answer; without the framework (no VM), silence, as `AudioRecord`
/// without an app context.
pub(super) fn access() -> Access {
    match call_static_int("android/media/NativeAudioRecord", "access") {
        Some(0) => Access::Denied,
        Some(2) => Access::Allowed,
        _ => Access::Private,
    }
}

/// Records a real microphone access for the hub (`NativeAudioRecord.accessed`).
pub(super) fn record_access() {
    let Some(vm) = super::android::VM.get() else {
        return;
    };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    if env
        .call_static_method("android/media/NativeAudioRecord", "accessed", "()V", &[])
        .is_err()
    {
        let _ = env.exception_clear();
    }
}

/// `<class>.<method>()I` in the framework, from any thread; `None` without a VM or when it
/// throws.
fn call_static_int(class: &str, method: &str) -> Option<i32> {
    let vm = super::android::VM.get()?;
    let mut env = vm.attach_current_thread_permanently().ok()?;
    let r = env
        .call_static_method(class, method, "()I", &[])
        .and_then(|v| v.i());
    if r.is_err() {
        let _ = env.exception_clear();
    }
    r.ok()
}
