//! Installs Droiduin's preinstalled system packages (`prefix::preinstalled`, Calendar and
//! Contacts Storage) in the prefix: each APK the framework directory ships (`priv-app/`, built by
//! `framework/res/build.sh`), installed by Droiduin's own installer when it isn't installed or
//! the installed copy differs (Droiduin was updated). `install`, `run` and `setup` call
//! [`ensure`], so a new prefix gets them before its first app and an existing one at its next
//! start, as a phone's image has them before any app. A framework directory without them (an
//! older build) installs nothing.

use std::{fs, path::Path};

use prefix::{Prefix, preinstalled};

/// Installs the preinstalled packages `prefix` lacks or has older copies of, from
/// `framework`. Failures are warnings: an app's start or install goes on without them.
pub(crate) fn ensure(prefix: &Prefix, framework: &Path) {
    for (package, apk) in preinstalled::PACKAGES {
        let source = framework.join(apk);
        let Ok(new) = fs::read(&source) else {
            continue;
        };
        if current(prefix, package, &new) {
            continue;
        }
        // One install at a time: apps starting together would each try it.
        let lock = prefix.root.join("data/system/.preinstalled.lock");
        let held = fs::create_dir_all(prefix.root.join("data/system"))
            .and_then(|()| fs::File::create(&lock))
            .and_then(|f| f.lock().map(|()| f));
        if let Err(e) = &held {
            eprintln!(
                "W/droiduin: {package} not installed: {}: {e}",
                lock.display()
            );
            continue;
        }
        if current(prefix, package, &new) {
            continue;
        }
        let (framework, source) = (framework.to_string_lossy(), source.to_string_lossy());
        let args = [
            "install",
            "--installer",
            preinstalled::INSTALLER,
            "--framework",
            &framework,
            &source,
        ];
        if let Err(e) = crate::install::cli(&args) {
            eprintln!("W/droiduin: {package} not installed: {e}");
        }
    }
}

/// Whether `package` is installed by Droiduin's installer from APK bytes `apk`.
fn current(prefix: &Prefix, package: &str, apk: &[u8]) -> bool {
    let listed = prefix::packages::read(&prefix.packages_list())
        .unwrap_or_default()
        .iter()
        .any(|p| p.name == package && preinstalled::is(&p.name, p.installer.as_deref()));
    listed && fs::read(prefix.app_dir(package).join("base.apk")).is_ok_and(|b| b == apk)
}
