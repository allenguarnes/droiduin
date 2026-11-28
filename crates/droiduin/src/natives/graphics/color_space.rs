//! Color spaces between `android.graphics.ColorSpace.Rgb` and Skia's `SkColorSpace`: Java
//! passes a space as 16 floats, its ICC parametric transfer function `a b c d e f g` and its
//! D50-adapted RGB-to-XYZ matrix in Java's column-major order (what AOSP's
//! `ColorSpace.Rgb` hands `nativeCreate`); native reports one back as AOSP's
//! `GraphicsJNI::getColorSpace` does (sRGB and linear sRGB by name, anything else by its
//! numbers). Bitmaps store sRGB as no color space ([`normalized`]), so only other spaces
//! cost anything.

use jni::JNIEnv;
use jni::objects::JFloatArray;
use skia_safe::{ColorSpace, Data};

/// Length of the float form: 7 transfer function parameters, then 9 matrix entries.
pub(super) const FLOATS: usize = 16;

/// What [`to_floats`] reports: Java maps the first two to its named spaces.
pub(super) const SRGB: i32 = 1;
pub(super) const LINEAR_SRGB: i32 = 2;
pub(super) const OTHER: i32 = 3;

/// `None` for sRGB, which untagged pixels already are (Skia treats a missing space as sRGB).
pub(super) fn normalized(cs: Option<ColorSpace>) -> Option<ColorSpace> {
    cs.filter(|cs| !cs.is_srgb())
}

/// The space Java's float form describes; `None` for a malformed one, or one whose transfer
/// function Skia would refuse (`skcms_TransferFunction_getType` invalid, or an HDR marker:
/// BT2020 HLG and PQ are not supported here).
pub(super) fn from_floats(v: &[f32; FLOATS]) -> Option<ColorSpace> {
    let [a, b, c, d, e, f, g] = [v[0], v[1], v[2], v[3], v[4], v[5], v[6]];
    // skcms's soundness checks for an sRGB-ish curve.
    let sound = v.iter().all(|x| x.is_finite())
        && a >= 0.0
        && c >= 0.0
        && d >= 0.0
        && g >= 0.0
        && a * d + b >= 0.0;
    if !sound {
        return None;
    }
    // `SkColorSpace::Deserialize` reads its own header, then the curve (g a b c d e f) and
    // the row-major matrix: take the header from Skia's own serialization.
    let template = ColorSpace::new_srgb().serialize();
    let header = template.as_bytes().len().checked_sub(FLOATS * 4)?;
    let mut bytes = template.as_bytes()[..header].to_vec();
    let curve = [g, a, b, c, d, e, f];
    let m = &v[7..];
    let rows = [m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]];
    for x in curve.iter().chain(&rows) {
        bytes.extend_from_slice(&x.to_ne_bytes());
    }
    Some(ColorSpace::deserialize(Data::new_copy(&bytes)))
}

/// Java's float form of `cs`, with [`OTHER`]; [`SRGB`] or [`LINEAR_SRGB`] (and `out`
/// untouched) for those, `None` meaning sRGB too.
pub(super) fn to_floats(cs: Option<&ColorSpace>, out: &mut [f32; FLOATS]) -> i32 {
    let Some(cs) = cs.filter(|cs| !cs.is_srgb()) else {
        return SRGB;
    };
    if *cs == ColorSpace::new_srgb_linear() {
        return LINEAR_SRGB;
    }
    let data = cs.serialize();
    let bytes = data.as_bytes();
    let Some(tail) = bytes.len().checked_sub(FLOATS * 4).map(|at| &bytes[at..]) else {
        return SRGB;
    };
    let mut f = [0f32; FLOATS];
    for (x, b) in f.iter_mut().zip(tail.chunks_exact(4)) {
        *x = f32::from_ne_bytes([b[0], b[1], b[2], b[3]]);
    }
    // Skia's g a b c d e f to Java's a b c d e f g; row-major to column-major.
    out[..6].copy_from_slice(&f[1..7]);
    out[6] = f[0];
    let rows = &f[7..];
    for r in 0..3 {
        for c in 0..3 {
            out[7 + c * 3 + r] = rows[r * 3 + c];
        }
    }
    OTHER
}

/// Reads Java's float form from `array`: `None` for a null or short array, or a space
/// [`from_floats`] refuses.
pub(super) fn read(env: &mut JNIEnv, array: &JFloatArray) -> Option<ColorSpace> {
    if array.is_null() {
        return None;
    }
    let mut v = [0f32; FLOATS];
    env.get_float_array_region(array, 0, &mut v).ok()?;
    from_floats(&v)
}

/// Writes `[kind, float form]` ([`to_floats`]) of `cs` into `array`, if non-null.
pub(super) fn write(env: &mut JNIEnv, cs: Option<&ColorSpace>, array: &JFloatArray) {
    if array.is_null() {
        return;
    }
    let mut v = [0f32; FLOATS + 1];
    let (kind, floats) = v.split_first_mut().unwrap();
    *kind = to_floats(cs, floats.try_into().unwrap()) as f32;
    let _ = env.set_float_array_region(array, 0, &v);
}

#[cfg(test)]
mod tests {
    use super::*;
    use skia_safe::named_primaries::CicpId as P;
    use skia_safe::named_transfer_fn::CicpId as T;

    fn display_p3() -> ColorSpace {
        ColorSpace::new_cicp(P::SMPTE_EG_432_1, T::IEC61966_2_1).unwrap()
    }

    #[test]
    fn named_spaces_report_by_kind() {
        let mut v = [0f32; FLOATS];
        assert_eq!(to_floats(None, &mut v), SRGB);
        assert_eq!(to_floats(Some(&ColorSpace::new_srgb()), &mut v), SRGB);
        assert_eq!(
            to_floats(Some(&ColorSpace::new_srgb_linear()), &mut v),
            LINEAR_SRGB
        );
        assert!(normalized(Some(ColorSpace::new_srgb())).is_none());
    }

    #[test]
    fn display_p3_round_trips_in_java_order() {
        let mut v = [0f32; FLOATS];
        assert_eq!(to_floats(Some(&display_p3()), &mut v), OTHER);
        // The sRGB curve: a = 1/1.055, g = 2.4, in Java's a..g order.
        assert!((v[0] - 1.0 / 1.055).abs() < 1e-4, "{v:?}");
        assert!((v[6] - 2.4).abs() < 1e-4, "{v:?}");
        // Column-major: the red primary's X, Y, Z come first; Y of the three sums to 1.
        assert!((v[7 + 1] + v[7 + 4] + v[7 + 7] - 1.0).abs() < 1e-3, "{v:?}");
        assert!(from_floats(&v).unwrap() == display_p3());
    }

    #[test]
    fn unsound_curves_are_refused() {
        let mut v = [0f32; FLOATS];
        to_floats(Some(&display_p3()), &mut v);
        v[6] = -3.0; // an HLG marker
        assert!(from_floats(&v).is_none());
        v[6] = f32::NAN;
        assert!(from_floats(&v).is_none());
    }
}
