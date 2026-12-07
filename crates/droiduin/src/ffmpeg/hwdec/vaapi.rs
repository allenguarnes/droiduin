//! What a VA-API decoder needs from libva itself: waiting for a picture it decoded.
//!
//! nvidia-vaapi-driver (VA-API over NVDEC) finishes each picture on a thread of its own, fed
//! through a ring of 16 pictures that is never checked for being full (its `nvEndPicture`,
//! 0.0.18). A decoder that decodes 16 pictures before that thread takes one, as a seek does
//! when it drops the frames before its target, overwrites the ring; the lost pictures are
//! never finished, and `vaSyncSurface` on one of them, which FFmpeg calls to download or
//! export a frame, waits forever. So with that driver each picture is waited for as it comes
//! out of the decoder ([`Waiter::wait`]): the ring then holds no more than the pictures FFmpeg
//! is still reordering. Other drivers pipeline decoding and are left alone.

use std::{
    ffi::{CStr, c_char, c_int},
    sync::OnceLock,
};

use libloading::Library;

use super::super::{
    api::Ptr,
    layout::{self, buffer, frame, hwdevice},
};

/// `VAStatus vaSyncSurface(VADisplay, VASurfaceID)`.
type SyncSurface = unsafe extern "C" fn(Ptr, u32) -> c_int;
/// `const char *vaQueryVendorString(VADisplay)`.
type VendorString = unsafe extern "C" fn(Ptr) -> *const c_char;

struct Va {
    /// Keeps the functions loaded.
    _lib: Library,
    sync: SyncSurface,
    vendor: VendorString,
}

/// libva as FFmpeg's VA-API device loaded it; `None` when it can't be found under its name.
fn va() -> Option<&'static Va> {
    static VA: OnceLock<Option<Va>> = OnceLock::new();
    VA.get_or_init(|| {
        // SAFETY: libva is loaded already (FFmpeg's device uses it) and has no unsound
        // initializers; the types are the C prototypes of the two functions.
        unsafe {
            let lib = Library::new("libva.so.2").ok()?;
            let sync = *lib.get::<SyncSurface>(b"vaSyncSurface\0").ok()?;
            let vendor = *lib.get::<VendorString>(b"vaQueryVendorString\0").ok()?;
            Some(Va {
                _lib: lib,
                sync,
                vendor,
            })
        }
    })
    .as_ref()
}

/// Whether a driver that calls itself `vendor` loses pictures nobody waited for.
fn loses_pictures(vendor: &[u8]) -> bool {
    vendor.windows(5).any(|w| w == b"NVDEC")
}

/// Waits for the pictures of one VA-API device's decoders.
pub(crate) struct Waiter {
    va: &'static Va,
    /// The device's `VADisplay`, alive as long as the device (the process).
    display: Ptr,
}

impl Waiter {
    /// For the decoders of FFmpeg's VA-API `device` (`AVBufferRef *`); `None` when its driver
    /// needs no waiting.
    pub(crate) fn new(device: Ptr, major: u32) -> Option<Waiter> {
        let va = va()?;
        // SAFETY: a live VA-API device: its `hwctx` is an `AVVAAPIDeviceContext`, whose first
        // field is the initialized `VADisplay`; the vendor string is the driver's, NUL-ended.
        unsafe {
            let ctx: Ptr = layout::get(device, buffer::DATA);
            let hwctx: Ptr = layout::get(ctx, hwdevice::hwctx(major));
            let display: Ptr = layout::get(hwctx, 0);
            let vendor = (va.vendor)(display);
            if display.is_null() || vendor.is_null() {
                return None;
            }
            loses_pictures(CStr::from_ptr(vendor).to_bytes()).then_some(Waiter { va, display })
        }
    }

    /// Returns once the driver finished the picture of `frame`, a VA-API frame of this
    /// device.
    pub(crate) fn wait(&self, frame: Ptr) {
        // SAFETY: a VA-API frame's `data[3]` is its `VASurfaceID`, a surface of this display
        // that the frame keeps alive.
        unsafe {
            let surface: usize = layout::get(frame, frame::DATA + 3 * size_of::<usize>());
            (self.va.sync)(self.display, surface as u32);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_nvdec_wrapper_is_waited_for() {
        assert!(loses_pictures(b"VA-API NVDEC driver [direct backend]"));
        assert!(!loses_pictures(
            b"Mesa Gallium driver 25.2.1 for AMD Radeon RX 7800 XT"
        ));
        assert!(!loses_pictures(
            b"Intel iHD driver for Intel(R) Gen Graphics - 25.2.3"
        ));
        assert!(!loses_pictures(b""));
    }
}
