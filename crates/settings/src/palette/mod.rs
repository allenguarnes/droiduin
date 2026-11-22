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
// java/palettes/TonalPalette.java and the TONAL_SPOT palettes of
// java/dynamiccolor/ColorSpec2021.java, and from AOSP
// frameworks/libs/systemui/monet/src/com/android/systemui/monet/{ColorScheme,TonalPalette}.java
// @ android-15.0.0_r36 (seed fallback and shade-to-tone mapping).

//! Material You system palettes: the 65 framework-res colors `system_accent{1,2,3}_<shade>` and
//! `system_neutral{1,2}_<shade>` generated from one seed color, as Android 12+ does for the
//! default "tonal spot" style, and ([`DynamicColors`]) the Material 3 role colors Android 15
//! derives from the same palettes.
//!
//! The seed's HCT hue drives five tonal palettes (Material Color Utilities' `SchemeTonalSpot`,
//! 2021 spec, which Android 15 uses): accent1 chroma 36, accent2 chroma 16, accent3 hue + 60°
//! chroma 24, neutral1 chroma 6, neutral2 chroma 8. Shade `s` is tone `(1000 - s) / 10`.

mod contrast;
mod dynamic;
mod hct;
mod roles;
mod solver;

pub use dynamic::DynamicColors;

/// The shades framework-res defines for every system palette, lightest first.
pub const SHADES: [u16; 13] = [0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000];

/// Palette names in framework-res order of `system_<name>_<shade>`.
pub const NAMES: [&str; 5] = ["accent1", "accent2", "accent3", "neutral1", "neutral2"];

/// Android's fallback seed when the requested one is (nearly) gray: `ColorScheme.GOOGLE_BLUE`.
const GOOGLE_BLUE: u32 = 0xff1b6ef3;

/// The five system tonal palettes. Colors are opaque ARGB (`0xffRRGGBB`), the `int` format of
/// Android color resources.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Palette {
    /// Indexed `[palette][shade]` in the order of [`NAMES`] and [`SHADES`].
    pub colors: [[u32; 13]; 5],
}

impl Palette {
    /// Palettes for a seed color (`0xRRGGBB`; any alpha byte is ignored). A seed with chroma
    /// below 5 is replaced by Google blue, as Android does for every style but "content".
    pub fn from_seed(seed: u32) -> Palette {
        Palette {
            colors: tonal_spot(seed_hue(seed))
                .map(|(h, c)| SHADES.map(|shade| tone(h, c, 100 - shade / 10))),
        }
    }

    /// Every color with its framework-res resource name (`system_accent1_0`, ...).
    pub fn named(&self) -> impl Iterator<Item = (String, u32)> + '_ {
        NAMES.iter().zip(&self.colors).flat_map(|(name, colors)| {
            SHADES
                .iter()
                .zip(colors)
                .map(move |(shade, &argb)| (format!("system_{name}_{shade}"), argb))
        })
    }
}

/// The HCT hue a seed (`0xRRGGBB`) drives the scheme with: its own, or Google blue's when its
/// chroma is below 5 (`ColorScheme`'s fallback for every style but "content").
fn seed_hue(seed: u32) -> f64 {
    let (hue, chroma) = hct::hue_chroma(0xff00_0000 | seed);
    if chroma < 5.0 {
        hct::hue_chroma(GOOGLE_BLUE).0
    } else {
        hue
    }
}

/// `SchemeTonalSpot`'s `(hue, chroma)` for accent1, accent2, accent3, neutral1, neutral2.
fn tonal_spot(hue: f64) -> [(f64, f64); 5] {
    [
        (hue, 36.0),
        (hue, 16.0),
        (hct::sanitize_degrees(hue + 60.0), 24.0),
        (hue, 6.0),
        (hue, 8.0),
    ]
}

/// `TonalPalette.tone`: tone 99 of yellow hues is the average of tones 98 and 100, because
/// the in-gamut tone 99 there is visibly greenish.
fn tone(hue: f64, chroma: f64, tone: u16) -> u32 {
    if tone == 99 && (105.0..125.0).contains(&hue) {
        return average(
            solver::solve_to_int(hue, chroma, 98.0),
            solver::solve_to_int(hue, chroma, 100.0),
        );
    }
    solver::solve_to_int(hue, chroma, tone as f64)
}

fn average(a: u32, b: u32) -> u32 {
    let channel = |shift: u32| ((a >> shift & 0xff) + (b >> shift & 0xff)).div_ceil(2) << shift;
    0xff00_0000 | channel(16) | channel(8) | channel(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shade(palette: &Palette, index: usize, shade: u16) -> u32 {
        palette.colors[index][SHADES.iter().position(|&s| s == shade).unwrap()]
    }

    #[test]
    fn tonal_palette_of_blue_matches_reference() {
        // Material Color Utilities TonalPalettesTests.testOfTonesOfBlue: the seed's own hue
        // and chroma.
        let (h, c) = hct::hue_chroma(0xff0000ff);
        let expected = [
            (0, 0xff000000),
            (3, 0xff00003c),
            (10, 0xff00006e),
            (20, 0xff0001ac),
            (30, 0xff0000ef),
            (40, 0xff343dff),
            (50, 0xff5a64ff),
            (60, 0xff7c84ff),
            (70, 0xff9da3ff),
            (80, 0xffbec2ff),
            (90, 0xffe0e0ff),
            (95, 0xfff1efff),
            (99, 0xfffffbff),
            (100, 0xffffffff),
        ];
        for (t, argb) in expected {
            assert_eq!(tone(h, c, t), argb, "tone {t}");
        }
    }

    #[test]
    fn tonal_spot_matches_reference_schemes() {
        // Material Color Utilities SchemeTonalSpotTests (contrast 0): roles that are plain
        // palette tones. primary = accent1 T40 (600) light / T80 (200) dark, containers T90
        // (100), onSurface = neutral1 T10 (900) / T90 (100), outline = neutral2 T50 (500).
        let blue = Palette::from_seed(0x0000ff);
        assert_eq!(shade(&blue, 0, 600), 0xff555992);
        assert_eq!(shade(&blue, 0, 200), 0xffbec2ff);

        let purple = Palette::from_seed(0x6750a4);
        assert_eq!(shade(&purple, 0, 600), 0xff65558f);
        assert_eq!(shade(&purple, 1, 600), 0xff625b71);
        assert_eq!(shade(&purple, 2, 600), 0xff7e5260);
        assert_eq!(shade(&purple, 3, 900), 0xff1d1b20);
        assert_eq!(shade(&purple, 0, 200), 0xffcfbdfe);
        assert_eq!(shade(&purple, 1, 200), 0xffcbc2db);
        assert_eq!(shade(&purple, 2, 200), 0xffefb8c8);
        assert_eq!(shade(&purple, 3, 100), 0xffe6e0e9);

        let magenta = Palette::from_seed(0xfa2bec);
        assert_eq!(shade(&magenta, 0, 600), 0xff814c77);
        assert_eq!(shade(&magenta, 0, 100), 0xffffd7f3);
        assert_eq!(shade(&magenta, 0, 700), 0xff67355e);
        assert_eq!(shade(&magenta, 0, 200), 0xfff3b2e4);
        assert_eq!(shade(&magenta, 1, 600), 0xff6e5868);
        assert_eq!(shade(&magenta, 1, 100), 0xfff8daee);
        assert_eq!(shade(&magenta, 2, 600), 0xff815343);
        assert_eq!(shade(&magenta, 2, 100), 0xffffdbd0);
        assert_eq!(shade(&magenta, 3, 800), 0xff362e33);
        assert_eq!(shade(&magenta, 3, 50), 0xfffaedf3);
        assert_eq!(shade(&magenta, 4, 100), 0xffeedee7);
        assert_eq!(shade(&magenta, 4, 500), 0xff80747b);
        assert_eq!(shade(&magenta, 4, 200), 0xffd2c2cb);
        assert_eq!(shade(&magenta, 0, 0), 0xffffffff);
        assert_eq!(shade(&magenta, 0, 1000), 0xff000000);
    }

    #[test]
    fn gray_seed_falls_back_to_google_blue() {
        assert_eq!(
            Palette::from_seed(0x808080),
            Palette::from_seed(GOOGLE_BLUE)
        );
    }

    #[test]
    fn names_match_framework_res() {
        let names: Vec<String> = Palette::from_seed(0x4285f4)
            .named()
            .map(|(n, _)| n)
            .collect();
        assert_eq!(names.len(), 65);
        assert_eq!(names[0], "system_accent1_0");
        assert_eq!(names[1], "system_accent1_10");
        assert_eq!(names[12], "system_accent1_1000");
        assert_eq!(names[64], "system_neutral2_1000");
    }
}
