//! `AMediaMuxer_*`: muxing into a descriptor over the same FFmpeg muxer
//! (`crate::ffmpeg::mux::Muxer`) as Java's `MediaMuxer`, taking the same keys of a track's
//! format (MIME type, csd buffers, size or rate and channels, bitrate, language). No location
//! or appended-file muxing.
//!
//! Spec reference: NDK `media/NdkMediaMuxer.h`; AOSP
//! `frameworks/av/media/ndk/NdkMediaMuxer.cpp` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, c_int, c_void},
    fs::File,
    os::fd::FromRawFd,
};

use super::{
    ERROR_INVALID_OBJECT, ERROR_INVALID_OPERATION, ERROR_INVALID_PARAMETER, OK, Status,
    codec::BufferInfo,
    format::{self, Format, Value},
};
use crate::ffmpeg::mux::{Container, Muxer, TrackFormat};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AMediaMuxer_new" => new as *const () as usize,
        b"AMediaMuxer_delete" => delete as *const () as usize,
        b"AMediaMuxer_setOrientationHint" => set_orientation_hint as *const () as usize,
        b"AMediaMuxer_addTrack" => add_track as *const () as usize,
        b"AMediaMuxer_start" => start as *const () as usize,
        b"AMediaMuxer_stop" => stop as *const () as usize,
        b"AMediaMuxer_writeSampleData" => write_sample_data as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `m` is null or a live `AMediaMuxer*`, used by one thread at a time.
unsafe fn muxer<'a>(m: *mut c_void) -> Option<&'a mut Muxer> {
    // SAFETY: per the contract.
    unsafe { m.cast::<Muxer>().as_mut() }
}

/// A muxer of `OutputFormat` `format` writing to a duplicate of `fd` (open for writing);
/// null when it can't be made.
extern "C" fn new(fd: c_int, format: c_int) -> *mut c_void {
    // SAFETY: plain fcntl on the caller's descriptor.
    let flags = unsafe { libc::fcntl(fd, libc::F_GETFL) };
    if flags == -1 || flags & (libc::O_RDWR | libc::O_WRONLY) == 0 {
        return std::ptr::null_mut();
    }
    // MediaMuxer's formats only: MediaRecorder's raw files are ours, past its range.
    let Some(container) = Container::from_android(format).filter(|_| (0..=4).contains(&format))
    else {
        return std::ptr::null_mut();
    };
    // SAFETY: as above.
    let dup = unsafe { libc::fcntl(fd, libc::F_DUPFD_CLOEXEC, 0) };
    if dup < 0 {
        return std::ptr::null_mut();
    }
    // SAFETY: `dup` is a fresh descriptor owned by the File.
    match Muxer::new(unsafe { File::from_raw_fd(dup) }, container) {
        Ok(m) => Box::into_raw(Box::new(m)).cast(),
        Err(e) => {
            eprintln!("W/droiduin: AMediaMuxer: {e}");
            std::ptr::null_mut()
        }
    }
}

/// # Safety
/// `m` is null or a live `AMediaMuxer*`, not used afterwards.
unsafe extern "C" fn delete(m: *mut c_void) -> Status {
    if m.is_null() {
        return ERROR_INVALID_OBJECT;
    }
    // SAFETY: per the contract; made by `new`.
    drop(unsafe { Box::from_raw(m.cast::<Muxer>()) });
    OK
}

/// # Safety
/// As [`muxer`].
unsafe extern "C" fn set_orientation_hint(m: *mut c_void, degrees: c_int) -> Status {
    if !matches!(degrees, 0 | 90 | 180 | 270) {
        return ERROR_INVALID_PARAMETER;
    }
    // SAFETY: per the contract.
    let Some(m) = (unsafe { muxer(m) }) else {
        return ERROR_INVALID_OBJECT;
    };
    m.set_orientation(degrees);
    OK
}

/// The keys of `f` the muxer takes (as Java's `MediaMuxer.addTrack` passes them).
fn track_format(f: &Format) -> Option<TrackFormat> {
    let int = |k: &CStr| match f.get(k) {
        Some(Value::Int32(v)) => *v,
        _ => 0,
    };
    let string = |k: &CStr| match f.get(k) {
        Some(Value::Str(s)) => Some(s.to_string_lossy().into_owned()),
        _ => None,
    };
    let mut csd = Vec::new();
    for i in 0.. {
        let key = std::ffi::CString::new(format!("csd-{i}")).ok()?;
        match f.get(&key) {
            Some(Value::Buffer(b)) => csd.push(b.clone()),
            _ => break,
        }
    }
    Some(TrackFormat {
        mime: string(c"mime")?,
        csd,
        width: int(c"width"),
        height: int(c"height"),
        rate: int(c"sample-rate"),
        channels: int(c"channel-count"),
        bitrate: int(c"bitrate").into(),
        language: string(c"language"),
    })
}

/// The new track's index, or a negative status.
///
/// # Safety
/// As [`muxer`]; `f` is null or a live `AMediaFormat*`.
unsafe extern "C" fn add_track(m: *mut c_void, f: *const c_void) -> isize {
    // SAFETY: per the contract.
    let (Some(m), Some(f)) = (unsafe { muxer(m) }, unsafe { format::format(f.cast_mut()) }) else {
        return ERROR_INVALID_OBJECT as isize;
    };
    let Some(track) = track_format(f) else {
        return ERROR_INVALID_PARAMETER as isize;
    };
    match m.add_track(&track) {
        Ok(i) => i as isize,
        Err(e) => {
            eprintln!("W/droiduin: AMediaMuxer: {e}");
            ERROR_INVALID_OPERATION as isize
        }
    }
}

/// `r` as a status, logging an error.
fn status(r: Result<(), String>) -> Status {
    match r {
        Ok(()) => OK,
        Err(e) => {
            eprintln!("W/droiduin: AMediaMuxer: {e}");
            ERROR_INVALID_OPERATION
        }
    }
}

/// # Safety
/// As [`muxer`].
unsafe extern "C" fn start(m: *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { muxer(m) }.map_or(ERROR_INVALID_OBJECT, |m| status(m.start()))
}

/// # Safety
/// As [`muxer`].
unsafe extern "C" fn stop(m: *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { muxer(m) }.map_or(ERROR_INVALID_OBJECT, |m| status(m.stop()))
}

/// Writes `info.size` bytes at `data + info.offset` as a sample of track `t`.
///
/// # Safety
/// As [`muxer`]; `info` is null or valid, and `data` holds `offset + size` bytes.
unsafe extern "C" fn write_sample_data(
    m: *mut c_void,
    t: usize,
    data: *const u8,
    info: *const BufferInfo,
) -> Status {
    // SAFETY: per the contract.
    let (Some(m), Some(info)) = (unsafe { muxer(m) }, unsafe { info.as_ref() }) else {
        return ERROR_INVALID_OBJECT;
    };
    if data.is_null() || info.offset < 0 || info.size < 0 {
        return ERROR_INVALID_PARAMETER;
    }
    // SAFETY: per the contract.
    let sample =
        unsafe { std::slice::from_raw_parts(data.add(info.offset as usize), info.size as usize) };
    status(m.write(t, sample, info.presentation_time_us, info.flags as i32))
}
