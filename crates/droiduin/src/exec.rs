//! `droiduin exec`: load the host JVM through the JNI invocation API, bind the
//! Rust natives, and run a static `main`.

use std::{
    env,
    ffi::{CString, c_void},
    path::{Path, PathBuf},
    ptr,
};

use jni::{
    JNIEnv, JavaVM,
    objects::{JObject, JValue},
    sys::{self, JNI_OK, JNI_VERSION_1_6, JavaVMInitArgs, JavaVMOption, jint, jsize},
};

use crate::{Result, USAGE, natives};

type CreateJavaVm =
    unsafe extern "system" fn(*mut *mut sys::JavaVM, *mut *mut c_void, *mut c_void) -> jint;

pub fn run(args: &[String]) -> Result<()> {
    let mut vm_lib = None;
    let mut vm_opts = Vec::new();
    let mut rest = args.iter();
    let main_class = loop {
        match rest.next().map(String::as_str) {
            Some("--vm") => vm_lib = Some(PathBuf::from(rest.next().ok_or(USAGE)?)),
            Some(o) if o.starts_with("-J") => vm_opts.push(o[2..].to_owned()),
            Some(c) => break c.replace('.', "/"),
            None => return Err(USAGE.into()),
        }
    };
    let main_args: Vec<&String> = rest.collect();
    let vm_lib = match vm_lib {
        Some(lib) => lib,
        None => find_libjvm()?,
    };

    let vm = create_vm(&vm_lib, &vm_opts)?;
    let mut env = vm.get_env()?;
    run_main(&mut env, &main_class, &main_args)
}

/// The host JVM: `$JAVA_HOME/lib/server/libjvm.so`, else the JDK that `java` on `PATH` belongs to.
fn find_libjvm() -> Result<PathBuf> {
    let java_home = match env::var_os("JAVA_HOME") {
        Some(home) => PathBuf::from(home),
        None => {
            let java = env::split_paths(&env::var_os("PATH").unwrap_or_default())
                .map(|dir| dir.join("java"))
                .find(|p| p.is_file())
                .ok_or("no JDK found: set JAVA_HOME or put java on PATH")?;
            // <home>/bin/java, possibly behind symlinks (e.g. /usr/bin/java).
            java.canonicalize()?.ancestors().nth(2).ok_or("unexpected java path")?.to_owned()
        }
    };
    let lib = java_home.join("lib/server/libjvm.so");
    if !lib.is_file() {
        return Err(format!("{} not found", lib.display()).into());
    }
    Ok(lib)
}

/// Loads `lib` and calls its `JNI_CreateJavaVM`.
fn create_vm(lib: &Path, opts: &[String]) -> Result<JavaVM> {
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
        .map(|o| JavaVMOption { optionString: o.as_ptr().cast_mut(), extraInfo: ptr::null_mut() })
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

fn run_main(env: &mut JNIEnv, class: &str, args: &[&String]) -> Result<()> {
    let result = (|| -> jni::errors::Result<()> {
        natives::register(env)?;
        let cls = env.find_class(class)?;
        let array = env.new_object_array(args.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, arg) in args.iter().enumerate() {
            let s = env.new_string(arg)?;
            env.set_object_array_element(&array, i as jsize, s)?;
        }
        env.call_static_method(cls, "main", "([Ljava/lang/String;)V", &[JValue::Object(&array)])?;
        Ok(())
    })();
    if env.exception_check()? {
        env.exception_describe()?;
        return Err(format!("uncaught Java exception in {class}").into());
    }
    Ok(result?)
}
