//! `droiduin exec`: start the host JVM, bind the Rust natives, and run a static `main`.

use std::path::PathBuf;

use jni::{
    JNIEnv,
    objects::{JObject, JValue},
    sys::jsize,
};

use crate::{Result, USAGE, jvm, natives};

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
        None => jvm::find_libjvm()?,
    };

    let vm = jvm::create_vm(&vm_lib, &vm_opts)?;
    let mut env = vm.get_env()?;
    run_main(&mut env, &main_class, &main_args)
}

/// Registers the natives, then calls `class.main(args)` (`class` in internal form).
pub(crate) fn run_main(env: &mut JNIEnv, class: &str, args: &[&String]) -> Result<()> {
    let result = (|| -> jni::errors::Result<()> {
        natives::register(env)?;
        let cls = env.find_class(class)?;
        let array =
            env.new_object_array(args.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, arg) in args.iter().enumerate() {
            let s = env.new_string(arg)?;
            env.set_object_array_element(&array, i as jsize, s)?;
        }
        env.call_static_method(
            cls,
            "main",
            "([Ljava/lang/String;)V",
            &[JValue::Object(&array)],
        )?;
        Ok(())
    })();
    if env.exception_check()? {
        env.exception_describe()?;
        return Err(format!("uncaught Java exception in {class}").into());
    }
    Ok(result?)
}
