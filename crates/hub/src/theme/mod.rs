//! The hub's own look, following the settings it edits: the effective night mode (light or
//! dark), the font scale (gpui-component sizes the window's rem from the theme's font size,
//! so it applies to all text and the rem-based spacing around it), and the accent color.
//!
//! With an effective accent (the desktop's, or the one chosen on Appearance) the hub's
//! interactive parts take its Material 3 primary color, the one apps get from it
//! (`system_primary_light` / `_dark`, with `system_on_primary_*` on it): primary buttons and
//! selected choices, switches, checkboxes and radios, sliders, focus rings, links, selected
//! text and list selection. The neutral rest takes a tint of the same hue ([`Tint`]):
//! backgrounds, the sidebar, cards, popovers, borders, hover and selected surfaces, and text,
//! each keeping its lightness (mixed in OKLCH, `oklch`) and with a chroma low enough that
//! text keeps WCAG AA contrast on it, as the desktop's own accent-tinted themes look. It
//! follows the mode, and the accent live (the settings watch, `prefs`). "Use accent color"
//! off (`droiduin.hub_accent = "off"`, a hub setting apps don't read), or no accent at all,
//! keeps the plain neutral theme.

mod oklch;

use gpui::{App, Entity, Hsla, Pixels, rgb};
use gpui_component::{ActiveTheme as _, Theme, ThemeColor, ThemeMode};
use settings::{DynamicColors, Namespace, NightMode, Store};

use crate::prefs::Prefs;

use self::oklch::{Oklch, contrast};

const KEY: &str = "hub_accent";

/// Whether the hub uses the accent color.
pub fn uses_accent(store: &Store) -> bool {
    store.get(Namespace::Droiduin, KEY) != Some("off")
}

/// Turns the accent color on (the default: the key is removed) or off for the hub.
pub fn set_uses_accent(store: &mut Store, on: bool) {
    match on {
        true => _ = store.remove(Namespace::Droiduin, KEY),
        false => store.set(Namespace::Droiduin, KEY, "off"),
    }
}

/// The theme's unscaled text sizes (body, monospace), taken before the first scaling.
#[derive(Clone, Copy)]
pub struct BaseFontSizes(Pixels, Pixels);

impl BaseFontSizes {
    pub fn of(cx: &App) -> BaseFontSizes {
        BaseFontSizes(cx.theme().font_size, cx.theme().mono_font_size)
    }
}

/// What the theme was last built from, so an unrelated settings change rebuilds nothing.
#[derive(Clone, Copy, PartialEq)]
struct Applied {
    mode: ThemeMode,
    accent: Option<u32>,
}

impl gpui::Global for Applied {}

/// Applies the effective settings to the theme (see the module docs).
pub fn apply(prefs: &Entity<Prefs>, base: BaseFontSizes, cx: &mut App) {
    let p = prefs.read(cx);
    let effective = p.effective();
    let mode = match effective.night_mode {
        NightMode::Light => ThemeMode::Light,
        NightMode::Dark => ThemeMode::Dark,
    };
    let applied = Applied {
        mode,
        accent: effective.accent.filter(|_| uses_accent(p.store())),
    };
    let scale = effective.font_scale;
    if cx.try_global::<Applied>() != Some(&applied) {
        // Loads the mode's neutral colors, over which the accent goes.
        Theme::change(mode, None, cx);
        let dark = mode == ThemeMode::Dark;
        let primary = applied.accent.map(|seed| {
            let colors = Accent::from_seed(seed, dark);
            Theme::update(cx, |theme| {
                Tint::of(seed, colors.primary, dark).paint(&mut theme.colors);
                colors.paint(theme);
            });
            hex(colors.primary)
        });
        eprintln!(
            "hub: theme {}, primary {}",
            if dark { "dark" } else { "light" },
            primary.as_deref().unwrap_or("neutral")
        );
        eprintln!(
            "hub: theme background {}, sidebar {}",
            hex(cx.theme().background),
            hex(cx.theme().sidebar)
        );
        cx.set_global(applied);
    }
    let sizes = (base.0 * scale, base.1 * scale);
    if (cx.theme().font_size, cx.theme().mono_font_size) != sizes {
        Theme::update(cx, |theme| (theme.font_size, theme.mono_font_size) = sizes);
    }
}

/// `color` as `#rrggbb`.
fn hex(color: Hsla) -> String {
    let c = gpui::Rgba::from(color);
    let byte = |v: f32| (v.clamp(0., 1.) * 255.).round() as u8;
    format!("#{:02x}{:02x}{:02x}", byte(c.r), byte(c.g), byte(c.b))
}

/// The accent's tint of the neutral colors: its primary's hue, at a chroma per kind of color
/// (see [`Tint::paint`]) scaled down for a greyish accent, so a grey one tints nothing (its
/// Material primary has a hue all the same).
#[derive(Debug, Clone, Copy)]
struct Tint {
    hue: f32,
    /// 0..1: how colorful the accent is, relative to a typical one.
    strength: f32,
    dark: bool,
}

/// What a neutral color is, for how much tint it takes.
#[derive(Clone, Copy)]
enum Kind {
    /// The page, cards, popovers and lists.
    Surface,
    /// The sidebar and other bars, a step more colored than the page, as desktop themes
    /// set their sidebars apart.
    Bar,
    /// Hover, pressed and selected surfaces, and tracks.
    Raised,
    Border,
    Text,
    /// Secondary text.
    Muted,
}

/// A neutral color, as far as the tint goes: below this chroma (the stock theme's greys
/// have none). Colored ones (danger, success, charts) keep theirs.
const NEUTRAL: f32 = 0.02;

/// One of the theme's colors.
type Field = fn(&mut ThemeColor) -> &mut Hsla;

/// The text colors and the surfaces they are drawn on, which must keep WCAG AA contrast.
const READ_ON: &[(Field, Field)] = &[
    (|c| &mut c.foreground, |c| &mut c.background),
    (|c| &mut c.muted_foreground, |c| &mut c.background),
    (|c| &mut c.foreground, |c| &mut c.list_hover),
    (|c| &mut c.foreground, |c| &mut c.secondary),
    (|c| &mut c.muted_foreground, |c| &mut c.secondary),
    (|c| &mut c.sidebar_foreground, |c| &mut c.sidebar),
    (
        |c| &mut c.sidebar_accent_foreground,
        |c| &mut c.sidebar_accent,
    ),
    (|c| &mut c.popover_foreground, |c| &mut c.popover),
    (|c| &mut c.secondary_foreground, |c| &mut c.secondary),
    (|c| &mut c.accent_foreground, |c| &mut c.accent),
];

impl Tint {
    fn of(seed: u32, primary: Hsla, dark: bool) -> Tint {
        let seed = Oklch::from_hsla(rgb(seed).into());
        let primary = Oklch::from_hsla(primary);
        Tint {
            hue: primary.h,
            strength: (seed.c.min(primary.c) / 0.08).min(1.),
            dark,
        }
    }

    /// The chroma a `kind` of color takes.
    fn chroma(self, kind: Kind) -> f32 {
        let (light, dark) = match kind {
            Kind::Surface => (0.012, 0.022),
            Kind::Bar => (0.024, 0.032),
            Kind::Raised => (0.032, 0.042),
            Kind::Border => (0.034, 0.045),
            Kind::Text => (0.012, 0.008),
            Kind::Muted => (0.03, 0.024),
        };
        self.strength * if self.dark { dark } else { light }
    }

    fn color(self, color: Hsla, kind: Kind) -> Hsla {
        let mut c = Oklch::from_hsla(color);
        if c.c >= NEUTRAL {
            return color;
        }
        // A light page comes down from white (which has no room for a hue), and its text
        // down as much, to keep its contrast.
        if !self.dark {
            match kind {
                Kind::Surface | Kind::Bar => c.l -= 0.02 * self.strength,
                Kind::Text | Kind::Muted => c.l -= 0.03 * self.strength,
                _ => {}
            }
        }
        Oklch {
            c: self.chroma(kind),
            h: self.hue,
            ..c
        }
        .to_hsla()
    }

    /// Tints the neutral colors of `c`; text whose contrast the tint would take below AA (on
    /// a pair that had it) keeps its neutral color.
    fn paint(self, c: &mut ThemeColor) {
        let mut neutral = *c;
        let surfaces = [
            &mut c.background,
            &mut c.popover,
            &mut c.list,
            &mut c.list_even,
            &mut c.list_head,
            &mut c.table,
            &mut c.table_even,
            &mut c.table_head,
            &mut c.table_foot,
            &mut c.tab_active,
            &mut c.group_box,
            &mut c.accordion,
            &mut c.description_list_label,
            &mut c.muted,
            &mut c.secondary,
            &mut c.button_secondary,
        ];
        for color in surfaces {
            *color = self.color(*color, Kind::Surface);
        }
        let bars = [
            &mut c.sidebar,
            &mut c.title_bar,
            &mut c.status_bar,
            &mut c.tab_bar,
            &mut c.tab,
        ];
        for color in bars {
            *color = self.color(*color, Kind::Bar);
        }
        let raised = [
            &mut c.accent,
            &mut c.secondary_hover,
            &mut c.secondary_active,
            &mut c.button_secondary_hover,
            &mut c.button_secondary_active,
            &mut c.list_hover,
            &mut c.table_hover,
            &mut c.sidebar_accent,
            &mut c.skeleton,
            &mut c.switch,
            &mut c.scrollbar,
        ];
        for color in raised {
            *color = self.color(*color, Kind::Raised);
        }
        let borders = [
            &mut c.border,
            &mut c.input,
            &mut c.sidebar_border,
            &mut c.title_bar_border,
            &mut c.status_bar_border,
            &mut c.table_row_border,
            &mut c.window_border,
            &mut c.scrollbar_thumb,
            &mut c.scrollbar_thumb_hover,
        ];
        for color in borders {
            *color = self.color(*color, Kind::Border);
        }
        let text = [
            &mut c.foreground,
            &mut c.sidebar_foreground,
            &mut c.sidebar_accent_foreground,
            &mut c.popover_foreground,
            &mut c.secondary_foreground,
            &mut c.button_secondary_foreground,
            &mut c.accent_foreground,
            &mut c.tab_foreground,
            &mut c.tab_active_foreground,
            &mut c.table_head_foreground,
            &mut c.table_foot_foreground,
            &mut c.group_box_foreground,
            &mut c.description_list_label_foreground,
        ];
        for color in text {
            *color = self.color(*color, Kind::Text);
        }
        c.muted_foreground = self.color(c.muted_foreground, Kind::Muted);
        // Keep AA where the neutral theme had it: put back the text of any pair the tint
        // took below (and its surface too, should neutral text not do).
        for (text, surface) in READ_ON {
            let want = contrast(*text(&mut neutral), *surface(&mut neutral)).min(AA);
            for field in [text, surface] {
                if contrast(*text(c), *surface(c)) < want {
                    *field(c) = *field(&mut neutral);
                }
            }
        }
    }
}

/// WCAG AA's contrast for body text.
const AA: f32 = 4.5;

/// The accent's colors for one mode.
#[derive(Debug, PartialEq)]
struct Accent {
    primary: Hsla,
    on_primary: Hsla,
}

impl Accent {
    fn from_seed(seed: u32, dark: bool) -> Accent {
        let suffix = if dark { "_dark" } else { "_light" };
        let colors = DynamicColors::from_seed(seed, 0.0);
        let role = |name: &str| {
            let want = format!("system_{name}{suffix}");
            let argb = colors
                .named()
                .find(|(n, _)| *n == want)
                .map_or(seed, |(_, argb)| argb);
            Hsla::from(rgb(argb & 0xff_ffff))
        };
        Accent {
            primary: role("primary"),
            on_primary: role("on_primary"),
        }
    }

    fn paint(&self, theme: &mut Theme) {
        let (p, on) = (self.primary, self.on_primary);
        // Hover and press: a step toward the background, then toward the text.
        let hover = p.blend(theme.background.opacity(0.12));
        let active = p.blend(theme.foreground.opacity(0.12));
        let c = &mut theme.colors;
        (
            c.primary,
            c.primary_hover,
            c.primary_active,
            c.primary_foreground,
        ) = (p, hover, active, on);
        (
            c.button_primary,
            c.button_primary_hover,
            c.button_primary_active,
            c.button_primary_foreground,
        ) = (p, hover, active, on);
        (c.link, c.link_hover, c.link_active) = (p, hover, active);
        c.ring = p;
        c.caret = p;
        c.slider_bar = p;
        c.progress_bar = p;
        c.selection = p.opacity(0.3);
        c.list_active = p.opacity(0.12);
        c.list_active_border = p;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accent_is_on_unless_turned_off() {
        let mut store = Store::default();
        assert!(uses_accent(&store));
        set_uses_accent(&mut store, false);
        assert_eq!(store.get(Namespace::Droiduin, KEY), Some("off"));
        assert!(!uses_accent(&store));
        set_uses_accent(&mut store, true);
        assert_eq!(store.get(Namespace::Droiduin, KEY), None);
    }

    /// The stock theme's colors in `dark` or light mode, tinted by `accent`'s primary.
    fn tinted(accent: u32, dark: bool) -> (ThemeColor, ThemeColor) {
        let neutral = *match dark {
            true => ThemeColor::dark(),
            false => ThemeColor::light(),
        };
        let mut c = neutral;
        Tint::of(accent, Accent::from_seed(accent, dark).primary, dark).paint(&mut c);
        (neutral, c)
    }

    #[test]
    fn neutral_colors_take_the_accents_hue_at_their_lightness() {
        for dark in [false, true] {
            let (neutral, c) = tinted(0x4285f4, dark);
            let hue = Oklch::from_hsla(Accent::from_seed(0x4285f4, dark).primary).h;
            for (name, was, now) in [
                ("background", neutral.background, c.background),
                ("sidebar", neutral.sidebar, c.sidebar),
                ("border", neutral.border, c.border),
                ("list_hover", neutral.list_hover, c.list_hover),
            ] {
                let (was, now) = (Oklch::from_hsla(was), Oklch::from_hsla(now));
                assert!(
                    (now.h - hue).abs() < 3.,
                    "{name} dark={dark}: {now:?} vs hue {hue}"
                );
                assert!(
                    (0.006..0.05).contains(&now.c),
                    "{name} dark={dark}: {now:?}"
                );
                assert!(
                    (now.l - was.l).abs() <= 0.025,
                    "{name} dark={dark}: {was:?} -> {now:?}"
                );
            }
            // The sidebar stands out a little more than the page.
            assert!(Oklch::from_hsla(c.sidebar).c > Oklch::from_hsla(c.background).c);
            // Colored roles keep their color.
            assert_eq!(c.danger, neutral.danger);
            assert_eq!(c.chart_1, neutral.chart_1);
        }
    }

    #[test]
    fn a_grey_accent_tints_nothing() {
        for dark in [false, true] {
            let (neutral, c) = tinted(0x808080, dark);
            let diff = Oklch::from_hsla(c.background).c - Oklch::from_hsla(neutral.background).c;
            assert!(diff.abs() < 0.003, "dark={dark}: {:?}", c.background);
        }
    }

    #[test]
    fn text_keeps_aa_contrast_on_every_hue() {
        // Saturated seeds all around the wheel, plus the colors desktops ship as accents.
        let seeds = (0..24)
            .map(|i| {
                let h = i as f32 * 15.;
                let c = Oklch {
                    l: 0.65,
                    c: 0.2,
                    h,
                    alpha: 1.,
                }
                .to_hsla();
                let c = gpui::Rgba::from(c);
                let byte = |v: f32| (v.clamp(0., 1.) * 255.).round() as u32;
                byte(c.r) << 16 | byte(c.g) << 8 | byte(c.b)
            })
            .chain([0x3584e4, 0xe01b24, 0x2ec27e, 0xf5c211, 0x9141ac, 0xff7800]);
        for seed in seeds {
            for dark in [false, true] {
                let (mut neutral, mut c) = tinted(seed, dark);
                for (text, surface) in READ_ON {
                    let had = contrast(*text(&mut neutral), *surface(&mut neutral));
                    let (fg, bg) = (*text(&mut c), *surface(&mut c));
                    let has = contrast(fg, bg);
                    assert!(
                        has >= had.min(AA),
                        "{seed:06x} dark={dark}: {has} < {had} ({fg:?} on {bg:?})"
                    );
                }
                // The main text and the page stay tinted: the guard is a fallback.
                let (bg, fg) = (c.background, c.foreground);
                assert!(Oklch::from_hsla(bg).c > 0.006, "{seed:06x} {dark}: {bg:?}");
                assert!(
                    contrast(fg, bg) >= 15.,
                    "{seed:06x} {dark}: {fg:?} on {bg:?}"
                );
            }
        }
    }

    #[test]
    fn accent_takes_the_primary_role_of_each_mode() {
        // Google blue: Material 3's tonal-spot primary is a dark blue in light mode, a light
        // one in dark mode, each with readable text on it.
        let light = Accent::from_seed(0x4285f4, false);
        let dark = Accent::from_seed(0x4285f4, true);
        assert!(
            light.primary.l < 0.5 && light.on_primary.l > 0.9,
            "{light:?}"
        );
        assert!(dark.primary.l > 0.6 && dark.on_primary.l < 0.3, "{dark:?}");
        assert!((0.55..0.7).contains(&light.primary.h), "blue: {light:?}");
    }
}
