//! `droiduin.display.Subsurface` natives: the [`Subsurface`] behind an `android.view.Surface`
//! of a SurfaceView, or of a SurfaceTexture (a headless texture surface whose frames a
//! TextureView copies into a Bitmap, [`copy_frame`]).
//!
//! A handle is an `Arc<Subsurface>` pointer (`Arc::into_raw`); each `nCreate` or `nRetain`
//! is one reference, dropped by `nRelease`. EGL window surfaces take their own
//! ([`subsurface`]). `nCreate`,
//! `nPlace` and `nDestroy` run on the main thread (they use its display connection); `nPost`
//! and `nProbe` run on any thread.
//!
//! Headless SurfaceView surfaces are listed ([`HEADLESS`]) for window snapshots, which
//! composite each placed one's last frame ([`headless`], [`placement`]).

use std::{
    ffi::c_void,
    sync::{Arc, Mutex, Weak},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JIntArray},
    sys::{jboolean, jint, jlong, jlongArray},
};
use skia_safe::{IRect, Picture};

use super::display::with_display;
use super::graphics::bitmap::from_handle;
use crate::display::{SubPlacement, Subsurface};

const CLASS: &str = "droiduin/display/Subsurface";

/// Headless SurfaceView surfaces, oldest first.
static HEADLESS: Mutex<Vec<Weak<Subsurface>>> = Mutex::new(Vec::new());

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
            native("nCreate", "(III)J", create as *mut c_void),
            native("nPlace", "(JIIIIIIIZZIIII)V", place as *mut c_void),
            native("nDestroy", "(J)V", destroy as *mut c_void),
            native("nRetain", "(J)J", retain as *mut c_void),
            native("nRelease", "(J)V", release as *mut c_void),
            native("nPost", "(JJIIII)Z", post as *mut c_void),
            native("nProbe", "(J)I", probe as *mut c_void),
            native("nCreateTexture", "(II)J", create_texture as *mut c_void),
            native("nFrames", "(J)J", frames as *mut c_void),
            native("nFrameSize", "(J)J", frame_size as *mut c_void),
            native("nCopyFrame", "(JJZ)J", copy_frame as *mut c_void),
            native("nHeadless", "()[J", headless as *mut c_void),
            native("nPlacement", "(J[I)Z", placement as *mut c_void),
            native("nTakeTimestamp", "(J)J", take_timestamp as *mut c_void),
            native("nSetPaced", "(JZ)V", set_paced as *mut c_void),
        ],
    )
}

/// A new reference to the subsurface behind `handle`, or `None` for 0.
pub(super) fn subsurface(handle: jlong) -> Option<Arc<Subsurface>> {
    if handle == 0 {
        return None;
    }
    let ptr = handle as *const Subsurface;
    // SAFETY: a nonzero handle is an `Arc::into_raw` pointer whose count the Java `Surface`
    // holds until `nRelease`; callers only pass handles of live surfaces.
    unsafe {
        Arc::increment_strong_count(ptr);
        Some(Arc::from_raw(ptr))
    }
}

/// Borrows the subsurface behind a live nonzero `handle`.
fn borrow<'a>(handle: jlong) -> &'a Subsurface {
    // SAFETY: as in `subsurface`: the Java side keeps the count while it calls in.
    unsafe { &*(handle as *const Subsurface) }
}

/// A subsurface of window `window` (headless when there is no such window or display),
/// sized `width` x `height` px until placed.
extern "system" fn create(_: JNIEnv, _: JClass, window: jint, width: jint, height: jint) -> jlong {
    let (w, h) = (width.max(1) as u32, height.max(1) as u32);
    let sub = (window >= 0)
        .then(|| with_display(|d| d.create_subsurface(window as u32)))
        .flatten()
        .unwrap_or_else(|| {
            let sub = Subsurface::headless(w, h);
            let mut list = HEADLESS.lock().unwrap_or_else(|e| e.into_inner());
            list.retain(|s| s.strong_count() > 0);
            list.push(Arc::downgrade(&sub));
            sub
        });
    sub.set_size(w, h);
    Arc::into_raw(sub) as jlong
}

#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn place(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    window: jint,
    x: jint,
    y: jint,
    width: jint,
    height: jint,
    buffer_width: jint,
    buffer_height: jint,
    above: jboolean,
    opaque: jboolean,
    clip_x: jint,
    clip_y: jint,
    clip_width: jint,
    clip_height: jint,
) {
    if handle == 0 {
        return;
    }
    let sub = borrow(handle);
    let place = SubPlacement {
        rect: [x, y, width, height],
        buffer: (buffer_width.max(1) as u32, buffer_height.max(1) as u32),
        above: above != 0,
        opaque: opaque != 0,
        clip: [clip_x, clip_y, clip_width, clip_height],
    };
    if sub.is_headless() || window < 0 {
        sub.place_headless(&place);
        return;
    }
    with_display(|d| {
        d.place_subsurface(sub, window as u32, &place);
        Ok(())
    });
}

extern "system" fn destroy(_: JNIEnv, _: JClass, handle: jlong) {
    if handle == 0 {
        return;
    }
    let sub = borrow(handle);
    if sub.is_headless() {
        sub.unmap_headless();
        return;
    }
    // Without a display (disconnected), there is nothing left to unmap.
    with_display(|d| {
        d.destroy_subsurface(sub);
        Ok(())
    });
}

extern "system" fn retain(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle != 0 {
        // SAFETY: a live handle (the caller holds a reference); this adds one.
        unsafe { Arc::increment_strong_count(handle as *const Subsurface) };
    }
    handle
}

extern "system" fn release(_: JNIEnv, _: JClass, handle: jlong) {
    release_handle(handle);
}

fn release_handle(handle: jlong) {
    if handle != 0 {
        // SAFETY: the caller hands back one reference from `create`, `retain` or
        // `headless`, once.
        drop(unsafe { Arc::from_raw(handle as *const Subsurface) });
    }
}

/// Replays a `Box<Picture>` handle (ownership moves here) into the surface; `left..bottom`
/// is the dirty rect, empty for all of it.
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn post(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    picture: jlong,
    left: jint,
    top: jint,
    right: jint,
    bottom: jint,
) -> jboolean {
    if picture == 0 {
        return 0;
    }
    // SAFETY: the handle is a `Box<Picture>` from `nRecordPicture` whose ownership the
    // caller hands over.
    let picture = *unsafe { Box::from_raw(picture as *mut Picture) };
    if handle == 0 {
        return 0;
    }
    let dirty = IRect::new(left, top, right, bottom);
    let dirty = (!dirty.is_empty()).then_some(dirty);
    match borrow(handle).post(&picture, dirty) {
        Ok(shown) => shown.into(),
        Err(e) => {
            eprintln!("E/droiduin: surface post: {e}");
            0
        }
    }
}

/// A SurfaceTexture's surface, `width` x `height` px until resized.
extern "system" fn create_texture(_: JNIEnv, _: JClass, width: jint, height: jint) -> jlong {
    Arc::into_raw(Subsurface::texture(
        width.max(1) as u32,
        height.max(1) as u32,
    )) as jlong
}

/// Frames produced so far.
extern "system" fn frames(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle == 0 {
        return 0;
    }
    borrow(handle).frames() as jlong
}

/// The last frame's size, `width << 32 | height`, or 0 before the first frame.
extern "system" fn frame_size(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle == 0 {
        return 0;
    }
    borrow(handle)
        .read_frame(|_, (w, h), _| (w as jlong) << 32 | h as jlong)
        .unwrap_or(0)
}

/// Copies the last frame into the bitmap `bitmap` (its size), alpha forced to opaque when
/// `opaque`; returns the frame's number, or -1 if there is none or the size differs.
extern "system" fn copy_frame(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    bitmap: jlong,
    opaque: jboolean,
) -> jlong {
    if handle == 0 || bitmap == 0 {
        return -1;
    }
    // SAFETY: the Java Bitmap holds its handle across this call.
    let target = unsafe { from_handle(bitmap) };
    borrow(handle)
        .read_frame(|data, size, n| {
            if target.write_frame(data, size, opaque != 0) {
                n as jlong
            } else {
                -1
            }
        })
        .unwrap_or(-1)
}

/// The presentation time (ns) set for the frame just produced (`eglPresentationTimeANDROID`),
/// `Long.MIN_VALUE` if none.
extern "system" fn take_timestamp(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle == 0 {
        return jlong::MIN;
    }
    borrow(handle).take_timestamp()
}

/// Paces headless EGL swaps to the display rate (the default), or not.
extern "system" fn set_paced(_: JNIEnv, _: JClass, handle: jlong, paced: jboolean) {
    if handle != 0 {
        borrow(handle).set_paced(paced != 0);
    }
}

/// The center pixel (ARGB) of the last software frame, 0 if none.
extern "system" fn probe(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    if handle == 0 {
        return 0;
    }
    borrow(handle).probe_center().unwrap_or(0) as jint
}

/// New references (handles) to the placed headless SurfaceView surfaces, oldest first; each
/// goes back through `nRelease`.
extern "system" fn headless(env: JNIEnv, _: JClass) -> jlongArray {
    let handles: Vec<jlong> = HEADLESS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .iter()
        .filter_map(Weak::upgrade)
        .filter(|s| s.placement().is_some())
        .map(|s| Arc::into_raw(s) as jlong)
        .collect();
    let array = env
        .new_long_array(handles.len() as i32)
        .and_then(|a| env.set_long_array_region(&a, 0, &handles).map(|_| a));
    match array {
        Ok(a) => a.into_raw(),
        Err(_) => {
            for h in handles {
                release_handle(h);
            }
            std::ptr::null_mut()
        }
    }
}

/// Writes a headless surface's placement into `out` (x, y, width, height, above 0/1, then the
/// clip's x, y, width, height); false when it has none.
extern "system" fn placement(env: JNIEnv, _: JClass, handle: jlong, out: JIntArray) -> jboolean {
    if handle == 0 {
        return 0;
    }
    let Some(p) = borrow(handle).placement() else {
        return 0;
    };
    let [x, y, w, h] = p.rect;
    let [cx, cy, cw, ch] = p.clip;
    env.set_int_array_region(&out, 0, &[x, y, w, h, p.above as i32, cx, cy, cw, ch])
        .is_ok()
        .into()
}
