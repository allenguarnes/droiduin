//! Package visibility (Android 11+): which other installed packages an app sees. An app sees
//! every package when it requests `QUERY_ALL_PACKAGES`, else those its manifest's
//! `<queries><package>` names and those it installed itself (`data/app/<pkg>/installer`,
//! written by `droiduin install --installer`). The framework's PackageManager answers from
//! this list, and the sandbox binds these packages' app dirs in, read-only, so the app can
//! read their APKs and code.
//!
//! Spec: <https://developer.android.com/training/package-visibility>. Not here: `<queries>`
//! `<intent>` and `<provider>` elements, and packages that interact with the app.

use std::{fs, io};

use prefix::{
    Prefix,
    packages::{self, Package},
};

use crate::manifest::Manifest;

const QUERY_ALL_PACKAGES: &str = "android.permission.QUERY_ALL_PACKAGES";

/// The installed packages other than itself that the app of `manifest` sees.
pub(crate) fn visible(prefix: &Prefix, manifest: &Manifest) -> io::Result<Vec<Package>> {
    let all = manifest.permissions.iter().any(|p| p == QUERY_ALL_PACKAGES);
    let me = &manifest.package;
    Ok(packages::read(&prefix.packages_list())?
        .into_iter()
        .filter(|p| &p.name != me)
        .filter(|p| {
            all || manifest.queries.contains(&p.name)
                || installer(prefix, &p.name).as_ref() == Some(me)
        })
        .collect())
}

/// The package that installed `package` through its `PackageInstaller`, if one did.
pub(crate) fn installer(prefix: &Prefix, package: &str) -> Option<String> {
    let text = fs::read_to_string(prefix.app_dir(package).join("installer")).ok()?;
    Some(text.trim().to_owned()).filter(|s| !s.is_empty())
}
