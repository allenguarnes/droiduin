//! `droiduin install|uninstall|list|clear-data`: installed apps in the prefix and on the desktop.
//!
//! Installing copies the APK to `data/app/<pkg>/base.apk`, translates it there (in the one
//! JVM of the process, which then also renders the icons through the framework), creates
//! `data/data/<pkg>/`, records the package in `data/system/packages.list`, and writes the
//! desktop entry and icons (see `desktop`). The APK's x86_64 native libraries are extracted
//! to `data/app/<pkg>/lib/`, which `data/data/<pkg>/lib` links to (as on Android, where it
//! is the app's `nativeLibraryDir`). Installing a package again upgrades it in place:
//! its data dir is kept, and the translation and CDS archive are redone if the dex changed.
//! The APK's signer certificates go to `data/app/<pkg>/signatures` ([`store_signers`]), where
//! the framework's PackageManager reads them; signatures are parsed, never verified.
//!
//! An APK without a launcher activity (an app's plugin or a library, such as a manga
//! reader's source extension) is installed the same way but gets no desktop entry or icons.
//! `--installer <pkg>` (internal: an app's `PackageInstaller` session, through the sandbox
//! host) records the installing app in `data/app/<pkg>/installer`, which lets that app see
//! the package (package visibility, see `crate::visibility`), and refuses to replace an
//! installed package signed by someone else, as Android does.
//!
//! `droiduin desktop-entry <pkg>` (internal: the framework runs it when the app's dynamic
//! shortcuts change) rewrites an installed app's desktop entry, if it has one.

use std::{
    env,
    fs::{self, File},
    io::Read,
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
use zip::ZipArchive;

use crate::{
    Result, USAGE, desktop,
    jvm::JvmClassInfo,
    manifest::{self, Manifest},
    natives,
    run::{VmArgs, app_vm},
    shortcuts,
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
    let set = ApkSet::read(&prefix, rest)?;
    let manifest = &set.manifest;
    let package = &manifest.package;

    let app_dir = prefix.app_dir(package);
    if installer.is_some() {
        check_same_signers(&set.base, &app_dir)?;
    }
    // A first install builds the app dir under a temporary name and renames it into place
    // at the end, so a failure (say, a dex that does not translate) leaves nothing behind.
    // An upgrade works in place: its translation and CDS archive may still be current.
    let stage = (!app_dir.exists())
        .then(|| app_dir.with_file_name(format!(".{package}.staging-{}", std::process::id())));
    let work_dir = stage.as_deref().unwrap_or(&app_dir);
    let staged = install_files(&prefix, &framework, &vm_args, &set, work_dir);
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
    if let Some(installer) = installer {
        fs::write(app_dir.join("installer"), installer)?;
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

    packages::update(&prefix.packages_list(), |installed| {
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
        });
        installed.sort_by(|a, b| a.name.cmp(&b.name));
    })?;
    settings::update_permissions(&settings::permissions_path(&prefix.root), |p| {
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
    Ok(())
}

/// The APKs one `install` takes: a base APK and its splits, checked as Android checks a
/// split install (`ApkLiteParseUtils.composePackageLiteFromApks`): one base, the same package
/// and version code throughout, unique split names, the base's signers. With splits alone,
/// the base is the installed one (of the same version code), and its other splits stay
/// (`pm install -p`).
struct ApkSet {
    /// The base APK's manifest.
    manifest: Manifest,
    base: PathBuf,
    /// Split name and APK, sorted by name.
    splits: Vec<(String, PathBuf)>,
    /// Whether the installed splits not in `splits` stay: there was no base.
    keep_other_splits: bool,
}

impl ApkSet {
    fn read(prefix: &Prefix, args: &[String]) -> Result<ApkSet> {
        let mut base = None;
        let mut splits = Vec::new();
        for apk in args {
            let apk = PathBuf::from(apk);
            let manifest = Manifest::read(&apk)?;
            match manifest.split.clone() {
                None if base.is_some() => {
                    return Err(format!("{}: a second base APK", apk.display()).into());
                }
                None => base = Some((manifest, apk)),
                Some(name) => splits.push((name, apk, manifest)),
            }
        }
        let keep_other_splits = base.is_none();
        let (manifest, base) = match base {
            Some(b) => b,
            None => {
                let package = &splits[0].2.package;
                let installed = prefix.app_dir(package).join("base.apk");
                if !manifest::is_valid_package(package) || !installed.is_file() {
                    return Err(format!("no base APK, and {package} is not installed").into());
                }
                (Manifest::read(&installed)?, installed)
            }
        };
        let base_signers = signers_text(&base)?;
        let base_signers = base_signers.as_deref().map(signer_lines);
        splits.sort_by(|a, b| a.0.cmp(&b.0));
        for (i, (name, apk, split)) in splits.iter().enumerate() {
            let at = apk.display();
            if split.package != manifest.package {
                return Err(format!(
                    "{at}: a split of {}, not {}",
                    split.package, manifest.package
                )
                .into());
            }
            if split.version_code != manifest.version_code {
                return Err(format!(
                    "{at}: version code {}, the base has {}",
                    split.version_code, manifest.version_code
                )
                .into());
            }
            // The name becomes the file name `split_<name>.apk`.
            let valid = !name.starts_with('.')
                && name
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b));
            if !valid {
                return Err(format!("{at}: invalid split name {name:?}").into());
            }
            if i > 0 && splits[i - 1].0 == *name {
                return Err(format!("{at}: split {name} given twice").into());
            }
            let signers = signers_text(apk)?;
            if signers.as_deref().map(signer_lines) != base_signers {
                return Err(format!("{at}: signed differently than the base APK").into());
            }
        }
        Ok(ApkSet {
            manifest,
            base,
            splits: splits.into_iter().map(|(n, apk, _)| (n, apk)).collect(),
            keep_other_splits,
        })
    }
}

/// `apk` and, when it is an installed app's `base.apk`, the splits installed beside it
/// (`split_<name>.apk`, by name): the APKs the app's code, resources and native libraries
/// come from.
pub(crate) fn app_apks(apk: &Path) -> Result<Vec<PathBuf>> {
    let mut apks = vec![apk.to_owned()];
    let Some(dir) = apk
        .parent()
        .filter(|_| apk.file_name().is_some_and(|n| n == "base.apk"))
    else {
        return Ok(apks);
    };
    let start = apks.len();
    for entry in fs::read_dir(dir)? {
        let name = entry?.file_name();
        if name
            .to_str()
            .is_some_and(|n| n.starts_with(SPLIT_PREFIX) && n.ends_with(".apk"))
        {
            apks.push(dir.join(name));
        }
    }
    apks[start..].sort();
    Ok(apks)
}

/// Installed splits are `split_<name>.apk` beside `base.apk`, as on Android.
const SPLIT_PREFIX: &str = "split_";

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
    let mut exec = desktop::launcher(&env::current_exe()?)?;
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
    Ok(())
}

/// Fills `app_dir` (the final one, or a staging dir on a first install): `base.apk` and the
/// splits, their translation, the native libraries; then renders the icons. Returns the label
/// and which icon was drawn.
fn install_files(
    prefix: &Prefix,
    framework: &Path,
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
    let mut jar = AppJar::check(&base, app_dir)?;
    if !jar.current {
        let _ = fs::remove_file(app_dir.join("app.jsa"));
        // Runtime-loaded dex was translated against the old app classes (which of them
        // are interfaces): translate it again.
        remove_dir(&prefix.data_dir(package).join("code_cache/dex2class"))?;
    }
    extract_native_libs(&base, app_dir)?;

    let vm = app_vm(framework, vm_args.lib.as_deref(), vm_args.opts.clone())?;
    jar.update(&JvmClassInfo::with_vm(
        &vm,
        &framework.join("framework.jar"),
    ))?;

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
    desktop::uninstall(&desktop::data_home()?, package)?;
    remove_dir(&app_dir)?;
    if !keep_data {
        remove_dir(&prefix.data_dir(package))?;
        // Its shared storage of its own (see `sandbox`), as Android drops it with the app.
        remove_dir(&prefix.root.join("data/media/private").join(package))?;
        settings::forget_app(&settings::permissions_path(&prefix.root), package)?;
    }
    println!("Uninstalled {package}");
    Ok(())
}

/// Installs `apks` (a base APK and its splits, see [`ApkSet`]) for app `installer` (its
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
        || crate::visibility::installer(&prefix, package).as_deref() != Some(installer)
    {
        return Err(format!("{package} was not installed by {installer}").into());
    }
    cli(&["uninstall", package])
}

/// Runs this binary with `args`; on failure, its last output line is the error.
fn cli(args: &[&str]) -> Result<()> {
    let out = std::process::Command::new(env::current_exe()?)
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

/// The ABI directory of the APK's native libraries we can load.
const LIB_DIR: &str = "lib/x86_64/";

/// Extracts `lib/x86_64/*.so` of the APK and its installed splits ([`app_apks`]: an ABI
/// split carries them) to `app_dir/lib/` unless they are current (a `.stamp` of their APKs,
/// names, sizes and CRCs; a later APK's library replaces an earlier one's of the same name).
/// [`link_lib_dir`] links the data dir to them.
pub(crate) fn extract_native_libs(apk: &Path, app_dir: &Path) -> Result<()> {
    let apks = app_apks(apk)?;
    let mut zips = Vec::with_capacity(apks.len());
    let mut stamp = String::new();
    let mut names = Vec::new();
    let mut other_abis = false;
    for (a, path) in apks.iter().enumerate() {
        let mut zip = ZipArchive::new(File::open(path)?)?;
        if a > 0 {
            stamp += &format!("[{}]\n", path.file_name().unwrap_or_default().display());
        }
        for i in 0..zip.len() {
            let entry = zip.by_index_raw(i)?;
            let name = entry.name()?.into_owned();
            if let Some(file) = name.strip_prefix(LIB_DIR) {
                if file.ends_with(".so") && !file.contains('/') {
                    stamp += &format!("{file} size={} crc32={:08x}\n", entry.size(), entry.crc32());
                    names.push((a, i, file.to_owned()));
                }
            } else if name.starts_with("lib/") && name.ends_with(".so") {
                other_abis = true;
            }
        }
        zips.push(zip);
    }
    if names.is_empty() && other_abis {
        eprintln!(
            "W/droiduin: {}: native libraries for other ABIs only (no x86_64)",
            apk.display()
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
        std::io::copy(&mut zips[a].by_index(i)?, &mut out)?;
        fs::rename(&tmp, dir.join(&file))?;
    }
    fs::write(&stamp_path, stamp)?;
    Ok(())
}

/// Writes the signer certificates of `apk` to `app_dir/signatures`, one per line as
/// `<kind> <hex DER>`: a `scheme <n>` line (1, 2 or 3), then `signer` lines (one per signer,
/// its first certificate) and, for a v3 key rotation, `history` lines (original first). A
/// v3.1/v3/v2 signing block wins over v1 (`META-INF/*.RSA|DSA|EC`). Nothing is verified:
/// the installed APK is trusted. An unsigned APK gets no file.
pub(crate) fn store_signers(apk: &Path, app_dir: &Path) -> Result<()> {
    let path = app_dir.join("signatures");
    let Some(out) = signers_text(apk)? else {
        eprintln!("W/droiduin: {}: unsigned APK", apk.display());
        return match fs::remove_file(&path) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(e.into()),
            _ => Ok(()),
        };
    };
    let tmp = app_dir.join("signatures.tmp");
    fs::write(&tmp, out)?;
    fs::rename(&tmp, &path)?;
    Ok(())
}

/// Refuses to replace the package installed in `app_dir` with `apk` when its signer
/// certificates differ (Android's `INSTALL_FAILED_UPDATE_INCOMPATIBLE`): an app installing
/// packages must not take over another app's data with code of its own.
fn check_same_signers(apk: &Path, app_dir: &Path) -> Result<()> {
    let Ok(installed) = fs::read_to_string(app_dir.join("signatures")) else {
        return match app_dir.join("base.apk").exists() {
            true => Err("the installed package is unsigned: it can't be replaced".into()),
            false => Ok(()),
        };
    };
    match signers_text(apk)? {
        Some(new) if signer_lines(&new) == signer_lines(&installed) => Ok(()),
        _ => Err("signatures do not match the installed package (update incompatible)".into()),
    }
}

/// The `signer` lines of a [`store_signers`] text: the signer set, without the scheme.
fn signer_lines(text: &str) -> Vec<&str> {
    text.lines().filter(|l| l.starts_with("signer ")).collect()
}

/// The [`store_signers`] text of `apk`, `None` when it is unsigned.
pub(crate) fn signers_text(apk: &Path) -> Result<Option<String>> {
    let mut file = File::open(apk)?;
    let signers = match apk::signing::find_signing_block(&mut file)? {
        Some(block) => apk::signing::block_signers(&block)
            .map_err(|e| format!("{}: APK signing block: {e}", apk.display()))?,
        None => None,
    };
    let signers = match signers {
        Some(s) => s,
        None => {
            let mut zip = ZipArchive::new(file)?;
            let mut names = Vec::new();
            for name in zip.file_names() {
                let name = name?;
                if name.strip_prefix("META-INF/").is_some_and(|f| {
                    !f.contains('/') && [".RSA", ".DSA", ".EC"].iter().any(|e| f.ends_with(e))
                }) {
                    names.push(name.into_owned());
                }
            }
            names.sort();
            let mut certs = Vec::new();
            for name in names {
                let mut der = Vec::new();
                zip.by_name(&name)?.read_to_end(&mut der)?;
                let found = apk::signing::pkcs7_certificates(&der)
                    .map_err(|e| format!("{}: {name}: {e}", apk.display()))?;
                if let Some(cert) = found.first() {
                    certs.push(cert.to_vec());
                }
            }
            apk::signing::Signers {
                scheme: 1,
                certs,
                history: Vec::new(),
            }
        }
    };
    if signers.certs.is_empty() {
        return Ok(None);
    }
    let mut out = format!("scheme {}\n", signers.scheme);
    let lines = signers.certs.iter().map(|c| ("signer", c));
    for (kind, der) in lines.chain(signers.history.iter().map(|c| ("history", c))) {
        out.push_str(kind);
        out.push(' ');
        for b in der {
            out.push_str(&format!("{b:02x}"));
        }
        out.push('\n');
    }
    Ok(Some(out))
}

/// Makes `data_dir/lib` a symlink to `lib`, unless something is there already.
pub(crate) fn link_lib_dir(lib: &Path, data_dir: &Path) -> Result<()> {
    let link = data_dir.join("lib");
    if lib.is_dir() && fs::symlink_metadata(&link).is_err() {
        fs::create_dir_all(data_dir)?;
        std::os::unix::fs::symlink(lib, &link)?;
    }
    Ok(())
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
fn legacy_icon(apk: &Path, ids: &[u32]) -> Result<Option<Vec<u8>>> {
    let mut zip = ZipArchive::new(File::open(apk)?)?;
    let mut arsc = Vec::new();
    match zip.by_name("resources.arsc") {
        Ok(mut e) => e.read_to_end(&mut arsc)?,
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
            let mut bytes = Vec::new();
            zip.by_name(&file)?.read_to_end(&mut bytes)?;
            return Ok(Some(bytes));
        }
    }
    Ok(None)
}
