//! Where the hub finds things outside the prefix (which is `prefix::Prefix`): the installed
//! apps' hicolor icons and desktop entries under `$XDG_DATA_HOME`, the user's
//! `$XDG_CONFIG_HOME`, the `droiduin` CLI and the `droiduin-webview` helper. These follow the
//! CLI's own rules (`crates/droiduin/src/desktop.rs`).

use std::{env, path::PathBuf};

use prefix::Prefix;

fn home() -> PathBuf {
    env::var_os("HOME").map_or_else(|| PathBuf::from("/"), PathBuf::from)
}

/// The icon `droiduin install` exported for `package` (48, 96, 192 and 512 px) to show at
/// `logical` px on a display of scale `scale`: the smallest at least that many device pixels,
/// so the GPU shrinks it little (it samples without mipmaps; a large shrink looks jagged).
pub fn icon(package: &str, logical: f32, scale: f32) -> PathBuf {
    let want = logical * scale;
    let size = [48, 96, 192, 512]
        .into_iter()
        .find(|&s| s as f32 >= want)
        .unwrap_or(512);
    data_home().join(format!(
        "icons/hicolor/{size}x{size}/apps/droiduin-{package}.png"
    ))
}

/// `$XDG_DATA_HOME`, else `~/.local/share`: where the apps' desktop entries and icons are.
pub fn data_home() -> PathBuf {
    env::var_os("XDG_DATA_HOME")
        .filter(|d| !d.is_empty())
        .map_or_else(|| home().join(".local/share"), PathBuf::from)
}

/// `$XDG_CONFIG_HOME`, else `~/.config`.
pub fn config_home() -> PathBuf {
    env::var_os("XDG_CONFIG_HOME")
        .filter(|d| !d.is_empty())
        .map_or_else(|| home().join(".config"), PathBuf::from)
}

/// The desktop file id of `package`'s entry, which `droiduin install` writes to
/// `<data home>/applications/`.
pub fn desktop_id(package: &str) -> String {
    format!("droiduin-{package}.desktop")
}

/// The `droiduin` next to this binary (a cargo build), else the one on `PATH`.
pub fn droiduin() -> PathBuf {
    env::current_exe()
        .ok()
        .and_then(|exe| Some(exe.parent()?.join("droiduin")))
        .filter(|p| p.is_file())
        .unwrap_or_else(|| PathBuf::from("droiduin"))
}

/// The `droiduin-webview` next to this binary (a cargo build), else the prefix's, else the one
/// on `PATH`.
pub fn webview_helper(prefix: &Prefix) -> PathBuf {
    env::current_exe()
        .ok()
        .and_then(|exe| Some(exe.parent()?.join("droiduin-webview")))
        .filter(|p| p.is_file())
        .or_else(|| Some(prefix.bin_dir().join("droiduin-webview")).filter(|p| p.is_file()))
        .unwrap_or_else(|| PathBuf::from("droiduin-webview"))
}
