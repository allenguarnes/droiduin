//! Natives of `dalvik.system.DexTranslator`: dex loaded at runtime (`DexClassLoader`,
//! `PathClassLoader`, `InMemoryDexClassLoader`, `DexFile`) translated to a jar of JVM
//! classes in-process, with the install-time pipeline (`crate::translate`).
//!
//! An installed package's `base.apk` (or isolated split) loaded alone (an app loading its
//! plugin's code) uses the package's install-time jar when that is current and was translated with every class
//! it uses at hand (no `classes.jar.partial`, see `crate::translate::AppJar`), or when the
//! package is a Droiduin component (microG: see [`installed_jar`]). Otherwise the jar is
//! cached as `<cache dir>/v<translator version>/<key>.jar`, the key a hash of the inputs'
//! content (for a zip, the size and CRC-32 of each `classes*.dex`; for a bare dex or a
//! buffer, its bytes), so a second load of the same code is a jar read; the first load in a
//! process removes other translator versions' jars. Classes the dex files do not define are
//! looked up through the new loader's parent.

use std::{
    ffi::c_void,
    fs::{self, File},
    io::Read,
    path::{Path, PathBuf},
    ptr,
    sync::{
        Once,
        atomic::{AtomicU32, Ordering::Relaxed},
    },
    time::Instant,
};

use dex2class::{TRANSLATOR_VERSION, dex::Dex};
use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JByteBuffer, JClass, JObject, JObjectArray, JString},
    sys::{jclass, jstring},
};

use crate::{
    Result,
    jvm::{JvmClassInfo, fnv1a},
    translate::{AppJar, read_dexes, split_jar, stamp, translate_dexes},
};

const DEX_TRANSLATOR: &str = "dalvik/system/DexTranslator";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(DEX_TRANSLATOR) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        DEX_TRANSLATOR,
        &[
            NativeMethod {
                name: "nativeTranslate".into(),
                sig: "([Ljava/lang/String;[[BLjava/lang/ClassLoader;Ljava/lang/String;)\
                      Ljava/lang/String;"
                    .into(),
                fn_ptr: translate as *mut c_void,
            },
            NativeMethod {
                name: "nativeDefineClass".into(),
                sig: "(Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/nio/ByteBuffer;)\
                      Ljava/lang/Class;"
                    .into(),
                fn_ptr: define_class as *mut c_void,
            },
        ],
    )
}

/// One input of a loader: a dex, jar or APK file, or the bytes of a dex.
enum Input {
    File(PathBuf),
    Bytes(Vec<u8>),
}

/// The jar of `paths`' (or else `buffers`') classes in `cache_dir`, translating them unless
/// cached; `parent` answers for the classes they do not define. Throws `IOException` on
/// failure.
extern "system" fn translate<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    paths: JObjectArray<'l>,
    buffers: JObjectArray<'l>,
    parent: JObject<'l>,
    cache_dir: JString<'l>,
) -> jstring {
    let result = read_inputs(&mut env, &paths, &buffers).and_then(|inputs| {
        let dir: String = env.get_string(&cache_dir)?.into();
        let vm = env.get_java_vm()?;
        let parent = env.new_global_ref(&parent)?;
        cached_jar(&inputs, Path::new(&dir), || {
            JvmClassInfo::with_loader(vm, parent)
        })
    });
    match result.and_then(|jar| Ok(env.new_string(jar.to_string_lossy())?)) {
        Ok(s) => s.into_raw(),
        Err(e) => {
            if !env.exception_check().unwrap_or(true) {
                let _ = env.throw_new("java/io/IOException", e.to_string());
            }
            ptr::null_mut()
        }
    }
}

/// `loader.defineClass(name, bytes)` for any loader (`DexFile.loadClass`), or the class
/// `loader` already has, as ART's `DexFile.defineClassNative` returns it. `name` is binary
/// (`a.b.C`) and `bytes` a direct buffer; throws as `defineClass` does.
extern "system" fn define_class<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    loader: JObject<'l>,
    name: JString<'l>,
    bytes: JByteBuffer<'l>,
) -> jclass {
    let result = (|| -> jni::errors::Result<_> {
        if !loader.is_null() {
            let loaded = env
                .call_method(
                    &loader,
                    "findLoadedClass",
                    "(Ljava/lang/String;)Ljava/lang/Class;",
                    &[(&name).into()],
                )?
                .l()?;
            if !loaded.is_null() {
                return Ok(JClass::from(loaded));
            }
        }
        let name = String::from(env.get_string(&name)?).replace('.', "/");
        let len = env.get_direct_buffer_capacity(&bytes)?;
        let data = env.get_direct_buffer_address(&bytes)?;
        // SAFETY: a direct buffer over the class jar's mapping, valid for `len` bytes while
        // the caller holds the buffer.
        let bytes = unsafe { std::slice::from_raw_parts(data, len) };
        env.define_class(name, &loader, bytes)
    })();
    result.map_or(ptr::null_mut(), |c| c.into_raw())
}

fn read_inputs(
    env: &mut JNIEnv,
    paths: &JObjectArray,
    buffers: &JObjectArray,
) -> Result<Vec<Input>> {
    let (array, files) = if paths.is_null() {
        (buffers, false)
    } else {
        (paths, true)
    };
    let n = env.get_array_length(array)?;
    let mut inputs = Vec::with_capacity(n as usize);
    for i in 0..n {
        let element = env.get_object_array_element(array, i)?;
        inputs.push(if files {
            Input::File(String::from(env.get_string(&JString::from(element))?).into())
        } else {
            Input::Bytes(env.convert_byte_array(JByteArray::from(element))?)
        });
    }
    Ok(inputs)
}

/// The cached jar of `inputs` in `dir`, translated first (with the class info `host`
/// makes) if missing.
fn cached_jar(
    inputs: &[Input],
    dir: &Path,
    host: impl FnOnce() -> JvmClassInfo,
) -> Result<PathBuf> {
    let t0 = Instant::now();
    let dir = &version_dir(dir);
    if let [Input::File(apk)] = inputs
        && let Some(jar) = installed_jar(apk)
    {
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: dex load {} installed, {} us",
                jar.display(),
                t0.elapsed().as_micros()
            );
        }
        return Ok(jar);
    }
    let jar = dir.join(format!("{:016x}.jar", key(inputs)?));
    if jar.is_file() {
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: dex load {} cached, {} us",
                jar.display(),
                t0.elapsed().as_micros()
            );
        }
        return Ok(jar);
    }
    let mut dexes: Vec<Dex> = Vec::new();
    for input in inputs {
        match input {
            Input::File(path) => dexes.extend(read_dexes(path)?),
            Input::Bytes(bytes) => dexes.push(Dex::parse(bytes)?),
        }
    }
    fs::create_dir_all(dir)?;
    // A name of its own per translation, renamed into place when complete: loaders in
    // this or another process may translate the same input at once.
    static SEQ: AtomicU32 = AtomicU32::new(0);
    let tmp = jar.with_extension(format!(
        "tmp{}-{}",
        std::process::id(),
        SEQ.fetch_add(1, Relaxed)
    ));
    let result = translate_dexes(&dexes, &tmp, &host()).and_then(|()| Ok(fs::rename(&tmp, &jar)?));
    if result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    result?;
    let classes: usize = dexes.iter().map(|d| d.classes.len()).sum();
    if crate::run::verbose() {
        eprintln!(
            "I/droiduin: dex load {} cold, {classes} classes in {} ms",
            jar.display(),
            t0.elapsed().as_millis()
        );
    }
    Ok(jar)
}

/// The install-time jar of `apk` when it is an installed package's `base.apk` and the jar is
/// current and complete (one translated with shared libraries is not: this loader's parents
/// decide what it sees). The package's own code loader in other apps takes a partial one too
/// (`natives::packages`).
///
/// A Droiduin component's (microG's, installed by the hub's Components page) is taken
/// whatever this loader's parent, so the apps that load its code share one translation
/// instead of 38,000 classes and 120 MB each. Inexact, knowingly: microG's dynamite loader
/// (`DynamiteContextFactory`) puts the calling app's classes under it, and 35 of microG's
/// classes would translate differently seeing them: 33 of Cronet's (`org.chromium.net.impl`,
/// `org.chromium.net.urlconnection`, which use the app's `org.chromium.net` API classes, missing
/// at install) and volley's `BaseHttpStack` and `HttpClientStack` (translated with
/// org.apache.http.legacy, which the app may lack). Logged once per process, to trace a
/// Cronet problem back here. Exact per-class retranslation would need the translator to
/// record which classes each class's translation asked about.
///
/// An installed isolated split (`split_<name>.apk` beside such a `base.apk`) takes its own
/// install-time jar (`crate::translate::split_jar`) on the same terms: Chromium makes its own
/// loader over its `chrome` split when the split context's looks wrong (`BundleUtils`).
fn installed_jar(apk: &Path) -> Option<PathBuf> {
    let name = apk.file_name()?.to_str()?;
    let split = name.starts_with(crate::apk_set::SPLIT_PREFIX) && name.ends_with(".apk");
    let jar = match split {
        true => AppJar::installed(&apk.with_file_name("base.apk"))
            .filter(|j| j.current && j.isolated)?,
        false => AppJar::installed(apk).filter(|j| j.current)?,
    };
    let path = match split {
        true => Some(split_jar(&jar.path, apk)).filter(|j| j.is_file())?,
        false => jar.path.clone(),
    };
    if !jar.partial && jar.libraries.is_empty() {
        return Some(path);
    }
    let package = apk.parent()?.file_name()?.to_str()?;
    let prefix = prefix::Prefix::from_env().ok()?;
    let installer = crate::visibility::installer(&prefix, package).ok()??;
    if installer != prefix::microg::INSTALLER {
        return None;
    }
    static LOGGED: Once = Once::new();
    LOGGED.call_once(|| {
        eprintln!(
            "I/droiduin: dex load {}: component {package}'s install-time jar, for loaders of any \
             parent (its Cronet and volley classes don't see the app's own)",
            path.display()
        )
    });
    Some(path)
}

/// `dir`'s subdirectory for this translator version. The first call in a process removes
/// everything else in `dir`: other versions' jars, which no loader of this version reads.
fn version_dir(dir: &Path) -> PathBuf {
    let name = format!("v{TRANSLATOR_VERSION}");
    static PRUNED: Once = Once::new();
    PRUNED.call_once(|| {
        for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
            if entry.file_name() == name.as_str() {
                continue;
            }
            let path = entry.path();
            let _ = match entry.file_type().is_ok_and(|t| t.is_dir()) {
                true => fs::remove_dir_all(&path),
                false => fs::remove_file(&path),
            };
        }
    });
    dir.join(name)
}

/// The cache key of `inputs`: a hash of each input's content (the translator version names
/// the directory, [`version_dir`]).
fn key(inputs: &[Input]) -> Result<u64> {
    let mut id = Vec::new();
    for input in inputs {
        match input {
            Input::Bytes(bytes) => digest(&mut id, bytes),
            Input::File(path) => {
                let mut magic = [0u8; 4];
                File::open(path)?.read_exact(&mut magic)?;
                if &magic == b"dex\n" {
                    digest(&mut id, &fs::read(path)?);
                } else {
                    id.extend_from_slice(stamp(path)?.as_bytes());
                }
            }
        }
    }
    Ok(fnv1a(&id))
}

/// Appends the length and hash of `bytes` to `id`.
fn digest(id: &mut Vec<u8>, bytes: &[u8]) {
    id.extend_from_slice(&(bytes.len() as u64).to_le_bytes());
    id.extend_from_slice(&fnv1a(bytes).to_le_bytes());
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn key_follows_content() {
        let a = [Input::Bytes(b"dex\n035\0one".to_vec())];
        let b = [Input::Bytes(b"dex\n035\0two".to_vec())];
        assert_eq!(key(&a).unwrap(), key(&a).unwrap());
        assert_ne!(key(&a).unwrap(), key(&b).unwrap());
        // Order matters: inputs are searched in order.
        let ab = [Input::Bytes(b"x".to_vec()), Input::Bytes(b"y".to_vec())];
        let ba = [Input::Bytes(b"y".to_vec()), Input::Bytes(b"x".to_vec())];
        assert_ne!(key(&ab).unwrap(), key(&ba).unwrap());
    }
}
