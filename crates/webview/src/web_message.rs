//! Web message listeners (AndroidX WebKit's `WebViewCompat.addWebMessageListener`): the named
//! objects pages post strings to, and the app's replies to them.
//!
//! In the renderer, [`install`] gives a new script context one object per listener the app
//! has for the context's origin (`web_message.js`). What the page posts travels as a CEF
//! process message of its frame to the browser process ([`receive`]), which passes it to the
//! app ([`Event::WebMessage`]); a reply ([`reply`]) goes the same way back to the document that
//! posted, and is dropped once that document is gone ([`dispatch`]).
//!
//! # The sender's origin
//!
//! Apps decide by origin whom to trust, so a renderer's word is not enough: a page may have
//! exploited its renderer. CEF says which frame a message came from (its connection, not its
//! content) and which URL that frame has committed; the origin the renderer names must be that
//! URL's, or the message counts as coming from the opaque origin `null` ([`sender_origin`]). The
//! renderer names one at all because a URL doesn't tell a sandboxed frame, whose origin is
//! opaque. The app matches the result against the listener's rules.
//!
//! What a listener promises: <https://developer.android.com/reference/androidx/webkit/WebViewCompat#addWebMessageListener(android.webkit.WebView,java.lang.String,java.util.Set%3Cjava.lang.String%3E,androidx.webkit.WebViewCompat.WebMessageListener)>.

use std::{
    cell::{Cell, RefCell},
    iter,
};

use webview::protocol::Event;

use crate::{
    cef::{self, CefStr, Object, Ref, call, userfree, *},
    diagnostics,
    renderer::{eval, set, value},
    server::{helper, web_origin},
};

/// Renderer to browser: listener name, document, origin, data.
const POST: &str = "droiduin.web-message";
/// Browser to renderer: listener name, document, data.
const REPLY: &str = "droiduin.web-reply";

const OPAQUE: &str = "null";

/// A script context with listener objects.
struct Document {
    id: i32,
    context: Ref<cef_v8_context_t>,
    /// By listener name: the function that hands its object a reply.
    replies: Vec<(String, Ref<cef_v8_value_t>)>,
}

thread_local! {
    /// The renderer's main thread only, as all of V8.
    static DOCUMENTS: RefCell<Vec<Document>> = const { RefCell::new(Vec::new()) };
    static NEXT_DOCUMENT: Cell<i32> = const { Cell::new(1) };
}

/// What a listener object's native `send` knows.
struct Sender {
    frame: Ref<cef_frame_t>,
    listener: String,
    document: i32,
    origin: String,
}

/// The origin of `context` as its page sees it (`self.origin`), before its scripts run.
pub fn context_origin(context: *mut cef_v8_context_t) -> String {
    eval(context, "self.origin")
        .filter(|v| call!(v.get(), is_string) != 0)
        .map_or_else(
            || OPAQUE.into(),
            |v| userfree(call!(v.get(), get_string_value)),
        )
}

/// Adds the objects of `listeners` to `context`, a new context of `frame` (renderer).
pub fn install(
    context: &Ref<cef_v8_context_t>,
    frame: &Ref<cef_frame_t>,
    origin: &str,
    listeners: &[String],
) {
    if listeners.is_empty() {
        return;
    }
    // SAFETY: get_global returns a new reference.
    let Some(global) = (unsafe { Ref::own(call!(context.get(), get_global)) }) else {
        return;
    };
    let Some(make) = eval(context.get(), include_str!("web_message.js")) else {
        return;
    };
    let id = NEXT_DOCUMENT.replace(NEXT_DOCUMENT.get().wrapping_add(1));
    let mut replies = Vec::with_capacity(listeners.len());
    for listener in listeners {
        let handler = Object::create(
            cef_v8_handler_t {
                execute: Some(send),
                ..Default::default()
            },
            Sender {
                frame: frame.clone(),
                listener: listener.clone(),
                document: id,
                origin: origin.to_owned(),
            },
        );
        let name = CefStr::new("send");
        // SAFETY: CEF takes the handler's one reference and returns a new value.
        let send = unsafe { cef::lib().cef_v8_value_create_function(name.as_ptr(), handler) };
        let Some(made) = execute(&make, context, send) else {
            continue;
        };
        // SAFETY: get_value_byindex returns a new reference, which `set` passes on.
        let object = unsafe { Ref::own(call!(made.get(), get_value_byindex, 1)) };
        if let Some(reply) = object {
            set(
                global.get(),
                listener,
                call!(made.get(), get_value_byindex, 0),
                V8_PROPERTY_ATTRIBUTE_NONE,
            );
            replies.push((listener.clone(), reply));
        }
    }
    DOCUMENTS.with_borrow_mut(|d| {
        d.push(Document {
            id,
            context: context.clone(),
            replies,
        });
    });
}

/// `context` is going away (renderer).
pub fn released(context: &Ref<cef_v8_context_t>) {
    let gone: Vec<Document> = DOCUMENTS.with_borrow_mut(|d| {
        d.extract_if(.., |d| {
            call!(d.context.get(), is_same, context.to_raw()) != 0
        })
        .collect()
    });
    drop(gone);
}

/// Calls `function(argument)` in `context`; takes the argument's reference.
fn execute(
    function: &Ref<cef_v8_value_t>,
    context: &Ref<cef_v8_context_t>,
    argument: *mut cef_v8_value_t,
) -> Option<Ref<cef_v8_value_t>> {
    let arguments = [argument];
    // SAFETY: returns a new reference, or null if the function threw.
    unsafe {
        Ref::own(call!(
            function.get(),
            execute_function_with_context,
            context.to_raw(),
            std::ptr::null_mut(),
            arguments.len(),
            arguments.as_ptr()
        ))
    }
}

/// `send(message)` of a listener object.
unsafe extern "C" fn send(
    this: *mut cef_v8_handler_t,
    _: *const cef_string_t,
    object: *mut cef_v8_value_t,
    count: usize,
    arguments: *const *mut cef_v8_value_t,
    _: *mut *mut cef_v8_value_t,
    _: *mut cef_string_t,
) -> i32 {
    // SAFETY: callback arguments carry one reference each, ours to release.
    drop(unsafe { Ref::own(object) });
    // SAFETY: the handler is an `Object<_, Sender>`.
    let sender = unsafe { Object::<cef_v8_handler_t, Sender>::state(this) };
    for i in 0..count {
        // SAFETY: CEF passes `count` arguments, each with a reference that is ours.
        let Some(argument) = (unsafe { Ref::own(*arguments.add(i)) }) else {
            continue;
        };
        if i == 0 {
            post(
                &sender.frame,
                PID_BROWSER,
                POST,
                sender.document,
                &[
                    &sender.listener,
                    &sender.origin,
                    &userfree(call!(argument.get(), get_string_value)),
                ],
            );
        }
    }
    1
}

/// Sends `frame`'s other end the message `name`: `document`, then `strings`.
fn post(
    frame: &Ref<cef_frame_t>,
    to: cef_process_id_t,
    name: &str,
    document: i32,
    strings: &[&str],
) {
    let name = CefStr::new(name);
    // SAFETY: returns a new message, whose argument list is a new reference.
    let message = unsafe { cef::lib().cef_process_message_create(name.as_ptr()) };
    if message.is_null() {
        return;
    }
    // SAFETY: as above.
    if let Some(list) = unsafe { Ref::own(call!(message, get_argument_list)) } {
        call!(list.get(), set_int, 0, document);
        for (i, s) in strings.iter().enumerate() {
            call!(list.get(), set_string, i + 1, CefStr::new(s).as_ptr());
        }
    }
    // The message's reference goes with it.
    call!(frame.get(), send_process_message, to, message);
}

/// The document and the strings of `message` if its name is `name`.
fn read<const N: usize>(
    message: *mut cef_process_message_t,
    name: &str,
) -> Option<(i32, [String; N])> {
    if userfree(call!(message, get_name)) != name {
        return None;
    }
    // SAFETY: get_argument_list returns a new reference.
    let list = unsafe { Ref::own(call!(message, get_argument_list)) }?;
    let text = |i: usize| userfree(call!(list.get(), get_string, i + 1));
    Some((call!(list.get(), get_int, 0), std::array::from_fn(text)))
}

/// A reply from the app, in the renderer: hands it to the document's object. False if
/// `message` is something else.
pub fn dispatch(message: *mut cef_process_message_t) -> bool {
    let Some((document, [listener, data])) = read(message, REPLY) else {
        return false;
    };
    // Borrowed only to look it up: the page's handler may make or end contexts.
    let found = DOCUMENTS.with_borrow(|d| {
        let d = d.iter().find(|d| d.id == document)?;
        let (_, reply) = d.replies.iter().find(|(name, _)| *name == listener)?;
        Some((reply.clone(), d.context.clone()))
    });
    if let Some((reply, context)) = found {
        execute(
            &reply,
            &context,
            value(&webview::protocol::JsValue::String(data)),
        );
    }
    true
}

/// A page's message from `frame` of `view`, in the browser process: tells the app. False if
/// `message` is something else.
pub fn receive(view: u32, frame: &Ref<cef_frame_t>, message: *mut cef_process_message_t) -> bool {
    let Some((document, [listener, claimed, data])) = read(message, POST) else {
        return false;
    };
    // SAFETY: get_parent returns a new reference, null for the main frame.
    let ancestors = iter::successors(Some(frame.clone()), |f| unsafe {
        Ref::own(call!(f.get(), get_parent))
    });
    let origin = sender_origin(
        &claimed,
        ancestors.map(|f| userfree(call!(f.get(), get_url))),
    );
    if origin != claimed {
        diagnostics::warn(
            view,
            format_args!("web message claiming {claimed} from a frame elsewhere: origin null"),
        );
    }
    helper().send(&Event::WebMessage {
        view,
        frame: userfree(call!(frame.get(), get_identifier)),
        document,
        listener,
        origin: origin.to_owned(),
        main_frame: call!(frame.get(), is_main) != 0,
        data,
    });
    true
}

/// The app's reply to `document` in the frame `frame` of `browser` (browser process).
pub fn reply(browser: &Ref<cef_browser_t>, frame: &str, document: i32, listener: &str, data: &str) {
    let frame = CefStr::new(frame);
    // SAFETY: returns a new reference, null once the frame is gone.
    let frame = unsafe {
        Ref::own(call!(
            browser.get(),
            get_frame_by_identifier,
            frame.as_ptr()
        ))
    };
    if let Some(frame) = frame {
        post(&frame, PID_RENDERER, REPLY, document, &[listener, data]);
    }
}

/// The origin of a message whose renderer says `claimed`, from a frame at the first of `urls`,
/// its ancestors' following. A frame without a URL of its own (`about:blank`, `about:srcdoc`)
/// has its parent's origin.
fn sender_origin(claimed: &str, urls: impl IntoIterator<Item = String>) -> &str {
    let own = urls
        .into_iter()
        .find(|u| !u.is_empty() && !u.starts_with("about:"));
    let committed = own.and_then(|u| web_origin(u.strip_prefix("blob:").unwrap_or(&u)));
    if committed.as_deref() == Some(claimed) {
        claimed
    } else {
        OPAQUE
    }
}

#[cfg(test)]
mod tests {
    use super::sender_origin;

    fn origin<'a>(claimed: &'a str, urls: &[&str]) -> &'a str {
        sender_origin(claimed, urls.iter().map(|u| u.to_string()))
    }

    #[test]
    fn a_sender_is_believed_only_about_its_own_url() {
        let (app, ad) = ("https://app.example", "https://ad.example");
        assert_eq!(origin(app, &["https://app.example/login?x#y"]), app);
        // An iframe claiming the page around it, and a sandboxed page saying it is opaque.
        assert_eq!(
            origin(app, &["https://ad.example/", "https://app.example/"]),
            "null"
        );
        assert_eq!(
            origin(ad, &["https://ad.example/", "https://app.example/"]),
            ad
        );
        assert_eq!(origin("null", &["https://app.example/"]), "null");
        // Without a URL of its own, a frame has its parent's origin, and no other.
        assert_eq!(
            origin(
                app,
                &["about:srcdoc", "about:blank", "https://app.example/"]
            ),
            app
        );
        assert_eq!(origin(ad, &["about:blank", "https://app.example/"]), "null");
        assert_eq!(origin(app, &["about:blank"]), "null");
        assert_eq!(origin(app, &["blob:https://app.example/uuid"]), app);
        // Schemes without an origin.
        assert_eq!(origin("file://", &["file:///android_asset/a.html"]), "null");
        assert_eq!(origin(app, &["data:text/html,x"]), "null");
    }
}
