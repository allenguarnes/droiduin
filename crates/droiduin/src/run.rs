//! `droiduin run <apk>`: read the manifest, translate the dex once (cached under
//! the prefix), start the JVM with framework.jar + the app jar, and hand the
//! launcher Activity to `droiduin.app.Launcher` (framework/src), which drives
//! the lifecycle on the main Looper until the Activity finishes.
//!
//! Prefix layout (`$DROIDUIN_ROOT`, default `~/.droiduin`): `system/framework/`
//! holds framework.jar; `data/app/<pkg>/classes.jar` the translated app;
//! `data/data/<pkg>/` the app's own files.

use std::{
    env,
    fs::{self, File},
    io::Read,
    os::unix::fs::MetadataExt,
    path::{Path, PathBuf},
    process::Command,
    time::Instant,
};

use apk::{Event, Typed, XmlParser};
use zip::ZipArchive;

use crate::{Result, USAGE, exec, jvm, translate};

const ANDROID_NS: &str = "http://schemas.android.com/apk/res/android";
/// `android:theme`, `android:label`, `android:name`, `android:enabled`,
/// `android:targetActivity` (AOSP `public.xml`).
const ATTR_THEME: u32 = 0x0101_0000;
const ATTR_LABEL: u32 = 0x0101_0001;
const ATTR_NAME: u32 = 0x0101_0003;
const ATTR_ENABLED: u32 = 0x0101_000e;
const ATTR_TARGET_ACTIVITY: u32 = 0x0101_0202;
const ACTION_MAIN: &str = "android.intent.action.MAIN";
const CATEGORY_LAUNCHER: &str = "android.intent.category.LAUNCHER";
const LAUNCHER_CLASS: &str = "droiduin/app/Launcher";

pub fn run(args: &[String]) -> Result<()> {
    let launched = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default();
    let mut framework_dir = None;
    let mut vm_lib = None;
    let mut vm_opts = Vec::new();
    let mut rest = args.iter();
    let apk_path = loop {
        match rest.next().map(String::as_str) {
            Some("--framework") => framework_dir = Some(PathBuf::from(rest.next().ok_or(USAGE)?)),
            Some("--vm") => vm_lib = Some(PathBuf::from(rest.next().ok_or(USAGE)?)),
            Some(o) if o.starts_with("-J") => vm_opts.push(o[2..].to_owned()),
            Some(apk) => break PathBuf::from(apk),
            None => return Err(USAGE.into()),
        }
    };
    if rest.next().is_some() {
        return Err(USAGE.into());
    }

    let root = prefix()?;
    let framework_jar = framework_dir
        .unwrap_or_else(|| root.join("system/framework"))
        .join("framework.jar");
    if !framework_jar.is_file() {
        return Err(format!(
            "{} not found: build it with framework/build.sh and pass --framework target/framework",
            framework_jar.display()
        )
        .into());
    }

    let manifest = Manifest::read(&apk_path)?;
    let t0 = Instant::now();
    let (app_jar, cached) =
        translated_jar(&apk_path, &root.join("data/app").join(&manifest.package))?;
    let t_translate = t0.elapsed();
    let data_dir = root.join("data/data").join(&manifest.package);
    fs::create_dir_all(&data_dir)?;

    let t0 = Instant::now();
    vm_opts.insert(
        0,
        format!(
            "-Djava.class.path={}:{}",
            framework_jar.display(),
            app_jar.display()
        ),
    );
    // Resources load lazily; a missing framework-res.apk only fails apps that use them.
    let framework_res = framework_jar.with_file_name("framework-res.apk");
    vm_opts.insert(
        1,
        format!("-Ddroiduin.framework_res={}", framework_res.display()),
    );
    // Bundled fonts (framework/fonts/build.sh); without them text uses the system fonts.
    let fonts = framework_jar.with_file_name("fonts");
    vm_opts.insert(2, format!("-Ddroiduin.fonts={}", fonts.display()));
    // Wall-clock launch time, for the framework's time-to-first-frame log.
    vm_opts.push(format!("-Ddroiduin.launch_ms={}", launched.as_millis()));
    let vm_lib = match vm_lib {
        Some(lib) => lib,
        None => jvm::find_libjvm()?,
    };
    let vm = jvm::create_vm(&vm_lib, &vm_opts)?;
    let mut env = vm.get_env()?;
    eprintln!(
        "I/droiduin: translate {} ms ({}), JVM start {} ms",
        t_translate.as_millis(),
        if cached { "cached" } else { "cold" },
        t0.elapsed().as_millis()
    );

    let launcher_args = [
        manifest.package,
        manifest.activity,
        apk_path.canonicalize()?.display().to_string(),
        data_dir.display().to_string(),
        manifest.application.unwrap_or_default(),
        format!("0x{:08x}", manifest.theme),
        manifest.label,
    ];
    let launcher_args: Vec<&String> = launcher_args.iter().collect();
    exec::run_main(&mut env, LAUNCHER_CLASS, &launcher_args)
}

/// `$DROIDUIN_ROOT`, else `~/.droiduin`.
fn prefix() -> Result<PathBuf> {
    if let Some(root) = env::var_os("DROIDUIN_ROOT") {
        return Ok(PathBuf::from(root));
    }
    let home = env::var_os("HOME").ok_or("neither DROIDUIN_ROOT nor HOME is set")?;
    Ok(PathBuf::from(home).join(".droiduin"))
}

/// The app's translated jar in `app_dir`, translating `apk` first unless the
/// cache stamp (APK size + mtime + translator version) matches. Returns the jar
/// path and whether the cached jar was used.
fn translated_jar(apk: &Path, app_dir: &Path) -> Result<(PathBuf, bool)> {
    let jar = app_dir.join("classes.jar");
    let stamp_path = app_dir.join("classes.jar.stamp");
    let meta = fs::metadata(apk)?;
    let stamp = format!(
        "size={} mtime={}.{:09} translator={}\n",
        meta.size(),
        meta.mtime(),
        meta.mtime_nsec(),
        translate::VERSION
    );
    if jar.is_file() && fs::read_to_string(&stamp_path).is_ok_and(|s| s == stamp) {
        return Ok((jar, true));
    }

    fs::create_dir_all(app_dir)?;
    // Write under a temporary name so an interrupted run never leaves a jar
    // that looks complete; the stamp is written last.
    let _ = fs::remove_file(&stamp_path);
    let tmp = app_dir.join("classes.jar.tmp");
    // In a child `droiduin translate`: its class lookups may start a JVM, and a
    // process can create only one, which must be the app's.
    let status = Command::new(env::current_exe()?)
        .arg("translate")
        .arg(apk)
        .arg(&tmp)
        .status()?;
    if !status.success() {
        return Err(format!("translating {} failed ({status})", apk.display()).into());
    }
    fs::rename(&tmp, &jar)?;
    fs::write(&stamp_path, stamp)?;
    Ok((jar, false))
}

/// What `run` needs from `AndroidManifest.xml`. Class names are fully qualified.
#[derive(Debug, PartialEq)]
struct Manifest {
    package: String,
    /// `<application android:name>`, if set.
    application: Option<String>,
    /// The first enabled `<activity>` with a MAIN/LAUNCHER intent filter, or the
    /// `targetActivity` of such an `<activity-alias>`.
    activity: String,
    /// `android:theme` style id of that activity, else of the application; 0 if neither.
    theme: u32,
    /// `android:label` of that activity, else of the application, as the Launcher takes it:
    /// `@0x<id>` for a string resource, else the literal text (empty if none).
    label: String,
}

/// `android:theme` and `android:label` of an `<application>` or `<activity>`.
#[derive(Default)]
struct Looks {
    theme: Option<u32>,
    label: Option<String>,
}

impl Looks {
    fn read(p: &XmlParser) -> Result<Looks> {
        let theme = attr_index(p, ATTR_THEME, "theme")?
            .and_then(|i| p.attribute(i))
            .and_then(|a| match a.value.typed() {
                Typed::Reference(id) if id != 0 => Some(id),
                _ => None,
            });
        let label = match attr_index(p, ATTR_LABEL, "label")?.and_then(|i| p.attribute(i)) {
            Some(a) => match a.value.typed() {
                Typed::Reference(id) if id != 0 => Some(format!("@0x{id:08x}")),
                _ => string_attr(p, ATTR_LABEL, "label")?,
            },
            None => None,
        };
        Ok(Looks { theme, label })
    }
}

impl Manifest {
    fn read(apk: &Path) -> Result<Manifest> {
        let mut zip = ZipArchive::new(File::open(apk)?)?;
        let mut entry = zip
            .by_name("AndroidManifest.xml")
            .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()))?;
        let mut axml = Vec::with_capacity(entry.size() as usize);
        entry.read_to_end(&mut axml)?;
        Manifest::parse(&axml)
            .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()).into())
    }

    fn parse(axml: &[u8]) -> Result<Manifest> {
        let mut p = XmlParser::new(axml)?;
        let mut package = None;
        let mut application = None;
        let mut app_looks = Looks::default();
        let mut activity: Option<(String, Looks)> = None;
        // The <activity> or <activity-alias> being read: (launch target, enabled, is
        // launcher, looks).
        let mut component: Option<(String, bool, bool, Looks)> = None;
        let (mut has_main, mut has_launcher) = (false, false);
        loop {
            match p.next()? {
                Event::EndDocument => break,
                Event::StartTag => {
                    let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                    match (p.depth(), name.as_str()) {
                        (1, "manifest") => {
                            package = p
                                .find_attribute(None, "package")?
                                .map(|i| attr_string(&p, i))
                                .transpose()?
                                .flatten()
                        }
                        (2, "application") => {
                            application = string_attr(&p, ATTR_NAME, "name")?;
                            app_looks = Looks::read(&p)?;
                        }
                        (3, "activity" | "activity-alias") => {
                            let pkg = package.as_deref().ok_or("<manifest> has no package")?;
                            let attr = if name == "activity" {
                                (ATTR_NAME, "name")
                            } else {
                                (ATTR_TARGET_ACTIVITY, "targetActivity")
                            };
                            let target = string_attr(&p, attr.0, attr.1)?
                                .ok_or_else(|| format!("<{name}> without android:{}", attr.1))?;
                            component = Some((
                                qualify(pkg, &target),
                                enabled(&p)?,
                                false,
                                Looks::read(&p)?,
                            ));
                        }
                        (4, "intent-filter") => (has_main, has_launcher) = (false, false),
                        (5, "action") => {
                            has_main |=
                                string_attr(&p, ATTR_NAME, "name")?.as_deref() == Some(ACTION_MAIN)
                        }
                        (5, "category") => {
                            has_launcher |= string_attr(&p, ATTR_NAME, "name")?.as_deref()
                                == Some(CATEGORY_LAUNCHER)
                        }
                        _ => {}
                    }
                }
                Event::EndTag => match (p.depth(), p.name()?.map(|n| n.to_string()).as_deref()) {
                    (4, Some("intent-filter")) if has_main && has_launcher => {
                        if let Some(c) = component.as_mut() {
                            c.2 = true;
                        }
                    }
                    (3, Some("activity" | "activity-alias")) => {
                        if let Some((target, true, true, looks)) = component.take()
                            && activity.is_none()
                        {
                            activity = Some((target, looks));
                        }
                    }
                    _ => {}
                },
                _ => {}
            }
        }
        let package = package.ok_or("<manifest> has no package")?;
        let (activity, looks) =
            activity.ok_or("no enabled activity with a MAIN/LAUNCHER intent filter")?;
        Ok(Manifest {
            application: application.map(|a| qualify(&package, &a)),
            activity,
            theme: looks.theme.or(app_looks.theme).unwrap_or(0),
            label: looks.label.or(app_looks.label).unwrap_or_default(),
            package,
        })
    }
}

/// The index of `android:<name>` (found by resource id, else by name).
fn attr_index(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<usize>> {
    Ok(match p.find_attribute_by_id(res_id) {
        Some(i) => Some(i),
        None => p.find_attribute(Some(ANDROID_NS), name)?,
    })
}

/// The string value of `android:<name>`.
fn string_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<String>> {
    Ok(attr_index(p, res_id, name)?
        .map(|i| attr_string(p, i))
        .transpose()?
        .flatten())
}

fn attr_string(p: &XmlParser, i: usize) -> Result<Option<String>> {
    let Some(attr) = p.attribute(i) else {
        return Ok(None);
    };
    if let Some(raw) = attr.raw_value()? {
        return Ok(Some(raw.to_string()));
    }
    Ok(match attr.value.typed() {
        Typed::String(idx) => Some(p.strings().get(idx)?.to_string()),
        _ => None,
    })
}

/// `android:enabled`: false only for a literal `false` (a resource reference counts as enabled).
fn enabled(p: &XmlParser) -> Result<bool> {
    Ok(!attr_index(p, ATTR_ENABLED, "enabled")?
        .and_then(|i| p.attribute(i))
        .is_some_and(|a| a.value.typed() == Typed::Boolean(false)))
}

/// Manifest class names: `.Foo` and `Foo` (no dot) are relative to the package.
fn qualify(package: &str, name: &str) -> String {
    if name.starts_with('.') {
        format!("{package}{name}")
    } else if !name.contains('.') {
        format!("{package}.{name}")
    } else {
        name.to_owned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn qualifies_relative_class_names() {
        assert_eq!(qualify("com.ex", ".Main"), "com.ex.Main");
        assert_eq!(qualify("com.ex", "Main"), "com.ex.Main");
        assert_eq!(qualify("com.ex", "org.other.Main"), "org.other.Main");
    }
}
