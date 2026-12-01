//! Encoded files Java hands to the decoders (`BitmapFactory`, `Typeface`), read natively from a
//! `FileDescriptor` or an `InputStream` so the bytes never get copied into a Java array. A
//! stream is read through a small Java buffer, as AOSP's `CreateJavaInputStreamAdaptor`.

use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::mem::ManuallyDrop;
use std::os::fd::FromRawFd;
use std::os::unix::fs::FileExt;

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JValue};

use super::throw;
use crate::natives::os::fd_num;

const IOE: &str = "java/io/IOException";

/// Borrows Java's descriptor `fd` as a `File` that is never closed here; `None` (with an
/// `IOException` pending) for an invalid one.
fn borrow(env: &mut JNIEnv, fd: &JObject) -> Option<ManuallyDrop<File>> {
    let n = fd_num(env, fd);
    if n < 0 {
        throw(env, IOE, "invalid file descriptor");
        return None;
    }
    // SAFETY: `n` is open while Java's FileDescriptor is; `ManuallyDrop` never closes it.
    Some(ManuallyDrop::new(unsafe { File::from_raw_fd(n) }))
}

fn io_error(env: &mut JNIEnv, e: std::io::Error) -> Option<Vec<u8>> {
    throw(env, IOE, &e.to_string());
    None
}

/// The bytes of `fd` from its offset to its end. With `keep_offset` the offset is put back
/// afterwards, else it is left at the end; a descriptor that can't seek (a pipe) is read to
/// its end either way. `None` with an `IOException` pending on a read error.
pub(super) fn read_rest(env: &mut JNIEnv, fd: &JObject, keep_offset: bool) -> Option<Vec<u8>> {
    let mut file = borrow(env, fd)?;
    let start = file.stream_position().ok();
    let mut bytes = Vec::new();
    // `read_to_end` sizes the buffer from the file's size: one allocation for a file.
    if let Err(e) = file.read_to_end(&mut bytes) {
        return io_error(env, e);
    }
    if let (true, Some(start)) = (keep_offset, start)
        && let Err(e) = file.seek(SeekFrom::Start(start))
    {
        return io_error(env, e);
    }
    Some(bytes)
}

/// Bytes `[offset, offset + length)` of `fd` (to its end for a negative `length`), read
/// without moving its offset. `None` with an `IOException` pending if they can't all be read.
pub(super) fn read_range(
    env: &mut JNIEnv,
    fd: &JObject,
    offset: i64,
    length: i64,
) -> Option<Vec<u8>> {
    let file = borrow(env, fd)?;
    let (Ok(offset), size) = (u64::try_from(offset), file.metadata().map(|m| m.len())) else {
        throw(env, IOE, "bad range");
        return None;
    };
    let length = match (u64::try_from(length), size) {
        (Ok(n), _) => n,
        (Err(_), Ok(size)) if size >= offset => size - offset,
        (Err(_), Err(e)) => return io_error(env, e),
        _ => {
            throw(env, IOE, "bad range");
            return None;
        }
    };
    let Ok(n) = usize::try_from(length) else {
        throw(env, IOE, "bad range");
        return None;
    };
    let mut bytes = vec![0; n];
    match file.read_exact_at(&mut bytes, offset) {
        Ok(()) => Some(bytes),
        Err(e) => io_error(env, e),
    }
}

/// The rest of Java stream `is`, read through `storage` (`InputStream.read(byte[])`, which
/// may also return 0). `None` with the stream's exception pending if a read throws.
pub(super) fn read_stream(env: &mut JNIEnv, is: &JObject, storage: &JByteArray) -> Option<Vec<u8>> {
    let mut bytes = Vec::new();
    loop {
        let n = env
            .call_method(is, "read", "([B)I", &[JValue::Object(storage)])
            .and_then(|v| v.i())
            .ok()?;
        let Ok(n) = usize::try_from(n) else {
            return Some(bytes); // -1: the end
        };
        let at = bytes.len();
        bytes.resize(at + n, 0);
        // SAFETY: `u8` and `i8` have the same layout.
        let dst = unsafe { &mut *(&mut bytes[at..] as *mut [u8] as *mut [i8]) };
        env.get_byte_array_region(storage, 0, dst).ok()?;
    }
}
