//! `libOpenSLES`: a minimal OpenSL ES 1.0.1 for native audio, over the audio module's
//! streams and captures (`crate::audio`): an engine, an output mix, an audio player fed by a
//! buffer queue (`SLAndroidSimpleBufferQueueItf` / `SLBufferQueueItf`) of 16-bit or float PCM
//! with `SLPlayItf` and `SLVolumeItf` ([`player`]), and an audio recorder from the default
//! input device into a simple buffer queue with `SLRecordItf` ([`recorder`]). Both take
//! `SLAndroidConfigurationItf` (stream type, recording preset, performance mode). Everything
//! else (URI or fd players, effects, 3D, MIDI) answers `SL_RESULT_FEATURE_UNSUPPORTED`.
//!
//! OpenSL objects are interface pointers to pointers to function tables. Each interface
//! here is an [`Itf`] (its table, then its owner); the buffer queue ([`queue`]) is shared by
//! players and recorders.
//!
//! Interface ids (`SL_IID_*`, data symbols holding a pointer to a 16-byte id) are our own
//! values, one per name Android's libOpenSLES exports, compared by content.
//!
//! Spec references: OpenSL ES 1.0.1 (Khronos), Android `SLES/OpenSLES_Android.h` and
//! `OpenSLES_AndroidConfiguration.h`, frameworks/wilhelm `src/sl_iid.cpp` @ android-15.0.0_r36.

mod player;
mod queue;
mod recorder;

use std::{
    ffi::{CStr, c_char, c_void},
    ptr,
    sync::atomic::{AtomicU32, Ordering},
};

use crate::audio::stream::{Encoding, Format};
use player::Player;
use recorder::Recorder;

type Res = u32;
const SUCCESS: Res = 0;
const PRECONDITIONS_VIOLATED: Res = 1;
const PARAMETER_INVALID: Res = 2;
const BUFFER_INSUFFICIENT: Res = 7;
const CONTENT_UNSUPPORTED: Res = 9;
const PERMISSION_DENIED: Res = 11;
const FEATURE_UNSUPPORTED: Res = 12;

const STATE_UNREALIZED: u32 = 1;
const STATE_REALIZED: u32 = 2;

const LOCATOR_BUFFERQUEUE: u32 = 0x6;
const LOCATOR_ANDROIDSIMPLEBUFFERQUEUE: u32 = 0x8000_07BD;
const DATAFORMAT_PCM: u32 = 2;
const ANDROID_DATAFORMAT_PCM_EX: u32 = 4;
const PCM_REPRESENTATION_FLOAT: u32 = 3;
/// `AudioManager.STREAM_MUSIC` (`SL_ANDROID_STREAM_MEDIA`).
const STREAM_MUSIC: u32 = 3;
/// `SL_ANDROID_RECORDING_PRESET_GENERIC`.
const PRESET_GENERIC: u32 = 1;

// ---- interface ids ----

/// Every `SL_IID_*` Android's libOpenSLES exports.
const IID_NAMES: [&[u8]; 50] = [
    b"SL_IID_NULL",
    b"SL_IID_OBJECT",
    b"SL_IID_3DCOMMIT",
    b"SL_IID_3DDOPPLER",
    b"SL_IID_3DGROUPING",
    b"SL_IID_3DLOCATION",
    b"SL_IID_3DMACROSCOPIC",
    b"SL_IID_3DSOURCE",
    b"SL_IID_AUDIODECODERCAPABILITIES",
    b"SL_IID_AUDIOENCODER",
    b"SL_IID_AUDIOENCODERCAPABILITIES",
    b"SL_IID_AUDIOIODEVICECAPABILITIES",
    b"SL_IID_BASSBOOST",
    b"SL_IID_BUFFERQUEUE",
    b"SL_IID_DEVICEVOLUME",
    b"SL_IID_DYNAMICINTERFACEMANAGEMENT",
    b"SL_IID_DYNAMICSOURCE",
    b"SL_IID_EFFECTSEND",
    b"SL_IID_ENGINE",
    b"SL_IID_ENGINECAPABILITIES",
    b"SL_IID_ENVIRONMENTALREVERB",
    b"SL_IID_EQUALIZER",
    b"SL_IID_LED",
    b"SL_IID_METADATAEXTRACTION",
    b"SL_IID_METADATATRAVERSAL",
    b"SL_IID_MIDIMESSAGE",
    b"SL_IID_MIDIMUTESOLO",
    b"SL_IID_MIDITEMPO",
    b"SL_IID_MIDITIME",
    b"SL_IID_MUTESOLO",
    b"SL_IID_OUTPUTMIX",
    b"SL_IID_PITCH",
    b"SL_IID_PLAY",
    b"SL_IID_PLAYBACKRATE",
    b"SL_IID_PREFETCHSTATUS",
    b"SL_IID_PRESETREVERB",
    b"SL_IID_RATEPITCH",
    b"SL_IID_RECORD",
    b"SL_IID_SEEK",
    b"SL_IID_THREADSYNC",
    b"SL_IID_VIBRA",
    b"SL_IID_VIRTUALIZER",
    b"SL_IID_VISUALIZATION",
    b"SL_IID_VOLUME",
    b"SL_IID_ANDROIDEFFECT",
    b"SL_IID_ANDROIDEFFECTCAPABILITIES",
    b"SL_IID_ANDROIDEFFECTSEND",
    b"SL_IID_ANDROIDCONFIGURATION",
    b"SL_IID_ANDROIDSIMPLEBUFFERQUEUE",
    b"SL_IID_ANDROIDBUFFERQUEUESOURCE",
];

const fn iid_index(name: &[u8]) -> usize {
    let mut i = 0;
    while i < IID_NAMES.len() {
        let n = IID_NAMES[i];
        if n.len() == name.len() {
            let mut k = 0;
            while k < n.len() && n[k] == name[k] {
                k += 1;
            }
            if k == n.len() {
                return i;
            }
        }
        i += 1;
    }
    panic!("unknown interface id")
}

const ENGINE: usize = iid_index(b"SL_IID_ENGINE");
const PLAY: usize = iid_index(b"SL_IID_PLAY");
const BUFFERQUEUE: usize = iid_index(b"SL_IID_BUFFERQUEUE");
const SIMPLE_BUFFERQUEUE: usize = iid_index(b"SL_IID_ANDROIDSIMPLEBUFFERQUEUE");
const VOLUME: usize = iid_index(b"SL_IID_VOLUME");
const OBJECT: usize = iid_index(b"SL_IID_OBJECT");
const RECORD: usize = iid_index(b"SL_IID_RECORD");
const ANDROIDCONFIGURATION: usize = iid_index(b"SL_IID_ANDROIDCONFIGURATION");

/// An `SLInterfaceID_`: "DroiduinSLES" and the index.
#[repr(C)]
struct Guid([u8; 16]);

static IIDS: [Guid; IID_NAMES.len()] = {
    let mut a = [const { Guid(*b"DroiduinSLES\0\0\0\0") }; IID_NAMES.len()];
    let mut i = 0;
    while i < a.len() {
        a[i].0[15] = i as u8;
        i += 1;
    }
    a
};

/// A data symbol holding a pointer.
#[repr(transparent)]
struct Ptr(*const c_void);

// SAFETY: immutable pointers to immutable statics.
unsafe impl Sync for Ptr {}

static IID_PTRS: [Ptr; IID_NAMES.len()] = {
    let mut a = [const { Ptr(ptr::null()) }; IID_NAMES.len()];
    let mut i = 0;
    while i < a.len() {
        a[i] = Ptr((&raw const IIDS[i]).cast());
        i += 1;
    }
    a
};

/// The index of interface id `iid` (an `SLInterfaceID`), by content.
///
/// # Safety
/// `iid` is null or points to 16 readable bytes.
unsafe fn iid_of(iid: *const c_void) -> Option<usize> {
    // SAFETY: per the contract.
    let g = unsafe { iid.cast::<Guid>().as_ref() }?;
    IIDS.iter().position(|x| x.0 == g.0)
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    if name.starts_with(b"SL_IID_") {
        let i = IID_NAMES.iter().position(|n| *n == name)?;
        return Some(ptr::from_ref(&IID_PTRS[i]) as usize);
    }
    Some(match name {
        b"slCreateEngine" => create_engine as *const () as usize,
        b"slQueryNumSupportedEngineInterfaces" => query_num_engine_itfs as *const () as usize,
        b"slQuerySupportedEngineInterfaces" => query_engine_itfs as *const () as usize,
        _ => return None,
    })
}

// ---- objects and interfaces ----

/// A function table.
#[repr(transparent)]
struct Vtbl<const N: usize>([*const (); N]);

// SAFETY: tables of function pointers, never written.
unsafe impl<const N: usize> Sync for Vtbl<N> {}

/// An interface: what an `SL*Itf` points to.
#[repr(C)]
struct Itf {
    vtbl: *const c_void,
    owner: *const Object,
}

impl Itf {
    fn new<const N: usize>(vtbl: &'static Vtbl<N>) -> Itf {
        Itf {
            vtbl: ptr::from_ref(vtbl).cast(),
            owner: ptr::null(),
        }
    }
}

enum Kind {
    Engine(Itf),
    Mix,
    Player(Player),
    Recorder(Recorder),
}

/// An OpenSL object; `SLObjectItf` points to `object`.
#[repr(C)]
struct Object {
    object: Itf,
    kind: Kind,
}

/// The object behind any of its interfaces.
///
/// # Safety
/// `itf` is an interface pointer this module handed out, of a live object.
unsafe fn owner<'a>(itf: *const Itf) -> &'a Object {
    // SAFETY: per the contract.
    unsafe { &*(*itf).owner }
}

/// Boxes `kind` as an object and points every interface at it; returns its `SLObjectItf`.
fn new_object(kind: Kind) -> *const Itf {
    let obj = Box::leak(Box::new(Object {
        object: Itf::new(&OBJECT_VTBL),
        kind,
    }));
    let me = ptr::from_ref(obj);
    obj.object.owner = me;
    match &mut obj.kind {
        Kind::Engine(e) => e.owner = me,
        Kind::Mix => {}
        Kind::Player(p) => p.interfaces().into_iter().for_each(|i| i.owner = me),
        Kind::Recorder(r) => r.interfaces().into_iter().for_each(|i| i.owner = me),
    }
    &obj.object
}

extern "C" fn unsupported() -> Res {
    FEATURE_UNSUPPORTED
}

static OBJECT_VTBL: Vtbl<10> = Vtbl([
    realize as *const (),
    resume as *const (),
    get_state as *const (),
    get_interface as *const (),
    unsupported as *const (), // RegisterCallback
    abort_async as *const (),
    destroy as *const (),
    set_priority as *const (),
    unsupported as *const (),  // GetPriority
    set_priority as *const (), // SetLossOfControlInterfaces
]);

/// # Safety
/// `itf` is an object of ours.
unsafe extern "C" fn realize(itf: *const Itf, _async: u32) -> Res {
    // SAFETY: per the contract.
    match unsafe { &owner(itf).kind } {
        Kind::Player(p) => p.realize(),
        Kind::Recorder(r) => r.realize(),
        Kind::Engine(_) | Kind::Mix => {}
    }
    SUCCESS
}

extern "C" fn resume(_itf: *const Itf, _async: u32) -> Res {
    SUCCESS
}

/// # Safety
/// `itf` is an object of ours; `out` is writable.
unsafe extern "C" fn get_state(itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let realized = match unsafe { &owner(itf).kind } {
        Kind::Player(p) => p.realized(),
        Kind::Recorder(r) => r.realized(),
        Kind::Engine(_) | Kind::Mix => true,
    };
    // SAFETY: per the contract.
    unsafe {
        *out = if realized {
            STATE_REALIZED
        } else {
            STATE_UNREALIZED
        }
    };
    SUCCESS
}

extern "C" fn abort_async(_itf: *const Itf) {}

extern "C" fn set_priority() -> Res {
    SUCCESS
}

extern "C" fn get_zero(_itf: *const Itf, out: *mut u32) -> Res {
    if !out.is_null() {
        // SAFETY: a non-null out-pointer from the caller.
        unsafe { *out = 0 };
    }
    SUCCESS
}

/// # Safety
/// `itf` is an object of ours; `iid` an interface id; `out` writable.
unsafe extern "C" fn get_interface(
    itf: *const Itf,
    iid: *const c_void,
    out: *mut *const Itf,
) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let (obj, iid) = unsafe { (owner(itf), iid_of(iid)) };
    let found: Option<&Itf> = match (&obj.kind, iid) {
        (_, Some(OBJECT)) => Some(&obj.object),
        (Kind::Engine(e), Some(ENGINE)) => Some(e),
        (Kind::Player(p), Some(PLAY)) => Some(&p.play),
        (Kind::Player(p), Some(BUFFERQUEUE | SIMPLE_BUFFERQUEUE)) => Some(&p.queue),
        (Kind::Player(p), Some(VOLUME)) => Some(&p.volume),
        (Kind::Player(p), Some(ANDROIDCONFIGURATION)) => Some(&p.config),
        (Kind::Recorder(r), Some(RECORD)) => Some(&r.record),
        (Kind::Recorder(r), Some(SIMPLE_BUFFERQUEUE)) => Some(&r.queue),
        (Kind::Recorder(r), Some(ANDROIDCONFIGURATION)) => Some(&r.config),
        _ => None,
    };
    match found {
        Some(i) => {
            // SAFETY: per the contract.
            unsafe { *out = i };
            SUCCESS
        }
        None => FEATURE_UNSUPPORTED,
    }
}

/// # Safety
/// `itf` is an object of ours, not used afterwards.
unsafe extern "C" fn destroy(itf: *const Itf) {
    // SAFETY: per the contract; the object came from `new_object`'s leaked box.
    let obj = unsafe { Box::from_raw((*itf).owner.cast_mut()) };
    match &obj.kind {
        Kind::Player(p) => p.shutdown(),
        Kind::Recorder(r) => r.shutdown(),
        Kind::Engine(_) | Kind::Mix => {}
    }
    drop(obj);
}

// ---- engine ----

/// # Safety
/// `out` is writable; the rest is per OpenSL (options and ids may be null with count 0).
unsafe extern "C" fn create_engine(
    out: *mut *const Itf,
    _n_options: u32,
    _options: *const c_void,
    n: u32,
    iids: *const *const c_void,
    required: *const u32,
) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    if let Err(e) = unsafe { check_required(n, iids, required, &[ENGINE, OBJECT]) } {
        return e;
    }
    let obj = new_object(Kind::Engine(Itf::new(&ENGINE_VTBL)));
    // SAFETY: per the contract.
    unsafe { *out = obj };
    SUCCESS
}

/// Fails with `FEATURE_UNSUPPORTED` if a required interface is not in `have`.
///
/// # Safety
/// `iids` and `required` hold `n` entries (or are null).
unsafe fn check_required(
    n: u32,
    iids: *const *const c_void,
    required: *const u32,
    have: &[usize],
) -> Result<(), Res> {
    if iids.is_null() {
        return Ok(());
    }
    for i in 0..n as usize {
        // SAFETY: per the contract.
        let (iid, req) = unsafe {
            (
                iid_of(*iids.add(i)),
                !required.is_null() && *required.add(i) != 0,
            )
        };
        if req && !iid.is_some_and(|i| have.contains(&i)) {
            return Err(FEATURE_UNSUPPORTED);
        }
    }
    Ok(())
}

extern "C" fn query_num_engine_itfs(out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = 1 };
    SUCCESS
}

extern "C" fn query_engine_itfs(index: u32, out: *mut *const c_void) -> Res {
    if out.is_null() || index != 0 {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = (&raw const IIDS[ENGINE]).cast() };
    SUCCESS
}

static ENGINE_VTBL: Vtbl<15> = Vtbl([
    unsupported as *const (), // CreateLEDDevice
    unsupported as *const (), // CreateVibraDevice
    player::create_audio_player as *const (),
    recorder::create_audio_recorder as *const (),
    unsupported as *const (), // CreateMidiPlayer
    unsupported as *const (), // CreateListener
    unsupported as *const (), // Create3DGroup
    create_output_mix as *const (),
    unsupported as *const (), // CreateMetadataExtractor
    unsupported as *const (), // CreateExtensionObject
    unsupported as *const (), // QueryNumSupportedInterfaces
    unsupported as *const (), // QuerySupportedInterfaces
    query_num_extensions as *const (),
    unsupported as *const (), // QuerySupportedExtension
    is_extension_supported as *const (),
]);

/// # Safety
/// `out` is writable; ids per [`check_required`].
unsafe extern "C" fn create_output_mix(
    _engine: *const Itf,
    out: *mut *const Itf,
    n: u32,
    iids: *const *const c_void,
    required: *const u32,
) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    if let Err(e) = unsafe { check_required(n, iids, required, &[OBJECT]) } {
        return e;
    }
    // SAFETY: per the contract.
    unsafe { *out = new_object(Kind::Mix) };
    SUCCESS
}

extern "C" fn query_num_extensions(_engine: *const Itf, out: *mut u32) -> Res {
    if !out.is_null() {
        // SAFETY: a non-null out-pointer from the caller.
        unsafe { *out = 0 };
    }
    SUCCESS
}

extern "C" fn is_extension_supported(_e: *const Itf, _name: *const u8, out: *mut u32) -> Res {
    if !out.is_null() {
        // SAFETY: a non-null out-pointer from the caller.
        unsafe { *out = 0 };
    }
    SUCCESS
}

/// `SLDataSource` / `SLDataSink`.
#[repr(C)]
struct Data {
    locator: *const u32,
    format: *const u32,
}

/// The stream format of a PCM `SLDataFormat_PCM` / `SLAndroidDataFormat_PCM_EX`.
///
/// # Safety
/// `f` points to a data format (its first word is the type).
unsafe fn pcm_format(f: *const u32) -> Result<Format, Res> {
    // SAFETY: per the contract; both PCM formats start with these seven words.
    let w = |i: usize| unsafe { *f.add(i) };
    let kind = w(0);
    if kind != DATAFORMAT_PCM && kind != ANDROID_DATAFORMAT_PCM_EX {
        return Err(CONTENT_UNSUPPORTED);
    }
    let (channels, milli_hz, bits) = (w(1), w(2), w(3));
    let float = kind == ANDROID_DATAFORMAT_PCM_EX && w(7) == PCM_REPRESENTATION_FLOAT;
    let encoding = match (bits, float) {
        (16, false) => Encoding::S16,
        (32, true) => Encoding::F32,
        _ => return Err(CONTENT_UNSUPPORTED),
    };
    if !(1..=8).contains(&channels) || milli_hz < 1000 {
        return Err(PARAMETER_INVALID);
    }
    Ok(Format {
        encoding,
        channels,
        rate: milli_hz / 1000,
    })
}

// ---- Android configuration ----

/// What `SLAndroidConfigurationItf` sets on a player or recorder before `Realize`.
struct Config {
    /// `SL_ANDROID_STREAM_*` (= `AudioManager.STREAM_*`); players only.
    stream_type: AtomicU32,
    /// `SL_ANDROID_RECORDING_PRESET_*`; recorders only.
    preset: AtomicU32,
    /// `SL_ANDROID_PERFORMANCE_*`: accepted and reported back.
    performance: AtomicU32,
}

impl Config {
    fn player() -> Config {
        Config {
            stream_type: AtomicU32::new(STREAM_MUSIC),
            preset: AtomicU32::new(u32::MAX),
            performance: AtomicU32::new(0),
        }
    }

    fn recorder() -> Config {
        Config {
            stream_type: AtomicU32::new(u32::MAX),
            preset: AtomicU32::new(PRESET_GENERIC),
            performance: AtomicU32::new(0),
        }
    }

    /// The setting `key` names with its valid range, or `None` when this object has none.
    fn field(&self, key: &[u8]) -> Option<(&AtomicU32, u32)> {
        let (field, max) = match key {
            b"androidPlaybackStreamType" => (&self.stream_type, 5),
            b"androidRecordingPreset" => (&self.preset, 5),
            b"androidPerformanceMode" => (&self.performance, 3),
            _ => return None,
        };
        (field.load(Ordering::Relaxed) != u32::MAX).then_some((field, max))
    }
}

static CONFIG_VTBL: Vtbl<4> = Vtbl([
    set_configuration as *const (),
    get_configuration as *const (),
    unsupported as *const (), // AcquireJavaProxy
    unsupported as *const (), // ReleaseJavaProxy
]);

/// The configuration of a player or recorder, and whether it is realized already.
///
/// # Safety
/// `itf` is the configuration interface of a live player or recorder.
unsafe fn config<'a>(itf: *const Itf) -> (&'a Config, bool) {
    // SAFETY: per the contract.
    match unsafe { &owner(itf).kind } {
        Kind::Player(p) => (&p.settings, p.realized()),
        Kind::Recorder(r) => (&r.settings, r.realized()),
        Kind::Engine(_) | Kind::Mix => unreachable!("configuration of another object"),
    }
}

/// # Safety
/// `itf` is a live configuration interface; `key` a C string; `value` holds `size` bytes.
unsafe extern "C" fn set_configuration(
    itf: *const Itf,
    key: *const c_char,
    value: *const c_void,
    size: u32,
) -> Res {
    if key.is_null() || value.is_null() || size < 4 {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let (config, realized) = unsafe { config(itf) };
    // SAFETY: per the contract.
    let Some((field, max)) = config.field(unsafe { CStr::from_ptr(key) }.to_bytes()) else {
        return PARAMETER_INVALID;
    };
    if realized {
        return PRECONDITIONS_VIOLATED;
    }
    // SAFETY: per the contract (an SLint32 / SLuint32).
    let v = unsafe { value.cast::<u32>().read_unaligned() };
    if v > max {
        return PARAMETER_INVALID;
    }
    field.store(v, Ordering::Relaxed);
    SUCCESS
}

/// # Safety
/// `itf` is a live configuration interface; `key` a C string; `size` writable; `value` null
/// or holding `*size` bytes.
unsafe extern "C" fn get_configuration(
    itf: *const Itf,
    key: *const c_char,
    size: *mut u32,
    value: *mut c_void,
) -> Res {
    if key.is_null() || size.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let (config, _) = unsafe { config(itf) };
    // SAFETY: per the contract.
    let Some((field, _)) = config.field(unsafe { CStr::from_ptr(key) }.to_bytes()) else {
        return PARAMETER_INVALID;
    };
    // SAFETY: per the contract.
    unsafe {
        if value.is_null() {
            *size = 4;
            return SUCCESS;
        }
        if *size < 4 {
            return BUFFER_INSUFFICIENT;
        }
        *size = 4;
        value
            .cast::<u32>()
            .write_unaligned(field.load(Ordering::Relaxed));
    }
    SUCCESS
}

// ---- framework calls ----

/// `<class>.<method>()I` in the framework, from any thread; `None` without a VM or when it
/// throws.
fn call_static_int(class: &str, method: &str) -> Option<i32> {
    let vm = super::android::VM.get()?;
    let mut env = vm.attach_current_thread_permanently().ok()?;
    let r = env
        .call_static_method(class, method, "()I", &[])
        .and_then(|v| v.i());
    if r.is_err() {
        let _ = env.exception_clear();
    }
    r.ok()
}

/// Records a real microphone access for the hub (`NativeAudioRecord.accessed`).
fn record_access() {
    let Some(vm) = super::android::VM.get() else {
        return;
    };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    if env
        .call_static_method("android/media/NativeAudioRecord", "accessed", "()V", &[])
        .is_err()
    {
        let _ = env.exception_clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn interface_ids_are_distinct_data_symbols() {
        let engine = lookup(b"SL_IID_ENGINE").unwrap() as *const *const c_void;
        let play = lookup(b"SL_IID_PLAY").unwrap() as *const *const c_void;
        // SAFETY: the data symbols hold pointers to our ids.
        unsafe {
            assert_eq!(iid_of(*engine), Some(ENGINE));
            assert_eq!(iid_of(*play), Some(PLAY));
        }
        assert!(lookup(b"SL_IID_NOPE").is_none());
    }
}
