//! `AMediaExtractor_*`: demuxing a file or descriptor over the same FFmpeg demuxer
//! (`crate::ffmpeg::format::Demuxer`) as Java's `MediaExtractor`, with samples in Android's
//! framing and track formats with its keys. Remote locations (HTTP) are not opened here
//! (`AMEDIA_ERROR_UNSUPPORTED`), nor custom data sources, DRM or the file format.
//!
//! Spec reference: NDK `media/NdkMediaExtractor.h`; AOSP
//! `frameworks/av/media/ndk/NdkMediaExtractor.cpp` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, CString, c_char, c_int, c_void},
    fs::File,
    os::fd::FromRawFd,
};

use super::{
    ERROR_INVALID_OBJECT, ERROR_INVALID_PARAMETER, ERROR_UNSUPPORTED, OK, Status,
    format::{Format, Value},
};
use crate::{
    audio::decode::{FileWindow, Media},
    ffmpeg::format::{Demuxer, Seek},
};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AMediaExtractor_new" => new as *const () as usize,
        b"AMediaExtractor_delete" => delete as *const () as usize,
        b"AMediaExtractor_setDataSourceFd" => set_data_source_fd as *const () as usize,
        b"AMediaExtractor_setDataSource" => set_data_source as *const () as usize,
        b"AMediaExtractor_getTrackCount" => track_count as *const () as usize,
        b"AMediaExtractor_getTrackFormat" => track_format as *const () as usize,
        b"AMediaExtractor_selectTrack" => select_track as *const () as usize,
        b"AMediaExtractor_unselectTrack" => unselect_track as *const () as usize,
        b"AMediaExtractor_readSampleData" => read_sample_data as *const () as usize,
        b"AMediaExtractor_getSampleFlags" => sample_flags as *const () as usize,
        b"AMediaExtractor_getSampleTrackIndex" => sample_track as *const () as usize,
        b"AMediaExtractor_getSampleTime" => sample_time as *const () as usize,
        b"AMediaExtractor_getSampleSize" => sample_size as *const () as usize,
        b"AMediaExtractor_advance" => advance as *const () as usize,
        b"AMediaExtractor_seekTo" => seek_to as *const () as usize,
        _ => return None,
    })
}

/// An `AMediaExtractor*`: its demuxer once a source is set.
#[derive(Default)]
struct Extractor {
    demuxer: Option<Demuxer>,
}

/// The demuxer of a live `AMediaExtractor*` with a source.
///
/// # Safety
/// `e` is null or a live `AMediaExtractor*`, used by one thread at a time (as the NDK
/// requires).
unsafe fn demuxer<'a>(e: *mut c_void) -> Option<&'a mut Demuxer> {
    // SAFETY: per the contract.
    unsafe { e.cast::<Extractor>().as_mut() }?.demuxer.as_mut()
}

extern "C" fn new() -> *mut c_void {
    Box::into_raw(Box::<Extractor>::default()).cast()
}

/// # Safety
/// `e` is null or a live `AMediaExtractor*`, not used afterwards.
unsafe extern "C" fn delete(e: *mut c_void) -> Status {
    if e.is_null() {
        return ERROR_INVALID_OBJECT;
    }
    // SAFETY: per the contract; made by `new`.
    drop(unsafe { Box::from_raw(e.cast::<Extractor>()) });
    OK
}

/// Opens `file`'s window as `e`'s source, replacing any earlier one.
///
/// # Safety
/// As [`demuxer`].
unsafe fn open(e: *mut c_void, file: File, offset: i64, length: i64) -> Status {
    // SAFETY: per the contract.
    let Some(e) = (unsafe { e.cast::<Extractor>().as_mut() }) else {
        return ERROR_INVALID_OBJECT;
    };
    let len = (length >= 0).then_some(length as u64);
    let media = match FileWindow::new(file, offset.max(0) as u64, len) {
        Ok(w) => Box::new(w) as Box<dyn Media>,
        Err(_) => return ERROR_INVALID_PARAMETER,
    };
    match Demuxer::open(media, true) {
        Ok(d) => {
            e.demuxer = Some(d);
            OK
        }
        Err(err) => {
            eprintln!("W/droiduin: AMediaExtractor: {err}");
            ERROR_UNSUPPORTED
        }
    }
}

/// # Safety
/// As [`demuxer`]; `fd` is the caller's (duplicated: the caller may close it).
unsafe extern "C" fn set_data_source_fd(
    e: *mut c_void,
    fd: c_int,
    offset: i64,
    length: i64,
) -> Status {
    // SAFETY: plain fcntl on the caller's descriptor.
    let dup = unsafe { libc::fcntl(fd, libc::F_DUPFD_CLOEXEC, 0) };
    if dup < 0 {
        return ERROR_INVALID_PARAMETER;
    }
    // SAFETY: `dup` is a fresh descriptor owned by the File; `e` per the contract.
    unsafe { open(e, File::from_raw_fd(dup), offset, length) }
}

/// A local path or `file://` URI; remote locations are unsupported.
///
/// # Safety
/// As [`demuxer`]; `location` is null or NUL-terminated.
unsafe extern "C" fn set_data_source(e: *mut c_void, location: *const c_char) -> Status {
    if location.is_null() {
        return ERROR_INVALID_PARAMETER;
    }
    // SAFETY: per the contract.
    let location = unsafe { CStr::from_ptr(location) }.to_string_lossy();
    let path = location.strip_prefix("file://").unwrap_or(&location);
    if path.contains("://") {
        return ERROR_UNSUPPORTED;
    }
    match File::open(path) {
        // SAFETY: per the contract.
        Ok(file) => unsafe { open(e, file, 0, -1) },
        Err(_) => ERROR_INVALID_PARAMETER,
    }
}

/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn track_count(e: *mut c_void) -> usize {
    // SAFETY: per the contract.
    unsafe { demuxer(e) }.map_or(0, |d| d.tracks.len())
}

/// Track `t`'s format (the caller deletes it), with the keys Java's `getTrackFormat` sets;
/// null for a bad index.
///
/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn track_format(e: *mut c_void, t: usize) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(track) = unsafe { demuxer(e) }.and_then(|d| d.tracks.get(t)) else {
        return std::ptr::null_mut();
    };
    let mut f = Format::default();
    let mut int = |k: &CStr, v: i32| f.set(k, Value::Int32(v));
    if track.video {
        int(c"width", track.width);
        int(c"height", track.height);
        if track.fps_milli > 0 {
            int(c"frame-rate", ((track.fps_milli + 500) / 1000) as i32);
        }
        let keys = [c"color-standard", c"color-range", c"color-transfer"];
        for (k, &v) in keys.into_iter().zip(&track.color).filter(|(_, v)| **v != 0) {
            int(k, v);
        }
    } else {
        int(c"sample-rate", track.rate);
        int(c"channel-count", track.channels);
    }
    if track.profile != 0 {
        int(c"profile", track.profile);
        if track.level != 0 {
            int(c"level", track.level);
        }
    }
    if track.bitrate > 0 {
        int(c"bitrate", track.bitrate.min(i32::MAX.into()) as i32);
    }
    if let Some(us) = track.duration_us {
        f.set(c"durationUs", Value::Int64(us));
    }
    let string = |s: &str| CString::new(s).ok().map(Value::Str);
    if let Some(v) = string(&track.mime) {
        f.set(c"mime", v);
    }
    if let Some(v) = track.language.as_deref().and_then(string) {
        f.set(c"language", v);
    }
    for (i, csd) in track.csd.iter().enumerate() {
        let key = CString::new(format!("csd-{i}")).unwrap_or_default();
        f.set(&key, Value::Buffer(csd.clone()));
    }
    Box::into_raw(Box::new(f)).cast()
}

/// # Safety
/// As [`demuxer`].
unsafe fn select(e: *mut c_void, t: usize, on: bool) -> Status {
    // SAFETY: per the contract.
    match unsafe { demuxer(e) } {
        Some(d) if t < d.tracks.len() => {
            d.select(t, on);
            OK
        }
        Some(_) => ERROR_INVALID_PARAMETER,
        None => ERROR_INVALID_OBJECT,
    }
}

/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn select_track(e: *mut c_void, t: usize) -> Status {
    // SAFETY: per the contract.
    unsafe { select(e, t, true) }
}

/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn unselect_track(e: *mut c_void, t: usize) -> Status {
    // SAFETY: per the contract.
    unsafe { select(e, t, false) }
}

/// The current sample of a selected track, with its demuxer.
///
/// # Safety
/// As [`demuxer`].
unsafe fn current<'a>(e: *mut c_void) -> Option<(&'a mut Demuxer, crate::ffmpeg::format::Sample)> {
    // SAFETY: per the contract.
    let d = unsafe { demuxer(e) }?;
    match d.sample() {
        Ok(Some(s)) => Some((d, s)),
        Ok(None) => None,
        Err(err) => {
            eprintln!("W/droiduin: AMediaExtractor: {err}");
            None
        }
    }
}

/// Copies the current sample into `buffer`: its size, or -1 (none, or larger than
/// `capacity`).
///
/// # Safety
/// As [`demuxer`]; `buffer` has `capacity` writable bytes.
unsafe extern "C" fn read_sample_data(e: *mut c_void, buffer: *mut u8, capacity: usize) -> isize {
    // SAFETY: per the contract.
    let Some((d, _)) = (unsafe { current(e) }) else {
        return -1;
    };
    let data = d.data();
    if data.len() > capacity || buffer.is_null() {
        return -1;
    }
    // SAFETY: per the contract; `data` fits.
    unsafe { buffer.copy_from_nonoverlapping(data.as_ptr(), data.len()) };
    data.len() as isize
}

/// `AMEDIAEXTRACTOR_SAMPLE_FLAG_SYNC` for a key frame; -1 without a sample.
///
/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn sample_flags(e: *mut c_void) -> u32 {
    // SAFETY: per the contract.
    unsafe { current(e) }.map_or(u32::MAX, |(_, s)| u32::from(s.key))
}

/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn sample_track(e: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    unsafe { current(e) }.map_or(-1, |(_, s)| s.track as c_int)
}

/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn sample_time(e: *mut c_void) -> i64 {
    // SAFETY: per the contract.
    unsafe { current(e) }.map_or(-1, |(_, s)| s.time_us)
}

/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn sample_size(e: *mut c_void) -> isize {
    // SAFETY: per the contract.
    unsafe { current(e) }.map_or(-1, |(d, _)| d.data().len() as isize)
}

/// Moves past the current sample (reading it first if nothing has); whether another follows.
///
/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn advance(e: *mut c_void) -> bool {
    // SAFETY: per the contract.
    let Some((d, _)) = (unsafe { current(e) }) else {
        return false;
    };
    d.advance().unwrap_or_else(|err| {
        eprintln!("W/droiduin: AMediaExtractor: {err}");
        false
    })
}

/// Seeks by `SeekMode` (0 previous sync, 1 next sync, 2 closest sync).
///
/// # Safety
/// As [`demuxer`].
unsafe extern "C" fn seek_to(e: *mut c_void, us: i64, mode: c_int) -> Status {
    let mode = match mode {
        0 => Seek::Previous,
        1 => Seek::Next,
        2 => Seek::Closest,
        _ => return ERROR_INVALID_PARAMETER,
    };
    // SAFETY: per the contract.
    match unsafe { demuxer(e) } {
        Some(d) => {
            d.seek(us, mode);
            OK
        }
        None => ERROR_INVALID_OBJECT,
    }
}
