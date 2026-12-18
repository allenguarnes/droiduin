//! `droiduin component install <name> <archive.tar.zst>` and `droiduin component remove
//! <name>`: a component installed from an archive the user downloaded, where the hub has
//! no download of its own (the Play Integrity component). The archive is checked and
//! activated as for every component ([`prefix::components`]); the version's `apps/*.apk`
//! are then installed through the ordinary install path with installer
//! `droiduin-component`, as the hub's Components page installs microG, and named in the
//! component's `packages` file. `remove` uninstalls exactly the recorded packages that are
//! still installed, then removes the component's versions.

use std::{fs, path::Path};

use prefix::{
    Prefix, microg,
    packages::{self, Package},
};

use crate::{Result, USAGE, install, manifest::Manifest};

/// `droiduin component install <name> <archive.tar.zst>`
pub fn install(args: &[String]) -> Result<()> {
    let [name, archive] = args else {
        return Err(USAGE.into());
    };
    let prefix = Prefix::from_env()?;
    let component = component(&prefix, name)?;
    let version = component.install(Path::new(archive))?;
    let mut owned = Vec::new();
    for apk in apps_of(&component, &version) {
        let package = Manifest::read(&apk)?.package;
        crate::install::install(&[
            "--installer".to_owned(),
            microg::INSTALLER.to_owned(),
            "--component".to_owned(),
            name.clone(),
            apk.display().to_string(),
        ])?;
        owned.push(package);
    }
    component.record_packages(&owned.iter().map(String::as_str).collect::<Vec<_>>())?;
    println!("Installed component {name} {version}");
    Ok(())
}

/// `droiduin component remove <name>`
pub fn remove(args: &[String]) -> Result<()> {
    let [name] = args else {
        return Err(USAGE.into());
    };
    let prefix = Prefix::from_env()?;
    let component = component(&prefix, name)?;
    if !component.dir.is_dir() {
        return Err(format!("component {name}: not installed").into());
    }
    let installed: Vec<Package> = packages::read(&prefix.packages_list())?;
    for package in component.installed_packages() {
        // A package the user uninstalled, or moved to another installer, is left alone.
        if installed.iter().any(|p| p.name == package) {
            install::uninstall(&[package])?;
        }
    }
    component.remove_all()?;
    component.forget_packages()?;
    println!("Removed component {name}");
    Ok(())
}

/// The named component, its name checked as a directory name.
fn component(prefix: &Prefix, name: &str) -> Result<prefix::components::Component> {
    if !prefix::components::valid_version(name) {
        return Err(format!("invalid component name {name:?}").into());
    }
    Ok(prefix.component(name))
}

/// The active version's APKs, install order: `apps/`, by name. A version without an
/// `apps/` installs no packages.
fn apps_of(component: &prefix::components::Component, version: &str) -> Vec<std::path::PathBuf> {
    let apps = component.version_dir(version).join("apps");
    let Ok(entries) = fs::read_dir(&apps) else {
        return Vec::new();
    };
    let mut apks = entries
        .filter_map(|e| {
            let path = e.ok()?.path();
            (path.is_file() && path.extension().is_some_and(|e| e == "apk")).then_some(path)
        })
        .collect::<Vec<_>>();
    apks.sort();
    apks
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn commands_want_exactly_their_arguments() {
        let bad = |args: &[&str]| args.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        assert!(install(&bad(&["test.component"])).is_err());
        assert!(remove(&bad(&[])).is_err());
        assert!(remove(&bad(&["a", "b"])).is_err());
    }

    /// A component with a version placed by hand: `apps_of` lists only its `apps/*.apk`,
    /// sorted, and nothing when there is no `apps/`.
    #[test]
    fn lists_a_versions_apks_by_name() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/component-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let c = prefix::components::Component::new(dir.join("test.component"));
        let v = c.version_dir("1.0");
        fs::create_dir_all(v.join("apps")).unwrap();
        fs::write(v.join("apps/b.apk"), "x").unwrap();
        fs::write(v.join("apps/a.split.apk"), "x").unwrap();
        fs::write(v.join("apps/icon.png"), "x").unwrap();
        fs::create_dir_all(v.join("apps/inner.apk")).unwrap();
        fs::write(v.join("apps/inner.apk/keep"), "x").unwrap();
        fs::create_dir_all(v.join("apps/sub.apk")).unwrap();
        assert_eq!(
            apps_of(&c, "1.0")
                .iter()
                .map(|p| p.file_name().unwrap().to_str().unwrap().to_owned())
                .collect::<Vec<_>>(),
            ["a.split.apk", "b.apk"]
        );
        assert_eq!(apps_of(&c, "2.0"), [] as [std::path::PathBuf; 0]);
        // Names that are not directory names are refused before anything is read.
        for name in ["", ".", "a/b"] {
            assert!(
                self::component(
                    &Prefix {
                        root: dir.join("prefix")
                    },
                    name
                )
                .is_err()
            );
        }
        fs::remove_dir_all(&dir).unwrap();
    }
}
