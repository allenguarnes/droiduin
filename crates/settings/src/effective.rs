//! Effective settings: the store's preferences with `follow_host` resolved against the
//! [`Host`], and Android's defaults where neither says anything. Also the Android-visible
//! `Settings.*` values derived from them.

use crate::{
    host::Host,
    palette::{DynamicColors, Palette},
    store::{self, Namespace, NightMode, Pref, Renderer, Store, TimeFormat},
};

/// Android's `Configuration.UI_MODE_NIGHT_NO` / `UI_MODE_NIGHT_YES`.
pub const UI_MODE_NIGHT_NO: i32 = 0x10;
pub const UI_MODE_NIGHT_YES: i32 = 0x20;

/// Locale when neither the store nor the host names one.
const DEFAULT_LOCALE: &str = "en-US";

#[derive(Debug, Clone, PartialEq)]
pub struct Effective {
    pub night_mode: NightMode,
    /// Material You seed, `0xRRGGBB`. `None` keeps framework-res's built-in system palette.
    pub accent: Option<u32>,
    /// `Settings.Secure.CONTRAST_LEVEL` / `UiModeManager.getContrast()`: 0 normal, 1 high
    /// (Android's "high" level; the host only says on or off, so 0.5 "medium" never occurs).
    pub contrast: f32,
    pub font_scale: f32,
    /// BCP-47 tags in priority order, never empty.
    pub locales: Vec<String>,
    pub animator_duration_scale: f32,
    pub transition_animation_scale: f32,
    pub window_animation_scale: f32,
    /// `None`: the locale's default clock format.
    pub time_format: Option<TimeFormat>,
    pub renderer: Renderer,
    /// Multiplier on the output's density (1.0 = the compositor's scale alone).
    pub density_factor: f32,
    /// How many times the window's resolution apps draw at (1.0 = the window's own).
    pub render_scale: f32,
    /// Text-to-speech defaults for apps that set none (multipliers; the hub's Speech page).
    pub tts_rate: f32,
    pub tts_pitch: f32,
    /// The user's text-to-speech engine id; `None` for the helper's first.
    pub tts_engine: Option<String>,
}

impl Effective {
    pub fn resolve(store: &Store, host: &Host) -> Effective {
        fn or<T>(pref: Pref<T>, host: Option<T>) -> Option<T> {
            match pref {
                Pref::Set(v) => Some(v),
                Pref::FollowHost => host,
            }
        }
        let animation = |pref: Pref<f32>| or(pref, host.animation_scale).unwrap_or(1.0);
        let locales = or(
            store.locales(),
            Some(host.locales.clone()).filter(|l| !l.is_empty()),
        )
        .unwrap_or_else(|| vec![DEFAULT_LOCALE.to_owned()]);
        Effective {
            night_mode: or(store.night_mode(), host.night_mode).unwrap_or(NightMode::Light),
            accent: or(store.accent(), host.accent),
            contrast: if host.high_contrast == Some(true) {
                1.0
            } else {
                0.0
            },
            font_scale: or(store.font_scale(), host.font_scale).unwrap_or(1.0),
            locales,
            animator_duration_scale: animation(store.animator_duration_scale()),
            transition_animation_scale: animation(store.transition_animation_scale()),
            window_animation_scale: animation(store.window_animation_scale()),
            time_format: or(store.time_12_24(), host.time_format),
            renderer: store.renderer(),
            density_factor: store.density_factor().unwrap_or(1.0),
            render_scale: store.render_scale().unwrap_or(1.0),
            tts_rate: store.tts_rate().unwrap_or(1.0),
            tts_pitch: store.tts_pitch().unwrap_or(1.0),
            tts_engine: store.tts_engine().map(str::to_owned),
        }
    }

    /// `Configuration.uiMode` night bits.
    pub fn ui_mode_night(&self) -> i32 {
        match self.night_mode {
            NightMode::Light => UI_MODE_NIGHT_NO,
            NightMode::Dark => UI_MODE_NIGHT_YES,
        }
    }

    /// The Material You system palette, if there is an accent to seed it.
    pub fn palette(&self) -> Option<Palette> {
        self.accent.map(Palette::from_seed)
    }

    /// The Material 3 role colors at the effective contrast level, if there is an accent to
    /// seed them.
    pub fn dynamic_colors(&self) -> Option<DynamicColors> {
        self.accent
            .map(|seed| DynamicColors::from_seed(seed, self.contrast.into()))
    }

    /// What `Settings.<ns>.getString(key)` returns: keys derived from typed settings report
    /// the effective value in Android's format (`follow_host` never leaks to apps); every
    /// other key reads the store.
    pub fn lookup(&self, store: &Store, ns: Namespace, key: &str) -> Option<String> {
        match self.derived(ns, key) {
            Derived::Value(v) => Some(v),
            Derived::Unset => None,
            Derived::Stored => store.get(ns, key).map(str::to_owned),
        }
    }

    fn derived(&self, ns: Namespace, key: &str) -> Derived {
        let k = (ns, key);
        let float = |f: f32| Derived::Value(f.to_string());
        // Android keeps speech rate and pitch as ints, 100 for normal.
        let percent = |f: f32| Derived::Value(((f * 100.0).round() as i32).to_string());
        if k == store::ANIMATOR_DURATION_SCALE {
            float(self.animator_duration_scale)
        } else if k == store::TRANSITION_ANIMATION_SCALE {
            float(self.transition_animation_scale)
        } else if k == store::WINDOW_ANIMATION_SCALE {
            float(self.window_animation_scale)
        } else if k == store::FONT_SCALE {
            float(self.font_scale)
        } else if k == store::TIME_12_24 {
            match self.time_format {
                Some(TimeFormat::H12) => Derived::Value("12".into()),
                Some(TimeFormat::H24) => Derived::Value("24".into()),
                None => Derived::Unset,
            }
        } else if k == UI_NIGHT_MODE {
            // UiModeManager.MODE_NIGHT_NO / MODE_NIGHT_YES
            Derived::Value(
                if self.night_mode == NightMode::Dark {
                    "2"
                } else {
                    "1"
                }
                .into(),
            )
        } else if k == CONTRAST_LEVEL {
            float(self.contrast)
        } else if k == SYSTEM_LOCALES {
            Derived::Value(self.locales.join(","))
        } else if k == TTS_DEFAULT_RATE {
            percent(self.tts_rate)
        } else if k == TTS_DEFAULT_PITCH {
            percent(self.tts_pitch)
        } else if k == TTS_DEFAULT_SYNTH {
            match &self.tts_engine {
                Some(id) => Derived::Value(format!("{TTS_ENGINE_PREFIX}{id}")),
                None => Derived::Unset,
            }
        } else {
            Derived::Stored
        }
    }
}

/// Every key [`Effective::lookup`] derives from typed settings.
pub(crate) const DERIVED: [(Namespace, &str); 11] = [
    store::ANIMATOR_DURATION_SCALE,
    store::TRANSITION_ANIMATION_SCALE,
    store::WINDOW_ANIMATION_SCALE,
    store::FONT_SCALE,
    store::TIME_12_24,
    UI_NIGHT_MODE,
    CONTRAST_LEVEL,
    SYSTEM_LOCALES,
    TTS_DEFAULT_RATE,
    TTS_DEFAULT_PITCH,
    TTS_DEFAULT_SYNTH,
];

/// Android keys that report effective values without a typed store key of their own.
const UI_NIGHT_MODE: (Namespace, &str) = (Namespace::Secure, "ui_night_mode");
const CONTRAST_LEVEL: (Namespace, &str) = (Namespace::Secure, "contrast_level");
const SYSTEM_LOCALES: (Namespace, &str) = (Namespace::System, "system_locales");
/// `Settings.Secure.TTS_DEFAULT_*`, from `droiduin.tts_rate`, `tts_pitch` and `tts_engine`
/// (the engine as `TextToSpeech.getEngines()` names it). `TTS_DEFAULT_LOCALE` stays unset:
/// the engines speak the system's language unless the app picks one.
const TTS_DEFAULT_RATE: (Namespace, &str) = (Namespace::Secure, "tts_default_rate");
const TTS_DEFAULT_PITCH: (Namespace, &str) = (Namespace::Secure, "tts_default_pitch");
const TTS_DEFAULT_SYNTH: (Namespace, &str) = (Namespace::Secure, "tts_default_synth");
/// What the framework puts before a speech helper engine's id to name it as an Android engine.
const TTS_ENGINE_PREFIX: &str = "droiduin.speech.";

enum Derived {
    Value(String),
    /// Derived, but with no value (Android's "not set").
    Unset,
    /// Not derived: the store's raw value.
    Stored,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kde_host() -> Host {
        Host {
            night_mode: Some(NightMode::Dark),
            accent: Some(0xf8b6b6),
            high_contrast: Some(false),
            font_scale: None,
            animation_scale: Some(0.25),
            locales: vec!["en-US".into()],
            time_format: Some(TimeFormat::H12),
        }
    }

    #[test]
    fn empty_store_follows_host() {
        let eff = Effective::resolve(&Store::default(), &kde_host());
        assert_eq!(eff.night_mode, NightMode::Dark);
        assert_eq!(eff.ui_mode_night(), UI_MODE_NIGHT_YES);
        assert_eq!(eff.accent, Some(0xf8b6b6));
        assert_eq!(eff.font_scale, 1.0);
        assert_eq!(eff.animator_duration_scale, 0.25);
        assert_eq!(eff.window_animation_scale, 0.25);
        assert_eq!(eff.time_format, Some(TimeFormat::H12));
        assert_eq!(eff.locales, ["en-US"]);
        assert!(eff.palette().is_some());
        assert_eq!(
            eff.dynamic_colors(),
            Some(DynamicColors::from_seed(0xf8b6b6, 0.0))
        );
    }

    #[test]
    fn explicit_values_override_host() {
        let mut store = Store::default();
        store.set_night_mode(Pref::Set(NightMode::Light));
        store.set_accent(Pref::Set(0x4285f4));
        store.set_font_scale(Pref::Set(1.3));
        store.set_locales(Pref::Set(vec!["de-DE".into()]));
        store.set_animator_duration_scale(Pref::Set(0.0));
        store.set_time_12_24(Pref::Set(TimeFormat::H24));
        store.set_density_factor(Some(1.5));
        let eff = Effective::resolve(&store, &kde_host());
        assert_eq!(eff.night_mode, NightMode::Light);
        assert_eq!(eff.accent, Some(0x4285f4));
        assert_eq!(eff.font_scale, 1.3);
        assert_eq!(eff.locales, ["de-DE"]);
        assert_eq!(eff.animator_duration_scale, 0.0);
        assert_eq!(eff.transition_animation_scale, 0.25);
        assert_eq!(eff.time_format, Some(TimeFormat::H24));
        assert_eq!(eff.density_factor, 1.5);
    }

    #[test]
    fn android_defaults_without_host() {
        let eff = Effective::resolve(&Store::default(), &Host::default());
        assert_eq!(eff.night_mode, NightMode::Light);
        assert_eq!(eff.accent, None);
        assert!(eff.palette().is_none());
        assert_eq!(eff.locales, [DEFAULT_LOCALE]);
        assert_eq!(eff.animator_duration_scale, 1.0);
        assert_eq!(eff.time_format, None);
        assert_eq!(eff.renderer, Renderer::Auto);
        assert_eq!(eff.density_factor, 1.0);
    }

    #[test]
    fn lookup_hides_follow_host() {
        let mut store = Store::default();
        store.set(Namespace::System, "font_scale", "follow_host");
        store.set(Namespace::System, "time_12_24", "follow_host");
        store.set(Namespace::Global, "adb_enabled", "0");
        let eff = Effective::resolve(&store, &Host::default());
        let get = |ns, key| eff.lookup(&store, ns, key);
        assert_eq!(get(Namespace::System, "font_scale").as_deref(), Some("1"));
        assert_eq!(get(Namespace::System, "time_12_24"), None);
        assert_eq!(
            get(Namespace::Global, "animator_duration_scale").as_deref(),
            Some("1")
        );
        assert_eq!(
            get(Namespace::Secure, "ui_night_mode").as_deref(),
            Some("1")
        );
        assert_eq!(
            get(Namespace::System, "system_locales").as_deref(),
            Some("en-US")
        );
        assert_eq!(get(Namespace::Global, "adb_enabled").as_deref(), Some("0"));
        assert_eq!(get(Namespace::Global, "missing"), None);
    }

    #[test]
    fn tts_defaults_as_android_reports_them() {
        let mut store = Store::default();
        let get = |store: &Store, key| {
            Effective::resolve(store, &Host::default()).lookup(store, Namespace::Secure, key)
        };
        assert_eq!(get(&store, "tts_default_rate").as_deref(), Some("100"));
        assert_eq!(get(&store, "tts_default_pitch").as_deref(), Some("100"));
        assert_eq!(get(&store, "tts_default_synth"), None);
        store.set_tts_rate(Some(1.5));
        store.set_tts_pitch(Some(0.75));
        store.set_tts_engine(Some("kokoro"));
        assert_eq!(get(&store, "tts_default_rate").as_deref(), Some("150"));
        assert_eq!(get(&store, "tts_default_pitch").as_deref(), Some("75"));
        assert_eq!(
            get(&store, "tts_default_synth").as_deref(),
            Some("droiduin.speech.kokoro")
        );
        assert_eq!(get(&store, "tts_default_locale"), None);
    }
}
