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
//! The VM's own class path (framework.jar and the shared libraries) gets a name index too
//! ([`ClassPath`]), so an app class loader asks its parent, the framework's loader, only for
//! classes it may have: the JDK's lookup of a class it lacks searches each class-path jar in
//! interpreted `ZipFile` code and throws a `ClassNotFoundException` with the loading stack,
//! and an app loads thousands of its own classes at startup: 2,200-2,800 before AntennaPod's
//! and Feeder's first frames, 12-15 us each (25-43 ms a launch, release); the index's check
//! takes ~1 us.
//!
//! Handles are `Box<ClassJar>` pointers. Translated jars are stored, not deflated; a
//! deflated entry (an older jar) is inflated once and kept until the jar is closed. Names
//! are looked up raw (UTF-8, as the translator writes them) in a [`ZipIndex`] of local
//! headers, 8 bytes per entry: a general zip reader's parsed records took 2.5 MB for
//! NewPipe's 11,500 entries, and reading the central directory on each lookup faulted 1-2
//! MB of its pages back in.

use std::ffi::c_void;
use std::fs::File;
use std::io::Read;
use std::ptr;
use std::sync::{Arc, Mutex, OnceLock};
use std::thread::JoinHandle;

use super::mapping::{Mapped, Mapping};
use super::zip_index::ZipIndex;
use jni::objects::{JClass, JObjectArray, JString, JValue};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jlong, jobject};
use jni::{JNIEnv, NativeMethod};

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
    if let Err(e) = env.register_native_methods(CLASS_JAR, &[has]) {
        return match e {
            jni::errors::Error::JavaException => env.exception_clear(),
            e => Err(e),
        };
    }
    let may_have = NativeMethod {
        name: "nativeFrameworkMayHave".into(),
        sig: "(Ljava/lang/String;)Z".into(),
        fn_ptr: framework_may_have as *mut c_void,
    };
    match env.register_native_methods(CLASS_JAR, &[may_have]) {
        Err(jni::errors::Error::JavaException) => env.exception_clear(),
        Err(e) => Err(e),
        Ok(()) => {
            ClassPath::start(env);
            Ok(())
        }
    }
}

/// What the framework's class loader may hold: hashes of the `.class` entries of the VM's
/// class path jars and of the packages of the JDK's modules, each sorted. A hash is no proof
/// that a class is there (two names may share one); only its absence proves that it is not.
struct ClassPath {
    classes: Vec<u64>,
    packages: Vec<u64>,
}

/// The index, once made; `None` when it could not be made (every class may be there).
static CLASS_PATH: OnceLock<Option<ClassPath>> = OnceLock::new();
/// The thread making it, started at registration: ~2 ms for framework.jar's 12,000 entries
/// and the JDK's 1,000 packages, while the launcher starts.
static INDEXING: Mutex<Option<JoinHandle<Option<ClassPath>>>> = Mutex::new(None);

impl ClassPath {
    fn start(env: &mut JNIEnv) {
        let Ok(vm) = env.get_java_vm() else {
            return;
        };
        let thread = std::thread::Builder::new()
            .name("droiduin-classpath".into())
            .spawn(move || {
                let mut env = vm.attach_current_thread().ok()?;
                let made = ClassPath::read(&mut env);
                if env.exception_check().unwrap_or(false) {
                    let _ = env.exception_clear();
                }
                made
            });
        if let Ok(t) = thread {
            *INDEXING.lock().unwrap_or_else(|e| e.into_inner()) = Some(t);
        }
    }

    fn read(env: &mut JNIEnv) -> Option<ClassPath> {
        let key = env.new_string("java.class.path").ok()?;
        let class_path = env
            .call_static_method(
                "java/lang/System",
                "getProperty",
                "(Ljava/lang/String;)Ljava/lang/String;",
                &[JValue::Object(&key)],
            )
            .and_then(|v| v.l())
            .ok()
            .filter(|v| !v.is_null())?;
        let class_path: String = env.get_string(&class_path.into()).ok()?.into();
        let mut classes = Vec::new();
        for jar in class_path.split(':').filter(|p| !p.is_empty()) {
            let map = File::open(jar).ok().and_then(|f| Mapping::new(&f).ok())?;
            let bytes = Mapped(Arc::new(map));
            let index = ZipIndex::new(bytes.as_ref()).ok()?;
            classes.extend(
                index
                    .names(bytes.as_ref())
                    .filter(|n| n.ends_with(b".class"))
                    .map(crate::jvm::fnv1a),
            );
        }
        let names: JObjectArray = env
            .call_static_method(CLASS_JAR, "modulePackages", "()[Ljava/lang/String;", &[])
            .and_then(|v| v.l())
            .ok()
            .filter(|v| !v.is_null())?
            .into();
        let count = env.get_array_length(&names).ok()?;
        let mut packages = Vec::with_capacity(count as usize);
        for i in 0..count {
            let name = env.get_object_array_element(&names, i).ok()?;
            let name: String = env.get_string(&name.into()).ok()?.into();
            packages.push(crate::jvm::fnv1a(name.as_bytes()));
        }
        Some(ClassPath::new(classes, packages))
    }

    fn new(mut classes: Vec<u64>, mut packages: Vec<u64>) -> ClassPath {
        classes.sort_unstable();
        classes.dedup();
        packages.sort_unstable();
        packages.dedup();
        ClassPath { classes, packages }
    }

    /// Whether the framework's loader may have class `name` (binary): its package is one of
    /// the JDK modules', or a class-path jar may hold it.
    fn may_have(&self, name: &str) -> bool {
        let has =
            |hashes: &[u64], bytes: &[u8]| hashes.binary_search(&crate::jvm::fnv1a(bytes)).is_ok();
        if let Some(dot) = name.rfind('.')
            && has(&self.packages, &name.as_bytes()[..dot])
        {
            return true;
        }
        let mut entry = Vec::with_capacity(name.len() + 6);
        entry.extend(name.bytes().map(|b| if b == b'.' { b'/' } else { b }));
        entry.extend_from_slice(b".class");
        has(&self.classes, &entry)
    }

    fn get() -> Option<&'static ClassPath> {
        CLASS_PATH
            .get_or_init(|| {
                let thread = INDEXING.lock().unwrap_or_else(|e| e.into_inner()).take();
                thread.and_then(|t| t.join().ok()).flatten()
            })
            .as_ref()
    }
}

/// Whether the framework's class loader may have class `name` (binary name); true when
/// unknown.
extern "system" fn framework_may_have<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    name: JString<'l>,
) -> jboolean {
    let Some(index) = ClassPath::get() else {
        return JNI_TRUE;
    };
    // SAFETY: the native's signature makes `name` a `java.lang.String`.
    let Ok(name) = (unsafe { env.get_string_unchecked(&name) }) else {
        return JNI_TRUE;
    };
    if index.may_have(&String::from(name)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

struct ClassJar {
    map: Mapped,
    index: ZipIndex,
    /// Inflated deflated entries, alive as long as the jar (buffers point into them).
    inflated: Mutex<Vec<Box<[u8]>>>,
}

impl ClassJar {
    fn open(path: &str) -> Result<ClassJar, String> {
        let err = |e: &dyn std::fmt::Display| format!("{path}: {e}");
        let file = File::open(path).map_err(|e| err(&e))?;
        let map = Mapped(Arc::new(Mapping::new(&file).map_err(|e| err(&e))?));
        let index = ZipIndex::new_local(map.as_ref()).map_err(|e| err(&e))?;
        // Lookups read local headers, next to the data they find: the central directory
        // is not read again (but by directory scans).
        map.0.release_except(0..0);
        Ok(ClassJar {
            map,
            index,
            inflated: Mutex::new(Vec::new()),
        })
    }

    /// Whether the jar has entry `name`, or, for a name ending in `/`, a directory of that
    /// name (an entry of its own or the parent of one).
    fn has(&self, name: &str) -> bool {
        let bytes = self.map.as_ref();
        if self.index.find(bytes, name).is_some() {
            return true;
        }
        // Directory lookups are rare (classpath scanners); a scan of the names is fine.
        name.ends_with('/')
            && self
                .index
                .names(bytes)
                .any(|n| n.starts_with(name.as_bytes()))
    }

    /// The bytes of entry `name`, borrowed from the mapping or the inflated entries. Its
    /// pages may be released from the process after some later finds (their bytes are read
    /// once: a class is defined, a resource streamed), and fault in again when read.
    fn find(&self, name: &str) -> Option<(*const u8, usize)> {
        let bytes = self.map.as_ref();
        let entry = self.index.find(bytes, name)?;
        if let Some(r) = entry.stored(bytes) {
            self.map.0.read_once(r.len(), 0..0);
            return Some((bytes[r.start..].as_ptr(), r.len()));
        }
        let mut out = Vec::with_capacity(usize::try_from(entry.size).unwrap_or(0).min(1 << 26));
        entry.reader(bytes).ok()?.read_to_end(&mut out).ok()?;
        let out = out.into_boxed_slice();
        let found = (out.as_ptr(), out.len());
        self.inflated
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .push(out);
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn class_path_misses_only_classes_it_lacks() {
        let index = ClassPath::new(
            vec![
                crate::jvm::fnv1a(b"android/app/Activity.class"),
                crate::jvm::fnv1a(b"Top.class"),
            ],
            vec![crate::jvm::fnv1a(b"java.lang")],
        );
        assert!(index.may_have("android.app.Activity"));
        assert!(index.may_have("Top"));
        assert!(index.may_have("java.lang.Anything"));
        assert!(!index.may_have("android.app.Fragment"));
        assert!(!index.may_have("com.example.Activity"));
        assert!(!index.may_have("java.lang.reflect.Proxy2"));
    }
}
