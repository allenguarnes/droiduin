//! The CEF client of a [`View`] and its handlers: render (geometry, painting, popups),
//! display (title, console, progress, cursor), load, life span, request (navigation decisions;
//! resources are `resource`, certificate errors and authentication `prompts`), find, JS
//! dialogs (`prompts`), context menu (`editing`), permissions (`permissions`), and the DevTools observer that answers `evaluateJavascript`. Each
//! handler object holds its view.

use std::sync::Arc;

use webview::protocol::{Event, settings};

use super::{View, editing, load, permissions, prompts};
use crate::{
    cef::{self, CefStr, Object, Ref, call, string, userfree, *},
    devtools,
    diagnostics::{self, Url},
    paint::Rect,
    resource,
    server::helper,
    web_message,
};

/// The view behind one of our handler objects.
pub(super) fn view<'a, T>(iface: *mut T) -> &'a Arc<View> {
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

/// The client: hands out the view's handlers, created once with it.
struct Client {
    view: Arc<View>,
    render: *mut cef_render_handler_t,
    display: *mut cef_display_handler_t,
    load: *mut cef_load_handler_t,
    life_span: *mut cef_life_span_handler_t,
    request: *mut cef_request_handler_t,
    find: *mut cef_find_handler_t,
    jsdialog: *mut cef_jsdialog_handler_t,
    context_menu: *mut cef_context_menu_handler_t,
    permission: *mut cef_permission_handler_t,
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
            Object::<_, Arc<View>>::unref(self.find);
            Object::<_, Arc<View>>::unref(self.jsdialog);
            Object::<_, Arc<View>>::unref(self.context_menu);
            Object::<_, Arc<View>>::unref(self.permission);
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
getter!(get_find_handler, find, cef_find_handler_t);
getter!(get_jsdialog_handler, jsdialog, cef_jsdialog_handler_t);
getter!(get_permission_handler, permission, cef_permission_handler_t);
getter!(
    get_context_menu_handler,
    context_menu,
    cef_context_menu_handler_t
);

pub(super) fn new(view: &Arc<View>) -> *mut cef_client_t {
    let client = Client {
        view: view.clone(),
        render: Object::create(
            cef_render_handler_t {
                get_view_rect: Some(get_view_rect),
                get_screen_info: Some(get_screen_info),
                on_popup_show: Some(on_popup_show),
                on_popup_size: Some(on_popup_size),
                on_paint: Some(on_paint),
                on_text_selection_changed: Some(editing::on_text_selection_changed),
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
                on_cursor_change: Some(on_cursor_change),
                on_media_access_change: Some(permissions::on_media_access_change),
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
                do_close: Some(do_close),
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
                on_certificate_error: Some(prompts::on_certificate_error),
                get_auth_credentials: Some(prompts::get_auth_credentials),
                ..Default::default()
            },
            view.clone(),
        ),
        find: Object::create(
            cef_find_handler_t {
                on_find_result: Some(on_find_result),
                ..Default::default()
            },
            view.clone(),
        ),
        jsdialog: Object::create(
            cef_jsdialog_handler_t {
                on_jsdialog: Some(prompts::on_jsdialog),
                on_before_unload_dialog: Some(prompts::on_before_unload_dialog),
                ..Default::default()
            },
            view.clone(),
        ),
        context_menu: Object::create(
            cef_context_menu_handler_t {
                run_context_menu: Some(editing::run_context_menu),
                ..Default::default()
            },
            view.clone(),
        ),
        permission: Object::create(
            cef_permission_handler_t {
                on_request_media_access_permission: Some(
                    permissions::on_request_media_access_permission,
                ),
                on_show_permission_prompt: Some(permissions::on_show_permission_prompt),
                on_dismiss_permission_prompt: Some(permissions::on_dismiss_permission_prompt),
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
            get_find_handler: Some(get_find_handler),
            get_jsdialog_handler: Some(get_jsdialog_handler),
            get_context_menu_handler: Some(get_context_menu_handler),
            get_permission_handler: Some(get_permission_handler),
            on_process_message_received: Some(on_process_message_received),
            ..Default::default()
        },
        client,
    )
}

/// A message from one of the view's renderers.
unsafe extern "C" fn on_process_message_received(
    this: *mut cef_client_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    _: cef_process_id_t,
    message: *mut cef_process_message_t,
) -> i32 {
    release!(browser);
    // SAFETY: callback arguments carry one reference each, ours to release; the client is an
    // `Object<cef_client_t, Client>`.
    let (frame, message, client) = unsafe {
        (
            Ref::own(frame),
            Ref::own(message),
            Object::<cef_client_t, Client>::state(this),
        )
    };
    let (Some(frame), Some(message)) = (frame, message) else {
        return 0;
    };
    i32::from(web_message::receive(
        client.view.id(),
        &frame,
        message.get(),
    ))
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
    if width <= 0 || height <= 0 {
        return;
    }
    let (w, h) = (width as u32, height as u32);
    let v = view(this);
    if kind == PET_POPUP {
        // SAFETY: CEF's buffer is `width * height` BGRA pixels.
        let pixels =
            unsafe { std::slice::from_raw_parts(buffer.cast::<u8>(), w as usize * h as usize * 4) };
        let mut frames = v.frames.lock().unwrap();
        frames.paint_popup(pixels, w, h);
        v.flush(&mut frames);
        return;
    }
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
    let mut frames = v.frames.lock().unwrap();
    frames.paint(pixels, w, h, &rects);
    v.flush(&mut frames);
}

unsafe extern "C" fn on_popup_show(
    this: *mut cef_render_handler_t,
    browser: *mut cef_browser_t,
    show: i32,
) {
    release!(browser);
    if show == 0 {
        let v = view(this);
        let mut frames = v.frames.lock().unwrap();
        frames.place_popup(None);
        v.flush(&mut frames);
    }
}

/// Where the popup goes: `rect` is in DIPs of the view.
unsafe extern "C" fn on_popup_size(
    this: *mut cef_render_handler_t,
    browser: *mut cef_browser_t,
    rect: *const cef_rect_t,
) {
    release!(browser);
    let v = view(this);
    let scale = v.geometry.lock().unwrap().scale;
    // SAFETY: CEF passes a rect.
    let r = unsafe { &*rect };
    let px = |dip: i32| (dip.max(0) as f32 * scale).round() as u32;
    let mut frames = v.frames.lock().unwrap();
    frames.place_popup(Some((px(r.x), px(r.y))));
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
    let v = view(this);
    if main && !v.booting() {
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
    let v = view(this);
    if v.booting() {
        return;
    }
    v.emit(Event::Title {
        view: v.id(),
        title: string(title),
    });
    v.report_history();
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
    let v = view(this);
    v.emit(Event::Console {
        view: v.id(),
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
    let v = view(this);
    if v.booting() {
        return;
    }
    v.emit(Event::Progress {
        view: v.id(),
        percent: (progress.clamp(0.0, 1.0) * 100.0).round() as u32,
    });
}

unsafe extern "C" fn on_cursor_change(
    this: *mut cef_display_handler_t,
    browser: *mut cef_browser_t,
    _: cef_cursor_handle_t,
    kind: cef_cursor_type_t,
    _: *const cef_cursor_info_t,
) -> i32 {
    release!(browser);
    helper().send(&Event::Cursor {
        view: view(this).id(),
        icon: pointer_icon(kind),
    });
    1
}

/// Android's `PointerIcon` type for a Chromium cursor, as Android's WebView maps them
/// (Chromium `ui/android` `CursorType` to `PointerIcon`). Custom cursors (images) show the
/// arrow.
fn pointer_icon(kind: cef_cursor_type_t) -> i32 {
    match kind {
        CT_CROSS => 1007,
        CT_HAND => 1002,
        CT_IBEAM => 1008,
        CT_WAIT | CT_PROGRESS => 1004,
        CT_HELP => 1003,
        CT_EASTRESIZE | CT_WESTRESIZE | CT_EASTWESTRESIZE | CT_COLUMNRESIZE => 1014,
        CT_NORTHRESIZE | CT_SOUTHRESIZE | CT_NORTHSOUTHRESIZE | CT_ROWRESIZE => 1015,
        CT_NORTHEASTRESIZE | CT_SOUTHWESTRESIZE | CT_NORTHEASTSOUTHWESTRESIZE => 1016,
        CT_NORTHWESTRESIZE | CT_SOUTHEASTRESIZE | CT_NORTHWESTSOUTHEASTRESIZE => 1017,
        CT_MOVE
        | CT_MIDDLEPANNING
        | CT_MIDDLE_PANNING_VERTICAL
        | CT_MIDDLE_PANNING_HORIZONTAL
        | CT_EASTPANNING
        | CT_NORTHPANNING
        | CT_NORTHEASTPANNING
        | CT_NORTHWESTPANNING
        | CT_SOUTHPANNING
        | CT_SOUTHEASTPANNING
        | CT_SOUTHWESTPANNING
        | CT_WESTPANNING => 1013,
        CT_VERTICALTEXT => 1009,
        CT_CELL => 1006,
        CT_CONTEXTMENU => 1001,
        CT_ALIAS | CT_DND_LINK => 1010,
        CT_NODROP | CT_NOTALLOWED | CT_DND_NONE => 1012,
        CT_COPY | CT_DND_COPY => 1011,
        CT_NONE => 0,
        CT_ZOOMIN => 1018,
        CT_ZOOMOUT => 1019,
        CT_GRAB => 1020,
        CT_GRABBING => 1021,
        // CT_POINTER, CT_DND_MOVE, CT_CUSTOM.
        _ => 1000,
    }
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
    if v.booting() {
        if loading == 0 {
            v.booted();
        }
        return;
    }
    let mut nav = v.nav.lock().unwrap();
    nav.loading = loading != 0;
    nav.can_back = can_back != 0 && !nav.boot_entry;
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
    transition: cef_transition_type_t,
) {
    let v = view(this);
    if v.booting() {
        release!(browser, frame);
        return;
    }
    v.renderer(false);
    if call!(frame, is_main) != 0 {
        v.committed();
        permissions::navigated(v.id());
    }
    helper().used_url(&userfree(call!(frame, get_url)));
    let url = main_frame_url(frame);
    release!(browser, frame);
    if let Some(url) = url {
        v.nav.lock().unwrap().document = without_fragment(&url).to_owned();
        let view = v.id();
        diagnostics::log(view, format_args!("commit {}", Url(&url)));
        v.emit(Event::PageStarted {
            view,
            url: url.clone(),
        });
        let reload = transition & TT_SOURCE_MASK == TT_RELOAD;
        v.emit(Event::VisitedHistory { view, url, reload });
    }
}

unsafe extern "C" fn on_load_end(
    this: *mut cef_load_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    status: i32,
) {
    let url = main_frame_url(frame);
    release!(browser, frame);
    if view(this).booting() {
        return;
    }
    if let Some(url) = url {
        let error = if status >= 400 {
            " (an HTTP error)"
        } else {
            ""
        };
        diagnostics::log(
            view(this).id(),
            format_args!("finish {} HTTP {status}{error}", Url(&url)),
        );
        let v = view(this);
        v.emit(Event::PageFinished { view: v.id(), url });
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
    if view(this).booting() {
        return;
    }
    let url = string(url);
    // An aborted load (a new navigation replaced it) is not an error on Android either.
    let aborted = code == ERR_ABORTED;
    diagnostics::log(
        view(this).id(),
        format_args!(
            "load error {code} {} {} ({}{})",
            string(text),
            Url(&url),
            if main { "main frame" } else { "subframe" },
            if aborted {
                ", aborted: not reported"
            } else {
                ""
            }
        ),
    );
    if aborted {
        return;
    }
    let v = view(this);
    v.emit(Event::LoadError {
        view: v.id(),
        url,
        code,
        description: string(text),
        main_frame: main,
    });
}

// Find handler.

unsafe extern "C" fn on_find_result(
    this: *mut cef_find_handler_t,
    browser: *mut cef_browser_t,
    _identifier: i32,
    count: i32,
    _selection: *const cef_rect_t,
    ordinal: i32,
    final_update: i32,
) {
    release!(browser);
    helper().send(&Event::FindResult {
        view: view(this).id(),
        ordinal: ordinal.max(0) as u32,
        count: count.max(0) as u32,
        done: final_update != 0,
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
                on_dev_tools_event: Some(on_dev_tools_event),
                ..Default::default()
            },
            v.clone(),
        );
        // SAFETY: CEF takes the observer's reference; the registration is a new reference.
        *v.devtools.lock().unwrap() =
            unsafe { Ref::own(call!(host.get(), add_dev_tools_message_observer, observer)) };
    }
    // Queued requests wait for the first document (`gate`), so a queued close also runs
    // after this returned: closing in OnAfterCreated destroys the browser CEF is still
    // setting up (a SIGSEGV in AlloyBrowserHostImpl::CreateInternal).
    v.created();
}

unsafe extern "C" fn do_close(
    this: *mut cef_life_span_handler_t,
    browser: *mut cef_browser_t,
) -> i32 {
    release!(browser);
    let v = view(this);
    let id = v.id();
    if id != 0 {
        helper().send(&Event::CloseWindow { view: id });
    }
    0
}

unsafe extern "C" fn on_before_close(
    this: *mut cef_life_span_handler_t,
    browser: *mut cef_browser_t,
) {
    release!(browser);
    let v = view(this);
    v.devtools.lock().unwrap().take();
    v.browser.lock().unwrap().take();
    if v.id() == 0 {
        View::remove_pending_popup(v);
    }
    permissions::closed(v.id());
    helper().closed(v.id());
}

#[allow(clippy::too_many_arguments)]
unsafe extern "C" fn on_before_popup(
    this: *mut cef_life_span_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    _: i32,
    target_url: *const cef_string_t,
    _: *const cef_string_t,
    disposition: cef_window_open_disposition_t,
    gesture: i32,
    _: *const cef_popup_features_t,
    window_info: *mut cef_window_info_t,
    new_client: *mut *mut cef_client_t,
    _: *mut cef_browser_settings_t,
    extra_info: *mut *mut _cef_dictionary_value_t,
    _: *mut i32,
) -> i32 {
    let v = view(this);
    let url = string(target_url);
    let multiple = v.flags() & settings::MULTIPLE_WINDOWS != 0;
    diagnostics::log(
        v.id(),
        format_args!(
            "new window {} (disposition {disposition}{}): {}",
            Url(&url),
            if gesture != 0 { ", user gesture" } else { "" },
            if multiple {
                "asking the app (onCreateWindow)"
            } else {
                "loading it in this view"
            }
        ),
    );
    if multiple && !window_info.is_null() && !new_client.is_null() {
        let (popup_id, popup) = View::new_pending_popup(v);
        let popup_key = webview::bridge::random_key().unwrap_or(0);
        let (w, h) = popup.geometry.lock().unwrap().dips();
        // SAFETY: CEF passes a writable cef_window_info_t for the popup.
        unsafe {
            (*window_info).size = size_of::<cef_window_info_t>();
            (*window_info).windowless_rendering_enabled = 1;
            (*window_info).runtime_style = CEF_RUNTIME_STYLE_ALLOY;
            (*window_info).bounds = cef_rect_t {
                x: 0,
                y: 0,
                width: w,
                height: h,
            };
        }
        // SAFETY: CEF takes ownership of the client reference we return.
        unsafe { *new_client = new(&popup) };
        if !extra_info.is_null() {
            // SAFETY: returns a new dictionary; CEF takes ownership via `*extra_info`.
            let info = unsafe { cef::lib().cef_dictionary_value_create() };
            if !info.is_null() {
                let (popup_k, key_k) = (
                    CefStr::new(crate::renderer::POPUP_KEY),
                    CefStr::new(crate::renderer::BRIDGE_KEY),
                );
                let key_v = CefStr::new(&format!("{popup_key:032x}"));
                call!(info, set_int, popup_k.as_ptr(), popup_id as i32);
                call!(info, set_string, key_k.as_ptr(), key_v.as_ptr());
                // SAFETY: `extra_info` is CEF's writable out-parameter for the popup.
                unsafe {
                    let prev = *extra_info;
                    if !prev.is_null() {
                        drop(Ref::own(prev));
                    }
                    *extra_info = info;
                }
            }
        }
        helper().send(&Event::CreateWindow {
            view: v.id(),
            id: popup_id,
            key: popup_key,
            url,
            dialog: disposition == CEF_WOD_NEW_POPUP,
            gesture: gesture != 0,
        });
        release!(browser, frame);
        return 0;
    } else if !url.is_empty() {
        // Without multiple-window support (Android's default) a new window loads in this
        // view; `single_window.js` sends most such requests there before they get here.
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
    let v = view(this);
    let id = v.id();
    if v.booting() {
        return 0;
    }
    if id == 0 {
        if main_frame && method == "GET" && !url.is_empty() && url != "about:blank" {
            v.defer_popup_url(url);
            return 1;
        }
        return 0;
    }
    if main_frame {
        diagnostics::log(
            id,
            format_args!(
                "{} {method} {}{}",
                if redirect != 0 {
                    "redirect to"
                } else {
                    "navigate"
                },
                Url(&url),
                if gesture != 0 { " (user gesture)" } else { "" }
            ),
        );
    }
    if !offered_to_app(&url, &method, main_frame, redirect != 0, transition) {
        return 0;
    }
    let shown = Url(&url).to_string();
    let cancel = helper().ask_override(Event::ShouldOverride {
        view: id,
        id: 0,
        url,
        method,
        main_frame,
        gesture: gesture != 0,
        redirect: redirect != 0,
    });
    if cancel {
        diagnostics::log(
            id,
            format_args!("cancelled {shown}: the app's shouldOverrideUrlLoading took it"),
        );
    }
    i32::from(cancel)
}

/// Whether a navigation reaches the app's `shouldOverrideUrlLoading`, by Android's rules
/// (`AwContentBrowserClient::ShouldOverrideUrlLoading` and, for navigations the renderer
/// handles, `AwContentRendererClient::HandleNavigation`, `android_webview/` @ Chromium
/// 158.0.8127.18): only GETs; the app's own loads and history navigations only when they
/// redirect; subframes only for schemes other than http, https and about (a frame's page
/// loading, a third-party script's iframe, never asks the app, gesture or not).
fn offered_to_app(
    url: &str,
    method: &str,
    main_frame: bool,
    redirect: bool,
    transition: cef_transition_type_t,
) -> bool {
    let app_initiated = transition & (TT_DIRECT_LOAD_FLAG | TT_FORWARD_BACK_FLAG) != 0;
    let scheme = url.split_once(':').map_or("", |(s, _)| s);
    let web = ["http", "https", "about"]
        .iter()
        .any(|s| scheme.eq_ignore_ascii_case(s));
    method == "GET" && (!app_initiated || redirect) && (main_frame || !web)
}

unsafe extern "C" fn on_render_process_terminated(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    status: cef_termination_status_t,
    code: i32,
    _: *const cef_string_t,
) {
    release!(browser);
    let why = match status {
        TS_PROCESS_WAS_KILLED => "killed",
        TS_PROCESS_CRASHED => "crashed",
        TS_PROCESS_OOM => "out of memory",
        TS_LAUNCH_FAILED => "failed to launch",
        TS_INTEGRITY_FAILURE => "code integrity failure",
        TS_EVICTED_FOR_MEMORY => "evicted for memory",
        _ => "ended abnormally",
    };
    diagnostics::warn(
        view(this).id(),
        format_args!("renderer process {why} (status {status}, exit code {code})"),
    );
    view(this).renderer(true);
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
    let text = if result.is_null() {
        &[][..]
    } else {
        // SAFETY: CEF passes `size` bytes of UTF-8 JSON.
        unsafe { std::slice::from_raw_parts(result.cast::<u8>(), size) }
    };
    let text = String::from_utf8_lossy(text);
    v.answered(message_id);
    let mut nav = v.nav.lock().unwrap();
    if message_id == nav.frame_call {
        nav.frame = devtools::target_id(&text).unwrap_or_default();
        return;
    }
    drop(nav);
    if let Some(id) = v.prints.lock().unwrap().remove(&message_id) {
        let data = (success != 0)
            .then(|| devtools::printed_pdf(&text))
            .flatten();
        let error = match data {
            Some(_) => String::new(),
            None => format!("printToPDF failed: {text}"),
        };
        helper().send(&Event::Pdf {
            view: v.id(),
            id,
            data: data.unwrap_or_default(),
            error,
        });
        return;
    }
    let Some(id) = v.evaluations.lock().unwrap().remove(&message_id) else {
        // The other methods (settings, cache, history, freezing) are experimental or
        // version-specific: a Chromium update may drop or change them, so say so.
        if success == 0 {
            eprintln!("webview: DevTools call {message_id} failed: {text}");
        }
        return;
    };
    let json = if success != 0 {
        devtools::evaluated_value(&text)
    } else {
        "null".into()
    };
    helper().send(&Event::JsResult {
        view: v.id(),
        id,
        json,
    });
}

unsafe extern "C" fn on_dev_tools_event(
    this: *mut cef_dev_tools_message_observer_t,
    browser: *mut cef_browser_t,
    method: *const cef_string_t,
    params: *const std::ffi::c_void,
    size: usize,
) {
    release!(browser);
    let method = string(method);
    if !(method.starts_with("Target.") || method.starts_with("Page.")) || params.is_null() {
        return;
    }
    // SAFETY: CEF passes `size` bytes of UTF-8 JSON.
    let params = unsafe { std::slice::from_raw_parts(params.cast::<u8>(), size) };
    let params = String::from_utf8_lossy(params);
    let v = view(this);
    match &method[..] {
        "Target.attachedToTarget" => {
            if let Some((session, frame)) = devtools::attached_target(&params) {
                // Messages sent from inside this callback never reach the new session.
                let v = v.clone();
                cef::post(TID_UI, move || v.attached(session, frame));
            }
        }
        "Target.detachedFromTarget" => {
            if let Some(session) = devtools::detached_session(&params) {
                v.detached(&session);
            }
        }
        "Page.navigatedWithinDocument" => {
            if let Some((frame, url)) = devtools::navigated_within_document(&params) {
                within_document(v, &frame, url);
            }
        }
        _ => {}
    }
}

/// The main frame navigated within its document (`pushState`, `replaceState`, a fragment,
/// back or forward between such entries), which CEF's load handler doesn't report. As
/// Android's WebView (`AwWebContentsObserver.didFinishNavigationInPrimaryMainFrame`): no
/// `onPageStarted`, `doUpdateVisitedHistory`, and `onPageFinished` only if the URL is the
/// previous one but for the fragment.
fn within_document(v: &View, frame: &str, url: String) {
    let mut nav = v.nav.lock().unwrap();
    if nav.frame != frame {
        return; // A subframe.
    }
    let document = without_fragment(&url);
    let fragment = nav.document == document;
    nav.document = document.to_owned();
    drop(nav);
    diagnostics::log(
        v.id(),
        format_args!(
            "same-document {}{}",
            Url(&url),
            if fragment { " (fragment)" } else { "" }
        ),
    );
    v.emit(Event::VisitedHistory {
        view: v.id(),
        url: url.clone(),
        reload: false,
    });
    if fragment {
        v.emit(Event::PageFinished { view: v.id(), url });
    }
}

fn without_fragment(url: &str) -> &str {
    url.split('#').next().unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn navigations_offered_to_app_as_on_android() {
        let link = TT_LINK;
        // A main-frame link or script navigation, with or without a gesture.
        assert!(offered_to_app("https://a.test/", "GET", true, false, link));
        // An http(s) or about subframe never, a custom-scheme one does.
        assert!(!offered_to_app(
            "https://k.test/fp",
            "GET",
            false,
            false,
            link
        ));
        assert!(!offered_to_app("HTTP://k.test/", "GET", false, false, link));
        assert!(!offered_to_app("about:blank", "GET", false, false, link));
        assert!(offered_to_app("intent://x", "GET", false, false, link));
        // POSTs never; the app's own load and history only when they redirect.
        assert!(!offered_to_app(
            "https://a.test/",
            "POST",
            true,
            false,
            link
        ));
        let direct = TT_EXPLICIT | TT_DIRECT_LOAD_FLAG;
        assert!(!offered_to_app(
            "https://a.test/",
            "GET",
            true,
            false,
            direct
        ));
        assert!(offered_to_app("https://b.test/", "GET", true, true, direct));
        assert!(!offered_to_app(
            "https://a.test/",
            "GET",
            true,
            false,
            TT_FORWARD_BACK_FLAG
        ));
    }

    #[test]
    fn cursors_map_to_pointer_icons() {
        // Text fields, links, the default arrow, a hidden cursor, unknown types.
        assert_eq!(pointer_icon(CT_IBEAM), 1008);
        assert_eq!(pointer_icon(CT_HAND), 1002);
        assert_eq!(pointer_icon(CT_POINTER), 1000);
        assert_eq!(pointer_icon(CT_NONE), 0);
        assert_eq!(pointer_icon(CT_CUSTOM), 1000);
        assert_eq!(pointer_icon(CT_NUM_VALUES), 1000);
        assert_eq!(
            pointer_icon(CT_COLUMNRESIZE),
            pointer_icon(CT_EASTWESTRESIZE)
        );
    }
}
