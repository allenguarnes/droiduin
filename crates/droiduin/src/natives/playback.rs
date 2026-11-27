//! `droiduin.media.Playback` natives: whether the app plays media ([`crate::playback`]).

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::JClass,
    sys::{jboolean, jlong},
};

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("droiduin/media/Playback") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nSetSession".into(),
                sig: "(Z)V".into(),
                fn_ptr: set_session as *mut c_void,
            },
            NativeMethod {
                name: "nQuietMillis".into(),
                sig: "()J".into(),
                fn_ptr: quiet_millis as *mut c_void,
            },
        ],
    )
}

extern "system" fn set_session(_env: JNIEnv, _class: JClass, playing: jboolean) {
    crate::playback::set_session(playing != 0);
}

extern "system" fn quiet_millis(_env: JNIEnv, _class: JClass) -> jlong {
    match crate::playback::quiet_nanos(crate::audio::monotonic_nanos()) {
        i64::MAX => jlong::MAX,
        nanos => nanos / 1_000_000,
    }
}
