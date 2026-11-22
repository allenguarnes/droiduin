//! Where the hub finds things: the Droiduin prefix (`$DROIDUIN_ROOT`, default `~/.droiduin`),
//! the installed apps' hicolor icons under `$XDG_DATA_HOME`, and the `droiduin` CLI. These
//! follow the CLI's own rules (`crates/droiduin/src/{prefix,desktop}.rs`).

use std::{
    env,
    path::{Path, PathBuf},
};

fn home() -> PathBuf {
    env::var_os("HOME").map_or_else(|| PathBuf::from("/"), PathBuf::from)
}

/// `$DROIDUIN_ROOT`, else `~/.droiduin`, made absolute.
pub fn root() -> PathBuf {
    let root = env::var_os("DROIDUIN_ROOT")
        .filter(|r| !r.is_empty())
        .map_or_else(|| home().join(".droiduin"), PathBuf::from);
    std::path::absolute(&root).unwrap_or(root)
}

pub fn packages_list(root: &Path) -> PathBuf {
    root.join("data/system/packages.list")
}

/// `data/data/<pkg>`: the app's own files.
pub fn data_dir(root: &Path, package: &str) -> PathBuf {
    root.join("data/data").join(package)
}

/// The 96 px icon `droiduin install` exported for `package`.
pub fn icon(package: &str) -> PathBuf {
    let data_home = env::var_os("XDG_DATA_HOME")
        .filter(|d| !d.is_empty())
        .map_or_else(|| home().join(".local/share"), PathBuf::from);
    data_home.join(format!("icons/hicolor/96x96/apps/droiduin-{package}.png"))
}

/// The `droiduin` next to this binary (a cargo build), else the one on `PATH`.
pub fn droiduin() -> PathBuf {
    env::current_exe()
        .ok()
        .and_then(|exe| Some(exe.parent()?.join("droiduin")))
        .filter(|p| p.is_file())
        .unwrap_or_else(|| PathBuf::from("droiduin"))
}
