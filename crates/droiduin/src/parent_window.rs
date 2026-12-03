//! The window that dialogs of other processes attach to, as Android shows them in the app's
//! task: the xdg-foreign handle of this app process's task window (`display::foreign`).
//! Droiduin's system dialogs take it (`consent::show`, `droiduin system-dialog --parent`), the
//! desktop portals' dialogs too (their `parent_window`, [`portal`]), and the activities the app
//! starts in other apps get it through the broker.
//!
//! Where it is kept: in the app's process once its window is exported ([`exported`]); a
//! sandboxed app hands it to its sandbox host (the `dialog-parent` request, [`set`]), where the
//! dialogs are started; a `droiduin install` an app's install started reads [`ENV`].
//!
//! The handle comes from the app, so it decides only where a dialog sits, never what it says
//! or who answers it: the dialog's own process draws it and takes its input.

use std::sync::Mutex;

/// The handle for child processes (`droiduin install`).
pub(crate) const ENV: &str = "DROIDUIN_PARENT_WINDOW";

/// The longest handle taken (compositors make short random strings).
const MAX_LEN: usize = 256;

static HANDLE: Mutex<Option<String>> = Mutex::new(None);

/// This app process's task window was exported as `handle`: keeps it, and hands it to the
/// sandbox host when sandboxed.
pub(crate) fn exported(handle: String) {
    if crate::sandbox::host_socket().is_some()
        && let Err(e) = crate::sandbox::request(&["dialog-parent", &handle])
    {
        eprintln!("W/droiduin: the window handle didn't reach the sandbox host: {e}");
    }
    set(&handle);
}

/// Keeps `handle` as the parent of this process's dialogs; one that can't be a handle (too
/// long, control characters, not ASCII) is ignored. Whether it was kept.
pub(crate) fn set(handle: &str) -> bool {
    if !valid(handle) {
        return false;
    }
    *HANDLE.lock().unwrap_or_else(|e| e.into_inner()) = Some(handle.to_owned());
    true
}

/// The handle dialogs attach to: the one kept, else [`ENV`]'s.
pub(crate) fn get() -> Option<String> {
    let kept = HANDLE.lock().unwrap_or_else(|e| e.into_inner()).clone();
    kept.or_else(|| std::env::var(ENV).ok().filter(|h| valid(h)))
}

/// A portal request's `parent_window`: `wayland:<handle>`, or empty for none.
pub(crate) fn portal() -> String {
    get().map_or_else(String::new, |h| format!("wayland:{h}"))
}

/// Printable ASCII, the space included: Mutter's handles are 32 random bytes in `0x20..=0x7e`.
fn valid(handle: &str) -> bool {
    !handle.is_empty()
        && handle.len() <= MAX_LEN
        && handle.bytes().all(|b| (b' '..=b'~').contains(&b))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn handles_are_short_printable_ascii() {
        assert!(valid("2a3b-c4d5_E6"));
        // A GNOME 46 (Mutter) handle: spaces and backslashes are part of it.
        assert!(valid(r"Kf \t)~8%S6]r!IX^l}&tye@Lt_C&AE]"));
        assert!(!valid(""));
        assert!(!valid("line\nbreak"));
        assert!(!valid("tab\there"));
        assert!(!valid("del\x7f"));
        assert!(!valid("caf\u{e9}"));
        assert!(!valid(&"x".repeat(MAX_LEN + 1)));
    }
}
