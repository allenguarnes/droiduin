//! `android.graphics.Region.setPath` and `getBoundaryPath` through Skia's `SkRegion`, as AOSP
//! does. Regions stay Java-side rectangle lists in y-x bands (Skia's canonical form); only the
//! path scan conversion and boundary tracing cross JNI.

use std::ptr::null_mut;

use jni::JNIEnv;
use jni::objects::{JByteBuffer, JClass, JIntArray};
use jni::sys::{jbyteArray, jint, jintArray};
use skia_safe::{IRect, Region, region};

use super::{IAE, ops, pathops, replay, throw};

/// `Region.nSetPath(buf, size, clip, clipCount)`: the rectangles of the path (in the display
/// list path layout) scan-converted inside the clip region's `clipCount` rectangles.
pub(super) extern "system" fn set_path<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    clip: JIntArray<'l>,
    clip_count: jint,
) -> jintArray {
    let Some(bytes) = ops(&mut env, &buf, size) else {
        return null_mut();
    };
    let Some(path) = replay::read_one_path(bytes) else {
        throw(&mut env, IAE, "malformed path");
        return null_mut();
    };
    let Some(clip) = read_region(&mut env, &clip, clip_count) else {
        return null_mut();
    };
    let mut out = Region::new();
    out.set_path(&path, &clip);
    let rects: Vec<jint> = region::Iterator::new(&out)
        .flat_map(|r| [r.left, r.top, r.right, r.bottom])
        .collect();
    let Ok(array) = env.new_int_array(rects.len() as jint) else {
        return null_mut();
    };
    if env.set_int_array_region(&array, 0, &rects).is_err() {
        return null_mut();
    }
    array.into_raw()
}

/// `Region.nBoundaryPath(rects, count)`: the region's outline as a path record, or null for an
/// empty region.
pub(super) extern "system" fn boundary_path<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    rects: JIntArray<'l>,
    count: jint,
) -> jbyteArray {
    let Some(region) = read_region(&mut env, &rects, count) else {
        return null_mut();
    };
    let Some(path) = region.boundary_path() else {
        return null_mut();
    };
    env.byte_array_from_slice(&pathops::encode(&path))
        .map(|a| a.into_raw())
        .unwrap_or(null_mut())
}

/// The region of `count` rectangles (l, t, r, b each) of `rects`; `None` with an exception
/// pending.
fn read_region(env: &mut JNIEnv, rects: &JIntArray, count: jint) -> Option<Region> {
    let n = usize::try_from(count).ok()?;
    let mut raw = vec![0; 4 * n];
    if n > 0 {
        env.get_int_array_region(rects, 0, &mut raw).ok()?;
    }
    let rects: Vec<IRect> = raw
        .as_chunks::<4>()
        .0
        .iter()
        .map(|r| IRect::new(r[0], r[1], r[2], r[3]))
        .collect();
    let mut region = Region::new();
    region.set_rects(&rects);
    Some(region)
}
