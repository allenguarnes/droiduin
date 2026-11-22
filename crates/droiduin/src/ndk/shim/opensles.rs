//! `libOpenSLES`: a minimal OpenSL ES 1.0.1 for native audio, over the audio module's
//! streams (`crate::audio`): an engine, an output mix, and an audio player fed by a buffer
//! queue (`SLAndroidSimpleBufferQueueItf` / `SLBufferQueueItf`) of 16-bit or float PCM,
//! with `SLPlayItf` and `SLVolumeItf`. Everything else (recorders, URI or fd players,
//! effects, 3D, MIDI) answers `SL_RESULT_FEATURE_UNSUPPORTED`.
//!
//! OpenSL objects are interface pointers to pointers to function tables. Each interface
//! here is an [`Itf`] (its table, then its owner); a player owns a [`Stream`] like an
//! `AudioTrack` in streaming mode, and a feeder thread copies the enqueued buffers into it,
//! blocking while the ring is full, then calls the app's queue callback for each finished
//! buffer (Android calls it from its own callback thread too).
//!
//! Interface ids (`SL_IID_*`, data symbols holding a pointer to a 16-byte id) are our own
//! values, one per name Android's libOpenSLES exports, compared by content.
//!
//! Spec references: OpenSL ES 1.0.1 (Khronos), Android `SLES/OpenSLES_Android.h`,
//! frameworks/wilhelm `src/sl_iid.cpp` @ android-15.0.0_r36.

use std::{
    collections::VecDeque,
    ffi::c_void,
    ptr,
    sync::{
        Arc, Condvar, Mutex,
        atomic::{AtomicI32, AtomicU32, Ordering},
    },
    thread,
    time::Duration,
};

use crate::audio::{
    self,
    ring::ByteRing,
    stream::{Encoding, Format, Source, Stream},
};

type Res = u32;
const SUCCESS: Res = 0;
const PRECONDITIONS_VIOLATED: Res = 1;
const PARAMETER_INVALID: Res = 2;
const BUFFER_INSUFFICIENT: Res = 7;
const CONTENT_UNSUPPORTED: Res = 9;
const FEATURE_UNSUPPORTED: Res = 12;

const STATE_REALIZED: u32 = 2;
const PLAYSTATE_STOPPED: u32 = 1;
const PLAYSTATE_PAUSED: u32 = 2;
const PLAYSTATE_PLAYING: u32 = 3;

const LOCATOR_BUFFERQUEUE: u32 = 0x6;
const LOCATOR_ANDROIDSIMPLEBUFFERQUEUE: u32 = 0x8000_07BD;
const LOCATOR_OUTPUTMIX: u32 = 0x4;
const DATAFORMAT_PCM: u32 = 2;
const ANDROID_DATAFORMAT_PCM_EX: u32 = 4;
const PCM_REPRESENTATION_FLOAT: u32 = 3;
/// `AudioManager.STREAM_MUSIC`.
const STREAM_MUSIC: usize = 3;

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
        Kind::Player(p) => {
            p.play.owner = me;
            p.queue.owner = me;
            p.volume.owner = me;
        }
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

extern "C" fn realize(_itf: *const Itf, _async: u32) -> Res {
    SUCCESS
}

extern "C" fn resume(_itf: *const Itf, _async: u32) -> Res {
    SUCCESS
}

/// # Safety
/// `out` is writable.
unsafe extern "C" fn get_state(_itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = STATE_REALIZED };
    SUCCESS
}

extern "C" fn abort_async(_itf: *const Itf) {}

extern "C" fn set_priority() -> Res {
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
    if let Kind::Player(p) = &obj.kind {
        p.shutdown();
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
    create_audio_player as *const (),
    unsupported as *const (), // CreateAudioRecorder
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

/// # Safety
/// `out` is writable; `src`/`sink` valid data descriptions; ids per [`check_required`].
unsafe extern "C" fn create_audio_player(
    _engine: *const Itf,
    out: *mut *const Itf,
    src: *const Data,
    sink: *const Data,
    n: u32,
    iids: *const *const c_void,
    required: *const u32,
) -> Res {
    // SAFETY: per the contract.
    let (Some(src), Some(sink), false) = (
        unsafe { src.as_ref() },
        unsafe { sink.as_ref() },
        out.is_null(),
    ) else {
        return PARAMETER_INVALID;
    };
    if src.locator.is_null() || src.format.is_null() || sink.locator.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract: locators start with their type, buffer queues then hold
    // the buffer count.
    let (kind, buffers, sink_kind) = unsafe { (*src.locator, *src.locator.add(1), *sink.locator) };
    if kind != LOCATOR_BUFFERQUEUE && kind != LOCATOR_ANDROIDSIMPLEBUFFERQUEUE
        || sink_kind != LOCATOR_OUTPUTMIX
    {
        return CONTENT_UNSUPPORTED;
    }
    // SAFETY: per the contract.
    let format = match unsafe { pcm_format(src.format) } {
        Ok(f) => f,
        Err(e) => return e,
    };
    let have = [OBJECT, PLAY, BUFFERQUEUE, SIMPLE_BUFFERQUEUE, VOLUME];
    // SAFETY: per the contract.
    if let Err(e) = unsafe { check_required(n, iids, required, &have) } {
        return e;
    }
    let player = Player::new(format, buffers.max(1));
    let obj = new_object(Kind::Player(player));
    // SAFETY: `obj` is the object just made; its player is in its final place now.
    unsafe {
        if let Kind::Player(p) = &(*(*obj).owner).kind {
            p.start_feeder();
        }
        *out = obj;
    }
    SUCCESS
}

// ---- player ----

struct Queue {
    /// Enqueued (address, length) buffers; the front one is being written.
    buffers: VecDeque<(usize, usize)>,
    capacity: u32,
    /// Buffers finished since creation (`SLAndroidSimpleBufferQueueState.index`).
    index: u32,
    /// Bumped by `Clear`: a write in progress from before no longer counts.
    generation: u32,
    callback: Option<(usize, usize)>,
    quit: bool,
}

struct Shared {
    queue: Mutex<Queue>,
    cond: Condvar,
}

impl Shared {
    fn lock(&self) -> std::sync::MutexGuard<'_, Queue> {
        self.queue.lock().unwrap_or_else(|e| e.into_inner())
    }
}

struct Player {
    play: Itf,
    queue: Itf,
    volume: Itf,
    stream: Arc<Stream>,
    shared: Arc<Shared>,
    state: AtomicU32,
    /// Millibels, and the mute flag in bit 16.
    level: AtomicI32,
    feeder: Mutex<Option<thread::JoinHandle<()>>>,
}

impl Player {
    fn new(format: Format, buffers: u32) -> Player {
        let fb = format.frame_bytes();
        // 100 ms of ring, 10 ms quanta, as a default AudioTrack.
        let ring = (format.rate as usize / 10).max(256) * fb;
        let stream = Arc::new(Stream::new(
            audio::next_id(),
            format,
            STREAM_MUSIC,
            Source::Ring(ByteRing::new(ring)),
            format.rate / 100,
        ));
        Player {
            play: Itf::new(&PLAY_VTBL),
            queue: Itf::new(&QUEUE_VTBL),
            volume: Itf::new(&VOLUME_VTBL),
            stream,
            shared: Arc::new(Shared {
                queue: Mutex::new(Queue {
                    buffers: VecDeque::with_capacity(buffers as usize),
                    capacity: buffers,
                    index: 0,
                    generation: 0,
                    callback: None,
                    quit: false,
                }),
                cond: Condvar::new(),
            }),
            state: AtomicU32::new(PLAYSTATE_STOPPED),
            level: AtomicI32::new(0),
            feeder: Mutex::new(None),
        }
    }

    /// Starts the thread that copies buffers into the stream and calls back.
    fn start_feeder(&self) {
        let (stream, shared) = (self.stream.clone(), self.shared.clone());
        let caller = ptr::from_ref(&self.queue) as usize;
        let handle = thread::Builder::new()
            .name("OpenSLES".into())
            .spawn(move || feed(&stream, &shared, caller))
            .ok();
        *self.feeder.lock().unwrap_or_else(|e| e.into_inner()) = handle;
    }

    fn shutdown(&self) {
        self.shared.lock().quit = true;
        self.shared.cond.notify_all();
        self.stream.release();
        let feeder = self.feeder.lock().unwrap_or_else(|e| e.into_inner()).take();
        if let Some(f) = feeder
            && f.thread().id() != thread::current().id()
        {
            let _ = f.join();
        }
        audio::remove(&self.stream);
    }

    fn apply_volume(&self) {
        let v = self.level.load(Ordering::Relaxed);
        let gain = if v & 0x1_0000 != 0 {
            0.0
        } else {
            10f32.powf((v as i16) as f32 / 2000.0)
        };
        self.stream.set_volume(gain, gain);
    }
}

/// The feeder thread: writes each enqueued buffer (blocking for room), then reports it.
fn feed(stream: &Stream, shared: &Shared, caller: usize) {
    loop {
        let (addr, len, generation) = {
            let mut q = shared.lock();
            while q.buffers.is_empty() && !q.quit {
                q = shared.cond.wait(q).unwrap_or_else(|e| e.into_inner());
            }
            if q.quit {
                return;
            }
            let (a, l) = q.buffers[0];
            (a, l, q.generation)
        };
        let mut done = 0;
        while done < len {
            let base = addr + done;
            done += stream.write(len - done, true, |dst, off| {
                // SAFETY: the app keeps an enqueued buffer alive until its callback.
                let src =
                    unsafe { std::slice::from_raw_parts((base + off) as *const u8, dst.len()) };
                dst.copy_from_slice(src);
            });
            if done < len {
                // Stopped or paused with a full ring: wait for playback or a Clear.
                let q = shared.lock();
                if q.quit || q.generation != generation {
                    break;
                }
                drop(q);
                thread::sleep(Duration::from_millis(5));
            }
        }
        let callback = {
            let mut q = shared.lock();
            if q.quit {
                return;
            }
            if q.generation != generation {
                continue;
            }
            q.buffers.pop_front();
            q.index = q.index.wrapping_add(1);
            q.callback
        };
        if let Some((cb, ctx)) = callback {
            type Callback = unsafe extern "C" fn(usize, usize);
            // SAFETY: the app's slAndroidSimpleBufferQueueCallback, with its interface and
            // context.
            unsafe { std::mem::transmute::<usize, Callback>(cb)(caller, ctx) };
        }
    }
}

/// # Safety
/// `itf` is one of a live player's interfaces.
unsafe fn player<'a>(itf: *const Itf) -> &'a Player {
    // SAFETY: per the contract.
    match &unsafe { owner(itf) }.kind {
        Kind::Player(p) => p,
        _ => unreachable!("player interface on another object"),
    }
}

static PLAY_VTBL: Vtbl<12> = Vtbl([
    set_play_state as *const (),
    get_play_state as *const (),
    get_duration as *const (),
    get_position as *const (),
    set_priority as *const (), // RegisterCallback: accepted, never called
    set_priority as *const (), // SetCallbackEventsMask
    get_zero as *const (),     // GetCallbackEventsMask
    set_priority as *const (), // SetMarkerPosition
    set_priority as *const (), // ClearMarkerPosition
    get_zero as *const (),     // GetMarkerPosition
    set_priority as *const (), // SetPositionUpdatePeriod
    get_zero as *const (),     // GetPositionUpdatePeriod
]);

/// # Safety
/// `itf` is a live player's play interface.
unsafe extern "C" fn set_play_state(itf: *const Itf, state: u32) -> Res {
    // SAFETY: per the contract.
    let p = unsafe { player(itf) };
    let s = &p.stream;
    match state {
        PLAYSTATE_PLAYING => {
            if s.play() {
                audio::start(s);
            }
        }
        PLAYSTATE_PAUSED | PLAYSTATE_STOPPED => {
            s.pause();
            s.running.store(false, Ordering::SeqCst);
            audio::pause(s);
            if state == PLAYSTATE_STOPPED {
                // Stopping rewinds the position and drops what was not played yet.
                s.flush();
            }
        }
        _ => return PARAMETER_INVALID,
    }
    p.state.store(state, Ordering::SeqCst);
    SUCCESS
}

/// # Safety
/// `itf` is a live player's play interface; `out` writable.
unsafe extern "C" fn get_play_state(itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = player(itf).state.load(Ordering::SeqCst) };
    SUCCESS
}

extern "C" fn get_duration(_itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = u32::MAX }; // SL_TIME_UNKNOWN
    SUCCESS
}

/// # Safety
/// `itf` is a live player's play interface; `out` writable.
unsafe extern "C" fn get_position(itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let s = &unsafe { player(itf) }.stream;
    let frames = s.position(audio::monotonic_nanos());
    // SAFETY: per the contract.
    unsafe { *out = (frames * 1000 / u64::from(s.format.rate)) as u32 };
    SUCCESS
}

extern "C" fn get_zero(_itf: *const Itf, out: *mut u32) -> Res {
    if !out.is_null() {
        // SAFETY: a non-null out-pointer from the caller.
        unsafe { *out = 0 };
    }
    SUCCESS
}

static QUEUE_VTBL: Vtbl<4> = Vtbl([
    enqueue as *const (),
    clear as *const (),
    queue_state as *const (),
    register_callback as *const (),
]);

/// # Safety
/// `itf` is a live player's queue; `buf` holds `size` bytes until its callback.
unsafe extern "C" fn enqueue(itf: *const Itf, buf: *const c_void, size: u32) -> Res {
    if buf.is_null() || size == 0 {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let p = unsafe { player(itf) };
    let mut q = p.shared.lock();
    if q.buffers.len() as u32 >= q.capacity {
        return BUFFER_INSUFFICIENT;
    }
    q.buffers.push_back((buf as usize, size as usize));
    drop(q);
    p.shared.cond.notify_one();
    SUCCESS
}

/// # Safety
/// `itf` is a live player's queue.
unsafe extern "C" fn clear(itf: *const Itf) -> Res {
    // SAFETY: per the contract.
    let mut q = unsafe { player(itf) }.shared.lock();
    q.buffers.clear();
    q.generation = q.generation.wrapping_add(1);
    SUCCESS
}

/// # Safety
/// `itf` is a live player's queue; `out` holds `{count, index}`.
unsafe extern "C" fn queue_state(itf: *const Itf, out: *mut [u32; 2]) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let q = unsafe { player(itf) }.shared.lock();
    // SAFETY: per the contract.
    unsafe { *out = [q.buffers.len() as u32, q.index] };
    SUCCESS
}

/// # Safety
/// `itf` is a live player's queue.
unsafe extern "C" fn register_callback(itf: *const Itf, cb: usize, ctx: usize) -> Res {
    // SAFETY: per the contract.
    let p = unsafe { player(itf) };
    if p.state.load(Ordering::SeqCst) != PLAYSTATE_STOPPED {
        return PRECONDITIONS_VIOLATED;
    }
    p.shared.lock().callback = (cb != 0).then_some((cb, ctx));
    SUCCESS
}

static VOLUME_VTBL: Vtbl<9> = Vtbl([
    set_volume_level as *const (),
    get_volume_level as *const (),
    get_max_volume_level as *const (),
    set_mute as *const (),
    get_mute as *const (),
    set_priority as *const (), // EnableStereoPosition: accepted
    get_zero as *const (),     // IsEnabledStereoPosition
    set_priority as *const (), // SetStereoPosition: accepted, ignored
    get_zero as *const (),     // GetStereoPosition
]);

/// # Safety
/// `itf` is a live player's volume interface.
unsafe extern "C" fn set_volume_level(itf: *const Itf, mb: i16) -> Res {
    if mb > 0 {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let p = unsafe { player(itf) };
    let mute = p.level.load(Ordering::Relaxed) & 0x1_0000;
    p.level
        .store(mute | i32::from(mb as u16), Ordering::Relaxed);
    p.apply_volume();
    SUCCESS
}

/// # Safety
/// `itf` is a live player's volume interface; `out` writable.
unsafe extern "C" fn get_volume_level(itf: *const Itf, out: *mut i16) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = player(itf).level.load(Ordering::Relaxed) as i16 };
    SUCCESS
}

extern "C" fn get_max_volume_level(_itf: *const Itf, out: *mut i16) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: a non-null out-pointer from the caller.
    unsafe { *out = 0 };
    SUCCESS
}

/// # Safety
/// `itf` is a live player's volume interface.
unsafe extern "C" fn set_mute(itf: *const Itf, mute: u32) -> Res {
    // SAFETY: per the contract.
    let p = unsafe { player(itf) };
    let level = p.level.load(Ordering::Relaxed) & 0xffff;
    p.level.store(
        level | if mute != 0 { 0x1_0000 } else { 0 },
        Ordering::Relaxed,
    );
    p.apply_volume();
    SUCCESS
}

/// # Safety
/// `itf` is a live player's volume interface; `out` writable.
unsafe extern "C" fn get_mute(itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = (player(itf).level.load(Ordering::Relaxed) >> 16) as u32 & 1 };
    SUCCESS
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
