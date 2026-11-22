// Copyright 2021 Google LLC
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
//
// Derived from Material Color Utilities (github.com/material-foundation/material-color-utilities)
// java/utils/ColorUtils.java, java/utils/MathUtils.java, java/hct/ViewingConditions.java and
// java/hct/Cam16.java. Only the parts needed for tonal palettes and dynamic colors are ported.

//! sRGB / L* conversions and the CAM16 forward transform under the default viewing
//! conditions: what HCT needs to read a color's hue, chroma and tone.

use std::sync::LazyLock;

const SRGB_TO_XYZ: [[f64; 3]; 3] = [
    [0.41233895, 0.35762064, 0.18051042],
    [0.2126, 0.7152, 0.0722],
    [0.01932141, 0.11916382, 0.95034478],
];

const WHITE_POINT_D65: [f64; 3] = [95.047, 100.0, 108.883];

const XYZ_TO_CAM16RGB: [[f64; 3]; 3] = [
    [0.401288, 0.650173, -0.051461],
    [-0.250268, 1.204414, 0.045854],
    [-0.002079, 0.048952, 0.953127],
];

/// `MathUtils.signum`: 0 for 0 (unlike `f64::signum`).
pub(super) fn signum(x: f64) -> f64 {
    if x < 0.0 {
        -1.0
    } else if x == 0.0 {
        0.0
    } else {
        1.0
    }
}

pub(super) fn sanitize_degrees(degrees: f64) -> f64 {
    let d = degrees % 360.0;
    if d < 0.0 { d + 360.0 } else { d }
}

pub(super) fn matrix_multiply(row: [f64; 3], m: &[[f64; 3]; 3]) -> [f64; 3] {
    [
        row[0] * m[0][0] + row[1] * m[0][1] + row[2] * m[0][2],
        row[0] * m[1][0] + row[1] * m[1][1] + row[2] * m[1][2],
        row[0] * m[2][0] + row[1] * m[2][1] + row[2] * m[2][2],
    ]
}

fn lerp(start: f64, stop: f64, amount: f64) -> f64 {
    (1.0 - amount) * start + amount * stop
}

fn argb_from_rgb(r: u8, g: u8, b: u8) -> u32 {
    0xff00_0000 | (r as u32) << 16 | (g as u32) << 8 | b as u32
}

/// An 8-bit sRGB component to linear RGB in 0..=100.
fn linearized(component: u8) -> f64 {
    let normalized = component as f64 / 255.0;
    if normalized <= 0.040449936 {
        normalized / 12.92 * 100.0
    } else {
        ((normalized + 0.055) / 1.055).powf(2.4) * 100.0
    }
}

/// Linear RGB in 0..=100 to an 8-bit sRGB component, rounded half up and clamped.
fn delinearized(component: f64) -> u8 {
    let normalized = component / 100.0;
    let d = if normalized <= 0.0031308 {
        normalized * 12.92
    } else {
        1.055 * normalized.powf(1.0 / 2.4) - 0.055
    };
    (d * 255.0 + 0.5).floor().clamp(0.0, 255.0) as u8
}

pub(super) fn argb_from_linrgb(linrgb: [f64; 3]) -> u32 {
    argb_from_rgb(
        delinearized(linrgb[0]),
        delinearized(linrgb[1]),
        delinearized(linrgb[2]),
    )
}

fn lab_inv_f(ft: f64) -> f64 {
    let e = 216.0 / 24389.0;
    let kappa = 24389.0 / 27.0;
    let ft3 = ft * ft * ft;
    if ft3 > e {
        ft3
    } else {
        (116.0 * ft - 16.0) / kappa
    }
}

pub(super) fn y_from_lstar(lstar: f64) -> f64 {
    100.0 * lab_inv_f((lstar + 16.0) / 116.0)
}

fn lab_f(t: f64) -> f64 {
    let e = 216.0 / 24389.0;
    let kappa = 24389.0 / 27.0;
    if t > e {
        t.cbrt()
    } else {
        (kappa * t + 16.0) / 116.0
    }
}

/// `ColorUtils.lstarFromY`: relative luminance Y (0..=100) to L* (HCT tone).
pub(super) fn lstar_from_y(y: f64) -> f64 {
    116.0 * lab_f(y / 100.0) - 16.0
}

/// `ColorUtils.lstarFromArgb`: the HCT tone of an ARGB color.
pub(super) fn lstar_from_argb(argb: u32) -> f64 {
    let y = SRGB_TO_XYZ[1][0] * linearized((argb >> 16) as u8)
        + SRGB_TO_XYZ[1][1] * linearized((argb >> 8) as u8)
        + SRGB_TO_XYZ[1][2] * linearized(argb as u8);
    lstar_from_y(y)
}

pub(super) fn argb_from_lstar(lstar: f64) -> u32 {
    let c = delinearized(y_from_lstar(lstar));
    argb_from_rgb(c, c, c)
}

/// CAM16 viewing conditions (`ViewingConditions`), only the default instance is used.
pub(super) struct ViewingConditions {
    pub n: f64,
    pub aw: f64,
    pub nbb: f64,
    pub ncb: f64,
    pub c: f64,
    pub nc: f64,
    pub rgb_d: [f64; 3],
    pub fl: f64,
    pub z: f64,
}

/// `ViewingConditions.DEFAULT`: sRGB-like, D65 white, 50 L* background, average surround.
pub(super) static DEFAULT_VIEWING: LazyLock<ViewingConditions> = LazyLock::new(|| {
    let white = WHITE_POINT_D65;
    let adapting_luminance = 200.0 / std::f64::consts::PI * y_from_lstar(50.0) / 100.0;
    let background_lstar: f64 = 50.0;
    let surround = 2.0;

    let [rw, gw, bw] = matrix_multiply(white, &XYZ_TO_CAM16RGB);
    let f = 0.8 + surround / 10.0;
    let c = if f >= 0.9 {
        lerp(0.59, 0.69, (f - 0.9) * 10.0)
    } else {
        lerp(0.525, 0.59, (f - 0.8) * 10.0)
    };
    let d = (f * (1.0 - (1.0 / 3.6) * ((-adapting_luminance - 42.0) / 92.0).exp())).clamp(0.0, 1.0);
    let rgb_d = [
        d * (100.0 / rw) + 1.0 - d,
        d * (100.0 / gw) + 1.0 - d,
        d * (100.0 / bw) + 1.0 - d,
    ];
    let k = 1.0 / (5.0 * adapting_luminance + 1.0);
    let k4 = k * k * k * k;
    let k4f = 1.0 - k4;
    let fl = k4 * adapting_luminance + 0.1 * k4f * k4f * (5.0 * adapting_luminance).cbrt();
    let n = y_from_lstar(background_lstar.max(0.1)) / white[1];
    let z = 1.48 + n.sqrt();
    let nbb = 0.725 / n.powf(0.2);
    let adapt = |x: f64| {
        let f = (fl * x / 100.0).powf(0.42);
        400.0 * f / (f + 27.13)
    };
    let rgb_a = [
        adapt(rgb_d[0] * rw),
        adapt(rgb_d[1] * gw),
        adapt(rgb_d[2] * bw),
    ];
    let aw = (2.0 * rgb_a[0] + rgb_a[1] + 0.05 * rgb_a[2]) * nbb;
    ViewingConditions {
        n,
        aw,
        nbb,
        ncb: nbb,
        c,
        nc: f,
        rgb_d,
        fl,
        z,
    }
});

/// CAM16 hue (degrees) and chroma of an ARGB color under the default viewing conditions
/// (`Cam16.fromInt`); HCT shares both with CAM16.
pub(super) fn hue_chroma(argb: u32) -> (f64, f64) {
    let vc = &*DEFAULT_VIEWING;
    let rgb = [
        linearized((argb >> 16) as u8),
        linearized((argb >> 8) as u8),
        linearized(argb as u8),
    ];
    let xyz = matrix_multiply(rgb, &SRGB_TO_XYZ);
    let t = matrix_multiply(xyz, &XYZ_TO_CAM16RGB);
    let adapt = |i: usize| {
        let d = vc.rgb_d[i] * t[i];
        let af = (vc.fl * d.abs() / 100.0).powf(0.42);
        signum(d) * 400.0 * af / (af + 27.13)
    };
    let (ra, ga, ba) = (adapt(0), adapt(1), adapt(2));

    let a = (11.0 * ra + -12.0 * ga + ba) / 11.0;
    let b = (ra + ga - 2.0 * ba) / 9.0;
    let u = (20.0 * ra + 20.0 * ga + 21.0 * ba) / 20.0;
    let p2 = (40.0 * ra + 20.0 * ga + ba) / 20.0;
    let hue = sanitize_degrees(b.atan2(a).to_degrees());

    let ac = p2 * vc.nbb;
    let j = 100.0 * (ac / vc.aw).powf(vc.c * vc.z);
    let hue_prime = if hue < 20.14 { hue + 360.0 } else { hue };
    let e_hue = 0.25 * ((hue_prime.to_radians() + 2.0).cos() + 3.8);
    let p1 = 50000.0 / 13.0 * e_hue * vc.nc * vc.ncb;
    let t = p1 * a.hypot(b) / (u + 0.305);
    let alpha = (1.64 - 0.29f64.powf(vc.n)).powf(0.73) * t.powf(0.9);
    let chroma = alpha * (j / 100.0).sqrt();
    (hue, chroma)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hue_and_chroma_match_reference() {
        // Material Color Utilities hct_test: red, green, blue, white.
        let near = |(h, c): (f64, f64), (eh, ec): (f64, f64)| {
            assert!(
                (h - eh).abs() < 0.0005 && (c - ec).abs() < 0.0005,
                "{h} {c}"
            );
        };
        near(hue_chroma(0xffff0000), (27.408, 113.358));
        near(hue_chroma(0xff00ff00), (142.140, 108.410));
        near(hue_chroma(0xff0000ff), (282.788, 87.231));
        near(hue_chroma(0xffffffff), (209.492, 2.869));
    }

    #[test]
    fn lstar_grays() {
        assert_eq!(argb_from_lstar(0.0), 0xff000000);
        assert_eq!(argb_from_lstar(100.0), 0xffffffff);
        assert_eq!(argb_from_lstar(50.0), 0xff777777);
        for lstar in [0.0, 12.5, 50.0, 87.25, 100.0] {
            assert!((lstar_from_y(y_from_lstar(lstar)) - lstar).abs() < 1e-9);
        }
        // Material Color Utilities hct_test: blue's tone is 32.302.
        assert!((lstar_from_argb(0xff0000ff) - 32.302).abs() < 0.001);
    }
}
