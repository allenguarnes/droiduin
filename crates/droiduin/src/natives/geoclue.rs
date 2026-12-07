//! `droiduin.location.HostLocation` natives: probe the location service
//! (`system::location_source`), tell the user an app allowed the real location has none,
//! start and stop the process's GeoClue client ([`crate::geoclue`]), and hand its fixes to
//! `HostLocation.onFix`.
//!
//! The framework calls in only for apps that declare a location permission, and in headless
//! runs only with `DROIDUIN_GEOCLUE_BUS`.

use std::{
    ffi::c_void,
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{JClass, JString, JValue},
    sys::jint,
};

use crate::geoclue::{Fix, Service};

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
                name: "nTellNoSource".into(),
                sig: "(Ljava/lang/String;Ljava/lang/String;)V".into(),
                fn_ptr: tell_no_source as *mut c_void,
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

/// The location service's accuracy level, or -1 without one.
extern "system" fn available_level<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jint {
    match system::location_source::level() {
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

/// Tells the desktop, once per process, that app `package` (named `label`) is allowed the
/// real location but there is no location service, and what to do instead: a notification of
/// Droiduin's own with the app's icon. Logged either way.
extern "system" fn tell_no_source<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    package: JString<'l>,
    label: JString<'l>,
) {
    static TOLD: AtomicBool = AtomicBool::new(false);
    if TOLD.swap(true, Ordering::Relaxed) {
        return;
    }
    let (Ok(package), Ok(label)) = (env.get_string(&package), env.get_string(&label)) else {
        eprintln!("W/droiduin: no location service notice: bad arguments");
        return;
    };
    let (package, label) = (String::from(package), String::from(label));
    use super::notifications;
    let hints = vec![("urgency", dbus_lite::Arg::Byte(1))];
    let app_id = crate::desktop::app_id(&package);
    let [summary, body] = no_source_notice(&label);
    match notifications::connect().and_then(|mut conn| {
        notifications::notify_own(&mut conn, &app_id, [&summary, &body], hints, -1)
    }) {
        Ok(_) => eprintln!("I/droiduin: no location service for {package}: told the desktop"),
        Err(e) => {
            eprintln!("I/droiduin: no location service for {package}, the desktop not told: {e}")
        }
    }
}

/// The notice's summary and body for app `label`.
fn no_source_notice(label: &str) -> [String; 2] {
    [
        format!("{label} gets no location"),
        format!(
            "{label} is allowed your real location, but this computer has no location \
             service. Choose Allow privately in Droiduin Hub to give it your custom location."
        ),
    ]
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
