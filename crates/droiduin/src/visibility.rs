//! Package visibility (Android 11+): which other installed packages an app sees, by the rule
//! the broker applies too (`system::visibility`), from `packages.list` (names and installers,
//! written by `droiduin install --installer`, which every sandbox can read) and the packages'
//! component indexes (`system::index`, in their app dirs). The framework's PackageManager
//! answers from this list, and the sandbox binds these packages' app dirs in, read-only, so
//! the app can read their APKs and code (microG's Dynamite modules load from its APK into
//! the app, as on Android).
//!
//! Inside the sandbox only the app dirs bound in at launch are readable: a package's index
//! reads as empty otherwise, so the app still sees what its `<queries>` names and what it
//! installed, as packages.list says.

use std::io;

use prefix::{
    Prefix,
    packages::{self, Package},
};
use system::{
    index::Index,
    visibility::{self, Viewer},
};

/// The installed packages other than itself that app `me` sees.
pub(crate) fn visible(prefix: &Prefix, me: &str) -> io::Result<Vec<Package>> {
    let all = packages::read(&prefix.packages_list())?;
    let index = Index::read(&prefix.app_dir(me));
    let installer = all
        .iter()
        .find(|p| p.name == me)
        .and_then(|p| p.installer.clone());
    let viewer = Viewer {
        name: me,
        installer: installer.as_deref(),
        index: &index,
    };
    Ok(all
        .into_iter()
        .filter(|p| p.name != me)
        .filter(|p| {
            visibility::sees(&viewer, &p.name, p.installer.as_deref(), || {
                Index::read(&prefix.app_dir(&p.name))
            })
        })
        .collect())
}

/// The package that installed `package` through its `PackageInstaller`, if one did.
pub(crate) fn installer(prefix: &Prefix, package: &str) -> io::Result<Option<String>> {
    Ok(packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| p.name == package)
        .and_then(|p| p.installer))
}
