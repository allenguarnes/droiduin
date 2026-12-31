//! Native of `droiduin.runtime.ReflectiveAccess`: opens a JDK package on first need, so
//! reflection on a public member of an internal implementation class works as on Android.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JValue},
};

const CLASS: &str = "droiduin/runtime/ReflectiveAccess";

/// Binds the native; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[NativeMethod {
            name: "nOpenPackage".into(),
            sig: "(Ljava/lang/Class;)V".into(),
            fn_ptr: open_package as *mut c_void,
        }],
    )
}

/// `nOpenPackage(declaring)`: opens `declaring`'s package to the framework's module alone.
extern "system" fn open_package<'l>(
    mut env: JNIEnv<'l>,
    framework: JClass<'l>,
    declaring: JClass<'l>,
) {
    if let Err(e) = open(&mut env, &framework, &declaring) {
        // The caller then fails the access check, as without this.
        let _ = env.exception_clear();
        eprintln!("W/droiduin: package not opened for reflection: {e}");
    }
}

/// Through JNI, which calls `Module`'s package-private method without access checks (as
/// `run::open_java_base`).
fn open(env: &mut JNIEnv, framework: &JClass, declaring: &JClass) -> jni::errors::Result<()> {
    env.with_local_frame(8, |env| {
        let get_module = ("getModule", "()Ljava/lang/Module;");
        let module = env
            .call_method(declaring, get_module.0, get_module.1, &[])?
            .l()?;
        let to = env
            .call_method(framework, get_module.0, get_module.1, &[])?
            .l()?;
        let package = env
            .call_method(declaring, "getPackageName", "()Ljava/lang/String;", &[])?
            .l()?;
        env.call_method(
            &module,
            "implAddOpens",
            "(Ljava/lang/String;Ljava/lang/Module;)V",
            &[JValue::Object(&package), JValue::Object(&to)],
        )?;
        Ok(())
    })
}
