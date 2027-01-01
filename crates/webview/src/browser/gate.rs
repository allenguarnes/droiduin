//! When a view's requests wait, so that every page starts with the view's overrides (the user
//! agent and client hints, no `window.chrome`, the color scheme, script and font settings),
//! which only DevTools sets.
//!
//! Chromium holds a page's DevTools messages to the renderer from the start of a navigation
//! until it has committed (`DevToolsSession::SuspendSendingMessagesToAgent` from
//! `RenderFrameDevToolsAgentHost::DidStartNavigation` to `DidFinishNavigation`), so a message
//! still unanswered when one starts reaches the new document only after its scripts may have
//! run, and its subresource requests may have gone out with Chromium's own identity. What the
//! renderer has answered is part of the session's state, which every later document gets
//! before it commits. A browser created without a document has no renderer to answer: its
//! overrides would wait for the first navigation and lose that race.
//!
//! So a browser first loads `about:blank`, which the app never hears of (no callbacks, no
//! history entry: it goes once a page commits), and the app's requests wait in order until
//! that document has loaded and its renderer has answered the overrides. Later setting changes
//! hold the requests after them the same way while the page is idle (during a navigation the
//! answer comes only after its commit, and holding the app's `stopLoading` or next load for
//! that is worse). A close never waits, a renderer that ends releases everything, and no
//! request waits longer than [`TIMEOUT_MS`].

use std::{sync::Arc, time::Instant};

use webview::protocol::{Request, settings};

use super::View;
use crate::{
    cef::{self, TID_UI},
    devtools, diagnostics,
};

/// How long requests wait at most, in ms: a renderer that never answers (busy in a script,
/// say) must not leave the view dead.
const TIMEOUT_MS: i64 = 5_000;

/// What a view's requests wait for.
pub(super) struct Gate {
    /// The first document, `about:blank`, has not finished loading.
    booting: bool,
    /// DevTools calls whose answer from the renderer the requests wait for.
    calls: Vec<i32>,
    /// The page's renderer is gone, so nothing answers until a document commits again.
    crashed: bool,
    /// When the browser was created, until requests first stop waiting.
    created: Option<Instant>,
}

impl Gate {
    pub(super) fn new() -> Gate {
        Gate {
            booting: true,
            calls: Vec::new(),
            crashed: false,
            created: None,
        }
    }

    /// A native CEF popup loads its target URL directly without a hidden `about:blank`.
    pub(super) fn new_popup() -> Gate {
        Gate {
            booting: false,
            ..Gate::new()
        }
    }

    fn open(&self) -> bool {
        !self.booting && self.calls.is_empty()
    }

    /// The browser exists and sent `calls`, which requests wait for with the first document.
    fn start(&mut self, calls: &[i32]) {
        self.calls.extend_from_slice(calls);
        self.created = Some(Instant::now());
    }

    /// Requests wait for call `id` if the page is `idle` and its renderer alive.
    fn hold(&mut self, id: i32, idle: bool) -> bool {
        let held = idle && !self.crashed;
        if held {
            self.calls.push(id);
        }
        held
    }

    /// The renderer answered call `id`; whether requests waited for it.
    fn answered(&mut self, id: i32) -> bool {
        let before = self.calls.len();
        self.calls.retain(|&c| c != id);
        self.calls.len() != before
    }

    /// The renderer ended (`gone`) or a document committed.
    fn renderer(&mut self, gone: bool) {
        self.crashed = gone;
        if gone {
            self.booting = false;
            self.calls.clear();
        }
    }

    /// Requests stop waiting for `calls`, and for the first document if `boot`; whether they
    /// still did.
    fn expire(&mut self, calls: &[i32], boot: bool) -> bool {
        let before = self.calls.len();
        self.calls.retain(|c| !calls.contains(c));
        let booting = boot && self.booting;
        if boot {
            self.booting = false;
        }
        booting || self.calls.len() != before
    }

    /// How long the first wait took, the first time requests stop waiting.
    fn ready(&mut self) -> Option<u128> {
        if !self.open() {
            return None;
        }
        Some(self.created.take()?.elapsed().as_millis())
    }
}

impl View {
    /// Handles a request for this view, or queues it while requests wait (UI thread).
    pub fn handle(self: &Arc<Self>, request: Request) {
        let close = matches!(request, Request::Close { .. });
        let mut queued = self.queued.lock().unwrap();
        if (close && self.browser().is_some()) || (queued.is_empty() && !self.held()) {
            if close {
                queued.clear(); // Nothing after a close matters.
            }
            drop(queued);
            self.dispatch(request);
        } else {
            queued.push(request);
        }
    }

    fn held(&self) -> bool {
        self.browser().is_none() || !self.gate.lock().unwrap().open()
    }

    /// Handles the requests that waited, in order, until one makes the next ones wait again
    /// (UI thread, outside CEF's callbacks: one may close the browser).
    fn replay(self: &Arc<Self>) {
        if let Some(ms) = self.gate.lock().unwrap().ready() {
            diagnostics::log(
                self.id(),
                format_args!("ready: overrides applied in {ms} ms"),
            );
        }
        while !self.held() {
            let mut queued = self.queued.lock().unwrap();
            if queued.is_empty() {
                return;
            }
            let request = queued.remove(0);
            drop(queued);
            self.dispatch(request);
        }
    }

    fn replay_later(self: &Arc<Self>) {
        let v = self.clone();
        cef::post(TID_UI, move || v.replay());
    }

    /// The browser has been created (`on_after_created`; UI thread): sends the page's
    /// overrides, which requests wait for with the first document.
    pub(super) fn created(self: &Arc<Self>) {
        let (user_agent, flags) = {
            let settings = self.settings.lock().unwrap();
            (settings.user_agent.clone(), settings.flags)
        };
        let mut calls = Vec::new();
        calls.extend(self.apply_user_agent(&user_agent));
        calls.push(self.apply_color_scheme(flags, None));
        if flags & settings::JAVASCRIPT == 0 {
            calls.push(self.apply_javascript(false, None));
        }
        calls.push(self.devtools_call(devtools::set_touch_screen));
        calls.push(self.devtools_call(devtools::enable_page));
        self.devtools_call(devtools::remove_window_chrome);
        self.devtools_call(devtools::auto_attach);
        self.devtools_call(|id| {
            self.nav.lock().unwrap().frame_call = id;
            devtools::get_target_info(id)
        });
        let pause = *self.pause.lock().unwrap();
        if pause.frozen {
            self.devtools_call(|id| devtools::set_lifecycle_state(id, true));
        }
        if pause.paused || pause.frozen {
            self.apply_pause(pause);
        }
        self.gate.lock().unwrap().start(&calls);
        self.expire_later(calls, true);
    }

    /// Requests wait for the renderer's answer to override call `id`, if any, while the page
    /// is idle.
    pub(super) fn hold(self: &Arc<Self>, id: Option<i32>) {
        let idle = !self.nav.lock().unwrap().loading;
        if let Some(id) = id
            && self.gate.lock().unwrap().hold(id, idle)
        {
            self.expire_later(vec![id], false);
        }
    }

    fn expire_later(self: &Arc<Self>, calls: Vec<i32>, boot: bool) {
        let v = self.clone();
        cef::post_delayed(TID_UI, TIMEOUT_MS, move || {
            if v.gate.lock().unwrap().expire(&calls, boot) {
                diagnostics::warn(
                    v.id(),
                    format_args!("no answer from the renderer in {TIMEOUT_MS} ms; going on"),
                );
                v.replay();
            }
        });
    }

    /// Whether the main frame still shows the first document, which nothing reports.
    pub(super) fn booting(&self) -> bool {
        self.gate.lock().unwrap().booting
    }

    /// The first document has finished loading (UI thread).
    pub(super) fn booted(self: &Arc<Self>) {
        self.gate.lock().unwrap().booting = false;
        self.replay_later();
    }

    /// The renderer answered DevTools call `id` (UI thread).
    pub(super) fn answered(self: &Arc<Self>, id: i32) {
        if self.gate.lock().unwrap().answered(id) {
            self.replay_later();
        }
    }

    /// The page's renderer ended (`gone`; requests stop waiting for answers) or a document
    /// committed (UI thread).
    pub(super) fn renderer(self: &Arc<Self>, gone: bool) {
        self.gate.lock().unwrap().renderer(gone);
        if gone {
            self.replay_later();
        }
    }

    /// A page committed (UI thread): drops the first document's history entry, if still
    /// there, once CEF's commit callbacks have run.
    pub(super) fn committed(self: &Arc<Self>) {
        if self.nav.lock().unwrap().boot_entry {
            let v = self.clone();
            cef::post(TID_UI, move || {
                v.devtools_call(devtools::reset_navigation_history);
                v.nav.lock().unwrap().boot_entry = false;
                v.report_history();
            });
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn waits_for_the_first_document_and_its_answers() {
        let mut gate = Gate::new();
        assert!(!gate.open());
        gate.start(&[1, 2]);
        gate.booting = false;
        assert!(!gate.open());
        assert!(gate.answered(2));
        assert!(!gate.answered(7), "a call nothing waits for");
        assert_eq!(gate.ready(), None);
        assert!(gate.answered(1));
        assert!(gate.open());
        assert!(gate.ready().is_some());
        assert_eq!(gate.ready(), None, "reported once");
    }

    #[test]
    fn holds_only_an_idle_live_page() {
        let mut gate = Gate::new();
        gate.booting = false;
        assert!(!gate.hold(3, false), "a navigation is under way");
        assert!(gate.open());
        assert!(gate.hold(4, true));
        assert!(!gate.open());
        gate.renderer(true);
        assert!(gate.open(), "a renderer that ends releases everything");
        assert!(
            !gate.hold(5, true),
            "nothing answers until a document commits"
        );
        gate.renderer(false);
        assert!(gate.hold(6, true));
    }

    #[test]
    fn expires() {
        let mut gate = Gate::new();
        gate.start(&[1]);
        assert!(gate.expire(&[1], true));
        assert!(gate.open());
        assert!(!gate.expire(&[1], true), "already answered");
        assert!(gate.hold(2, true));
        assert!(!gate.expire(&[9], false));
        assert!(gate.expire(&[2], false));
        assert!(gate.open());
    }
}
