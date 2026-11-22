//! `droiduin run <package|apk>`: start the JVM with framework.jar as its class path,
//! translate the app's dex in that VM if the cached jar is stale, and hand the launcher
//! Activity to `droiduin.app.Launcher` (framework/src), which loads the app jar through its
//! own class loader and drives the lifecycle on the main Looper until the Activity finishes.
//!
//! An installed package runs from `data/app/<pkg>/base.apk`; an APK path runs in place
//! (for development) with its translation cached in the same app dir.
//!
//! Class data sharing: see `cds`.
//!
//! The settings (`live_settings`) resolve on their own thread while the VM starts; the
//! launcher waits for them only before handing over to the framework.

use std::{
    env, fs,
    path::{Path, PathBuf},
    time::Instant,
};

use jni::{JNIEnv, JavaVM, objects::JValue};
use prefix::{Prefix, packages};

use crate::{
    Result, USAGE, cds, exec, install, jvm,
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
        None => cds::BaseArchive::new(&prefix, &framework),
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
    let (mut opts, cds) =
        cds::archive_opts(base.as_ref(), jdk_base, &archive, headless, &framework)?;
    // Wall-clock launch time, for the framework's time-to-first-frame log.
    opts.push(format!("-Ddroiduin.launch_ms={}", launched.as_millis()));
    // The app's native library directory (ApplicationInfo.nativeLibraryDir), where
    // droiduin.runtime.ProcessLauncher runs bionic executables through exec-native.
    opts.push(format!(
        "-Ddroiduin.native_lib_dir={}",
        data_dir.join("lib").display()
    ));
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
