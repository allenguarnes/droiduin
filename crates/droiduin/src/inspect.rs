//! `droiduin inspect [--icon <file>] <app.apk> [<split.apk>...] | <bundle>` (internal, for the
//! hub's install prompt): what installing would do, without installing or translating
//! anything. It reads the APKs as `install` does (`ApkSet`, a bundle's APKs for this device)
//! and prints one `key value` line each:
//!
//! - `package`, `version-code`, `version-name`, `label` (the application's, a string
//!   resource resolved in the default configuration), `launchable` (`yes` for an app with a
//!   launcher activity, `no` for an add-on), and a `permission` line per `<uses-permission>`;
//! - when the package is installed: `installed-version-code` and `installed-version-name`;
//! - `refused <why>` when installing would be refused or must be: microG's reserved package
//!   names (`signers::check_reserved`, the Components page installs them), native libraries
//!   for other ABIs only, or signers other than the installed package's (Android refuses
//!   such an update, `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; see [`signers_differ`]);
//! - `icon <file>` when `--icon` is given and the APK has a bitmap launcher icon
//!   (`icons::legacy_icon`), written to `<file>` (an adaptive icon needs the framework to
//!   draw, which only `install` starts).
//!
//! An unreadable or malformed file fails as `install` would, with its error.

use std::{fs, path::Path};

use prefix::Prefix;

use crate::{
    Result, USAGE,
    apk_set::ApkSet,
    bundle::{self, Bundle},
    icons::legacy_icon,
    install::check_abis,
    manifest::string_resolver,
    signers::{check_reserved, signer_lines, signers_text},
};

pub fn run(args: &[String]) -> Result<()> {
    let (icon, apks) = match args {
        [flag, file, rest @ ..] if flag == "--icon" => (Some(Path::new(file)), rest),
        _ => (None, args),
    };
    if apks.is_empty() {
        return Err(USAGE.into());
    }
    let prefix = Prefix::from_env()?;
    let bundle = match apks {
        [file] if bundle::is_bundle(file) => Some(Bundle::open(&prefix, file)?),
        _ => None,
    };
    let set = ApkSet::read(&prefix, bundle.as_ref().map_or(apks, |b| &b.apks))?;
    let m = &set.manifest;
    let mut out = format!(
        "package {}\nversion-code {}\nversion-name {}\nlabel {}\nlaunchable {}\n",
        m.package,
        m.version_code,
        m.version_name,
        label(&set.base, &m.label)?,
        if m.activity.is_some() { "yes" } else { "no" },
    );
    for p in &m.permissions {
        out.push_str(&format!("permission {p}\n"));
    }
    let installed = prefix::packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| p.name == m.package);
    if let Some(p) = &installed {
        out.push_str(&format!(
            "installed-version-code {}\ninstalled-version-name {}\n",
            p.version_code, p.version_name
        ));
    }
    let app_dir = prefix.app_dir(&m.package);
    let refused = check_reserved(&m.package, None, &set.base)
        .and_then(|()| check_abis(&set))
        .err()
        .map(|e| e.to_string())
        .or_else(|| {
            signers_differ(&set.base, &app_dir).then(|| {
                "signatures do not match the installed package (update incompatible)".to_owned()
            })
        });
    if let Some(why) = refused {
        out.push_str(&format!("refused {}\n", why.replace('\n', " ")));
    }
    if let Some(file) = icon
        && let Some(bytes) = legacy_icon(&set.base, &[m.icon, m.round_icon]).unwrap_or(None)
    {
        fs::write(file, bytes)?;
        out.push_str(&format!("icon {}\n", file.display()));
    }
    print!("{out}");
    Ok(())
}

/// Whether `apk`'s signers differ from those of the package installed in `app_dir` (its
/// `signatures`; none for an unsigned one), or can't be read. Unlike
/// `signers::check_same_signers` (an app's own installs, which never replace an unsigned
/// package), an unsigned build may replace an unsigned one, as `install` lets it.
fn signers_differ(apk: &Path, app_dir: &Path) -> bool {
    if !app_dir.join("base.apk").exists() {
        return false;
    }
    let installed = fs::read_to_string(app_dir.join("signatures")).unwrap_or_default();
    match signers_text(apk) {
        Ok(new) => signer_lines(&new.unwrap_or_default()) != signer_lines(&installed),
        Err(_) => true,
    }
}

/// The manifest's label (`@0x<id>` for a string resource, else the text itself) as text;
/// empty if the resource has no string.
fn label(apk: &Path, label: &str) -> Result<String> {
    let Some(id) = label
        .strip_prefix("@0x")
        .and_then(|hex| u32::from_str_radix(hex, 16).ok())
    else {
        return Ok(label.to_owned());
    };
    let mut zip = crate::apk_set::zip(apk)?;
    Ok(string_resolver(&mut zip)(id)?.unwrap_or_default())
}
