//! `droiduin.location.HostLocation` natives: probe GeoClue, start and stop the process's
//! GeoClue client ([`crate::geoclue`]), and hand its fixes to `HostLocation.onFix`.
//!
//! The framework calls in only for apps that declare a location permission, and in headless
//! runs only with `DROIDUIN_GEOCLUE_BUS`.

use std::{ffi::c_void, sync::OnceLock};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{JClass, JString, JValue},
    sys::jint,
};

use crate::geoclue::{self, Fix, Service};

const HOST_LOCATION: &str = "droiduin/location/HostLocation";

static SERVICE: OnceLock<Option<Service>> = OnceLock::new();

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(HOST_LOCATION) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nAvailableLevel".into(),
                sig: "()I".into(),
                fn_ptr: available_level as *mut c_void,
            },
            NativeMethod {
                name: "nStart".into(),
                sig: "(Ljava/lang/String;I)V".into(),
                fn_ptr: start as *mut c_void,
            },
            NativeMethod {
                name: "nStop".into(),
                sig: "()V".into(),
                fn_ptr: stop as *mut c_void,
            },
        ],
    )
}

/// GeoClue's available accuracy level, or -1 without GeoClue.
extern "system" fn available_level<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jint {
    match geoclue::available_level() {
        Ok(Some(level)) => level as jint,
        Ok(None) => {
            eprintln!("I/droiduin: no location providers: GeoClue is not installed");
            -1
        }
        Err(e) => {
            eprintln!("I/droiduin: no location providers: GeoClue unreachable ({e})");
            -1
        }
    }
}

extern "system" fn start<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    package: JString<'l>,
    level: jint,
) {
    let package: String = match env.get_string(&package) {
        Ok(s) => s.into(),
        Err(e) => {
            eprintln!("W/droiduin: GeoClue client not started: {e}");
            return;
        }
    };
    let service = SERVICE.get_or_init(|| {
        let vm = env.get_java_vm().ok()?;
        Service::start(move |fix| deliver(&vm, fix))
            .inspect_err(|e| eprintln!("W/droiduin: GeoClue thread not started: {e}"))
            .ok()
    });
    if let Some(service) = service {
        service.start_client(package, level as u32);
    }
}

extern "system" fn stop<'l>(_: JNIEnv<'l>, _: JClass<'l>) {
    if let Some(Some(service)) = SERVICE.get() {
        service.stop_client();
    }
}

/// Calls `HostLocation.onFix(DDDDDDJ)V` from the GeoClue thread; NaN and -1 mark unknown
/// values and time.
fn deliver(vm: &JavaVM, fix: Fix) {
    let result = (|| -> jni::errors::Result<()> {
        let mut env = vm.attach_current_thread_permanently()?;
        let result = env.call_static_method(
            HOST_LOCATION,
            "onFix",
            "(DDDDDDJ)V",
            &[
                JValue::Double(fix.latitude),
                JValue::Double(fix.longitude),
                JValue::Double(fix.accuracy),
                JValue::Double(fix.altitude.unwrap_or(f64::NAN)),
                JValue::Double(fix.speed.unwrap_or(f64::NAN)),
                JValue::Double(fix.heading.unwrap_or(f64::NAN)),
                JValue::Long(fix.time_ms.unwrap_or(-1)),
            ],
        );
        if env.exception_check()? {
            env.exception_describe()?;
            env.exception_clear()?;
        }
        result.map(drop)
    })();
    if let Err(e) = result {
        eprintln!("W/droiduin: location not delivered: {e}");
    }
}
