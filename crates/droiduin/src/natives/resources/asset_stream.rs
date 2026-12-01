//! Opened assets (AOSP `Asset` behind `AssetManager.AssetInputStream`): an APK entry read
//! straight from the mapped APK, a stored entry copied out of the mapping and a deflated one
//! inflated as it is read, so the whole entry is never copied. A backward seek in a deflated
//! entry inflates it again from its start, as AOSP's `StreamingZipInflater`.
//!
//! Natives `nativeOpenAsset`, `nativeAssetRead`, `nativeAssetReadChar`, `nativeAssetSeek`,
//! `nativeAssetGetLength`, `nativeAssetGetRemainingLength` and `nativeAssetDestroy` follow
//! AOSP `core/jni/android_util_AssetManager.cpp`. A handle is a `Box<AssetStream>`; Java
//! serializes the calls on one stream (its methods are synchronized) and destroys it once.
//! `BitmapFactory` and `AnimatedImageDrawable` read a stream's entry natively through its
//! handle ([`stream`], [`AssetStream::stored`]), as AOSP's `nativeDecodeAsset`.

use std::ffi::c_void;
use std::io;
use std::ops::Range;

use flate2::{Decompress, FlushDecompress, Status};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jint, jlong};
use jni::{JNIEnv, NativeMethod};

use super::super::mapping::Mapped;
use super::{ASSET_MANAGER, assets, search_cookie, throw, throw_open};

/// One opened entry and the read position in its uncompressed bytes.
pub(crate) struct AssetStream {
    /// The APK; kept mapped while the stream lives.
    map: Mapped,
    /// The bytes of `map` kept mapped when read pages are dropped (`resources.arsc`).
    keep: Range<usize>,
    /// The entry's data in `map`, as stored (compressed for a deflated entry).
    data: Range<usize>,
    /// The uncompressed size.
    size: u64,
    pos: u64,
    /// For a deflated entry: its inflater, at `pos` (`total_in` bytes of `data` consumed).
    inflater: Option<Decompress>,
}

impl AssetStream {
    pub(super) fn new(
        map: Mapped,
        keep: Range<usize>,
        data: Range<usize>,
        size: u64,
        deflated: bool,
    ) -> AssetStream {
        AssetStream {
            map,
            keep,
            data,
            size,
            pos: 0,
            inflater: deflated.then(|| Decompress::new(false)),
        }
    }

    pub(crate) fn remaining(&self) -> u64 {
        self.size - self.pos
    }

    /// The read position in the uncompressed bytes.
    pub(crate) fn pos(&self) -> u64 {
        self.pos
    }

    /// The uncompressed size.
    pub(crate) fn size(&self) -> u64 {
        self.size
    }

    /// A stored entry's bytes from the position to its end, in the mapped APK; `None` for a
    /// deflated one.
    pub(crate) fn stored(&self) -> Option<(Mapped, Range<usize>)> {
        if self.inflater.is_some() {
            return None;
        }
        let start = self.data.start + usize::try_from(self.pos).ok()?;
        Some((self.map.clone(), start..self.data.end))
    }

    /// Reads up to `buf.len()` bytes at the position; 0 only at the end (or for an empty
    /// `buf`).
    pub(crate) fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let want = buf
            .len()
            .min(usize::try_from(self.remaining()).unwrap_or(usize::MAX));
        let buf = &mut buf[..want];
        let bytes = &self.map.as_ref()[self.data.clone()];
        let consumed = match &mut self.inflater {
            None => {
                let at = self.pos as usize;
                buf.copy_from_slice(&bytes[at..at + want]);
                want
            }
            Some(z) => {
                let in_before = z.total_in();
                let mut n = 0;
                while n < want {
                    let (i, o) = (z.total_in(), z.total_out());
                    let status = z
                        .decompress(&bytes[i as usize..], &mut buf[n..], FlushDecompress::None)
                        .map_err(io::Error::other)?;
                    n += (z.total_out() - o) as usize;
                    if n < want
                        && (status == Status::StreamEnd || (z.total_in(), z.total_out()) == (i, o))
                    {
                        return Err(io::Error::new(
                            io::ErrorKind::UnexpectedEof,
                            "truncated zip entry",
                        ));
                    }
                }
                (z.total_in() - in_before) as usize
            }
        };
        self.map.0.read_once(consumed, self.keep.clone());
        self.pos += want as u64;
        Ok(want)
    }

    /// Moves to `target` (at most the size); a deflated entry inflates up to it.
    pub(crate) fn seek(&mut self, target: u64) -> io::Result<()> {
        if let Some(z) = &mut self.inflater {
            if target < self.pos {
                z.reset(false);
                self.pos = 0;
            }
            let mut scratch = [0u8; 16 * 1024];
            while self.pos < target {
                let n = (target - self.pos).min(scratch.len() as u64) as usize;
                self.read(&mut scratch[..n])?;
            }
        }
        self.pos = target;
        Ok(())
    }
}

/// Binds the asset stream natives of `AssetManager`.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    macro_rules! m {
        ($name:literal, $sig:literal, $f:expr) => {
            NativeMethod {
                name: $name.into(),
                sig: $sig.into(),
                fn_ptr: $f as *mut c_void,
            }
        };
    }
    env.register_native_methods(
        ASSET_MANAGER,
        &[
            m!("nativeOpenAsset", "(JILjava/lang/String;)J", open),
            m!("nativeAssetDestroy", "(J)V", destroy),
            m!("nativeAssetReadChar", "(J)I", read_char),
            m!("nativeAssetRead", "(J[BII)I", read),
            m!("nativeAssetSeek", "(JJI)J", seek),
            m!("nativeAssetGetLength", "(J)J", length),
            m!("nativeAssetGetRemainingLength", "(J)J", remaining),
        ],
    )
}

/// The stream behind handle `h`.
///
/// # Safety
/// `h` comes from [`open`], [`destroy`] has not run for it, and no other call on it runs
/// at the same time (Java's stream synchronizes and zeroes its handle on close).
pub(crate) unsafe fn stream<'a>(h: jlong) -> &'a mut AssetStream {
    // SAFETY: per the function contract.
    unsafe { &mut *(h as *mut AssetStream) }
}

/// Opens APK entry `path` (cookie 0: the first APK that has it, app first); throws
/// `FileNotFoundException` for a missing one.
extern "system" fn open(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    cookie: jint,
    path: JString,
) -> jlong {
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return 0;
    };
    // SAFETY: Java passes its live AssetManager handle.
    match unsafe { assets(h) }.open_stream(search_cookie(cookie), &path) {
        Ok(s) => Box::into_raw(Box::new(s)) as jlong,
        Err(e) => {
            throw_open(&mut env, &path, e);
            0
        }
    }
}

extern "system" fn destroy(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: `h` came from `Box::into_raw` in `open`; Java destroys it once.
        drop(unsafe { Box::from_raw(h as *mut AssetStream) });
    }
}

/// The next byte, or -1 at the end.
extern "system" fn read_char(mut env: JNIEnv, _: JClass, h: jlong) -> jint {
    let mut b = [0u8];
    // SAFETY: see `stream`.
    match unsafe { stream(h) }.read(&mut b) {
        Ok(1) => jint::from(b[0]),
        Ok(_) => -1,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e.to_string());
            -1
        }
    }
}

/// Reads into `b[off..off + len]` straight from the entry: the count, -1 at the end.
extern "system" fn read(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    b: JByteArray,
    off: jint,
    len: jint,
) -> jint {
    if len == 0 {
        return 0;
    }
    let size = env.get_array_length(&b).unwrap_or(0);
    if off < 0 || len < 0 || off > size - len {
        throw(&mut env, "java/lang/IndexOutOfBoundsException", "");
        return -1;
    }
    // SAFETY: see `stream`.
    let s = unsafe { stream(h) };
    let n = (len as u64).min(s.remaining()) as usize;
    if n == 0 {
        return -1;
    }
    // Through a small buffer: a critical region would hold off GC while a large read inflates.
    let mut buf = [0u8; 16 * 1024];
    let mut done = 0;
    while done < n {
        let k = (n - done).min(buf.len());
        if let Err(e) = s.read(&mut buf[..k]) {
            throw(&mut env, "java/io/IOException", &e.to_string());
            return -1;
        }
        // SAFETY: `u8` and `i8` (jbyte) have the same layout.
        let chunk = unsafe { &*(&buf[..k] as *const [u8] as *const [i8]) };
        if env
            .set_byte_array_region(&b, off + done as jint, chunk)
            .is_err()
        {
            return -1;
        }
        done += k;
    }
    n as jint
}

/// Moves by `offset` from the position (`whence` 0), the start (< 0) or the end (> 0); the
/// new position, or -1 (nothing moved) when it would be outside the entry, as AOSP.
extern "system" fn seek(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    offset: jlong,
    whence: jint,
) -> jlong {
    // SAFETY: see `stream`.
    let s = unsafe { stream(h) };
    let base = match whence {
        0 => s.pos as i64,
        w if w < 0 => 0,
        _ => s.size as i64,
    };
    let Some(target) = base
        .checked_add(offset)
        .filter(|&t| (0..=s.size as i64).contains(&t))
    else {
        return -1;
    };
    match s.seek(target as u64) {
        Ok(()) => target,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e.to_string());
            -1
        }
    }
}

extern "system" fn length(_: JNIEnv, _: JClass, h: jlong) -> jlong {
    // SAFETY: see `stream`.
    unsafe { stream(h) }.size as jlong
}

extern "system" fn remaining(_: JNIEnv, _: JClass, h: jlong) -> jlong {
    // SAFETY: see `stream`.
    unsafe { stream(h) }.remaining() as jlong
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    use super::super::super::mapping::Mapping;

    /// A stream over `contents` stored or deflated in a file mapped as the APK would be.
    fn stream_of(contents: &[u8], deflated: bool) -> AssetStream {
        let data = if deflated {
            let mut e =
                flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::default());
            e.write_all(contents).unwrap();
            e.finish().unwrap()
        } else {
            contents.to_vec()
        };
        let mut file = tempfile_in_target();
        file.write_all(b"head").unwrap();
        file.write_all(&data).unwrap();
        let map = Mapped(std::sync::Arc::new(Mapping::new(&file).unwrap()));
        AssetStream::new(
            map,
            0..0,
            4..4 + data.len(),
            contents.len() as u64,
            deflated,
        )
    }

    fn tempfile_in_target() -> std::fs::File {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/tmp");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join(format!(
            "asset-stream-{}-{:?}",
            std::process::id(),
            std::thread::current().id()
        ));
        let f = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(true)
            .open(&path)
            .unwrap();
        std::fs::remove_file(&path).unwrap();
        f
    }

    #[test]
    fn reads_and_seeks_stored_and_deflated() {
        let contents: Vec<u8> = (0..100_000u32).map(|i| (i * 7 % 251) as u8).collect();
        for deflated in [false, true] {
            let mut s = stream_of(&contents, deflated);
            let mut buf = vec![0; 40_000];
            assert_eq!(s.read(&mut buf).unwrap(), 40_000);
            assert_eq!(buf[..], contents[..40_000]);
            s.seek(90_000).unwrap();
            assert_eq!(s.read(&mut buf).unwrap(), 10_000);
            assert_eq!(buf[..10_000], contents[90_000..]);
            assert_eq!((s.remaining(), s.read(&mut buf).unwrap()), (0, 0));
            s.seek(5).unwrap(); // backwards: a deflated entry inflates again
            assert_eq!(s.read(&mut buf[..3]).unwrap(), 3);
            assert_eq!(buf[..3], contents[5..8]);
        }
    }
}
