//! `AParcel_*`: the data of a transaction on a binder of this process. A parcel is
//! libbinder's layout for values (4-byte aligned, `int32` booleans, strings as a UTF-16
//! length, the characters and a NUL, status headers as `binder::Status` writes them), read
//! and written at its data position. Binders and file descriptors written into it are held
//! beside the data (a strong reference, a duplicate descriptor) and the data names their
//! slot, since the parcel never leaves the process.
//!
//! Spec reference: NDK `android/binder_parcel.h`, `frameworks/native/libs/binder/ndk/parcel.cpp`
//! and `frameworks/native/libs/binder/Parcel.cpp` @ android-15.0.0_r36.

use std::{
    cell::Cell,
    ffi::{c_char, c_int, c_void},
    os::fd::{BorrowedFd, OwnedFd},
};

use super::{
    Binder, STATUS_BAD_TYPE, STATUS_BAD_VALUE, STATUS_NO_MEMORY, STATUS_NOT_ENOUGH_DATA, STATUS_OK,
    STATUS_UNEXPECTED_NULL, STATUS_UNKNOWN_ERROR, Status, dec_strong, inc_strong,
    status::{
        AStatus, EX_HAS_NOTED_APPOPS_REPLY_HEADER, EX_HAS_REPLY_HEADER, EX_NONE, EX_PARCELABLE,
        EX_SERVICE_SPECIFIC, EX_TRANSACTION_FAILED,
    },
};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AParcel_delete" => delete as *const () as usize,
        b"AParcel_getDataPosition" => data_position as *const () as usize,
        b"AParcel_setDataPosition" => set_data_position as *const () as usize,
        b"AParcel_writeInt32" => write_i32 as *const () as usize,
        b"AParcel_readInt32" => read_i32 as *const () as usize,
        b"AParcel_writeInt64" => write_i64 as *const () as usize,
        b"AParcel_readInt64" => read_i64 as *const () as usize,
        b"AParcel_writeBool" => write_bool as *const () as usize,
        b"AParcel_readBool" => read_bool as *const () as usize,
        b"AParcel_writeString" => write_string as *const () as usize,
        b"AParcel_readString" => read_string as *const () as usize,
        b"AParcel_readStringArray" => read_string_array as *const () as usize,
        b"AParcel_readParcelableArray" => read_parcelable_array as *const () as usize,
        b"AParcel_writeStrongBinder" => write_binder as *const () as usize,
        b"AParcel_readStrongBinder" => read_binder as *const () as usize,
        b"AParcel_writeParcelFileDescriptor" => write_fd as *const () as usize,
        b"AParcel_readParcelFileDescriptor" => read_fd as *const () as usize,
        b"AParcel_writeStatusHeader" => write_status as *const () as usize,
        b"AParcel_readStatusHeader" => read_status as *const () as usize,
        _ => return None,
    })
}

/// What the data holds at a binder's or descriptor's place, before the slot (libbinder's
/// `BINDER_TYPE_BINDER` and `BINDER_TYPE_FD` values, so a value read as the wrong kind of
/// object fails as there).
const BINDER_OBJECT: i32 = 0x7362_2a85;
const FD_OBJECT: i32 = 0x6664_2a85;

/// `AParcel`.
pub(super) struct Parcel {
    data: Vec<u8>,
    position: Cell<usize>,
    /// The binder the parcel is for (`AIBinder_prepareTransaction`), not a reference.
    pub(super) binder: *mut Binder,
    /// The binders written in, each a strong reference.
    binders: Vec<*mut Binder>,
    fds: Vec<OwnedFd>,
}

impl Drop for Parcel {
    fn drop(&mut self) {
        for &b in &self.binders {
            // SAFETY: a strong reference this parcel took.
            unsafe { dec_strong(b) };
        }
    }
}

/// `len` rounded up to libbinder's 4-byte alignment.
fn padded(len: usize) -> usize {
    (len + 3) & !3
}

impl Parcel {
    pub(super) fn new(binder: *mut Binder) -> Self {
        Self {
            data: Vec::new(),
            position: Cell::new(0),
            binder,
            binders: Vec::new(),
            fds: Vec::new(),
        }
    }

    pub(super) fn into_raw(self) -> *mut Parcel {
        Box::into_raw(Box::new(self))
    }

    pub(super) fn set_position(&self, position: usize) {
        self.position.set(position);
    }

    /// Writes `bytes` (zero-padded) at the data position, growing the data as needed.
    fn write(&mut self, bytes: &[u8]) {
        let at = self.position.get();
        let end = at + padded(bytes.len());
        if self.data.len() < end {
            self.data.resize(end, 0);
        }
        self.data[at..at + bytes.len()].copy_from_slice(bytes);
        self.data[at + bytes.len()..end].fill(0);
        self.position.set(end);
    }

    /// The next `len` bytes (and their padding) at the data position.
    fn read(&self, len: usize) -> Result<&[u8], Status> {
        let at = self.position.get();
        let end = at
            .checked_add(padded(len))
            .filter(|&end| end <= self.data.len())
            .ok_or(STATUS_NOT_ENOUGH_DATA)?;
        self.position.set(end);
        Ok(&self.data[at..at + len])
    }

    fn write_i32(&mut self, v: i32) {
        self.write(&v.to_le_bytes());
    }

    fn read_i32(&self) -> Result<i32, Status> {
        Ok(i32::from_le_bytes(
            self.read(4)?.try_into().unwrap_or_default(),
        ))
    }

    /// libbinder's `writeString16`: none is a length of -1.
    pub(super) fn write_string16(&mut self, s: Option<&[u16]>) {
        let Some(s) = s else {
            self.write_i32(-1);
            return;
        };
        self.write_i32(s.len() as i32);
        let mut bytes = Vec::with_capacity((s.len() + 1) * 2);
        for c in s.iter().chain(&[0]) {
            bytes.extend_from_slice(&c.to_le_bytes());
        }
        self.write(&bytes);
    }

    /// libbinder's `readString16Inplace`: none for a null string and for data that isn't one
    /// (too short, not NUL-terminated).
    pub(super) fn read_string16(&self) -> Option<Vec<u16>> {
        let len = usize::try_from(self.read_i32().ok()?).ok()?;
        let bytes = self.read(len.checked_add(1)?.checked_mul(2)?).ok()?;
        let units: Vec<u16> = bytes
            .as_chunks::<2>()
            .0
            .iter()
            .map(|&c| u16::from_le_bytes(c))
            .collect();
        (units[len] == 0).then(|| units[..len].to_vec())
    }

    /// Reads an array length (-1 for null): `STATUS_BAD_VALUE` below -1.
    fn read_array_len(&self) -> Result<i32, Status> {
        let len = self.read_i32()?;
        if len < -1 {
            Err(STATUS_BAD_VALUE)
        } else {
            Ok(len)
        }
    }

    /// Reads an object of kind `tag`: its slot, none for a null one.
    fn read_object(&self, tag: i32) -> Result<Option<usize>, Status> {
        if self.read_i32()? != tag {
            return Err(STATUS_BAD_TYPE);
        }
        Ok(usize::try_from(self.read_i32()?).ok())
    }

    /// `binder::Status::writeToParcel`: a failed transaction isn't written but returned.
    fn write_status(&mut self, s: &AStatus) -> Status {
        if s.exception == EX_TRANSACTION_FAILED {
            return s.error;
        }
        self.write_i32(s.exception);
        if s.exception == EX_NONE {
            return STATUS_OK;
        }
        let message = s.message.as_deref().map(|m| utf16(&m.to_string_lossy()));
        self.write_string16(Some(message.as_deref().unwrap_or_default()));
        self.write_i32(0); // an empty remote stack trace header
        if s.exception == EX_SERVICE_SPECIFIC {
            self.write_i32(s.error);
        } else if s.exception == EX_PARCELABLE {
            self.write_i32(0);
        }
        STATUS_OK
    }

    /// `binder::Status::readFromParcel`.
    fn read_status(&self) -> Result<AStatus, Status> {
        let mut exception = self.read_i32()?;
        if exception == EX_HAS_NOTED_APPOPS_REPLY_HEADER {
            self.skip_header()?;
            exception = self.read_i32()?;
        }
        if exception == EX_HAS_REPLY_HEADER {
            self.skip_header()?;
            exception = EX_NONE;
        }
        let mut status = AStatus {
            exception,
            error: STATUS_OK,
            message: None,
        };
        if exception == EX_NONE {
            return Ok(status);
        }
        let message = self.read_string16().unwrap_or_default();
        status.message = std::ffi::CString::new(String::from_utf16_lossy(&message)).ok();
        self.skip_header()?; // the remote stack trace
        if exception == EX_SERVICE_SPECIFIC {
            status.error = self.read_i32()?;
        } else if exception == EX_PARCELABLE {
            self.skip_header()?;
        }
        Ok(status)
    }

    /// Skips a header that starts with its own size in bytes (`skipUnusedHeader`).
    fn skip_header(&self) -> Result<(), Status> {
        let start = self.position.get();
        let avail = self.data.len().saturating_sub(start);
        let size = self.read_i32()?;
        match usize::try_from(size) {
            Ok(size) if size <= avail => {
                if size != 0 {
                    self.position.set(start + size);
                }
                Ok(())
            }
            _ => Err(STATUS_UNKNOWN_ERROR),
        }
    }
}

/// UTF-16 of `s`.
pub(super) fn utf16(s: &str) -> Vec<u16> {
    s.encode_utf16().collect()
}

/// `AParcel_stringAllocator`.
type StringAllocator = unsafe extern "C" fn(*mut c_void, i32, *mut *mut c_char) -> bool;
/// `AParcel_stringArrayAllocator`.
type StringArrayAllocator = unsafe extern "C" fn(*mut c_void, i32) -> bool;
/// `AParcel_stringArrayElementAllocator`.
type StringArrayElementAllocator =
    unsafe extern "C" fn(*mut c_void, usize, i32, *mut *mut c_char) -> bool;
/// `AParcel_parcelableArrayAllocator`.
type ParcelableArrayAllocator = unsafe extern "C" fn(*mut c_void, i32) -> bool;
/// `AParcel_readParcelableElement`.
type ReadParcelableElement = unsafe extern "C" fn(*const Parcel, *mut c_void, usize) -> Status;

/// The parcel behind `p`, if any.
///
/// # Safety
/// `p` is null or a parcel not yet deleted, with no other reference to it in use.
unsafe fn parcel<'a>(p: *const Parcel) -> Option<&'a Parcel> {
    // SAFETY: per the contract.
    unsafe { p.as_ref() }
}

/// # Safety
/// As [`parcel`].
unsafe fn parcel_mut<'a>(p: *mut Parcel) -> Option<&'a mut Parcel> {
    // SAFETY: per the contract.
    unsafe { p.as_mut() }
}

/// Runs `write` on the parcel at `p`: `STATUS_UNEXPECTED_NULL` for null.
///
/// # Safety
/// As [`parcel`].
unsafe fn writing(p: *mut Parcel, write: impl FnOnce(&mut Parcel) -> Status) -> Status {
    // SAFETY: per the contract.
    unsafe { parcel_mut(p) }.map_or(STATUS_UNEXPECTED_NULL, write)
}

/// Stores what `read` reads from the parcel at `p` into `out`.
///
/// # Safety
/// As [`parcel`]; `out` is null or writable.
unsafe fn reading<T>(
    p: *const Parcel,
    out: *mut T,
    read: impl FnOnce(&Parcel) -> Result<T, Status>,
) -> Status {
    // SAFETY: per the contract.
    let Some(p) = (unsafe { parcel(p) }) else {
        return STATUS_UNEXPECTED_NULL;
    };
    if out.is_null() {
        return STATUS_UNEXPECTED_NULL;
    }
    match read(p) {
        Ok(v) => {
            // SAFETY: per the contract.
            unsafe { out.write(v) };
            STATUS_OK
        }
        Err(e) => e,
    }
}

/// # Safety
/// `p` is null or a parcel not yet deleted; it is deleted.
unsafe extern "C" fn delete(p: *mut Parcel) {
    if !p.is_null() {
        // SAFETY: per the contract, made by `into_raw`.
        drop(unsafe { Box::from_raw(p) });
    }
}

/// # Safety
/// As [`parcel`].
unsafe extern "C" fn data_position(p: *const Parcel) -> i32 {
    // SAFETY: per the contract.
    unsafe { parcel(p) }.map_or(0, |p| p.position.get() as i32)
}

/// # Safety
/// As [`parcel`].
unsafe extern "C" fn set_data_position(p: *const Parcel, position: i32) -> Status {
    let Ok(position) = usize::try_from(position) else {
        return STATUS_BAD_VALUE;
    };
    // SAFETY: per the contract.
    match unsafe { parcel(p) } {
        Some(p) => {
            p.set_position(position);
            STATUS_OK
        }
        None => STATUS_UNEXPECTED_NULL,
    }
}

/// # Safety
/// As [`parcel`].
unsafe extern "C" fn write_i32(p: *mut Parcel, v: i32) -> Status {
    // SAFETY: per the contract.
    unsafe {
        writing(p, |p| {
            p.write_i32(v);
            STATUS_OK
        })
    }
}

/// # Safety
/// See [`reading`].
unsafe extern "C" fn read_i32(p: *const Parcel, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { reading(p, out, Parcel::read_i32) }
}

/// # Safety
/// As [`parcel`].
unsafe extern "C" fn write_i64(p: *mut Parcel, v: i64) -> Status {
    // SAFETY: per the contract.
    unsafe {
        writing(p, |p| {
            p.write(&v.to_le_bytes());
            STATUS_OK
        })
    }
}

/// # Safety
/// See [`reading`].
unsafe extern "C" fn read_i64(p: *const Parcel, out: *mut i64) -> Status {
    // SAFETY: per the contract.
    unsafe {
        reading(p, out, |p| {
            Ok(i64::from_le_bytes(
                p.read(8)?.try_into().unwrap_or_default(),
            ))
        })
    }
}

/// # Safety
/// As [`parcel`].
unsafe extern "C" fn write_bool(p: *mut Parcel, v: bool) -> Status {
    // SAFETY: per the contract.
    unsafe { write_i32(p, v.into()) }
}

/// # Safety
/// See [`reading`].
unsafe extern "C" fn read_bool(p: *const Parcel, out: *mut bool) -> Status {
    // SAFETY: per the contract.
    unsafe { reading(p, out, |p| Ok(p.read_i32()? != 0)) }
}

/// `AParcel_writeString(parcel, string, length)`: `length` UTF-8 bytes, or null with -1.
///
/// # Safety
/// As [`parcel`]; `string` is null or has `length` readable bytes.
unsafe extern "C" fn write_string(p: *mut Parcel, string: *const c_char, length: i32) -> Status {
    // SAFETY: per the contract.
    unsafe {
        writing(p, |p| {
            if string.is_null() {
                if length != -1 {
                    return STATUS_BAD_VALUE;
                }
                p.write_i32(-1);
                return STATUS_OK;
            }
            let Ok(length) = usize::try_from(length) else {
                return STATUS_BAD_VALUE;
            };
            let bytes = std::slice::from_raw_parts(string.cast::<u8>(), length);
            let Ok(s) = std::str::from_utf8(bytes) else {
                return STATUS_BAD_VALUE;
            };
            p.write_string16(Some(&utf16(s)));
            STATUS_OK
        })
    }
}

/// Reads a string into what `allocator(data, length + 1, &buffer)` gives, NUL-terminated;
/// a null string is `allocator(data, -1, null)`, which may refuse it.
///
/// # Safety
/// `allocator` is callable with `data`.
unsafe fn read_string_with(
    p: &Parcel,
    data: *mut c_void,
    allocator: impl Fn(*mut c_void, i32, *mut *mut c_char) -> bool,
) -> Status {
    let Some(units) = p.read_string16() else {
        return if allocator(data, -1, std::ptr::null_mut()) {
            STATUS_OK
        } else {
            STATUS_UNEXPECTED_NULL
        };
    };
    let s = String::from_utf16_lossy(&units);
    let Ok(len) = i32::try_from(s.len() + 1) else {
        return STATUS_BAD_VALUE;
    };
    let mut buffer = std::ptr::null_mut();
    if !allocator(data, len, &mut buffer) || buffer.is_null() {
        return STATUS_NO_MEMORY;
    }
    // SAFETY: the allocator gave a buffer of `len` bytes.
    unsafe {
        std::ptr::copy_nonoverlapping(s.as_ptr(), buffer.cast::<u8>(), s.len());
        *buffer.add(s.len()) = 0;
    }
    STATUS_OK
}

/// # Safety
/// As [`parcel`]; `allocator` is a valid `AParcel_stringAllocator` for `data`.
unsafe extern "C" fn read_string(
    p: *const Parcel,
    data: *mut c_void,
    allocator: Option<StringAllocator>,
) -> Status {
    // SAFETY: per the contract.
    let (Some(p), Some(allocator)) = (unsafe { parcel(p) }, allocator) else {
        return STATUS_UNEXPECTED_NULL;
    };
    // SAFETY: per the contract.
    unsafe { read_string_with(p, data, |d, len, buf| allocator(d, len, buf)) }
}

/// # Safety
/// As [`parcel`]; the allocators are valid for `data`.
unsafe extern "C" fn read_string_array(
    p: *const Parcel,
    data: *mut c_void,
    allocator: Option<StringArrayAllocator>,
    element: Option<StringArrayElementAllocator>,
) -> Status {
    // SAFETY: per the contract.
    let (Some(p), Some(allocator), Some(element)) = (unsafe { parcel(p) }, allocator, element)
    else {
        return STATUS_UNEXPECTED_NULL;
    };
    let len = match p.read_array_len() {
        Ok(len) => len,
        Err(e) => return e,
    };
    // SAFETY: per the contract.
    if !unsafe { allocator(data, len) } {
        return STATUS_NO_MEMORY;
    }
    for i in 0..len.max(0) as usize {
        // SAFETY: per the contract.
        let status = unsafe { read_string_with(p, data, |d, len, buf| element(d, i, len, buf)) };
        if status != STATUS_OK {
            return status;
        }
    }
    STATUS_OK
}

/// # Safety
/// As [`parcel`]; `allocator` and `reader` are valid for `data`.
unsafe extern "C" fn read_parcelable_array(
    p: *const Parcel,
    data: *mut c_void,
    allocator: Option<ParcelableArrayAllocator>,
    reader: Option<ReadParcelableElement>,
) -> Status {
    // SAFETY: per the contract.
    let (Some(parcel_ref), Some(allocator), Some(reader)) =
        (unsafe { parcel(p) }, allocator, reader)
    else {
        return STATUS_UNEXPECTED_NULL;
    };
    let len = match parcel_ref.read_array_len() {
        Ok(len) => len,
        Err(e) => return e,
    };
    // SAFETY: per the contract.
    if !unsafe { allocator(data, len) } {
        return STATUS_NO_MEMORY;
    }
    for i in 0..len.max(0) as usize {
        // SAFETY: per the contract; the reader reads the same parcel.
        let status = unsafe { reader(p, data, i) };
        if status != STATUS_OK {
            return status;
        }
    }
    STATUS_OK
}

/// # Safety
/// As [`parcel`]; `binder` is null or a live binder.
unsafe extern "C" fn write_binder(p: *mut Parcel, binder: *mut Binder) -> Status {
    // SAFETY: per the contract.
    unsafe {
        writing(p, |p| {
            p.write_i32(BINDER_OBJECT);
            if binder.is_null() {
                p.write_i32(-1);
            } else {
                inc_strong(binder);
                p.write_i32(p.binders.len() as i32);
                p.binders.push(binder);
            }
            STATUS_OK
        })
    }
}

/// `AParcel_readStrongBinder`: the binder with a new strong reference, or null.
///
/// # Safety
/// See [`reading`].
unsafe extern "C" fn read_binder(p: *const Parcel, out: *mut *mut Binder) -> Status {
    // SAFETY: per the contract.
    unsafe {
        reading(p, out, |p| {
            let Some(slot) = p.read_object(BINDER_OBJECT)? else {
                return Ok(std::ptr::null_mut());
            };
            let &binder = p.binders.get(slot).ok_or(STATUS_BAD_TYPE)?;
            inc_strong(binder);
            Ok(binder)
        })
    }
}

/// `AParcel_writeParcelFileDescriptor(parcel, fd)`: a duplicate of `fd`, or null for -1.
///
/// # Safety
/// As [`parcel`].
unsafe extern "C" fn write_fd(p: *mut Parcel, fd: c_int) -> Status {
    // SAFETY: per the contract.
    unsafe {
        writing(p, |p| {
            if fd < 0 {
                if fd != -1 {
                    return STATUS_UNKNOWN_ERROR;
                }
                p.write_i32(0);
                return STATUS_OK;
            }
            p.write_i32(1);
            // SAFETY: only duplicated; an fd that isn't open fails to.
            let Ok(dup) = BorrowedFd::borrow_raw(fd).try_clone_to_owned() else {
                return STATUS_UNKNOWN_ERROR;
            };
            p.write_i32(FD_OBJECT);
            p.write_i32(p.fds.len() as i32);
            p.fds.push(dup);
            STATUS_OK
        })
    }
}

/// `AParcel_readParcelFileDescriptor(parcel, &fd)`: a new descriptor the caller owns, or -1
/// for null.
///
/// # Safety
/// See [`reading`].
unsafe extern "C" fn read_fd(p: *const Parcel, out: *mut c_int) -> Status {
    // SAFETY: per the contract.
    unsafe {
        reading(p, out, |p| {
            if p.read_i32()? == 0 {
                return Ok(-1);
            }
            let slot = p.read_object(FD_OBJECT)?.ok_or(STATUS_BAD_TYPE)?;
            let fd = p.fds.get(slot).ok_or(STATUS_BAD_TYPE)?;
            let dup = fd.try_clone().map_err(|_| STATUS_UNKNOWN_ERROR)?;
            Ok(std::os::fd::IntoRawFd::into_raw_fd(dup))
        })
    }
}

/// # Safety
/// As [`parcel`]; `status` is null or a live `AStatus`.
unsafe extern "C" fn write_status(p: *mut Parcel, status: *const AStatus) -> Status {
    // SAFETY: per the contract.
    let Some(status) = (unsafe { status.as_ref() }) else {
        return STATUS_UNEXPECTED_NULL;
    };
    // SAFETY: per the contract.
    unsafe { writing(p, |p| super::status::prune_status(p.write_status(status))) }
}

/// `AParcel_readStatusHeader(parcel, &status)`: a new `AStatus`, set only on success.
///
/// # Safety
/// See [`reading`].
unsafe extern "C" fn read_status(p: *const Parcel, out: *mut *mut AStatus) -> Status {
    // SAFETY: per the contract.
    unsafe { reading(p, out, |p| p.read_status().map(AStatus::into_raw)) }
}

#[cfg(test)]
mod tests {
    use std::os::fd::AsRawFd;

    use super::*;

    unsafe extern "C" fn string_into_vec(
        data: *mut c_void,
        len: i32,
        buf: *mut *mut c_char,
    ) -> bool {
        // SAFETY: `data` is the test's `Option<Vec<u8>>`.
        let out = unsafe { &mut *data.cast::<Option<Vec<u8>>>() };
        if len < 0 {
            *out = None;
            return true;
        }
        let v = out.insert(vec![0xff; len as usize]);
        // SAFETY: `buf` is writable.
        unsafe { *buf = v.as_mut_ptr().cast() };
        true
    }

    unsafe extern "C" fn array_alloc(data: *mut c_void, len: i32) -> bool {
        // SAFETY: `data` is the test's `Vec<Vec<u8>>`.
        let out = unsafe { &mut *data.cast::<Vec<Vec<u8>>>() };
        out.resize(len.max(0) as usize, Vec::new());
        true
    }

    unsafe extern "C" fn element_alloc(
        data: *mut c_void,
        i: usize,
        len: i32,
        buf: *mut *mut c_char,
    ) -> bool {
        // SAFETY: as above.
        let out = unsafe { &mut *data.cast::<Vec<Vec<u8>>>() };
        out[i] = vec![0xff; len.max(0) as usize];
        // SAFETY: `buf` is writable.
        unsafe { *buf = out[i].as_mut_ptr().cast() };
        len >= 0
    }

    #[test]
    fn values_read_back_in_order() {
        let p = Parcel::new(std::ptr::null_mut()).into_raw();
        // SAFETY: a parcel made here, deleted once; valid out pointers.
        unsafe {
            assert_eq!(write_i32(p, -7), STATUS_OK);
            assert_eq!(write_i64(p, 1 << 40), STATUS_OK);
            assert_eq!(write_bool(p, true), STATUS_OK);
            assert_eq!(write_string(p, c"héllo".as_ptr(), 6), STATUS_OK);
            assert_eq!(write_string(p, std::ptr::null(), -1), STATUS_OK);
            assert_eq!(write_string(p, std::ptr::null(), 3), STATUS_BAD_VALUE);
            assert_eq!(write_string(p, c"\xff".as_ptr(), 1), STATUS_BAD_VALUE);
            let end = data_position(p);
            assert_eq!(set_data_position(p, -1), STATUS_BAD_VALUE);
            assert_eq!(set_data_position(p, 0), STATUS_OK);

            let (mut i, mut l, mut b) = (0, 0, false);
            assert_eq!(read_i32(p, &mut i), STATUS_OK);
            assert_eq!(read_i64(p, &mut l), STATUS_OK);
            assert_eq!(read_bool(p, &mut b), STATUS_OK);
            assert_eq!((i, l, b), (-7, 1 << 40, true));
            let mut s: Option<Vec<u8>> = None;
            let data = (&raw mut s).cast();
            assert_eq!(read_string(p, data, Some(string_into_vec)), STATUS_OK);
            assert_eq!(s.as_deref(), Some(&b"h\xc3\xa9llo\0"[..]));
            assert_eq!(read_string(p, data, Some(string_into_vec)), STATUS_OK);
            assert_eq!(s, None);
            assert_eq!(data_position(p), end);
            assert_eq!(read_i32(p, &mut i), STATUS_NOT_ENOUGH_DATA);

            // Writes go at the data position.
            set_data_position(p, 0);
            write_i32(p, 99);
            set_data_position(p, 0);
            read_i32(p, &mut i);
            assert_eq!(i, 99);
            delete(p);
        }
    }

    #[test]
    fn string_arrays_and_statuses() {
        let p = Parcel::new(std::ptr::null_mut()).into_raw();
        // SAFETY: as above.
        unsafe {
            write_i32(p, 2);
            write_string(p, c"a".as_ptr(), 1);
            write_string(p, c"bc".as_ptr(), 2);
            let specific = AStatus {
                exception: EX_SERVICE_SPECIFIC,
                error: 42,
                message: Some(c"why".to_owned()),
            };
            assert_eq!(write_status(p, &specific), STATUS_OK);
            let failed = AStatus::from_status(super::super::STATUS_DEAD_OBJECT);
            assert_eq!(write_status(p, &failed), super::super::STATUS_DEAD_OBJECT);
            write_i32(p, -2);
            set_data_position(p, 0);

            let mut strings: Vec<Vec<u8>> = Vec::new();
            let data = (&raw mut strings).cast();
            let status = read_string_array(p, data, Some(array_alloc), Some(element_alloc));
            assert_eq!(status, STATUS_OK);
            assert_eq!(strings, [b"a\0".to_vec(), b"bc\0".to_vec()]);
            let mut status = std::ptr::null_mut();
            assert_eq!(read_status(p, &mut status), STATUS_OK);
            assert_eq!((*status).exception, EX_SERVICE_SPECIFIC);
            assert_eq!((*status).error, 42);
            assert_eq!((*status).message.as_deref(), Some(c"why"));
            drop(Box::from_raw(status));
            let status = read_string_array(p, data, Some(array_alloc), Some(element_alloc));
            assert_eq!(status, STATUS_BAD_VALUE);
            delete(p);
        }
    }

    #[test]
    fn descriptors_are_duplicated_in_and_out() {
        let p = Parcel::new(std::ptr::null_mut()).into_raw();
        let (r, w) = std::io::pipe().unwrap();
        let fd = r.as_raw_fd();
        // SAFETY: as above.
        unsafe {
            assert_eq!(write_fd(p, fd), STATUS_OK);
            assert_eq!(write_fd(p, -1), STATUS_OK);
            assert_eq!(write_fd(p, -5), STATUS_UNKNOWN_ERROR);
            drop(r);
            set_data_position(p, 0);
            let mut got = -1;
            assert_eq!(read_fd(p, &mut got), STATUS_OK);
            assert!(got >= 0);
            let got = <OwnedFd as std::os::fd::FromRawFd>::from_raw_fd(got);
            let mut none = 0;
            assert_eq!(read_fd(p, &mut none), STATUS_OK);
            assert_eq!(none, -1);
            // The duplicate reads what the pipe's write end sends.
            std::io::Write::write_all(&mut &w, b"x").unwrap();
            let mut byte = [0u8];
            assert_eq!(libc::read(got.as_raw_fd(), byte.as_mut_ptr().cast(), 1), 1);
            assert_eq!(&byte, b"x");
            // An int read as a descriptor is refused.
            set_data_position(p, 0);
            write_i32(p, 1);
            write_i32(p, 5);
            set_data_position(p, 0);
            assert_eq!(read_fd(p, &mut none), STATUS_BAD_TYPE);
            delete(p);
        }
    }
}
