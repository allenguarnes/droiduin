//! `android.graphics.Path.op` through Skia's PathOps, `Path.isConvex` through Skia's
//! convexity check, and `Paint.getFillPath` through Skia's stroker. Operands arrive in the display list path layout (`Path.write`) and an op's
//! result goes back to Java in the same layout, so paths stay Java-side verb lists and only an
//! op or a query crosses JNI.

use std::ptr::null_mut;

use jni::JNIEnv;
use jni::objects::{JByteBuffer, JClass};
use jni::sys::{jboolean, jbyteArray, jint};
use skia_safe::{Path, PathOp, PathVerb};

use super::{IAE, ops, replay, throw};

/// `Path.nOp(buf, size, op)`: `op` is the `Path.Op` ordinal (the same order as `SkPathOp`).
/// Returns the result path record, or null when Skia cannot compute the op.
pub(super) extern "system" fn op<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
    op: jint,
) -> jbyteArray {
    let Some(bytes) = ops(&mut env, &buf, size) else {
        return null_mut();
    };
    let op = match op {
        0 => PathOp::Difference,
        1 => PathOp::Intersect,
        2 => PathOp::Union,
        3 => PathOp::XOR,
        4 => PathOp::ReverseDifference,
        _ => {
            throw(&mut env, IAE, "bad path op");
            return null_mut();
        }
    };
    let Some((a, b)) = replay::read_two_paths(bytes) else {
        throw(&mut env, IAE, "malformed path");
        return null_mut();
    };
    let Some(result) = skia_safe::op(&a, &b, op) else {
        return null_mut();
    };
    env.byte_array_from_slice(&encode(&result))
        .map(|a| a.into_raw())
        .unwrap_or(null_mut())
}

/// `Path.nIsConvex(buf, size)`: whether the path is one convex contour, as Skia (and so
/// Android) decides it.
pub(super) extern "system" fn is_convex<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
) -> jboolean {
    let Some(bytes) = ops(&mut env, &buf, size) else {
        return 0;
    };
    let Some(path) = replay::read_one_path(bytes) else {
        throw(&mut env, IAE, "malformed path");
        return 0;
    };
    path.is_convex().into()
}

/// `Paint.nFillPath(buf, size)`: `buf` holds a paint record (`Paint.write`) then a path; the
/// result is the path's fill equivalent under the paint's stroke and path effect, as a path
/// record whose fill type word has bit 8 set when Skia reports a hairline (to be stroked).
pub(super) extern "system" fn fill_path<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buf: JByteBuffer<'l>,
    size: jint,
) -> jbyteArray {
    let Some(bytes) = ops(&mut env, &buf, size) else {
        return null_mut();
    };
    let Some((path, fill)) = replay::fill_path(bytes) else {
        throw(&mut env, IAE, "malformed paint or path");
        return null_mut();
    };
    let mut out = encode(&path);
    if !fill {
        out[1] |= 1;
    }
    env.byte_array_from_slice(&out)
        .map(|a| a.into_raw())
        .unwrap_or(null_mut())
}

/// `path` in the `Path.write` layout: fill type, verb count, coordinate count, verbs (padded
/// to 4), then each verb's points with a conic's weight after its points. Skia's verb order
/// matches the layout's verb codes.
pub(super) fn encode(path: &Path) -> Vec<u8> {
    let (verbs, points, weights) = (path.verbs(), path.points(), path.conic_weights());
    let n_coords = points.len() * 2 + weights.len();
    let mut out = Vec::with_capacity(12 + verbs.len().next_multiple_of(4) + 4 * n_coords);
    out.extend_from_slice(&(path.fill_type() as i32).to_le_bytes());
    out.extend_from_slice(&(verbs.len() as i32).to_le_bytes());
    out.extend_from_slice(&(n_coords as i32).to_le_bytes());
    out.extend(verbs.iter().map(|&v| v as u8));
    out.resize(out.len().next_multiple_of(4), 0);
    let (mut points, mut weights) = (points.iter(), weights.iter());
    for &verb in verbs {
        let n = match verb {
            PathVerb::Move | PathVerb::Line => 1,
            PathVerb::Quad | PathVerb::Conic => 2,
            PathVerb::Cubic => 3,
            PathVerb::Close => 0,
        };
        for p in points.by_ref().take(n) {
            out.extend_from_slice(&p.x.to_le_bytes());
            out.extend_from_slice(&p.y.to_le_bytes());
        }
        if verb == PathVerb::Conic {
            out.extend_from_slice(&weights.next().copied().unwrap_or(1.0).to_le_bytes());
        }
    }
    out
}
