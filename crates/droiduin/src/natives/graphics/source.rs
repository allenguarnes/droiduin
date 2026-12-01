//! Encoded files Java hands to the decoders (`BitmapFactory`, `Typeface`,
//! `AnimatedImageDrawable`), read natively from a `FileDescriptor`, an asset or an
//! `InputStream` so the bytes never get copied into a Java array. A stream is read through a
//! small Java buffer, as AOSP's `CreateJavaInputStreamAdaptor`.
//!
//! Whole sources are read into memory ([`read_rest`], [`read_range`], [`read_stream`],
//! [`read_asset`]). A codec
//! that reads only what it needs (an image's header) reads a [`Window`] of a descriptor or an
//! asset instead, or a Java stream through [`Replay`], as AOSP hands `SkCodec` an
//! `SkFILEStream`, an `AssetStreamAdaptor` or a buffered Java stream.

use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom};
use std::mem::ManuallyDrop;
use std::ops::Range;
use std::os::fd::FromRawFd;
use std::os::unix::fs::FileExt;

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JValue};

use super::throw;
use crate::natives::os::fd_num;
use crate::natives::resources::asset_stream::AssetStream;

const IOE: &str = "java/io/IOException";

/// Borrows Java's descriptor `fd` as a `File` that is never closed here; `None` (with an
/// `IOException` pending) for an invalid one.
pub(super) fn borrow(env: &mut JNIEnv, fd: &JObject) -> Option<ManuallyDrop<File>> {
    let n = fd_num(env, fd);
    if n < 0 {
        throw(env, IOE, "invalid file descriptor");
        return None;
    }
    // SAFETY: `n` is open while Java's FileDescriptor is; `ManuallyDrop` never closes it.
    Some(ManuallyDrop::new(unsafe { File::from_raw_fd(n) }))
}

pub(super) fn io_error<T>(env: &mut JNIEnv, e: std::io::Error) -> Option<T> {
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

/// `fd` (borrowed, as [`borrow`]) and its bytes `[offset, offset + length)` within it, to
/// its end for a negative `length`, from its offset for a negative `offset`. `None` (nothing
/// pending) for a descriptor that is no regular file (a pipe can't be read by offset; a reader
/// reads it whole instead); `None` with an `IOException` pending for an invalid one.
pub(super) fn fd_range(
    env: &mut JNIEnv,
    fd: &JObject,
    offset: i64,
    length: i64,
) -> Option<(ManuallyDrop<File>, Range<u64>)> {
    let mut file = borrow(env, fd)?;
    let size = file.metadata().ok().filter(|m| m.is_file())?.len();
    let start = match u64::try_from(offset) {
        Ok(n) => n,
        Err(_) => file.stream_position().ok()?,
    };
    let end = u64::try_from(length).map_or(size, |n| start.saturating_add(n).min(size));
    Some((file, start..end.max(start)))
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

/// The rest of `stream`; `None` with an `IOException` pending on a read error.
pub(super) fn read_asset(env: &mut JNIEnv, stream: &mut AssetStream) -> Option<Vec<u8>> {
    let n = usize::try_from(stream.remaining()).unwrap_or(0);
    let mut bytes = vec![0; n];
    let mut done = 0;
    while done < n {
        match stream.read(&mut bytes[done..]) {
            Ok(0) => break,
            Ok(k) => done += k,
            Err(e) => return io_error(env, e),
        }
    }
    bytes.truncate(done);
    Some(bytes)
}

/// Bytes a [`Window`] reads by offset, leaving no position of its own behind (a descriptor is
/// read with `pread`, so Java's offset stays put).
pub(super) trait ReadAt {
    /// Reads up to `buf.len()` bytes at `offset`; 0 only at the end.
    fn read_at(&mut self, buf: &mut [u8], offset: u64) -> io::Result<usize>;
}

impl ReadAt for &File {
    fn read_at(&mut self, buf: &mut [u8], offset: u64) -> io::Result<usize> {
        FileExt::read_at(*self, buf, offset)
    }
}

/// A deflated entry inflates again from its start for a read behind its position
/// ([`AssetStream::seek`]): codecs rewind once, after sniffing the first bytes.
impl ReadAt for &mut AssetStream {
    fn read_at(&mut self, buf: &mut [u8], offset: u64) -> io::Result<usize> {
        if offset >= self.size() {
            return Ok(0);
        }
        if offset != self.pos() {
            self.seek(offset)?;
        }
        self.read(buf)
    }
}

/// Bytes `[start, end)` of a source, read and sought relative to `start`, as Skia's codecs
/// read a stream. Reads fill their buffer up to the end.
pub(super) struct Window<R> {
    inner: R,
    start: u64,
    end: u64,
    pos: u64,
}

impl<R: ReadAt> Window<R> {
    pub(super) fn new(inner: R, range: Range<u64>) -> Window<R> {
        Window {
            inner,
            start: range.start,
            end: range.end.max(range.start),
            pos: 0,
        }
    }

    fn len(&self) -> u64 {
        self.end - self.start
    }
}

impl<R: ReadAt> Read for Window<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let want = buf
            .len()
            .min(usize::try_from(self.len().saturating_sub(self.pos)).unwrap_or(usize::MAX));
        let mut n = 0;
        while n < want {
            match self.inner.read_at(&mut buf[n..want], self.start + self.pos) {
                Ok(0) => break,
                Ok(k) => {
                    n += k;
                    self.pos += k as u64;
                }
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(e) => return if n > 0 { Ok(n) } else { Err(e) },
            }
        }
        Ok(n)
    }
}

impl<R: ReadAt> Seek for Window<R> {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let pos = match to {
            SeekFrom::Start(n) => Some(n),
            SeekFrom::Current(d) => self.pos.checked_add_signed(d),
            SeekFrom::End(d) => self.len().checked_add_signed(d),
        };
        self.pos = pos.ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
        Ok(self.pos)
    }
}

/// A forward-only stream made seekable for a codec: every byte read is kept, so the codec
/// can go back (to sniff the format, then read from the start). Only what the codec reads
/// is read, which for an image's header is its first kilobytes.
pub(super) struct Replay<R> {
    inner: R,
    bytes: Vec<u8>,
    pos: usize,
    end: bool,
}

/// What [`Replay`] reads from the stream at a time, at most.
const REPLAY_CHUNK: usize = 16 * 1024;

impl<R: Read> Replay<R> {
    pub(super) fn new(inner: R) -> Replay<R> {
        Replay {
            inner,
            bytes: Vec::new(),
            pos: 0,
            end: false,
        }
    }

    /// Reads more of the stream into `bytes`; false at its end (or once it failed).
    fn fill(&mut self) -> io::Result<bool> {
        if self.end {
            return Ok(false);
        }
        let at = self.bytes.len();
        self.bytes.resize(at + REPLAY_CHUNK, 0);
        let n = self.inner.read(&mut self.bytes[at..]);
        self.bytes.truncate(at + *n.as_ref().unwrap_or(&0));
        match n {
            Ok(0) => {
                self.end = true;
                Ok(false)
            }
            Ok(_) => Ok(true),
            Err(e) => {
                self.end = true;
                Err(e)
            }
        }
    }
}

impl<R: Read> Read for Replay<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let mut n = 0;
        while n < buf.len() {
            if self.pos == self.bytes.len() && !self.fill()? {
                break;
            }
            let k = (buf.len() - n).min(self.bytes.len() - self.pos);
            buf[n..n + k].copy_from_slice(&self.bytes[self.pos..self.pos + k]);
            n += k;
            self.pos += k;
        }
        Ok(n)
    }
}

impl<R: Read> Seek for Replay<R> {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let target = match to {
            SeekFrom::Start(n) => Some(n),
            SeekFrom::Current(d) => (self.pos as u64).checked_add_signed(d),
            SeekFrom::End(d) => {
                while self.fill()? {}
                (self.bytes.len() as u64).checked_add_signed(d)
            }
        }
        .and_then(|t| usize::try_from(t).ok())
        .ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
        while self.bytes.len() < target && self.fill()? {}
        self.pos = target.min(self.bytes.len());
        Ok(self.pos as u64)
    }
}

/// Java stream `is` read through `storage` (`InputStream.read(byte[], int, int)`); a read
/// that throws leaves the exception pending and fails.
pub(super) struct JavaStream<'a, 'e> {
    pub env: &'a mut JNIEnv<'e>,
    pub is: &'a JObject<'a>,
    pub storage: &'a JByteArray<'a>,
}

impl Read for JavaStream<'_, '_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let size = self
            .env
            .get_array_length(self.storage)
            .map_err(io::Error::other)?;
        let len = buf.len().min(usize::try_from(size).unwrap_or(0)) as i32;
        loop {
            let n = self
                .env
                .call_method(
                    self.is,
                    "read",
                    "([BII)I",
                    &[
                        JValue::Object(self.storage),
                        JValue::Int(0),
                        JValue::Int(len),
                    ],
                )
                .and_then(|v| v.i())
                .map_err(io::Error::other)?;
            let Ok(n) = usize::try_from(n) else {
                return Ok(0); // -1: the end
            };
            if n == 0 && len > 0 {
                continue; // InputStream.read may return 0
            }
            // SAFETY: `u8` and `i8` have the same layout.
            let dst = unsafe { &mut *(&mut buf[..n] as *mut [u8] as *mut [i8]) };
            self.env
                .get_byte_array_region(self.storage, 0, dst)
                .map_err(io::Error::other)?;
            return Ok(n);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    /// A reader handing out at most 3 bytes per read, as a stream may.
    struct Trickle(Cursor<Vec<u8>>);

    impl Read for Trickle {
        fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            let n = buf.len().min(3);
            self.0.read(&mut buf[..n])
        }
    }

    #[test]
    fn replay_reads_back_what_it_read() {
        let data: Vec<u8> = (0..100_000u32).map(|i| (i % 251) as u8).collect();
        let mut r = Replay::new(Trickle(Cursor::new(data.clone())));
        let mut buf = [0; 32];
        r.read_exact(&mut buf).unwrap();
        assert_eq!(buf[..], data[..32]);
        // Only what was asked for (and the reads it took) is kept.
        assert!(r.bytes.len() <= REPLAY_CHUNK);
        r.rewind().unwrap();
        let mut all = Vec::new();
        r.read_to_end(&mut all).unwrap();
        assert_eq!(all, data);
        assert_eq!(r.seek(SeekFrom::End(-1)).unwrap(), 99_999);
        assert_eq!(r.seek(SeekFrom::Start(200_000)).unwrap(), 100_000);
    }

    #[test]
    fn window_reads_its_range() {
        struct Bytes(Vec<u8>);
        impl ReadAt for Bytes {
            fn read_at(&mut self, buf: &mut [u8], offset: u64) -> io::Result<usize> {
                let at = (offset as usize).min(self.0.len());
                let n = buf.len().min(self.0.len() - at).min(5);
                buf[..n].copy_from_slice(&self.0[at..at + n]);
                Ok(n)
            }
        }
        let mut w = Window::new(Bytes((0..50).collect()), 10..30);
        let mut all = Vec::new();
        w.read_to_end(&mut all).unwrap();
        assert_eq!(all, (10..30).collect::<Vec<u8>>());
        w.seek(SeekFrom::Start(15)).unwrap();
        let mut buf = [0; 8];
        assert_eq!(w.read(&mut buf).unwrap(), 5);
        assert_eq!(buf[..5], [25, 26, 27, 28, 29]);
        assert_eq!(w.seek(SeekFrom::End(-2)).unwrap(), 18);
    }
}
