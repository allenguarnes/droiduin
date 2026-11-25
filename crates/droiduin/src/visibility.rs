//! Package visibility (Android 11+): which other installed packages an app sees. An app sees
//! every package when it targets API 29 or lower (visibility applies from API 30 on) or
//! requests `QUERY_ALL_PACKAGES`, else those its manifest's
//! `<queries><package>` names and those it installed itself (the installer in
//! `packages.list`, written by `droiduin install --installer`, which every sandbox can read:
//! the app sees a package it installed even while that package's app dir isn't bound in). The framework's PackageManager answers from
//! this list, and the sandbox binds these packages' app dirs in, read-only, so the app can
//! read their APKs and code.
//!
//! Spec: <https://developer.android.com/training/package-visibility>. Not here: `<queries>`
//! `<intent>` and `<provider>` elements, and packages that interact with the app.

use std::io;

use prefix::{
    Prefix,
    packages::{self, Package},
};

use crate::manifest::Manifest;

const QUERY_ALL_PACKAGES: &str = "android.permission.QUERY_ALL_PACKAGES";

/// The first API level whose apps see only some packages (Android 11, `R`).
const FILTERED_FROM_SDK: i64 = 30;

/// The installed packages other than itself that the app of `manifest` sees.
pub(crate) fn visible(prefix: &Prefix, manifest: &Manifest) -> io::Result<Vec<Package>> {
    let all = manifest.target_sdk < FILTERED_FROM_SDK
        || manifest.permissions.iter().any(|p| p == QUERY_ALL_PACKAGES);
    let me = &manifest.package;
    Ok(packages::read(&prefix.packages_list())?
        .into_iter()
        .filter(|p| &p.name != me)
        .filter(|p| all || manifest.queries.contains(&p.name) || p.installer.as_ref() == Some(me))
        .collect())
}

/// The package that installed `package` through its `PackageInstaller`, if one did.
pub(crate) fn installer(prefix: &Prefix, package: &str) -> io::Result<Option<String>> {
    Ok(packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| p.name == package)
        .and_then(|p| p.installer))
}
