//! One windowless CEF browser per app WebView ([`View`]): its client and handlers (render,
//! display, load, life span, request), and the requests the app sends it. Everything here runs
//! on CEF's UI thread except painting acknowledgements ([`View::ack`]) and resource requests
//! (`resource`), which take the view's locks.

use std::{
    collections::HashMap,
    sync::{
        Arc, Mutex,
        atomic::{AtomicI32, Ordering},
    },
};

use webview::protocol::{Event, Request, Settings, key, mouse, nav};

use crate::{
    cef::{self, CefStr, Object, Ref, call, string, userfree, *},
    devtools, keys,
    paint::{Frames, Output, Rect},
    resource::{self, Page},
    server::helper,
};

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
    loading: bool,
    can_back: bool,
    can_forward: bool,
}

pub struct View {
    pub id: u32,
    browser: Mutex<Option<Ref<cef_browser_t>>>,
    /// Requests that arrived before the browser existed, replayed once it does.
    queued: Mutex<Vec<Request>>,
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
    devtools: Mutex<Option<Ref<cef_registration_t>>>,
}

/// The view behind one of our handler objects.
fn view<'a, T>(iface: *mut T) -> &'a Arc<View> {
    // SAFETY: every handler of a view is an `Object<_, Arc<View>>`, alive while CEF calls it.
    unsafe { Object::<T, Arc<View>>::state(iface) }
}

/// Drops the references CEF passed to a callback.
macro_rules! release {
    ($($p:expr),*) => {
        // SAFETY: callback arguments carry one reference each, ours to release.
        $(drop(unsafe { Ref::own($p) });)*
    };
}

impl View {
    /// Creates the view's browser (asynchronously; see `on_after_created`).
    pub fn create(id: u32, width: u32, height: u32, scale: f32, settings: Settings) -> Arc<View> {
        let view = Arc::new(View {
            id,
            browser: Mutex::new(None),
            queued: Mutex::new(Vec::new()),
            geometry: Mutex::new(Geometry {
                width: width.max(1),
                height: height.max(1),
                scale: if scale > 0.0 { scale } else { 1.0 },
            }),
            settings: Mutex::new(settings.clone()),
            frames: Mutex::new(Frames::default()),
            nav: Mutex::new(NavState::default()),
            page: Mutex::new(None),
            buttons: Mutex::new(0),
            devtools_ids: AtomicI32::new(1),
            evaluations: Mutex::new(HashMap::new()),
            devtools: Mutex::new(None),
        });
        let client = new_client(&view);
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
        let browser_settings = cef_browser_settings_t {
            size: size_of::<cef_browser_settings_t>(),
            windowless_frame_rate: 60,
            javascript: state(settings.javascript),
            local_storage: state(settings.dom_storage),
            background_color: 0xffff_ffff,
            ..Default::default()
        };
        // No initial navigation: Android reports no page for the empty WebView.
        let url = CefStr::new("");
        // SAFETY: the client reference is CEF's from here on; the other arguments are read
        // during the call.
        let ok = unsafe {
            cef::lib().cef_browser_host_create_browser(
                &window,
                client,
                url.as_ptr(),
                &browser_settings,
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            )
        };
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

    /// Handles a request for this view (UI thread).
    pub fn handle(&self, request: Request) {
        let Some(browser) = self.browser() else {
            self.queued.lock().unwrap().push(request);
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
            Request::LoadUrl { url, .. } => {
                *self.page.lock().unwrap() = None;
                load(b, &url);
            }
            Request::LoadData {
                data,
                mime,
                encoding,
                base_url,
                ..
            } => {
                let page = Page::new(data, mime, encoding);
                *self.page.lock().unwrap() = Some((base_url.clone(), Arc::new(page)));
                load(b, &base_url);
            }
            Request::Navigate { op, .. } => match op {
                nav::RELOAD => call!(b, reload),
                nav::STOP => call!(b, stop_load),
                nav::BACK => call!(b, go_back),
                nav::FORWARD => call!(b, go_forward),
                _ => {}
            },
            Request::Evaluate { id, script, .. } => {
                let msg = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
                self.evaluations.lock().unwrap().insert(msg, id);
                if !self.send_devtools(&devtools::evaluate(msg, &script)) {
                    self.evaluations.lock().unwrap().remove(&msg);
                    helper().send(&Event::JsResult {
                        view: self.id,
                        id,
                        json: "null".into(),
                    });
                }
            }
            Request::Configure { settings, .. } => {
                let old = std::mem::replace(&mut *self.settings.lock().unwrap(), settings.clone());
                if old.javascript != settings.javascript {
                    let msg = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
                    self.send_devtools(&devtools::set_script_execution_disabled(
                        msg,
                        !settings.javascript,
                    ));
                }
                if old.user_agent != settings.user_agent {
                    self.apply_user_agent(&settings.user_agent);
                }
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
            Request::Key {
                kind,
                key_code,
                character,
                meta,
                ..
            } => self.key(kind, key_code, character, meta),
            Request::Focus { focused, .. } => {
                if let Some(host) = self.host() {
                    call!(host.get(), set_focus, i32::from(focused));
                }
            }
            _ => {}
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
            _ => {}
        }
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

    fn apply_user_agent(&self, user_agent: &str) {
        if !user_agent.is_empty() {
            let msg = self.devtools_ids.fetch_add(1, Ordering::Relaxed);
            self.send_devtools(&devtools::set_user_agent(msg, user_agent));
        }
    }

    /// The app copied the last frame out (reader thread).
    pub fn ack(&self) {
        let mut frames = self.frames.lock().unwrap();
        frames.ack();
        self.flush(&mut frames);
    }

    fn flush(&self, frames: &mut Frames) {
        let view = self.id;
        match frames.flush() {
            Ok(Some(Output::Buffer(shm, width, height, r, seq))) => {
                helper().send_fd(
                    &Event::Buffer {
                        view,
                        width,
                        height,
                    },
                    shm.fd(),
                );
                helper().send(&frame_event(view, r, seq));
            }
            Ok(Some(Output::Frame(r, seq))) => helper().send(&frame_event(view, r, seq)),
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
        helper().send(&Event::State {
            view: self.id,
            url: nav.url.clone(),
            loading: nav.loading,
            can_back: nav.can_back,
            can_forward: nav.can_forward,
        });
    }
}

fn frame_event(view: u32, r: Rect, seq: u64) -> Event {
    Event::Frame {
        view,
        seq,
        x: r.x,
        y: r.y,
        w: r.w,
        h: r.h,
    }
}

fn load(browser: *mut cef_browser_t, url: &str) {
    // SAFETY: get_main_frame returns a new reference.
    if let Some(frame) = unsafe { Ref::own(call!(browser, get_main_frame)) } {
        let url = CefStr::new(url);
        call!(frame.get(), load_url, url.as_ptr());
    }
}

/// The client: hands out the view's handlers, created once with it.
struct Client {
    render: *mut cef_render_handler_t,
    display: *mut cef_display_handler_t,
    load: *mut cef_load_handler_t,
    life_span: *mut cef_life_span_handler_t,
    request: *mut cef_request_handler_t,
}

// SAFETY: the handler pointers are our own objects, reference counted atomically.
unsafe impl Send for Client {}
unsafe impl Sync for Client {}

impl Drop for Client {
    fn drop(&mut self) {
        // SAFETY: the client owned one reference to each handler.
        unsafe {
            Object::<_, Arc<View>>::unref(self.render);
            Object::<_, Arc<View>>::unref(self.display);
            Object::<_, Arc<View>>::unref(self.load);
            Object::<_, Arc<View>>::unref(self.life_span);
            Object::<_, Arc<View>>::unref(self.request);
        }
    }
}

macro_rules! getter {
    ($name:ident, $field:ident, $t:ty) => {
        unsafe extern "C" fn $name(client: *mut cef_client_t) -> *mut $t {
            // SAFETY: the client is an `Object<cef_client_t, Client>`.
            let c = unsafe { Object::<cef_client_t, Client>::state(client) };
            // SAFETY: CEF gets its own reference.
            unsafe { Object::<$t, Arc<View>>::share(c.$field) }
        }
    };
}
getter!(get_render_handler, render, cef_render_handler_t);
getter!(get_display_handler, display, cef_display_handler_t);
getter!(get_load_handler, load, cef_load_handler_t);
getter!(get_life_span_handler, life_span, cef_life_span_handler_t);
getter!(get_request_handler, request, cef_request_handler_t);

fn new_client(view: &Arc<View>) -> *mut cef_client_t {
    let client = Client {
        render: Object::create(
            cef_render_handler_t {
                get_view_rect: Some(get_view_rect),
                get_screen_info: Some(get_screen_info),
                on_paint: Some(on_paint),
                ..Default::default()
            },
            view.clone(),
        ),
        display: Object::create(
            cef_display_handler_t {
                on_address_change: Some(on_address_change),
                on_title_change: Some(on_title_change),
                on_console_message: Some(on_console_message),
                on_loading_progress_change: Some(on_loading_progress_change),
                ..Default::default()
            },
            view.clone(),
        ),
        load: Object::create(
            cef_load_handler_t {
                on_loading_state_change: Some(on_loading_state_change),
                on_load_start: Some(on_load_start),
                on_load_end: Some(on_load_end),
                on_load_error: Some(on_load_error),
                ..Default::default()
            },
            view.clone(),
        ),
        life_span: Object::create(
            cef_life_span_handler_t {
                on_before_popup: Some(on_before_popup),
                on_after_created: Some(on_after_created),
                on_before_close: Some(on_before_close),
                ..Default::default()
            },
            view.clone(),
        ),
        request: Object::create(
            cef_request_handler_t {
                on_before_browse: Some(on_before_browse),
                get_resource_request_handler: Some(resource::get_resource_request_handler),
                on_render_process_terminated: Some(on_render_process_terminated),
                ..Default::default()
            },
            view.clone(),
        ),
    };
    Object::create(
        cef_client_t {
            get_render_handler: Some(get_render_handler),
            get_display_handler: Some(get_display_handler),
            get_load_handler: Some(get_load_handler),
            get_life_span_handler: Some(get_life_span_handler),
            get_request_handler: Some(get_request_handler),
            ..Default::default()
        },
        client,
    )
}

// Render handler.

unsafe extern "C" fn get_view_rect(
    this: *mut cef_render_handler_t,
    browser: *mut cef_browser_t,
    rect: *mut cef_rect_t,
) {
    release!(browser);
    let (width, height) = view(this).geometry.lock().unwrap().dips();
    // SAFETY: CEF passes a rect to fill.
    unsafe {
        *rect = cef_rect_t {
            x: 0,
            y: 0,
            width,
            height,
        }
    };
}

unsafe extern "C" fn get_screen_info(
    this: *mut cef_render_handler_t,
    browser: *mut cef_browser_t,
    info: *mut cef_screen_info_t,
) -> i32 {
    release!(browser);
    let g = *view(this).geometry.lock().unwrap();
    let (width, height) = g.dips();
    let rect = || cef_rect_t {
        x: 0,
        y: 0,
        width,
        height,
    };
    // SAFETY: CEF passes a screen info to fill; its `size` is set.
    let info = unsafe { &mut *info };
    info.device_scale_factor = g.scale;
    info.depth = 24;
    info.depth_per_component = 8;
    info.rect = rect();
    info.available_rect = rect();
    1
}

unsafe extern "C" fn on_paint(
    this: *mut cef_render_handler_t,
    browser: *mut cef_browser_t,
    kind: cef_paint_element_type_t,
    rect_count: usize,
    rects: *const cef_rect_t,
    buffer: *const std::ffi::c_void,
    width: i32,
    height: i32,
) {
    release!(browser);
    if kind != PET_VIEW || width <= 0 || height <= 0 {
        return;
    }
    let (w, h) = (width as u32, height as u32);
    // SAFETY: CEF's buffer is `width * height` BGRA pixels; the rects are `rect_count` long.
    let (pixels, rects) = unsafe {
        (
            std::slice::from_raw_parts(buffer.cast::<u8>(), w as usize * h as usize * 4),
            std::slice::from_raw_parts(rects, rect_count),
        )
    };
    let rects: Vec<Rect> = rects
        .iter()
        .map(|r| Rect {
            x: r.x.max(0) as u32,
            y: r.y.max(0) as u32,
            w: r.width.max(0) as u32,
            h: r.height.max(0) as u32,
        })
        .collect();
    let v = view(this);
    let mut frames = v.frames.lock().unwrap();
    frames.paint(pixels, w, h, &rects);
    v.flush(&mut frames);
}

// Display handler.

unsafe extern "C" fn on_address_change(
    this: *mut cef_display_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    url: *const cef_string_t,
) {
    let main = call!(frame, is_main) != 0;
    release!(browser, frame);
    if main {
        let v = view(this);
        v.nav.lock().unwrap().url = string(url);
        v.report_state();
    }
}

unsafe extern "C" fn on_title_change(
    this: *mut cef_display_handler_t,
    browser: *mut cef_browser_t,
    title: *const cef_string_t,
) {
    release!(browser);
    helper().send(&Event::Title {
        view: view(this).id,
        title: string(title),
    });
}

unsafe extern "C" fn on_console_message(
    this: *mut cef_display_handler_t,
    browser: *mut cef_browser_t,
    level: cef_log_severity_t,
    message: *const cef_string_t,
    source: *const cef_string_t,
    line: i32,
) -> i32 {
    release!(browser);
    // ConsoleMessage.MessageLevel: TIP, LOG, WARNING, ERROR, DEBUG.
    let level = match level {
        LOGSEVERITY_VERBOSE => 4,
        LOGSEVERITY_WARNING => 2,
        LOGSEVERITY_ERROR | LOGSEVERITY_FATAL => 3,
        _ => 1,
    };
    helper().send(&Event::Console {
        view: view(this).id,
        level,
        message: string(message),
        source: string(source),
        line: line.max(0) as u32,
    });
    1
}

unsafe extern "C" fn on_loading_progress_change(
    this: *mut cef_display_handler_t,
    browser: *mut cef_browser_t,
    progress: f64,
) {
    release!(browser);
    helper().send(&Event::Progress {
        view: view(this).id,
        percent: (progress.clamp(0.0, 1.0) * 100.0).round() as u32,
    });
}

// Load handler.

unsafe extern "C" fn on_loading_state_change(
    this: *mut cef_load_handler_t,
    browser: *mut cef_browser_t,
    loading: i32,
    can_back: i32,
    can_forward: i32,
) {
    release!(browser);
    let v = view(this);
    let mut nav = v.nav.lock().unwrap();
    nav.loading = loading != 0;
    nav.can_back = can_back != 0;
    nav.can_forward = can_forward != 0;
    drop(nav);
    v.report_state();
}

/// The URL of a main frame; `None` for subframes.
fn main_frame_url(frame: *mut cef_frame_t) -> Option<String> {
    (call!(frame, is_main) != 0).then(|| userfree(call!(frame, get_url)))
}

unsafe extern "C" fn on_load_start(
    this: *mut cef_load_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    _: cef_transition_type_t,
) {
    let url = main_frame_url(frame);
    release!(browser, frame);
    if let Some(url) = url {
        helper().send(&Event::PageStarted {
            view: view(this).id,
            url,
        });
    }
}

unsafe extern "C" fn on_load_end(
    this: *mut cef_load_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    _: i32,
) {
    let url = main_frame_url(frame);
    release!(browser, frame);
    if let Some(url) = url {
        helper().send(&Event::PageFinished {
            view: view(this).id,
            url,
        });
    }
}

unsafe extern "C" fn on_load_error(
    this: *mut cef_load_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    code: cef_errorcode_t,
    text: *const cef_string_t,
    url: *const cef_string_t,
) {
    let main = call!(frame, is_main) != 0;
    release!(browser, frame);
    // An aborted load (a new navigation replaced it) is not an error on Android either.
    if code == ERR_ABORTED {
        return;
    }
    helper().send(&Event::LoadError {
        view: view(this).id,
        url: string(url),
        code,
        description: string(text),
        main_frame: main,
    });
}

// Life span handler.

unsafe extern "C" fn on_after_created(
    this: *mut cef_life_span_handler_t,
    browser: *mut cef_browser_t,
) {
    let v = view(this);
    // SAFETY: we keep the reference CEF passed.
    *v.browser.lock().unwrap() = unsafe { Ref::own(browser) };
    if let Some(host) = v.host() {
        let observer = Object::create(
            cef_dev_tools_message_observer_t {
                on_dev_tools_method_result: Some(on_dev_tools_method_result),
                ..Default::default()
            },
            v.clone(),
        );
        // SAFETY: CEF takes the observer's reference; the registration is a new reference.
        *v.devtools.lock().unwrap() =
            unsafe { Ref::own(call!(host.get(), add_dev_tools_message_observer, observer)) };
    }
    let user_agent = v.settings.lock().unwrap().user_agent.clone();
    v.apply_user_agent(&user_agent);
    let queued = std::mem::take(&mut *v.queued.lock().unwrap());
    for request in queued {
        v.handle(request);
    }
}

unsafe extern "C" fn on_before_close(
    this: *mut cef_life_span_handler_t,
    browser: *mut cef_browser_t,
) {
    release!(browser);
    let v = view(this);
    v.devtools.lock().unwrap().take();
    v.browser.lock().unwrap().take();
    helper().closed(v.id);
}

#[allow(clippy::too_many_arguments)]
unsafe extern "C" fn on_before_popup(
    _: *mut cef_life_span_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    _: i32,
    target_url: *const cef_string_t,
    _: *const cef_string_t,
    _: cef_window_open_disposition_t,
    _: i32,
    _: *const cef_popup_features_t,
    _: *mut cef_window_info_t,
    _: *mut *mut cef_client_t,
    _: *mut cef_browser_settings_t,
    _: *mut *mut _cef_dictionary_value_t,
    _: *mut i32,
) -> i32 {
    // Without multiple-window support (Android's default), a new window loads in this view.
    let url = string(target_url);
    if !url.is_empty() {
        load(browser, &url);
    }
    release!(browser, frame);
    1
}

// Request handler.

unsafe extern "C" fn on_before_browse(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    gesture: i32,
    redirect: i32,
) -> i32 {
    let main_frame = call!(frame, is_main) != 0;
    let url = userfree(call!(request, get_url));
    let method = userfree(call!(request, get_method));
    let transition = call!(request, get_transition_type);
    release!(browser, frame, request);
    // As on Android: not for the app's own loads, history navigation or POSTs, and for
    // subframes only on a user gesture.
    let app_initiated = transition & (TT_DIRECT_LOAD_FLAG | TT_FORWARD_BACK_FLAG) != 0;
    if app_initiated || method != "GET" || (!main_frame && gesture == 0) {
        return 0;
    }
    let cancel = helper().ask_override(Event::ShouldOverride {
        view: view(this).id,
        id: 0,
        url,
        method,
        main_frame,
        gesture: gesture != 0,
        redirect: redirect != 0,
    });
    i32::from(cancel)
}

unsafe extern "C" fn on_render_process_terminated(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    status: cef_termination_status_t,
    code: i32,
    _: *const cef_string_t,
) {
    release!(browser);
    eprintln!(
        "webview: renderer of view {} terminated (status {status}, code {code})",
        view(this).id
    );
}

// DevTools observer.

unsafe extern "C" fn on_dev_tools_method_result(
    this: *mut cef_dev_tools_message_observer_t,
    browser: *mut cef_browser_t,
    message_id: i32,
    success: i32,
    result: *const std::ffi::c_void,
    size: usize,
) {
    release!(browser);
    let v = view(this);
    let Some(id) = v.evaluations.lock().unwrap().remove(&message_id) else {
        return;
    };
    let json = if success != 0 && !result.is_null() {
        // SAFETY: CEF passes `size` bytes of UTF-8 JSON.
        let text = unsafe { std::slice::from_raw_parts(result.cast::<u8>(), size) };
        devtools::evaluated_value(&String::from_utf8_lossy(text))
    } else {
        "null".into()
    };
    helper().send(&Event::JsResult {
        view: v.id,
        id,
        json,
    });
}
