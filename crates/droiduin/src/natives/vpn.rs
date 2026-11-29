//! `android.net.VpnService` natives: the app's VPN (`crate::sandbox::net::vpn::owner`), asked
//! of the sandbox host when sandboxed.

use std::{ffi::c_void, io, os::fd::IntoRawFd as _};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObjectArray, JString},
    sys::{jboolean, jint, jstring},
};

use crate::sandbox::net::vpn::owner;

const VPN_SERVICE: &str = "android/net/VpnService";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(VPN_SERVICE) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        VPN_SERVICE,
        &[
            native("nPrepare", "()Z", prepare as *mut c_void),
            native("nConfirm", "()Z", confirm as *mut c_void),
            native(
                "nInstalled",
                "(Ljava/lang/String;)Z",
                installed as *mut c_void,
            ),
            native(
                "nEstablish",
                "([Ljava/lang/String;)I",
                establish as *mut c_void,
            ),
            native("nWait", "()Ljava/lang/String;", wait as *mut c_void),
            native("nIsSocket", "(I)Z", is_socket as *mut c_void),
        ],
    )
}

/// `true` from `answer`, logging a failure as false.
fn yes(what: &str, answer: io::Result<bool>) -> jboolean {
    answer
        .unwrap_or_else(|e| {
            eprintln!("W/droiduin: VPN {what}: {e}");
            false
        })
        .into()
}

/// `nPrepare()`: whether the app may run its VPN without asking.
extern "system" fn prepare(_: JNIEnv, _: JClass) -> jboolean {
    yes("prepare", owner::request_prepare())
}

/// `nConfirm()`: the consent dialog, blocking until the user answers; whether they agreed.
extern "system" fn confirm(_: JNIEnv, _: JClass) -> jboolean {
    yes("consent", owner::request_confirm())
}

/// `nInstalled(package)`: whether `package` is installed (whatever the app sees).
extern "system" fn installed(mut env: JNIEnv, _: JClass, package: JString) -> jboolean {
    let Ok(package) = env.get_string(&package).map(String::from) else {
        return 0;
    };
    yes("app check", owner::request_installed(&package))
}

/// `nEstablish(fields)`: the TUN descriptor of the VPN `fields` describe; -1 without the
/// user's consent (`establish()` returns null). Throws `IllegalArgumentException` for a
/// configuration the system refuses, `IllegalStateException` when the VPN can't start.
extern "system" fn establish(mut env: JNIEnv, _: JClass, fields: JObjectArray) -> jint {
    let mut list = Vec::new();
    let n = env.get_array_length(&fields).unwrap_or(0);
    for i in 0..n {
        let Ok(field) = env.get_object_array_element(&fields, i) else {
            return -1;
        };
        let Ok(field) = env.get_string(&JString::from(field)).map(String::from) else {
            return -1;
        };
        if field.contains('\0') {
            let _ = env.throw_new("java/lang/IllegalArgumentException", "Bad VPN field");
            return -1;
        }
        list.push(field);
    }
    let fields: Vec<&str> = list.iter().map(String::as_str).collect();
    match owner::request_establish(&fields) {
        Ok(tun) => tun.into_raw_fd(),
        Err(e) => {
            let class = match e.kind() {
                io::ErrorKind::PermissionDenied => return -1,
                io::ErrorKind::InvalidInput => "java/lang/IllegalArgumentException",
                _ => "java/lang/IllegalStateException",
            };
            let _ = env.throw_new(class, e.to_string());
            -1
        }
    }
}

/// `nWait()`: blocks until the app's VPN ends: `revoked`, `replaced` or `ended`.
extern "system" fn wait(env: JNIEnv, _: JClass) -> jstring {
    let how = owner::request_wait().unwrap_or_else(|e| {
        eprintln!("W/droiduin: VPN: {e}");
        "ended".to_owned()
    });
    env.new_string(how)
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// `nIsSocket(fd)`: whether `fd` is a socket of this process (`protect()`).
extern "system" fn is_socket(_: JNIEnv, _: JClass, fd: jint) -> jboolean {
    // SAFETY: fstat(2) into a zeroed struct of the right type.
    let mut stat: libc::stat = unsafe { std::mem::zeroed() };
    let ok = unsafe { libc::fstat(fd, &mut stat) } == 0;
    (ok && stat.st_mode & libc::S_IFMT == libc::S_IFSOCK).into()
}
