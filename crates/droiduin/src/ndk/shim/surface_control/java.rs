//! The controls `ASurfaceControl_fromJava` gives: a Java `SurfaceControl`'s own layer, which
//! belongs to the framework's layer tree (`android/view/SurfaceLayers.java`). Native layers go
//! under its surface; changes to the layer itself go through a Java `Transaction`.

use std::ffi::c_void;

use jni::{
    JNIEnv,
    objects::{GlobalRef, JObject, JValue},
    sys::{jlong, jobject},
};

use super::super::{android::clear, hardware_buffer, platform};
use super::{Setter, buffer::Held};
use crate::display::{Subsurface, layers::What};

const CLASS: &str = "android/view/SurfaceControl";
const TRANSACTION: &str = "android/view/SurfaceControl$Transaction";

/// A handle of its own on `control`'s layer, and the layer's native surface if it has one.
pub(super) fn open(
    env: &mut JNIEnv,
    control: &JObject,
) -> Option<(GlobalRef, Option<std::sync::Arc<Subsurface>>)> {
    let opened = (|| -> jni::errors::Result<_> {
        let out = env.new_long_array(1)?;
        let args = [JValue::Object(control), JValue::Object(&out)];
        let sig = "(Landroid/view/SurfaceControl;[J)Landroid/view/SurfaceControl;";
        let own = env
            .call_static_method(CLASS, "forNative", sig, &args)?
            .l()?;
        let mut handle: [jlong; 1] = [0];
        env.get_long_array_region(&out, 0, &mut handle)?;
        let host = platform().and_then(|p| (p.subsurface)(handle[0]));
        env.call_static_method(
            "droiduin/display/Subsurface",
            "release",
            "(J)V",
            &[handle[0].into()],
        )?;
        Ok((env.new_global_ref(own)?, host))
    })();
    if opened.is_err() {
        clear(env);
    }
    opened.ok()
}

/// Lets go of a handle from [`open`].
pub(super) fn release(env: &mut JNIEnv, control: &GlobalRef) {
    if env.call_method(control, "release", "()V", &[]).is_err() {
        clear(env);
    }
}

/// Applies `changes` to Java layers, together.
pub(super) fn apply(env: &mut JNIEnv, changes: &[(GlobalRef, Setter)]) {
    let applied = env.with_local_frame(16, |env| -> jni::errors::Result<()> {
        let t = env.new_object(TRANSACTION, "()V", &[])?;
        for (control, setter) in changes {
            env.with_local_frame(8, |env| set(env, &t, control, setter))?;
        }
        env.call_method(&t, "apply", "()V", &[])?;
        Ok(())
    });
    if let Err(e) = applied {
        // A layer of another process: this one can only put layers under it.
        eprintln!("W/droiduin: a Java SurfaceControl's layer can't be changed: {e}");
        clear(env);
    }
}

fn set(
    env: &mut JNIEnv,
    t: &JObject,
    control: &GlobalRef,
    setter: &Setter,
) -> jni::errors::Result<()> {
    let control = JValue::Object(control.as_obj());
    let call = |env: &mut JNIEnv, name: &str, params: &str, args: &[JValue]| {
        let sig = format!(
            "(Landroid/view/SurfaceControl;{params})Landroid/view/SurfaceControl$Transaction;"
        );
        let mut all = vec![control];
        all.extend_from_slice(args);
        env.call_method(t, name, sig, &all).map(drop)
    };
    match setter {
        Setter::Parent(None) => {
            let none = JObject::null();
            call(
                env,
                "reparent",
                "Landroid/view/SurfaceControl;",
                &[JValue::Object(&none)],
            )
        }
        Setter::Parent(Some(parent)) => match &parent.java {
            Some(java) => call(
                env,
                "reparent",
                "Landroid/view/SurfaceControl;",
                &[JValue::Object(java.as_obj())],
            ),
            None => {
                eprintln!("W/droiduin: a Java SurfaceControl can't go under a native one");
                Ok(())
            }
        },
        Setter::Buffer(buffer, _) => {
            let object = match buffer {
                Some(b) => hardware_buffer_object(env, b),
                None => JObject::null(),
            };
            call(
                env,
                "setBuffer",
                "Landroid/hardware/HardwareBuffer;",
                &[JValue::Object(&object)],
            )
        }
        Setter::Other(what) => match what {
            What::Geometry {
                source,
                dest,
                transform,
            } => {
                let (source, dest) = (rect(env, source)?, rect(env, dest)?);
                call(
                    env,
                    "setGeometry",
                    "Landroid/graphics/Rect;Landroid/graphics/Rect;I",
                    &[
                        JValue::Object(&source),
                        JValue::Object(&dest),
                        (*transform).into(),
                    ],
                )
            }
            What::Crop(crop) => {
                let crop = rect(env, crop)?;
                call(
                    env,
                    "setCrop",
                    "Landroid/graphics/Rect;",
                    &[JValue::Object(&crop)],
                )
            }
            What::Transform(v) => call(env, "setBufferTransform", "I", &[(*v).into()]),
            What::Position(x, y) => call(env, "setPosition", "FF", &[(*x).into(), (*y).into()]),
            What::Scale(x, y) => call(env, "setScale", "FF", &[(*x).into(), (*y).into()]),
            What::Visible(v) => call(env, "setVisibility", "Z", &[(*v).into()]),
            What::Z(z) => call(env, "setLayer", "I", &[(*z).into()]),
            What::Alpha(a) => call(env, "setAlpha", "F", &[a.clamp(0.0, 1.0).into()]),
            What::Opaque(v) => call(env, "setOpaque", "Z", &[(*v).into()]),
            // Its whole content is posted; parents and buffers have setters of their own.
            What::Damage(_) | What::Parent(_) | What::Buffer(_) => Ok(()),
        },
    }
}

fn rect<'l>(env: &mut JNIEnv<'l>, [l, t, r, b]: &[i32; 4]) -> jni::errors::Result<JObject<'l>> {
    env.new_object(
        "android/graphics/Rect",
        "(IIII)V",
        &[(*l).into(), (*t).into(), (*r).into(), (*b).into()],
    )
}

/// The Java `HardwareBuffer` of `b`, null if none can be made.
fn hardware_buffer_object<'l>(env: &mut JNIEnv<'l>, b: &Held) -> JObject<'l> {
    type F = unsafe extern "C" fn(*mut jni::sys::JNIEnv, *mut c_void) -> jobject;
    let f = hardware_buffer::lookup(b"AHardwareBuffer_toHardwareBuffer")
        .expect("an AHardwareBuffer function");
    // SAFETY: the function's C signature, this thread's env, a live buffer; the local
    // reference it returns is ours.
    unsafe {
        let f = std::mem::transmute::<usize, F>(f);
        JObject::from_raw(f(env.get_raw(), b.raw()))
    }
}
