//! `android.media.audiofx.NativeEffects` natives: audio-session effect settings and the
//! Visualizer capture over `crate::audio::fx`.
//!
//! Handles are boxed `Arc<Session>` pointers, one per Java effect engine, freed by it once
//! (Cleaner or release); every call through a handle happens before that.

use std::{ffi::c_void, sync::Arc};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JClass, JIntArray},
    sys::{jboolean, jint, jlong},
};

use crate::audio::{
    self,
    fx::{
        KINDS, PARAMS, Session,
        visualizer::{self, CAPTURE_MAX, CAPTURE_MIN},
    },
};

const CLASS: &str = "android/media/audiofx/NativeEffects";

/// Binds the natives, if `android.media.audiofx.NativeEffects` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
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
            native("nSession", "(I)J", open as *mut c_void),
            native("nFree", "(J)V", free as *mut c_void),
            native("nConfigure", "(JI[I)V", configure as *mut c_void),
            native("nSetEnabled", "(JIZ)V", set_enabled as *mut c_void),
            native("nWaveform", "(J[BZ)V", waveform as *mut c_void),
            native("nFft", "(J[BZ)V", fft as *mut c_void),
            native("nPeakRms", "(J[I)V", peak_rms as *mut c_void),
            native("nSamplingRate", "(J)I", sampling_rate as *mut c_void),
        ],
    )
}

fn session<'a>(handle: jlong) -> &'a Arc<Session> {
    // SAFETY: a live handle from `open` (see the module docs).
    unsafe { &*(handle as *const Arc<Session>) }
}

/// The settings of audio session `id` (0 = the global output mix).
extern "system" fn open(_: JNIEnv, _: JClass, id: jint) -> jlong {
    Box::into_raw(Box::new(audio::fx::session(id))) as jlong
}

extern "system" fn free(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: the handle came from `open`; Java frees it exactly once.
    drop(unsafe { Box::from_raw(handle as *mut Arc<Session>) });
}

/// Replaces effect `kind`'s parameters (see `fx::PARAMS`).
extern "system" fn configure(env: JNIEnv, _: JClass, handle: jlong, kind: jint, params: JIntArray) {
    let Some(kind) = usize::try_from(kind).ok().filter(|k| *k < KINDS) else {
        return;
    };
    let mut values = [0; PARAMS];
    let len = env
        .get_array_length(&params)
        .map_or(0, |n| (n.max(0) as usize).min(PARAMS));
    if env
        .get_int_array_region(&params, 0, &mut values[..len])
        .is_ok()
    {
        session(handle).configure(kind, &values);
    }
}

extern "system" fn set_enabled(_: JNIEnv, _: JClass, handle: jlong, kind: jint, on: jboolean) {
    if let Some(kind) = usize::try_from(kind).ok().filter(|k| *k < KINDS) {
        session(handle).set_enabled(kind, on != 0);
    }
}

/// The capture's latest waveform, `out.length` (128–1024) unsigned 8-bit samples.
fn capture(env: &mut JNIEnv, handle: jlong, out: &JByteArray, normalized: bool) -> Vec<u8> {
    let len = env
        .get_array_length(out)
        .map_or(0, |n| (n.max(0) as usize).clamp(CAPTURE_MIN, CAPTURE_MAX));
    let mut wave = vec![0x80u8; len];
    session(handle)
        .capture
        .waveform(&mut wave, normalized, audio::monotonic_nanos());
    wave
}

fn to_java(env: &mut JNIEnv, out: &JByteArray, data: &[u8]) {
    // SAFETY: u8 and i8 have the same layout.
    let data = unsafe { std::slice::from_raw_parts(data.as_ptr().cast::<i8>(), data.len()) };
    let _ = env.set_byte_array_region(out, 0, data);
}

extern "system" fn waveform(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    out: JByteArray,
    normalized: jboolean,
) {
    let wave = capture(&mut env, handle, &out, normalized != 0);
    to_java(&mut env, &out, &wave);
}

extern "system" fn fft(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    out: JByteArray,
    normalized: jboolean,
) {
    let wave = capture(&mut env, handle, &out, normalized != 0);
    let mut spectrum = vec![0u8; wave.len()];
    visualizer::fft(&wave, &mut spectrum);
    to_java(&mut env, &out, &spectrum);
}

/// `out[0]` = peak, `out[1]` = RMS, in millibels.
extern "system" fn peak_rms(env: JNIEnv, _: JClass, handle: jlong, out: JIntArray) {
    let (peak, rms) = session(handle).capture.peak_rms(audio::monotonic_nanos());
    let _ = env.set_int_array_region(&out, 0, &[peak, rms]);
}

/// The captured stream's rate in Hz, or 0 before anything played.
extern "system" fn sampling_rate(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    session(handle).capture.rate() as jint
}
