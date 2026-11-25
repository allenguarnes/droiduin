//! The audio recorder: the default audio input device into an Android simple buffer queue of
//! 16-bit or float PCM, with `SLRecordItf` and `SLAndroidConfigurationItf` (recording preset).
//!
//! It records through a [`Capture`] like `AudioRecord`, with the same permission semantics
//! (asked of the framework, `NativeAudioRecord.access`): Allow records the real default
//! source, Allow privately records silence paced in real time without opening a device, and
//! no grant fails `CreateAudioRecorder` with `SL_RESULT_PERMISSION_DENIED`. The capture is
//! made at `Realize`, so the voice communication preset gives the PipeWire stream the
//! Communication role. A filler thread reads the capture straight into the front enqueued
//! buffer (no copy in between, nothing allocated per buffer) and calls the app's queue
//! callback when it is full.

use std::{
    ffi::c_void,
    ptr,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicU32, Ordering},
    },
    thread,
};

use super::{
    ANDROIDCONFIGURATION, CONTENT_UNSUPPORTED, Config, Data, Itf, Kind,
    LOCATOR_ANDROIDSIMPLEBUFFERQUEUE, OBJECT, PARAMETER_INVALID, PERMISSION_DENIED, RECORD, Res,
    SIMPLE_BUFFERQUEUE, SUCCESS, Vtbl, check_required, get_zero, new_object, owner, pcm_format,
    queue::{QUEUE_VTBL, Shared},
    set_priority,
};
use crate::audio::{self, capture::Capture, stream::Format};

const LOCATOR_IODEVICE: u32 = 0x3;
const IODEVICE_AUDIOINPUT: u32 = 1;
const RECORDSTATE_STOPPED: u32 = 1;
const RECORDSTATE_PAUSED: u32 = 2;
const RECORDSTATE_RECORDING: u32 = 3;
/// The `MediaRecorder.AudioSource` of an `SL_ANDROID_RECORDING_PRESET_*` (as AOSP's OpenSL ES).
fn source(preset: u32) -> i32 {
    match preset {
        2 => 5, // CAMCORDER
        3 => 6, // VOICE_RECOGNITION
        4 => 7, // VOICE_COMMUNICATION
        5 => 9, // UNPROCESSED
        _ => 1, // GENERIC, NONE: MIC
    }
}

/// What the app may record (`NativeAudioRecord.access`).
#[derive(Clone, Copy, PartialEq)]
enum Access {
    Denied,
    Private,
    Allowed,
}

pub(super) struct Recorder {
    pub(super) record: Itf,
    pub(super) queue: Itf,
    pub(super) config: Itf,
    pub(super) settings: Config,
    format: Format,
    /// The real microphone (Allow); otherwise silence.
    real: bool,
    capture: OnceLock<Arc<Capture>>,
    pub(super) shared: Arc<Shared>,
    state: AtomicU32,
    /// Held by the filler while it reads, and by `SetRecordState(RECORDING)` while it
    /// restarts the capture: the capture's ring has one consumer at a time.
    reading: Arc<Mutex<()>>,
    filler: Mutex<Option<thread::JoinHandle<()>>>,
}

impl Recorder {
    fn new(format: Format, buffers: u32, real: bool) -> Recorder {
        Recorder {
            record: Itf::new(&RECORD_VTBL),
            queue: Itf::new(&QUEUE_VTBL),
            config: Itf::new(&super::CONFIG_VTBL),
            settings: Config::recorder(),
            format,
            real,
            capture: OnceLock::new(),
            shared: Arc::new(Shared::new(buffers)),
            state: AtomicU32::new(RECORDSTATE_STOPPED),
            reading: Arc::new(Mutex::new(())),
            filler: Mutex::new(None),
        }
    }

    pub(super) fn interfaces(&mut self) -> [&mut Itf; 3] {
        [&mut self.record, &mut self.queue, &mut self.config]
    }

    pub(super) fn stopped(&self) -> bool {
        self.state.load(Ordering::SeqCst) == RECORDSTATE_STOPPED
    }

    pub(super) fn realized(&self) -> bool {
        self.capture.get().is_some()
    }

    /// The capture, made on first use with the configured preset: 200 ms of ring, 10 ms
    /// quanta.
    fn capture(&self) -> &Arc<Capture> {
        self.capture.get_or_init(|| {
            let f = self.format;
            let preset = self.settings.preset.load(Ordering::Relaxed);
            // Only an app allowed to record ever connects to PipeWire for it.
            let live = self.real && audio::can_capture();
            Arc::new(Capture::new(
                audio::next_id(),
                f,
                (f.rate as usize / 5).max(256) * f.frame_bytes(),
                (f.rate / 100).max(1),
                live,
                source(preset),
            ))
        })
    }

    /// `Realize`: makes the capture and starts the thread that fills the queue from it.
    pub(super) fn realize(&self) {
        let capture = self.capture().clone();
        let mut filler = self.filler.lock().unwrap_or_else(|e| e.into_inner());
        if filler.is_some() {
            return;
        }
        let shared = self.shared.clone();
        let reading = self.reading.clone();
        let caller = ptr::from_ref(&self.queue) as usize;
        *filler = thread::Builder::new()
            .name("OpenSLESRecord".into())
            .spawn(move || fill(&capture, &shared, &reading, caller))
            .ok();
    }

    fn set_state(&self, state: u32) {
        self.realize();
        let capture = self.capture();
        let was = self.state.swap(state, Ordering::SeqCst);
        if state == RECORDSTATE_RECORDING {
            if was != RECORDSTATE_RECORDING {
                let _lock = self.reading.lock().unwrap_or_else(|e| e.into_inner());
                if capture.start() {
                    audio::start_capture(capture);
                    super::record_access();
                }
            }
        } else if was == RECORDSTATE_RECORDING {
            capture.stop();
            if capture.live {
                audio::stop_capture(capture);
            }
        }
        // Taking the lock orders the change before a filler's check-then-wait.
        drop(self.shared.lock());
        self.shared.cond.notify_all();
    }

    pub(super) fn shutdown(&self) {
        self.state.store(RECORDSTATE_STOPPED, Ordering::SeqCst);
        self.shared.quit();
        if let Some(c) = self.capture.get() {
            c.release();
        }
        let filler = self.filler.lock().unwrap_or_else(|e| e.into_inner()).take();
        if let Some(f) = filler
            && f.thread().id() != thread::current().id()
        {
            let _ = f.join();
        }
        if let Some(c) = self.capture.get()
            && c.live
        {
            audio::remove_capture(c);
        }
    }
}

/// The filler thread: while recording, reads the capture into the front buffer and reports
/// each full one. A stop or pause keeps a partly filled buffer for the next recording; a
/// `Clear` drops it.
fn fill(capture: &Capture, shared: &Shared, reading: &Mutex<()>, caller: usize) {
    // (generation, address, bytes filled) of the front buffer.
    let mut front = (0, 0, 0);
    loop {
        let (addr, len, generation) = {
            let mut q = shared.lock();
            while !q.quit && (q.buffers.is_empty() || capture.state() != audio::capture::RECORDING)
            {
                q = shared.wait(q);
            }
            if q.quit {
                return;
            }
            let (a, l) = q.buffers[0];
            (a, l, q.generation)
        };
        if (front.0, front.1) != (generation, addr) {
            front = (generation, addr, 0);
        }
        let n = {
            let _lock = reading.lock().unwrap_or_else(|e| e.into_inner());
            let start = addr + front.2;
            capture.read(len - front.2, true, |src, off| {
                // SAFETY: the app keeps an enqueued buffer alive until its callback, and
                // `off + src.len()` stays within the `len - front.2` bytes left of it.
                let dst =
                    unsafe { std::slice::from_raw_parts_mut((start + off) as *mut u8, src.len()) };
                dst.copy_from_slice(src);
            })
        };
        front.2 += n;
        // Whole frames only: a buffer that is not a frame multiple completes at its last
        // whole frame.
        if len - front.2 < capture.format.frame_bytes() {
            front = (0, 0, 0);
            if !shared.finish(generation, caller) {
                return;
            }
        }
    }
}

/// The app's microphone answer, asked of the framework (`NativeAudioRecord.access`); without
/// the framework (no VM), silence, as `AudioRecord` without an app context.
fn access() -> Access {
    match super::call_static_int("android/media/NativeAudioRecord", "access") {
        Some(0) => Access::Denied,
        Some(2) => Access::Allowed,
        _ => Access::Private,
    }
}

/// # Safety
/// `out` is writable; `src`/`sink` valid data descriptions; ids per [`check_required`].
pub(super) unsafe extern "C" fn create_audio_recorder(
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
    if src.locator.is_null() || sink.locator.is_null() || sink.format.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract: an I/O device locator is {type, device type, id, device};
    // a buffer queue locator {type, count}.
    let (kind, device, sink_kind, buffers) = unsafe {
        (
            *src.locator,
            *src.locator.add(1),
            *sink.locator,
            *sink.locator.add(1),
        )
    };
    if kind != LOCATOR_IODEVICE || device != IODEVICE_AUDIOINPUT {
        return PARAMETER_INVALID;
    }
    if sink_kind != LOCATOR_ANDROIDSIMPLEBUFFERQUEUE {
        return CONTENT_UNSUPPORTED;
    }
    // SAFETY: per the contract.
    let format = match unsafe { pcm_format(sink.format) } {
        Ok(f) if f.channels <= 2 => f,
        Ok(_) => return CONTENT_UNSUPPORTED,
        Err(e) => return e,
    };
    let have = [OBJECT, RECORD, SIMPLE_BUFFERQUEUE, ANDROIDCONFIGURATION];
    // SAFETY: per the contract.
    if let Err(e) = unsafe { check_required(n, iids, required, &have) } {
        return e;
    }
    let access = access();
    if access == Access::Denied {
        eprintln!("E/libOpenSLES: CreateAudioRecorder: RECORD_AUDIO not granted");
        return PERMISSION_DENIED;
    }
    let recorder = Recorder::new(format, buffers.max(1), access == Access::Allowed);
    // SAFETY: per the contract.
    unsafe { *out = new_object(Kind::Recorder(recorder)) };
    SUCCESS
}

/// # Safety
/// `itf` is one of a live recorder's interfaces.
unsafe fn recorder<'a>(itf: *const Itf) -> &'a Recorder {
    // SAFETY: per the contract.
    match &unsafe { owner(itf) }.kind {
        Kind::Recorder(r) => r,
        _ => unreachable!("recorder interface on another object"),
    }
}

static RECORD_VTBL: Vtbl<12> = Vtbl([
    set_record_state as *const (),
    get_record_state as *const (),
    set_priority as *const (), // SetDurationLimit: accepted, ignored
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
/// `itf` is a live recorder's record interface.
unsafe extern "C" fn set_record_state(itf: *const Itf, state: u32) -> Res {
    if !matches!(
        state,
        RECORDSTATE_STOPPED | RECORDSTATE_PAUSED | RECORDSTATE_RECORDING
    ) {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { recorder(itf) }.set_state(state);
    SUCCESS
}

/// # Safety
/// `itf` is a live recorder's record interface; `out` writable.
unsafe extern "C" fn get_record_state(itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    unsafe { *out = recorder(itf).state.load(Ordering::SeqCst) };
    SUCCESS
}

/// Milliseconds recorded since recording started.
///
/// # Safety
/// `itf` is a live recorder's record interface; `out` writable.
unsafe extern "C" fn get_position(itf: *const Itf, out: *mut u32) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let r = unsafe { recorder(itf) };
    let ms = r
        .capture
        .get()
        .and_then(|c| c.timestamp())
        .map_or(0, |(frames, _)| frames * 1000 / u64::from(r.format.rate));
    // SAFETY: per the contract.
    unsafe { *out = ms as u32 };
    SUCCESS
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_paused_recorder_keeps_its_partly_filled_buffer() {
        let format = Format {
            encoding: crate::audio::stream::Encoding::S16,
            channels: 1,
            rate: 8000,
        };
        let r = Recorder::new(format, 2, false);
        r.realize();
        let mut buf = [0x55u8; 1600]; // 100 ms
        {
            let mut q = r.shared.lock();
            q.buffers.push_back((buf.as_mut_ptr() as usize, buf.len()));
        }
        r.set_state(RECORDSTATE_RECORDING);
        thread::sleep(std::time::Duration::from_millis(40));
        r.set_state(RECORDSTATE_PAUSED);
        thread::sleep(std::time::Duration::from_millis(30));
        assert_eq!(r.shared.lock().buffers.len(), 1, "not full yet");
        r.set_state(RECORDSTATE_RECORDING);
        let t = std::time::Instant::now();
        while !r.shared.lock().buffers.is_empty() {
            assert!(t.elapsed().as_millis() < 1000, "never filled");
            thread::sleep(std::time::Duration::from_millis(5));
        }
        // Silence, paced: about 100 ms of recording in total.
        assert!(buf.iter().all(|&b| b == 0));
        r.shutdown();
    }
}
