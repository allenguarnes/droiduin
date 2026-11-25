//! App windows: the size new ones open at ([`Preset`]), whether each app's last size is
//! remembered, each app's [`SizeMode`], which title bar windows get ([`TitleBar`]) and which
//! shortcuts work as Back ([`BackKeys`]), kept in `permissions.toml` beside the other per-app
//! choices ([`crate::Permissions::window`]):
//!
//! ```toml
//! [default]
//! window_size = "tablet"      # or "phone", "tall_phone", "landscape", "500x800" (dp)
//! window_remember = "false"   # only written when off
//! title_bar = "desktop"       # only written when not Droiduin's own
//! back_escape = "false"       # each Back shortcut only written when off
//! back_mouse = "false"
//! back_alt_left = "false"
//! back_swipe = "false"
//!
//! [app."com.example.game"]
//! window = "ratio:16:9"       # or "auto", "resizable", "size:420x900" (dp)
//! ```
//!
//! An app's mode wins over its remembered size, which wins over the default preset. The
//! runtime reads them at launch.

/// Smallest and largest window side in dp anyone can set.
pub const MIN_DP: u32 = 200;
pub const MAX_DP: u32 = 16384;

/// The size new app windows open at, in dp.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Preset {
    /// 420 × 900 dp, about 9:19.5.
    #[default]
    Phone,
    /// 412 × 915 dp, about 9:20.
    TallPhone,
    /// 720 × 960 dp, 3:4.
    Tablet,
    /// 1024 × 576 dp, 16:9.
    Landscape,
    Custom(u32, u32),
}

impl Preset {
    pub const BUILT_IN: [Preset; 4] = [
        Preset::Phone,
        Preset::TallPhone,
        Preset::Tablet,
        Preset::Landscape,
    ];

    /// Width and height in dp.
    pub fn size_dp(self) -> (u32, u32) {
        match self {
            Preset::Phone => (420, 900),
            Preset::TallPhone => (412, 915),
            Preset::Tablet => (720, 960),
            Preset::Landscape => (1024, 576),
            Preset::Custom(w, h) => (w, h),
        }
    }

    /// The value in `permissions.toml`.
    pub fn key(self) -> String {
        match self {
            Preset::Phone => "phone".into(),
            Preset::TallPhone => "tall_phone".into(),
            Preset::Tablet => "tablet".into(),
            Preset::Landscape => "landscape".into(),
            Preset::Custom(w, h) => format!("{w}x{h}"),
        }
    }

    pub fn from_key(key: &str) -> Option<Preset> {
        Some(match key {
            "phone" => Preset::Phone,
            "tall_phone" => Preset::TallPhone,
            "tablet" => Preset::Tablet,
            "landscape" => Preset::Landscape,
            _ => {
                let (w, h) = parse_size(key)?;
                Preset::Custom(w, h)
            }
        })
    }

    /// The user-facing name.
    pub fn name(self) -> String {
        match self {
            Preset::Phone => "Phone".into(),
            Preset::TallPhone => "Tall phone".into(),
            Preset::Tablet => "Tablet".into(),
            Preset::Landscape => "Landscape".into(),
            Preset::Custom(..) => "Custom".into(),
        }
    }
}

/// How an app's window may be sized.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum SizeMode {
    /// As the shown activity's manifest asks: a fixed orientation, an aspect ratio limit or
    /// `resizeableActivity="false"` lock the window's shape; anything else is resizable.
    #[default]
    Auto,
    /// Any size.
    Resizable,
    /// Always this size in dp (width, height); the user can't resize it.
    Size(u32, u32),
    /// Always this shape (width : height); the user can resize it.
    Ratio(u32, u32),
}

impl SizeMode {
    /// The value in `permissions.toml`.
    pub fn key(self) -> String {
        match self {
            SizeMode::Auto => "auto".into(),
            SizeMode::Resizable => "resizable".into(),
            SizeMode::Size(w, h) => format!("size:{w}x{h}"),
            SizeMode::Ratio(w, h) => format!("ratio:{w}:{h}"),
        }
    }

    pub fn from_key(key: &str) -> Option<SizeMode> {
        Some(match key {
            "auto" => SizeMode::Auto,
            "resizable" => SizeMode::Resizable,
            _ => {
                if let Some(size) = key.strip_prefix("size:") {
                    let (w, h) = parse_size(size)?;
                    SizeMode::Size(w, h)
                } else {
                    let (w, h) = parse_ratio(key.strip_prefix("ratio:")?)?;
                    SizeMode::Ratio(w, h)
                }
            }
        })
    }
}

/// Who draws app windows' title bars.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum TitleBar {
    /// Droiduin's own, with Back and the size menu (client-side decorations).
    #[default]
    Droiduin,
    /// The desktop's (server-side decorations); none where the desktop draws none.
    Desktop,
}

impl TitleBar {
    /// The value in `permissions.toml`.
    pub fn key(self) -> &'static str {
        match self {
            TitleBar::Droiduin => "droiduin",
            TitleBar::Desktop => "desktop",
        }
    }

    pub fn from_key(key: &str) -> Option<TitleBar> {
        match key {
            "droiduin" => Some(TitleBar::Droiduin),
            "desktop" => Some(TitleBar::Desktop),
            _ => None,
        }
    }
}

/// Which shortcuts work as Android's Back, besides the title bar's Back button.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BackKeys {
    /// Escape, when the app doesn't handle it.
    pub escape: bool,
    /// The mouse's back (side) button.
    pub mouse: bool,
    /// Alt+Left, when the app doesn't handle it.
    pub alt_left: bool,
    /// A two-finger touchpad swipe right where nothing scrolls further left.
    pub swipe: bool,
}

impl Default for BackKeys {
    fn default() -> BackKeys {
        BackKeys {
            escape: true,
            mouse: true,
            alt_left: true,
            swipe: true,
        }
    }
}

impl BackKeys {
    /// The `permissions.toml` keys, each with its switch.
    pub fn fields(&mut self) -> [(&'static str, &mut bool); 4] {
        [
            ("back_escape", &mut self.escape),
            ("back_mouse", &mut self.mouse),
            ("back_alt_left", &mut self.alt_left),
            ("back_swipe", &mut self.swipe),
        ]
    }
}

/// The window defaults of apps: the size they open at, whether each app's last size is
/// remembered, their title bar and their Back shortcuts.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WindowDefaults {
    pub size: Preset,
    pub remember: bool,
    pub title_bar: TitleBar,
    pub back: BackKeys,
}

impl Default for WindowDefaults {
    fn default() -> WindowDefaults {
        WindowDefaults {
            size: Preset::Phone,
            remember: true,
            title_bar: TitleBar::Droiduin,
            back: BackKeys::default(),
        }
    }
}

/// `"<w>x<h>"` in dp, each side in [`MIN_DP`]`..=`[`MAX_DP`].
pub fn parse_size(text: &str) -> Option<(u32, u32)> {
    let (w, h) = text.split_once('x')?;
    let (w, h) = (w.trim().parse().ok()?, h.trim().parse().ok()?);
    let ok = |v: u32| (MIN_DP..=MAX_DP).contains(&v);
    (ok(w) && ok(h)).then_some((w, h))
}

/// `"<w>:<h>"`, each term 1..=10000, the long side at most 10 times the short one.
pub fn parse_ratio(text: &str) -> Option<(u32, u32)> {
    let (w, h) = text.split_once(':')?;
    let (w, h): (u32, u32) = (w.trim().parse().ok()?, h.trim().parse().ok()?);
    let ok = |v: u32| (1..=10_000).contains(&v);
    (ok(w) && ok(h) && w.max(h) <= w.min(h) * 10).then_some((w, h))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn presets_round_trip_through_keys() {
        for p in Preset::BUILT_IN
            .into_iter()
            .chain([Preset::Custom(500, 800)])
        {
            assert_eq!(Preset::from_key(&p.key()), Some(p));
        }
        assert_eq!(Preset::Phone.size_dp(), (420, 900));
        assert_eq!(Preset::from_key("100x800"), None);
        assert_eq!(Preset::from_key("tiny"), None);
    }

    #[test]
    fn modes_round_trip_through_keys() {
        for m in [
            SizeMode::Auto,
            SizeMode::Resizable,
            SizeMode::Size(420, 900),
            SizeMode::Ratio(16, 9),
        ] {
            assert_eq!(SizeMode::from_key(&m.key()), Some(m));
        }
        assert_eq!(
            SizeMode::from_key("ratio:21:9"),
            Some(SizeMode::Ratio(21, 9))
        );
        assert_eq!(SizeMode::from_key("ratio:0:9"), None);
        assert_eq!(SizeMode::from_key("ratio:1:11"), None);
        assert_eq!(SizeMode::from_key("size:50x900"), None);
        assert_eq!(SizeMode::from_key("16:9"), None);
    }

    #[test]
    fn title_bars_round_trip_through_keys() {
        for t in [TitleBar::Droiduin, TitleBar::Desktop] {
            assert_eq!(TitleBar::from_key(t.key()), Some(t));
        }
        assert_eq!(TitleBar::from_key("none"), None);
    }
}
