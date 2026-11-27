//! Natives of `droiduin.app.HostIntents`: whether the desktop has a program other than this
//! app for a link (`crate::links`), which decides whether a link the app's own filters don't
//! take goes to the desktop opener or fails as on Android. In the sandbox the host process
//! answers (`link-handler`), since the app can't see the desktop's application directories
//! or other apps. And opening a link on the desktop when unsandboxed (`crate::open_uri`; a
//! sandboxed app asks its host process, `open`).

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JString},
    sys::{JNI_FALSE, JNI_TRUE, jboolean},
};
use prefix::Prefix;

use crate::{links, open_uri::open, sandbox};

const HOST_INTENTS: &str = "droiduin/app/HostIntents";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(HOST_INTENTS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        HOST_INTENTS,
        &[
            NativeMethod {
                name: "nativeHasHandler".into(),
                sig: "(Ljava/lang/String;Ljava/lang/String;)Z".into(),
                fn_ptr: has_handler as *mut c_void,
            },
            NativeMethod {
                name: "nativeOpenUri".into(),
                sig: "(Ljava/lang/String;)V".into(),
                fn_ptr: open_uri as *mut c_void,
            },
        ],
    )
}

/// `nativeHasHandler(uri, package)`: whether a desktop program other than `package`'s own
/// entry opens `uri`. False when the host can't be asked.
extern "system" fn has_handler(
    mut env: JNIEnv,
    _: JClass,
    uri: JString,
    package: JString,
) -> jboolean {
    let mut string = |s: &JString| -> String {
        if s.is_null() {
            return String::new();
        }
        env.get_string(s).map(String::from).unwrap_or_default()
    };
    let (uri, package) = (string(&uri), string(&package));
    let found = if sandbox::host_socket().is_some() {
        match sandbox::request_values(&["link-handler", &uri], false) {
            Ok(values) => values.first().is_some_and(|v| v == "yes"),
            Err(e) => {
                eprintln!("W/HostIntents: cannot ask the host about {uri}: {e}");
                false
            }
        }
    } else {
        match Prefix::from_env() {
            Ok(prefix) => links::desktop_opens(&uri, &package, &prefix),
            Err(e) => {
                eprintln!("W/HostIntents: no prefix to look up {uri}: {e}");
                false
            }
        }
    };
    if found { JNI_TRUE } else { JNI_FALSE }
}

/// `nativeOpenUri(uri)`: opens `uri` on the desktop, in the background.
extern "system" fn open_uri(mut env: JNIEnv, _: JClass, uri: JString) {
    if uri.is_null() {
        return;
    }
    match env.get_string(&uri) {
        Ok(uri) => open(&String::from(uri)),
        Err(e) => eprintln!("W/HostIntents: bad URI to open: {e}"),
    }
}
