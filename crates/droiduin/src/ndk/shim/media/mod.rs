//! libmediandk: `AMediaFormat_*` ([`format`]: a typed key/value map, kept natively),
//! `AMediaCodec_*` ([`codec`]: over the framework's `android.media.MediaCodec` through JNI,
//! so the same FFmpeg codecs, buffers and states as from Java), and `AMediaExtractor_*` /
//! `AMediaMuxer_*` ([`extractor`], [`muxer`]: straight over the FFmpeg demuxer and muxer
//! Java's `MediaExtractor` and `MediaMuxer` use, no JNI). Crypto is not provided, and the
//! image reader refuses to be made ([`image_reader`]).
//!
//! Spec reference: NDK `media/NdkMediaError.h` @ android-15.0.0_r36.

mod codec;
mod extractor;
mod format;
mod image_reader;
mod muxer;

/// `media_status_t`.
type Status = i32;
const OK: Status = 0;
const ERROR_UNKNOWN: Status = -10000;
const ERROR_UNSUPPORTED: Status = -10002;
const ERROR_INVALID_OBJECT: Status = -10003;
const ERROR_INVALID_PARAMETER: Status = -10004;
const ERROR_INVALID_OPERATION: Status = -10005;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    format::lookup(name)
        .or_else(|| codec::lookup(name))
        .or_else(|| extractor::lookup(name))
        .or_else(|| muxer::lookup(name))
        .or_else(|| image_reader::lookup(name))
}

/// Binds the natives of the framework class async codec callbacks come from.
pub(super) fn register(env: &mut jni::JNIEnv) -> jni::errors::Result<()> {
    codec::register(env)
}

#[cfg(test)]
mod tests {
    use std::ffi::{c_char, c_int, c_void};

    use super::codec::BufferInfo;

    /// An NDK function by name, as an app binds it.
    macro_rules! ndk {
        ($name:literal: $($ty:tt)*) => {
            // SAFETY: the shim's function of that name, with the NDK's signature.
            unsafe {
                std::mem::transmute::<usize, unsafe extern "C" fn $($ty)*>(
                    super::lookup($name).unwrap(),
                )
            }
        };
    }

    #[test]
    fn muxer_output_reads_back_through_the_extractor() {
        if crate::ffmpeg::api::api().is_none() {
            eprintln!("skipped: no system FFmpeg");
            return;
        }
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/ndk-fixtures/media-roundtrip.mp4");
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        let file = std::fs::File::create(&path).unwrap();
        let fd = std::os::fd::AsRawFd::as_raw_fd(&file);
        let format_new = ndk!(b"AMediaFormat_new": () -> *mut c_void);
        let set_string =
            ndk!(b"AMediaFormat_setString": (*mut c_void, *const c_char, *const c_char));
        let set_int32 = ndk!(b"AMediaFormat_setInt32": (*mut c_void, *const c_char, i32));
        let set_buffer =
            ndk!(b"AMediaFormat_setBuffer": (*mut c_void, *const c_char, *const c_void, usize));
        let get_int32 =
            ndk!(b"AMediaFormat_getInt32": (*mut c_void, *const c_char, *mut i32) -> bool);
        let get_string = ndk!(b"AMediaFormat_getString": (*mut c_void, *const c_char, *mut *const c_char) -> bool);
        let format_delete = ndk!(b"AMediaFormat_delete": (*mut c_void) -> Status);
        let muxer_new = ndk!(b"AMediaMuxer_new": (c_int, c_int) -> *mut c_void);
        let add_track = ndk!(b"AMediaMuxer_addTrack": (*mut c_void, *const c_void) -> isize);
        let start = ndk!(b"AMediaMuxer_start": (*mut c_void) -> Status);
        let write = ndk!(b"AMediaMuxer_writeSampleData": (*mut c_void, usize, *const u8, *const BufferInfo) -> Status);
        let stop = ndk!(b"AMediaMuxer_stop": (*mut c_void) -> Status);
        let muxer_delete = ndk!(b"AMediaMuxer_delete": (*mut c_void) -> Status);
        let samples: [&[u8]; 3] = [&[0x21, 1, 2, 3], &[0x21, 4, 5], &[0x21, 6, 7, 8, 9]];
        // SAFETY: the NDK functions with valid objects and NUL-terminated strings.
        unsafe {
            assert!(muxer_new(fd, 9).is_null());
            let m = muxer_new(fd, 0);
            assert!(!m.is_null());
            let f = format_new();
            set_string(f, c"mime".as_ptr(), c"audio/mp4a-latm".as_ptr());
            set_int32(f, c"sample-rate".as_ptr(), 44100);
            set_int32(f, c"channel-count".as_ptr(), 2);
            // AudioSpecificConfig: AAC LC, 44.1 kHz, stereo.
            set_buffer(f, c"csd-0".as_ptr(), [0x12u8, 0x10].as_ptr().cast(), 2);
            assert_eq!(add_track(m, f), 0);
            format_delete(f);
            assert_eq!(start(m), OK);
            for (i, s) in samples.iter().enumerate() {
                let info = BufferInfo {
                    offset: 0,
                    size: s.len() as i32,
                    presentation_time_us: i as i64 * 23_220,
                    flags: 1,
                };
                assert_eq!(write(m, 0, s.as_ptr(), &info), OK);
            }
            assert_eq!(stop(m), OK);
            assert_eq!(muxer_delete(m), OK);
        }
        drop(file);

        let new = ndk!(b"AMediaExtractor_new": () -> *mut c_void);
        let set_fd =
            ndk!(b"AMediaExtractor_setDataSourceFd": (*mut c_void, c_int, i64, i64) -> Status);
        let set_path =
            ndk!(b"AMediaExtractor_setDataSource": (*mut c_void, *const c_char) -> Status);
        let count = ndk!(b"AMediaExtractor_getTrackCount": (*mut c_void) -> usize);
        let track_format =
            ndk!(b"AMediaExtractor_getTrackFormat": (*mut c_void, usize) -> *mut c_void);
        let select = ndk!(b"AMediaExtractor_selectTrack": (*mut c_void, usize) -> Status);
        let read = ndk!(b"AMediaExtractor_readSampleData": (*mut c_void, *mut u8, usize) -> isize);
        let time = ndk!(b"AMediaExtractor_getSampleTime": (*mut c_void) -> i64);
        let flags = ndk!(b"AMediaExtractor_getSampleFlags": (*mut c_void) -> u32);
        let advance = ndk!(b"AMediaExtractor_advance": (*mut c_void) -> bool);
        let delete = ndk!(b"AMediaExtractor_delete": (*mut c_void) -> Status);
        let file = std::fs::File::open(&path).unwrap();
        // SAFETY: as above; buffers sized as passed.
        unsafe {
            let e = new();
            assert_eq!(
                set_path(e, c"https://example.com/a.mp4".as_ptr()),
                ERROR_UNSUPPORTED
            );
            assert_eq!(set_fd(e, std::os::fd::AsRawFd::as_raw_fd(&file), 0, -1), OK);
            drop(file);
            assert_eq!(count(e), 1);
            assert!(track_format(e, 1).is_null());
            let f = track_format(e, 0);
            let (mut mime, mut rate, mut channels) = (std::ptr::null(), 0, 0);
            assert!(get_string(f, c"mime".as_ptr(), &mut mime));
            assert_eq!(std::ffi::CStr::from_ptr(mime), c"audio/mp4a-latm");
            assert!(get_int32(f, c"sample-rate".as_ptr(), &mut rate));
            assert!(get_int32(f, c"channel-count".as_ptr(), &mut channels));
            assert_eq!((rate, channels), (44100, 2));
            format_delete(f);
            assert_eq!(select(e, 0), OK);
            let mut buf = [0u8; 16];
            let mut got = Vec::new();
            loop {
                let n = read(e, buf.as_mut_ptr(), buf.len());
                assert!(n > 0);
                got.push((buf[..n as usize].to_vec(), time(e), flags(e)));
                if !advance(e) {
                    break;
                }
            }
            assert_eq!(read(e, buf.as_mut_ptr(), buf.len()), -1);
            assert_eq!(time(e), -1);
            // The muxer writes the last sample with no duration, so the MP4's edit list ends
            // where it starts and FFmpeg's demuxer leaves it out: every other one comes back.
            assert_eq!(got.len(), samples.len() - 1);
            for (i, (data, us, flags)) in got.iter().enumerate() {
                assert_eq!((&data[..], *flags), (samples[i], 1));
                // In the track's time base (1/44100 s).
                assert!((us - i as i64 * 23_220).abs() <= 23, "{us}");
            }
            assert_eq!(delete(e), OK);
        }
    }

    use super::{ERROR_UNSUPPORTED, OK, Status};
}
