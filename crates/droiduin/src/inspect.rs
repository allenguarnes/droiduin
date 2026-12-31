//! `droiduin inspect [--icon <file>] <app.apk> [<split.apk>...] | <bundle>` (internal, for the
//! hub's install prompt): what installing would do, without installing or translating
//! anything. It reads the APKs as `install` does (`ApkSet`, a bundle's APKs for this device)
//! and prints one `key value` line each:
//!
//! - `package`, `version-code`, `version-name`, `label` (the application's, a string
//!   resource resolved in the default configuration), `launchable` (`yes` for an app with a
//!   launcher activity, `no` for an add-on), and a `permission` line per `<uses-permission>`;
//! - when the package is installed: `installed-version-code` and `installed-version-name`;
//! - `refused <why>` when installing would be refused, with no override: microG's reserved
//!   package names (`signers::check_reserved`, the Components page installs them), native
//!   libraries for other ABIs only, or incomplete ones for this device (`native_libs`;
//!   `install --allow-missing-native` overrides that from a terminal, the hub doesn't);
//! - the native libraries per ABI, and what this device's lack (`NativeLibs::describe`):
//!   `native-libs <abi> <file>...`, `native-loads <file>...`, `native-missing <file>...`;
//! - `native-code <how>`: what the install would run the app's native code as
//!   (`NativeLibs::plan`, the decision `install` makes): `none`, `x86_64` (this device's ABI),
//!   `arm64-v8a` (all through ARM translation), `hybrid` (this device's with some arm64-v8a
//!   libraries translated), or `needs-arm-translation` when it is refused only because ARM
//!   translation is off (with a `refused` line); no line when it is refused otherwise. An app
//!   with a phone profile is `arm64-v8a` when it can be;
//! - `protection <product>, ...`: the protection libraries (anti-tamper, app shielding) the
//!   app ships, by product (`prefix::protection`, the record `install` makes); no line
//!   without any;
//! - `signature unsigned` when the APKs are unsigned (they install, but nothing proves who
//!   made them), or `signature broken <file>: <why>` when one's signatures don't verify
//!   (`signers::Broken`): it installs only as unsigned (`install --as-unsigned`), and every
//!   other line describes that install (the APKs without their signatures, `signers::strip`);
//! - `signers-differ yes` when the installed package has other signers
//!   (`signers::check_same_signers`; Android refuses such an update,
//!   `INSTALL_FAILED_UPDATE_INCOMPATIBLE`): it installs only replacing them, keeping the
//!   app's data (`install --replace-signers`);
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
    install::{Incoming, strip_in_place},
    manifest::string_resolver,
    native_libs::{NativeLibs, Plan},
    signers::{self, check_reserved, check_same_signers, signers_text},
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
    let listed = bundle.as_ref().map_or(apks, |b| &b.apks);
    // A broken signature: what `install --as-unsigned` would install, the APKs without it.
    let mut stripped = None;
    let (set, broken) = match ApkSet::read(&prefix, listed) {
        Ok(set) => (set, None),
        Err(e) => {
            let Some(b) = signers::broken(e.as_ref()) else {
                return Err(e);
            };
            let broken = format!("{}: {}", b.apk, b.why);
            let list = match &bundle {
                Some(b) => {
                    strip_in_place(&b.apks)?;
                    &b.apks
                }
                None => &stripped.insert(Incoming::copy(&prefix, apks, true)?).apks,
            };
            let set = ApkSet::read(&prefix, list);
            let set = set.map_err(|e| match &stripped {
                Some(i) => i.shown(e),
                None => e,
            })?;
            (set, Some(broken))
        }
    };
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
    let other_abis = bundle.as_ref().map_or(&[][..], |b| &b.other_abis);
    let natives = NativeLibs::read(&set, other_abis)?;
    let bridge = crate::arm64_bridge::installed().is_some();
    out.push_str(&natives.describe(bridge));
    let plan = natives.plan(bridge);
    let phone = bridge
        && natives.arm64_covers_ours()
        && crate::device::has_phone_profile(&prefix.root, &m.package);
    let code = match &plan {
        Ok(_) if phone => Some(crate::arm64_bridge::ABI),
        Ok(None) => Some("none"),
        Ok(Some(Plan::Native)) => Some(crate::device::ABI),
        Ok(Some(Plan::Bridged)) => Some(crate::arm64_bridge::ABI),
        Ok(Some(Plan::Hybrid(_))) => Some("hybrid"),
        Err(_) if !bridge && natives.plan(true).is_ok() => Some("needs-arm-translation"),
        Err(_) => None,
    };
    if let Some(code) = code {
        out.push_str(&format!("native-code {code}\n"));
    }
    let protection = natives.protection();
    if !protection.is_empty() {
        out.push_str(&format!("protection {}\n", protection.join(", ")));
    }
    let refused = check_reserved(&m.package, None, None, &set.base).and(plan.map(|_| ()));
    if let Err(why) = refused {
        out.push_str(&format!("refused {}\n", why.to_string().replace('\n', " ")));
    }
    match broken {
        Some(why) => out.push_str(&format!("signature broken {}\n", why.replace('\n', " "))),
        None if signers_text(&set.base)?.is_none() => out.push_str("signature unsigned\n"),
        None => {}
    }
    if check_same_signers(&set.base, &app_dir, false, false).is_err() {
        out.push_str("signers-differ yes\n");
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
