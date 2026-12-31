//! `droiduin install|uninstall|list|clear-data`: installed apps in the prefix and on the desktop.
//!
//! Installing copies the APK to `data/app/<pkg>/base.apk` (its signatures verified, see
//! `crate::signers`), translates it there, renders the icons through the framework in a
//! confined process of their own (`crate::icons`), creates
//! `data/data/<pkg>/`, records the package in `data/system/packages.list`, and writes the
//! desktop entry and icons (see `desktop`). The APK's native libraries for our ABI are
//! extracted to `data/app/<pkg>/lib/<isa>/` (Android's layout, `prefix::native_code`), the
//! app's `nativeLibraryDir`, which `data/data/<pkg>/lib` links to; APKs with native libraries
//! for other ABIs only are refused, as Android refuses them (`INSTALL_FAILED_NO_MATCHING_ABIS`), and so are those
//! whose libraries for our ABI are incomplete (`crate::native_libs`). Installing a
//! package again upgrades it in place: its data dir is kept, and the translation and AOT
//! cache are redone if the dex changed.
//! The APK's signer certificates go to `data/app/<pkg>/signatures` ([`crate::signers::store_signers`]), where
//! the framework's PackageManager reads them. The
//! languages the app supports go to `data/app/<pkg>/locales` (`crate::app_locales`), for
//! the hub. The App Link domains of its `autoVerify` web filters are verified against their
//! sites (`crate::app_links`) into `data/app/<pkg>/domains`, without holding the install up
//! for long.
//!
//! A bundle (`.apkm`, `.apks`, `.xapk`, see `crate::bundle`) installs as the APKs it holds
//! for this device, and its expansion files go to the app's OBB dir.
//!
//! An APK without a launcher activity (an app's plugin or a library, such as a manga
//! reader's source extension) is installed the same way but gets no desktop entry or icons.
//! `--installer <pkg>` (internal: an app's `PackageInstaller` session, through the sandbox
//! host, where it records the installing app in the package's `packages.list` line) and
//! `droiduin component install`, which adds `--component <name>` for the component its APKs
//! belong to): records the installer's name beside the package, which lets that app
//! see the package (package visibility, see `crate::visibility`), and refuses to replace an
//! installed package signed by someone else, as Android does. Installing again without it
//! keeps the recorded installer. (Older versions wrote it to `data/app/<pkg>/installer`;
//! [`migrate_installer_files`] moves those into `packages.list`.) microG's package names
//! install only with `--installer droiduin-component` (the hub's Components page) and
//! microG's signing certificate ([`crate::signers::check_reserved`]).
//!
//! The user's overrides for one install ([`crate::signers::Overrides`], never with
//! `--installer`): `--as-unsigned` installs APKs whose signatures don't verify as unsigned (the
//! private copies are written without their signatures, [`crate::signers::strip`]), and
//! `--replace-signers` replaces an installed package signed by others, keeping its data; its
//! signers file is replaced by the new APK's; `--allow-missing-native` installs an app whose
//! native libraries for our ABI are incomplete (it may fail loading one).
//!
//! An app's install ([`install_for`]) needs its "install unknown apps" access, the user's
//! master switch; then a first install by that app, one over a package another installer
//! installed, or any install the app asked for with an intent (`--confirm`: `ACTION_VIEW` of
//! an APK, `ACTION_INSTALL_PACKAGE`, which Android's package installer always confirms) asks
//! the user once every check passed (`crate::consent::install_app`: the
//! package's label and icon, drawn confined from the private copy, `crate::icons::preview`,
//! and the installer's name), as Android confirms an app's `PackageInstaller` session, while
//! an update of a package the app installed stays silent (Android 12+
//! `USER_ACTION_NOT_REQUIRED`). What the user is shown is the private copy, which is what gets
//! installed. An app may update itself so; an update by an app ends the updated app if it
//! runs, once the update is in place, as Android kills a replaced package's processes: it
//! starts on the new version when next opened.
//!
//! An installed package's app dir is bound into the sandbox of every running app that sees it
//! by that app's sandbox host, which watches `packages.list` (`crate::sandbox`): a sandbox gets
//! the app dirs of the packages it sees at launch, and a long-running app (microG) reads a
//! caller's signers from its APK.
//!
//! `droiduin desktop-entry <pkg>` (internal: the framework runs it when the app's dynamic
//! shortcuts change; `setup` for every app) rewrites an installed app's desktop entry, if it
//! has one, and the entries of its pinned shortcuts (`crate::pinned_shortcuts`); an app whose
//! launcher activity is a feature split's, installed as an add-on by an older version, gets
//! its entry then.
//!
//! `droiduin open-files <pkg> [on|off]` (internal: the hub) shows or sets whether the app's
//! desktop entry lists the file types it opens (`desktop::opens_files`).
//!
//! `droiduin translate-installed <pkg>` (internal: `setup` runs it for microG's packages)
//! translates an installed package's code again unless current, as an install does: other
//! apps load microG's code (Google's dynamite modules) from that one translation, so a
//! translator update is done before any of them needs it.

use std::{
    env, fs,
    os::unix::fs::OpenOptionsExt,
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

use prefix::{
    Prefix,
    native_code::{self, NativeCode},
    packages::{self, Package},
};

use crate::{
    Result, USAGE,
    apk_set::{ApkSet, SPLIT_PREFIX, app_apks, check_space, copy_entry},
    bundle::{self, Bundle},
    desktop,
    jvm::JvmClassInfo,
    manifest::{self, Manifest},
    native_libs::NativeLibs,
    run::{VmArgs, app_vm},
    shortcuts,
    signers::{self, Overrides, check_reserved, check_same_signers, store_signers},
    translate::AppJar,
};

/// The framework dir `run` uses, for the installs its app makes ([`install_for`]); set by
/// `run` for its processes (the sandbox host among them), never by the app.
pub(crate) const FRAMEWORK_ENV: &str = "DROIDUIN_FRAMEWORK";
const REQUEST_INSTALL_PACKAGES: &str = "android.permission.REQUEST_INSTALL_PACKAGES";

pub fn install(args: &[String]) -> Result<()> {
    let (installer, args) = match args {
        [flag, pkg, rest @ ..] if flag == "--installer" => (Some(pkg.as_str()), rest),
        _ => (None, args),
    };
    // `droiduin component install` adds `--component <name>` after `--installer`: the
    // package belongs to that component (see [`crate::signers::check_reserved`]).
    let (component, mut args) = match args {
        [flag, name, rest @ ..] if flag == "--component" => (Some(name.as_str()), rest),
        _ => (None, args),
    };
    let mut overrides = Overrides::default();
    let mut confirm = false;
    loop {
        match args.first().map(String::as_str) {
            Some("--confirm") if installer.is_some() => confirm = true,
            Some("--as-unsigned") => overrides.as_unsigned = true,
            Some("--replace-signers") => overrides.replace_signers = true,
            Some("--allow-missing-native") => overrides.allow_missing_native = true,
            _ => break,
        }
        args = &args[1..];
    }
    overrides.check(installer.is_some())?;
    let (vm_args, rest) = VmArgs::parse(args)?;
    if rest.is_empty() {
        return Err(USAGE.into());
    }
    let prefix = Prefix::from_env()?;
    let framework = prefix.framework_dir(vm_args.framework.as_deref())?;
    let data_home = desktop::data_home()?;
    let bundle = match rest {
        [file] if bundle::is_bundle(file) => Some(Bundle::open(&prefix, file)?),
        _ if rest.iter().any(|a| bundle::is_bundle(a)) => {
            return Err("a bundle (.apkm, .apks, .xapk) installs alone".into());
        }
        _ => None,
    };
    if let Some(b) = &bundle
        && overrides.as_unsigned
    {
        strip_in_place(&b.apks)?;
    }
    let incoming = match bundle {
        Some(_) => None,
        None => Some(Incoming::copy(&prefix, rest, overrides.as_unsigned)?),
    };
    let apks = match (&bundle, &incoming) {
        (Some(b), _) => &b.apks,
        (None, Some(i)) => &i.apks,
        (None, None) => unreachable!(),
    };
    // Errors name the files given, not their copies.
    let shown = |e: Box<dyn std::error::Error>| match &incoming {
        Some(i) => i.shown(e),
        None => e,
    };
    let set = ApkSet::read(&prefix, apks).map_err(shown)?;
    let other_abis = bundle.as_ref().map_or(&[][..], |b| &b.other_abis);
    let natives = NativeLibs::read(&set, other_abis).map_err(shown)?;
    let bridge = crate::arm64_bridge::installed().is_some();
    natives.check_matching(bridge).map_err(shown)?;
    if !overrides.allow_missing_native {
        natives
            .check_complete(bridge)
            .map_err(|e| match installer {
                Some(_) => e,
                None => format!("{e}; --allow-missing-native installs it anyway").into(),
            })?;
    }
    let manifest = &set.manifest;
    let package = &manifest.package;
    let libraries = manifest.library_jars(&framework)?;

    check_reserved(package, installer, component, &set.base).map_err(shown)?;
    let apks: Vec<PathBuf> = std::iter::once(set.base.clone())
        .chain(set.splits.iter().map(|(_, apk)| apk.clone()))
        .collect();
    crate::components::check_authorities(&prefix, &framework, package, installer, &apks)?;
    let app_dir = prefix.app_dir(package);
    // A preinstalled package's update comes from Droiduin, not an app.
    let by_app = installer.is_some_and(|i| i != prefix::preinstalled::INSTALLER);
    check_same_signers(&set.base, &app_dir, by_app, overrides.replace_signers).map_err(shown)?;
    if installer.is_some() {
        // Nor to an older version, which may have a hole the update fixed
        // (`INSTALL_FAILED_VERSION_DOWNGRADE`); the user may still choose one.
        let installed = packages::read(&prefix.packages_list())?
            .into_iter()
            .find(|p| &p.name == package);
        if let Some(p) = installed
            .as_ref()
            .filter(|p| p.version_code > manifest.version_code)
        {
            return Err(format!(
                "{package}: version {} is older than the installed {} (downgrade)",
                manifest.version_code, p.version_code
            )
            .into());
        }
        // The Hub's Components page installs microG's packages, never an app; Droiduin itself
        // its preinstalled ones.
        let update = installed
            .as_ref()
            .is_some_and(|p| p.installer.as_deref() == installer);
        if let Some(installer) = installer
            .filter(|i| *i != prefix::microg::INSTALLER && *i != prefix::preinstalled::INSTALLER)
            && (confirm || !update)
            && !ask_user(
                &prefix,
                &framework,
                installer,
                &set,
                incoming.as_ref(),
                installed.is_some(),
            )?
        {
            return Err(format!("the user cancelled installing {package}").into());
        }
    }
    // A first install builds the app dir under a temporary name and renames it into place
    // at the end, so a failure (say, a dex that does not translate) leaves nothing behind.
    // An upgrade works in place: its translation and AOT cache may still be current.
    let stage = (!app_dir.exists())
        .then(|| app_dir.with_file_name(format!(".{package}.staging-{}", std::process::id())));
    let work_dir = stage.as_deref().unwrap_or(&app_dir);
    let staged = install_files(&prefix, &framework, &libraries, &vm_args, &set, work_dir);
    let (label, icon_source) = match (staged, &stage) {
        (Ok(done), Some(stage)) => {
            fs::rename(stage, &app_dir)?;
            done
        }
        (Ok(done), None) => done,
        (Err(e), stage) => {
            if let Some(stage) = stage {
                let _ = fs::remove_dir_all(stage);
            }
            return Err(e);
        }
    };
    prefix::protection::record(&app_dir, &natives.protection())?;
    let data_dir = prefix.data_dir(package);
    fs::create_dir_all(&data_dir)?;
    link_lib_dir(&app_dir, &data_dir)?;

    if vm_args.framework.is_some() && prefix.framework_dir(None).is_err() {
        eprintln!(
            "W/droiduin: {} has no framework yet: the menu entry needs `droiduin setup`",
            prefix.root.display()
        );
    }
    let base = app_dir.join("base.apk");
    if manifest.activity.is_some() {
        let text = entry_text(&prefix, &data_home, manifest, &label, &base)?;
        desktop::write_entry(&desktop::entry_path(&data_home, package), &text)?;
        desktop::refresh(&data_home);
    } else if desktop::entry_path(&data_home, package).exists() {
        // Not an app: no menu entry (an upgrade drops the one an earlier version had).
        desktop::uninstall(&data_home, package)?;
    }
    if !manifest.handlers.is_empty() {
        println!("Opens {}", manifest.handlers.join(" "));
    }
    if !manifest.skipped_handlers.is_empty() {
        println!(
            "Not registered for {} (web links stay with the browser; wildcard types are not \
             desktop MIME types)",
            manifest.skipped_handlers.join(" ")
        );
    }

    let legacy_installer = installer_file(&app_dir);
    let first = packages::update(&prefix.packages_list(), |installed| {
        let previous = installed.iter().position(|p| &p.name == package);
        let first = previous.is_none();
        // An update keeps the package's uid.
        let uid = previous.and_then(|i| installed[i].uid);
        let installer = match (installer, previous) {
            (Some(i), _) => Some(i.to_owned()),
            (None, Some(i)) => installed.remove(i).installer,
            (None, None) => None,
        };
        installed.retain(|p| &p.name != package);
        installed.push(Package {
            name: package.clone(),
            version_code: manifest.version_code,
            version_name: manifest.version_name.clone(),
            label: label.clone(),
            apk: base.display().to_string(),
            install_time_ms: SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |d| d.as_millis() as u64),
            installer: installer.or(legacy_installer),
            uid,
        });
        installed.sort_by(|a, b| a.name.cmp(&b.name));
        first
    })?;
    remove_installer_file(&app_dir)?;
    // After the install is in place: the sites get a few seconds; checks still out are
    // retried later.
    crate::app_links::verify_installed(package, &app_dir)?;
    let permissions = settings::permissions_path(&prefix.root);
    if first {
        // Nothing an earlier install left (say, of a version that kept it on uninstall).
        settings::forget_app(&permissions, package)?;
        // Stopped until it is launched or used (`prefix::stopped`), as Android's new installs.
        prefix::stopped::set(&prefix, package, true)?;
    } else {
        package_replaced(&prefix, package, &app_dir);
    }
    // A preinstalled package holds what it requests (the broker grants it): nothing for the
    // user to answer.
    if installer != Some(prefix::preinstalled::INSTALLER) {
        settings::update_permissions(&permissions, |p| {
            p.apps.entry(package.clone()).or_default().declared =
                settings::Group::declared_by(manifest.permissions.iter().map(String::as_str));
        })?;
        // The storages it needs (Calendar, Contacts), and the login unit for its boot receiver.
        crate::preinstalled::ensure(&prefix, &framework, &[]);
    }
    let splits: Vec<&str> = set.splits.iter().map(|(name, _)| name.as_str()).collect();
    let splits = match splits.is_empty() {
        true => String::new(),
        false => format!(", splits: {}", splits.join(" ")),
    };
    println!(
        "Installed {package} {} ({label}), icon: {icon_source}{splits}",
        manifest.version_name
    );
    if by_app && !first {
        // Android kills a replaced package's processes; the installing app itself, for a
        // self-update, so last.
        crate::stop::end(&prefix, package)?;
    }
    if let Some(bundle) = &bundle {
        // `Context.getObbDir`, which stays in `data/media/0` in every storage mode (see
        // `sandbox`).
        let obb_dir = prefix.root.join("data/media/0/Android/obb").join(package);
        let obbs = bundle.install_obbs(&obb_dir)?;
        if !obbs.is_empty() {
            println!(
                "Expansion files {} in {}",
                obbs.join(" "),
                obb_dir.display()
            );
        }
    }
    Ok(())
}

/// Rewrites `apks` (private copies) without their signatures ([`signers::strip`]).
pub(crate) fn strip_in_place(apks: &[String]) -> Result<()> {
    for apk in apks {
        let tmp = format!("{apk}.unsigned");
        signers::strip(Path::new(apk), Path::new(&tmp))?;
        fs::rename(&tmp, apk)?;
    }
    Ok(())
}

/// The APKs given to `install`, copied first into a dir of the prefix no app can reach (a
/// sandbox's `data/app` holds only the app's own and visible packages' dirs). Everything after
/// reads the copy, so whoever can write the file given (the installing app, an app with
/// storage access) can't swap it once its signatures are checked. (A bundle's APKs are
/// extracted to such a dir already.) The dir goes when this is dropped.
pub(crate) struct Incoming {
    dir: PathBuf,
    pub(crate) apks: Vec<String>,
    /// The files given, in order.
    given: Vec<String>,
}

impl Incoming {
    /// `e` with the copies' paths replaced by the files given.
    pub(crate) fn shown(&self, e: Box<dyn std::error::Error>) -> Box<dyn std::error::Error> {
        if let Some(b) = signers::broken(e.as_ref()) {
            // Still a `Broken`, for `inspect`.
            let given = self.apks.iter().position(|a| *a == b.apk);
            return Box::new(signers::Broken {
                apk: given.map_or_else(|| b.apk.clone(), |i| self.given[i].clone()),
                why: b.why.clone(),
            });
        }
        let mut text = e.to_string();
        for (copy, given) in self.apks.iter().zip(&self.given) {
            text = text.replace(copy.as_str(), given);
        }
        text.into()
    }

    /// Copies `apks`; without their signatures when `as_unsigned` ([`signers::strip`]).
    pub(crate) fn copy(prefix: &Prefix, apks: &[String], as_unsigned: bool) -> Result<Incoming> {
        let dir = prefix
            .root
            .join("data/app")
            .join(format!(".incoming-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir)?;
        let mut incoming = Incoming {
            dir,
            apks: Vec::new(),
            given: apks.to_vec(),
        };
        let sizes = apks
            .iter()
            .map(|a| Ok(fs::metadata(a)?.len()))
            .collect::<Result<Vec<u64>>>()?;
        check_space(&incoming.dir, sizes.iter().sum())?;
        for (i, apk) in apks.iter().enumerate() {
            // Its own name, for messages, in a dir of its own.
            let name = Path::new(apk).file_name().ok_or("not an APK file")?;
            let to = incoming.dir.join(i.to_string()).join(name);
            fs::create_dir(to.parent().unwrap())?;
            match as_unsigned {
                true => signers::strip(Path::new(apk), &to)?,
                false => drop(fs::copy(apk, &to)?),
            }
            incoming.apks.push(to.display().to_string());
        }
        Ok(incoming)
    }
}

impl Drop for Incoming {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.dir);
    }
}

/// The desktop entry of an installed app: launched through this binary with whatever
/// framework the prefix has at launch time (`droiduin setup` updates it), never a
/// `--framework` dir; its handlers; its shortcuts as actions (`run --shortcut <id>`).
fn entry_text(
    prefix: &Prefix,
    data_home: &Path,
    manifest: &Manifest,
    label: &str,
    base: &Path,
) -> Result<String> {
    let package = &manifest.package;
    let choice = settings::Permissions::load(&settings::permissions_path(&prefix.root))
        .unwrap_or_default()
        .open_files(package);
    let handlers: Vec<String> = match desktop::opens_files(package, &manifest.handlers, choice) {
        true => manifest.handlers.clone(),
        false => manifest
            .handlers
            .iter()
            .filter(|h| h.starts_with("x-scheme-handler/"))
            .cloned()
            .collect(),
    };
    let mut exec = desktop::launcher(&crate::self_exe()?)?;
    exec.extend(["run".to_owned(), "--log".to_owned(), package.clone()]);
    let found = shortcuts::all(base, manifest, &prefix.data_dir(package));
    let found = found.unwrap_or_else(|e| {
        eprintln!("W/droiduin: {package}: no shortcuts: {e}");
        Vec::new()
    });
    let actions: Vec<desktop::Action> = found
        .into_iter()
        .map(|s| {
            let icon = shortcuts::icon_name(package, &s.id);
            let has_icon = s.icon != 0 && desktop::named_icon_path(data_home, &icon, 48).is_file();
            let mut action_exec = exec.clone();
            action_exec.extend(["--shortcut".to_owned(), s.id.clone()]);
            desktop::Action {
                id: shortcuts::action_id(&s.id),
                name: s.label,
                exec: action_exec,
                icon: has_icon.then_some(icon),
            }
        })
        .collect();
    Ok(desktop::Entry {
        package,
        label,
        exec: &exec,
        category: manifest.category,
        handlers: &handlers,
        actions: &actions,
    }
    .format())
}

/// `droiduin desktop-entry <pkg>`: rewrites the desktop entry of an installed app that has
/// one (its shortcuts changed); nothing for apps run from an APK or without an entry, but
/// for one whose launcher activity is a feature split's ([`restore_entry`]).
pub fn desktop_entry(args: &[String]) -> Result<()> {
    let [package] = args else {
        return Err(USAGE.into());
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("invalid package name {package:?}").into());
    }
    // A sandboxed app's desktop entries are written by its host process.
    if crate::sandbox::host_socket().is_some() {
        return Ok(crate::sandbox::request(&["desktop-entry"])?);
    }
    let prefix = Prefix::from_env()?;
    let data_home = desktop::data_home()?;
    let path = desktop::entry_path(&data_home, package);
    let installed = packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| &p.name == package);
    let Some(installed) = installed else {
        return Ok(());
    };
    let base = PathBuf::from(&installed.apk);
    let manifest = Manifest::read(&base)?;
    let restored = !path.is_file();
    if restored && !restore_entry(&prefix, &data_home, &manifest, &base)? {
        return Ok(());
    }
    let text = entry_text(&prefix, &data_home, &manifest, &installed.label, &base)?;
    if fs::read_to_string(&path).ok().as_deref() != Some(text.as_str()) {
        desktop::write_entry(&path, &text)?;
    }
    if restored {
        desktop::refresh(&data_home);
    }
    crate::pinned_shortcuts::sync(&data_home, package, &prefix.data_dir(package))
}

/// Whether the installed app of `manifest` (merged with its splits') and `base` gets the entry
/// it lacks, its icons drawn now: when its launcher activity is a feature split's, which
/// versions before split manifests were merged missed (it was installed as an add-on, with no
/// entry and no icons). Another app without an entry has none to get (an add-on), or lost it
/// (`droiduin doctor` reports it).
fn restore_entry(
    prefix: &Prefix,
    data_home: &Path,
    manifest: &Manifest,
    base: &Path,
) -> Result<bool> {
    if manifest.activity.is_none() || Manifest::read_apk(base)?.activity.is_some() {
        return Ok(false);
    }
    let framework = prefix.framework_dir(None)?;
    crate::icons::render(
        &framework,
        &prefix.app_dir(&manifest.package),
        manifest,
        data_home,
    )?;
    println!(
        "{}: its launcher activity is in a split: added to the app menu",
        manifest.package
    );
    Ok(true)
}

/// `droiduin open-files <pkg> [on|off]` (internal: the hub's "Open supported files"): prints
/// whether the app's desktop entry lists its file types (`on` or `off`), then the types, one
/// per line; with `on` or `off`, stores the user's choice first and rewrites the entry.
pub fn open_files(args: &[String]) -> Result<()> {
    let (package, set) = match args {
        [p] => (p, None),
        [p, on] if on == "on" => (p, Some(true)),
        [p, off] if off == "off" => (p, Some(false)),
        _ => return Err(USAGE.into()),
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("invalid package name {package:?}").into());
    }
    let prefix = Prefix::from_env()?;
    let installed = packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| &p.name == package)
        .ok_or_else(|| format!("{package} is not installed"))?;
    let permissions = settings::permissions_path(&prefix.root);
    if let Some(on) = set {
        settings::update_permissions(&permissions, |p| p.set_open_files(package, on))?;
        desktop_entry(std::slice::from_ref(package))?;
        desktop::refresh(&desktop::data_home()?);
    }
    let manifest = Manifest::read(Path::new(&installed.apk))?;
    let choice = settings::Permissions::load(&permissions)?.open_files(package);
    let on = desktop::opens_files(package, &manifest.handlers, choice);
    println!("{}", if on { "on" } else { "off" });
    for t in desktop::file_types(&manifest.handlers) {
        println!("{t}");
    }
    Ok(())
}

/// `droiduin translate-installed <package>`: see the module doc.
pub fn translate_installed(args: &[String]) -> Result<()> {
    let [package] = args else {
        return Err(USAGE.into());
    };
    let prefix = Prefix::from_env()?;
    let installed = packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| &p.name == package)
        .ok_or_else(|| format!("{package} is not installed"))?;
    translate(
        &prefix,
        &prefix.system_framework(),
        Path::new(&installed.apk),
    )
}

/// `droiduin translate-app <framework-dir> <apk>` (internal: `run` starts it before the
/// sandbox, which shows the app dir read-only): translates the app's code into its app dir
/// unless current.
pub fn translate_app(args: &[String]) -> Result<()> {
    let [framework, apk] = args else {
        return Err(USAGE.into());
    };
    translate(&Prefix::from_env()?, Path::new(framework), Path::new(apk))
}

/// Translates `apk`'s code (with its installed splits) for `framework` into its package's
/// app dir unless current, dropping the AOT caches recorded with the old translation.
fn translate(prefix: &Prefix, framework: &Path, apk: &Path) -> Result<()> {
    let manifest = Manifest::read(apk)?;
    let libraries = manifest.library_jars(framework)?;
    let app_dir = prefix.app_dir(&manifest.package);
    let mut jar = AppJar::check(apk, &app_dir, &libraries)?;
    if jar.current {
        return Ok(());
    }
    // Recorded with the old jar.
    crate::cds::remove_caches(&app_dir, None);
    let class_path = crate::run::class_path(framework, &libraries);
    let vm = app_vm(framework, &class_path, None, Vec::new())?;
    let t0 = std::time::Instant::now();
    jar.update(&JvmClassInfo::with_vm(&vm, &class_path))?;
    println!(
        "Translated {} for this version ({} s)",
        manifest.package,
        t0.elapsed().as_secs()
    );
    Ok(())
}

/// Fills `app_dir` (the final one, or a staging dir on a first install): `base.apk` and the
/// splits, their translation, the native libraries; then renders the icons. Returns the label
/// and which icon was drawn.
fn install_files(
    prefix: &Prefix,
    framework: &Path,
    libraries: &[PathBuf],
    vm_args: &VmArgs,
    set: &ApkSet,
    app_dir: &Path,
) -> Result<(String, String)> {
    let manifest = &set.manifest;
    let package = &manifest.package;
    fs::create_dir_all(app_dir)?;
    let base = app_dir.join("base.apk");
    copy_apk(&set.base, &base)?;
    let mut kept = Vec::new();
    for (name, apk) in &set.splits {
        let file = format!("{SPLIT_PREFIX}{name}.apk");
        copy_apk(apk, &app_dir.join(&file))?;
        kept.push(file);
    }
    if !set.keep_other_splits {
        for apk in app_apks(&base)?.iter().skip(1) {
            if !kept
                .iter()
                .any(|k| apk.file_name().is_some_and(|n| n == k.as_str()))
            {
                fs::remove_file(apk)?;
            }
        }
    }
    store_signers(&base, app_dir)?;
    crate::components::store(&base, app_dir)?;
    let mut jar = AppJar::check(&base, app_dir, libraries)?;
    if !jar.current {
        crate::cds::remove_caches(app_dir, None);
        // Runtime-loaded dex was translated against the old app classes (which of them
        // are interfaces): translate it again.
        remove_dir(&prefix.data_dir(package).join("code_cache/dex2class"))?;
    }
    let phone = crate::device::has_phone_profile(&prefix.root, package);
    extract_native_libs(&base, app_dir, phone)?;
    crate::app_locales::record(&base, manifest, app_dir)?;

    let class_path = crate::run::class_path(framework, libraries);
    let vm = app_vm(
        framework,
        &class_path,
        vm_args.lib.as_deref(),
        vm_args.opts.clone(),
    )?;
    jar.update(&JvmClassInfo::with_vm(&vm, &class_path))?;

    crate::icons::render(framework, app_dir, manifest, &desktop::data_home()?)
}

/// Tells an updated app its package was replaced (`MY_PACKAGE_REPLACED`, to it alone), as
/// Android does after an update: when it has a receiver for it and isn't stopped (Android's
/// broadcasts skip stopped apps), through the broker, which starts it in the background. An
/// app with no such receiver starts no broker.
fn package_replaced(prefix: &Prefix, package: &str, app_dir: &Path) {
    let intent = system::intent::Intent {
        action: Some(system::am::MY_PACKAGE_REPLACED.to_owned()),
        package: Some(package.to_owned()),
        ..system::intent::Intent::default()
    };
    let receives = system::index::Index::read(app_dir)
        .components
        .iter()
        .any(|c| {
            c.kind == system::index::Kind::Receiver
                && c.filters.iter().any(|f| f.matches(&intent, false))
        });
    if !receives || prefix::stopped::is(prefix, package) {
        return;
    }
    if let Err(e) = crate::broker::send_package_replaced(prefix, package) {
        eprintln!("W/droiduin: {package} was not told it was replaced: {e}");
    }
}

/// Copies `apk` to `to` (through a temporary file), unless it is that file.
fn copy_apk(apk: &Path, to: &Path) -> Result<()> {
    if apk.canonicalize()? != to.canonicalize().unwrap_or_default() {
        let tmp = to.with_extension("apk.tmp");
        fs::copy(apk, &tmp)?;
        fs::rename(&tmp, to)?;
    }
    Ok(())
}

pub fn uninstall(args: &[String]) -> Result<()> {
    let (keep_data, package) = match args {
        [p] => (false, p),
        [flag, p] | [p, flag] if flag == "--keep-data" => (true, p),
        _ => return Err(USAGE.into()),
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("invalid package name {package:?}").into());
    }
    let prefix = Prefix::from_env()?;
    let app_dir = prefix.app_dir(package);
    let preinstalled = packages::read(&prefix.packages_list())?
        .into_iter()
        .any(|p| &p.name == package && prefix::preinstalled::is(&p.name, p.installer.as_deref()));
    // Droiduin installs it again for the next app that needs it, so not while one does.
    if preinstalled && crate::preinstalled::needed(&prefix, package)? {
        return Err(format!("{package} is used by an installed app: it stays").into());
    }
    // Android kills the app and drops its alarms and PendingIntents with it; this also frees
    // its uid for the next install.
    crate::stop::force_stop(&prefix, package)?;
    prefix::stopped::set(&prefix, package, false)?;
    // For the storages it alone needed (`preinstalled::released`), while its answers stand.
    let uses = crate::preinstalled::shared_uses(
        &prefix,
        package,
        system::index::Index::read(&app_dir).uses,
    );
    let listed = packages::update(&prefix.packages_list(), |installed| {
        let before = installed.len();
        installed.retain(|p| &p.name != package);
        installed.len() != before
    })?;
    if !listed && !app_dir.exists() {
        return Err(format!("{package}: not installed").into());
    }
    let data_home = desktop::data_home()?;
    crate::pinned_shortcuts::remove_all(&data_home, package)?;
    desktop::uninstall(&data_home, package)?;
    remove_dir(&app_dir)?;
    // Its logs go even when its data stays: they tell what it did.
    prefix::logs::remove(&prefix.log_file(package))?;
    if !keep_data {
        remove_dir(&prefix.data_dir(package))?;
        crate::keystore_key::forget(&prefix, package);
        // Its shared storage of its own and its dirs in the shared one (see `sandbox`), as
        // Android drops them with the app.
        remove_dir(&prefix.root.join("data/media/private").join(package))?;
        for dir in crate::sandbox::OWN_DIRS {
            remove_dir(&prefix.root.join("data/media/0").join(dir).join(package))?;
        }
    }
    // Its permissions and the hub's choices for it go even when its data stays, as Android
    // drops an app's grants with it.
    settings::forget_app(&settings::permissions_path(&prefix.root), package)?;
    println!("Uninstalled {package}");
    if !preinstalled {
        crate::preinstalled::released(&prefix, &uses)?;
    }
    crate::setup::sync_boot_unit(&prefix);
    Ok(())
}

/// Moves the installer each app dir names in an `installer` file (as older versions recorded
/// it) into `packages.list`, for `droiduin setup`.
pub(crate) fn migrate_installer_files(prefix: &Prefix) -> Result<()> {
    for p in packages::read(&prefix.packages_list())? {
        let app_dir = prefix.app_dir(&p.name);
        let Some(installer) = installer_file(&app_dir) else {
            continue;
        };
        packages::update(&prefix.packages_list(), |all| {
            for q in all.iter_mut().filter(|q| q.name == p.name) {
                q.installer.get_or_insert_with(|| installer.clone());
            }
        })?;
        remove_installer_file(&app_dir)?;
    }
    Ok(())
}

/// The installer an older version recorded in `<app dir>/installer`, if any.
fn installer_file(app_dir: &Path) -> Option<String> {
    let text = fs::read_to_string(app_dir.join("installer")).ok()?;
    Some(text.trim().to_owned()).filter(|s| !s.is_empty())
}

/// Removes `<app dir>/installer` once `packages.list` holds what it said.
fn remove_installer_file(app_dir: &Path) -> Result<()> {
    match fs::remove_file(app_dir.join("installer")) {
        Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(e.into()),
        _ => Ok(()),
    }
}

/// Installs `apks` (a base APK and its splits, see [`crate::apk_set::ApkSet`]) for app `installer` (its
/// `PackageInstaller`), in a `droiduin install` process: only with the app's "install
/// unknown apps" access, and never over the app itself or a package signed by someone else.
/// Returns the installed package's name.
pub(crate) fn install_for(installer: &str, apks: &[PathBuf], confirm: bool) -> Result<String> {
    let prefix = Prefix::from_env()?;
    let permissions = settings::Permissions::load(&settings::permissions_path(&prefix.root))?;
    let requests = Manifest::read(&prefix.app_dir(installer).join("base.apk"))
        .is_ok_and(|m| m.permissions.iter().any(|p| p == REQUEST_INSTALL_PACKAGES));
    if !requests || !permissions.install_packages(installer) {
        return Err(
            format!("{installer} may not install apps (install unknown apps is off)").into(),
        );
    }
    let [first, ..] = apks else {
        return Err("no APK".into());
    };
    // `install` checks that every APK is of the same package.
    let package = Manifest::read(first)?.package;
    let apks: Vec<String> = apks.iter().map(|a| a.display().to_string()).collect();
    let mut args = vec!["install", "--installer", installer];
    if confirm {
        args.push("--confirm");
    }
    let framework = env::var(FRAMEWORK_ENV).unwrap_or_default();
    if !framework.is_empty() {
        args.extend(["--framework", &framework]);
    }
    args.extend(apks.iter().map(String::as_str));
    cli(&args)?;
    Ok(package)
}

/// Asks the user whether app `installer` may install `set` (in `incoming`'s dir, or a
/// bundle's), with its label and icon drawn confined from the private copy; `update`: over an
/// installed version.
fn ask_user(
    prefix: &Prefix,
    framework: &Path,
    installer: &str,
    set: &ApkSet,
    incoming: Option<&Incoming>,
    update: bool,
) -> Result<bool> {
    let dir = match incoming {
        Some(i) => i.dir.clone(),
        None => set.base.parent().ok_or("no dir of the APK")?.to_owned(),
    };
    let stage = dir.join(".preview");
    let (label, icon) = crate::icons::preview(framework, &set.base, &stage).unwrap_or_else(|e| {
        eprintln!("W/droiduin: {}: no preview: {e}", set.manifest.package);
        (String::new(), None)
    });
    let allowed = crate::consent::install_app(
        prefix,
        installer,
        &set.manifest.package,
        &label,
        icon.as_deref(),
        update,
    );
    let _ = fs::remove_dir_all(&stage);
    Ok(allowed?)
}

/// Uninstalls `package` for app `installer`, which must be the one that installed it.
pub(crate) fn uninstall_for(installer: &str, package: &str) -> Result<()> {
    let prefix = Prefix::from_env()?;
    if !manifest::is_valid_package(package)
        || crate::visibility::installer(&prefix, package)?.as_deref() != Some(installer)
    {
        return Err(format!("{package} was not installed by {installer}").into());
    }
    cli(&["uninstall", package])
}

/// Runs this binary with `args`, which skips setting the prefix up (`setup::SET_UP_BY_PARENT`):
/// every caller is a command that set the prefix up first, or setup itself. On failure, its
/// last output line is the error. The lines of a system dialog it shows (an install asking the
/// user) reach this process's log as they come; the dialog attaches to the app's window
/// (`crate::parent_window`).
pub(crate) fn cli(args: &[&str]) -> Result<()> {
    use std::io::BufRead as _;
    let mut command = std::process::Command::new(crate::self_exe()?);
    command.env(
        crate::setup::SET_UP_BY_PARENT,
        std::process::id().to_string(),
    );
    if let Some(parent) = crate::parent_window::get() {
        command.env(crate::parent_window::ENV, parent);
    }
    let mut child = command
        .args(args)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::piped())
        .spawn()?;
    let mut last = String::new();
    let mut deferred = Vec::new();
    if let Some(err) = child.stderr.take() {
        for line in std::io::BufReader::new(err)
            .lines()
            .map_while(std::io::Result::ok)
        {
            if line.starts_with("I/SystemDialog") || line.starts_with("W/SystemDialog") {
                eprintln!("{line}");
            } else if !line.trim().is_empty() {
                deferred.push(line.clone());
            }
            if !line.trim().is_empty() {
                last = line;
            }
        }
    }
    if child.wait()?.success() {
        return Ok(());
    }
    for line in deferred {
        eprintln!("{line}");
    }
    Err(format!(
        "droiduin {}: {}",
        args[0],
        last.trim_start_matches("droiduin: ")
    )
    .into())
}

pub fn clear_data(args: &[String]) -> Result<()> {
    let [package] = args else {
        return Err(USAGE.into());
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("invalid package name {package:?}").into());
    }
    let prefix = Prefix::from_env()?;
    if !packages::read(&prefix.packages_list())?
        .iter()
        .any(|p| &p.name == package)
    {
        return Err(format!("{package}: not installed").into());
    }
    // As Android's clearApplicationUserData: the app is force stopped first.
    crate::stop::force_stop(&prefix, package)?;
    prefix.clear_data(package)?;
    crate::keystore_key::forget(&prefix, package);
    // Its pinned shortcuts go with its data, as Android's ShortcutService drops them.
    crate::pinned_shortcuts::remove_all(&desktop::data_home()?, package)?;
    settings::reset_app(&settings::permissions_path(&prefix.root), package)?;
    println!("Cleared data of {package}");
    Ok(())
}

pub fn list(args: &[String]) -> Result<()> {
    if !args.is_empty() {
        return Err(USAGE.into());
    }
    // The user's apps: Droiduin's preinstalled system packages are no app of theirs.
    let packages = packages::read(&Prefix::from_env()?.packages_list())?;
    for p in packages
        .iter()
        .filter(|p| !prefix::preinstalled::is(&p.name, p.installer.as_deref()))
    {
        println!(
            "{}\t{} ({})\t{}",
            p.name, p.version_name, p.version_code, p.label
        );
    }
    Ok(())
}

/// Extracts `lib/<ABI>/*.so` ([`crate::device::ABI`]) of the APK and its installed splits
/// ([`crate::apk_set::app_apks`]: an ABI split carries them) to `app_dir/lib/<isa>/`
/// ([`crate::device::ISA`], `prefix::native_code`) unless they are current (`lib/.stamp`, of
/// their APKs, names, sizes and CRCs; a later APK's library replaces an earlier one's of the
/// same name). [`link_lib_dir`] links the data dir to them. What an earlier version extracted
/// straight into `lib/` moves into place first (`prefix::native_code::migrate_flat`), its
/// stamp still current; if that fails, the libraries are extracted again.
///
/// With ARM translation usable (`crate::arm64_bridge`) and `arm64-v8a` libraries this
/// device's set lacks, [`crate::native_libs::plan`] decides: the arm64 libraries instead, or
/// this device's with the missing arm64 ones; either way the arm64 ones go to `lib/arm64/`.
/// The stamp's first line then says which, and its lines list the arm64 libraries too
/// (`arm64-v8a/<file>`).
///
/// An app with a phone profile (`phone`) runs as on that arm64 phone: when its arm64 set has
/// every library this device's set has (or it has none at all), it gets the arm64 ones alone,
/// and the stamp marks the choice ([`PHONE_STAMP`]) so that dropping the profile undoes it.
pub(crate) fn extract_native_libs(apk: &Path, app_dir: &Path, phone: bool) -> Result<()> {
    extract_libs(apk, app_dir, phone, &|| {
        crate::arm64_bridge::installed().is_some()
    })
}

/// [`extract_native_libs`], told whether ARM translation is usable.
fn extract_libs(
    apk: &Path,
    app_dir: &Path,
    phone: bool,
    translation: &dyn Fn() -> bool,
) -> Result<()> {
    use crate::arm64_bridge::{self as bridge, HYBRID_STAMP, ISA as ARM64_ISA, STAMP};
    use crate::native_libs::Plan;
    use std::collections::BTreeSet;
    let dir = app_dir.join(native_code::LIB_ROOT);
    if let Err(e) = native_code::migrate_flat(app_dir, crate::device::ISA) {
        eprintln!("W/droiduin: native libraries not moved, extracting them again: {e}");
        remove_dir(&dir)?;
    }
    let apks = app_apks(apk)?;
    let mut zips = Vec::with_capacity(apks.len());
    // Every library of every APK first: which ABI's are taken depends on all of them.
    let mut found = Vec::new();
    for path in &apks {
        let zip = crate::apk_set::zip(path)?;
        // From the central directory's names first: an entry's size and CRC come with a
        // read of its local header, which only the libraries need.
        let mut libs = Vec::new();
        for (i, name) in zip.file_names().enumerate() {
            let name = name?;
            if let Some((abi, file)) = name.strip_prefix("lib/").and_then(|n| n.split_once('/'))
                && file.ends_with(".so")
                && !file.contains('/')
            {
                libs.push((i, abi.to_owned(), file.to_owned()));
            }
        }
        found.push(libs);
        zips.push(zip);
    }
    let names = |abi: &str| -> BTreeSet<String> {
        let libs = found.iter().flatten().filter(|(_, a, _)| a == abi);
        libs.map(|(_, _, f)| f.clone()).collect()
    };
    let (ours, arm) = (names(crate::device::ABI), names(bridge::ABI));
    // Without a phone profile, the arm64 libraries matter only when this device's set lacks
    // some of them, and the bridge only then: an app complete for this device reads nothing
    // more.
    let foreign = crate::device::ABI != bridge::ABI;
    let lacking = foreign && !arm.is_subset(&ours);
    let ready = (lacking || phone && foreign) && translation();
    let as_phone = phone && ready && ours.is_subset(&arm);
    let usable = as_phone || lacking && ready;
    if phone && foreign && !as_phone {
        keeps_device_abi(app_dir, ready, ours.difference(&arm));
    }
    // What the choice is made from: this device's libraries, and the arm64 ones when they
    // count. (APK, zip index, file, arm64)
    let mut inputs = Vec::new();
    let mut stamp = String::from(if as_phone { PHONE_STAMP } else { "" });
    for (a, libs) in found.iter().enumerate() {
        if a > 0 {
            let name = apks[a].file_name().unwrap_or_default();
            stamp += &format!("[{}]\n", name.display());
        }
        for (i, abi, file) in libs {
            let is_arm = usable && abi == bridge::ABI;
            if abi != crate::device::ABI && !is_arm {
                continue;
            }
            let entry = zips[a].by_index_raw(*i)?;
            let dir = if is_arm { "arm64-v8a/" } else { "" };
            stamp += &format!(
                "{dir}{file} size={} crc32={:08x}\n",
                entry.size(),
                entry.crc32()
            );
            inputs.push((a, *i, file.clone(), is_arm));
        }
    }
    if ours.is_empty() && !usable && found.iter().any(|libs| !libs.is_empty()) {
        eprintln!(
            "W/droiduin: {}: native libraries for other ABIs only (no {})",
            apk.display(),
            crate::device::ABI
        );
    }
    let stamp_path = app_dir.join(native_code::STAMP);
    let old = fs::read_to_string(&stamp_path).ok();
    // The old stamp's first line, when it says the bridge is used, and the rest.
    let (old_plan, old_inputs) = match old.as_deref() {
        Some(s) if s.starts_with("abi ") => s
            .split_once('\n')
            .map_or((Some(s), ""), |(p, r)| (Some(p), r)),
        Some(s) => (None, s),
        None => (None, ""),
    };
    if old.is_some() && old_inputs == stamp && old_plan.is_some() == usable {
        return Ok(());
    }
    // Installed to use the bridge, which is gone, and incomplete without it: its libraries
    // stay for when it is back, and the app doesn't start without them.
    if old_plan.is_some() && lacking && !translation() {
        return Err(bridge::UNAVAILABLE.into());
    }
    let plan = match usable {
        _ if as_phone => Plan::Bridged,
        false => Plan::Native,
        true => crate::native_libs::plan(&ours, &arm, &mut |abi, file| {
            crate::native_libs::read_library(&apks, abi, file)
        })?,
    };
    // (APK, zip index, path under lib/)
    let taken: Vec<(usize, usize, PathBuf)> = (inputs.into_iter())
        .filter_map(|(a, i, file, is_arm)| match (&plan, is_arm) {
            (Plan::Native | Plan::Hybrid(_), false) => {
                Some((a, i, Path::new(crate::device::ISA).join(file)))
            }
            (Plan::Bridged, true) => Some((a, i, Path::new(ARM64_ISA).join(file))),
            (Plan::Hybrid(arm), true) if arm.contains(&file) => {
                Some((a, i, Path::new(ARM64_ISA).join(file)))
            }
            _ => None,
        })
        .collect();
    let stamp = match plan {
        Plan::Native => stamp,
        Plan::Bridged => STAMP.to_owned() + &stamp,
        Plan::Hybrid(_) => HYBRID_STAMP.to_owned() + &stamp,
    };
    remove_dir(&dir)?;
    if as_phone {
        // Stamped even without native code: its `nativeLibraryDir` is the phone's.
        fs::create_dir_all(dir.join(ARM64_ISA))?;
    } else if taken.is_empty() {
        return Ok(());
    }
    let mut total = 0;
    for &(a, i, _) in &taken {
        total += zips[a].by_index_raw(i)?.size();
    }
    check_space(app_dir, total)?;
    for (a, i, file) in taken {
        let to = dir.join(&file);
        if let Some(parent) = to.parent() {
            fs::create_dir_all(parent)?;
        }
        let tmp = to.with_extension("so.tmp");
        // 0755 as on Android: apps check `canExecute()` on helper binaries shipped as lib*.so.
        let mut out = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o755)
            .open(&tmp)?;
        copy_entry(&mut zips[a].by_index(i)?, &mut out)?;
        fs::rename(&tmp, &to)?;
    }
    fs::write(&stamp_path, stamp)?;
    Ok(())
}

/// The stamp line of libraries chosen for a phone profile ([`extract_native_libs`]).
const PHONE_STAMP: &str = "phone\n";

/// Says why the app in `app_dir`, which has a phone profile, still runs as this device's ABI:
/// ARM translation is not usable (`!ready`), or its arm64 set lacks `lacking`.
fn keeps_device_abi<'a>(app_dir: &Path, ready: bool, lacking: impl Iterator<Item = &'a String>) {
    let package = app_dir.file_name().unwrap_or_default().display();
    let abi = crate::device::ABI;
    let why = if ready {
        let lacking: Vec<&str> = lacking.map(String::as_str).collect();
        format!(
            "this install has no arm64-v8a build of {}: install the app's arm64-v8a or \
             universal build",
            lacking.join(", ")
        )
    } else {
        "turn on ARM translation (Hub: Advanced → Experimental → ARM translation)".into()
    };
    eprintln!("W/droiduin: {package} runs as {abi}, not as its phone profile's arm64: {why}");
}

/// Moves the native libraries an earlier version extracted straight into the `lib/` of the
/// installed `package` into Android's layout (`prefix::native_code::migrate_flat`) and links
/// its data dir to them, at `setup`: other apps load a package's libraries from its
/// `nativeLibraryDir` before it runs again. A running app's libraries move at its next run
/// ([`extract_native_libs`]), which also extracts them again if this fails.
pub(crate) fn migrate_native_libs(prefix: &Prefix, package: &str) {
    if prefix.running(package) {
        return;
    }
    let app_dir = prefix.app_dir(package);
    let moved = || -> Result<()> {
        if native_code::migrate_flat(&app_dir, crate::device::ISA)? {
            link_lib_dir(&app_dir, &prefix.data_dir(package))?;
        }
        Ok(())
    };
    if let Err(e) = moved() {
        eprintln!("W/droiduin: the native libraries of {package} were not moved: {e}");
    }
}

/// The app's `nativeLibraryDir`: the dir in its `lib/` of the libraries its processes load,
/// `arm64` when the arm64 bridge runs all its native code, else this device's
/// (`prefix::native_code`). It may not exist (no native code).
pub(crate) fn native_library_dir(app_dir: &Path) -> PathBuf {
    let isa = NativeCode::installed(app_dir).instruction_set(crate::device::ISA);
    app_dir.join(native_code::LIB_ROOT).join(isa)
}

/// Makes `data_dir/lib` a symlink to the app's [`native_library_dir`], unless something else
/// is there already, as installd links it to the `nativeLibraryDir` (Android makes it only
/// for 32-bit apps, `AppDataHelper`; this keeps it for apps that name it). The link is
/// relative (`../../app/<pkg>/lib/x86_64`), so it leads to the same dir on the host and at
/// the app's Android paths (`/data/user/0/<pkg>/lib`, `crate::sandbox::paths`). A link into
/// the app's `lib/` elsewhere (absolute, or to `lib/` itself, as earlier versions made, or to
/// another instruction set's dir) is replaced.
pub(crate) fn link_lib_dir(app_dir: &Path, data_dir: &Path) -> Result<()> {
    let link = data_dir.join("lib");
    let lib = native_library_dir(app_dir);
    if !lib.is_dir() {
        return Ok(());
    }
    let root = app_dir.join(native_code::LIB_ROOT);
    let target = relative_to(data_dir, &lib);
    match fs::read_link(&link) {
        Ok(old) if old == target => {}
        Ok(old) if old.starts_with(&root) || old.starts_with(relative_to(data_dir, &root)) => {
            let tmp = data_dir.join(".lib.new");
            let _ = fs::remove_file(&tmp);
            std::os::unix::fs::symlink(&target, &tmp)?;
            fs::rename(&tmp, &link)?;
        }
        Ok(_) => {}
        Err(_) if fs::symlink_metadata(&link).is_ok() => {}
        Err(_) => {
            fs::create_dir_all(data_dir)?;
            std::os::unix::fs::symlink(&target, &link)?;
        }
    }
    Ok(())
}

/// `to` relative to directory `from`, both absolute, through their deepest common ancestor
/// below `/`; `to` itself when they share none.
fn relative_to(from: &Path, to: &Path) -> PathBuf {
    let Some(common) = from
        .ancestors()
        .find(|a| a.parent().is_some() && to.starts_with(a))
    else {
        return to.to_owned();
    };
    let ups = from.components().count() - common.components().count();
    let mut rel: PathBuf = std::iter::repeat_n("..", ups).collect();
    rel.push(to.strip_prefix(common).unwrap_or(to));
    rel
}

fn remove_dir(dir: &Path) -> Result<()> {
    match prefix::remove_dir_all(dir) {
        Err(e) if e.kind() != std::io::ErrorKind::NotFound => {
            Err(format!("{}: {e}", dir.display()).into())
        }
        _ => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn a_phone_profile_takes_the_arm64_libraries() {
        use native_code::{BRIDGED_STAMP, NativeCode};
        let root =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/phone-libs");
        let _ = fs::remove_dir_all(&root);
        let app = |name: &str, libs: &[&str]| {
            let dir = root.join(name);
            fs::create_dir_all(&dir).unwrap();
            let apk = fs::File::create(dir.join("base.apk")).unwrap();
            let mut zip = zip::ZipWriter::new(apk);
            let options = zip::write::SimpleFileOptions::default();
            zip.start_file("classes.dex", options).unwrap();
            for lib in libs {
                zip.start_file(format!("lib/{lib}"), options).unwrap();
                std::io::Write::write_all(&mut zip, lib.as_bytes()).unwrap();
            }
            zip.finish().unwrap();
            dir
        };
        let run = |dir: &Path, phone: bool, translation: bool| {
            extract_libs(&dir.join("base.apk"), dir, phone, &|| translation).unwrap();
            let stamp = fs::read_to_string(dir.join(native_code::STAMP)).unwrap_or_default();
            (NativeCode::installed(dir), stamp)
        };
        let has = |dir: &Path, lib: &str| dir.join("lib").join(lib).exists();
        let phone_stamp = format!("{BRIDGED_STAMP}{PHONE_STAMP}");

        // Built for both: the phone's alone, and back without the profile.
        let both = app("both", &["x86_64/liba.so", "arm64-v8a/liba.so"]);
        let (code, stamp) = run(&both, true, true);
        assert_eq!(code, NativeCode::Bridged);
        assert!(stamp.starts_with(&phone_stamp), "{stamp}");
        assert!(has(&both, "arm64/liba.so") && !has(&both, "x86_64"));
        let (code, stamp) = run(&both, false, true);
        assert_eq!(code, NativeCode::Native);
        assert!(!stamp.contains(PHONE_STAMP), "{stamp}");
        assert!(has(&both, "x86_64/liba.so") && !has(&both, "arm64"));

        // No native code: still the phone's library directory.
        let java = app("java", &[]);
        assert_eq!(run(&java, true, true), (NativeCode::Bridged, phone_stamp));
        assert!(has(&java, "arm64"));
        assert_eq!(run(&java, false, true), (NativeCode::None, String::new()));
        assert!(!has(&java, "arm64"));

        // A library without an arm64 build, or no translation: this device's stay.
        let short = app(
            "short",
            &["x86_64/liba.so", "x86_64/libb.so", "arm64-v8a/liba.so"],
        );
        assert_eq!(run(&short, true, true).0, NativeCode::Native);
        assert!(has(&short, "x86_64/libb.so") && !has(&short, "arm64"));
        let off = app("off", &["x86_64/liba.so", "arm64-v8a/liba.so"]);
        assert_eq!(run(&off, true, false).0, NativeCode::Native);
        assert!(has(&off, "x86_64/liba.so") && !has(&off, "arm64"));
    }

    #[test]
    fn lib_links_are_relative() {
        let rel = |a: &str, b: &str| relative_to(Path::new(a), Path::new(b));
        assert_eq!(
            rel("/p/data/data/a.b", "/p/data/app/a.b/lib"),
            Path::new("../../app/a.b/lib")
        );
        assert_eq!(rel("/x/y", "/z/lib"), Path::new("/z/lib"));
    }

    #[test]
    fn the_data_dirs_lib_link_leads_to_the_native_library_dir() {
        let root =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/lib-link");
        let _ = fs::remove_dir_all(&root);
        let (app, data) = (root.join("data/app/a.b"), root.join("data/data/a.b"));
        let isa = crate::device::ISA;
        fs::create_dir_all(app.join("lib").join(isa)).unwrap();
        fs::create_dir_all(&data).unwrap();
        let want = PathBuf::from(format!("../../app/a.b/lib/{isa}"));
        // What earlier versions made: to `lib/` itself, relative or absolute.
        for old in [PathBuf::from("../../app/a.b/lib"), app.join("lib")] {
            let _ = fs::remove_file(data.join("lib"));
            std::os::unix::fs::symlink(&old, data.join("lib")).unwrap();
            link_lib_dir(&app, &data).unwrap();
            assert_eq!(fs::read_link(data.join("lib")).unwrap(), want);
        }
        // A link of the app's own elsewhere stays.
        fs::remove_file(data.join("lib")).unwrap();
        std::os::unix::fs::symlink("/elsewhere", data.join("lib")).unwrap();
        link_lib_dir(&app, &data).unwrap();
        assert_eq!(
            fs::read_link(data.join("lib")).unwrap(),
            Path::new("/elsewhere")
        );
        // A bridged app's leads to `arm64/`.
        fs::write(app.join(native_code::STAMP), native_code::BRIDGED_STAMP).unwrap();
        fs::create_dir_all(app.join("lib/arm64")).unwrap();
        fs::remove_file(data.join("lib")).unwrap();
        link_lib_dir(&app, &data).unwrap();
        let arm = Path::new("../../app/a.b/lib/arm64");
        assert_eq!(fs::read_link(data.join("lib")).unwrap(), arm);
        assert_eq!(native_library_dir(&app), app.join("lib/arm64"));
    }
}
