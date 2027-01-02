//! What a page asks the app before it goes on: JavaScript dialogs (`alert`, `confirm`,
//! `prompt`, the page-leave dialog; the JS dialog handler), certificate errors and HTTP
//! authentication (request handler methods). Each becomes an event the app answers with a
//! reply ([`Helper::expect_reply`](crate::server::Helper::expect_reply)); CEF's callback
//! continues on the UI thread once it arrives. Nothing waits meanwhile: the page stays
//! blocked (dialogs) or the load pending until the app answers. Dialogs and their answers are
//! logged (`diagnostics`; kind and page only, never their text).

use webview::protocol::{Event, Request, dialog};

use super::{View, client::view, history::certificate_der};
use crate::{
    cef::{self, CefStr, Ref, TID_UI, call, string, *},
    diagnostics::{self, Url},
    server::helper,
};

/// Continues `callback` on the UI thread with what `reply` says.
fn on_ui<T: 'static>(callback: Ref<T>, f: impl FnOnce(*mut T) + Send + 'static) {
    cef::post(TID_UI, move || f(callback.get()));
}

pub(super) unsafe extern "C" fn on_jsdialog(
    this: *mut cef_jsdialog_handler_t,
    browser: *mut cef_browser_t,
    origin_url: *const cef_string_t,
    dialog_type: cef_jsdialog_type_t,
    message: *const cef_string_t,
    default_text: *const cef_string_t,
    callback: *mut cef_jsdialog_callback_t,
    _suppress: *mut i32,
) -> i32 {
    // SAFETY: the browser argument carries a reference we own.
    drop(unsafe { Ref::own(browser) });
    let kind = match dialog_type {
        JSDIALOGTYPE_CONFIRM => dialog::CONFIRM,
        JSDIALOGTYPE_PROMPT => dialog::PROMPT,
        _ => dialog::ALERT,
    };
    ask_dialog(
        view(this),
        kind,
        string(origin_url),
        string(message),
        string(default_text),
        callback,
    )
}

pub(super) unsafe extern "C" fn on_before_unload_dialog(
    this: *mut cef_jsdialog_handler_t,
    browser: *mut cef_browser_t,
    message: *const cef_string_t,
    _is_reload: i32,
    callback: *mut cef_jsdialog_callback_t,
) -> i32 {
    // SAFETY: the browser argument carries a reference we own.
    drop(unsafe { Ref::own(browser) });
    ask_dialog(
        view(this),
        dialog::BEFORE_UNLOAD,
        String::new(),
        string(message),
        String::new(),
        callback,
    )
}

fn ask_dialog(
    v: &View,
    kind: u8,
    url: String,
    message: String,
    default_text: String,
    callback: *mut cef_jsdialog_callback_t,
) -> i32 {
    // SAFETY: the callback argument carries a reference we own.
    let Some(callback) = (unsafe { Ref::own(callback) }) else {
        return 0;
    };
    let view = v.id();
    let name = match kind {
        dialog::CONFIRM => "confirm",
        dialog::PROMPT => "prompt",
        dialog::BEFORE_UNLOAD => "leave-page",
        _ => "alert",
    };
    diagnostics::log(
        view,
        format_args!("{name} dialog from {}: asking the app", Url(&url)),
    );
    let id = helper().expect_reply(Box::new(move |reply, _| {
        let (ok, text) = match reply {
            Request::DialogReply { ok, text, .. } => (ok, text),
            _ => (false, String::new()),
        };
        diagnostics::log(
            view,
            format_args!(
                "{name} dialog answered: {}",
                if ok { "ok" } else { "cancel" }
            ),
        );
        on_ui(callback, move |cb| {
            let text = CefStr::new(&text);
            call!(cb, cont, i32::from(ok), text.as_ptr());
        });
    }));
    v.emit(Event::JsDialog {
        view,
        id,
        kind,
        url,
        message,
        default_text,
    });
    1
}

pub(super) unsafe extern "C" fn on_certificate_error(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    error: cef_errorcode_t,
    url: *const cef_string_t,
    ssl_info: *mut cef_sslinfo_t,
    callback: *mut cef_callback_t,
) -> i32 {
    // SAFETY: each argument carries a reference we own.
    let (browser, ssl_info, callback) =
        unsafe { (Ref::own(browser), Ref::own(ssl_info), Ref::own(callback)) };
    drop(browser);
    let certificate = ssl_info
        .as_ref()
        // SAFETY: get_x509_certificate returns a new reference.
        .and_then(|info| unsafe { Ref::own(call!(info.get(), get_x509_certificate)) })
        .map(|cert| certificate_der(cert.get()))
        .unwrap_or_default();
    let Some(callback) = callback else {
        return 0;
    };
    let id = helper().expect_reply(Box::new(move |reply, _| {
        let proceed = matches!(reply, Request::SslReply { proceed: true, .. });
        on_ui(callback, move |cb| {
            if proceed {
                call!(cb, cont);
            } else {
                call!(cb, cancel);
            }
        });
    }));
    let v = view(this);
    v.emit(Event::SslError {
        view: v.id(),
        id,
        url: string(url),
        error,
        certificate,
    });
    1
}

#[allow(clippy::too_many_arguments)]
pub(super) unsafe extern "C" fn get_auth_credentials(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    _origin_url: *const cef_string_t,
    is_proxy: i32,
    host: *const cef_string_t,
    _port: i32,
    realm: *const cef_string_t,
    _scheme: *const cef_string_t,
    callback: *mut cef_auth_callback_t,
) -> i32 {
    // SAFETY: each argument carries a reference we own.
    let (browser, callback) = unsafe { (Ref::own(browser), Ref::own(callback)) };
    drop(browser);
    let Some(callback) = callback else {
        return 0;
    };
    let id = helper().expect_reply(Box::new(move |reply, _| {
        let credentials = match reply {
            Request::AuthReply {
                username: Some(user),
                password,
                ..
            } => Some((user, password)),
            _ => None,
        };
        on_ui(callback, move |cb| match credentials {
            Some((user, password)) => {
                let (user, password) = (CefStr::new(&user), CefStr::new(&password));
                call!(cb, cont, user.as_ptr(), password.as_ptr());
            }
            None => call!(cb, cancel),
        });
    }));
    helper().send(&Event::HttpAuth {
        view: view(this).id(),
        id,
        host: string(host),
        realm: string(realm),
        proxy: is_proxy != 0,
    });
    1
}
