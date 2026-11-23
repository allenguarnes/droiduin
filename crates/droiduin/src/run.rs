//! `droiduin run <package|apk>`: start the JVM with framework.jar as its class path,
//! translate the app's dex in that VM if the cached jar is stale, and hand the launcher
//! Activity to `droiduin.app.Launcher` (framework/src), which loads the app jar through its
//! own class loader and drives the lifecycle on the main Looper until the Activity finishes.
//!
//! An installed package runs from `data/app/<pkg>/base.apk`; an APK path runs in place
//! (for development) with its translation cached in the same app dir.
//!
//! Intent options after the target (see `launch`) go to the Launcher. A package runs in one
//! process: when it already runs, its intent is handed to that process and this one exits
//! before anything else starts.
//!
//! `--log` (desktop entries and the hub launch apps with it) sends the process's stdout and
//! stderr, Java, Rust and native code alike, to `log/<pkg>.log` in the prefix, keeping the run
//! before as `.log.1`, so a crash leaves a trace. Only the app process does: a run that hands
//! its intent to a running one leaves that process's log alone.
//!
//! Class data sharing: see `cds`.
//!
//! The settings (`live_settings`) resolve on their own thread while the VM starts; the
//! launcher waits for them only before handing over to the framework.
//!
//! Android paths (`android_paths`): before any thread starts, the process enters its own
//! user and mount namespaces whose root is the host's with `/data`, `/sdcard`,
//! `/storage/emulated/0`, `/storage/self/primary` and `/system` bound to the prefix, so apps
//! and their native code that open those paths directly reach the prefix, as
//! `android.os.Environment.hostPath` maps them on the Java side. Without unprivileged user
//! namespaces the app runs on the host root as before.

use std::{
    env, fs,
    path::{Path, PathBuf},
    time::Instant,
};

use jni::{JNIEnv, JavaVM, objects::JValue};
use prefix::{
    Prefix,
    instance::{self, Instance},
    packages,
};

use crate::{
    Result, USAGE, cds, exec, install, jvm,
    jvm::JvmClassInfo,
    launch, live_settings,
    manifest::{self, Manifest},
    shortcuts,
    translate::AppJar,
};

const LAUNCHER_CLASS: &str = "droiduin/app/Launcher";
/// `prefix::instance` name of the app process, in its data dir.
const LAUNCH_SOCKET: &str = ".droiduin_launch";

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
    let (log, args) = match args {
        [flag, rest @ ..] if flag == "--log" => (true, rest),
        _ => (false, args),
    };
    let (vm_args, rest) = VmArgs::parse(args)?;
    let [target, intent_opts @ ..] = rest else {
        return Err(USAGE.into());
    };
    let mut intent = launch::Intent::parse(intent_opts)?;
    let prefix = Prefix::from_env()?;
    let apk = resolve_target(&prefix, target)?;
    let manifest = Manifest::read(&apk)?;
    let data_dir = prefix.data_dir(&manifest.package);
    if let Some(id) = &intent.shortcut {
        intent.args = shortcuts::intent(&apk, &data_dir, id)?;
    }
    // One process per package: a running one gets the intent instead.
    let mut message = vec![env::var("XDG_ACTIVATION_TOKEN").unwrap_or_default()];
    message.extend(intent.args.iter().cloned());
    let primary = match instance::claim(&data_dir, LAUNCH_SOCKET, &message)? {
        Instance::Primary(p) => p,
        Instance::Forwarded(reply) => {
            eprintln!("I/droiduin: {} is running: {reply}", manifest.package);
            return Ok(());
        }
    };
    if log {
        let path = prefix.log_file(&manifest.package);
        match redirect_output(&path) {
            Ok(()) => eprintln!(
                "I/droiduin: {} log, started at {} (Unix time)",
                manifest.package,
                launched.as_secs()
            ),
            Err(e) => eprintln!("W/droiduin: no log at {}: {e}", path.display()),
        }
    }
    let t0 = Instant::now();
    match android_paths(&prefix.root) {
        Ok(()) => eprintln!(
            "I/droiduin: Android paths mapped in {} us",
            t0.elapsed().as_micros()
        ),
        Err(e) => eprintln!("W/droiduin: Android paths not mapped (host root): {e}"),
    }
    let settings = live_settings::start(&prefix.root);
    let framework = prefix.framework_dir(vm_args.framework.as_deref())?;
    let app_dir = prefix.app_dir(&manifest.package);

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

    let mut launcher_args = vec![
        manifest.package,
        manifest.activity,
        apk.canonicalize()?.display().to_string(),
        data_dir.display().to_string(),
        manifest.application.unwrap_or_default(),
        format!("0x{:08x}", manifest.theme),
        manifest.label,
        jar.path.display().to_string(),
    ];
    launcher_args.extend(intent.args);
    let launcher_args: Vec<&String> = launcher_args.iter().collect();
    let mut env = vm.get_env()?;
    launch::serve(primary, env.get_java_vm()?);
    live_settings::attach_vm(env.get_java_vm()?);
    exec::run_main(&mut env, LAUNCHER_CLASS, &launcher_args)?;
    exit_vm(&mut env)
}

/// The APK `target` names: an installed package's `base.apk`, else a path to an APK.
/// Points stdout and stderr at a new `path`, after renaming the previous log to `.log.1`.
fn redirect_output(path: &Path) -> std::io::Result<()> {
    use std::os::fd::AsRawFd as _;
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let _ = fs::rename(path, path.with_extension("log.1"));
    let file = fs::File::create(path)?;
    for fd in [libc::STDOUT_FILENO, libc::STDERR_FILENO] {
        // SAFETY: dup2 of an open descriptor onto a standard stream; `file` is still open.
        if unsafe { libc::dup2(file.as_raw_fd(), fd) } < 0 {
            return Err(std::io::Error::last_os_error());
        }
    }
    Ok(())
}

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

/// Enters a user + mount namespace whose root has the Android paths bound to the prefix (see
/// the module docs). Must run while the process has one thread (`unshare(CLONE_NEWUSER)`
/// requires it). The new root is a tmpfs holding recursive binds of the host's top-level
/// directories and copies of its top-level symlinks; host entries named like an Android
/// root are shadowed. The process keeps its uid and gid (identity maps), so files it
/// creates are the user's, and the Wayland, D-Bus and PipeWire sockets work unchanged.
fn android_paths(prefix: &Path) -> std::io::Result<()> {
    use std::{ffi::CString, io::Error, os::unix::ffi::OsStrExt};

    fn c(path: &Path) -> CString {
        CString::new(path.as_os_str().as_bytes()).unwrap_or_default()
    }
    fn check(r: libc::c_int, what: &str) -> std::io::Result<()> {
        if r == 0 {
            Ok(())
        } else {
            let e = Error::last_os_error();
            Err(Error::new(e.kind(), format!("{what}: {e}")))
        }
    }
    fn bind(src: &Path, dst: &Path, flags: libc::c_ulong) -> std::io::Result<()> {
        // SAFETY: plain mount(2) with NUL-terminated paths that outlive the call.
        let r = unsafe {
            libc::mount(
                c(src).as_ptr(),
                c(dst).as_ptr(),
                std::ptr::null(),
                libc::MS_BIND | flags,
                std::ptr::null(),
            )
        };
        check(r, &format!("bind {}", dst.display()))
    }

    fs::create_dir_all(prefix.join("data/media/0"))?;
    let prefix = prefix.canonicalize()?;
    let data = prefix.join("data");
    let media = data.join("media/0");
    let new_root = prefix.join(".root");
    fs::create_dir_all(&new_root)?;
    let cwd = env::current_dir()?;
    // SAFETY: getuid/getgid cannot fail.
    let (uid, gid) = unsafe { (libc::getuid(), libc::getgid()) };

    // SAFETY: unshare(2) with namespace flags only; the caller has a single thread.
    check(
        unsafe { libc::unshare(libc::CLONE_NEWUSER | libc::CLONE_NEWNS) },
        "unshare",
    )?;
    fs::write("/proc/self/setgroups", "deny")?;
    fs::write("/proc/self/uid_map", format!("{uid} {uid} 1"))?;
    fs::write("/proc/self/gid_map", format!("{gid} {gid} 1"))?;
    // Nothing done here propagates back to the host's mounts.
    // SAFETY: mount(2) changing propagation only; all pointers are NUL-terminated or null.
    check(
        unsafe {
            libc::mount(
                std::ptr::null(),
                c"/".as_ptr(),
                std::ptr::null(),
                libc::MS_REC | libc::MS_PRIVATE,
                std::ptr::null(),
            )
        },
        "make / private",
    )?;
    // SAFETY: as above, a fresh tmpfs on a directory of ours.
    check(
        unsafe {
            libc::mount(
                c"tmpfs".as_ptr(),
                c(&new_root).as_ptr(),
                c"tmpfs".as_ptr(),
                libc::MS_NOSUID | libc::MS_NODEV,
                c"mode=0755".as_ptr().cast(),
            )
        },
        "tmpfs root",
    )?;
    const ANDROID: [&str; 4] = ["data", "sdcard", "storage", "system"];
    for entry in fs::read_dir("/")? {
        let entry = entry?;
        let name = entry.file_name();
        if ANDROID.iter().any(|a| name.as_bytes() == a.as_bytes()) {
            continue;
        }
        let (src, dst) = (entry.path(), new_root.join(&name));
        let kind = entry.file_type()?;
        if kind.is_symlink() {
            std::os::unix::fs::symlink(fs::read_link(&src)?, &dst)?;
        } else if kind.is_dir() {
            fs::create_dir(&dst)?;
            bind(&src, &dst, libc::MS_REC)?;
        }
        // Top-level files (a swap file) are left out.
    }
    let mut binds = vec![(data.clone(), "data")];
    for at in ["sdcard", "storage/emulated/0", "storage/self/primary"] {
        binds.push((media.clone(), at));
    }
    let system = prefix.join("system");
    if system.is_dir() {
        binds.push((system, "system"));
    }
    for (src, at) in binds {
        let dst = new_root.join(at);
        fs::create_dir_all(&dst)?;
        bind(&src, &dst, 0)?;
    }

    env::set_current_dir(&new_root)?;
    // SAFETY: pivot_root(".", ".") stacks the old root under the new one; it is detached next.
    let pivoted = check(
        unsafe { libc::syscall(libc::SYS_pivot_root, c".".as_ptr(), c".".as_ptr()) } as i32,
        "pivot_root",
    );
    if pivoted.is_err() {
        env::set_current_dir(&cwd)?;
        return pivoted;
    }
    // SAFETY: umount2(2) on the old root stacked at ".".
    check(
        unsafe { libc::umount2(c".".as_ptr(), libc::MNT_DETACH) },
        "detach the old root",
    )?;
    // The binds of the prefix's ancestors carry a copy of the new root at `.root`.
    // SAFETY: as above; the path exists in the new root.
    check(
        unsafe { libc::umount2(c(&new_root).as_ptr(), libc::MNT_DETACH) },
        "detach the root copy",
    )?;
    env::set_current_dir(&cwd).or_else(|_| env::set_current_dir("/"))
}
