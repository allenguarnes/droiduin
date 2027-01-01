//! What a page asks to use: the camera and the microphone (`getUserMedia`, CEF's
//! `OnRequestMediaAccessPermission`) and the protected media identifier (a permission
//! prompt, `OnShowPermissionPrompt`). Each request becomes [`Event::PermissionRequest`], the
//! app's `WebChromeClient.onPermissionRequest`, which grants every requested resource or
//! denies (Android's WebView grants only when all of them are; so does CEF for
//! `getUserMedia`). Nothing waits meanwhile: the page's promise stays pending until the app
//! answers.
//!
//! A request the app has not answered is withdrawn ([`Event::PermissionCanceled`], its
//! `onPermissionRequestCanceled`) when its page goes away: a new document in the main frame
//! ([`navigated`], as Android's `PermissionRequestHandler` cancels on a committed
//! navigation), or CEF dismissing a prompt; a late answer is then ignored. A closed view's
//! requests are dropped. Other prompts (notifications, geolocation, ...) keep CEF's default
//! for Alloy browsers, which never grants; screen capture (`getDisplayMedia`) is denied, as
//! Android's WebView does.
//!
//! When a page starts or stops capturing, [`on_media_access_change`] tells the app
//! ([`Event::MediaAccess`]), which runs the camera behind Chromium's capture device only
//! while one does (see the app's `webview::camera`).

use std::sync::Mutex;

use webview::protocol::{Event, Request, resource};

use super::client::view;
use crate::{
    cef::{self, Ref, TID_UI, call, string, *},
    diagnostics,
    server::helper,
};

/// `cef_media_access_permission_types_t`.
const MEDIA_AUDIO: u32 = 1 << 0;
const MEDIA_VIDEO: u32 = 1 << 1;
const MEDIA_DESKTOP: u32 = (1 << 2) | (1 << 3);
/// `cef_permission_request_types_t`, of what the app decides.
const PROMPT_CAMERA: u32 = 1 << 2;
const PROMPT_MIC: u32 = 1 << 12;
const PROMPT_PROTECTED_MEDIA: u32 = 1 << 18;

/// A request the app has not answered: its view, reply id and, for a prompt, CEF's id.
struct Pending {
    view: u32,
    id: u32,
    prompt: Option<u64>,
}

static PENDING: Mutex<Vec<Pending>> = Mutex::new(Vec::new());

fn take(f: impl Fn(&Pending) -> bool) -> Vec<Pending> {
    let mut pending = PENDING.lock().unwrap();
    let (taken, kept) = pending.drain(..).partition(f);
    *pending = kept;
    taken
}

/// Asks the app for `resources`; `answer` gets its decision (reader thread).
fn ask(
    view: u32,
    origin: String,
    resources: u32,
    prompt: Option<u64>,
    answer: impl FnOnce(bool) + Send + 'static,
) {
    diagnostics::log(
        view,
        format_args!("permission request for resources {resources:#x}: asking the app"),
    );
    let id = helper().expect_reply(Box::new(move |reply, _| {
        let granted = match reply {
            Request::PermissionReply { id, granted } => {
                take(|p| p.id == id);
                granted
            }
            _ => false,
        };
        diagnostics::log(
            view,
            format_args!(
                "permission request {}",
                if granted { "granted" } else { "denied" }
            ),
        );
        answer(granted);
    }));
    // Before the event: the reply may come at once.
    PENDING.lock().unwrap().push(Pending { view, id, prompt });
    helper().send(&Event::PermissionRequest {
        view,
        id,
        origin,
        resources,
    });
}

/// Withdraws `requests` the app has not answered yet.
fn withdraw(requests: Vec<Pending>) {
    for p in requests {
        if helper().forget_reply(p.id) {
            diagnostics::log(p.view, format_args!("permission request withdrawn"));
            helper().send(&Event::PermissionCanceled {
                view: p.view,
                id: p.id,
            });
        }
    }
}

/// The main frame of `view` committed a new document (UI thread).
pub(super) fn navigated(view: u32) {
    withdraw(take(|p| p.view == view));
}

/// `view` closed (UI thread): its requests go with it.
pub(super) fn closed(view: u32) {
    for p in take(|p| p.view == view) {
        helper().forget_reply(p.id);
    }
}

pub(super) unsafe extern "C" fn on_request_media_access_permission(
    this: *mut cef_permission_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    origin: *const cef_string_t,
    requested: u32,
    callback: *mut cef_media_access_callback_t,
) -> i32 {
    // SAFETY: each argument carries a reference we own.
    let (browser, frame, callback) =
        unsafe { (Ref::own(browser), Ref::own(frame), Ref::own(callback)) };
    drop((browser, frame));
    let Some(callback) = callback else {
        return 0;
    };
    if requested & MEDIA_DESKTOP != 0 || requested & (MEDIA_AUDIO | MEDIA_VIDEO) == 0 {
        call!(callback.get(), cont, 0);
        return 1;
    }
    let mut resources = 0;
    if requested & MEDIA_VIDEO != 0 {
        resources |= resource::VIDEO_CAPTURE;
    }
    if requested & MEDIA_AUDIO != 0 {
        resources |= resource::AUDIO_CAPTURE;
    }
    ask(
        view(this).id(),
        string(origin),
        resources,
        None,
        move |granted| {
            cef::post(TID_UI, move || {
                // CEF takes all of what was asked, or nothing (a denial).
                call!(callback.get(), cont, if granted { requested } else { 0 });
            });
        },
    );
    1
}

pub(super) unsafe extern "C" fn on_show_permission_prompt(
    this: *mut cef_permission_handler_t,
    browser: *mut cef_browser_t,
    prompt_id: u64,
    origin: *const cef_string_t,
    requested: u32,
    callback: *mut cef_permission_prompt_callback_t,
) -> i32 {
    // SAFETY: each argument carries a reference we own.
    let (browser, callback) = unsafe { (Ref::own(browser), Ref::own(callback)) };
    drop(browser);
    let Some(callback) = callback else {
        return 0;
    };
    // Only requests made of what the app decides; anything else keeps CEF's default.
    let ours = PROMPT_CAMERA | PROMPT_MIC | PROMPT_PROTECTED_MEDIA;
    if requested == 0 || requested & !ours != 0 {
        return 0;
    }
    let mut resources = 0;
    for (prompt, res) in [
        (PROMPT_CAMERA, resource::VIDEO_CAPTURE),
        (PROMPT_MIC, resource::AUDIO_CAPTURE),
        (PROMPT_PROTECTED_MEDIA, resource::PROTECTED_MEDIA_ID),
    ] {
        if requested & prompt != 0 {
            resources |= res;
        }
    }
    let view = view(this).id();
    ask(
        view,
        string(origin),
        resources,
        Some(prompt_id),
        move |granted| {
            cef::post(TID_UI, move || {
                let result = if granted {
                    CEF_PERMISSION_RESULT_ACCEPT
                } else {
                    CEF_PERMISSION_RESULT_DENY
                };
                call!(callback.get(), cont, result);
            });
        },
    );
    1
}

pub(super) unsafe extern "C" fn on_dismiss_permission_prompt(
    _: *mut cef_permission_handler_t,
    browser: *mut cef_browser_t,
    prompt_id: u64,
    _: cef_permission_request_result_t,
) {
    // SAFETY: the browser argument carries a reference we own.
    drop(unsafe { Ref::own(browser) });
    // Our own answers were taken off the list already; this is CEF giving up on it.
    withdraw(take(|p| p.prompt == Some(prompt_id)));
}

pub(super) unsafe extern "C" fn on_media_access_change(
    this: *mut cef_display_handler_t,
    browser: *mut cef_browser_t,
    video: i32,
    audio: i32,
) {
    // SAFETY: the browser argument carries a reference we own.
    drop(unsafe { Ref::own(browser) });
    let view = view(this).id();
    diagnostics::log(
        view,
        format_args!(
            "capturing: camera {}, microphone {}",
            video != 0,
            audio != 0
        ),
    );
    helper().send(&Event::MediaAccess {
        view,
        video: video != 0,
        audio: audio != 0,
    });
}
