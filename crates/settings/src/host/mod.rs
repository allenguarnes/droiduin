//! What the host desktop says about appearance, text size, motion, locale and clock format.
//!
//! Sources, highest precedence first:
//! 1. the freedesktop Settings portal (`org.freedesktop.portal.Settings` on the session bus),
//!    namespace `org.freedesktop.appearance`, then KDE's `org.kde.kdeglobals.KDE` and GNOME's
//!    `org.gnome.desktop.interface` as the portal backends expose them;
//! 2. KDE's config files (`kdeglobals`, `kcmfonts`), for sessions without a portal;
//! 3. the environment (`LC_ALL`/`LC_MESSAGES`/`LANG`, `LANGUAGE`) for locales, which no
//!    portal exposes.
//!
//! Every field is `None` (or empty) when no source says anything; [`crate::Effective`] picks
//! Android's defaults then.
//!
//! `DROIDUIN_HOST=none` turns every source off (an empty [`Host`], no bus connection), so
//! tests see only the store and never depend on, or touch, the desktop they run on. Values equal to a source's default (GNOME text scale 1.0,
//! animations enabled) carry no information and leave the field to lower sources.

mod kde;
mod locale;
mod portal;

use std::{env, path::PathBuf};

use crate::store::{NightMode, TimeFormat};
use dbus_lite::Connection;

pub(crate) use portal::{is_setting_changed, subscribe};

/// Host desktop settings. Plain data, so tests and the hub can build one directly.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Host {
    pub night_mode: Option<NightMode>,
    /// Accent color, `0xRRGGBB`.
    pub accent: Option<u32>,
    pub high_contrast: Option<bool>,
    /// Text scale factor (1.0 = normal).
    pub font_scale: Option<f32>,
    /// Animation duration multiplier; 0 when the desktop asks for reduced motion.
    pub animation_scale: Option<f32>,
    /// BCP-47 tags in priority order.
    pub locales: Vec<String>,
    pub time_format: Option<TimeFormat>,
}

impl Host {
    /// Reads every source. Never fails: an unreachable source contributes nothing.
    pub fn detect() -> Host {
        if mocked() {
            return Host::default();
        }
        Host::detect_with(Connection::session().ok().as_mut())
    }

    /// [`Host::detect`] over an existing bus connection (the watcher reuses its own).
    pub(crate) fn detect_with(conn: Option<&mut Connection>) -> Host {
        if mocked() {
            return Host::default();
        }
        let mut host = Host::default();
        if let Some(conn) = conn
            && let Ok(entries) = portal::read_all(conn)
        {
            portal::apply_all(&mut host, &entries);
        }
        let config = config_dir();
        if let Some(dir) = &config {
            kde::fill_gaps(&mut host, dir);
        }
        host.locales = locale::from_env(|name| env::var(name).ok());
        host
    }
}

/// `DROIDUIN_HOST=none`: no host sources at all. Always in unit tests, which must never
/// reach the desktop's session bus.
pub(crate) fn mocked() -> bool {
    cfg!(test) || env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none")
}

/// `$XDG_CONFIG_HOME`, else `~/.config`.
fn config_dir() -> Option<PathBuf> {
    env::var_os("XDG_CONFIG_HOME")
        .filter(|d| !d.is_empty())
        .map(PathBuf::from)
        .or_else(|| Some(PathBuf::from(env::var_os("HOME")?).join(".config")))
}
