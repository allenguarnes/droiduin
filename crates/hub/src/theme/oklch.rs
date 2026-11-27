//! OKLCH, the perceptual color space the accent's tints are mixed in (Björn Ottosson's OKLab,
//! https://bottosson.github.io/posts/oklab/, in polar form as CSS Color 4 defines `oklch()`):
//! changing a color's chroma or hue there keeps its perceived lightness, so a tinted surface
//! stays as light as the neutral one it replaces. Also the WCAG 2 contrast ratio
//! (https://www.w3.org/TR/WCAG22/#dfn-contrast-ratio), to check text on the tints.

use gpui::{Hsla, Rgba};

/// A color in OKLCH: lightness 0..1, chroma (0 is grey; sRGB reaches about 0.37), hue in
/// degrees; with the alpha it came with.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Oklch {
    pub l: f32,
    pub c: f32,
    pub h: f32,
    pub alpha: f32,
}

impl Oklch {
    pub fn from_hsla(color: Hsla) -> Oklch {
        let rgba = Rgba::from(color);
        let [r, g, b] = [rgba.r, rgba.g, rgba.b].map(linear);
        let l = (0.412_221_46 * r + 0.536_332_55 * g + 0.051_445_995 * b).cbrt();
        let m = (0.211_903_5 * r + 0.680_699_5 * g + 0.107_396_96 * b).cbrt();
        let s = (0.088_302_46 * r + 0.281_718_85 * g + 0.629_978_7 * b).cbrt();
        let lab_l = 0.210_454_26 * l + 0.793_617_8 * m - 0.004_072_047 * s;
        let a = 1.977_998_5 * l - 2.428_592_2 * m + 0.450_593_7 * s;
        let b = 0.025_904_037 * l + 0.782_771_77 * m - 0.808_675_77 * s;
        Oklch {
            l: lab_l,
            c: a.hypot(b),
            h: b.atan2(a).to_degrees().rem_euclid(360.),
            alpha: rgba.a,
        }
    }

    /// The color in sRGB. One sRGB can't show keeps its lightness and hue and gets the most
    /// chroma that fits.
    pub fn to_hsla(self) -> Hsla {
        let rgb = |c: f32| self.linear_rgb(c);
        let fits = |c: [f32; 3]| c.iter().all(|v| (-1e-4..=1. + 1e-4).contains(v));
        let mut best = rgb(self.c);
        if !fits(best) {
            // Bisect the chroma: grey (0) always fits.
            let (mut lo, mut hi) = (0., self.c);
            best = rgb(0.);
            for _ in 0..24 {
                let mid = (lo + hi) / 2.;
                let candidate = rgb(mid);
                if fits(candidate) {
                    (lo, best) = (mid, candidate);
                } else {
                    hi = mid;
                }
            }
        }
        let [r, g, b] = best.map(|v| gamma(v.clamp(0., 1.)));
        Hsla::from(Rgba {
            r,
            g,
            b,
            a: self.alpha,
        })
    }

    /// Linear sRGB at this lightness and hue, with chroma `c`.
    fn linear_rgb(self, c: f32) -> [f32; 3] {
        let (a, b) = {
            let h = self.h.to_radians();
            (c * h.cos(), c * h.sin())
        };
        let l = (self.l + 0.396_337_78 * a + 0.215_803_76 * b).powi(3);
        let m = (self.l - 0.105_561_346 * a - 0.063_854_17 * b).powi(3);
        let s = (self.l - 0.089_484_18 * a - 1.291_485_5 * b).powi(3);
        [
            4.076_741_7 * l - 3.307_711_6 * m + 0.230_969_94 * s,
            -1.268_438 * l + 2.609_757_4 * m - 0.341_319_38 * s,
            -0.004_196_086_3 * l - 0.703_418_6 * m + 1.707_614_7 * s,
        ]
    }
}

/// An sRGB channel (0..1) in linear light.
fn linear(v: f32) -> f32 {
    match v <= 0.040_45 {
        true => v / 12.92,
        false => ((v + 0.055) / 1.055).powf(2.4),
    }
}

/// A linear channel (0..1) in sRGB.
fn gamma(v: f32) -> f32 {
    match v <= 0.003_130_8 {
        true => v * 12.92,
        false => 1.055 * v.powf(1. / 2.4) - 0.055,
    }
}

/// The WCAG 2 contrast ratio of two opaque colors, from 1 to 21. AA asks 4.5 for body text.
pub fn contrast(a: Hsla, b: Hsla) -> f32 {
    let luminance = |c: Hsla| {
        let c = Rgba::from(c);
        0.2126 * linear(c.r) + 0.7152 * linear(c.g) + 0.0722 * linear(c.b)
    };
    let (a, b) = (luminance(a), luminance(b));
    (a.max(b) + 0.05) / (a.min(b) + 0.05)
}

#[cfg(test)]
mod tests {
    use super::*;
    use gpui::rgb;

    fn hex(c: Hsla) -> u32 {
        let c = Rgba::from(c);
        let byte = |v: f32| (v.clamp(0., 1.) * 255.).round() as u32;
        byte(c.r) << 16 | byte(c.g) << 8 | byte(c.b)
    }

    #[test]
    fn matches_css_oklch() {
        // CSS Color 4's reference values: white, black, sRGB red, Google blue.
        let white = Oklch::from_hsla(rgb(0xffffff).into());
        assert!((white.l - 1.).abs() < 1e-3 && white.c < 1e-3, "{white:?}");
        let red = Oklch::from_hsla(rgb(0xff0000).into());
        assert!((red.l - 0.628).abs() < 2e-3, "{red:?}");
        assert!(
            (red.c - 0.2577).abs() < 2e-3 && (red.h - 29.23).abs() < 0.5,
            "{red:?}"
        );
        let blue = Oklch::from_hsla(rgb(0x4285f4).into());
        assert!((blue.h - 259.).abs() < 2., "{blue:?}");
    }

    #[test]
    fn round_trips_and_fits_out_of_gamut_colors() {
        for color in [0x0a0a0a, 0x737373, 0xadc6ff, 0x445e91, 0xf5f5f5] {
            let back = hex(Oklch::from_hsla(rgb(color).into()).to_hsla());
            let channels = |c: u32| [c >> 16, c >> 8 & 0xff, c & 0xff];
            let close = channels(back)
                .iter()
                .zip(channels(color))
                .all(|(a, b)| a.abs_diff(b) <= 1);
            assert!(close, "{color:06x} -> {back:06x}");
        }
        // Very light and very saturated: no sRGB color has it; the lightness stays.
        let wild = Oklch {
            l: 0.97,
            c: 0.3,
            h: 260.,
            alpha: 1.,
        };
        let fitted = Oklch::from_hsla(wild.to_hsla());
        assert!(
            (fitted.l - 0.97).abs() < 5e-3 && fitted.c < 0.1,
            "{fitted:?}"
        );
    }

    #[test]
    fn contrast_follows_wcag() {
        let (white, black) = (rgb(0xffffff).into(), rgb(0x000000).into());
        assert!((contrast(white, black) - 21.).abs() < 1e-3);
        assert!((contrast(white, white) - 1.).abs() < 1e-6);
        // #767676 on white is the classic 4.54:1.
        assert!((contrast(rgb(0x767676).into(), white) - 4.54).abs() < 0.01);
    }
}
