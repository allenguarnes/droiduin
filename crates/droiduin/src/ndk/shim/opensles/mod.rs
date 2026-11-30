//! `libOpenSLES` and `libOpenMAXAL`: a minimal OpenSL ES 1.0.1 for native audio, over the
//! audio module's streams and captures (`crate::audio`), and the OpenMAX AL 1.0.1 engine.
//! As in Android's implementation (frameworks/wilhelm) both libraries share one object model
//! and one engine ([`engine`]): an engine, an output mix, an audio player fed by a buffer
//! queue (`SLAndroidSimpleBufferQueueItf` / `SLBufferQueueItf`) of 16-bit or float PCM with
//! `SLPlayItf` and `SLVolumeItf` ([`player`]), and an audio recorder from the default input
//! device into a simple buffer queue with `SLRecordItf` ([`recorder`]). Both take
//! `SLAndroidConfigurationItf` (stream type, recording preset, performance mode). Everything
//! else (URI or fd players, effects, 3D, MIDI, OpenMAX AL media players) answers
//! `FEATURE_UNSUPPORTED`.
//!
//! OpenSL objects are interface pointers to pointers to function tables. Each interface
//! here is an [`Itf`] (its table, then its owner); the buffer queue ([`queue`]) is shared by
//! players and recorders. Interface ids are in [`iid`].
//!
//! Spec references: OpenSL ES 1.0.1 and OpenMAX AL 1.0.1 (Khronos), Android
//! `SLES/OpenSLES_Android.h` and `OpenSLES_AndroidConfiguration.h`, frameworks/wilhelm
//! `src/itf/IObject.cpp` @ android-15.0.0_r36.

mod engine;
mod iid;
mod player;
mod queue;
mod recorder;

use std::{
    ffi::{CStr, c_char, c_void},
    ptr,
    sync::atomic::{AtomicU32, Ordering},
};

use crate::audio::stream::{Encoding, Format};
use engine::{Engine, Mix};
use iid::{
    ANDROIDCONFIGURATION, BUFFERQUEUE, ENGINE, OBJECT, OUTPUTMIX, PLAY, RECORD, SIMPLE_BUFFERQUEUE,
    VOLUME, XA_ENGINE,
};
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

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    if name.starts_with(b"SL_IID_") || name.starts_with(b"XA_IID_") {
        return iid::symbol(name);
    }
    Some(match name {
        b"slCreateEngine" | b"xaCreateEngine" => engine::create_engine as *const () as usize,
        b"slQueryNumSupportedEngineInterfaces" | b"xaQueryNumSupportedEngineInterfaces" => {
            engine::query_num_engine_itfs as *const () as usize
        }
        b"slQuerySupportedEngineInterfaces" | b"xaQuerySupportedEngineInterfaces" => {
            engine::query_engine_itfs as *const () as usize
        }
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
    Engine(Engine),
    Mix(Mix),
    Player(Player),
    Recorder(Recorder),
}

/// An OpenSL ES or OpenMAX AL object; `SLObjectItf` / `XAObjectItf` points to `object`.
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
        Kind::Engine(e) => [&mut e.sl, &mut e.xa]
            .into_iter()
            .for_each(|i| i.owner = me),
        Kind::Mix(m) => m.itf.owner = me,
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

impl Object {
    fn realized(&self) -> bool {
        match &self.kind {
            Kind::Engine(e) => e.realized.load(Ordering::Acquire),
            Kind::Mix(m) => m.realized.load(Ordering::Acquire),
            Kind::Player(p) => p.realized(),
            Kind::Recorder(r) => r.realized(),
        }
    }
}

/// `Realize`, synchronous even when asked for asynchronously (its callback is never
/// registered). A redundant one fails, except on the engine while several creations share it.
///
/// # Safety
/// `itf` is an object of ours.
unsafe extern "C" fn realize(itf: *const Itf, _async: u32) -> Res {
    // SAFETY: per the contract.
    let obj = unsafe { owner(itf) };
    if obj.realized() {
        let shared = matches!(obj.kind, Kind::Engine(_)) && engine::shared();
        return if shared {
            SUCCESS
        } else {
            PRECONDITIONS_VIOLATED
        };
    }
    match &obj.kind {
        Kind::Engine(e) => e.realized.store(true, Ordering::Release),
        Kind::Mix(m) => m.realized.store(true, Ordering::Release),
        Kind::Player(p) => p.realize(),
        Kind::Recorder(r) => r.realize(),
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
    let realized = unsafe { owner(itf) }.realized();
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

/// `GetInterface`: as on Android, only the object and configuration interfaces before
/// `Realize`.
///
/// # Safety
/// `itf` is an object of ours; `iid` null or an interface id; `out` null or writable.
unsafe extern "C" fn get_interface(
    itf: *const Itf,
    iid: *const c_void,
    out: *mut *const Itf,
) -> Res {
    if out.is_null() || iid.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let (obj, iid) = unsafe { (owner(itf), iid::index_of(iid)) };
    let found: Option<&Itf> = match (&obj.kind, iid) {
        (_, Some(OBJECT)) => Some(&obj.object),
        (Kind::Engine(e), Some(ENGINE)) => Some(&e.sl),
        (Kind::Engine(e), Some(XA_ENGINE)) => Some(&e.xa),
        (Kind::Mix(m), Some(OUTPUTMIX)) => Some(&m.itf),
        (Kind::Player(p), Some(PLAY)) => Some(&p.play),
        (Kind::Player(p), Some(BUFFERQUEUE | SIMPLE_BUFFERQUEUE)) => Some(&p.queue),
        (Kind::Player(p), Some(VOLUME)) => Some(&p.volume),
        (Kind::Player(p), Some(ANDROIDCONFIGURATION)) => Some(&p.config),
        (Kind::Recorder(r), Some(RECORD)) => Some(&r.record),
        (Kind::Recorder(r), Some(SIMPLE_BUFFERQUEUE)) => Some(&r.queue),
        (Kind::Recorder(r), Some(ANDROIDCONFIGURATION)) => Some(&r.config),
        _ => None,
    };
    let Some(found) = found else {
        return FEATURE_UNSUPPORTED;
    };
    if !matches!(iid, Some(OBJECT | ANDROIDCONFIGURATION)) && !obj.realized() {
        return PRECONDITIONS_VIOLATED;
    }
    // SAFETY: per the contract.
    unsafe { *out = found };
    SUCCESS
}

/// # Safety
/// `itf` is an object of ours, not used afterwards.
unsafe extern "C" fn destroy(itf: *const Itf) {
    // SAFETY: per the contract.
    let shared_engine =
        matches!(unsafe { &owner(itf).kind }, Kind::Engine(_)) && !engine::release();
    if shared_engine {
        return;
    }
    // SAFETY: per the contract; the object came from `new_object`'s leaked box.
    let obj = unsafe { Box::from_raw((*itf).owner.cast_mut()) };
    match &obj.kind {
        Kind::Player(p) => p.shutdown(),
        Kind::Recorder(r) => r.shutdown(),
        Kind::Engine(_) | Kind::Mix(_) => {}
    }
    drop(obj);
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
                iid::index_of(*iids.add(i)),
                !required.is_null() && *required.add(i) != 0,
            )
        };
        if req && !iid.is_some_and(|i| have.contains(&i)) {
            return Err(FEATURE_UNSUPPORTED);
        }
    }
    Ok(())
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
        Kind::Engine(_) | Kind::Mix(_) => unreachable!("configuration of another object"),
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
