//! `AMediaDrm_*` / `AMediaCrypto_*` (libmediandk): no DRM scheme is supported, as the
//! framework's `android.media.MediaDrm` (a device without Widevine or ClearKey). Scheme
//! queries answer false and making a DRM or crypto object gives null, so no object ever
//! exists; the functions that take one answer for a missing object as the NDK does
//! (`AMEDIA_ERROR_INVALID_OBJECT`, nothing done). `AMediaCodecCryptoInfo_*`, the sample
//! descriptions of secure input such a crypto object decrypts, are the same: `new` gives null.
//!
//! Spec reference: NDK `media/NdkMediaDrm.h`, `media/NdkMediaCrypto.h`, and their
//! implementation `frameworks/av/media/ndk/NdkMediaDrm.cpp`, `NdkMediaCrypto.cpp`
//! @ android-15.0.0_r36.

use std::{ffi::c_void, ptr};

use super::{ERROR_INVALID_OBJECT, Status};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AMediaDrm_isCryptoSchemeSupported"
        | b"AMediaCrypto_isCryptoSchemeSupported"
        | b"AMediaCrypto_requiresSecureDecoderComponent" => unsupported as *const () as usize,
        b"AMediaDrm_createByUUID" | b"AMediaCrypto_new" => create as *const () as usize,
        b"AMediaDrm_release" | b"AMediaCrypto_delete" => nothing as *const () as usize,
        // Crypto info is only for `AMediaCodec_queueSecureInputBuffer`, which needs a crypto
        // object no call makes: none is made either, and the calls on one see it missing.
        b"AMediaCodecCryptoInfo_new" => create as *const () as usize,
        b"AMediaCodecCryptoInfo_setPattern" => nothing as *const () as usize,
        // `AMediaCodec_queueSecureInputBuffer` takes that crypto info. It has to be there all
        // the same: Firefox's libmozavcodec.so (its Opus and other software decoders) imports
        // it, and doesn't load without it.
        b"AMediaCodec_queueSecureInputBuffer"
        | b"AMediaDrm_setOnEventListener"
        | b"AMediaDrm_setOnExpirationUpdateListener"
        | b"AMediaDrm_setOnKeysChangeListener"
        | b"AMediaDrm_openSession"
        | b"AMediaDrm_closeSession"
        | b"AMediaDrm_getKeyRequest"
        | b"AMediaDrm_getKeyRequestWithDefaultUrlAndType"
        | b"AMediaDrm_provideKeyResponse"
        | b"AMediaDrm_restoreKeys"
        | b"AMediaDrm_removeKeys"
        | b"AMediaDrm_queryKeyStatus"
        | b"AMediaDrm_getProvisionRequest"
        | b"AMediaDrm_provideProvisionResponse"
        | b"AMediaDrm_getSecureStops"
        | b"AMediaDrm_releaseSecureStops"
        | b"AMediaDrm_getPropertyString"
        | b"AMediaDrm_getPropertyByteArray"
        | b"AMediaDrm_setPropertyString"
        | b"AMediaDrm_setPropertyByteArray"
        | b"AMediaDrm_encrypt"
        | b"AMediaDrm_decrypt"
        | b"AMediaDrm_sign"
        | b"AMediaDrm_verify"
        | b"AMediaCodecCryptoInfo_delete"
        | b"AMediaCodecCryptoInfo_getNumSubSamples"
        | b"AMediaCodecCryptoInfo_getKey"
        | b"AMediaCodecCryptoInfo_getIV"
        | b"AMediaCodecCryptoInfo_getMode"
        | b"AMediaCodecCryptoInfo_getClearBytes"
        | b"AMediaCodecCryptoInfo_getEncryptedBytes" => invalid as *const () as usize,
        _ => return None,
    })
}

/// `(const AMediaUUID, ...) -> bool` and `(const char* mime) -> bool`: no scheme, and so
/// no secure decoder either.
extern "C" fn unsupported() -> bool {
    false
}

/// `AMediaDrm_createByUUID` / `AMediaCrypto_new`: null, as for a scheme Android has no
/// plugin for.
extern "C" fn create() -> *mut c_void {
    ptr::null_mut()
}

/// Every function on a DRM object. Each has its own parameters, all ignored: the object
/// can only be null or not ours (x86-64 callers clean up their own arguments).
extern "C" fn invalid() -> Status {
    ERROR_INVALID_OBJECT
}

extern "C" fn nothing(_object: *mut c_void) {}

#[cfg(test)]
mod tests {
    use std::ffi::c_char;

    use super::*;

    /// Widevine's scheme UUID.
    const WIDEVINE: [u8; 16] = [
        0xed, 0xef, 0x8b, 0xa9, 0x79, 0xd6, 0x4a, 0xce, 0xa3, 0xc8, 0x27, 0xdc, 0xd5, 0x1d, 0x21,
        0xed,
    ];

    #[test]
    fn no_scheme_is_supported_and_no_object_is_made() {
        let f = |name: &[u8]| lookup(name).unwrap_or_else(|| panic!("{name:?} missing"));
        // SAFETY: the functions of these names, called with the NDK's signatures.
        unsafe {
            let supported: extern "C" fn(*const u8, *const c_char) -> bool =
                std::mem::transmute(f(b"AMediaDrm_isCryptoSchemeSupported"));
            assert!(!supported(WIDEVINE.as_ptr(), c"video/mp4".as_ptr()));
            let create: extern "C" fn(*const u8) -> *mut c_void =
                std::mem::transmute(f(b"AMediaDrm_createByUUID"));
            assert!(create(WIDEVINE.as_ptr()).is_null());
            let crypto: extern "C" fn(*const u8, *const c_void, usize) -> *mut c_void =
                std::mem::transmute(f(b"AMediaCrypto_new"));
            assert!(crypto(WIDEVINE.as_ptr(), ptr::null(), 0).is_null());
            let open: extern "C" fn(*mut c_void, *mut c_void) -> Status =
                std::mem::transmute(f(b"AMediaDrm_openSession"));
            assert_eq!(open(ptr::null_mut(), ptr::null_mut()), ERROR_INVALID_OBJECT);
            let release: extern "C" fn(*mut c_void) = std::mem::transmute(f(b"AMediaDrm_release"));
            release(ptr::null_mut());
            let info: extern "C" fn(
                i32,
                *const u8,
                *const u8,
                i32,
                *const usize,
                *const usize,
            ) -> *mut c_void = std::mem::transmute(f(b"AMediaCodecCryptoInfo_new"));
            let info = info(1, ptr::null(), ptr::null(), 1, ptr::null(), ptr::null());
            assert!(info.is_null());
            let pattern: extern "C" fn(*mut c_void, *const c_void) =
                std::mem::transmute(f(b"AMediaCodecCryptoInfo_setPattern"));
            pattern(info, ptr::null());
            let delete: extern "C" fn(*mut c_void) -> Status =
                std::mem::transmute(f(b"AMediaCodecCryptoInfo_delete"));
            assert_eq!(delete(info), ERROR_INVALID_OBJECT);
            let queue: extern "C" fn(*mut c_void, usize, i64, *mut c_void, u64, u32) -> Status =
                std::mem::transmute(f(b"AMediaCodec_queueSecureInputBuffer"));
            assert_eq!(
                queue(ptr::null_mut(), 0, 0, info, 0, 0),
                ERROR_INVALID_OBJECT
            );
        }
    }
}
