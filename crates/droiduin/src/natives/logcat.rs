//! The log buffers' natives (see `crate::logcat`): `android.util.Log.nRecord`, which records
//! each line the app logs, and `droiduin.runtime.Logcat`'s, which run `logcat` over them.

use std::{ffi::c_void, ptr, time::Duration};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObjectArray, JString},
    sys::{jbyteArray, jint, jlong},
};

use crate::logcat::{self, Session};

/// A native method's name, signature and function.
type Method = (&'static str, &'static str, *mut c_void);

/// Binds the natives; nothing for a class the class path lacks (the translator tests run
/// `Logcat` without the framework).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    bind(
        env,
        "android/util/Log",
        &[(
            "nRecord",
            "(ILjava/lang/String;Ljava/lang/String;)V",
            record as *mut c_void,
        )],
    )?;
    bind(
        env,
        "droiduin/runtime/Logcat",
        &[
            ("nOpen", "([Ljava/lang/String;)J", open as *mut c_void),
            ("nNext", "(JI)[B", next as *mut c_void),
            ("nClose", "(J)V", close as *mut c_void),
        ],
    )
}

fn bind(env: &mut JNIEnv, class: &str, methods: &[Method]) -> jni::errors::Result<()> {
    let class = match env.find_class(class) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let methods: Vec<NativeMethod> = methods
        .iter()
        .map(|&(name, sig, fn_ptr)| NativeMethod {
            name: name.into(),
            sig: sig.into(),
            fn_ptr,
        })
        .collect();
    env.register_native_methods(class, &methods)
}

/// `Log.nRecord(priority, tag, msg)`: the line into the main buffer.
extern "system" fn record<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    prio: jint,
    tag: JString<'l>,
    msg: JString<'l>,
) {
    let mut text = |s: &JString| -> String {
        if s.is_null() {
            return String::new();
        }
        env.get_string(s).map(Into::into).unwrap_or_default()
    };
    let (tag, msg) = (text(&tag), text(&msg));
    logcat::record(logcat::LOG_ID_MAIN, prio.clamp(0, 255) as u8, &tag, &msg);
}

/// `Logcat.nOpen(args)`: a session's handle; throws `IllegalArgumentException` with logcat's
/// message for a bad command line.
extern "system" fn open<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, args: JObjectArray<'l>) -> jlong {
    let parsed = (|| -> jni::errors::Result<Vec<String>> {
        let n = env.get_array_length(&args)?;
        let mut out = Vec::with_capacity(n as usize);
        for i in 0..n {
            let s = JString::from(env.get_object_array_element(&args, i)?);
            out.push(if s.is_null() {
                String::new()
            } else {
                env.get_string(&s)?.into()
            });
        }
        Ok(out)
    })();
    let Ok(args) = parsed else {
        return 0; // its exception is pending
    };
    match Session::new(&args) {
        Ok(session) => Box::into_raw(Box::new(session)) as jlong,
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message);
            0
        }
    }
}

/// `Logcat.nNext(handle, waitMillis)`: the next output (empty when none came in time), null
/// once the command has ended.
extern "system" fn next<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    wait: jint,
) -> jbyteArray {
    // SAFETY: a handle from `open`, not yet closed; the Java side serializes its calls.
    let session = unsafe { &mut *(handle as *mut Session) };
    match session.next(Duration::from_millis(wait.max(0) as u64)) {
        Some(bytes) => env
            .byte_array_from_slice(&bytes)
            .map_or(ptr::null_mut(), |a| a.into_raw()),
        None => ptr::null_mut(),
    }
}

/// `Logcat.nClose(handle)`.
extern "system" fn close<'l>(_: JNIEnv<'l>, _: JClass<'l>, handle: jlong) {
    if handle != 0 {
        // SAFETY: a handle from `open`, closed once.
        drop(unsafe { Box::from_raw(handle as *mut Session) });
    }
}
