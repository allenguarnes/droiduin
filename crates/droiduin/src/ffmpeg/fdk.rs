//! The system's Fraunhofer FDK AAC decoder (`libfdk-aac.so.2`, loaded with `dlopen`, never
//! bundled), for the AAC streams FFmpeg's decoder can't decode: xHE-AAC (MPEG-D USAC, audio
//! object type 42). FFmpeg's USAC decoder lacks the speech coding mode (LPD: ACELP/TCX,
//! `AVERROR_PATCHWELCOME` on every frame that uses it) and SBR ratios other than 2:1, both
//! common in low-rate xHE-AAC (Instagram reels). FDK is Android's own AAC decoder
//! (`c2.android.aac.decoder`), and desktop distributions ship it for Bluetooth AAC.
//!
//! One access unit in (raw, no transport), one frame of interleaved 16-bit PCM out. Loudness
//! normalization targets -16 LUFS, Android's default for mobile devices (`aac-target-ref-level`
//! 64), since xHE-AAC always carries loudness metadata.
//!
//! API: `aacdecoder_lib.h` of fdk-aac 2.x (`INT_PCM` is 16-bit; output always interleaved).

use std::{
    ffi::{c_int, c_uint, c_void},
    sync::OnceLock,
};

use libloading::Library;

use super::codec::{Format, Received};

type Handle = *mut c_void;

/// `CStreamInfo`: only its first members, which are stable across fdk-aac 2.x.
#[repr(C)]
struct StreamInfo {
    sample_rate: c_int,
    frame_size: c_int,
    num_channels: c_int,
}

struct Api {
    open: unsafe extern "C" fn(c_int, c_uint) -> Handle,
    config_raw: unsafe extern "C" fn(Handle, *mut *mut u8, *const c_uint) -> c_int,
    fill: unsafe extern "C" fn(Handle, *mut *mut u8, *const c_uint, *mut c_uint) -> c_int,
    decode_frame: unsafe extern "C" fn(Handle, *mut i16, c_int, c_uint) -> c_int,
    stream_info: unsafe extern "C" fn(Handle) -> *const StreamInfo,
    set_param: unsafe extern "C" fn(Handle, c_int, c_int) -> c_int,
    close: unsafe extern "C" fn(Handle),
}

const TT_MP4_RAW: c_int = 0;
const AAC_DEC_OK: c_int = 0;
const AAC_DEC_NOT_ENOUGH_BITS: c_int = 0x1002;
/// Decode errors (`IS_DECODE_ERROR`): the output is valid, concealed.
const DECODE_ERRORS: std::ops::RangeInclusive<c_int> = 0x4000..=0x4fff;
const AAC_DRC_REFERENCE_LEVEL: c_int = 0x0202;
const AAC_TPDEC_CLEAR_BUFFER: c_int = 0x0603;
/// `AACDEC_INTR`: the input is discontinuous (after a flush).
const AACDEC_INTR: c_uint = 4;
/// Largest frame: 4096 samples (USAC with 4:1 SBR) of 8 channels.
const MAX_SAMPLES: usize = 4096 * 8;

fn api() -> Option<&'static Api> {
    static API: OnceLock<Option<Api>> = OnceLock::new();
    API.get_or_init(|| {
        // SAFETY: fdk-aac has no unsound initializers.
        let lib = unsafe { Library::new("libfdk-aac.so.2") }.ok()?;
        fn sym<T: Copy>(lib: &Library, name: &[u8]) -> Option<T> {
            // SAFETY: each field's type is the C prototype of the symbol of that name.
            unsafe { lib.get::<T>(name) }.ok().map(|s| *s)
        }
        let api = Api {
            open: sym(&lib, b"aacDecoder_Open\0")?,
            config_raw: sym(&lib, b"aacDecoder_ConfigRaw\0")?,
            fill: sym(&lib, b"aacDecoder_Fill\0")?,
            decode_frame: sym(&lib, b"aacDecoder_DecodeFrame\0")?,
            stream_info: sym(&lib, b"aacDecoder_GetStreamInfo\0")?,
            set_param: sym(&lib, b"aacDecoder_SetParam\0")?,
            close: sym(&lib, b"aacDecoder_Close\0")?,
        };
        // The library stays loaded for the life of the process.
        std::mem::forget(lib);
        Some(api)
    })
    .as_ref()
}

/// Whether the system has an FDK AAC decoder (which decodes xHE-AAC).
pub(crate) fn available() -> bool {
    api().is_some()
}

/// An FDK decoder fed raw access units, shaped like `codec::Decoder`.
pub(crate) struct Decoder {
    api: &'static Api,
    handle: Handle,
    /// Interleaved 16-bit PCM of the last decoded frame.
    pcm: Vec<i16>,
    /// A decoded frame waiting for `receive`/`copy`: its pts.
    pending: Option<i64>,
    /// The pending frame was announced by `receive` (held until `copy` or `release`).
    held: bool,
    /// Samples per channel, channels and rate of the pending frame.
    frame: (usize, usize, i32),
    format: Format,
    /// Output float PCM instead of 16-bit.
    float: bool,
    eos: bool,
    /// The next frame follows a flush.
    discontinuous: bool,
    warned: bool,
}

// SAFETY: the decoder is owned and used by one thread at a time (Java serializes).
unsafe impl Send for Decoder {}

impl Decoder {
    /// A decoder for AudioSpecificConfig `asc`, writing float PCM if `float`; `None` without
    /// FDK.
    pub(crate) fn new(asc: &[u8], float: bool) -> Option<Result<Self, String>> {
        let api = api()?;
        // SAFETY: plain calls on a fresh handle; ConfigRaw reads `asc` for the call only.
        let handle = unsafe { (api.open)(TT_MP4_RAW, 1) };
        if handle.is_null() {
            return Some(Err("aac (FDK): out of memory".into()));
        }
        let d = Self {
            api,
            handle,
            pcm: vec![0; MAX_SAMPLES],
            pending: None,
            held: false,
            frame: (0, 0, 0),
            format: Format::None,
            float,
            eos: false,
            discontinuous: false,
            warned: false,
        };
        let mut conf = asc.as_ptr().cast_mut();
        let len = asc.len() as c_uint;
        // SAFETY: one config buffer of `len` bytes, read during the call.
        let err = unsafe { (api.config_raw)(handle, &mut conf, &len) };
        if err != AAC_DEC_OK {
            return Some(Err(format!("aac (FDK): config error {err:#x}")));
        }
        // SAFETY: a valid parameter of an open decoder.
        unsafe { (api.set_param)(handle, AAC_DRC_REFERENCE_LEVEL, 64) };
        Some(Ok(d))
    }

    /// Decodes one access unit. `Ok(false)`: a frame is still pending; receive it first.
    pub(crate) fn queue(&mut self, data: &[u8], pts_us: i64, eos: bool) -> Result<bool, String> {
        if self.pending.is_some() {
            return Ok(false);
        }
        if !data.is_empty() {
            self.decode(data, pts_us);
        }
        self.eos |= eos;
        Ok(true)
    }

    fn decode(&mut self, data: &[u8], pts_us: i64) {
        let api = self.api;
        let mut buf = data.as_ptr().cast_mut();
        let size = data.len() as c_uint;
        let mut valid = size;
        let flags = if std::mem::take(&mut self.discontinuous) {
            AACDEC_INTR
        } else {
            0
        };
        // SAFETY: Fill copies the access unit into the decoder's own buffer; DecodeFrame
        // writes at most `pcm.len()` samples; the stream info stays valid until the next call.
        let (err, info) = unsafe {
            let err = (api.fill)(self.handle, &mut buf, &size, &mut valid);
            let err = if err == AAC_DEC_OK {
                (api.decode_frame)(
                    self.handle,
                    self.pcm.as_mut_ptr(),
                    self.pcm.len() as c_int,
                    flags,
                )
            } else {
                err
            };
            let info = (api.stream_info)(self.handle);
            let info = (!info.is_null()).then(|| {
                let i = &*info;
                (i.frame_size, i.num_channels, i.sample_rate)
            });
            (err, info)
        };
        match info {
            Some((n, ch, rate))
                if (err == AAC_DEC_OK || DECODE_ERRORS.contains(&err))
                    && n > 0
                    && ch > 0
                    && n as usize * ch as usize <= self.pcm.len() =>
            {
                self.frame = (n as usize, ch as usize, rate);
                self.pending = Some(pts_us);
            }
            _ if err == AAC_DEC_NOT_ENOUGH_BITS => {}
            _ => {
                // A damaged access unit is dropped, as Android's decoder does.
                if !std::mem::replace(&mut self.warned, true) {
                    eprintln!("W/droiduin: aac (FDK): dropping a frame: error {err:#x}");
                }
            }
        }
    }

    /// The output format of the frames seen so far.
    pub(crate) fn format(&self) -> Format {
        self.format
    }

    pub(crate) fn receive(&mut self) -> Received {
        let Some(pts_us) = self.pending else {
            return if self.eos {
                Received::End
            } else {
                Received::Again
            };
        };
        let (_, channels, rate) = self.frame;
        let format = Format::Audio {
            rate,
            channels: channels as i32,
        };
        self.held = true;
        if format != self.format {
            self.format = format;
            return Received::Format(format);
        }
        Received::Frame {
            pts_us,
            size: self.frame_size(),
        }
    }

    fn frame_size(&self) -> usize {
        let (n, channels, _) = self.frame;
        n * channels * if self.float { 4 } else { 2 }
    }

    /// Writes the held frame into `dst` (at least its size) and releases it; returns the bytes
    /// written.
    pub(crate) fn copy(&mut self, dst: &mut [u8]) -> Result<usize, String> {
        if !self.held {
            return Ok(0);
        }
        let size = self.frame_size();
        let (n, channels, _) = self.frame;
        let pcm = &self.pcm[..n * channels];
        let result = match dst.get_mut(..size) {
            None => Err(format!("output buffer too small ({} < {size})", dst.len())),
            Some(dst) if self.float => {
                for (o, &v) in dst.as_chunks_mut::<4>().0.iter_mut().zip(pcm) {
                    *o = (f32::from(v) / 32768.0).to_le_bytes();
                }
                Ok(size)
            }
            Some(dst) => {
                for (o, &v) in dst.as_chunks_mut::<2>().0.iter_mut().zip(pcm) {
                    *o = v.to_le_bytes();
                }
                Ok(size)
            }
        };
        self.release();
        result
    }

    pub(crate) fn release(&mut self) {
        self.held = false;
        self.pending = None;
    }

    pub(crate) fn flush(&mut self) {
        self.release();
        self.eos = false;
        self.discontinuous = true;
        // SAFETY: a valid parameter of an open decoder.
        unsafe { (self.api.set_param)(self.handle, AAC_TPDEC_CLEAR_BUFFER, 1) };
    }
}

impl Drop for Decoder {
    fn drop(&mut self) {
        // SAFETY: our handle, closed once.
        unsafe { (self.api.close)(self.handle) };
    }
}
