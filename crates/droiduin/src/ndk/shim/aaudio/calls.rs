//! The `AAudioStream_*` entry points: null and argument checks as AOSP's `AAudioAudio.cpp`,
//! then the stream's own logic ([`AStream`]).

use std::{ffi::c_void, sync::Arc, time::Duration};

use super::{
    ERROR_ILLEGAL_ARGUMENT, ERROR_INVALID_STATE, ERROR_NULL, ERROR_OUT_OF_RANGE,
    ERROR_UNIMPLEMENTED, FORMAT_PCM_FLOAT, FORMAT_PCM_I16, OK, Res, SHARING_MODE_SHARED,
    UNSPECIFIED,
    stream::{AStream, Io, STATE_STARTED},
};
use crate::audio::stream::Encoding;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AAudioStream_release" => release as *const () as usize,
        b"AAudioStream_close" => close as *const () as usize,
        b"AAudioStream_requestStart" => request_start as *const () as usize,
        b"AAudioStream_requestPause" => request_pause as *const () as usize,
        b"AAudioStream_requestFlush" => request_flush as *const () as usize,
        b"AAudioStream_requestStop" => request_stop as *const () as usize,
        b"AAudioStream_getState" => get_state as *const () as usize,
        b"AAudioStream_waitForStateChange" => wait_for_state_change as *const () as usize,
        b"AAudioStream_read" => read as *const () as usize,
        b"AAudioStream_write" => write as *const () as usize,
        b"AAudioStream_setBufferSizeInFrames" => set_buffer_size as *const () as usize,
        b"AAudioStream_getBufferSizeInFrames" => get_buffer_size as *const () as usize,
        b"AAudioStream_getFramesPerBurst" => get_burst as *const () as usize,
        b"AAudioStream_getBufferCapacityInFrames" => get_capacity as *const () as usize,
        b"AAudioStream_getFramesPerDataCallback" => get_frames_per_callback as *const () as usize,
        b"AAudioStream_getXRunCount" => get_xruns as *const () as usize,
        b"AAudioStream_getSampleRate" | b"AAudioStream_getHardwareSampleRate" => {
            get_rate as *const () as usize
        }
        b"AAudioStream_getChannelCount"
        | b"AAudioStream_getSamplesPerFrame"
        | b"AAudioStream_getHardwareChannelCount" => get_channels as *const () as usize,
        b"AAudioStream_getDeviceId" => get_device_id as *const () as usize,
        b"AAudioStream_getDeviceIds" => get_device_ids as *const () as usize,
        b"AAudioStream_getFormat" => get_format as *const () as usize,
        b"AAudioStream_getHardwareFormat" => get_hardware_format as *const () as usize,
        b"AAudioStream_getSharingMode" => get_sharing_mode as *const () as usize,
        b"AAudioStream_getPerformanceMode" => get_performance_mode as *const () as usize,
        b"AAudioStream_getDirection" => get_direction as *const () as usize,
        b"AAudioStream_getFramesWritten" => get_frames_written as *const () as usize,
        b"AAudioStream_getFramesRead" => get_frames_read as *const () as usize,
        b"AAudioStream_getSessionId" => get_session_id as *const () as usize,
        b"AAudioStream_getTimestamp" => get_timestamp as *const () as usize,
        b"AAudioStream_getUsage" => get_usage as *const () as usize,
        b"AAudioStream_getContentType" => get_content_type as *const () as usize,
        b"AAudioStream_getSpatializationBehavior" => get_spatialization as *const () as usize,
        b"AAudioStream_isContentSpatialized" => is_spatialized as *const () as usize,
        b"AAudioStream_getInputPreset" => get_input_preset as *const () as usize,
        b"AAudioStream_getAllowedCapturePolicy" => get_capture_policy as *const () as usize,
        b"AAudioStream_isPrivacySensitive" => is_privacy_sensitive as *const () as usize,
        b"AAudioStream_getChannelMask" => get_channel_mask as *const () as usize,
        b"AAudioStream_isMMapUsed" => is_mmap_used as *const () as usize,
        b"AAudioStream_setOffloadDelayPadding" => set_offload_delay_padding as *const () as usize,
        b"AAudioStream_getOffloadDelay"
        | b"AAudioStream_getOffloadPadding"
        | b"AAudioStream_setOffloadEndOfStream" => offload_unimplemented as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `s` is a live handle from `openStream`.
unsafe fn stream<'a>(s: *const AStream) -> &'a AStream {
    // SAFETY: per the contract.
    unsafe { &*s }
}

/// Defines `AAudioStream_*(stream) -> T` getters.
macro_rules! getters {
    ($($fn:ident -> $ty:ty = |$s:ident| $body:expr;)*) => {$(
        /// # Safety
        /// `s` is a live stream handle.
        unsafe extern "C" fn $fn(s: *const AStream) -> $ty {
            // SAFETY: per the contract.
            let $s = unsafe { stream(s) };
            $body
        }
    )*};
}

getters! {
    request_start -> Res = |s| s.start();
    request_pause -> Res = |s| s.pause();
    request_flush -> Res = |s| s.flush();
    request_stop -> Res = |s| s.stop();
    get_state -> i32 = |s| s.external_state();
    get_buffer_size -> i32 = |s| s.buffer_size();
    get_burst -> i32 = |s| s.burst as i32;
    get_capacity -> i32 = |s| s.capacity as i32;
    get_frames_per_callback -> i32 = |s| s.frames_per_callback as i32;
    get_xruns -> i32 = |s| match &s.io {
        Io::Output(o) => o.underruns() as i32,
        Io::Input { .. } => 0,
    };
    get_rate -> i32 = |s| s.rate as i32;
    get_channels -> i32 = |s| s.channels as i32;
    get_device_id -> i32 = |_s| UNSPECIFIED;
    get_format -> i32 = |s| s.pcm.aaudio();
    get_hardware_format -> i32 = |s| match s.pcm.encoding() {
        Encoding::S16 => FORMAT_PCM_I16,
        Encoding::F32 => FORMAT_PCM_FLOAT,
    };
    get_sharing_mode -> i32 = |_s| SHARING_MODE_SHARED;
    get_performance_mode -> i32 = |s| s.performance;
    get_direction -> i32 = |s| s.direction;
    get_frames_written -> i64 = |s| s.frames_written();
    get_frames_read -> i64 = |s| s.frames_read();
    get_session_id -> i32 = |s| s.session;
    get_usage -> i32 = |s| s.usage;
    get_content_type -> i32 = |s| s.content;
    get_spatialization -> i32 = |s| s.spatialization;
    is_spatialized -> bool = |s| s.spatialized;
    get_input_preset -> i32 = |s| s.preset;
    get_capture_policy -> i32 = |s| s.capture_policy;
    is_privacy_sensitive -> bool = |s| s.privacy;
    get_channel_mask -> u32 = |s| s.mask;
    is_mmap_used -> bool = |_s| false;
    offload_unimplemented -> Res = |_s| ERROR_UNIMPLEMENTED;
}

/// # Safety
/// `s` is null or a live stream handle.
unsafe extern "C" fn release(s: *const AStream) -> Res {
    if s.is_null() {
        return ERROR_NULL;
    }
    // SAFETY: per the contract.
    unsafe { stream(s) }.release()
}

/// # Safety
/// `s` is null or a live stream handle, not used after a successful close.
unsafe extern "C" fn close(s: *const AStream) -> Res {
    if s.is_null() {
        return ERROR_NULL;
    }
    // SAFETY: per the contract.
    let result = unsafe { stream(s) }.release();
    if result != OK {
        eprintln!("W/AAudio: AAudioStream_close from the callback; close it from another thread");
        return result;
    }
    // SAFETY: the app's reference from `openStream`, given back.
    let stream = unsafe { Arc::from_raw(s) };
    stream.mark_closed();
    OK
}

/// # Safety
/// `s` is a live stream handle; `next` null or writable.
unsafe extern "C" fn wait_for_state_change(
    s: *const AStream,
    current: i32,
    next: *mut i32,
    timeout_nanos: i64,
) -> Res {
    // SAFETY: per the contract.
    unsafe { stream(s) }.wait_for_state_change(current, next, timeout_nanos)
}

/// The data callback of `s` is running: blocking I/O on it is refused (AOSP's
/// `isDataCallbackActive`).
fn callback_active(s: &AStream) -> bool {
    s.data_callback.is_some() && s.internal_state() == STATE_STARTED
}

/// # Safety
/// `s` is a live stream handle; `buf` holds `frames` frames.
unsafe extern "C" fn write(
    s: *const AStream,
    buf: *const c_void,
    frames: i32,
    timeout: i64,
) -> Res {
    // SAFETY: per the contract.
    let s = unsafe { stream(s) };
    if buf.is_null() {
        return ERROR_NULL;
    }
    if callback_active(s) {
        eprintln!("W/AAudio: AAudioStream_write on a callback stream while it runs");
        return ERROR_INVALID_STATE;
    }
    match frames {
        ..0 => ERROR_ILLEGAL_ARGUMENT,
        0 => 0,
        _ => s.write(
            buf.cast(),
            frames as usize,
            Duration::from_nanos(timeout.max(0) as u64),
        ),
    }
}

/// # Safety
/// `s` is a live stream handle; `buf` holds `frames` frames.
unsafe extern "C" fn read(s: *const AStream, buf: *mut c_void, frames: i32, timeout: i64) -> Res {
    // SAFETY: per the contract.
    let s = unsafe { stream(s) };
    if buf.is_null() {
        return ERROR_NULL;
    }
    if callback_active(s) {
        return ERROR_INVALID_STATE;
    }
    match frames {
        ..0 => ERROR_ILLEGAL_ARGUMENT,
        0 => 0,
        _ => s.read(
            buf.cast(),
            frames as usize,
            Duration::from_nanos(timeout.max(0) as u64),
        ),
    }
}

/// # Safety
/// `s` is a live stream handle.
unsafe extern "C" fn set_buffer_size(s: *const AStream, frames: i32) -> Res {
    // SAFETY: per the contract.
    unsafe { stream(s) }.set_buffer_size(frames)
}

/// # Safety
/// `s` is a live stream handle; the out-pointers per the contract.
unsafe extern "C" fn get_timestamp(
    s: *const AStream,
    clock: libc::clockid_t,
    position: *mut i64,
    nanos: *mut i64,
) -> Res {
    // SAFETY: per the contract.
    unsafe { stream(s) }.timestamp(clock, position, nanos)
}

/// `AAudioStream_getDeviceIds`: the default device has no id here, so none are listed.
///
/// # Safety
/// `count` null or writable.
unsafe extern "C" fn get_device_ids(_s: *const AStream, _ids: *mut i32, count: *mut i32) -> Res {
    if count.is_null() {
        return ERROR_NULL;
    }
    // SAFETY: per the contract.
    if unsafe { *count } < 0 {
        return ERROR_OUT_OF_RANGE;
    }
    // SAFETY: per the contract.
    unsafe { *count = 0 };
    OK
}

/// Offload only (AOSP: unimplemented for a stream that is not offloaded).
extern "C" fn set_offload_delay_padding(_s: *const AStream, _delay: i32, _padding: i32) -> Res {
    ERROR_UNIMPLEMENTED
}
