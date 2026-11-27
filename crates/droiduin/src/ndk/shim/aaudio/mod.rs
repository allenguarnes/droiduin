//! `libaaudio`: the NDK's AAudio API (`aaudio/AAudio.h`, API 26–36) over the audio module's
//! streams and captures (`crate::audio`), as Android's legacy (non-MMAP) path does over
//! AudioTrack and AudioRecord.
//!
//! - A builder ([`Builder`]) holds the requested parameters; `openStream` validates them as
//!   AOSP's `AudioStreamBuilder::validate` and opens an [`AStream`](stream::AStream): an
//!   output is a ring [`Stream`](crate::audio::stream::Stream) (PipeWire role from the usage),
//!   an input a [`Capture`](crate::audio::capture::Capture) under the app's microphone
//!   permission ([`super::microphone`]: Allow records the real source, Allow privately paced
//!   silence, no grant fails the open).
//! - MMAP is never used: streams report `AAUDIO_SHARING_MODE_SHARED`, `isMMapUsed` is false
//!   and the platform MMAP policies are `AAUDIO_POLICY_NEVER`, as on devices without MMAP.
//! - Data callbacks run on one thread per stream ([`callback`]), `SCHED_FIFO` when the
//!   process may; the error callback reports a lost device (the PipeWire stream failed or the
//!   daemon went away).
//! - Samples move in the app's format: I16 and FLOAT as is, I24_PACKED and I32 converted to
//!   and from float ([`pcm`]), since the backend streams carry S16 or F32.
//!
//! Not implemented: compressed formats and offload (`POWER_SAVING_OFFLOADED`, the offload
//! calls answer `AAUDIO_ERROR_UNIMPLEMENTED`; the presentation-end callback is kept but never
//! called), device selection (the default device; `getDeviceId` is `AAUDIO_UNSPECIFIED`), and
//! the system-API tag calls.
//!
//! Spec references: frameworks/av `media/libaaudio/include/aaudio/AAudio.h`,
//! `src/core/{AAudioAudio,AudioStream,AudioStreamBuilder,AAudioStreamParameters}.cpp`,
//! `src/legacy/{AudioStreamTrack,AudioStreamRecord}.cpp`, `src/libaaudio.map.txt` @
//! android-15.0.0_r36.

mod callback;
mod calls;
mod pcm;
mod stream;

use std::{
    ffi::c_char,
    sync::atomic::{AtomicI32, Ordering},
};

use stream::AStream;

type Res = i32;
const OK: Res = 0;
const ERROR_DISCONNECTED: Res = -899;
const ERROR_ILLEGAL_ARGUMENT: Res = -898;
const ERROR_INTERNAL: Res = -896;
const ERROR_INVALID_STATE: Res = -895;
const ERROR_UNIMPLEMENTED: Res = -890;
const ERROR_NULL: Res = -886;
const ERROR_TIMEOUT: Res = -885;
const ERROR_INVALID_FORMAT: Res = -883;
const ERROR_OUT_OF_RANGE: Res = -882;
const ERROR_INVALID_RATE: Res = -880;

const UNSPECIFIED: i32 = 0;

const DIRECTION_OUTPUT: i32 = 0;
const DIRECTION_INPUT: i32 = 1;

const FORMAT_PCM_I16: i32 = 1;
const FORMAT_PCM_FLOAT: i32 = 2;
const FORMAT_PCM_I24_PACKED: i32 = 3;
const FORMAT_PCM_I32: i32 = 4;
/// `AAUDIO_FORMAT_IEC61937` through `AAUDIO_FORMAT_OPUS`: compressed, offload only.
const FORMAT_COMPRESSED: std::ops::RangeInclusive<i32> = 5..=13;

const SHARING_MODE_EXCLUSIVE: i32 = 0;
const SHARING_MODE_SHARED: i32 = 1;

const PERFORMANCE_MODE_NONE: i32 = 10;
const PERFORMANCE_MODE_POWER_SAVING: i32 = 11;
const PERFORMANCE_MODE_LOW_LATENCY: i32 = 12;
const PERFORMANCE_MODE_POWER_SAVING_OFFLOADED: i32 = 13;

const USAGE_MEDIA: i32 = 1;
const CONTENT_TYPE_MUSIC: i32 = 2;
const SPATIALIZATION_BEHAVIOR_AUTO: i32 = 1;
const INPUT_PRESET_CAMCORDER: i32 = 5;
const INPUT_PRESET_VOICE_RECOGNITION: i32 = 6;
const INPUT_PRESET_VOICE_COMMUNICATION: i32 = 7;
const ALLOW_CAPTURE_BY_ALL: i32 = 1;
const SESSION_ID_NONE: i32 = -1;
const SESSION_ID_ALLOCATE: i32 = 0;

const CHANNEL_BIT_INDEX: u32 = 0x8000_0000;
const CHANNEL_MONO: u32 = 0x1;
const CHANNEL_STEREO: u32 = 0x3;

const POLICY_NEVER: i32 = 1;
const POLICY_ALWAYS: i32 = 3;

const FRAMES_PER_DATA_CALLBACK_MAX: i32 = 1024 * 1024;
/// Rates the backend takes; AOSP's validation allows 8 kHz to 1.6 MHz, AudioTrack less.
const RATES: std::ops::RangeInclusive<i32> = 8000..=192_000;
/// Channels the backend positions (PipeWire FL..SR).
const MAX_CHANNELS: u32 = 8;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    if let Some(a) = calls::lookup(name) {
        return Some(a);
    }
    Some(match name {
        b"AAudio_convertResultToText" => result_text as *const () as usize,
        b"AAudio_convertStreamStateToText" => state_text as *const () as usize,
        b"AAudio_createStreamBuilder" => create_builder as *const () as usize,
        b"AAudio_getMMapPolicy" => get_mmap_policy as *const () as usize,
        b"AAudio_setMMapPolicy" => set_mmap_policy as *const () as usize,
        b"AAudio_getPlatformMMapPolicy" | b"AAudio_getPlatformMMapExclusivePolicy" => {
            platform_mmap_policy as *const () as usize
        }
        b"AAudioStreamBuilder_setDeviceId" => set_device_id as *const () as usize,
        b"AAudioStreamBuilder_setPackageName" | b"AAudioStreamBuilder_setAttributionTag" => {
            set_string as *const () as usize
        }
        b"AAudioStreamBuilder_setSampleRate" => set_sample_rate as *const () as usize,
        b"AAudioStreamBuilder_setChannelCount" | b"AAudioStreamBuilder_setSamplesPerFrame" => {
            set_channel_count as *const () as usize
        }
        b"AAudioStreamBuilder_setChannelMask" => set_channel_mask as *const () as usize,
        b"AAudioStreamBuilder_setFormat" => set_format as *const () as usize,
        b"AAudioStreamBuilder_setSharingMode" => set_sharing_mode as *const () as usize,
        b"AAudioStreamBuilder_setDirection" => set_direction as *const () as usize,
        b"AAudioStreamBuilder_setBufferCapacityInFrames" => set_capacity as *const () as usize,
        b"AAudioStreamBuilder_setPerformanceMode" => set_performance_mode as *const () as usize,
        b"AAudioStreamBuilder_setUsage" => set_usage as *const () as usize,
        b"AAudioStreamBuilder_setContentType" => set_content_type as *const () as usize,
        b"AAudioStreamBuilder_setSpatializationBehavior" => {
            set_spatialization as *const () as usize
        }
        b"AAudioStreamBuilder_setIsContentSpatialized" => set_spatialized as *const () as usize,
        b"AAudioStreamBuilder_setInputPreset" => set_input_preset as *const () as usize,
        b"AAudioStreamBuilder_setAllowedCapturePolicy" => set_capture_policy as *const () as usize,
        b"AAudioStreamBuilder_setSessionId" => set_session_id as *const () as usize,
        b"AAudioStreamBuilder_setPrivacySensitive" => set_privacy_sensitive as *const () as usize,
        b"AAudioStreamBuilder_setDataCallback" => set_data_callback as *const () as usize,
        b"AAudioStreamBuilder_setFramesPerDataCallback" => {
            set_frames_per_callback as *const () as usize
        }
        b"AAudioStreamBuilder_setErrorCallback" => set_error_callback as *const () as usize,
        b"AAudioStreamBuilder_setPresentationEndCallback" => {
            set_presentation_end_callback as *const () as usize
        }
        b"AAudioStreamBuilder_openStream" => open_stream as *const () as usize,
        b"AAudioStreamBuilder_delete" => delete_builder as *const () as usize,
        _ => return None,
    })
}

// ---- text ----

/// `AAudio_convertResultToText`: the constant's name, as AOSP's `AudioGlobal`.
extern "C" fn result_text(result: Res) -> *const c_char {
    let s: &'static [u8] = match result {
        OK => b"AAUDIO_OK\0",
        ERROR_DISCONNECTED => b"AAUDIO_ERROR_DISCONNECTED\0",
        ERROR_ILLEGAL_ARGUMENT => b"AAUDIO_ERROR_ILLEGAL_ARGUMENT\0",
        ERROR_INTERNAL => b"AAUDIO_ERROR_INTERNAL\0",
        ERROR_INVALID_STATE => b"AAUDIO_ERROR_INVALID_STATE\0",
        -892 => b"AAUDIO_ERROR_INVALID_HANDLE\0",
        ERROR_UNIMPLEMENTED => b"AAUDIO_ERROR_UNIMPLEMENTED\0",
        -889 => b"AAUDIO_ERROR_UNAVAILABLE\0",
        -888 => b"AAUDIO_ERROR_NO_FREE_HANDLES\0",
        -887 => b"AAUDIO_ERROR_NO_MEMORY\0",
        ERROR_NULL => b"AAUDIO_ERROR_NULL\0",
        ERROR_TIMEOUT => b"AAUDIO_ERROR_TIMEOUT\0",
        -884 => b"AAUDIO_ERROR_WOULD_BLOCK\0",
        ERROR_INVALID_FORMAT => b"AAUDIO_ERROR_INVALID_FORMAT\0",
        ERROR_OUT_OF_RANGE => b"AAUDIO_ERROR_OUT_OF_RANGE\0",
        -881 => b"AAUDIO_ERROR_NO_SERVICE\0",
        ERROR_INVALID_RATE => b"AAUDIO_ERROR_INVALID_RATE\0",
        _ => b"Unrecognized\0",
    };
    s.as_ptr().cast()
}

/// `AAudio_convertStreamStateToText`.
extern "C" fn state_text(state: i32) -> *const c_char {
    const NAMES: [&[u8]; 14] = [
        b"AAUDIO_STREAM_STATE_UNINITIALIZED\0",
        b"AAUDIO_STREAM_STATE_UNKNOWN\0",
        b"AAUDIO_STREAM_STATE_OPEN\0",
        b"AAUDIO_STREAM_STATE_STARTING\0",
        b"AAUDIO_STREAM_STATE_STARTED\0",
        b"AAUDIO_STREAM_STATE_PAUSING\0",
        b"AAUDIO_STREAM_STATE_PAUSED\0",
        b"AAUDIO_STREAM_STATE_FLUSHING\0",
        b"AAUDIO_STREAM_STATE_FLUSHED\0",
        b"AAUDIO_STREAM_STATE_STOPPING\0",
        b"AAUDIO_STREAM_STATE_STOPPED\0",
        b"AAUDIO_STREAM_STATE_CLOSING\0",
        b"AAUDIO_STREAM_STATE_CLOSED\0",
        b"AAUDIO_STREAM_STATE_DISCONNECTED\0",
    ];
    let s = usize::try_from(state)
        .ok()
        .and_then(|i| NAMES.get(i))
        .copied()
        .unwrap_or(b"Unrecognized\0");
    s.as_ptr().cast()
}

// ---- MMAP policy ----

/// `AAudio_setMMapPolicy`'s value (AOSP keeps it per process; it changes nothing here).
static MMAP_POLICY: AtomicI32 = AtomicI32::new(UNSPECIFIED);

extern "C" fn get_mmap_policy() -> i32 {
    MMAP_POLICY.load(Ordering::Relaxed)
}

extern "C" fn set_mmap_policy(policy: i32) -> Res {
    if policy != UNSPECIFIED && !(POLICY_NEVER..=POLICY_ALWAYS).contains(&policy) {
        return ERROR_ILLEGAL_ARGUMENT;
    }
    MMAP_POLICY.store(policy, Ordering::Relaxed);
    OK
}

extern "C" fn platform_mmap_policy(_device: i32, _direction: i32) -> i32 {
    POLICY_NEVER
}

// ---- builder ----

/// What `openStream` is asked for (`AAudioStreamParameters` plus the builder's callbacks).
#[derive(Clone, Debug)]
struct Builder {
    device: i32,
    rate: i32,
    /// `AAUDIO_CHANNEL_*`; channel counts become index masks, as AOSP stores them.
    mask: u32,
    format: i32,
    sharing: i32,
    direction: i32,
    capacity: i32,
    performance: i32,
    usage: i32,
    content: i32,
    spatialization: i32,
    spatialized: bool,
    preset: i32,
    capture_policy: i32,
    session: i32,
    privacy: Option<bool>,
    data_callback: usize,
    data_user: usize,
    frames_per_callback: i32,
    error_callback: usize,
    error_user: usize,
}

impl Builder {
    fn new() -> Builder {
        Builder {
            device: UNSPECIFIED,
            rate: UNSPECIFIED,
            mask: 0,
            format: UNSPECIFIED,
            sharing: SHARING_MODE_SHARED,
            direction: DIRECTION_OUTPUT,
            capacity: UNSPECIFIED,
            performance: PERFORMANCE_MODE_NONE,
            usage: UNSPECIFIED,
            content: UNSPECIFIED,
            spatialization: UNSPECIFIED,
            spatialized: false,
            preset: UNSPECIFIED,
            capture_policy: UNSPECIFIED,
            session: SESSION_ID_NONE,
            privacy: None,
            data_callback: 0,
            data_user: 0,
            frames_per_callback: UNSPECIFIED,
            error_callback: 0,
            error_user: 0,
        }
    }

    /// Channels in the mask (0 when unspecified).
    fn channels(&self) -> u32 {
        if self.mask & CHANNEL_BIT_INDEX != 0 {
            (self.mask & !CHANNEL_BIT_INDEX).count_ones()
        } else {
            self.mask.count_ones()
        }
    }

    /// AOSP's `AudioStreamBuilder::validate`, then what this backend can open.
    fn validate(&self) -> Res {
        if self.device < 0 || self.capacity < 0 {
            return ERROR_OUT_OF_RANGE;
        }
        if self.sharing != SHARING_MODE_SHARED && self.sharing != SHARING_MODE_EXCLUSIVE {
            return ERROR_ILLEGAL_ARGUMENT;
        }
        if !(UNSPECIFIED..=FORMAT_PCM_I32).contains(&self.format)
            && !FORMAT_COMPRESSED.contains(&self.format)
        {
            return ERROR_INVALID_FORMAT;
        }
        if self.rate != UNSPECIFIED && !(8000..=1_600_000).contains(&self.rate) {
            return ERROR_INVALID_RATE;
        }
        if self.direction != DIRECTION_OUTPUT && self.direction != DIRECTION_INPUT {
            return ERROR_ILLEGAL_ARGUMENT;
        }
        let usage_ok = matches!(self.usage, 0..=6 | 10..=14 | 16 | 1000..=1003);
        let content_ok = (0..=4).contains(&self.content);
        let spatial_ok = (0..=2).contains(&self.spatialization);
        let preset_ok = matches!(self.preset, 0 | 1 | 5..=7 | 9 | 10 | 1997 | 1999);
        let policy_ok = (0..=3).contains(&self.capture_policy);
        if !(usage_ok && content_ok && spatial_ok && preset_ok && policy_ok) {
            return ERROR_ILLEGAL_ARGUMENT;
        }
        if !self.mask_valid() {
            return ERROR_ILLEGAL_ARGUMENT;
        }
        match self.performance {
            PERFORMANCE_MODE_NONE
            | PERFORMANCE_MODE_POWER_SAVING
            | PERFORMANCE_MODE_LOW_LATENCY => {}
            // Validated as AOSP, then refused as a device without offload refuses it.
            PERFORMANCE_MODE_POWER_SAVING_OFFLOADED => return ERROR_ILLEGAL_ARGUMENT,
            _ => return ERROR_ILLEGAL_ARGUMENT,
        }
        if self.frames_per_callback != UNSPECIFIED
            && !(1..=FRAMES_PER_DATA_CALLBACK_MAX).contains(&self.frames_per_callback)
        {
            return ERROR_OUT_OF_RANGE;
        }
        // What the backend plays: linear PCM up to 8 channels at a usual rate.
        if FORMAT_COMPRESSED.contains(&self.format) || self.channels() > MAX_CHANNELS {
            return ERROR_ILLEGAL_ARGUMENT;
        }
        if self.rate != UNSPECIFIED && !RATES.contains(&self.rate) {
            return ERROR_INVALID_RATE;
        }
        OK
    }

    /// AOSP's `validateChannelMask`: index masks of 1–24 channels, and the position masks
    /// each direction lists.
    fn mask_valid(&self) -> bool {
        let m = self.mask;
        if m == 0 {
            return true;
        }
        if m & CHANNEL_BIT_INDEX != 0 {
            let bits = m & !CHANNEL_BIT_INDEX;
            return bits != 0 && bits & (bits + 1) == 0 && bits.count_ones() <= 24;
        }
        // FL FR FC LFE BL BR FLC FRC BC SL SR TC TFL TFC TFR TBL TBC TBR TSL TSR ...
        const FC: u32 = 1 << 2;
        const BC: u32 = 1 << 8;
        const TSL_TSR: u32 = (1 << 18) | (1 << 19);
        const LFE: u32 = 1 << 3;
        const QUAD: u32 = 0x33;
        const FIVE_ONE: u32 = 0x3f;
        if self.direction == DIRECTION_INPUT {
            const TWO_ZERO_TWO: u32 = CHANNEL_STEREO | TSL_TSR;
            return [
                CHANNEL_MONO,
                CHANNEL_STEREO,
                FC | BC,
                TWO_ZERO_TWO,
                TWO_ZERO_TWO | LFE,
                TWO_ZERO_TWO | FC,
                TWO_ZERO_TWO | FC | LFE,
                FIVE_ONE,
            ]
            .contains(&m);
        }
        const SIDE: u32 = (1 << 9) | (1 << 10);
        const TOP_FRONT: u32 = (1 << 12) | (1 << 14);
        const TOP_BACK: u32 = (1 << 15) | (1 << 17);
        const SEVEN_ONE: u32 = FIVE_ONE | SIDE;
        const SEVEN_ONE_FOUR: u32 = SEVEN_ONE | TOP_FRONT | TOP_BACK;
        const WIDE: u32 = (1 << 24) | (1 << 25);
        const BOTTOM: u32 = (1 << 20) | (1 << 22);
        [
            CHANNEL_MONO,
            CHANNEL_STEREO,
            CHANNEL_STEREO | LFE,
            CHANNEL_STEREO | FC,
            CHANNEL_STEREO | BC,
            CHANNEL_STEREO | FC | LFE,
            CHANNEL_STEREO | TSL_TSR,
            CHANNEL_STEREO | TSL_TSR | LFE,
            CHANNEL_STEREO | TSL_TSR | FC,
            CHANNEL_STEREO | TSL_TSR | FC | LFE,
            QUAD,
            CHANNEL_STEREO | SIDE,
            CHANNEL_STEREO | FC | BC,
            QUAD | FC,
            FIVE_ONE,
            CHANNEL_STEREO | FC | LFE | SIDE,
            FIVE_ONE | TSL_TSR,
            FIVE_ONE | TOP_FRONT | TOP_BACK,
            FIVE_ONE | BC,
            SEVEN_ONE,
            SEVEN_ONE | TSL_TSR,
            SEVEN_ONE_FOUR,
            SEVEN_ONE_FOUR | WIDE,
            SEVEN_ONE_FOUR | WIDE | BOTTOM,
        ]
        .contains(&m)
    }
}

/// # Safety
/// `b` is a live builder from [`create_builder`].
unsafe fn builder<'a>(b: *mut Builder) -> &'a mut Builder {
    // SAFETY: per the contract.
    unsafe { &mut *b }
}

/// # Safety
/// `out` is writable.
unsafe extern "C" fn create_builder(out: *mut *mut Builder) -> Res {
    if out.is_null() {
        return ERROR_NULL;
    }
    // SAFETY: per the contract.
    unsafe { *out = Box::into_raw(Box::new(Builder::new())) };
    OK
}

/// # Safety
/// `b` is null or a builder from [`create_builder`], not used after.
unsafe extern "C" fn delete_builder(b: *mut Builder) -> Res {
    if b.is_null() {
        return ERROR_NULL;
    }
    // SAFETY: per the contract.
    drop(unsafe { Box::from_raw(b) });
    OK
}

/// Defines `AAudioStreamBuilder_set*(builder, value)` storing `value` in a field.
macro_rules! setters {
    ($($fn:ident($ty:ty) => $field:ident;)*) => {$(
        /// # Safety
        /// `b` is a live builder.
        unsafe extern "C" fn $fn(b: *mut Builder, value: $ty) {
            // SAFETY: per the contract.
            unsafe { builder(b) }.$field = value;
        }
    )*};
}

setters! {
    set_device_id(i32) => device;
    set_sample_rate(i32) => rate;
    set_format(i32) => format;
    set_sharing_mode(i32) => sharing;
    set_direction(i32) => direction;
    set_capacity(i32) => capacity;
    set_performance_mode(i32) => performance;
    set_usage(i32) => usage;
    set_content_type(i32) => content;
    set_spatialization(i32) => spatialization;
    set_spatialized(bool) => spatialized;
    set_input_preset(i32) => preset;
    set_capture_policy(i32) => capture_policy;
    set_session_id(i32) => session;
    set_frames_per_callback(i32) => frames_per_callback;
}

/// `setPackageName` / `setAttributionTag`: accepted; the app is the only package here.
extern "C" fn set_string(_b: *mut Builder, _value: *const c_char) {}

/// # Safety
/// `b` is a live builder.
unsafe extern "C" fn set_channel_count(b: *mut Builder, count: i32) {
    // AOSP's AAudioConvert_channelCountToMask: an index mask, or AAUDIO_CHANNEL_INVALID.
    let mask = match count {
        0 => 0,
        1..=28 => CHANNEL_BIT_INDEX | ((1u32 << count) - 1),
        _ => u32::MAX,
    };
    // SAFETY: per the contract.
    unsafe { builder(b) }.mask = mask;
}

/// # Safety
/// `b` is a live builder.
unsafe extern "C" fn set_channel_mask(b: *mut Builder, mask: u32) {
    // SAFETY: per the contract.
    unsafe { builder(b) }.mask = mask;
}

/// # Safety
/// `b` is a live builder.
unsafe extern "C" fn set_privacy_sensitive(b: *mut Builder, value: bool) {
    // SAFETY: per the contract.
    unsafe { builder(b) }.privacy = Some(value);
}

/// # Safety
/// `b` is a live builder.
unsafe extern "C" fn set_data_callback(b: *mut Builder, callback: usize, user: usize) {
    // SAFETY: per the contract.
    let b = unsafe { builder(b) };
    b.data_callback = callback;
    b.data_user = user;
}

/// # Safety
/// `b` is a live builder.
unsafe extern "C" fn set_error_callback(b: *mut Builder, callback: usize, user: usize) {
    // SAFETY: per the contract.
    let b = unsafe { builder(b) };
    b.error_callback = callback;
    b.error_user = user;
}

/// Offload only: kept nowhere, never called.
extern "C" fn set_presentation_end_callback(_b: *mut Builder, _callback: usize, _user: usize) {}

/// # Safety
/// `b` is a live builder; `out` writable.
unsafe extern "C" fn open_stream(b: *mut Builder, out: *mut *const AStream) -> Res {
    if b.is_null() || out.is_null() {
        return ERROR_NULL;
    }
    // SAFETY: per the contract.
    unsafe { *out = std::ptr::null() };
    // SAFETY: per the contract.
    let b = unsafe { builder(b) };
    let result = b.validate();
    if result != OK {
        return result;
    }
    match AStream::open(b) {
        Ok(stream) => {
            // SAFETY: per the contract.
            unsafe { *out = stream };
            OK
        }
        Err(e) => e,
    }
}

/// `AAudioStreamBuilder_setSessionId(ALLOCATE)`: a new session id from the framework's
/// counter (`NativeAudio.newSessionId`, shared with AudioTrack and MediaPlayer), else our own.
fn new_session_id() -> i32 {
    static OWN: AtomicI32 = AtomicI32::new(0x4000_0001);
    super::android::call_static_int("android/media/NativeAudio", "newSessionId")
        .unwrap_or_else(|| OWN.fetch_add(1, Ordering::Relaxed))
}

/// The `AudioManager.STREAM_*` an `AAUDIO_USAGE_*` plays on (AOSP's legacy mapping, as
/// `AudioAttributes.toLegacyStreamType`), for the PipeWire role and the volume.
fn stream_type(usage: i32) -> usize {
    match usage {
        13 => 1, // ASSISTANCE_SONIFICATION: SYSTEM
        2 => 0,  // VOICE_COMMUNICATION: VOICE_CALL
        3 => 8,  // VOICE_COMMUNICATION_SIGNALLING: DTMF
        4 => 4,  // ALARM
        6 => 2,  // NOTIFICATION_RINGTONE: RING
        5 | 7..=10 => 5,
        11 => 10, // ASSISTANCE_ACCESSIBILITY
        _ => 3,   // MUSIC
    }
}

#[cfg(test)]
mod tests {
    use std::ffi::CStr;

    use super::*;

    fn text(p: *const c_char) -> &'static str {
        // SAFETY: our static NUL-terminated strings.
        unsafe { CStr::from_ptr(p) }.to_str().unwrap()
    }

    #[test]
    fn texts_name_the_constants() {
        assert_eq!(text(result_text(ERROR_TIMEOUT)), "AAUDIO_ERROR_TIMEOUT");
        assert_eq!(text(result_text(1)), "Unrecognized");
        assert_eq!(text(state_text(4)), "AAUDIO_STREAM_STATE_STARTED");
        assert_eq!(text(state_text(13)), "AAUDIO_STREAM_STATE_DISCONNECTED");
        assert_eq!(text(state_text(99)), "Unrecognized");
    }

    #[test]
    fn validation_follows_aosp_then_the_backend() {
        let ok = Builder::new();
        assert_eq!(ok.validate(), OK);
        let with = |f: &dyn Fn(&mut Builder)| {
            let mut b = Builder::new();
            f(&mut b);
            b.validate()
        };
        assert_eq!(with(&|b| b.rate = 4000), ERROR_INVALID_RATE);
        assert_eq!(with(&|b| b.rate = 384_000), ERROR_INVALID_RATE);
        assert_eq!(with(&|b| b.format = 77), ERROR_INVALID_FORMAT);
        assert_eq!(with(&|b| b.format = 6), ERROR_ILLEGAL_ARGUMENT, "MP3");
        assert_eq!(with(&|b| b.capacity = -1), ERROR_OUT_OF_RANGE);
        assert_eq!(with(&|b| b.frames_per_callback = -5), ERROR_OUT_OF_RANGE);
        assert_eq!(with(&|b| b.performance = 13), ERROR_ILLEGAL_ARGUMENT);
        assert_eq!(with(&|b| b.usage = 15), ERROR_ILLEGAL_ARGUMENT);
        assert_eq!(with(&|b| b.preset = 8), ERROR_ILLEGAL_ARGUMENT);
        let mut b = Builder::new();
        // SAFETY: a live builder.
        unsafe { set_channel_count(&mut b, 2) };
        assert_eq!((b.channels(), b.validate()), (2, OK));
        // SAFETY: a live builder.
        unsafe { set_channel_count(&mut b, 29) };
        assert_eq!(b.validate(), ERROR_ILLEGAL_ARGUMENT);
        // SAFETY: a live builder.
        unsafe { set_channel_count(&mut b, 12) };
        assert_eq!(
            b.validate(),
            ERROR_ILLEGAL_ARGUMENT,
            "more than the backend's 8"
        );
        // 5.1 in, 7.1 out only.
        b.mask = 0x63f;
        assert_eq!((b.channels(), b.validate()), (8, OK));
        b.direction = DIRECTION_INPUT;
        assert_eq!(b.validate(), ERROR_ILLEGAL_ARGUMENT);
        b.mask = 0x3f;
        assert_eq!(b.validate(), OK);
    }

    #[test]
    fn usages_map_to_legacy_stream_types() {
        assert_eq!(stream_type(USAGE_MEDIA), 3);
        assert_eq!(stream_type(14), 3, "GAME plays as music");
        assert_eq!(stream_type(2), 0);
        assert_eq!(stream_type(10), 5);
    }

    #[test]
    fn every_ndk_symbol_resolves() {
        for name in [
            "AAudio_convertResultToText",
            "AAudio_createStreamBuilder",
            "AAudio_getPlatformMMapExclusivePolicy",
            "AAudioStreamBuilder_setChannelMask",
            "AAudioStreamBuilder_openStream",
            "AAudioStream_requestStart",
            "AAudioStream_getTimestamp",
            "AAudioStream_getHardwareFormat",
            "AAudioStream_getDeviceIds",
            "AAudioStream_setOffloadEndOfStream",
            "AAudioStream_isMMapUsed",
            "AAudioStream_release",
        ] {
            assert!(lookup(name.as_bytes()).is_some(), "{name}");
        }
        assert!(lookup(b"AAudioStream_nope").is_none());
    }
}
