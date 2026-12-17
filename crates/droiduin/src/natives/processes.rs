//! `droiduin.app.Processes` natives: the app process's side of the supervisor's channel
//! (`crate::supervisor`): sending envelopes, signal requests and isolated process starts, and
//! reading the inbox; saying whether it has a task open (`supervisor::task_state`); whether
//! the user restricted the app's background activity (`live_settings`); and ending the process
//! (`supervisor::exiting`, `supervisor::end`). And `droiduin.app.AppThread`'s: the process
//! was cached (`mem_trim`).

use std::{ffi::c_void, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JClass, JString},
    sys::{jboolean, jbyteArray, jint},
};

use crate::supervisor;

/// Binds the natives, if `droiduin.app.Processes` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("droiduin/app/Processes") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nSend", "(I[B)Z", send as *mut c_void),
            native("nReceive", "()[B", receive as *mut c_void),
            native("nSignal", "(II)Z", signal as *mut c_void),
            native(
                "nStartIsolated",
                "(ILjava/lang/String;)Z",
                start_isolated as *mut c_void,
            ),
            native(
                "nExiting",
                "(ZLjava/lang/String;Ljava/lang/String;I)V",
                exiting as *mut c_void,
            ),
            native("nTask", "(Z)V", task as *mut c_void),
            native(
                "nBackgroundRestricted",
                "()Z",
                background_restricted as *mut c_void,
            ),
            native("nEnd", "(I)V", end as *mut c_void),
        ],
    )?;
    let app_thread = env.find_class("droiduin/app/AppThread")?;
    env.register_native_methods(
        app_thread,
        &[native("nCached", "()V", cached as *mut c_void)],
    )
}

/// Sends `envelope` with request header `header`; false (logged) when it could not be sent.
extern "system" fn send(env: JNIEnv, _: JClass, header: jint, envelope: JByteArray) -> jboolean {
    let Ok(bytes) = env.convert_byte_array(&envelope) else {
        return 0;
    };
    match supervisor::send(header as u16, &bytes) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: envelope not sent: {e}");
            0
        }
    }
}

/// The next envelope of the inbox, waiting for it; null once there will be none.
extern "system" fn receive(env: JNIEnv, _: JClass) -> jbyteArray {
    match supervisor::receive() {
        Ok(Some(bytes)) => env
            .byte_array_from_slice(&bytes)
            .map_or(ptr::null_mut(), |a| a.into_raw()),
        Ok(None) => ptr::null_mut(),
        Err(e) => {
            eprintln!("W/droiduin: inbox closed: {e}");
            ptr::null_mut()
        }
    }
}

/// Asks the supervisor to send `sig` to app process `pid`; false when it could not ask.
extern "system" fn signal(_: JNIEnv, _: JClass, pid: jint, sig: jint) -> jboolean {
    supervisor::signal(pid, sig).is_ok() as jboolean
}

/// Asks the supervisor to start an isolated process of isolated uid `uid` named `name`;
/// false (logged) when it could not ask.
extern "system" fn start_isolated(
    mut env: JNIEnv,
    _: JClass,
    uid: jint,
    name: JString,
) -> jboolean {
    let Ok(name) = env.get_string(&name).map(String::from) else {
        return 0;
    };
    let isolated = supervisor::Isolated {
        uid: uid as u32,
        name,
    };
    match supervisor::start_isolated(&isolated) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!(
                "W/droiduin: isolated process {} not asked for: {e}",
                isolated.name
            );
            0
        }
    }
}

/// Tells the supervisor whether this process has a task open (`supervisor::task_state`).
extern "system" fn task(_: JNIEnv, _: JClass, open: jboolean) {
    let _ = supervisor::task_state(Some(open != 0));
}

/// Whether the user restricted the app's background activity, now
/// (`live_settings::background_restricted`).
extern "system" fn background_restricted(_: JNIEnv, _: JClass) -> jboolean {
    crate::live_settings::background_restricted().into()
}

/// Tells the supervisor that this process ends itself, to start again when `again`
/// (`supervisor::exiting`). `call` (null when unknown) is the app's call that ends it, from
/// `place` (where it was called, then the frames that led there, one a line): logged now
/// when `status` is the one it ends with, else noted for the VM's exit, which knows it
/// (-1: `jvm::ending_call`).
extern "system" fn exiting(
    mut env: JNIEnv,
    _: JClass,
    again: jboolean,
    call: JString,
    place: JString,
    status: jint,
) {
    if !call.is_null() {
        let mut text = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default();
        let (call, place) = (text(&call), text(&place));
        match status {
            -1 => crate::jvm::ending_call(call, place),
            _ => crate::jvm::report_ended_by(status, &call, &place),
        }
    }
    let _ = supervisor::exiting(again != 0);
}

/// The broker keeps this process cached (`mem_trim::cached`).
extern "system" fn cached(_: JNIEnv, _: JClass) {
    crate::mem_trim::cached();
}

/// Ends the process with `status` at once, unless its VM must do its exit work.
extern "system" fn end(_: JNIEnv, _: JClass, status: jint) {
    supervisor::end(status);
}
