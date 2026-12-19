//! `AStatus_*`: the result of a binder call, an exception code with a message, a
//! service-specific error or a transaction error, as libbinder's `binder::Status`. The OK
//! status from `AStatus_newOk` is one shared object that `AStatus_delete` leaves alone.
//!
//! Spec reference: NDK `android/binder_status.h`, `frameworks/native/libs/binder/ndk/status.cpp`
//! and `frameworks/native/libs/binder/Status.cpp` @ android-15.0.0_r36.

use std::ffi::{CStr, CString, c_char};

use super::{
    STATUS_ALREADY_EXISTS, STATUS_BAD_INDEX, STATUS_BAD_TYPE, STATUS_BAD_VALUE, STATUS_DEAD_OBJECT,
    STATUS_FAILED_TRANSACTION, STATUS_FDS_NOT_ALLOWED, STATUS_INVALID_OPERATION,
    STATUS_NAME_NOT_FOUND, STATUS_NO_INIT, STATUS_NO_MEMORY, STATUS_NOT_ENOUGH_DATA, STATUS_OK,
    STATUS_PERMISSION_DENIED, STATUS_TIMED_OUT, STATUS_UNEXPECTED_NULL, STATUS_UNKNOWN_ERROR,
    STATUS_UNKNOWN_TRANSACTION, STATUS_WOULD_BLOCK, Status,
};

pub(super) const EX_NONE: i32 = 0;
pub(super) const EX_SERVICE_SPECIFIC: i32 = -8;
pub(super) const EX_PARCELABLE: i32 = -9;
pub(super) const EX_HAS_NOTED_APPOPS_REPLY_HEADER: i32 = -127;
pub(super) const EX_HAS_REPLY_HEADER: i32 = -128;
pub(super) const EX_TRANSACTION_FAILED: i32 = -129;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AStatus_newOk" => new_ok as *const () as usize,
        b"AStatus_fromStatus" => from_status as *const () as usize,
        b"AStatus_fromExceptionCode" => from_exception_code as *const () as usize,
        b"AStatus_fromExceptionCodeWithMessage" => from_exception_message as *const () as usize,
        b"AStatus_fromServiceSpecificError" => from_service_specific as *const () as usize,
        b"AStatus_fromServiceSpecificErrorWithMessage" => {
            from_service_specific_message as *const () as usize
        }
        b"AStatus_isOk" => is_ok as *const () as usize,
        b"AStatus_getExceptionCode" => exception_code as *const () as usize,
        b"AStatus_getServiceSpecificError" => service_specific_error as *const () as usize,
        b"AStatus_getStatus" => status as *const () as usize,
        b"AStatus_getMessage" => message as *const () as usize,
        b"AStatus_delete" => delete as *const () as usize,
        _ => return None,
    })
}

/// `AStatus`: `binder::Status`'s exception code, error code (the service-specific error, or
/// the transaction error) and message.
pub(super) struct AStatus {
    pub(super) exception: i32,
    pub(super) error: i32,
    pub(super) message: Option<CString>,
}

impl AStatus {
    /// `binder::Status::fromExceptionCode`: a failed transaction carries
    /// `STATUS_FAILED_TRANSACTION`.
    fn exception(exception: i32, message: Option<CString>) -> Self {
        let error = if exception == EX_TRANSACTION_FAILED {
            STATUS_FAILED_TRANSACTION
        } else {
            STATUS_OK
        };
        Self {
            exception,
            error,
            message,
        }
    }

    /// `binder::Status::fromStatusT`.
    pub(super) fn from_status(status: Status) -> Self {
        Self {
            exception: if status == STATUS_OK {
                EX_NONE
            } else {
                EX_TRANSACTION_FAILED
            },
            error: status,
            message: None,
        }
    }

    pub(super) fn into_raw(self) -> *mut AStatus {
        Box::into_raw(Box::new(self))
    }
}

static OK: AStatus = AStatus {
    exception: EX_NONE,
    error: STATUS_OK,
    message: None,
};

/// libbinder_ndk's `PruneStatusT`: a status the NDK doesn't name becomes
/// `STATUS_UNKNOWN_ERROR`.
pub(super) fn prune_status(status: Status) -> Status {
    match status {
        STATUS_OK
        | STATUS_NO_MEMORY
        | STATUS_INVALID_OPERATION
        | STATUS_BAD_VALUE
        | STATUS_BAD_TYPE
        | STATUS_NAME_NOT_FOUND
        | STATUS_PERMISSION_DENIED
        | STATUS_NO_INIT
        | STATUS_ALREADY_EXISTS
        | STATUS_DEAD_OBJECT
        | STATUS_FAILED_TRANSACTION
        | STATUS_BAD_INDEX
        | STATUS_NOT_ENOUGH_DATA
        | STATUS_WOULD_BLOCK
        | STATUS_TIMED_OUT
        | STATUS_UNKNOWN_TRANSACTION
        | STATUS_FDS_NOT_ALLOWED
        | STATUS_UNEXPECTED_NULL => status,
        _ => STATUS_UNKNOWN_ERROR,
    }
}

/// `PruneException`: an exception code the NDK doesn't name becomes `EX_TRANSACTION_FAILED`.
fn prune_exception(exception: i32) -> i32 {
    match exception {
        -9..=0 | EX_TRANSACTION_FAILED => exception,
        _ => EX_TRANSACTION_FAILED,
    }
}

/// A copy of C string `message`, none for null.
///
/// # Safety
/// `message` is null or a C string.
unsafe fn copy_message(message: *const c_char) -> Option<CString> {
    // SAFETY: per the contract.
    (!message.is_null()).then(|| unsafe { CStr::from_ptr(message) }.to_owned())
}

extern "C" fn new_ok() -> *mut AStatus {
    std::ptr::from_ref(&OK).cast_mut()
}

extern "C" fn from_status(status: Status) -> *mut AStatus {
    AStatus::from_status(prune_status(status)).into_raw()
}

extern "C" fn from_exception_code(exception: i32) -> *mut AStatus {
    AStatus::exception(prune_exception(exception), None).into_raw()
}

/// # Safety
/// `message` is null or a C string.
unsafe extern "C" fn from_exception_message(
    exception: i32,
    message: *const c_char,
) -> *mut AStatus {
    // SAFETY: per the contract.
    let message = unsafe { copy_message(message) };
    AStatus::exception(prune_exception(exception), message).into_raw()
}

extern "C" fn from_service_specific(error: i32) -> *mut AStatus {
    AStatus {
        exception: EX_SERVICE_SPECIFIC,
        error,
        message: None,
    }
    .into_raw()
}

/// # Safety
/// `message` is null or a C string.
unsafe extern "C" fn from_service_specific_message(
    error: i32,
    message: *const c_char,
) -> *mut AStatus {
    AStatus {
        exception: EX_SERVICE_SPECIFIC,
        error,
        // SAFETY: per the contract.
        message: unsafe { copy_message(message) },
    }
    .into_raw()
}

/// The status behind `status`; libbinder requires a status, null reads as OK here.
///
/// # Safety
/// `status` is null or an `AStatus` not yet deleted.
unsafe fn get<'a>(status: *const AStatus) -> &'a AStatus {
    // SAFETY: per the contract.
    unsafe { status.as_ref() }.unwrap_or(&OK)
}

/// # Safety
/// See [`get`].
unsafe extern "C" fn is_ok(status: *const AStatus) -> bool {
    // SAFETY: per the contract.
    unsafe { get(status) }.exception == EX_NONE
}

/// # Safety
/// See [`get`].
unsafe extern "C" fn exception_code(status: *const AStatus) -> i32 {
    // SAFETY: per the contract.
    prune_exception(unsafe { get(status) }.exception)
}

/// # Safety
/// See [`get`].
unsafe extern "C" fn service_specific_error(status: *const AStatus) -> i32 {
    // SAFETY: per the contract.
    let s = unsafe { get(status) };
    if s.exception == EX_SERVICE_SPECIFIC {
        s.error
    } else {
        0
    }
}

/// # Safety
/// See [`get`].
unsafe extern "C" fn status(status: *const AStatus) -> Status {
    // SAFETY: per the contract.
    let s = unsafe { get(status) };
    if s.exception == EX_TRANSACTION_FAILED {
        prune_status(s.error)
    } else {
        STATUS_OK
    }
}

/// The message, "" when there is none; valid while the status lives.
///
/// # Safety
/// See [`get`].
unsafe extern "C" fn message(status: *const AStatus) -> *const c_char {
    // SAFETY: per the contract.
    unsafe { get(status) }
        .message
        .as_deref()
        .unwrap_or(c"")
        .as_ptr()
}

/// # Safety
/// `status` is null, the shared OK status, or one this module made and not yet deleted.
unsafe extern "C" fn delete(status: *mut AStatus) {
    if !status.is_null() && !std::ptr::eq(status, &OK) {
        // SAFETY: per the contract, made by `into_raw`.
        drop(unsafe { Box::from_raw(status) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn statuses_report_what_they_were_made_from() {
        // SAFETY: statuses made here, deleted once.
        unsafe {
            let ok = new_ok();
            assert!(is_ok(ok));
            assert_eq!(new_ok(), ok);
            delete(ok);
            assert!(is_ok(new_ok()));

            let failed = from_status(STATUS_DEAD_OBJECT);
            assert!(!is_ok(failed));
            assert_eq!(exception_code(failed), EX_TRANSACTION_FAILED);
            assert_eq!(status(failed), STATUS_DEAD_OBJECT);
            assert_eq!(service_specific_error(failed), 0);
            delete(failed);

            let unknown = from_status(12345);
            assert_eq!(status(unknown), STATUS_UNKNOWN_ERROR);
            delete(unknown);

            let fine = from_status(STATUS_OK);
            assert!(is_ok(fine));
            delete(fine);

            let specific = from_service_specific_message(7, c"no service".as_ptr());
            assert_eq!(exception_code(specific), EX_SERVICE_SPECIFIC);
            assert_eq!(service_specific_error(specific), 7);
            assert_eq!(status(specific), STATUS_OK);
            assert_eq!(CStr::from_ptr(message(specific)), c"no service");
            delete(specific);

            let odd = from_exception_code(-55);
            assert_eq!(exception_code(odd), EX_TRANSACTION_FAILED);
            assert_eq!(status(odd), STATUS_FAILED_TRANSACTION);
            assert_eq!(CStr::from_ptr(message(odd)), c"");
            delete(odd);
            delete(std::ptr::null_mut());
        }
    }
}
