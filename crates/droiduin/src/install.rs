//! `droiduin install|uninstall|list|clear-data`: installed apps in the prefix and on the desktop.
//!
//! Installing copies the APK to `data/app/<pkg>/base.apk`, translates it there (in the one
//! JVM of the process, which then also renders the icons through the framework), creates
//! `data/data/<pkg>/`, records the package in `data/system/packages.list`, and writes the
//! desktop entry and icons (see `desktop`). The APK's native libraries for our ABI are
//! extracted to `data/app/<pkg>/lib/`, which `data/data/<pkg>/lib` links to (as on Android,
//! where it is the app's `nativeLibraryDir`); APKs with native libraries for other ABIs only
//! are refused, as Android refuses them (`INSTALL_FAILED_NO_MATCHING_ABIS`). Installing a
//! package again upgrades it in place: its data dir is kept, and the translation and AOT
//! cache are redone if the dex changed.
//! The APK's signer certificates go to `data/app/<pkg>/signatures` ([`crate::signers::store_signers`]), where
//! the framework's PackageManager reads them; signatures are parsed, never verified. The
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
//! host) records the installing app in the package's `packages.list` line, which lets that app
//! see the package (package visibility, see `crate::visibility`), and refuses to replace an
//! installed package signed by someone else, as Android does. Installing again without it
//! keeps the recorded installer. (Older versions wrote it to `data/app/<pkg>/installer`;
//! [`migrate_installer_files`] moves those into `packages.list`.) microG's package names
//! install only with `--installer droiduin-component` (the hub's Components page) and
//! microG's signing certificate ([`crate::signers::check_reserved`]).
//!
//! An installed package's app dir is bound into the sandbox of every running app that sees it
//! ([`show_to_running_apps`]): a sandbox gets the app dirs of the packages it sees at launch,
//! and a long-running app (microG) reads a caller's signers from its APK.
//!
//! `droiduin desktop-entry <pkg>` (internal: the framework runs it when the app's dynamic
//! shortcuts change) rewrites an installed app's desktop entry, if it has one, and the
//! entries of its pinned shortcuts (`crate::pinned_shortcuts`).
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

use apk::{ResourceTable, Typed};
use jni::{
    JNIEnv,
    objects::{JObject, JObjectArray, JString, JValue},
    sys::jsize,
};
use prefix::{
    Prefix,
    packages::{self, Package},
};

use crate::{
    Result, USAGE,
    apk_set::{ApkSet, SPLIT_PREFIX, app_apks, check_space, copy_entry, read_entry},
    bundle::{self, Bundle},
    desktop,
    jvm::JvmClassInfo,
    manifest::{self, Manifest},
    natives,
    run::{VmArgs, app_vm},
    shortcuts,
    signers::{check_reserved, check_same_signers, store_signers},
    translate::AppJar,
};

const ICON_CLASS: &str = "droiduin/app/AppIcon";
/// The framework dir `run` uses, for the installs its app makes ([`install_for`]); set by
/// `run` for its processes (the sandbox host among them), never by the app.
pub(crate) const FRAMEWORK_ENV: &str = "DROIDUIN_FRAMEWORK";
const REQUEST_INSTALL_PACKAGES: &str = "android.permission.REQUEST_INSTALL_PACKAGES";

pub fn install(args: &[String]) -> Result<()> {
    let (installer, args) = match args {
        [flag, pkg, rest @ ..] if flag == "--installer" => (Some(pkg.as_str()), rest),
        _ => (None, args),
    };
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
    let set = ApkSet::read(&prefix, bundle.as_ref().map_or(rest, |b| &b.apks))?;
    check_abis(&set)?;
    let manifest = &set.manifest;
    let package = &manifest.package;
    let libraries = manifest.library_jars(&framework)?;

    check_reserved(package, installer, &set.base)?;
    crate::components::check_authorities(&prefix, package, installer, &set.base)?;
    let app_dir = prefix.app_dir(package);
    if installer.is_some() {
        check_same_signers(&set.base, &app_dir)?;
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
    let data_dir = prefix.data_dir(package);
    fs::create_dir_all(&data_dir)?;
    link_lib_dir(&app_dir.join("lib"), &data_dir)?;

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
    show_to_running_apps(&prefix, package);
    // After the install is in place: the sites get a few seconds; checks still out are
    // retried later.
    crate::app_links::verify_installed(package, &app_dir)?;
    let permissions = settings::permissions_path(&prefix.root);
    if first {
        // Nothing an earlier install left (say, of a version that kept it on uninstall).
        settings::forget_app(&permissions, package)?;
    }
    settings::update_permissions(&permissions, |p| {
        p.apps.entry(package.clone()).or_default().declared =
            settings::Group::declared_by(manifest.permissions.iter().map(String::as_str));
    })?;
    let splits: Vec<&str> = set.splits.iter().map(|(name, _)| name.as_str()).collect();
    let splits = match splits.is_empty() {
        true => String::new(),
        false => format!(", splits: {}", splits.join(" ")),
    };
    println!(
        "Installed {package} {} ({label}), icon: {icon_source}{splits}",
        manifest.version_name
    );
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

/// Binds installed `package`'s app dir into the sandbox of each running app that sees it
/// (again where it was: the bind is replaced; nothing for apps not running or not sandboxed). An app that doesn't get it sees the
/// package without its APK's contents (signers, resources) until its next launch.
fn show_to_running_apps(prefix: &Prefix, package: &str) {
    let installed = match packages::read(&prefix.packages_list()) {
        Ok(installed) => installed,
        Err(e) => {
            eprintln!("W/droiduin: {package} not shown to running apps: {e}");
            return;
        }
    };
    for viewer in installed.iter().filter(|p| p.name != package) {
        let sees = crate::visibility::visible(prefix, &viewer.name)
            .is_ok_and(|seen| seen.iter().any(|p| p.name == package));
        if !sees {
            continue;
        }
        if let Err(e) = crate::sandbox::attach_package(&prefix.root, &viewer.name, package) {
            eprintln!("W/droiduin: {package} not shown to {}: {e}", viewer.name);
        }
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
        handlers: &manifest.handlers,
        actions: &actions,
    }
    .format())
}

/// `droiduin desktop-entry <pkg>`: rewrites the desktop entry of an installed app that has
/// one (its shortcuts changed); nothing for apps run from an APK or without an entry.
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
    let (Some(installed), true) = (installed, path.is_file()) else {
        return Ok(());
    };
    let base = PathBuf::from(&installed.apk);
    let manifest = Manifest::read(&base)?;
    let text = entry_text(&prefix, &data_home, &manifest, &installed.label, &base)?;
    if fs::read_to_string(&path).ok().as_deref() != Some(text.as_str()) {
        desktop::write_entry(&path, &text)?;
    }
    crate::pinned_shortcuts::sync(&data_home, package, &prefix.data_dir(package))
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
    extract_native_libs(&base, app_dir)?;
    crate::app_locales::record(&base, manifest, app_dir)?;

    let class_path = crate::run::class_path(framework, libraries);
    let vm = app_vm(
        framework,
        &class_path,
        vm_args.lib.as_deref(),
        vm_args.opts.clone(),
    )?;
    jar.update(&JvmClassInfo::with_vm(&vm, &class_path))?;

    let data_home = desktop::data_home()?;
    // A package that is not an app gets no icons: only its label is resolved.
    let sizes: &[u32] = match manifest.activity {
        Some(_) => &desktop::ICON_SIZES,
        None => &[],
    };
    let icons: Vec<PathBuf> = sizes
        .iter()
        .map(|&s| desktop::icon_path(&data_home, package, s))
        .collect();
    for icon in &icons {
        fs::create_dir_all(icon.parent().unwrap())?;
    }
    let legacy = legacy_icon(&base, &[manifest.icon, manifest.round_icon])
        .unwrap_or_else(|e| {
            eprintln!("droiduin: {}: no legacy icon: {e}", base.display());
            None
        })
        .unwrap_or_default();
    let mut env = vm.get_env()?;
    let looks = Icon {
        package,
        label: &manifest.label,
        icon: manifest.icon,
        round_icon: manifest.round_icon,
    };
    let done = export_icons(&mut env, &looks, &base, &legacy, sizes, &icons)?;
    export_shortcut_icons(&mut env, manifest, &base, &data_home);
    Ok(done)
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

/// Renders the icons of the static shortcuts like app icons (see [`shortcuts::icon_name`]),
/// into the app icons' directories. A shortcut whose icon fails keeps its action, without an icon.
fn export_shortcut_icons(env: &mut JNIEnv, manifest: &Manifest, apk: &Path, data_home: &Path) {
    let found = shortcuts::static_shortcuts(apk, manifest).unwrap_or_else(|e| {
        eprintln!("W/droiduin: {}: no shortcuts: {e}", manifest.package);
        Vec::new()
    });
    for s in found.iter().filter(|s| s.icon != 0) {
        let name = shortcuts::icon_name(&manifest.package, &s.id);
        let paths: Vec<PathBuf> = desktop::ICON_SIZES
            .iter()
            .map(|&size| desktop::named_icon_path(data_home, &name, size))
            .collect();
        let looks = Icon {
            package: &manifest.package,
            label: &s.label,
            icon: s.icon,
            round_icon: 0,
        };
        if let Err(e) = export_icons(env, &looks, apk, &[], &desktop::ICON_SIZES, &paths) {
            eprintln!("W/droiduin: shortcut {}: no icon: {e}", s.id);
        }
    }
}

/// What `AppIcon.export` draws: an app's launcher icon or a shortcut's icon.
struct Icon<'a> {
    package: &'a str,
    /// As `Launcher` takes labels: `@0x<id>`, else literal text.
    label: &'a str,
    icon: u32,
    round_icon: u32,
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
pub(crate) fn install_for(installer: &str, apks: &[PathBuf]) -> Result<String> {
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
    if package == installer {
        return Err("an app can't replace itself this way".into());
    }
    let apks: Vec<String> = apks.iter().map(|a| a.display().to_string()).collect();
    let mut args = vec!["install", "--installer", installer];
    let framework = env::var(FRAMEWORK_ENV).unwrap_or_default();
    if !framework.is_empty() {
        args.extend(["--framework", &framework]);
    }
    args.extend(apks.iter().map(String::as_str));
    cli(&args)?;
    Ok(package)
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

/// Runs this binary with `args`; on failure, its last output line is the error.
pub(crate) fn cli(args: &[&str]) -> Result<()> {
    let out = std::process::Command::new(crate::self_exe()?)
        .args(args)
        .stdin(std::process::Stdio::null())
        .output()?;
    if out.status.success() {
        return Ok(());
    }
    let text = String::from_utf8_lossy(&out.stderr);
    let last = text
        .lines()
        .rev()
        .find(|l| !l.trim().is_empty())
        .unwrap_or("");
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
    prefix.clear_data(package)?;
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
    for p in packages::read(&Prefix::from_env()?.packages_list())? {
        println!(
            "{}\t{} ({})\t{}",
            p.name, p.version_name, p.version_code, p.label
        );
    }
    Ok(())
}

/// Refuses `set` when the APKs the app would have (with the installed splits it keeps) carry
/// native libraries, none of them for this device's ABI ([`crate::device::ABI`]), as Android
/// refuses them with `INSTALL_FAILED_NO_MATCHING_ABIS` (`NativeLibraryHelper.findSupportedAbi`
/// over the base and its splits): the app would fail loading them.
pub(crate) fn check_abis(set: &ApkSet) -> Result<()> {
    let mut apks: Vec<PathBuf> = vec![set.base.clone()];
    apks.extend(set.splits.iter().map(|(_, apk)| apk.clone()));
    if set.keep_other_splits {
        let new: Vec<String> = set
            .splits
            .iter()
            .map(|(name, _)| format!("{SPLIT_PREFIX}{name}.apk"))
            .collect();
        apks.extend(app_apks(&set.base)?.into_iter().skip(1).filter(|a| {
            !new.iter()
                .any(|n| a.file_name().is_some_and(|f| f == n.as_str()))
        }));
    }
    let mut abis = Vec::new();
    for apk in &apks {
        let zip = crate::apk_set::zip(apk)?;
        abis.extend(native_abis(zip.file_names().flatten()));
    }
    abis.sort_unstable();
    abis.dedup();
    match abis.is_empty() || abis.iter().any(|a| a == crate::device::ABI) {
        true => Ok(()),
        false => Err(no_matching_abis(&abis).into()),
    }
}

/// The ABIs `names` (an APK's entries) have native libraries for: `lib/<abi>/lib<name>.so`,
/// as Android's `NativeLibrariesIterator` counts them.
fn native_abis(names: impl IntoIterator<Item = impl AsRef<str>>) -> Vec<String> {
    names
        .into_iter()
        .filter_map(|n| {
            let (abi, file) = n.as_ref().strip_prefix("lib/")?.split_once('/')?;
            (!abi.is_empty()
                && file.starts_with("lib")
                && file.ends_with(".so")
                && !file.contains('/'))
            .then(|| abi.to_owned())
        })
        .collect()
}

/// Why an app with native code for `abis` only is refused (Android's
/// `INSTALL_FAILED_NO_MATCHING_ABIS`, which a `PackageInstaller` session reports).
pub(crate) fn no_matching_abis(abis: &[impl AsRef<str>]) -> String {
    let abis: Vec<&str> = abis.iter().map(AsRef::as_ref).collect();
    let abi = crate::device::ABI;
    format!(
        "native code for {} only, not {abi} (this device's ABI): look for an {abi} or \
         universal download",
        abis.join(", ")
    )
}

/// Extracts `lib/<ABI>/*.so` ([`crate::device::ABI`]) of the APK and its installed splits
/// ([`crate::apk_set::app_apks`]: an ABI split carries them) to `app_dir/lib/` unless they are current (a `.stamp` of their APKs,
/// names, sizes and CRCs; a later APK's library replaces an earlier one's of the same name).
/// [`link_lib_dir`] links the data dir to them.
pub(crate) fn extract_native_libs(apk: &Path, app_dir: &Path) -> Result<()> {
    let apks = app_apks(apk)?;
    let mut zips = Vec::with_capacity(apks.len());
    let mut stamp = String::new();
    let mut names = Vec::new();
    let mut other_abis = false;
    let lib_dir = format!("lib/{}/", crate::device::ABI);
    for (a, path) in apks.iter().enumerate() {
        let mut zip = crate::apk_set::zip(path)?;
        if a > 0 {
            stamp += &format!("[{}]\n", path.file_name().unwrap_or_default().display());
        }
        // From the central directory's names first: an entry's size and CRC come with a
        // read of its local header, which only the libraries need.
        let mut libs = Vec::new();
        for (i, name) in zip.file_names().enumerate() {
            let name = name?;
            if let Some(file) = name.strip_prefix(&lib_dir) {
                if file.ends_with(".so") && !file.contains('/') {
                    libs.push((i, file.to_owned()));
                }
            } else if name.starts_with("lib/") && name.ends_with(".so") {
                other_abis = true;
            }
        }
        for (i, file) in libs {
            let entry = zip.by_index_raw(i)?;
            stamp += &format!("{file} size={} crc32={:08x}\n", entry.size(), entry.crc32());
            names.push((a, i, file));
        }
        zips.push(zip);
    }
    if names.is_empty() && other_abis {
        eprintln!(
            "W/droiduin: {}: native libraries for other ABIs only (no {})",
            apk.display(),
            crate::device::ABI
        );
    }
    let dir = app_dir.join("lib");
    let stamp_path = dir.join(".stamp");
    if fs::read_to_string(&stamp_path).is_ok_and(|s| s == stamp) {
        return Ok(());
    }
    remove_dir(&dir)?;
    if names.is_empty() {
        return Ok(());
    }
    let mut total = 0;
    for &(a, i, _) in &names {
        total += zips[a].by_index_raw(i)?.size();
    }
    check_space(app_dir, total)?;
    fs::create_dir_all(&dir)?;
    for (a, i, file) in names {
        let tmp = dir.join(format!("{file}.tmp"));
        // 0755 as on Android: apps check `canExecute()` on helper binaries shipped as lib*.so.
        let mut out = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o755)
            .open(&tmp)?;
        copy_entry(&mut zips[a].by_index(i)?, &mut out)?;
        fs::rename(&tmp, dir.join(&file))?;
    }
    fs::write(&stamp_path, stamp)?;
    Ok(())
}

/// Makes `data_dir/lib` a symlink to `lib`, unless something else is there already. The link
/// is relative (`../../app/<pkg>/lib`), so it leads to the same dir on the host and at the
/// app's Android paths (`/data/user/0/<pkg>/lib`, `crate::sandbox::paths`); an absolute link
/// to `lib`, as earlier versions made, is replaced.
pub(crate) fn link_lib_dir(lib: &Path, data_dir: &Path) -> Result<()> {
    let link = data_dir.join("lib");
    if !lib.is_dir() {
        return Ok(());
    }
    let target = relative_to(data_dir, lib);
    match fs::read_link(&link) {
        Ok(old) if old == target => {}
        Ok(old) if old == lib => {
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
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() != std::io::ErrorKind::NotFound => {
            Err(format!("{}: {e}", dir.display()).into())
        }
        _ => Ok(()),
    }
}

/// Calls `droiduin.app.AppIcon.export`, which writes the icon PNGs to `icons` (one per
/// `sizes` entry; none only resolves the label). Returns the resolved label and which icon
/// it drew.
fn export_icons(
    env: &mut JNIEnv,
    looks: &Icon,
    apk: &Path,
    legacy: &[u8],
    sizes: &[u32],
    icons: &[PathBuf],
) -> Result<(String, String)> {
    let result = (|| -> jni::errors::Result<(String, String)> {
        natives::register(env)?;
        let package = JObject::from(env.new_string(looks.package)?);
        let apk = JObject::from(env.new_string(apk.display().to_string())?);
        let label = JObject::from(env.new_string(looks.label)?);
        let legacy = JObject::from(env.byte_array_from_slice(legacy)?);
        let sizes_vec: Vec<i32> = sizes.iter().map(|&s| s as i32).collect();
        let sizes = env.new_int_array(icons.len() as jsize)?;
        env.set_int_array_region(&sizes, 0, &sizes_vec)?;
        let paths =
            env.new_object_array(icons.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, path) in icons.iter().enumerate() {
            let s = env.new_string(path.display().to_string())?;
            env.set_object_array_element(&paths, i as jsize, s)?;
        }
        let out = env
            .call_static_method(
                ICON_CLASS,
                "export",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;II[B[I[Ljava/lang/String;)\
                 [Ljava/lang/String;",
                &[
                    JValue::Object(&package),
                    JValue::Object(&apk),
                    JValue::Object(&label),
                    JValue::Int(looks.icon as i32),
                    JValue::Int(looks.round_icon as i32),
                    JValue::Object(&legacy),
                    JValue::Object(&sizes),
                    JValue::Object(&paths),
                ],
            )?
            .l()?;
        let out = JObjectArray::from(out);
        let mut get = |i| -> jni::errors::Result<String> {
            let s = JString::from(env.get_object_array_element(&out, i)?);
            Ok(env.get_string(&s)?.into())
        };
        Ok((get(0)?, get(1)?))
    })();
    if env.exception_check()? {
        env.exception_describe()?;
        return Err("rendering the icons failed".into());
    }
    Ok(result?)
}

/// The highest-density bitmap (PNG, WebP or JPEG) variant of the first of `ids` that has one:
/// the pre-adaptive launcher icon, used when the current one cannot be drawn.
pub(crate) fn legacy_icon(apk: &Path, ids: &[u32]) -> Result<Option<Vec<u8>>> {
    let mut zip = crate::apk_set::zip(apk)?;
    let arsc = match zip.by_name("resources.arsc") {
        Ok(mut e) => read_entry(&mut e)?,
        Err(_) => return Ok(None),
    };
    let table = ResourceTable::new(&[&arsc])?;
    for &id in ids.iter().filter(|&&id| id != 0) {
        let mut best: Option<(u32, String)> = None;
        for entry in table.candidates(id) {
            let entry = entry?;
            let Some(value) = entry.value() else { continue };
            if !matches!(value.typed(), Typed::String(_)) {
                continue;
            }
            let Some(file) = entry
                .string(value)?
                .and_then(|s| s.as_str().map(str::to_owned))
            else {
                continue;
            };
            let lower = file.to_ascii_lowercase();
            if ![".png", ".webp", ".jpg", ".jpeg"]
                .iter()
                .any(|ext| lower.ends_with(ext))
            {
                continue;
            }
            // Unset density counts as mdpi; nodpi (0xffff) and anydpi rank lowest.
            let density = match entry.config().density {
                0 => 160,
                0xfffe | 0xffff => 1,
                d => d as u32,
            };
            if best.as_ref().is_none_or(|(d, _)| density > *d) {
                best = Some((density, file));
            }
        }
        if let Some((_, file)) = best {
            return Ok(Some(read_entry(&mut zip.by_name(&file)?)?));
        }
    }
    Ok(None)
}

#[cfg(test)]
mod tests {
    use super::*;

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
    fn native_abis_counts_libraries_only() {
        let names = [
            "lib/arm64-v8a/libmain.so",
            "lib/arm64-v8a/libother.so",
            "lib/armeabi-v7a/libmain.so",
            "lib/x86/readme.txt",
            "lib/x86_64/notalib.so",
            "lib/mips/sub/libdeep.so",
            "lib/libtop.so",
            "assets/lib/x86/libasset.so",
        ];
        assert_eq!(
            native_abis(names),
            ["arm64-v8a", "arm64-v8a", "armeabi-v7a"]
        );
    }

    #[test]
    fn no_matching_abis_names_them() {
        let abi = crate::device::ABI;
        assert_eq!(
            no_matching_abis(&["arm64-v8a", "armeabi-v7a"]),
            format!(
                "native code for arm64-v8a, armeabi-v7a only, not {abi} (this device's ABI): \
                 look for an {abi} or universal download"
            )
        );
    }
}
