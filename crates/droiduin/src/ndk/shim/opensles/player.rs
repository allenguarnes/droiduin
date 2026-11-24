//! The audio player: a buffer queue of PCM into an output mix. It owns a [`Stream`] like an
//! `AudioTrack` in streaming mode, made at `Realize` so the Android configuration (stream
//! type, hence the PipeWire role) applies; a feeder thread copies the enqueued buffers into
//! it, blocking while the ring is full, then calls the app's queue callback for each finished
//! buffer (Android calls it from its own callback thread too).

use std::{
    ffi::c_void,
    ptr,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicI32, AtomicU32, Ordering},
    },
    thread,
    time::Duration,
};

use super::{
    ANDROIDCONFIGURATION, BUFFERQUEUE, CONTENT_UNSUPPORTED, Config, Data, Itf, Kind,
    LOCATOR_ANDROIDSIMPLEBUFFERQUEUE, LOCATOR_BUFFERQUEUE, OBJECT, PARAMETER_INVALID, PLAY, Res,
    SIMPLE_BUFFERQUEUE, SUCCESS, VOLUME, Vtbl, check_required, get_zero, new_object, owner,
    pcm_format,
    queue::{QUEUE_VTBL, Shared},
    set_priority,
};
use crate::audio::{
    self,
    ring::ByteRing,
    stream::{Format, Source, Stream},
};

const LOCATOR_OUTPUTMIX: u32 = 0x4;
const PLAYSTATE_STOPPED: u32 = 1;
const PLAYSTATE_PAUSED: u32 = 2;
const PLAYSTATE_PLAYING: u32 = 3;

pub(super) struct Player {
    pub(super) play: Itf,
    pub(super) queue: Itf,
    pub(super) volume: Itf,
    pub(super) config: Itf,
    pub(super) settings: Config,
    format: Format,
    stream: OnceLock<Arc<Stream>>,
    pub(super) shared: Arc<Shared>,
    state: AtomicU32,
    /// Millibels, and the mute flag in bit 16.
    level: AtomicI32,
    feeder: Mutex<Option<thread::JoinHandle<()>>>,
}

impl Player {
    fn new(format: Format, buffers: u32) -> Player {
        Player {
            play: Itf::new(&PLAY_VTBL),
            queue: Itf::new(&QUEUE_VTBL),
            volume: Itf::new(&VOLUME_VTBL),
            config: Itf::new(&super::CONFIG_VTBL),
            settings: Config::player(),
            format,
            stream: OnceLock::new(),
            shared: Arc::new(Shared::new(buffers)),
            state: AtomicU32::new(PLAYSTATE_STOPPED),
            level: AtomicI32::new(0),
            feeder: Mutex::new(None),
        }
    }

    pub(super) fn interfaces(&mut self) -> [&mut Itf; 4] {
        [
            &mut self.play,
            &mut self.queue,
            &mut self.volume,
            &mut self.config,
        ]
    }

    pub(super) fn stopped(&self) -> bool {
        self.state.load(Ordering::SeqCst) == PLAYSTATE_STOPPED
    }

    pub(super) fn realized(&self) -> bool {
        self.stream.get().is_some()
    }

    /// The stream, made on first use in the configured stream type (100 ms of ring, 10 ms
    /// quanta, as a default AudioTrack).
    fn stream(&self) -> &Arc<Stream> {
        self.stream.get_or_init(|| {
            let format = self.format;
            let ring = (format.rate as usize / 10).max(256) * format.frame_bytes();
            Arc::new(Stream::new(
                audio::next_id(),
                format,
                self.settings.stream_type.load(Ordering::Relaxed) as usize,
                Source::Ring(ByteRing::new(ring)),
                format.rate / 100,
            ))
        })
    }

    /// `Realize`: makes the stream and starts the thread that copies buffers into it.
    pub(super) fn realize(&self) {
        let stream = self.stream().clone();
        let mut feeder = self.feeder.lock().unwrap_or_else(|e| e.into_inner());
        if feeder.is_some() {
            return;
        }
        let shared = self.shared.clone();
        let caller = ptr::from_ref(&self.queue) as usize;
        *feeder = thread::Builder::new()
            .name("OpenSLES".into())
            .spawn(move || feed(&stream, &shared, caller))
            .ok();
    }

    pub(super) fn shutdown(&self) {
        self.shared.quit();
        if let Some(s) = self.stream.get() {
            s.release();
        }
        let feeder = self.feeder.lock().unwrap_or_else(|e| e.into_inner()).take();
        if let Some(f) = feeder
            && f.thread().id() != thread::current().id()
        {
            let _ = f.join();
        }
        if let Some(s) = self.stream.get() {
            audio::remove(s);
        }
    }

    fn apply_volume(&self) {
        let v = self.level.load(Ordering::Relaxed);
        let gain = if v & 0x1_0000 != 0 {
            0.0
        } else {
            10f32.powf((v as i16) as f32 / 2000.0)
        };
        self.stream().set_volume(gain, gain);
    }
}

/// # Safety
/// `out` is writable; `src`/`sink` valid data descriptions; ids per [`check_required`].
pub(super) unsafe extern "C" fn create_audio_player(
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
    let have = [
        OBJECT,
        PLAY,
        BUFFERQUEUE,
        SIMPLE_BUFFERQUEUE,
        VOLUME,
        ANDROIDCONFIGURATION,
    ];
    // SAFETY: per the contract.
    if let Err(e) = unsafe { check_required(n, iids, required, &have) } {
        return e;
    }
    // SAFETY: per the contract.
    unsafe { *out = new_object(Kind::Player(Player::new(format, buffers.max(1)))) };
    SUCCESS
}

/// The feeder thread: writes each enqueued buffer (blocking for room), then reports it.
fn feed(stream: &Stream, shared: &Shared, caller: usize) {
    loop {
        let (addr, len, generation) = {
            let mut q = shared.lock();
            while q.buffers.is_empty() && !q.quit {
                q = shared.wait(q);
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
        if !shared.finish(generation, caller) {
            return;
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
    p.realize();
    let s = p.stream();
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
    let s = unsafe { player(itf) }.stream();
    let frames = s.position(audio::monotonic_nanos());
    // SAFETY: per the contract.
    unsafe { *out = (frames * 1000 / u64::from(s.format.rate)) as u32 };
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
