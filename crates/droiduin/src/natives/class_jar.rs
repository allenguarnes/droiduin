//! Natives of `dalvik.system.ClassJar`: a class loader's jar of translated classes, mapped
//! whole, its `.class` entries handed to `ClassLoader.defineClass` as direct `ByteBuffer`s
//! over the mapping. The JDK's `ZipFile` path costs a Java central-directory parse, a
//! stream, a `byte[]` and a copy into the VM per class; this one maps once and copies
//! nothing. The VM reads a class's bytes once (archived classes too, for the cache's
//! checksum), so after the define they are released from the process's RSS
//! ([`Mapping::read_once`]), as is the central directory once indexed: of a settled NewPipe's
//! 19 MB of resident jar pages, 10 MB were defined classes, 8 MB their neighbours mapped by
//! fault-around and 1 MB the central directory.
//! The same name index answers the loader's resource lookups (`nativeHas`), so the jar is
//! never opened a second time for `getResource`.
//!
//! Handles are `Box<ClassJar>` pointers. Translated jars are stored, not deflated; a
//! deflated entry (an older jar) is inflated once and kept until the jar is closed. Names
//! are looked up raw (UTF-8, as the translator writes them): the zip crate's decoded lookup
//! scans every entry on a miss, and class probes miss often.

use std::ffi::c_void;
use std::fs::File;
use std::io::{Cursor, Read};
use std::ptr;
use std::sync::{Arc, Mutex};

use jni::objects::{JClass, JString};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jlong, jobject};
use jni::{JNIEnv, NativeMethod};
use zip::{CompressionMethod, ZipArchive};

use super::mapping::{Mapped, Mapping};

const CLASS_JAR: &str = "dalvik/system/ClassJar";

/// Binds the natives; skipped for a framework without `ClassJar` (an older framework.jar).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CLASS_JAR) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        CLASS_JAR,
        &[
            NativeMethod {
                name: "nativeOpen".into(),
                sig: "(Ljava/lang/String;)J".into(),
                fn_ptr: open as *mut c_void,
            },
            NativeMethod {
                name: "nativeFind".into(),
                sig: "(JLjava/lang/String;)Ljava/nio/ByteBuffer;".into(),
                fn_ptr: find as *mut c_void,
            },
            NativeMethod {
                name: "nativeClose".into(),
                sig: "(J)V".into(),
                fn_ptr: close as *mut c_void,
            },
        ],
    )?;
    // Separately: a framework.jar from before resource lookups went through here lacks it.
    let has = NativeMethod {
        name: "nativeHas".into(),
        sig: "(JLjava/lang/String;)Z".into(),
        fn_ptr: has as *mut c_void,
    };
    match env.register_native_methods(CLASS_JAR, &[has]) {
        Err(jni::errors::Error::JavaException) => env.exception_clear(),
        r => r,
    }
}

struct ClassJar {
    map: Mapped,
    zip: Mutex<Zip>,
}

struct Zip {
    archive: ZipArchive<Cursor<Mapped>>,
    /// Inflated deflated entries, alive as long as the jar (buffers point into them).
    inflated: Vec<Box<[u8]>>,
}

impl ClassJar {
    fn open(path: &str) -> Result<ClassJar, String> {
        let err = |e: &dyn std::fmt::Display| format!("{path}: {e}");
        let file = File::open(path).map_err(|e| err(&e))?;
        let map = Mapped(Arc::new(Mapping::new(&file).map_err(|e| err(&e))?));
        let archive = ZipArchive::new(Cursor::new(map.clone())).map_err(|e| err(&e))?;
        // The central directory is in `archive`'s index now.
        map.0.release_except(0..0);
        Ok(ClassJar {
            map,
            zip: Mutex::new(Zip {
                archive,
                inflated: Vec::new(),
            }),
        })
    }

    /// Whether the jar has entry `name`, or, for a name ending in `/`, a directory of that
    /// name (an entry of its own or the parent of one).
    fn has(&self, name: &str) -> bool {
        let zip = self.zip.lock().unwrap_or_else(|e| e.into_inner());
        if zip.archive.index_for_name_raw(name.as_bytes()).is_some() {
            return true;
        }
        // Directory lookups are rare (classpath scanners); a scan of the names is fine.
        name.ends_with('/')
            && zip
                .archive
                .file_names_raw()
                .any(|n| n.starts_with(name.as_bytes()))
    }

    /// The bytes of entry `name`, borrowed from the mapping or the inflated entries. Its
    /// pages may be released from the process after some later finds (their bytes are read
    /// once: a class is defined, a resource streamed), and fault in again when read.
    fn find(&self, name: &str) -> Option<(*const u8, usize)> {
        let mut zip = self.zip.lock().unwrap_or_else(|e| e.into_inner());
        let i = zip.archive.index_for_name_raw(name.as_bytes())?;
        let stored = {
            let raw = zip.archive.by_index_raw(i).ok()?;
            match (raw.compression(), raw.data_start()) {
                (CompressionMethod::Stored, Some(start)) => {
                    let start = usize::try_from(start).ok()?;
                    let end = start.checked_add(usize::try_from(raw.size()).ok()?)?;
                    Some(start..end).filter(|r| r.end <= self.map.as_ref().len())
                }
                _ => None,
            }
        };
        if let Some(r) = stored {
            self.map.0.read_once(r.len(), 0..0);
            return Some((self.map.as_ref()[r.start..].as_ptr(), r.len()));
        }
        let mut bytes = Vec::new();
        zip.archive.by_index(i).ok()?.read_to_end(&mut bytes).ok()?;
        let bytes = bytes.into_boxed_slice();
        let found = (bytes.as_ptr(), bytes.len());
        zip.inflated.push(bytes);
        Some(found)
    }
}

/// Opens the jar at `path`; throws `IOException` on failure.
extern "system" fn open<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, path: JString<'l>) -> jlong {
    let jar = match env.get_string(&path) {
        Ok(p) => ClassJar::open(&String::from(p)),
        Err(_) => return 0,
    };
    match jar {
        Ok(jar) => Box::into_raw(Box::new(jar)) as jlong,
        Err(e) => {
            let _ = env.throw_new("java/io/IOException", e);
            0
        }
    }
}

/// A direct buffer over entry `name` (`a/b/C.class`, or any resource), or null if there is none. Valid
/// until `nativeClose`.
extern "system" fn find<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    name: JString<'l>,
) -> jobject {
    // SAFETY: `handle` came from `open` and Java calls `close` only after its last `find`.
    let jar = unsafe { &*(handle as *const ClassJar) };
    let Ok(name) = env.get_string(&name) else {
        return ptr::null_mut();
    };
    let Some((data, len)) = jar.find(&String::from(name)) else {
        return ptr::null_mut();
    };
    // SAFETY: `len` bytes at `data` stay mapped (or boxed in `inflated`) until the jar is
    // closed; the buffer is read-only to Java's defineClass.
    unsafe { env.new_direct_byte_buffer(data.cast_mut(), len) }
        .map(|b| b.into_raw())
        .unwrap_or(ptr::null_mut())
}

/// Whether the jar has entry (or directory) `name`.
extern "system" fn has<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    name: JString<'l>,
) -> jboolean {
    // SAFETY: `handle` came from `open` and Java calls `close` only after its last `has`.
    let jar = unsafe { &*(handle as *const ClassJar) };
    let Ok(name) = env.get_string(&name) else {
        return JNI_FALSE;
    };
    if jar.has(&String::from(name)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

extern "system" fn close<'l>(_: JNIEnv<'l>, _: JClass<'l>, handle: jlong) {
    if handle != 0 {
        // SAFETY: `handle` came from `open` and is closed once.
        drop(unsafe { Box::from_raw(handle as *mut ClassJar) });
    }
}
