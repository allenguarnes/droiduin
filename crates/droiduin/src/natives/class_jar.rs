//! Natives of `dalvik.system.ClassJar`: a class loader's jar of translated classes, mapped
//! whole, its `.class` entries handed to `ClassLoader.defineClass` as direct `ByteBuffer`s
//! over the mapping. The JDK's `ZipFile` path costs a Java central-directory parse, a
//! stream, a `byte[]` and a copy into the VM per class; this one maps once and copies
//! nothing (the VM reads the bytes only for the CDS checksum when the class is archived).
//!
//! Handles are `Box<ClassJar>` pointers. Translated jars are stored, not deflated; a
//! deflated entry (an older jar) is inflated once and kept until the jar is closed.

use std::ffi::c_void;
use std::fs::File;
use std::io::{Cursor, Read};
use std::ptr;
use std::sync::{Arc, Mutex};

use jni::objects::{JClass, JString};
use jni::sys::{jlong, jobject};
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
    )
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
        Ok(ClassJar {
            map,
            zip: Mutex::new(Zip {
                archive,
                inflated: Vec::new(),
            }),
        })
    }

    /// The bytes of entry `name`, borrowed from the mapping or the inflated entries.
    fn find(&self, name: &str) -> Option<(*const u8, usize)> {
        let mut zip = self.zip.lock().unwrap_or_else(|e| e.into_inner());
        let i = zip.archive.index_for_name(name)?;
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

/// A direct buffer over entry `name` (`a/b/C.class`), or null if there is none. Valid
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

extern "system" fn close<'l>(_: JNIEnv<'l>, _: JClass<'l>, handle: jlong) {
    if handle != 0 {
        // SAFETY: `handle` came from `open` and is closed once.
        drop(unsafe { Box::from_raw(handle as *mut ClassJar) });
    }
}
