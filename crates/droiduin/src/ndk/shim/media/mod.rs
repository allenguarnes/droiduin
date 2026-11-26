//! libmediandk's codec half: `AMediaFormat_*` ([`format`]: a typed key/value map, kept
//! natively) and `AMediaCodec_*` ([`codec`]: over the framework's `android.media.MediaCodec`
//! through JNI, so the same FFmpeg codecs, buffers and states as from Java). The extractor,
//! muxer and crypto are not provided, and the image reader refuses to be made
//! ([`image_reader`]).
//!
//! Spec reference: NDK `media/NdkMediaError.h` @ android-15.0.0_r36.

mod codec;
mod format;
mod image_reader;

/// `media_status_t`.
type Status = i32;
const OK: Status = 0;
const ERROR_UNKNOWN: Status = -10000;
const ERROR_UNSUPPORTED: Status = -10002;
const ERROR_INVALID_OBJECT: Status = -10003;
const ERROR_INVALID_PARAMETER: Status = -10004;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    format::lookup(name)
        .or_else(|| codec::lookup(name))
        .or_else(|| image_reader::lookup(name))
}

/// Binds the natives of the framework class async codec callbacks come from.
pub(super) fn register(env: &mut jni::JNIEnv) -> jni::errors::Result<()> {
    codec::register(env)
}
