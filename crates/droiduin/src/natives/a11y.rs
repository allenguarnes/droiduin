//! `droiduin.a11y.AtSpi` natives: start the AT-SPI bridge thread ([`crate::a11y`]), hand it
//! accessibility events and window changes, and let it call back into the framework for node
//! snapshots, actions and the listening state (`AtSpi.snapshot`, `perform`, `onState`).
//!
//! The framework calls `nStart` once its first window is added, and only when it may connect
//! (never in headless runs without `AT_SPI_BUS_ADDRESS`).

use std::{ffi::c_void, sync::OnceLock};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{GlobalRef, JByteArray, JClass, JObject, JStaticMethodID, JString},
    signature::{Primitive, ReturnType},
    sys::{jboolean, jint, jlong, jvalue},
};

use crate::a11y::{self, Bridge, Event, Host, Perform, Request};

const CLASS: &str = "droiduin/a11y/AtSpi";

static BRIDGE: OnceLock<Option<Bridge>> = OnceLock::new();

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native(
                "nStart",
                "(Ljava/lang/String;Ljava/lang/String;)V",
                start as *mut c_void,
            ),
            native(
                "nEvent",
                "(IJIIIILjava/lang/String;Ljava/lang/String;)V",
                event as *mut c_void,
            ),
            native("nWindows", "()V", windows as *mut c_void),
            native("nWindowFocus", "(JZ)V", window_focus as *mut c_void),
            native("nInvalidate", "()V", invalidate as *mut c_void),
        ],
    )
}

/// The framework callbacks, looked up once on the UI thread (the bus thread's class loader
/// is the system one, and tree walks make many calls).
struct Callbacks {
    vm: JavaVM,
    class: GlobalRef,
    snapshot: JStaticMethodID,
    perform: JStaticMethodID,
    on_state: JStaticMethodID,
}

impl Callbacks {
    fn new(env: &mut JNIEnv) -> jni::errors::Result<Callbacks> {
        let class = env.find_class(CLASS)?;
        Ok(Callbacks {
            vm: env.get_java_vm()?,
            snapshot: env.get_static_method_id(&class, "snapshot", "([JZ)[B")?,
            perform: env.get_static_method_id(&class, "perform", "(JIIILjava/lang/String;)Z")?,
            on_state: env.get_static_method_id(&class, "onState", "(ZIZ)V")?,
            class: env.new_global_ref(class)?,
        })
    }

    /// Runs `body` with the calling (bus) thread attached; Java exceptions are printed and
    /// cleared.
    fn with_env<T>(&self, body: impl FnOnce(&mut JNIEnv) -> jni::errors::Result<T>) -> Option<T> {
        let mut env = self.vm.attach_current_thread_permanently().ok()?;
        let result = env.with_local_frame(16, |env| body(env));
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
        result
            .inspect_err(|e| eprintln!("W/droiduin: accessibility callback failed: {e}"))
            .ok()
    }

    fn snapshot(&self, ids: &[u64], children: bool) -> Option<Vec<u8>> {
        self.with_env(|env| {
            let array = env.new_long_array(ids.len() as i32)?;
            let ids: Vec<i64> = ids.iter().map(|&id| id as i64).collect();
            env.set_long_array_region(&array, 0, &ids)?;
            let args = [
                jvalue { l: array.as_raw() },
                jvalue {
                    z: children as jboolean,
                },
            ];
            // SAFETY: `snapshot` is `static byte[] snapshot(long[], boolean)` of `class`.
            let bytes = unsafe {
                env.call_static_method_unchecked(
                    &self.class,
                    self.snapshot,
                    ReturnType::Array,
                    &args,
                )
            }?
            .l()?;
            if bytes.is_null() {
                return Ok(None);
            }
            env.convert_byte_array(JByteArray::from(bytes)).map(Some)
        })
        .flatten()
    }

    fn perform(&self, p: Perform) -> bool {
        self.with_env(|env| {
            let text = match p.text {
                Some(t) => JObject::from(env.new_string(t)?),
                None => JObject::null(),
            };
            let args = [
                jvalue { j: p.id as i64 },
                jvalue { i: p.action },
                jvalue { i: p.i0 },
                jvalue { i: p.i1 },
                jvalue { l: text.as_raw() },
            ];
            // SAFETY: `perform` is `static boolean perform(long, int, int, int, String)`.
            unsafe {
                env.call_static_method_unchecked(
                    &self.class,
                    self.perform,
                    ReturnType::Primitive(Primitive::Boolean),
                    &args,
                )
            }?
            .z()
        })
        .unwrap_or(false)
    }

    fn on_state(&self, listening: bool, mask: u32, queried: bool) {
        self.with_env(|env| {
            let args = [
                jvalue {
                    z: listening as jboolean,
                },
                jvalue { i: mask as jint },
                jvalue {
                    z: queried as jboolean,
                },
            ];
            // SAFETY: `onState` is `static void onState(boolean, int, boolean)`.
            unsafe {
                env.call_static_method_unchecked(
                    &self.class,
                    self.on_state,
                    ReturnType::Primitive(Primitive::Void),
                    &args,
                )
            }
            .map(drop)
        });
    }
}

fn send(request: Request) {
    if let Some(Some(bridge)) = BRIDGE.get() {
        bridge.send(request);
    }
}

fn string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(Into::into)
}

extern "system" fn start<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    name: JString<'l>,
    locale: JString<'l>,
) {
    let name = string(&mut env, &name).unwrap_or_default();
    let locale = string(&mut env, &locale).unwrap_or_default();
    let bridge = BRIDGE.get_or_init(|| {
        let callbacks = match Callbacks::new(&mut env) {
            Ok(c) => std::sync::Arc::new(c),
            Err(e) => {
                eprintln!("W/droiduin: accessibility bridge unavailable: {e}");
                return None;
            }
        };
        let (c1, c2, c3) = (callbacks.clone(), callbacks.clone(), callbacks);
        Bridge::start(Host {
            snapshot: Box::new(move |ids, children| c1.snapshot(ids, children)),
            perform: Box::new(move |p| c2.perform(p)),
            state: Box::new(move |listening, mask, queried| c3.on_state(listening, mask, queried)),
        })
        .inspect_err(|e| eprintln!("W/droiduin: accessibility bridge unavailable: {e}"))
        .ok()
    });
    if let Some(bridge) = bridge {
        bridge.send(Request::Start { name, locale });
    }
}

#[allow(clippy::too_many_arguments)]
extern "system" fn event<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    kind: jint,
    source: jlong,
    from: jint,
    to: jint,
    added: jint,
    removed: jint,
    text: JString<'l>,
    before: JString<'l>,
) {
    let event = Event {
        kind: kind as u32,
        source: source as u64,
        from,
        to,
        added,
        removed,
        text: string(&mut env, &text),
        before: string(&mut env, &before),
    };
    send(Request::Event(Box::new(event)));
}

extern "system" fn windows<'l>(_: JNIEnv<'l>, _: JClass<'l>) {
    send(Request::Windows);
}

extern "system" fn window_focus<'l>(_: JNIEnv<'l>, _: JClass<'l>, root: jlong, focused: jboolean) {
    send(Request::WindowFocus(root as u64, focused != 0));
}

extern "system" fn invalidate<'l>(_: JNIEnv<'l>, _: JClass<'l>) {
    a11y::invalidate();
}
