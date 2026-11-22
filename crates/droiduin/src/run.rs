//! `droiduin run <package|apk>`: start the JVM with framework.jar as its class path,
//! translate the app's dex in that VM if the cached jar is stale, and hand the launcher
//! Activity to `droiduin.app.Launcher` (framework/src), which loads the app jar through its
//! own class loader and drives the lifecycle on the main Looper until the Activity finishes.
//!
//! An installed package runs from `data/app/<pkg>/base.apk`; an APK path runs in place
//! (for development) with its translation cached in the same app dir.
//!
//! Class data sharing (no zygote, but archives that make a cold VM cheap):
//! - The **base archive** `data/dalvik-cache/framework-<path>-<id>.jsa` is a static CDS
//!   archive of the JDK and framework classes apps load, shared by every app. `<path>`
//!   hashes framework.jar's path, `<id>` the JDK's identity and framework.jar's size and
//!   mtime, so a framework update (`droiduin setup`) or a JDK upgrade names another file;
//!   building the new one deletes the old. Its class list (`framework-<path>.classlist`)
//!   is what the first run for that framework loaded (`-XX:DumpLoadedClassList`); a live
//!   run dumps it again over one taken headless, which then lacks the display classes.
//!   The run after that builds the archive in a detached `droiduin cds-base` (`java
//!   -Xshare:dump`, ~0.8 s at nice 10), so no launch waits for it, and every framework
//!   location (the prefix's, a --framework dir) gets one without a setup step.
//! - The **app archive** `data/app/<pkg>/app.jsa` is a dynamic archive on top of the base
//!   (`-XX:SharedArchiveFile=<base>:<app> -XX:+AutoCreateSharedArchive`): HotSpot creates
//!   it when the VM exits, and recreates it when it no longer matches its base or class
//!   path. Until a base exists, the JDK's default archive is the base, named explicitly so
//!   an app archive left on top of a stale base is recreated rather than disabling CDS.
//!   An archive captured headless (icon rendering, tests) lacks the display classes: the
//!   first live run drops it once (marker `app.jsa.headless`) and recaptures it.
//!
//! The settings (`live_settings`) resolve on their own thread while the VM starts; the
//! launcher waits for them only before handing over to the framework.

use std::{
    env,
    fs::{self, File},
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::Instant,
};

use jni::{JNIEnv, JavaVM, objects::JValue};
use prefix::{Prefix, packages};

use crate::{
    Result, USAGE, exec, install, jvm,
    jvm::JvmClassInfo,
    live_settings,
    manifest::{self, Manifest},
    translate::AppJar,
};

const LAUNCHER_CLASS: &str = "droiduin/app/Launcher";

/// `--framework`, `--vm` and `-J` options shared by `run` and `install`, then the rest.
pub(crate) struct VmArgs {
    pub framework: Option<PathBuf>,
    pub lib: Option<PathBuf>,
    pub opts: Vec<String>,
}

impl VmArgs {
    /// Splits the leading VM options off `args`; returns them and the remaining arguments.
    pub fn parse(args: &[String]) -> Result<(VmArgs, &[String])> {
        let mut vm = VmArgs {
            framework: None,
            lib: None,
            opts: Vec::new(),
        };
        let mut i = 0;
        while let Some(arg) = args.get(i) {
            match arg.as_str() {
                "--framework" => vm.framework = Some(args.get(i + 1).ok_or(USAGE)?.into()),
                "--vm" => vm.lib = Some(args.get(i + 1).ok_or(USAGE)?.into()),
                o if o.starts_with("-J") => {
                    vm.opts.push(o[2..].to_owned());
                    i += 1;
                    continue;
                }
                _ => break,
            }
            i += 2;
        }
        Ok((vm, &args[i..]))
    }
}

pub fn run(args: &[String]) -> Result<()> {
    let launched = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default();
    let (vm_args, rest) = VmArgs::parse(args)?;
    let [target] = rest else {
        return Err(USAGE.into());
    };
    let prefix = Prefix::from_env()?;
    let settings = live_settings::start(&prefix.root);
    let framework = prefix.framework_dir(vm_args.framework.as_deref())?;
    let apk = resolve_target(&prefix, target)?;
    let manifest = Manifest::read(&apk)?;
    let app_dir = prefix.app_dir(&manifest.package);
    let data_dir = prefix.data_dir(&manifest.package);
    fs::create_dir_all(&data_dir)?;

    let mut jar = AppJar::check(&apk, &app_dir)?;
    let archive = app_dir.join("app.jsa");
    if !jar.current {
        // The archive holds the old app classes, which would never match again; without
        // it the VM creates a fresh one at exit.
        let _ = fs::remove_file(&archive);
    }
    fs::create_dir_all(&app_dir)?;
    install::extract_native_libs(&apk, &app_dir)?;
    install::link_lib_dir(&app_dir.join("lib"), &data_dir)?;

    let headless = vm_args.opts.iter().any(|o| o == "-Ddroiduin.headless=1")
        || env::var_os("WAYLAND_DISPLAY").is_none();
    // A base archive only for the JDK it is built with: another --vm would reject it.
    let base = match vm_args.lib {
        None => BaseArchive::new(&prefix, &framework),
        Some(_) => None,
    };
    // The JDK's own archive, beside the libjvm.so that runs.
    let jdk_base = match &vm_args.lib {
        Some(lib) => Ok(lib.clone()),
        None => jvm::find_libjvm(),
    }
    .ok()
    .map(|lib| lib.with_file_name("classes.jsa"))
    .filter(|p| p.is_file());
    let (mut opts, cds) = archive_opts(base.as_ref(), jdk_base, &archive, headless, &framework)?;
    // Wall-clock launch time, for the framework's time-to-first-frame log.
    opts.push(format!("-Ddroiduin.launch_ms={}", launched.as_millis()));
    opts.extend(vm_args.opts);
    let t0 = Instant::now();
    let vm = app_vm(&framework, vm_args.lib.as_deref(), opts)?;
    let t_vm = t0.elapsed();

    let t0 = Instant::now();
    let cached = jar.current;
    jar.update(
        &apk,
        &JvmClassInfo::with_vm(&vm, &framework.join("framework.jar")),
    )?;
    eprintln!(
        "I/droiduin: JVM start {} ms ({cds}), translate {} ms ({})",
        t_vm.as_millis(),
        t0.elapsed().as_millis(),
        if cached { "cached" } else { "cold" },
    );

    let t0 = Instant::now();
    let settings_took = settings
        .join()
        .map_err(|_| "the settings thread panicked")?;
    eprintln!(
        "I/droiduin: settings {} us (waited {} us)",
        settings_took.as_micros(),
        t0.elapsed().as_micros()
    );

    let launcher_args = [
        manifest.package,
        manifest.activity,
        apk.canonicalize()?.display().to_string(),
        data_dir.display().to_string(),
        manifest.application.unwrap_or_default(),
        format!("0x{:08x}", manifest.theme),
        manifest.label,
        jar.path.display().to_string(),
    ];
    let launcher_args: Vec<&String> = launcher_args.iter().collect();
    let mut env = vm.get_env()?;
    live_settings::attach_vm(env.get_java_vm()?);
    exec::run_main(&mut env, LAUNCHER_CLASS, &launcher_args)?;
    exit_vm(&mut env)
}

/// The VM options that map the base and app archives (see the module docs), and a summary
/// for the log. May start the base archive build in the background. `jdk_base` is the
/// JDK's default archive, the base until the framework's exists.
fn archive_opts(
    base: Option<&BaseArchive>,
    jdk_base: Option<PathBuf>,
    app: &Path,
    headless: bool,
    framework: &Path,
) -> Result<(Vec<String>, String)> {
    let mut opts = Vec::new();
    let mut summary = String::new();
    let marker = app.with_extension("jsa.headless");
    if app.is_file() && !headless && marker.exists() {
        let _ = fs::remove_file(app);
        eprintln!("I/droiduin: CDS: the app archive was captured headless; recapturing it live");
    }
    if !app.is_file() {
        match headless {
            true => fs::write(&marker, "")?,
            false => drop(fs::remove_file(&marker)),
        }
        summary.push_str("capturing ");
    }
    let base_path = match base {
        Some(base) => {
            let dumping = base.dump_list(headless, &mut opts)?;
            if !base.is_current() && !dumping && base.list.is_file() {
                base.build_in_background(framework);
            }
            // One built from an older (headless) list still serves until it is rebuilt.
            base.path.is_file().then(|| base.path.clone())
        }
        None => None,
    };
    summary.push_str(match base_path {
        Some(_) => "app on framework base",
        None => "app on JDK base",
    });
    let base_path = base_path.or(jdk_base);
    let mut files = base_path.map(|b| b.into_os_string()).unwrap_or_default();
    if !files.is_empty() {
        files.push(":");
    }
    files.push(app);
    opts.push(format!("-XX:SharedArchiveFile={}", files.display()));
    opts.push("-XX:+AutoCreateSharedArchive".to_owned());
    Ok((opts, summary))
}

/// The shared static CDS archive for one framework.jar and the host JDK (module docs).
struct BaseArchive {
    jar: PathBuf,
    /// `framework-<path>-<id>.jsa`.
    path: PathBuf,
    /// `framework-<path>.classlist`, with a `.headless` marker beside it when a headless run
    /// dumped it.
    list: PathBuf,
    /// `framework-<path>.lock`: held by a run dumping the class list (for its lifetime) and
    /// by the build, so neither reads a list being written.
    lock: PathBuf,
}

impl BaseArchive {
    /// `None` when the JDK or framework.jar cannot be identified.
    fn new(prefix: &Prefix, framework: &Path) -> Option<BaseArchive> {
        let jar = framework.join("framework.jar");
        let dir = prefix.dalvik_cache();
        let group = format!(
            "framework-{:016x}",
            jvm::fnv1a(jar.as_os_str().as_encoded_bytes())
        );
        let mut id = jvm::jdk_id()?;
        jvm::content_id(&jar, &mut id).ok()?;
        Some(BaseArchive {
            path: dir.join(format!("{group}-{:016x}.jsa", jvm::fnv1a(&id))),
            list: dir.join(format!("{group}.classlist")),
            lock: dir.join(format!("{group}.lock")),
            jar,
        })
    }

    /// Built, and from the current class list (not an older, headless one).
    fn is_current(&self) -> bool {
        let mtime = |p: &Path| fs::metadata(p).and_then(|m| m.modified()).ok();
        match (mtime(&self.path), mtime(&self.list)) {
            (Some(built), Some(list)) => built >= list,
            (built, _) => built.is_some(),
        }
    }

    /// Adds `-XX:DumpLoadedClassList` when the class list is missing, or headless while this
    /// run is live, and no other process holds the lock. Returns whether it did.
    fn dump_list(&self, headless: bool, opts: &mut Vec<String>) -> Result<bool> {
        let marker = self.list.with_extension("classlist.headless");
        if self.list.is_file() && (headless || !marker.exists()) {
            return Ok(false);
        }
        fs::create_dir_all(self.lock.parent().unwrap())?;
        let lock = File::create(&self.lock)?;
        if lock.try_lock().is_err() {
            return Ok(false);
        }
        // Held until the process exits, when the list is complete.
        std::mem::forget(lock);
        match headless {
            true => fs::write(&marker, "")?,
            false => drop(fs::remove_file(&marker)),
        }
        opts.push(format!("-XX:DumpLoadedClassList={}", self.list.display()));
        eprintln!("I/droiduin: CDS: dumping the framework class list");
        Ok(true)
    }

    /// Starts `droiduin cds-base <framework>` detached (its own process group, so a terminal's
    /// Ctrl-C to the app spares it); it logs to `<group>.log`.
    fn build_in_background(&self, framework: &Path) {
        let started = (|| -> std::io::Result<()> {
            let log = File::create(self.list.with_extension("log"))?;
            Command::new(env::current_exe()?)
                .arg("cds-base")
                .arg(framework)
                .stdin(Stdio::null())
                .stdout(log.try_clone()?)
                .stderr(log)
                .process_group(0)
                .spawn()?;
            Ok(())
        })();
        match started {
            Ok(()) => eprintln!("I/droiduin: CDS: building the framework base archive"),
            Err(e) => eprintln!("W/droiduin: CDS: cannot start the base archive build: {e}"),
        }
    }

    /// Builds the archive from the class list unless it is current or another process
    /// holds the lock. Renames it into place only if framework.jar and the JDK did not change
    /// meanwhile (HotSpot would reject it, disabling CDS altogether), then deletes the
    /// archives of older frameworks and JDKs.
    fn build(&self) -> Result<()> {
        let lock = File::create(&self.lock)?;
        if lock.try_lock().is_err() || self.is_current() || !self.list.is_file() {
            return Ok(());
        }
        // Classes of app class loaders (`source:` lines) belong in app archives.
        let list: String = fs::read_to_string(&self.list)?
            .lines()
            .filter(|l| !l.contains(" source: "))
            .flat_map(|l| [l, "\n"])
            .collect();
        let tmp_list = self.list.with_extension("classlist.tmp");
        let tmp = self.path.with_extension("jsa.tmp");
        fs::write(&tmp_list, list)?;
        let java = jvm::find_java_home()?.join("bin/java");
        let t0 = Instant::now();
        // SAFETY: plain libc call; lowers this process's priority, which java inherits.
        unsafe { libc::nice(10) };
        let status = Command::new(java)
            .arg("-Xshare:dump")
            .arg(format!("-XX:SharedClassListFile={}", tmp_list.display()))
            .arg(format!("-XX:SharedArchiveFile={}", tmp.display()))
            // Exactly the class path `app_vm` gives apps: CDS checks it.
            .arg(format!("-Djava.class.path={}", self.jar.display()))
            .status();
        let _ = fs::remove_file(&tmp_list);
        if !status.as_ref().is_ok_and(|s| s.success()) {
            let _ = fs::remove_file(&tmp);
            // Dump the list again on the next run: it may be what failed.
            let _ = fs::remove_file(&self.list);
            return Err(format!("java -Xshare:dump failed: {status:?}").into());
        }
        let framework = self.jar.parent().ok_or("framework.jar has no dir")?;
        let now = BaseArchive::new(&Prefix::from_env()?, framework);
        if now.as_ref().map(|b| &b.path) != Some(&self.path) {
            let _ = fs::remove_file(&tmp);
            return Err("framework.jar or the JDK changed during the build".into());
        }
        fs::rename(&tmp, &self.path)?;
        jvm::prune_stale(&self.path, "");
        eprintln!(
            "I/droiduin: CDS: built {} in {} ms",
            self.path.display(),
            t0.elapsed().as_millis()
        );
        Ok(())
    }
}

/// `droiduin cds-base <framework-dir>` (internal; `run` starts it): builds the framework's
/// base archive in the prefix.
pub fn build_base(args: &[String]) -> Result<()> {
    let [framework] = args else {
        return Err(USAGE.into());
    };
    let prefix = Prefix::from_env()?;
    let framework = prefix.framework_dir(Some(Path::new(framework)))?;
    BaseArchive::new(&prefix, &framework)
        .ok_or("cannot identify the JDK or framework.jar")?
        .build()
}

/// The APK `target` names: an installed package's `base.apk`, else a path to an APK.
fn resolve_target(prefix: &Prefix, target: &str) -> Result<PathBuf> {
    let path = Path::new(target);
    if target.ends_with(".apk") || path.is_file() || !manifest::is_valid_package(target) {
        return Ok(path.to_owned());
    }
    match packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| p.name == target)
    {
        Some(p) => Ok(p.apk.into()),
        None => Err(format!("{target}: not installed (droiduin list shows installed apps)").into()),
    }
}

/// Starts a VM whose class path is `framework/framework.jar` (apps load through their own
/// class loader), with the framework resources beside it, then `opts`. No tuning flags:
/// `-XX:+UseSerialGC`, `-XX:TieredStopAtLevel=1`, `-XX:-UsePerfData`, `-Xss256k` and
/// `-XX:MaxMetaspaceSize` were measured on calc and none helped startup or RSS enough
/// (SerialGC raised RSS; C1-only saved ~2.5 MB but risks steady-state frame times).
pub(crate) fn app_vm(framework: &Path, lib: Option<&Path>, opts: Vec<String>) -> Result<JavaVM> {
    let mut all = vec![
        format!(
            "-Djava.class.path={}",
            framework.join("framework.jar").display()
        ),
        // Resources load lazily; a missing framework-res.apk only fails apps that use them.
        format!(
            "-Ddroiduin.framework_res={}",
            framework.join("framework-res.apk").display()
        ),
        // Bundled fonts (framework/fonts/build.sh); without them text uses the system fonts.
        format!("-Ddroiduin.fonts={}", framework.join("fonts").display()),
    ];
    all.extend(opts);
    let lib = match lib {
        Some(lib) => lib.to_owned(),
        None => jvm::find_libjvm()?,
    };
    jvm::create_vm(&lib, &all)
}

/// Ends the process through `System.exit(0)`, so the VM runs its exit work: shutdown hooks,
/// and writing the dynamic CDS archive on a first run.
fn exit_vm(env: &mut JNIEnv) -> Result<()> {
    env.call_static_method("java/lang/System", "exit", "(I)V", &[JValue::Int(0)])?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn headless_app_archive_is_recaptured_once_live() {
        let dir =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/app-archive");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let app = dir.join("app.jsa");
        let summary = |headless| archive_opts(None, None, &app, headless, &dir).unwrap().1;
        // Headless capture: marked. (The VM would write app.jsa at exit.)
        assert_eq!(summary(true), "capturing app on JDK base");
        fs::write(&app, "").unwrap();
        assert_eq!(summary(true), "app on JDK base");
        assert!(app.is_file());
        // The first live run drops it and captures again, unmarked.
        assert_eq!(summary(false), "capturing app on JDK base");
        assert!(!app.exists() && !app.with_extension("jsa.headless").exists());
        fs::write(&app, "").unwrap();
        assert_eq!(summary(false), "app on JDK base");
        assert!(app.is_file());
        fs::remove_dir_all(dir).unwrap();
    }
}
