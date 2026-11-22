//! `droiduin.display.Clipboard` natives: the Wayland selection behind `ClipboardManager`
//! (see `display::clipboard`).
//!
//! `nState` and `nReadText` work from any thread through the [`Selection`] handle the display
//! attaches at connect; without one (headless) `nState` is -1 and the framework stays
//! in-process. `nSet` and `nClear` change the selection and need the main thread's display.

use std::{ffi::c_void, ptr, sync::Mutex, time::Duration};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JString},
    sys::{jboolean, jint, jstring},
};

use super::display::with_display;
use crate::display::{Selection, SelectionState};

const CLIPBOARD: &str = "droiduin/display/Clipboard";

/// The connected display's selection, between connect and disconnect.
static SELECTION: Mutex<Option<Selection>> = Mutex::new(None);

/// Called by the display natives at connect (`Some`) and disconnect (`None`).
pub(super) fn attach(selection: Option<Selection>) {
    *SELECTION.lock().unwrap_or_else(|e| e.into_inner()) = selection;
}

fn selection() -> Option<Selection> {
    SELECTION.lock().unwrap_or_else(|e| e.into_inner()).clone()
}

/// Binds the natives, if `droiduin.display.Clipboard` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLIPBOARD) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nState", "()I", state as *mut c_void),
            native(
                "nReadText",
                "(I)Ljava/lang/String;",
                read_text as *mut c_void,
            ),
            native(
                "nSet",
                "(Ljava/lang/String;Ljava/lang/String;)Z",
                set as *mut c_void,
            ),
            native("nClear", "()V", clear as *mut c_void),
        ],
    )
}

/// -1 headless, then the `Clipboard` constants: 0 none, 1 own, 2 foreign text, 3 other.
extern "system" fn state(_: JNIEnv, _: JClass) -> jint {
    match selection().map(|s| s.state()) {
        None => -1,
        Some(SelectionState::None) => 0,
        Some(SelectionState::Own) => 1,
        Some(SelectionState::Text) => 2,
        Some(SelectionState::Other) => 3,
    }
}

/// A foreign selection's text, or null (none, own, not text, timed out).
extern "system" fn read_text(env: JNIEnv, _: JClass, timeout_ms: jint) -> jstring {
    let Some(s) = selection() else {
        return ptr::null_mut();
    };
    let timeout = Duration::from_millis(timeout_ms.max(0) as u64);
    match s.read_text(timeout) {
        Ok(Some(text)) => env
            .new_string(text)
            .map_or(ptr::null_mut(), |s| s.into_raw()),
        Ok(None) => ptr::null_mut(),
        Err(e) => {
            eprintln!("W/droiduin: clipboard read failed: {e}");
            ptr::null_mut()
        }
    }
}

/// Offers `text` (and `html`, which may be null) as the selection. Main thread only; false
/// without a display.
extern "system" fn set(mut env: JNIEnv, _: JClass, text: JString, html: JString) -> jboolean {
    let Ok(text) = env.get_string(&text).map(String::from) else {
        return 0;
    };
    let html = (!html.is_null())
        .then(|| env.get_string(&html).map(String::from).ok())
        .flatten();
    with_display(|d| d.set_selection(text, html))
        .is_some()
        .into()
}

/// Withdraws this process's selection. Main thread only.
extern "system" fn clear(_: JNIEnv, _: JClass) {
    with_display(|d| {
        d.clear_selection();
        Ok(())
    });
}
