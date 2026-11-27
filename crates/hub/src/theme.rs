//! The hub's own look, following the settings it edits: the effective night mode (light or
//! dark), the font scale (gpui-component sizes the window's rem from the theme's font size,
//! so it applies to all text and the rem-based spacing around it), and the accent color.
//!
//! With an effective accent (the desktop's, or the one chosen on Appearance) the hub's
//! interactive parts take its Material 3 primary color, the one apps get from it
//! (`system_primary_light` / `_dark`, with `system_on_primary_*` on it): primary buttons and
//! selected choices, switches, checkboxes and radios, sliders, focus rings, links, selected
//! text and list selection. Everything else stays neutral. "Use accent color" off
//! (`droiduin.hub_accent = "off"`, a hub setting apps don't read), or no accent at all, keeps
//! the plain neutral theme.

use gpui::{App, Entity, Hsla, Pixels, rgb};
use gpui_component::{ActiveTheme as _, Theme, ThemeMode};
use settings::{DynamicColors, Namespace, NightMode, Store};

use crate::prefs::Prefs;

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
        let primary = applied.accent.map(|seed| {
            let colors = Accent::from_seed(seed, mode == ThemeMode::Dark);
            Theme::update(cx, |theme| colors.paint(theme));
            let c = gpui::Rgba::from(colors.primary);
            let byte = |v: f32| (v.clamp(0., 1.) * 255.).round() as u8;
            format!("#{:02x}{:02x}{:02x}", byte(c.r), byte(c.g), byte(c.b))
        });
        eprintln!(
            "hub: theme {}, primary {}",
            if mode == ThemeMode::Dark {
                "dark"
            } else {
                "light"
            },
            primary.as_deref().unwrap_or("neutral")
        );
        cx.set_global(applied);
    }
    let sizes = (base.0 * scale, base.1 * scale);
    if (cx.theme().font_size, cx.theme().mono_font_size) != sizes {
        Theme::update(cx, |theme| (theme.font_size, theme.mono_font_size) = sizes);
    }
}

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
