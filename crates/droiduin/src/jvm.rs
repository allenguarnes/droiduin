//! The host JVM through the JNI invocation API: locating `libjvm.so`, creating
//! the VM (once per process), and class facts the translator asks for.

use std::{
    collections::HashMap,
    env,
    ffi::{CString, c_void},
    path::{Path, PathBuf},
    ptr,
    sync::{Mutex, OnceLock},
};

use dex2class::translate::ClassInfo;
use jni::{
    JavaVM,
    sys::{self, JNI_OK, JNI_VERSION_1_6, JavaVMInitArgs, JavaVMOption, jint},
};

use crate::Result;

type CreateJavaVm =
    unsafe extern "system" fn(*mut *mut sys::JavaVM, *mut *mut c_void, *mut c_void) -> jint;

/// The host JVM: `$JAVA_HOME/lib/server/libjvm.so`, else the JDK that `java` on `PATH` belongs to.
pub fn find_libjvm() -> Result<PathBuf> {
    let java_home = match env::var_os("JAVA_HOME") {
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
    };
    let lib = java_home.join("lib/server/libjvm.so");
    if !lib.is_file() {
        return Err(format!("{} not found", lib.display()).into());
    }
    Ok(lib)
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

/// [`ClassInfo`] answered by the host JVM's system class loader. The VM starts on
/// the first question, so translations that never ask cost nothing. Answers are cached.
#[derive(Default)]
pub struct JvmClassInfo {
    vm: OnceLock<Option<JavaVM>>,
    cache: Mutex<HashMap<String, bool>>,
}

impl JvmClassInfo {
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

    fn query(&self, internal_name: &str) -> Option<bool> {
        let mut env = self.vm()?.attach_current_thread_permanently().ok()?;
        // FindClass loads and links without running static initializers.
        let answer = env
            .find_class(internal_name)
            .and_then(|cls| env.call_method(cls, "isInterface", "()Z", &[])?.z());
        if answer.is_err() {
            let _ = env.exception_clear();
        }
        answer.ok()
    }
}

impl ClassInfo for JvmClassInfo {
    fn is_interface(&self, internal_name: &str) -> bool {
        if let Some(&known) = self.cache.lock().unwrap().get(internal_name) {
            return known;
        }
        let answer = self.query(internal_name).unwrap_or(false);
        self.cache
            .lock()
            .unwrap()
            .insert(internal_name.to_owned(), answer);
        answer
    }
}
