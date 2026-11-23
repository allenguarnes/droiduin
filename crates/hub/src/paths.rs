//! Where the hub finds things outside the prefix (which is `prefix::Prefix`): the installed
//! apps' hicolor icons and desktop entries under `$XDG_DATA_HOME`, the `droiduin` CLI and
//! the `droiduin-webview` helper. These follow the CLI's own rules
//! (`crates/droiduin/src/desktop.rs`).

use std::{
    env,
    path::{Path, PathBuf},
};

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

/// The desktop entry `droiduin install` wrote for `package`. Only apps with a launcher
/// activity get one: an add-on (a plugin another app installed) has none.
pub fn desktop_entry(package: &str) -> PathBuf {
    data_home()
        .join("applications")
        .join(prefix::mimeapps::desktop_id(package))
}

/// `path` for display, with the home folder shortened to `~`.
pub fn tilde(path: &Path) -> String {
    match path.strip_prefix(home()) {
        Ok(rest) if rest.as_os_str().is_empty() => "~".into(),
        Ok(rest) => format!("~/{}", rest.display()),
        Err(_) => path.display().to_string(),
    }
}

/// `$XDG_DATA_HOME`, else `~/.local/share`: where the apps' desktop entries and icons are.
pub fn data_home() -> PathBuf {
    env::var_os("XDG_DATA_HOME")
        .filter(|d| !d.is_empty())
        .map_or_else(|| home().join(".local/share"), PathBuf::from)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tilde_shortens_the_home_folder_only() {
        let home = home();
        assert_eq!(tilde(&home), "~");
        assert_eq!(tilde(&home.join("Music/a b")), "~/Music/a b");
        assert_eq!(tilde(Path::new("/srv/x")), "/srv/x");
    }
}
