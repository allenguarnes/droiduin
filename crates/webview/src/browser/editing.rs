//! Copy, cut, paste and the context menu of a page, through the app's clipboard.
//!
//! Chromium's clipboard in the helper is its own, in memory (headless Ozone has no desktop
//! clipboard), and CEF's C API can't read or fill it. So the app's clipboard, which it
//! bridges to the desktop's, stands in: copying or cutting (the page's keys, or
//! [`Request::Edit`](webview::protocol::Request::Edit)) sends the selection, as the render
//! handler reports it, to the app ([`Event::Copied`]); pasting is the app's to start (it
//! intercepts the paste keys) and arrives as text to insert, committed as an input method
//! would. A right click's context menu, whose default needs a native window, becomes
//! [`Event::ContextMenu`] for the app to show.
//!
//! The renderer reports selection changes after the fact, so a copy key right after the key
//! that selected (Ctrl+A, Ctrl+C) would find the old selection: a copy or cut key sends what
//! is selected [`SETTLE_MS`] later, or the last selection reported in between when the key
//! emptied it (a cut).

use webview::protocol::{Event, edit, key, menu};

use super::{View, client::view};
use crate::{
    cef::{self, CefStr, Ref, TID_UI, call, string, userfree, *},
    server::helper,
};

/// How long a copy or cut key waits for the selection the keys before it made.
const SETTLE_MS: i64 = 150;

/// The page's selection, and what a copy or cut key waiting for it will send.
#[derive(Default)]
pub(super) struct Selection {
    text: String,
    pending: Option<String>,
}

/// Android key codes and meta bits of the copy and cut keys.
const KEYCODE_C: u32 = 31;
const KEYCODE_X: u32 = 52;
const KEYCODE_FORWARD_DEL: u32 = 112;
const KEYCODE_INSERT: u32 = 124;
const KEYCODE_CUT: u32 = 277;
const KEYCODE_COPY: u32 = 278;
const META_SHIFT: u32 = webview::protocol::meta::SHIFT;
const META_CTRL: u32 = webview::protocol::meta::CTRL;
const META_OTHER: u32 = webview::protocol::meta::ALT | webview::protocol::meta::META;

/// Whether a key press copies or cuts the selection in Chromium: Ctrl+C, Ctrl+X,
/// Ctrl+Insert, Shift+Delete, and the Copy and Cut keys.
fn copies(kind: u8, key_code: u32, meta: u32) -> bool {
    if kind != key::DOWN || meta & META_OTHER != 0 {
        return false;
    }
    let (ctrl, shift) = (meta & META_CTRL != 0, meta & META_SHIFT != 0);
    match key_code {
        KEYCODE_C | KEYCODE_X | KEYCODE_INSERT => ctrl,
        KEYCODE_FORWARD_DEL => shift && !ctrl,
        KEYCODE_COPY | KEYCODE_CUT => true,
        _ => false,
    }
}

impl View {
    /// Before a key goes to the page: a copy or cut key sends the selection to the app once
    /// it settled (Chromium copies to its own clipboard, which nothing reads).
    pub(super) fn before_key(&self, kind: u8, key_code: u32, meta: u32) {
        if !copies(kind, key_code, meta) {
            return;
        }
        let mut selection = self.selection.lock().unwrap();
        if selection.pending.is_some() {
            return;
        }
        selection.pending = Some(selection.text.clone());
        let id = self.id();
        cef::post_delayed(TID_UI, SETTLE_MS, move || {
            if let Some(view) = helper().view(id) {
                let text = view.selection.lock().unwrap().pending.take();
                view.send_copied(text.unwrap_or_default());
            }
        });
    }

    /// [`Request::Edit`](webview::protocol::Request::Edit) (UI thread).
    pub(super) fn edit(&self, op: u8, text: &str) {
        if matches!(op, edit::CUT | edit::COPY) {
            // The context menu's: its selection is current.
            let text = self.selection.lock().unwrap().text.clone();
            self.send_copied(text);
        }
        if op == edit::PASTE {
            if let Some(host) = self.host()
                && !text.is_empty()
            {
                // No range to replace: the selection, as typing does.
                let range: cef_range_t = __BindgenOpaqueArray([u32::MAX, u32::MAX]);
                let text = CefStr::new(text);
                call!(host.get(), ime_commit_text, text.as_ptr(), &range, 0);
            }
            return;
        }
        let Some(browser) = self.browser() else {
            return;
        };
        // SAFETY: get_focused_frame returns a new reference.
        let frame = unsafe { Ref::own(call!(browser.get(), get_focused_frame)) }
            // SAFETY: get_main_frame returns a new reference.
            .or_else(|| unsafe { Ref::own(call!(browser.get(), get_main_frame)) });
        let Some(frame) = frame else { return };
        match op {
            edit::CUT => call!(frame.get(), cut),
            // Lets the page's copy listeners run, as the copy key does.
            edit::COPY => call!(frame.get(), copy),
            edit::SELECT_ALL => call!(frame.get(), select_all),
            _ => {}
        }
    }

    /// Sends copied text to the app's clipboard, unless empty.
    fn send_copied(&self, text: String) {
        if !text.is_empty() {
            helper().send(&Event::Copied {
                view: self.id(),
                text,
            });
        }
    }
}

/// The render handler's: the page's selection changed (any frame, editable or not).
pub(super) unsafe extern "C" fn on_text_selection_changed(
    this: *mut cef_render_handler_t,
    browser: *mut cef_browser_t,
    selected_text: *const cef_string_t,
    _selected_range: *const cef_range_t,
) {
    // SAFETY: the browser argument carries a reference we own.
    drop(unsafe { Ref::own(browser) });
    let text = string(selected_text);
    let mut selection = view(this).selection.lock().unwrap();
    if let Some(pending) = &mut selection.pending
        && !text.is_empty()
    {
        pending.clone_from(&text);
    }
    selection.text = text;
}

/// The context menu handler's: the app shows the menu instead of CEF, whose default needs a
/// native window. Nothing to show (no selection, not editable) shows nothing.
pub(super) unsafe extern "C" fn run_context_menu(
    this: *mut cef_context_menu_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    params: *mut cef_context_menu_params_t,
    model: *mut _cef_menu_model_t,
    callback: *mut cef_run_context_menu_callback_t,
) -> i32 {
    // SAFETY: each argument carries a reference we own.
    let (_browser, _frame, params, _model, callback) = unsafe {
        (
            Ref::own(browser),
            Ref::own(frame),
            Ref::own(params),
            Ref::own(model),
            Ref::own(callback),
        )
    };
    if let Some(callback) = &callback {
        call!(callback.get(), cancel);
    }
    let Some(params) = params else { return 1 };
    let p = params.get();
    let view = view(this);
    let selection = userfree(call!(p, get_selection_text));
    let editable = call!(p, is_editable) != 0;
    let mut flags = 0;
    if editable {
        flags |= menu::EDITABLE;
    }
    if !selection.is_empty() {
        flags |= menu::SELECTION;
        view.selection.lock().unwrap().text = selection;
    }
    if flags != 0 {
        let scale = view.geometry.lock().unwrap().scale;
        let px = |dip: i32| (dip as f32 * scale).round() as i32;
        helper().send(&Event::ContextMenu {
            view: view.id(),
            x: px(call!(p, get_xcoord)),
            y: px(call!(p, get_ycoord)),
            flags,
        });
    }
    1
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn knows_the_copy_and_cut_keys() {
        let down = key::DOWN;
        assert!(copies(down, KEYCODE_C, META_CTRL));
        assert!(copies(down, KEYCODE_X, META_CTRL | META_SHIFT));
        assert!(copies(down, KEYCODE_INSERT, META_CTRL));
        assert!(copies(down, KEYCODE_FORWARD_DEL, META_SHIFT));
        assert!(copies(down, KEYCODE_COPY, 0));
        assert!(!copies(key::UP, KEYCODE_C, META_CTRL));
        assert!(!copies(down, KEYCODE_C, 0));
        assert!(!copies(
            down,
            KEYCODE_C,
            META_CTRL | webview::protocol::meta::ALT
        ));
        assert!(!copies(down, KEYCODE_FORWARD_DEL, 0));
        assert!(!copies(down, KEYCODE_INSERT, META_SHIFT));
    }
}
