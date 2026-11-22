//! The host JVM through the JNI invocation API: locating `libjvm.so`, creating
//! the VM (once per process), and class facts the translator asks for.

use std::{
    collections::HashMap,
    env,
    ffi::{CString, c_void},
    fmt::Write as _,
    fs,
    path::{Path, PathBuf},
    ptr,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, Ordering::Relaxed},
    },
    time::UNIX_EPOCH,
};

use dex2class::translate::ClassInfo;
use jni::{
    JavaVM,
    objects::GlobalRef,
    sys::{self, JNI_OK, JNI_VERSION_1_6, JavaVMInitArgs, JavaVMOption, jint},
};

use crate::Result;

type CreateJavaVm =
    unsafe extern "system" fn(*mut *mut sys::JavaVM, *mut *mut c_void, *mut c_void) -> jint;

/// The host JVM: `$JAVA_HOME/lib/server/libjvm.so`, else the JDK that `java` on `PATH` belongs to.
pub fn find_libjvm() -> Result<PathBuf> {
    let lib = find_java_home()?.join("lib/server/libjvm.so");
    if !lib.is_file() {
        return Err(format!("{} not found", lib.display()).into());
    }
    Ok(lib)
}

/// `$JAVA_HOME`, else the JDK that `java` on `PATH` belongs to.
fn find_java_home() -> Result<PathBuf> {
    Ok(match env::var_os("JAVA_HOME") {
        Some(home) => PathBuf::from(home),
        None => {
            let java = env::split_paths(&env::var_os("PATH").unwrap_or_default())
                .map(|dir| dir.join("java"))
                .find(|p| p.is_file())
                .ok_or("no JDK found: set JAVA_HOME or put java on PATH")?;
            // <home>/bin/java, possibly behind symlinks (e.g. /usr/bin/java).
            java.canonicalize()?
                .ancestors()
                .nth(2)
                .ok_or("unexpected java path")?
                .to_owned()
        }
    })
}

/// Loads `lib` and calls its `JNI_CreateJavaVM`. A process can create only one VM.
pub fn create_vm(lib: &Path, opts: &[String]) -> Result<JavaVM> {
    // The VM lives until process exit, so the library must never be unloaded.
    let lib: &'static libloading::Library = Box::leak(Box::new(
        unsafe { libloading::Library::new(lib) }
            .map_err(|e| format!("loading {}: {e}", lib.display()))?,
    ));
    let create: libloading::Symbol<CreateJavaVm> = unsafe { lib.get(b"JNI_CreateJavaVM\0")? };

    let opts = opts
        .iter()
        .map(|o| CString::new(o.as_str()))
        .collect::<std::result::Result<Vec<_>, _>>()?;
    let mut raw_opts: Vec<JavaVMOption> = opts
        .iter()
        .map(|o| JavaVMOption {
            optionString: o.as_ptr().cast_mut(),
            extraInfo: ptr::null_mut(),
        })
        .collect();
    let mut init = JavaVMInitArgs {
        version: JNI_VERSION_1_6,
        nOptions: raw_opts.len() as jint,
        options: raw_opts.as_mut_ptr(),
        ignoreUnrecognized: sys::JNI_FALSE,
    };

    let (mut vm, mut env) = (ptr::null_mut(), ptr::null_mut());
    let rc = unsafe { create(&mut vm, &mut env, (&raw mut init).cast()) };
    if rc != JNI_OK {
        return Err(format!("JNI_CreateJavaVM failed with code {rc}").into());
    }
    Ok(unsafe { JavaVM::from_raw(vm)? })
}

/// [`ClassInfo`] answered by a JVM's system class loader: either a VM this process
/// already runs ([`JvmClassInfo::with_vm`], whose class path the answers then include),
/// or one started on the first question not answered from the on-disk cache
/// ([`JvmClassInfo::new`]), so translations whose answers are all cached never start it.
/// [`JvmClassInfo::with_loader`] asks a given class loader instead, with no disk cache.
///
/// The disk cache holds one file per JDK and class path, named by a hash of the JDK's
/// identity (home path, `release` file, `lib/modules` mtime) and of the class path jars'
/// (path, size, mtime), under
/// `$XDG_CACHE_HOME/droiduin/` (default `~/.cache/droiduin/`). Each line is
/// `I <name>` for an interface or `C <name>` for anything else, including
/// classes the JDK does not have. Call [`JvmClassInfo::save`] to write new answers.
pub struct JvmClassInfo {
    vm: OnceLock<Option<JavaVM>>,
    /// The loader to ask; `None` for the system class loader.
    loader: Option<GlobalRef>,
    cache: Mutex<HashMap<String, bool>>,
    /// Disk cache file for this JDK; `None` when no JDK or cache directory is found.
    path: Option<PathBuf>,
    /// Whether `cache` holds answers the disk cache lacks.
    dirty: AtomicBool,
}

impl JvmClassInfo {
    /// Lookups in a JDK-only VM started on demand; loads the disk cache for the host JDK.
    pub fn new() -> Self {
        Self::with_cache(cache_path(None), OnceLock::new())
    }

    /// Lookups in `vm`, a VM of the host JDK whose class path is `classpath` (one jar).
    pub fn with_vm(vm: &JavaVM, classpath: &Path) -> Self {
        // SAFETY: the pointer comes from a live VM, which is never destroyed (see `create_vm`).
        let vm = unsafe { JavaVM::from_raw(vm.get_java_vm_pointer()) }.ok();
        Self::with_cache(cache_path(Some(classpath)), OnceLock::from(vm))
    }

    /// Lookups through `loader` (and so its parents) in the running `vm`. Answers are kept
    /// in memory only: they depend on the loader.
    pub fn with_loader(vm: JavaVM, loader: GlobalRef) -> Self {
        let mut info = Self::with_cache(None, OnceLock::from(Some(vm)));
        info.loader = Some(loader);
        info
    }

    fn with_cache(path: Option<PathBuf>, vm: OnceLock<Option<JavaVM>>) -> Self {
        let cache = path
            .as_deref()
            .and_then(|p| fs::read_to_string(p).ok())
            .map(|text| {
                text.lines()
                    .filter_map(|l| match l.split_at_checked(2)? {
                        ("I ", name) => Some((name.to_owned(), true)),
                        ("C ", name) => Some((name.to_owned(), false)),
                        _ => None,
                    })
                    .collect()
            })
            .unwrap_or_default();
        JvmClassInfo {
            vm,
            loader: None,
            cache: Mutex::new(cache),
            path,
            dirty: AtomicBool::new(false),
        }
    }

    /// Writes the cache to disk if it gained answers. Failures only warn: the
    /// cache is an optimization.
    pub fn save(&self) {
        let (Some(path), true) = (&self.path, self.dirty.load(Relaxed)) else {
            return;
        };
        let mut text = String::new();
        for (name, &interface) in self.cache.lock().unwrap().iter() {
            let _ = writeln!(text, "{} {name}", if interface { 'I' } else { 'C' });
        }
        // Write then rename, so concurrent runs never read a partial file.
        let tmp = path.with_extension(format!("tmp{}", std::process::id()));
        let result = path
            .parent()
            .map_or(Ok(()), fs::create_dir_all)
            .and_then(|()| fs::write(&tmp, text))
            .and_then(|()| fs::rename(&tmp, path));
        if let Err(e) = result {
            let _ = fs::remove_file(&tmp);
            eprintln!("droiduin: cannot write {}: {e}", path.display());
        }
    }

    fn vm(&self) -> Option<&JavaVM> {
        self.vm
            .get_or_init(
                || match find_libjvm().and_then(|lib| create_vm(&lib, &[])) {
                    Ok(vm) => Some(vm),
                    Err(e) => {
                        eprintln!("droiduin: no JVM for class lookups, assuming classes: {e}");
                        None
                    }
                },
            )
            .as_ref()
    }

    /// The JVM's answer; `None` when no JVM could be started. Classes the JVM
    /// cannot find are not interfaces.
    fn query(&self, internal_name: &str) -> Option<bool> {
        let mut env = self.vm()?.attach_current_thread_permanently().ok()?;
        // Class.forName(name, false, loader), not FindClass: HotSpot's FindClass runs
        // static initializers, here on a translation thread before the app's main Looper exists.
        // A local frame: this thread stays attached, so its local refs would pile up.
        let answer = env.with_local_frame(4, |env| -> jni::errors::Result<bool> {
            let loader = match &self.loader {
                Some(l) => env.new_local_ref(l)?,
                None => env
                    .call_static_method(
                        "java/lang/ClassLoader",
                        "getSystemClassLoader",
                        "()Ljava/lang/ClassLoader;",
                        &[],
                    )?
                    .l()?,
            };
            let name = env.new_string(internal_name.replace('/', "."))?;
            let cls = env
                .call_static_method(
                    "java/lang/Class",
                    "forName",
                    "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;",
                    &[(&name).into(), false.into(), (&loader).into()],
                )?
                .l()?;
            env.call_method(cls, "isInterface", "()Z", &[])?.z()
        });
        if answer.is_err() {
            let _ = env.exception_clear();
        }
        Some(answer.unwrap_or(false))
    }
}

impl ClassInfo for JvmClassInfo {
    fn is_interface(&self, internal_name: &str) -> bool {
        if let Some(&known) = self.cache.lock().unwrap().get(internal_name) {
            return known;
        }
        let Some(answer) = self.query(internal_name) else {
            return false;
        };
        self.cache
            .lock()
            .unwrap()
            .insert(internal_name.to_owned(), answer);
        self.dirty.store(true, Relaxed);
        answer
    }
}

/// The disk cache file for the host JDK and, if any, a class path jar.
fn cache_path(classpath: Option<&Path>) -> Option<PathBuf> {
    let home = find_java_home().ok()?.canonicalize().ok()?;
    let dir = match env::var_os("XDG_CACHE_HOME").filter(|d| !d.is_empty()) {
        Some(d) => PathBuf::from(d),
        None => PathBuf::from(env::var_os("HOME")?).join(".cache"),
    };
    let modules = fs::metadata(home.join("lib/modules"))
        .and_then(|m| m.modified())
        .ok()?
        .duration_since(UNIX_EPOCH)
        .ok()?
        .as_nanos();
    let release = fs::read(home.join("release")).unwrap_or_default();
    let mut id = home.into_os_string().into_encoded_bytes();
    id.push(0);
    id.extend_from_slice(&release);
    id.extend_from_slice(&modules.to_le_bytes());
    if let Some(jar) = classpath {
        let meta = fs::metadata(jar).ok()?;
        let mtime = meta.modified().ok()?.duration_since(UNIX_EPOCH).ok()?;
        id.push(0);
        id.extend_from_slice(jar.as_os_str().as_encoded_bytes());
        id.extend_from_slice(&meta.len().to_le_bytes());
        id.extend_from_slice(&mtime.as_nanos().to_le_bytes());
    }
    Some(dir.join(format!("droiduin/classinfo-{:016x}", fnv1a(&id))))
}

/// 64-bit FNV-1a: a hash that stays stable across Rust releases, for file names.
pub(crate) fn fnv1a(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf2_9ce4_8422_2325, |h, &b| {
        (h ^ b as u64).wrapping_mul(0x0100_0000_01b3)
    })
}
