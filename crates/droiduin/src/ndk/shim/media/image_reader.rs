//! `AImageReader_*` / `AImage_*` (libmediandk): not supported. Making a reader fails with
//! `AMEDIA_ERROR_UNSUPPORTED`, so no reader or image ever exists; the other functions answer
//! for a missing object as the NDK does (`AMEDIA_ERROR_INVALID_PARAMETER`, nothing done).
//!
//! Spec reference: NDK `media/NdkImageReader.h`, `media/NdkImage.h` @ android-15.0.0_r36.

use std::ffi::c_void;

use super::{ERROR_INVALID_PARAMETER, ERROR_UNSUPPORTED, Status};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AImageReader_new" | b"AImageReader_newWithUsage" | b"AImageReader_newWithDataSpace" => {
            create as *const () as usize
        }
        b"AImageReader_getWindow"
        | b"AImageReader_getWidth"
        | b"AImageReader_getHeight"
        | b"AImageReader_getFormat"
        | b"AImageReader_getMaxImages"
        | b"AImageReader_setImageListener"
        | b"AImageReader_setBufferRemovedListener"
        | b"AImageReader_acquireNextImage"
        | b"AImageReader_acquireLatestImage"
        | b"AImageReader_acquireNextImageAsync"
        | b"AImageReader_acquireLatestImageAsync"
        | b"AImage_getWidth"
        | b"AImage_getHeight"
        | b"AImage_getFormat"
        | b"AImage_getDataSpace"
        | b"AImage_getTimestamp"
        | b"AImage_getNumberOfPlanes"
        | b"AImage_getPlanePixelStride"
        | b"AImage_getPlaneRowStride"
        | b"AImage_getPlaneData"
        | b"AImage_getHardwareBuffer"
        | b"AImage_getCropRect" => invalid as *const () as usize,
        b"AImageReader_delete" | b"AImage_delete" | b"AImage_deleteAsync" => {
            nothing as *const () as usize
        }
        _ => return None,
    })
}

extern "C" fn create() -> Status {
    eprintln!("W/droiduin: AImageReader is not supported");
    ERROR_UNSUPPORTED
}

extern "C" fn invalid() -> Status {
    ERROR_INVALID_PARAMETER
}

extern "C" fn nothing(_object: *mut c_void) {}
