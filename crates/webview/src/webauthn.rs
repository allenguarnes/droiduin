//! WebAuthn in the renderer: requests fail at once, as in Android's WebView without the
//! app's opt-in (`WebSettingsCompat.setWebAuthenticationSupport`, androidx only, which we
//! don't offer).
//!
//! The helper turns Blink's `WebAuth` runtime feature off (`main`), as Android's WebView does
//! for such apps (`disable_webauthn` in its WebPreferences), so pages see no
//! `PublicKeyCredential` and ask for a password instead of a passkey. The `publicKey` member
//! of `navigator.credentials.get()`/`create()` isn't gated by that feature, though: a page
//! that calls them without checking still reaches Chromium's authenticator, which here has no
//! dialog to show and never settles, not even past the request's timeout, leaving the page
//! waiting (Google's sign-in froze on its passkey challenge). On Android the browser side
//! answers. So in every script context, [`install`] replaces `CredentialsContainer`'s `get`
//! and `create` with native functions (to the page as native as the originals) that reject
//! a request with a `publicKey` member with `NotAllowedError`, as a declined request does, and
//! hand any other request to the original.
//!
//! Spec: <https://w3c.github.io/webauthn/#sctn-createCredential> (NotAllowedError).

use crate::cef::{self, CefStr, Object, Ref, call, set_string, *};

/// Chromium's message for a declined or timed-out WebAuthn request.
const NOT_ALLOWED: &str = "The operation either timed out or was not allowed. See: \
    https://www.w3.org/TR/webauthn-2/#sctn-privacy-considerations-client.";

/// Finds what [`install`] needs in a context: the prototype of `navigator.credentials`
/// (`CredentialsContainer.prototype`; Chromium has no global of that name with WebAuthn off),
/// its `get` and `create`, and a function rejecting with a `NotAllowedError` (made from the
/// page's own `Promise` and `DOMException` as they are before its scripts run). Null where the
/// context has no `navigator.credentials` (an insecure origin).
const LOOKUP: &str = "(function (P, D) {
    var c = self.navigator && navigator.credentials, p = c && Object.getPrototypeOf(c);
    return p ? [p, p.get, p.create,
        function (m) { return P.reject(new D(m, 'NotAllowedError')) }] : null;
})(Promise, DOMException)";

/// A replaced method: the original, and the rejecting function.
struct Guard {
    original: Ref<cef_v8_value_t>,
    reject: Ref<cef_v8_value_t>,
}

/// Replaces `get` and `create` of `CredentialsContainer.prototype` in `context` (see the
/// module docs).
pub fn install(context: *mut cef_v8_context_t) {
    let Some(found) =
        crate::renderer::eval(context, LOOKUP).filter(|v| call!(v.get(), is_array) != 0)
    else {
        return;
    };
    // SAFETY: get_value_byindex returns a new reference (null past the end).
    let at = |i: i32| unsafe { Ref::own(call!(found.get(), get_value_byindex, i)) };
    let (Some(prototype), Some(get), Some(create), Some(reject)) = (at(0), at(1), at(2), at(3))
    else {
        return;
    };
    for (name, original) in [("get", get), ("create", create)] {
        let handler = Object::create(
            cef_v8_handler_t {
                execute: Some(execute),
                ..Default::default()
            },
            Guard {
                original,
                reject: reject.clone(),
            },
        );
        let key = CefStr::new(name);
        // SAFETY: CEF takes the handler's one reference and returns a new value.
        let function = unsafe { cef::lib().cef_v8_value_create_function(key.as_ptr(), handler) };
        if !function.is_null() {
            // As WebIDL defines operations: writable, enumerable, configurable.
            call!(
                prototype.get(),
                set_value_bykey,
                key.as_ptr(),
                function,
                V8_PROPERTY_ATTRIBUTE_NONE
            );
        }
    }
}

unsafe extern "C" fn execute(
    this: *mut cef_v8_handler_t,
    name: *const cef_string_t,
    object: *mut cef_v8_value_t,
    count: usize,
    arguments: *const *mut cef_v8_value_t,
    retval: *mut *mut cef_v8_value_t,
    exception: *mut cef_string_t,
) -> i32 {
    // SAFETY: the handler is an `Object<_, Guard>`.
    let guard = unsafe { Object::<cef_v8_handler_t, Guard>::state(this) };
    // SAFETY: CEF passes the receiver and `count` arguments, a reference to each ours.
    let object = unsafe { Ref::own(object) };
    let args: Vec<Option<Ref<cef_v8_value_t>>> = if count == 0 || arguments.is_null() {
        Vec::new()
    } else {
        // SAFETY: as above.
        let raw = unsafe { std::slice::from_raw_parts(arguments, count) };
        // SAFETY: as above.
        raw.iter().map(|&a| unsafe { Ref::own(a) }).collect()
    };
    // CEF takes a reference to the receiver and to each argument it is given.
    let (f, this, given): (_, _, Vec<_>) = if let Some(Some(options)) = args.first()
        && has_public_key(options)
    {
        let message = CefStr::new(NOT_ALLOWED);
        // SAFETY: returns a new value with one reference.
        let message = unsafe { cef::lib().cef_v8_value_create_string(message.as_ptr()) };
        (guard.reject.get(), std::ptr::null_mut(), vec![message])
    } else {
        let this = object.as_ref().map_or(std::ptr::null_mut(), Ref::to_raw);
        let given = args
            .iter()
            .map(|a| a.as_ref().map_or(std::ptr::null_mut(), Ref::to_raw))
            .collect();
        (guard.original.get(), this, given)
    };
    let result = call!(f, execute_function, this, given.len(), given.as_ptr());
    if result.is_null() {
        // A promise-returning operation rejects rather than throws, so this is rare; CEF's
        // exception object is opaque in our binding, so it throws an Error of its own.
        call!(f, clear_exception);
        let message = format!(
            "Failed to execute '{}' on 'CredentialsContainer'",
            cef::string(name)
        );
        // SAFETY: CEF passes a string to fill; it throws it as an Error.
        set_string(unsafe { &mut *exception }, &message);
    } else {
        // SAFETY: CEF passes a slot for the return value and takes its reference.
        unsafe { *retval = result };
    }
    1
}

/// Whether `options` (the request's first argument) is an object with a `publicKey` member
/// other than `undefined`, as WebIDL reads a dictionary member.
fn has_public_key(options: &Ref<cef_v8_value_t>) -> bool {
    let v = options.get();
    if call!(v, is_object) == 0 {
        return false;
    }
    let key = CefStr::new("publicKey");
    // SAFETY: get_value_bykey returns a new reference (null if the getter threw).
    let member = unsafe { Ref::own(call!(v, get_value_bykey, key.as_ptr())) };
    // A getter that threw: let the original see it (it rejects with that error).
    if call!(v, has_exception) != 0 {
        call!(v, clear_exception);
        return false;
    }
    member.is_some_and(|m| call!(m.get(), is_undefined) == 0)
}
