// Copyright 2022 Google LLC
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
// Derived from Material Color Utilities as shipped in AOSP external/libmonet
// contrast/Contrast.java and dynamiccolor/ContrastCurve.java @ android-15.0.0_r36.

//! WCAG contrast ratios between HCT tones (`Contrast`), and the per-contrast-level ratio or
//! tone targets of a dynamic color (`ContrastCurve`).

use super::hct::{lstar_from_y, y_from_lstar};

/// A computed ratio may fall this far short of the requested one and still count.
const CONTRAST_RATIO_EPSILON: f64 = 0.04;

/// Tone margin so that gamut mapping, which preserves L* only approximately, still meets the
/// ratio.
const LUMINANCE_GAMUT_MAP_TOLERANCE: f64 = 0.4;

fn ratio_of_ys(y1: f64, y2: f64) -> f64 {
    let lighter = y1.max(y2);
    let darker = if lighter == y2 { y1 } else { y2 };
    (lighter + 5.0) / (darker + 5.0)
}

/// Contrast ratio (1..=21) of two tones.
pub(super) fn ratio_of_tones(t1: f64, t2: f64) -> f64 {
    ratio_of_ys(y_from_lstar(t1), y_from_lstar(t2))
}

/// The tone at least `ratio` lighter than `tone`, if one exists in 0..=100.
pub(super) fn lighter(tone: f64, ratio: f64) -> Option<f64> {
    if !(0.0..=100.0).contains(&tone) {
        return None;
    }
    let dark_y = y_from_lstar(tone);
    let light_y = ratio * (dark_y + 5.0) - 5.0;
    if !(0.0..=100.0).contains(&light_y) {
        return None;
    }
    let real = ratio_of_ys(light_y, dark_y);
    if real < ratio && (real - ratio).abs() > CONTRAST_RATIO_EPSILON {
        return None;
    }
    let tone = lstar_from_y(light_y) + LUMINANCE_GAMUT_MAP_TOLERANCE;
    (0.0..=100.0).contains(&tone).then_some(tone)
}

/// The tone at least `ratio` darker than `tone`, if one exists in 0..=100.
pub(super) fn darker(tone: f64, ratio: f64) -> Option<f64> {
    if !(0.0..=100.0).contains(&tone) {
        return None;
    }
    let light_y = y_from_lstar(tone);
    let dark_y = (light_y + 5.0) / ratio - 5.0;
    if !(0.0..=100.0).contains(&dark_y) {
        return None;
    }
    let real = ratio_of_ys(light_y, dark_y);
    if real < ratio && (real - ratio).abs() > CONTRAST_RATIO_EPSILON {
        return None;
    }
    let tone = lstar_from_y(dark_y) - LUMINANCE_GAMUT_MAP_TOLERANCE;
    (0.0..=100.0).contains(&tone).then_some(tone)
}

/// [`lighter`], or 100 when no tone is light enough.
pub(super) fn lighter_unsafe(tone: f64, ratio: f64) -> f64 {
    lighter(tone, ratio).unwrap_or(100.0)
}

/// [`darker`], or 0 when no tone is dark enough.
pub(super) fn darker_unsafe(tone: f64, ratio: f64) -> f64 {
    darker(tone, ratio).unwrap_or(0.0)
}

/// A value at contrast levels -1 (low), 0 (normal), 0.5 (medium) and 1 (high), linearly
/// interpolated in between.
#[derive(Debug, Clone, Copy)]
pub(super) struct ContrastCurve(pub [f64; 4]);

impl ContrastCurve {
    pub(super) fn get(self, level: f64) -> f64 {
        let [low, normal, medium, high] = self.0;
        let lerp = |a: f64, b: f64, t: f64| (1.0 - t) * a + t * b;
        if level <= -1.0 {
            low
        } else if level < 0.0 {
            lerp(low, normal, level + 1.0)
        } else if level < 0.5 {
            lerp(normal, medium, level / 0.5)
        } else if level < 1.0 {
            lerp(medium, high, (level - 0.5) / 0.5)
        } else {
            high
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Material Color Utilities cpp/contrast/contrast_test.cc.
    #[test]
    fn impossible_or_out_of_range_requests() {
        assert_eq!(lighter(90.0, 10.0), None);
        assert_eq!(lighter(110.0, 2.0), None);
        assert_eq!(lighter(-10.0, 2.0), None);
        assert_eq!(lighter_unsafe(100.0, 2.0), 100.0);
        assert_eq!(darker(10.0, 20.0), None);
        assert_eq!(darker(110.0, 2.0), None);
        assert_eq!(darker(-10.0, 2.0), None);
        assert_eq!(darker_unsafe(0.0, 2.0), 0.0);
        assert!((ratio_of_tones(0.0, 100.0) - 21.0).abs() < 0.001);
    }

    #[test]
    fn curve_interpolates_between_levels() {
        let c = ContrastCurve([1.0, 3.0, 5.0, 9.0]);
        assert_eq!(c.get(-2.0), 1.0);
        assert_eq!(c.get(-0.5), 2.0);
        assert_eq!(c.get(0.0), 3.0);
        assert_eq!(c.get(0.25), 4.0);
        assert_eq!(c.get(0.75), 7.0);
        assert_eq!(c.get(1.0), 9.0);
    }
}
