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
// dynamiccolor/{DynamicColor,DynamicScheme}.java, scheme/SchemeTonalSpot.java and
// palettes/TonalPalette.java (KeyColor) @ android-15.0.0_r36, and from AOSP
// frameworks/base packages/SystemUI/src/com/android/systemui/theme/ThemeOverlayController.java
// @ android-15.0.0_r36 (resource naming, fixed colors from the light scheme).

//! Material 3 dynamic color roles from a seed: the `system_<role>_light` / `_dark` and fixed
//! `system_<role>` framework-res colors Android 15's SystemUI overlays next to the tonal
//! palettes.
//!
//! A scheme (`DynamicScheme` for `SchemeTonalSpot`) is the five tonal-spot palettes plus the
//! fixed error palette, a light/dark flag and a contrast level. Each role's tone starts from
//! its base tone and is pushed until it meets its contrast curve against its background(s)
//! (`DynamicColor.getTone`), with tone-delta pairs kept apart; the color is then the role's
//! palette at that tone.

use super::{
    contrast::{self, ContrastCurve},
    hct::{hue_chroma, lstar_from_argb},
    roles::{BaseTone, Bg, FIXED, Level, Polarity, ROLE_COUNT, Role, Spec, THEMED},
    seed_hue,
    solver::solve_to_int,
    tonal_spot,
};

/// `DynamicScheme`'s error palette: hue 25, chroma 84, whatever the seed.
const ERROR_PALETTE: (f64, f64) = (25.0, 84.0);

/// The Material 3 role colors for one seed and contrast level, as SystemUI writes them into
/// the `android` package: opaque ARGB except `system_control_highlight_*`, which carries
/// alpha.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DynamicColors {
    light: [u32; THEMED.len()],
    dark: [u32; THEMED.len()],
    fixed: [u32; FIXED.len()],
}

impl DynamicColors {
    /// Roles for a seed color (`0xRRGGBB`; alpha ignored, near-gray seeds fall back to
    /// Google blue as for [`Palette::from_seed`](super::Palette::from_seed)) at a contrast
    /// level in -1..=1: `UiModeManager.getContrast()`, 0 standard, 0.5 medium, 1 high.
    pub fn from_seed(seed: u32, contrast: f64) -> DynamicColors {
        let (palettes, key_tones) = scheme_palettes(seed);
        let mut light = Scheme::new(&palettes, &key_tones, false, contrast);
        let mut dark = Scheme::new(&palettes, &key_tones, true, contrast);
        DynamicColors {
            light: THEMED.map(|role| light.argb(role)),
            dark: THEMED.map(|role| dark.argb(role)),
            fixed: FIXED.map(|role| light.argb(role)),
        }
    }

    /// Every color with its framework-res resource name: `system_<role>_light` and
    /// `system_<role>_dark` for the themed roles, then `system_<role>` for the fixed ones.
    pub fn named(&self) -> impl Iterator<Item = (String, u32)> + '_ {
        let themed = THEMED.iter().enumerate().flat_map(|(i, role)| {
            let name = role.spec().name;
            [
                (format!("system_{name}_light"), self.light[i]),
                (format!("system_{name}_dark"), self.dark[i]),
            ]
        });
        let fixed = FIXED
            .iter()
            .zip(&self.fixed)
            .map(|(role, &argb)| (format!("system_{}", role.spec().name), argb));
        themed.chain(fixed)
    }
}

/// The scheme's `(hue, chroma)` per `Pal` and the key color tones of all but error; shared by
/// the light and dark schemes.
fn scheme_palettes(seed: u32) -> ([(f64, f64); 6], [f64; 5]) {
    let accents = tonal_spot(seed_hue(seed));
    let [a1, a2, a3, n1, n2] = accents;
    (
        [a1, a2, a3, n1, n2, ERROR_PALETTE],
        accents.map(|(h, c)| key_color_tone(h, c)),
    )
}

/// One `DynamicScheme` with a per-role tone cache.
struct Scheme<'a> {
    /// `(hue, chroma)` indexed by `Pal`.
    palettes: &'a [(f64, f64); 6],
    /// Key color tones of all palettes but error, indexed by `Pal`.
    key_tones: &'a [f64; 5],
    dark: bool,
    contrast: f64,
    /// Solved tones; NaN until computed.
    tones: [f64; ROLE_COUNT],
}

impl<'a> Scheme<'a> {
    fn new(
        palettes: &'a [(f64, f64); 6],
        key_tones: &'a [f64; 5],
        dark: bool,
        contrast: f64,
    ) -> Scheme<'a> {
        Scheme {
            palettes,
            key_tones,
            dark,
            contrast,
            tones: [f64::NAN; ROLE_COUNT],
        }
    }

    /// `DynamicColor.getArgb`.
    fn argb(&mut self, role: Role) -> u32 {
        let spec = role.spec();
        let tone = self.tone(role);
        let (hue, chroma) = self.palettes[spec.palette as usize];
        let argb = solve_to_int(hue, chroma, tone);
        match spec.opacity {
            None => argb,
            Some((light, dark)) => {
                let fraction = if self.dark { dark } else { light };
                let alpha = java_round(fraction * 255.0).clamp(0.0, 255.0) as u32;
                (argb & 0x00ff_ffff) | alpha << 24
            }
        }
    }

    fn base_tone(&self, spec: &Spec) -> f64 {
        match spec.tone {
            BaseTone::KeyColor => self.key_tones[spec.palette as usize],
            BaseTone::Mode(light, dark) => match if self.dark { dark } else { light } {
                Level::Tone(t) => t,
                Level::Curve(curve) => curve.get(self.contrast),
            },
        }
    }

    fn curve(&self, spec: &Spec) -> f64 {
        spec.curve
            .map(|c: ContrastCurve| c.get(self.contrast))
            .expect("a role with a background or in a pair has a contrast curve")
    }

    fn background_tone(&mut self, bg: Bg) -> f64 {
        let role = match bg {
            Bg::Role(role) => role,
            Bg::HighestSurface if self.dark => Role::SurfaceBright,
            Bg::HighestSurface => Role::SurfaceDim,
        };
        self.tone(role)
    }

    /// `DynamicColor.getTone`, memoized per role.
    fn tone(&mut self, role: Role) -> f64 {
        let cached = self.tones[role as usize];
        if !cached.is_nan() {
            return cached;
        }
        let tone = self.solve_tone(role);
        self.tones[role as usize] = tone;
        tone
    }

    fn solve_tone(&mut self, role: Role) -> f64 {
        let spec = role.spec();
        let decreasing_contrast = self.contrast < 0.0;

        // Case 1: a pair of colors with a tone delta constraint.
        if let Some(pair) = spec.pair {
            let bg = spec.background.expect("paired roles have a background");
            let bg_tone = self.background_tone(bg);
            let a_is_nearer = match pair.polarity {
                Polarity::Nearer => true,
                Polarity::Lighter => !self.dark,
                Polarity::Darker => self.dark,
            };
            let (nearer, farther) = if a_is_nearer {
                (pair.a, pair.b)
            } else {
                (pair.b, pair.a)
            };
            let (nearer_spec, farther_spec) = (nearer.spec(), farther.spec());
            let am_nearer = role == nearer;
            let delta = pair.delta;
            let expansion_dir = if self.dark { 1.0 } else { -1.0 };

            // 1st round: solve each to its minimum contrast.
            let n_contrast = self.curve(&nearer_spec);
            let f_contrast = self.curve(&farther_spec);
            let n_initial = self.base_tone(&nearer_spec);
            let mut n_tone = if contrast::ratio_of_tones(bg_tone, n_initial) >= n_contrast {
                n_initial
            } else {
                foreground_tone(bg_tone, n_contrast)
            };
            let f_initial = self.base_tone(&farther_spec);
            let mut f_tone = if contrast::ratio_of_tones(bg_tone, f_initial) >= f_contrast {
                f_initial
            } else {
                foreground_tone(bg_tone, f_contrast)
            };
            if decreasing_contrast {
                n_tone = foreground_tone(bg_tone, n_contrast);
                f_tone = foreground_tone(bg_tone, f_contrast);
            }

            if (f_tone - n_tone) * expansion_dir < delta {
                // 2nd round: expand farther to match delta.
                f_tone = (n_tone + delta * expansion_dir).clamp(0.0, 100.0);
                if (f_tone - n_tone) * expansion_dir < delta {
                    // 3rd round: contract nearer to match delta.
                    n_tone = (f_tone - delta * expansion_dir).clamp(0.0, 100.0);
                }
            }

            // Avoid the 50-59 awkward zone.
            let move_both = |n_tone: &mut f64, f_tone: &mut f64| {
                if expansion_dir > 0.0 {
                    *n_tone = 60.0;
                    *f_tone = f_tone.max(*n_tone + delta * expansion_dir);
                } else {
                    *n_tone = 49.0;
                    *f_tone = f_tone.min(*n_tone + delta * expansion_dir);
                }
            };
            if (50.0..60.0).contains(&n_tone) {
                move_both(&mut n_tone, &mut f_tone);
            } else if (50.0..60.0).contains(&f_tone) {
                if pair.stay_together {
                    move_both(&mut n_tone, &mut f_tone);
                } else if expansion_dir > 0.0 {
                    f_tone = 60.0;
                } else {
                    f_tone = 49.0;
                }
            }

            return if am_nearer { n_tone } else { f_tone };
        }

        // Case 2: no pair; solve for itself.
        let mut answer = self.base_tone(&spec);
        let Some(bg) = spec.background else {
            return answer;
        };
        let bg_tone = self.background_tone(bg);
        let desired = self.curve(&spec);
        if contrast::ratio_of_tones(bg_tone, answer) < desired || decreasing_contrast {
            answer = foreground_tone(bg_tone, desired);
        }
        if spec.is_background && (50.0..60.0).contains(&answer) {
            answer = if contrast::ratio_of_tones(49.0, bg_tone) >= desired {
                49.0
            } else {
                60.0
            };
        }

        // Case 3: two backgrounds.
        let Some(second) = spec.second_background else {
            return answer;
        };
        let bg_tone2 = self.tone(second);
        let upper = bg_tone.max(bg_tone2);
        let lower = bg_tone.min(bg_tone2);
        if contrast::ratio_of_tones(upper, answer) >= desired
            && contrast::ratio_of_tones(lower, answer) >= desired
        {
            return answer;
        }
        let light_option = contrast::lighter(upper, desired);
        let dark_option = contrast::darker(lower, desired);
        if tone_prefers_light_foreground(bg_tone) || tone_prefers_light_foreground(bg_tone2) {
            return light_option.unwrap_or(100.0);
        }
        match (light_option, dark_option) {
            (Some(only), None) | (None, Some(only)) => only,
            (_, dark) => dark.unwrap_or(0.0),
        }
    }
}

/// Java's `Math.round` for doubles: half up.
fn java_round(x: f64) -> f64 {
    (x + 0.5).floor()
}

/// `DynamicColor.foregroundTone`: the tone with `ratio` contrast against `bg_tone`, lighter
/// or darker as the background prefers.
fn foreground_tone(bg_tone: f64, ratio: f64) -> f64 {
    let lighter_tone = contrast::lighter_unsafe(bg_tone, ratio);
    let darker_tone = contrast::darker_unsafe(bg_tone, ratio);
    let lighter_ratio = contrast::ratio_of_tones(lighter_tone, bg_tone);
    let darker_ratio = contrast::ratio_of_tones(darker_tone, bg_tone);
    if tone_prefers_light_foreground(bg_tone) {
        // When both fall short by about the same, lighter wins (avoids flicker to black at
        // very high requested ratios).
        let negligible_difference = (lighter_ratio - darker_ratio).abs() < 0.1
            && lighter_ratio < ratio
            && darker_ratio < ratio;
        if lighter_ratio >= ratio || lighter_ratio >= darker_ratio || negligible_difference {
            lighter_tone
        } else {
            darker_tone
        }
    } else if darker_ratio >= ratio || darker_ratio >= lighter_ratio {
        darker_tone
    } else {
        lighter_tone
    }
}

fn tone_prefers_light_foreground(tone: f64) -> bool {
    java_round(tone) < 60.0
}

/// `TonalPalette.KeyColor.create().getTone()`: the tone of the first color, searching
/// outwards from T50, that reaches `chroma` at `hue` (or the most chromatic one).
fn key_color_tone(hue: f64, chroma: f64) -> f64 {
    const PIVOT: i32 = 50;
    const EPSILON: f64 = 0.01;
    let mut max_chroma_cache = [f64::NAN; 101];
    let mut max_chroma = |tone: i32| {
        let slot = &mut max_chroma_cache[tone as usize];
        if slot.is_nan() {
            *slot = hue_chroma(solve_to_int(hue, 200.0, tone as f64)).1;
        }
        *slot
    };
    let tone_of = |tone: i32| lstar_from_argb(solve_to_int(hue, chroma, tone as f64));

    let (mut lower, mut upper) = (0, 100);
    while lower < upper {
        let mid = (lower + upper) / 2;
        let is_ascending = max_chroma(mid) < max_chroma(mid + 1);
        if max_chroma(mid) >= chroma - EPSILON {
            // Both halves may hold an answer; keep the one nearer the pivot.
            if (lower - PIVOT).abs() < (upper - PIVOT).abs() {
                upper = mid;
            } else {
                if lower == mid {
                    return tone_of(lower);
                }
                lower = mid;
            }
        } else if is_ascending {
            lower = mid + 1;
        } else {
            upper = mid;
        }
    }
    tone_of(lower)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    fn roles(seed: u32, contrast: f64) -> HashMap<String, u32> {
        DynamicColors::from_seed(seed, contrast).named().collect()
    }

    fn check(colors: &HashMap<String, u32>, suffix: &str, expected: &[(&str, u32)]) {
        for &(role, argb) in expected {
            let name = format!("system_{role}{suffix}");
            assert_eq!(colors[&name], argb, "{name}: {:#010x}", colors[&name]);
        }
    }

    // Material Color Utilities
    // swift/Tests/MaterialColorUtilitiesTests/SchemeTests/SchemeTonalSpotTests.swift
    // @ 64e2c9e6731f2e246fa5e5945a668c373792a106 (SchemeTonalSpot, contrast 0).
    #[test]
    fn tonal_spot_matches_mcu_scheme_tests() {
        let blue = roles(0x0000ff, 0.0);
        check(&blue, "_light", &[("primary", 0xff555992)]);
        check(&blue, "_dark", &[("primary", 0xffbec2ff)]);

        let purple = roles(0x6750a4, 0.0);
        check(
            &purple,
            "_light",
            &[
                ("primary", 0xff65558f),
                ("secondary", 0xff625b71),
                ("tertiary", 0xff7e5260),
                ("surface", 0xfffdf7ff),
                ("on_surface", 0xff1d1b20),
            ],
        );
        check(
            &purple,
            "_dark",
            &[
                ("primary", 0xffcfbdfe),
                ("secondary", 0xffcbc2db),
                ("tertiary", 0xffefb8c8),
                ("surface", 0xff141218),
                ("on_surface", 0xffe6e0e9),
            ],
        );

        let magenta = roles(0xfa2bec, 0.0);
        check(
            &magenta,
            "_light",
            &[
                ("primary", 0xff814c77),
                ("on_primary", 0xffffffff),
                ("primary_container", 0xffffd7f3),
                ("on_primary_container", 0xff67355e),
                ("secondary", 0xff6e5868),
                ("on_secondary", 0xffffffff),
                ("secondary_container", 0xfff8daee),
                ("on_secondary_container", 0xff554050),
                ("tertiary", 0xff815343),
                ("on_tertiary", 0xffffffff),
                ("tertiary_container", 0xffffdbd0),
                ("on_tertiary_container", 0xff663c2d),
                ("error", 0xffba1a1a),
                ("on_error", 0xffffffff),
                ("error_container", 0xffffdad6),
                ("on_error_container", 0xff93000a),
                ("background", 0xfffff7f9),
                ("on_background", 0xff201a1e),
                ("surface", 0xfffff7f9),
                ("on_surface", 0xff201a1e),
                ("surface_variant", 0xffeedee7),
                ("on_surface_variant", 0xff4e444b),
                ("outline", 0xff80747b),
                ("outline_variant", 0xffd2c2cb),
                ("shadow", 0xff000000),
                ("scrim", 0xff000000),
                ("inverse_surface", 0xff362e33),
                ("inverse_on_surface", 0xfffaedf3),
                ("inverse_primary", 0xfff3b2e4),
            ],
        );
        check(
            &magenta,
            "_dark",
            &[
                ("primary", 0xfff3b2e4),
                ("on_primary", 0xff4d1f47),
                ("primary_container", 0xff67355e),
                ("on_primary_container", 0xffffd7f3),
                ("secondary", 0xffdbbed1),
                ("on_secondary", 0xff3e2a39),
                ("secondary_container", 0xff554050),
                ("on_secondary_container", 0xfff8daee),
                ("tertiary", 0xfff5b9a5),
                ("on_tertiary", 0xff4c2619),
                ("tertiary_container", 0xff663c2d),
                ("on_tertiary_container", 0xffffdbd0),
                ("error", 0xffffb4ab),
                ("on_error", 0xff690005),
                ("error_container", 0xff93000a),
                ("on_error_container", 0xffffdad6),
                ("background", 0xff181216),
                ("on_background", 0xffecdfe5),
                ("surface", 0xff181216),
                ("on_surface", 0xffecdfe5),
                ("surface_variant", 0xff4e444b),
                ("on_surface_variant", 0xffd2c2cb),
                ("outline", 0xff9a8d95),
                ("outline_variant", 0xff4e444b),
                ("shadow", 0xff000000),
                ("scrim", 0xff000000),
                ("inverse_surface", 0xffecdfe5),
                ("inverse_on_surface", 0xff362e33),
                ("inverse_primary", 0xff814c77),
            ],
        );
    }

    fn with_scheme<R>(seed: u32, dark: bool, contrast: f64, f: impl FnOnce(&mut Scheme) -> R) -> R {
        let (palettes, key_tones) = scheme_palettes(seed);
        f(&mut Scheme::new(&palettes, &key_tones, dark, contrast))
    }

    fn scheme_tone(seed: u32, dark: bool, contrast: f64, role: Role) -> f64 {
        with_scheme(seed, dark, contrast, |s| s.tone(role))
    }

    // Material Color Utilities DynamicColorTests.swift (same commit), testContrastPairs for
    // SchemeTonalSpot: text/surface pairs keep 4.5:1 at contrast >= 0, 3:1 below.
    #[test]
    fn text_surface_pairs_meet_contrast() {
        use Role::*;
        let pairs = [
            (OnPrimary, Primary),
            (OnPrimaryContainer, PrimaryContainer),
            (OnSecondary, Secondary),
            (OnSecondaryContainer, SecondaryContainer),
            (OnTertiary, Tertiary),
            (OnTertiaryContainer, TertiaryContainer),
            (OnError, Error),
            (OnErrorContainer, ErrorContainer),
            (OnBackground, Background),
            (OnSurfaceVariant, SurfaceBright),
            (OnSurfaceVariant, SurfaceDim),
        ];
        for seed in [0xff0000, 0xffff00, 0x00ff00, 0x0000ff] {
            for contrast in [-1.0, -0.5, 0.0, 0.5, 1.0] {
                for dark in [false, true] {
                    let minimum = if contrast >= 0.0 { 4.5 } else { 3.0 };
                    for (fg, bg) in pairs {
                        // The tone of the final ARGB, as MCU's getHct(scheme).tone reads it.
                        let (fg_tone, bg_tone) = with_scheme(seed, dark, contrast, |s| {
                            (lstar_from_argb(s.argb(fg)), lstar_from_argb(s.argb(bg)))
                        });
                        let ratio = contrast::ratio_of_tones(fg_tone, bg_tone);
                        assert!(
                            ratio >= minimum,
                            "{seed:06x} {contrast} dark={dark} {fg:?}/{bg:?}: {ratio}"
                        );
                    }
                }
            }
        }
    }

    // DynamicColorTests.swift testFixedColorsInNonMonochromeSchemes: red, dark, contrast 0.
    #[test]
    fn fixed_color_tones() {
        use Role::*;
        let expected = [
            (PrimaryFixed, 90.0),
            (PrimaryFixedDim, 80.0),
            (OnPrimaryFixed, 10.0),
            (OnPrimaryFixedVariant, 30.0),
            (SecondaryFixed, 90.0),
            (SecondaryFixedDim, 80.0),
            (OnSecondaryFixed, 10.0),
            (OnSecondaryFixedVariant, 30.0),
            (TertiaryFixed, 90.0),
            (TertiaryFixedDim, 80.0),
            (OnTertiaryFixed, 10.0),
            (OnTertiaryFixedVariant, 30.0),
        ];
        for (role, tone) in expected {
            let t = scheme_tone(0xff0000, true, 0.0, role);
            assert!((t - tone).abs() <= 1.0, "{role:?}: {t}");
        }
    }

    // TonalPalettesTests.swift testKeyColor_*: the key color reaches the requested chroma
    // (or the hue's peak) and sits near T50 for low chroma.
    #[test]
    fn key_color_search() {
        let chroma_at = |hue: f64, chroma: f64| {
            let t = key_color_tone(hue, chroma);
            (t, hue_chroma(solve_to_int(hue, chroma, t)).1)
        };
        let (t, c) = chroma_at(50.0, 60.0);
        assert!((c - 60.0).abs() < 0.5 && t > 0.0 && t < 100.0, "{t} {c}");
        let (t, c) = chroma_at(149.0, 200.0);
        assert!(c > 89.0 && t > 0.0 && t < 100.0, "{t} {c}");
        let (t, c) = chroma_at(50.0, 3.0);
        assert!((c - 3.0).abs() < 0.5 && (t - 50.0).abs() < 0.5, "{t} {c}");
    }

    #[test]
    fn control_highlight_carries_alpha() {
        let colors = roles(0x4285f4, 0.0);
        assert_eq!(colors["system_control_highlight_light"], 0x1f000000);
        assert_eq!(colors["system_control_highlight_dark"], 0x33ffffff);
    }

    #[test]
    fn high_contrast_follows_the_curves() {
        use Role::*;
        let ratio = |contrast: f64| {
            with_scheme(0x4285f4, false, contrast, |s| {
                contrast::ratio_of_tones(s.tone(OnPrimaryContainer), s.tone(PrimaryContainer))
            })
        };
        // on_primary_container asks 11:1 at high contrast; MCU's primary_container drops to
        // T31 there, so white text tops out near 9:1 (more than standard's T30 on T90).
        assert!(ratio(1.0) > ratio(0.0), "{} vs {}", ratio(1.0), ratio(0.0));
        assert_eq!(scheme_tone(0x4285f4, false, 1.0, SurfaceDim), 75.0);
        assert_eq!(scheme_tone(0x4285f4, true, 1.0, SurfaceBright), 34.0);
    }

    #[test]
    fn names_are_unique_and_complete() {
        let colors = DynamicColors::from_seed(0x4285f4, 0.0);
        let names: Vec<String> = colors.named().map(|(n, _)| n).collect();
        assert_eq!(names.len(), THEMED.len() * 2 + FIXED.len());
        assert_eq!(names.len(), 156);
        let unique: std::collections::HashSet<_> = names.iter().collect();
        assert_eq!(unique.len(), names.len());
        for name in [
            "system_palette_key_color_neutral_variant_dark",
            "system_surface_container_high_light",
            "system_on_primary_fixed_variant",
            "system_primary_fixed_dim",
            "system_on_shade_inactive_variant_light",
            "system_text_secondary_and_tertiary_inverse_disabled_dark",
        ] {
            assert!(unique.contains(&name.to_owned()), "{name}");
        }
        // Every role is listed exactly once.
        let mut seen = [false; ROLE_COUNT];
        for role in THEMED.iter().chain(&FIXED) {
            assert!(!std::mem::replace(&mut seen[*role as usize], true));
        }
        assert!(seen.iter().all(|&s| s));
    }
}
