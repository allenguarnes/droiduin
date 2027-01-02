//! One windowless CEF browser per app WebView ([`View`]) and the requests the app sends it;
//! its client and handlers are [`client`]. Everything here runs on CEF's UI thread except
//! frame releases ([`View::release`]) and resource requests (`resource`), which take
//! the view's locks.
//!
//! Settings: JavaScript, the user agent (with Android's client hints, `user_agent`), the
//! default font sizes and families, and the app theme's color scheme and algorithmic
//! darkening change live (DevTools overrides); DOM storage is applied by the
//! renderer at each new page (`renderer`), and the network blocks by `resource` at each
//! request; images and the minimum font sizes apply from
//! creation only (Chromium fixes them per browser). Browsers are created with JavaScript and
//! DOM storage on so that turning them on later works: a DevTools override can turn off what
//! the browser allows, never turn on what it does not, so JavaScript off is that override,
//! in place before the first page (`gate`). `onPause` hides the view; `pauseTimers` freezes every
//! page (timers and tasks stop) until `resumeTimers`. The session history goes to the app
//! with each state change (`history`); what pages ask the app is `prompts` and
//! `permissions`; copy, paste and
//! the context menu go through the app's clipboard (`editing`). Requests wait while the
//! overrides a page must start with are not in place yet (`gate`).

use std::{
    collections::HashMap,
    sync::{
        Arc, Mutex,
        atomic::{AtomicI32, AtomicU32, Ordering},
    },
};

use webview::protocol::{Event, FRAME_SLOTS, Request, Settings, key, mouse, nav, settings, touch};

mod client;
mod editing;
mod gate;
mod history;
mod permissions;
mod prompts;

use crate::{
    cef::{self, CefStr, Ref, call, *},
    devtools, keys,
    paint::{Frames, Output, Sent},
    renderer,
    resource::Page,
    server::helper,
    user_agent, web_message,
};

/// A touchpad scroll as Chromium gets one from a desktop touchpad: phased precise-pixel wheel
/// events while the fingers are down, then a touchpad fling, whose momentum Chromium's own
/// fling controller generates (as wheel events with a momentum phase). `x`/`y` in DIPs.
#[allow(clippy::too_many_arguments)]
fn swipe(
    h: *mut cef_browser_host_t,
    kind: u8,
    x: f32,
    y: f32,
    modifiers: u32,
    dx: i32,
    dy: i32,
    scale: f32,
) {
    let (dx, dy) = (dx as f32 / scale, dy as f32 / scale);
    let gesture = |type_| cef_gesture_input_event_t {
        size: size_of::<cef_gesture_input_event_t>(),
        type_,
        modifiers,
        x,
        y,
        screen_x: x,
        screen_y: y,
        source_device: CEF_GESTURE_DEVICE_TOUCHPAD,
        primary_pointer_type: CEF_POINTER_TYPE_UNKNOWN,
        velocity_x: if type_ == CEF_GESTURE_EVENT_FLING_START {
            dx
        } else {
            0.0
        },
        velocity_y: if type_ == CEF_GESTURE_EVENT_FLING_START {
            dy
        } else {
            0.0
        },
        ..Default::default()
    };
    if kind == mouse::SWIPE_BEGIN {
        // New contact stops a running fling (Chromium drops it when none runs).
        call!(
            h,
            send_gesture_event,
            &gesture(CEF_GESTURE_EVENT_FLING_CANCEL)
        );
    }
    let fling = kind == mouse::SWIPE_END && (dx != 0.0 || dy != 0.0);
    let wheel = cef_wheel_input_event_t {
        size: size_of::<cef_wheel_input_event_t>(),
        modifiers,
        x,
        y,
        screen_x: x,
        screen_y: y,
        delta_x: if kind == mouse::SWIPE_END { 0.0 } else { dx },
        delta_y: if kind == mouse::SWIPE_END { 0.0 } else { dy },
        delta_units: CEF_GESTURE_SCROLL_PRECISE_PIXEL,
        phase: match kind {
            mouse::SWIPE_BEGIN => CEF_WHEEL_PHASE_BEGAN,
            mouse::SWIPE => CEF_WHEEL_PHASE_CHANGED,
            _ => CEF_WHEEL_PHASE_ENDED,
        },
        // Without a fling, tell Chromium no momentum follows so the scroll ends now.
        momentum_phase: if kind == mouse::SWIPE_END && !fling {
            CEF_WHEEL_PHASE_BLOCKED
        } else {
            CEF_WHEEL_PHASE_NONE
        },
        ..Default::default()
    };
    call!(h, send_wheel_event, &wheel);
    if fling {
        call!(
            h,
            send_gesture_event,
            &gesture(CEF_GESTURE_EVENT_FLING_START)
        );
    }
}

/// Size and density of a view.
#[derive(Clone, Copy)]
struct Geometry {
    width: u32,
    height: u32,
    scale: f32,
}

impl Geometry {
    /// The view rectangle in DIPs.
    fn dips(self) -> (i32, i32) {
        let d = |px: u32| ((px as f32 / self.scale).ceil() as i32).max(1);
        (d(self.width), d(self.height))
    }
}

/// The main frame's state as last reported to the app.
#[derive(Default)]
struct NavState {
    url: String,
    /// The main frame's DevTools id (the page target's), and the `Target.getTargetInfo`
    /// call that asks for it.
    frame: String,
    frame_call: i32,
    /// The main frame's URL without the fragment as of its last commit (a new document or
    /// `Page.navigatedWithinDocument`).
    document: String,
    loading: bool,
    can_back: bool,
    can_forward: bool,
    /// The session history still starts with the first document's entry (`gate`'s
    /// `about:blank`), which the app never sees and cannot go back to; it goes once a page
    /// commits.
    boot_entry: bool,
}

static PENDING_POPUPS: Mutex<Vec<(u32, Arc<View>)>> = Mutex::new(Vec::new());
static NEXT_POPUP_ID: AtomicU32 = AtomicU32::new(1);

type LoadRelease = Box<dyn FnOnce(Option<u32>) + Send>;

pub struct View {
    id: AtomicU32,
    browser: Mutex<Option<Ref<cef_browser_t>>>,
    /// Requests that arrived while they wait (`gate`), replayed in order.
    queued: Mutex<Vec<Request>>,
    gate: Mutex<gate::Gate>,
    geometry: Mutex<Geometry>,
    settings: Mutex<Settings>,
    frames: Mutex<Frames>,
    nav: Mutex<NavState>,
    /// The page `loadDataWithBaseURL` put at a URL.
    page: Mutex<Option<(String, Arc<Page>)>>,
    /// Mouse buttons held, as CEF event flags.
    buttons: Mutex<u32>,
    devtools_ids: AtomicI32,
    /// DevTools message id to `evaluateJavascript` id.
    evaluations: Mutex<HashMap<i32, u32>>,
    /// DevTools message id to `PrintPdf` id.
    prints: Mutex<HashMap<i32, u32>>,
    devtools: Mutex<Option<Ref<cef_registration_t>>>,
    /// The DevTools sessions of the page's out-of-process (cross-site) frames.
    frame_sessions: Mutex<Vec<String>>,
    /// What the next main-frame navigation gets (`loadUrl` with headers, `postUrl`).
    next_load: Mutex<Option<NextLoad>>,
    /// Hidden by `onPause`, frozen by `pauseTimers`.
    pause: Mutex<Pause>,
    /// The page's selection (see `editing`).
    selection: Mutex<editing::Selection>,
    /// First GET URL of a pending popup, held until adoption so requests never run as view 0.
    deferred_url: Mutex<Option<String>>,
    /// Non-GET resource loads held while a pending popup still has `id == 0`.
    held_loads: Mutex<Vec<LoadRelease>>,
    /// Events produced while a pending popup still has `id == 0`, replayed on adoption.
    pending_events: Mutex<Vec<Event>>,
}

/// What the next main-frame navigation gets besides its URL.
pub enum NextLoad {
    /// Extra request headers, `Name: value` lines.
    Headers(String),
    /// A form POST of this body.
    Post(Vec<u8>),
}

#[derive(Default, Clone, Copy)]
struct Pause {
    paused: bool,
    frozen: bool,
}

impl View {
    pub fn id(&self) -> u32 {
        self.id.load(Ordering::Relaxed)
    }

    pub(super) fn new_pending_popup(parent: &Arc<View>) -> (u32, Arc<View>) {
        let popup_id = NEXT_POPUP_ID.fetch_add(1, Ordering::Relaxed);
        let geometry = *parent.geometry.lock().unwrap();
        let settings = parent.settings.lock().unwrap().clone();
        let popup = Arc::new(View {
            id: AtomicU32::new(0),
            browser: Mutex::new(None),
            queued: Mutex::new(Vec::new()),
            gate: Mutex::new(gate::Gate::new_popup()),
            geometry: Mutex::new(geometry),
            settings: Mutex::new(settings),
            frames: Mutex::new(Frames::default()),
            nav: Mutex::new(NavState::default()),
            page: Mutex::new(None),
            buttons: Mutex::new(0),
            devtools_ids: AtomicI32::new(1),
            evaluations: Mutex::new(HashMap::new()),
            prints: Mutex::new(HashMap::new()),
            devtools: Mutex::new(None),
            frame_sessions: Mutex::new(Vec::new()),
            next_load: Mutex::new(None),
            pause: Mutex::new(Pause::default()),
            selection: Mutex::new(editing::Selection::default()),
            deferred_url: Mutex::new(None),
            held_loads: Mutex::new(Vec::new()),
            pending_events: Mutex::new(Vec::new()),
        });
        PENDING_POPUPS
            .lock()
            .unwrap()
            .push((popup_id, popup.clone()));
        (popup_id, popup)
    }

    /// Saves a pending popup's initial GET URL to load once the app claims it.
    pub(super) fn defer_popup_url(&self, url: String) {
        *self.deferred_url.lock().unwrap() = Some(url);
    }

    /// Holds a resource load until a pending popup is claimed or discarded; runs immediately
    /// if the view already has an id.
    pub fn hold_load(&self, release: LoadRelease) {
        let mut held = self.held_loads.lock().unwrap();
        let id = self.id();
        if id != 0 {
            drop(held);
            release(Some(id));
            return;
        }
        held.push(release);
    }

    /// Closes a pending popup declined by the app's `onCreateWindow`.
    pub fn discard_pending_popup(popup_id: u32) {
        let removed = {
            let mut q = PENDING_POPUPS.lock().unwrap();
            q.iter()
                .position(|(id, _)| *id == popup_id)
                .map(|i| q.remove(i).1)
        };
        if let Some(popup) = removed {
            popup.pending_events.lock().unwrap().clear();
            popup.deferred_url.lock().unwrap().take();
            let held = std::mem::take(&mut *popup.held_loads.lock().unwrap());
            for release in held {
                release(None);
            }
            popup.handle(Request::Close { view: 0 });
        }
    }

    /// Drops `view` from the pending popup queue if it closed before adoption.
    pub(super) fn remove_pending_popup(view: &Arc<View>) {
        PENDING_POPUPS
            .lock()
            .unwrap()
            .retain(|(_, v)| !Arc::ptr_eq(v, view));
        let held = std::mem::take(&mut *view.held_loads.lock().unwrap());
        for release in held {
            release(None);
        }
    }

    /// Closes every pending popup that was never adopted (helper shutdown).
    pub fn close_pending_popups() {
        let popups: Vec<Arc<View>> = PENDING_POPUPS
            .lock()
            .unwrap()
            .drain(..)
            .map(|(_, v)| v)
            .collect();
        for popup in popups {
            let held = std::mem::take(&mut *popup.held_loads.lock().unwrap());
            for release in held {
                release(None);
            }
            popup.handle(Request::Close { view: 0 });
        }
    }

    /// Creates the view's browser (asynchronously; see `on_after_created`), or claims
    /// pending popup `popup` when non-zero.
    pub fn create(
        id: u32,
        popup: u32,
        width: u32,
        height: u32,
        scale: f32,
        settings: Settings,
        bridge_key: u128,
    ) -> Arc<View> {
        let pending = if popup != 0 {
            let mut q = PENDING_POPUPS.lock().unwrap();
            q.iter()
                .position(|(pid, _)| *pid == popup)
                .map(|i| q.remove(i).1)
        } else {
            None
        };
        if let Some(view) = pending {
            let (flushed, held, deferred) = {
                let mut events = view.pending_events.lock().unwrap();
                let mut loads = view.held_loads.lock().unwrap();
                view.id.store(id, Ordering::Relaxed);
                (
                    std::mem::take(&mut *events),
                    std::mem::take(&mut *loads),
                    view.deferred_url.lock().unwrap().take(),
                )
            };
            let next_geo = Geometry {
                width: width.max(1),
                height: height.max(1),
                scale: if scale > 0.0 { scale } else { 1.0 },
            };
            let (resized, rescaled) = {
                let mut g = view.geometry.lock().unwrap();
                let rescaled = next_geo.scale != g.scale;
                let resized = rescaled || next_geo.width != g.width || next_geo.height != g.height;
                *g = next_geo;
                (resized, rescaled)
            };
            if resized && let Some(host) = view.host() {
                if rescaled {
                    call!(host.get(), notify_screen_info_changed);
                }
                call!(host.get(), was_resized);
            }
            if view.browser().is_some() {
                view.configure(settings);
            } else {
                *view.settings.lock().unwrap() = settings;
            }
            for mut event in flushed {
                set_event_view(&mut event, id);
                helper().send(&event);
            }
            // What it painted while pending.
            view.flush(&mut view.frames.lock().unwrap());
            for release in held {
                release(Some(id));
            }
            if let Some(url) = deferred {
                view.handle(Request::LoadUrl {
                    view: id,
                    url,
                    headers: String::new(),
                });
            }
            return view;
        }
        let view = Arc::new(View {
            id: AtomicU32::new(id),
            browser: Mutex::new(None),
            queued: Mutex::new(Vec::new()),
            gate: Mutex::new(gate::Gate::new()),
            geometry: Mutex::new(Geometry {
                width: width.max(1),
                height: height.max(1),
                scale: if scale > 0.0 { scale } else { 1.0 },
            }),
            settings: Mutex::new(settings.clone()),
            frames: Mutex::new(Frames::default()),
            nav: Mutex::new(NavState {
                boot_entry: true,
                ..Default::default()
            }),
            page: Mutex::new(None),
            buttons: Mutex::new(0),
            devtools_ids: AtomicI32::new(1),
            evaluations: Mutex::new(HashMap::new()),
            prints: Mutex::new(HashMap::new()),
            devtools: Mutex::new(None),
            frame_sessions: Mutex::new(Vec::new()),
            next_load: Mutex::new(None),
            pause: Mutex::new(Pause::default()),
            selection: Mutex::new(editing::Selection::default()),
            deferred_url: Mutex::new(None),
            held_loads: Mutex::new(Vec::new()),
            pending_events: Mutex::new(Vec::new()),
        });
        let client = client::new(&view);
        let mut window = cef_window_info_t {
            size: size_of::<cef_window_info_t>(),
            windowless_rendering_enabled: 1,
            runtime_style: CEF_RUNTIME_STYLE_ALLOY,
            ..Default::default()
        };
        let (w, h) = view.geometry.lock().unwrap().dips();
        window.bounds = cef_rect_t {
            x: 0,
            y: 0,
            width: w,
            height: h,
        };
        let state = |on: bool| if on { STATE_ENABLED } else { STATE_DISABLED };
        let size = |px: u32| px.min(i32::MAX as u32) as i32;
        let mut browser_settings = cef_browser_settings_t {
            size: size_of::<cef_browser_settings_t>(),
            windowless_frame_rate: 60,
            // JavaScript off is a DevTools override (`created`), which can be lifted later.
            javascript: STATE_ENABLED,
            local_storage: STATE_ENABLED,
            image_loading: state(settings.has(settings::LOAD_IMAGES)),
            default_font_size: size(settings.default_font_size),
            default_fixed_font_size: size(settings.default_fixed_font_size),
            minimum_font_size: size(settings.minimum_font_size),
            minimum_logical_font_size: size(settings.minimum_logical_font_size),
            background_color: 0xffff_ffff,
            ..Default::default()
        };
        let f = &settings.font_families;
        let b = &mut browser_settings;
        let families = [
            (&mut b.standard_font_family, &f.standard),
            (&mut b.fixed_font_family, &f.fixed),
            (&mut b.serif_font_family, &f.serif),
            (&mut b.sans_serif_font_family, &f.sans_serif),
            (&mut b.cursive_font_family, &f.cursive),
            (&mut b.fantasy_font_family, &f.fantasy),
        ];
        for (field, family) in families {
            cef::set_string(field, family);
        }
        // Tells the renderers hosting this browser which view it is and its bridge key
        // (`renderer`; why only they get it: `webview::bridge`).
        // SAFETY: returns a new dictionary; create_browser takes its reference.
        let extra = unsafe { cef::lib().cef_dictionary_value_create() };
        if !extra.is_null() {
            let key = CefStr::new(renderer::VIEW_KEY);
            call!(extra, set_int, key.as_ptr(), id as i32);
            let (key, value) = (
                CefStr::new(renderer::BRIDGE_KEY),
                CefStr::new(&format!("{bridge_key:032x}")),
            );
            call!(extra, set_string, key.as_ptr(), value.as_ptr());
        }
        // Android reports no page for the empty WebView: this one is `gate`'s, unreported.
        let url = CefStr::new("about:blank");
        // SAFETY: the client and extra_info references are CEF's from here on; the other
        // arguments are read during the call.
        let ok = unsafe {
            cef::lib().cef_browser_host_create_browser(
                &window,
                client,
                url.as_ptr(),
                &browser_settings,
                extra,
                std::ptr::null_mut(),
            )
        };
        let b = &mut browser_settings;
        for field in [
            &mut b.standard_font_family,
            &mut b.fixed_font_family,
            &mut b.serif_font_family,
            &mut b.sans_serif_font_family,
            &mut b.cursive_font_family,
            &mut b.fantasy_font_family,
        ] {
            cef::clear_string(field);
        }
        if ok == 0 {
            eprintln!("webview: creating the browser for view {id} failed");
        }
        view
    }

    fn browser(&self) -> Option<Ref<cef_browser_t>> {
        self.browser.lock().unwrap().clone()
    }

    fn host(&self) -> Option<Ref<cef_browser_host_t>> {
        let browser = self.browser()?;
        // SAFETY: get_host returns a new reference.
        unsafe { Ref::own(call!(browser.get(), get_host)) }
    }

    fn dispatch(self: &Arc<Self>, request: Request) {
        let Some(browser) = self.browser() else {
            return;
        };
        let b = browser.get();
        match request {
            Request::Resize {
                width,
                height,
                scale,
                ..
            } => {
                let mut g = self.geometry.lock().unwrap();
                let rescaled = scale > 0.0 && scale != g.scale;
                *g = Geometry {
                    width: width.max(1),
                    height: height.max(1),
                    scale: if scale > 0.0 { scale } else { g.scale },
                };
                drop(g);
                if let Some(host) = self.host() {
                    if rescaled {
                        call!(host.get(), notify_screen_info_changed);
                    }
                    call!(host.get(), was_resized);
                }
            }
            Request::Close { .. } => {
                if let Some(host) = self.host() {
                    call!(host.get(), close_browser, 1);
                }
            }
            Request::LoadUrl { url, headers, .. } => {
                *self.page.lock().unwrap() = None;
                *self.next_load.lock().unwrap() =
                    (!headers.is_empty()).then_some(NextLoad::Headers(headers));
                load(b, &url);
            }
            Request::PostUrl { url, data, .. } => {
                *self.page.lock().unwrap() = None;
                *self.next_load.lock().unwrap() = Some(NextLoad::Post(data));
                load(b, &url);
            }
            Request::Find {
                text,
                forward,
                find_next,
                ..
            } => {
                if let Some(host) = self.host() {
                    // CEF's last argument is Chrome's FindTabHelper `find_match` (select a
                    // match), which continues the session for the same text. A new search
                    // ends the old session first, so it starts over at the first match.
                    if !find_next {
                        call!(host.get(), stop_finding, 0);
                    }
                    let text = CefStr::new(&text);
                    call!(host.get(), find, text.as_ptr(), i32::from(forward), 0, 1);
                }
            }
            Request::StopFinding { clear, .. } => {
                if let Some(host) = self.host() {
                    call!(host.get(), stop_finding, i32::from(clear));
                }
            }
            Request::Zoom { page_scale, .. } => {
                self.devtools_call(|id| devtools::set_page_scale_factor(id, page_scale));
            }
            Request::LoadData {
                data,
                mime,
                encoding,
                base_url,
                ..
            } => {
                // Matched against the URLs Chromium requests, which are canonical: an app's
                // `file:////data/...` base is requested as `file:///data/...`.
                let base_url = canonical(&base_url);
                let page = Page::new(data, mime, encoding);
                *self.page.lock().unwrap() = Some((base_url.clone(), Arc::new(page)));
                load(b, &base_url);
            }
            Request::Navigate { op, .. } => match op {
                nav::RELOAD => call!(b, reload),
                nav::STOP => call!(b, stop_load),
                nav::BACK if !self.nav.lock().unwrap().boot_entry => call!(b, go_back),
                nav::FORWARD => call!(b, go_forward),
                _ => {}
            },
            Request::Evaluate { id, script, .. } => {
                let msg = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
                self.evaluations.lock().unwrap().insert(msg, id);
                if !self.send_devtools(&devtools::evaluate(msg, &script)) {
                    self.evaluations.lock().unwrap().remove(&msg);
                    helper().send(&Event::JsResult {
                        view: self.id(),
                        id,
                        json: "null".into(),
                    });
                }
            }
            Request::PrintPdf {
                id,
                width,
                height,
                top,
                bottom,
                left,
                right,
                ..
            } => {
                let msg = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
                self.prints.lock().unwrap().insert(msg, id);
                let paper = [width, height, top, bottom, left, right];
                if !self.send_devtools(&devtools::print_to_pdf(msg, paper)) {
                    self.prints.lock().unwrap().remove(&msg);
                    helper().send(&Event::Pdf {
                        view: self.id(),
                        id,
                        data: Vec::new(),
                        error: "the page is gone".into(),
                    });
                }
            }
            Request::PostWebReply {
                frame,
                document,
                listener,
                data,
                ..
            } => web_message::reply(&browser, &frame, document, &listener, &data),
            Request::Configure { settings, .. } => self.configure(settings),
            Request::ClearCache { .. } => {
                self.devtools_call(devtools::clear_browser_cache);
            }
            Request::ClearHistory { .. } => {
                self.devtools_call(devtools::reset_navigation_history);
                let mut nav = self.nav.lock().unwrap();
                nav.can_back = false;
                nav.can_forward = false;
                drop(nav);
                self.report_state();
            }
            Request::Pause { paused, .. } => {
                let mut pause = self.pause.lock().unwrap();
                pause.paused = paused;
                let p = *pause;
                drop(pause);
                self.apply_pause(p);
            }
            Request::Mouse {
                kind,
                x,
                y,
                button,
                clicks,
                meta,
                dx,
                dy,
                ..
            } => self.mouse(kind, x, y, button, clicks, meta, dx, dy),
            Request::Touch {
                kind,
                id,
                x,
                y,
                meta,
                ..
            } => self.touch(kind, id, x, y, meta),
            Request::Key {
                kind,
                key_code,
                character,
                meta,
                ..
            } => {
                self.before_key(kind, key_code, meta);
                self.key(kind, key_code, character, meta);
            }
            Request::Edit { op, text, .. } => self.edit(op, &text),
            Request::Focus { focused, .. } => {
                if let Some(host) = self.host() {
                    call!(host.get(), set_focus, i32::from(focused));
                }
            }
            _ => {}
        }
    }

    fn configure(self: &Arc<Self>, settings: Settings) {
        let old = std::mem::replace(&mut *self.settings.lock().unwrap(), settings.clone());
        let javascript = settings.has(settings::JAVASCRIPT);
        if old.has(settings::JAVASCRIPT) != javascript {
            let sessions = self.frame_sessions.lock().unwrap().clone();
            for session in &sessions {
                self.apply_javascript(javascript, Some(session));
            }
            self.hold(Some(self.apply_javascript(javascript, None)));
        }
        if old.user_agent != settings.user_agent {
            self.hold(self.apply_user_agent(&settings.user_agent));
        }
        if (old.default_font_size, old.default_fixed_font_size)
            != (settings.default_font_size, settings.default_fixed_font_size)
        {
            self.hold(Some(self.devtools_call(|id| {
                devtools::set_font_sizes(
                    id,
                    settings.default_font_size,
                    settings.default_fixed_font_size,
                )
            })));
        }
        if old.font_families != settings.font_families {
            self.hold(Some(self.devtools_call(|id| {
                devtools::set_font_families(id, &settings.font_families)
            })));
        }
        const SCHEME: u32 = settings::DARK | settings::FORCE_DARK;
        if old.flags & SCHEME != settings.flags & SCHEME {
            let sessions = self.frame_sessions.lock().unwrap().clone();
            for session in &sessions {
                self.apply_color_scheme(settings.flags, Some(session));
            }
            self.hold(Some(self.apply_color_scheme(settings.flags, None)));
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn mouse(
        &self,
        kind: u8,
        x: i32,
        y: i32,
        button: u8,
        clicks: u32,
        meta: u32,
        dx: i32,
        dy: i32,
    ) {
        let Some(host) = self.host() else { return };
        let scale = self.geometry.lock().unwrap().scale;
        let flag = match button {
            mouse::MIDDLE => EVENTFLAG_MIDDLE_MOUSE_BUTTON,
            mouse::RIGHT => EVENTFLAG_RIGHT_MOUSE_BUTTON,
            _ => EVENTFLAG_LEFT_MOUSE_BUTTON,
        };
        let mut buttons = self.buttons.lock().unwrap();
        match kind {
            mouse::DOWN => *buttons |= flag,
            mouse::UP => *buttons &= !flag,
            _ => {}
        }
        let event = cef_mouse_event_t {
            x: (x as f32 / scale).round() as i32,
            y: (y as f32 / scale).round() as i32,
            modifiers: keys::modifiers(meta) | *buttons,
        };
        drop(buttons);
        let h = host.get();
        match kind {
            mouse::MOVE | mouse::LEAVE => {
                call!(
                    h,
                    send_mouse_move_event,
                    &event,
                    i32::from(kind == mouse::LEAVE)
                )
            }
            mouse::DOWN | mouse::UP => call!(
                h,
                send_mouse_click_event,
                &event,
                button as cef_mouse_button_type_t,
                i32::from(kind == mouse::UP),
                clicks.max(1) as i32
            ),
            mouse::WHEEL => call!(h, send_mouse_wheel_event, &event, dx, dy),
            mouse::SWIPE_BEGIN | mouse::SWIPE | mouse::SWIPE_END => swipe(
                h,
                kind,
                x as f32 / scale,
                y as f32 / scale,
                event.modifiers,
                dx,
                dy,
                scale,
            ),
            _ => {}
        }
    }

    /// A finger, as Chromium gets one from a touchscreen: its own gesture detection makes
    /// taps, drag scrolls and flings of it, as in Android's WebView. `x`/`y` in px.
    fn touch(&self, kind: u8, id: u32, x: f32, y: f32, meta: u32) {
        let Some(host) = self.host() else { return };
        let scale = self.geometry.lock().unwrap().scale;
        let event = cef_touch_event_t {
            id: id as i32,
            x: x / scale,
            y: y / scale,
            pressure: if kind == touch::RELEASED { 0.0 } else { 1.0 },
            type_: cef_touch_event_type_t::from(kind),
            modifiers: keys::modifiers(meta),
            pointer_type: CEF_POINTER_TYPE_TOUCH,
            ..Default::default()
        };
        call!(host.get(), send_touch_event, &event);
    }

    fn key(&self, kind: u8, key_code: u32, character: u32, meta: u32) {
        let Some(host) = self.host() else { return };
        let modifiers = keys::modifiers(meta);
        let ch = keys::character(key_code, character);
        let mut event = cef_key_event_t {
            size: size_of::<cef_key_event_t>(),
            type_: if kind == key::UP {
                KEYEVENT_KEYUP
            } else {
                KEYEVENT_RAWKEYDOWN
            },
            modifiers,
            windows_key_code: keys::windows_key_code(key_code),
            character: ch,
            unmodified_character: ch,
            ..Default::default()
        };
        call!(host.get(), send_key_event, &event);
        let shortcut = modifiers & (EVENTFLAG_CONTROL_DOWN | EVENTFLAG_ALT_DOWN) != 0;
        if kind == key::DOWN && ch != 0 && !shortcut {
            event.type_ = KEYEVENT_CHAR;
            call!(host.get(), send_key_event, &event);
        }
    }

    /// Freezes or thaws the page (`pauseTimers`, UI thread).
    pub fn freeze(&self, frozen: bool) {
        let mut pause = self.pause.lock().unwrap();
        if pause.frozen == frozen {
            return;
        }
        pause.frozen = frozen;
        let p = *pause;
        drop(pause);
        self.devtools_call(|id| devtools::set_lifecycle_state(id, frozen));
        self.apply_pause(p);
    }

    /// Hides the view while it is paused or frozen. (Freezing hides it too; thawing does not
    /// show it again by itself.)
    fn apply_pause(&self, p: Pause) {
        if let Some(host) = self.host() {
            call!(host.get(), was_hidden, i32::from(p.paused || p.frozen));
        }
    }

    /// Sends the DevTools message `message(id)` with a fresh id, not waiting for a result;
    /// returns the id.
    fn devtools_call(&self, message: impl FnOnce(i32) -> String) -> i32 {
        let id = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
        self.send_devtools(&message(id));
        id
    }

    /// Sends a DevTools protocol message; false if the browser is gone.
    fn send_devtools(&self, json: &str) -> bool {
        let Some(host) = self.host() else {
            return false;
        };
        call!(
            host.get(),
            send_dev_tools_message,
            json.as_ptr().cast(),
            json.len()
        ) != 0
    }

    /// Sets the user agent of the page and its frames; the page's call id, if any.
    fn apply_user_agent(&self, user_agent: &str) -> Option<i32> {
        let sessions = self.frame_sessions.lock().unwrap().clone();
        let call = self.apply_user_agent_to(user_agent, None);
        for session in &sessions {
            self.apply_user_agent_to(user_agent, Some(session));
        }
        call
    }

    /// Sets the user agent of the page, or of the frame of DevTools session `session`; the
    /// call id, if any.
    fn apply_user_agent_to(&self, user_agent: &str, session: Option<&str>) -> Option<i32> {
        if user_agent.is_empty() {
            return None;
        }
        let hints = user_agent::client_hints(user_agent, &user_agent::chromium_version());
        Some(self.devtools_call_in(session, |id| {
            devtools::set_user_agent(id, user_agent, hints.as_ref())
        }))
    }

    /// Sets `prefers-color-scheme` and algorithmic darkening as the [`settings::DARK`] and
    /// [`settings::FORCE_DARK`] bits of `flags` say, for the page or the frame of DevTools
    /// session `session`; the color scheme's call id. Android's WebView (`AwDarkMode`) follows
    /// the app's theme, never the desktop's.
    fn apply_color_scheme(&self, flags: u32, session: Option<&str>) -> i32 {
        let dark = flags & settings::DARK != 0;
        let force = flags & settings::FORCE_DARK != 0;
        self.devtools_call_in(session, |id| devtools::set_auto_dark_mode(id, force));
        self.devtools_call_in(session, |id| devtools::set_color_scheme(id, dark || force))
    }

    /// Turns script execution on or off for the page, or the frame of DevTools session
    /// `session`; the call id. As on Android, it applies at once: scripts already running
    /// finish, and new ones (the next page's too) run only while it is on.
    fn apply_javascript(&self, on: bool, session: Option<&str>) -> i32 {
        self.devtools_call_in(session, |id| {
            devtools::set_script_execution_disabled(id, !on)
        })
    }

    /// DevTools attached a new target of the page (see `devtools::auto_attach`), which waits
    /// to start: a cross-site frame first gets what the page has (the user agent, no
    /// `window.chrome`, a touchscreen) and attaches its own subframes.
    fn attached(&self, session: String, frame: bool) {
        let s = Some(&session[..]);
        if frame {
            let (user_agent, flags) = {
                let settings = self.settings.lock().unwrap();
                (settings.user_agent.clone(), settings.flags)
            };
            self.apply_user_agent_to(&user_agent, s);
            self.apply_color_scheme(flags, s);
            if flags & settings::JAVASCRIPT == 0 {
                self.apply_javascript(false, s);
            }
            self.devtools_call_in(s, devtools::set_touch_screen);
            self.devtools_call_in(s, devtools::enable_page);
            self.devtools_call_in(s, devtools::remove_window_chrome);
            self.devtools_call_in(s, devtools::auto_attach);
        }
        self.devtools_call_in(s, devtools::run_if_waiting);
        if frame {
            self.frame_sessions.lock().unwrap().push(session);
        }
    }

    fn detached(&self, session: &str) {
        self.frame_sessions.lock().unwrap().retain(|s| s != session);
    }

    /// [`Self::devtools_call`] in DevTools session `session`, or the page's for `None`.
    fn devtools_call_in(&self, session: Option<&str>, message: impl FnOnce(i32) -> String) -> i32 {
        match session {
            None => self.devtools_call(message),
            Some(session) => {
                let id = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
                // (CEF reports no results for a session's messages; they still apply.)
                self.send_devtools(&devtools::in_session(&message(id), session));
                id
            }
        }
    }

    /// The view's settings flags ([`settings`]).
    pub fn flags(&self) -> u32 {
        self.settings.lock().unwrap().flags
    }

    /// What this main-frame navigation gets, if `loadUrl` or `postUrl` gave something.
    pub fn take_next_load(&self) -> Option<NextLoad> {
        self.next_load.lock().unwrap().take()
    }

    /// Deletes the web storage of `origins` (UI thread; see `devtools::clear_data_for_origin`).
    pub fn delete_storage(&self, origins: &[String]) {
        for origin in origins {
            self.devtools_call(|id| devtools::clear_data_for_origin(id, origin));
        }
    }

    /// Sends `event`, or buffers it while a pending popup still has `id == 0`.
    pub(super) fn emit(&self, event: Event) {
        let mut pending = self.pending_events.lock().unwrap();
        if self.id() == 0 {
            pending.push(event);
            return;
        }
        drop(pending);
        helper().send(&event);
    }

    /// Sends the session history to the app (UI thread).
    fn report_history(&self) {
        if let Some(host) = self.host() {
            let boot_entry = self.nav.lock().unwrap().boot_entry;
            self.emit(history::event(self.id(), host.get(), boot_entry));
        }
    }

    /// The app released slot `slot` of buffer `generation` (release thread).
    pub fn release(&self, generation: u32, slot: u32) {
        let mut frames = self.frames.lock().unwrap();
        if frames.release(generation, slot) {
            self.flush(&mut frames);
        }
    }

    fn flush(&self, frames: &mut Frames) {
        let view = self.id();
        if view == 0 {
            // A pending popup's damage adds up until the app claims it.
            return;
        }
        match frames.flush() {
            Ok(Some(Output::Buffer(shm, generation, width, height, sent))) => {
                helper().send_fd(
                    &Event::Buffer {
                        view,
                        generation,
                        width,
                        height,
                        slots: FRAME_SLOTS,
                    },
                    shm.fd(),
                );
                helper().send(&frame_event(view, sent));
            }
            Ok(Some(Output::Frame(sent))) => helper().send(&frame_event(view, sent)),
            Ok(None) => {}
            Err(e) => eprintln!("webview: frame buffer for view {view}: {e}"),
        }
    }

    /// The page `loadDataWithBaseURL` put at `url`, if any.
    pub fn page(&self, url: &str) -> Option<Arc<Page>> {
        match &*self.page.lock().unwrap() {
            Some((at, page)) if at == url => Some(page.clone()),
            _ => None,
        }
    }

    fn report_state(&self) {
        let nav = self.nav.lock().unwrap();
        let event = Event::State {
            view: self.id(),
            url: nav.url.clone(),
            loading: nav.loading,
            can_back: nav.can_back,
            can_forward: nav.can_forward,
        };
        drop(nav);
        self.emit(event);
        self.report_history();
    }
}

fn set_event_view(event: &mut Event, id: u32) {
    match event {
        Event::Title { view, .. }
        | Event::Progress { view, .. }
        | Event::PageStarted { view, .. }
        | Event::PageFinished { view, .. }
        | Event::LoadError { view, .. }
        | Event::VisitedHistory { view, .. }
        | Event::State { view, .. }
        | Event::History { view, .. }
        | Event::SslError { view, .. }
        | Event::Console { view, .. }
        | Event::JsDialog { view, .. } => *view = id,
        _ => {}
    }
}

fn frame_event(view: u32, Sent { slot, rect: r, seq }: Sent) -> Event {
    Event::Frame {
        view,
        seq,
        slot,
        x: r.x,
        y: r.y,
        w: r.w,
        h: r.h,
    }
}

/// `url` as Chromium canonicalizes it (a `CefRequest` keeps its URL as a `GURL`), or as it
/// is if Chromium can't parse it.
fn canonical(url: &str) -> String {
    // SAFETY: cef_request_create returns a new reference.
    let Some(request) = (unsafe { Ref::own(lib().cef_request_create()) }) else {
        return url.to_owned();
    };
    let raw = CefStr::new(url);
    call!(request.get(), set_url, raw.as_ptr());
    let spec = userfree(call!(request.get(), get_url));
    if spec.is_empty() {
        url.to_owned()
    } else {
        spec
    }
}

fn load(browser: *mut cef_browser_t, url: &str) {
    // SAFETY: get_main_frame returns a new reference.
    if let Some(frame) = unsafe { Ref::own(call!(browser, get_main_frame)) } {
        let url = CefStr::new(url);
        call!(frame.get(), load_url, url.as_ptr());
    }
}
