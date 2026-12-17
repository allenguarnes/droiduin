//! `android.hardware.SensorManager` natives: the machine's motion sensors
//! ([`crate::sensors`]) and their events. A listener's subscription delivers on the sensor
//! poller thread through the upcall `SensorManager.onEvent(key, timestamp, x, y, z)`, which
//! posts to the listener's Handler.

use std::{
    ffi::c_void,
    sync::{Arc, OnceLock},
};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{GlobalRef, JClass, JFloatArray, JStaticMethodID},
    signature::{Primitive, ReturnType},
    sys::{jint, jlong, jstring, jvalue},
};

use crate::sensors;

const SENSOR_MANAGER: &str = "android/hardware/SensorManager";

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        SENSOR_MANAGER,
        &[
            native("nCount", "()I", count as *mut c_void),
            native("nName", "(I)Ljava/lang/String;", name as *mut c_void),
            native("nInfo", "(I[F)I", info as *mut c_void),
            native("nSubscribe", "(III)J", subscribe as *mut c_void),
            native("nUnsubscribe", "(J)V", unsubscribe as *mut c_void),
        ],
    )
}

extern "system" fn count<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jint {
    sensors::list().len() as jint
}

extern "system" fn name<'l>(env: JNIEnv<'l>, _: JClass<'l>, i: jint) -> jstring {
    sensors::list()
        .get(i as usize)
        .and_then(|s| env.new_string(s.name.to_string_lossy()).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// The sensor's `Sensor.TYPE_*` (0 for none); `out` gets its maximum range and resolution.
extern "system" fn info<'l>(env: JNIEnv<'l>, _: JClass<'l>, i: jint, out: JFloatArray<'l>) -> jint {
    let Some(s) = sensors::list().get(i as usize) else {
        return 0;
    };
    if env
        .set_float_array_region(&out, 0, &[s.max_range(), s.scale as f32])
        .is_err()
    {
        return 0;
    }
    s.kind.android_type()
}

struct Upcall {
    vm: JavaVM,
    class: GlobalRef,
    on_event: JStaticMethodID,
}

impl Upcall {
    /// Calls `onEvent(key, timestamp, x, y, z)` from the poller thread.
    fn deliver(&self, key: jint, e: &sensors::Event) {
        let Ok(mut env) = self.vm.attach_current_thread_permanently() else {
            return;
        };
        let class: &JClass = self.class.as_obj().into();
        let [x, y, z] = e.values;
        // SAFETY: `on_event` is `onEvent(IJFFF)V` of `class`.
        let _ = unsafe {
            env.call_static_method_unchecked(
                class,
                self.on_event,
                ReturnType::Primitive(Primitive::Void),
                &[
                    jvalue { i: key },
                    jvalue { j: e.timestamp },
                    jvalue { f: x },
                    jvalue { f: y },
                    jvalue { f: z },
                ],
            )
        };
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
    }
}

fn upcall(env: &mut JNIEnv) -> Option<Arc<Upcall>> {
    static UPCALL: OnceLock<Option<Arc<Upcall>>> = OnceLock::new();
    UPCALL
        .get_or_init(|| {
            let class = env.find_class(SENSOR_MANAGER).ok()?;
            let on_event = env
                .get_static_method_id(&class, "onEvent", "(IJFFF)V")
                .ok()?;
            Some(Arc::new(Upcall {
                vm: env.get_java_vm().ok()?,
                class: env.new_global_ref(class).ok()?,
                on_event,
            }))
        })
        .clone()
}

/// Starts delivering sensor `i` every `period_us` to listener `key`; the subscription's id,
/// or 0 when it could not start.
extern "system" fn subscribe<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    i: jint,
    period_us: jint,
    key: jint,
) -> jlong {
    let Some(up) = upcall(&mut env) else {
        return 0;
    };
    let sink: sensors::Sink = Arc::new(move |e| up.deliver(key, e));
    sensors::subscribe(i as usize, period_us.into(), sink).map_or(0, |id| id as jlong)
}

extern "system" fn unsubscribe<'l>(_: JNIEnv<'l>, _: JClass<'l>, id: jlong) {
    sensors::unsubscribe(id as u64);
}
