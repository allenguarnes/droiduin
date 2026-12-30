//! `droiduin run <package|apk>`: start the JVM with framework.jar (and the shared libraries the
//! app uses, `Manifest::library_jars`) as its class path,
//! translate the app's dex in that VM if the cached jar is stale, and hand the launcher
//! Activity to `droiduin.app.Launcher` (framework/src), which loads the app jar through its
//! own class loader and drives the lifecycle on the main Looper until the Activity finishes.
//!
//! An installed package runs from `data/app/<pkg>/base.apk` and its splits beside it
//! (`apk_set::app_apks`); an APK path runs in place (for development) with its translation
//! cached in the same app dir.
//!
//! Intent options after the target (see `launch`) go to the Launcher; a link the target's
//! filters don't take goes to the app that takes it instead (`links::route`), since the
//! desktop chooses an app's entry by the link's scheme alone. A package runs once:
//! when it already runs, its intent is handed to its main process and this one exits before
//! anything else starts. Its processes (`supervisor`) fork from here after the sandbox setup,
//! each starting its own VM.
//!
//! `--background` starts the app for another app's component (the `droiduin-system`
//! broker runs it so): no window and no launcher activity until an activity starts, so apps
//! without one run too; the framework attaches to the broker and ends the process once
//! nothing runs in it. A running app gets `--background` as its launch message instead.
//! With `--process <name>` the work is for that process of the app (a service or provider
//! with an `android:process` of its own): this run starts that process alone; of a running
//! app, the main process, which takes the launch message, has the supervisor start it, and
//! the supervisor itself does while no main process runs. `--isolated <uid> <name>` starts an
//! isolated service's process the same way, with the isolated uid the broker gave it.
//!
//! `--log` (desktop entries and the hub launch apps with it) sends the process's stdout and
//! stderr, Java, Rust and native code alike, to `log/<pkg>.log` in the prefix, keeping two
//! earlier runs as `.log.1` (the run before) and `.log.2` (`prefix::logs`), so a crash leaves
//! a trace. What of it is written, redacted, and by which process: `app_log`. Only the app
//! process does: a run that hands its intent to a running one leaves that process's log
//! alone. How the run ended is recorded for the hub (`supervisor::finish`), with whether it
//! kept a log (a run without one leaves an earlier run's log in place). A `--log` run
//! also moves into a systemd scope of the app's own, unless the desktop already gave it one
//! (`app_scope`), so the app is not charged to (or stopped with) whatever started it. Every
//! run's memory and tasks are capped, in that unit or, without `--log` (from a terminal), in
//! a scope made for it (`sandbox::limits`).
//!
//! Full logs (`--verbose`, an inherited `DROIDUIN_VERBOSE=1`, or the hub's Full logs switches,
//! for all apps or this one, read here so desktop entries need no flag: `app_log::full_for`)
//! add Droiduin's own diagnostic lines, for reporting problems: `DROIDUIN_VERBOSE=1` for this
//! process ([`verbose`]), the framework (`android.util.Log.DIAGNOSTICS`) and the processes it
//! starts (the WebView helper); and the log file keeps every line (`app_log`). Off, Droiduin
//! prints warnings, errors and one-time essentials.
//!
//! The app's AOT cache (class data sharing): see `cds`.
//!
//! The settings (`live_settings`) resolve on their own thread while the VM starts; the
//! launcher waits for them only before handing over to the framework, then fixes the app's
//! device identity (`device`) from them.
//!
//! The sandbox (`sandbox`): before any thread starts, the process enters its own user,
//! mount and PID namespaces, where the host's personal data is hidden and `/data`, `/sdcard`,
//! `/storage/emulated/0`, `/storage/self/primary` and `/system` come from the prefix, so
//! apps and their native code that open those paths directly reach the prefix, and the
//! framework reports those paths, never the prefix's (`sandbox::paths`). Everything that needs
//! the host (AOT cache options, native libraries, the translation's paths) is settled before.
//! Without unprivileged user namespaces the app runs on the host with a warning, and
//! `android.os.Environment.hostPath` maps Android paths on the Java side.
//! Where the sandbox can't be set up, an app without Full access is not started: the run
//! records why as its last exit, for the hub (`prefix::last_exit::NOT_STARTED`), and when
//! nobody reads its errors (started from the app menu or by another app, not from a terminal
//! or the hub) tells the desktop in a notification of its own, with the cause and the way out.

use std::{
    env,
    ffi::OsString,
    fs,
    path::{Path, PathBuf},
    time::Instant,
};

use gpu_driver::wayland_platform::WaylandPlatform;
use jni::{JNIEnv, JavaVM, objects::JValue};
use prefix::{
    APP_INSTANCE, Prefix,
    instance::{self, Instance, Primary},
    packages,
};

use crate::{
    Result, USAGE, app_env, cds, exec, install, jvm,
    jvm::JvmClassInfo,
    launch, links, live_settings,
    manifest::{self, Manifest},
    sandbox::{self, Sandbox},
    shortcuts,
    supervisor::{self, Role, Start},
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
    tune_malloc();
    crate::rseq::stop();
    let (mut log, mut detailed, mut background, mut args) = (false, false, false, args);
    let mut process = None;
    let mut isolated = None;
    let mut store_move = None;
    while let [flag, rest @ ..] = args {
        match (flag.as_str(), rest) {
            ("--isolated", [uid, name, rest @ ..]) => {
                let uid = uid.parse().map_err(|_| USAGE)?;
                isolated = Some(supervisor::Isolated {
                    uid,
                    name: name.clone(),
                });
                args = rest;
                continue;
            }
            ("--log", _) => log = true,
            ("--verbose", _) => detailed = true,
            ("--background", _) => background = true,
            ("--process", [name, rest @ ..]) => {
                process = Some(name.clone());
                args = rest;
                continue;
            }
            // Internal (`droiduin calendar|contacts|call-log move`): no window, none of the
            // app's code.
            ("--store-move", [group, to, rest @ ..]) => {
                store_move = Some([group.clone(), to.clone()]);
                background = true;
                args = rest;
                continue;
            }
            _ => break,
        }
        args = rest;
    }
    let (mut vm_args, rest) = VmArgs::parse(args)?;
    let [target, intent_opts @ ..] = rest else {
        return Err(USAGE.into());
    };
    let mut intent = launch::Intent::parse(intent_opts)?;
    // Steam Deck Game Mode has X11 and gamescope's own Wayland socket, whose clients get no
    // focus: an app started there would run headless, unseen.
    if !background
        && env::var_os("WAYLAND_DISPLAY").is_none()
        && env::var_os("GAMESCOPE_WAYLAND_DISPLAY").is_some()
        && !vm_args.opts.iter().any(|o| o == "-Ddroiduin.headless=1")
    {
        return Err(
            "Steam Deck Game Mode does not expose Wayland directly; launch with \
                    `droiduin gamemode <package>` (or `droiduin gamemode` for Droiduin Hub)"
                .into(),
        );
    }
    if background {
        // The Launcher's (and a running app's launch message's) marker; no intent options.
        intent.args = vec!["--background".to_owned()];
        // The process the broker has work for, when not the main one.
        if let Some(process) = &process {
            intent
                .args
                .extend(["--process".to_owned(), process.clone()]);
        }
        if let Some(i) = &isolated {
            let opts = ["--isolated".to_owned(), i.uid.to_string(), i.name.clone()];
            intent.args.extend(opts);
        }
        if let Some([group, to]) = store_move {
            intent.args = vec!["--store-move".to_owned(), group, to];
        }
    }
    // Whoever started this run reads its errors when they go to a terminal or a pipe (a
    // shell, the hub); from the app menu or another app they go to the journal or nowhere, so
    // a start this run refuses is told on the desktop instead ([`notify_not_started`]).
    let unread = !background && !errors_read();
    let mut prefix = Prefix::from_env()?;
    // The sandbox binds parts of the prefix at their paths: use the ones the kernel sees.
    if let Ok(root) = prefix.root.canonicalize() {
        prefix.root = root;
    }
    let mut apk = resolve_target(&prefix, target)?;
    let mut manifest = Manifest::read(&apk)?;
    // The desktop picks an app's entry by a link's scheme alone: a link this app's filters
    // don't take goes where it belongs (`links::route`).
    if let Some(uri) = intent.link() {
        match links::route(uri, &manifest.package, &manifest.links, &prefix) {
            links::Route::Own => {}
            links::Route::App(package) => {
                eprintln!(
                    "I/droiduin: {uri}: {package} opens it, not {}",
                    manifest.package
                );
                apk = resolve_target(&prefix, &package)?;
                manifest = Manifest::read(&apk)?;
            }
            links::Route::Desktop(id) => {
                eprintln!("I/droiduin: {uri}: no app opens it, {id} does");
                return links::open_with(&id, uri);
            }
        }
    }
    // The process works from `/` (see `sandbox`): a relative path must be resolved now.
    apk = apk.canonicalize()?;
    set_verbose(detailed || crate::app_log::full_for(&prefix.root, &manifest.package));
    // The user launched it: no longer stopped (`prefix::stopped`), as Android's first launch.
    if !background && let Err(e) = prefix::stopped::set(&prefix, &manifest.package, false) {
        eprintln!(
            "W/droiduin: {}'s stopped state stays: {e}",
            manifest.package
        );
    }
    // Droiduin's own packages, before the app can ask for them (a preinstalled one's own run
    // comes from the broker, after they were).
    if !prefix::preinstalled::is_reserved(&manifest.package)
        && let Ok(framework) = prefix.framework_dir(vm_args.framework.as_deref())
    {
        let uses = crate::preinstalled::shared_uses(
            &prefix,
            &manifest.package,
            manifest.permissions.clone(),
        );
        crate::preinstalled::ensure(&prefix, &framework, &uses);
    }
    let activity = match (manifest.activity.clone(), background) {
        (Some(activity), _) => activity,
        (None, true) => String::new(),
        (None, false) => {
            return Err(format!(
                "{}: no launcher activity: it is not an app",
                manifest.package
            )
            .into());
        }
    };
    let data_dir = prefix.data_dir(&manifest.package);
    if let Some(id) = &intent.shortcut {
        intent.args = shortcuts::intent(&apk, &data_dir, id)?;
    }
    let mut sandbox = Sandbox::new(&prefix, &manifest.package)?;
    let exposed = sandbox.expose_running(&mut intent);
    // One process per package: a running one gets the intent instead.
    let mut message = vec![env::var("XDG_ACTIVATION_TOKEN").unwrap_or_default()];
    message.extend(intent.args.iter().cloned());
    let primary = match instance::claim(&data_dir, APP_INSTANCE, &message)? {
        Instance::Primary(p) => p,
        Instance::Forwarded(reply) => {
            eprintln!("I/droiduin: {} is running: {reply}", manifest.package);
            return Ok(());
        }
    };
    // This run's end replaces the last one's record (see `supervisor::finish`).
    let last_exit = prefix.last_exit(&manifest.package);
    let _ = fs::remove_file(&last_exit);
    // Error reports a run that never finished left belong to no crash of this one.
    let jvm_error = prefix.jvm_error_file(&manifest.package);
    for report in crate::crash::reports(&jvm_error) {
        let _ = fs::remove_file(report);
    }
    if !exposed {
        sandbox.expose(&mut intent);
    }
    let document_mounts = sandbox.expose_documents();
    let mut scope = None;
    let mut log_file = None;
    if log {
        let path = prefix.log_file(&manifest.package);
        match crate::app_log::open(&path) {
            Ok(file) => {
                eprintln!(
                    "I/droiduin: {} log (droiduin {}), started at {} (Unix time), {}",
                    manifest.package,
                    crate::VERSION,
                    launched.as_secs(),
                    match verbose() {
                        true => "full",
                        false => "warnings and errors only",
                    }
                );
                log_file = Some(file);
            }
            Err(e) => eprintln!("W/droiduin: no log at {}: {e}", path.display()),
        }
        // Asked for here, made before the first process starts (below), so they all follow.
        scope = crate::app_scope::enter(&manifest.package);
    }
    // The log file is this run's only once it opened it: without, it is an earlier run's.
    let logged = log_file.is_some();
    supervisor::record_exit(supervisor::ExitRecord {
        path: last_exit.clone(),
        log: logged.then(|| prefix.log_file(&manifest.package)),
        jvm_error,
        crash_report: prefix.crash_report(&manifest.package),
    });
    let framework = prefix.framework_dir(vm_args.framework.as_deref())?;
    let headless = vm_args.opts.iter().any(|o| o == "-Ddroiduin.headless=1")
        || env::var_os("WAYLAND_DISPLAY").is_none();
    // Installs the app makes (its PackageInstaller, through the sandbox host) use the same
    // framework (see `install::install_for`).
    // SAFETY: the process is single-threaded here (no other thread reads the environment).
    unsafe {
        env::set_var(install::FRAMEWORK_ENV, &framework);
        for (name, value) in ANDROID_ENVIRONMENT {
            env::set_var(name, value);
        }
        // A headless run renders nowhere, and says so: the display environment its broker
        // connection carries (the apps the broker starts for it run headless too) and its
        // helpers' have no display.
        if headless {
            env::remove_var("WAYLAND_DISPLAY");
            env::remove_var("DISPLAY");
        }
    }
    let app_dir = prefix.app_dir(&manifest.package);
    let libraries = manifest.library_jars(&framework)?;
    let class_path = class_path(&framework, &libraries);

    let mut jar = AppJar::check(&apk, &app_dir, &libraries)?;
    // A run that translates records the AOT cache at once (`cds`), as when it translated
    // in its own VM.
    let translated = !jar.current;
    if translated {
        // Here, by a process of its own: the sandbox shows the app dir read-only.
        let paths = [framework.display().to_string(), apk.display().to_string()];
        install::cli(&["translate-app", &paths[0], &paths[1]])?;
        jar = AppJar::check(&apk, &app_dir, &libraries)?;
    }
    fs::create_dir_all(&app_dir)?;
    install::extract_native_libs(&apk, &app_dir)?;
    crate::components::ensure(&apk, &app_dir);
    install::link_lib_dir(&app_dir, &data_dir)?;
    // The app's temporary files' dir (`TMPDIR`, `java.io.tmpdir`), before anything uses it.
    fs::create_dir_all(data_dir.join("cache"))?;
    crate::app_locales::ensure(&apk, &manifest, &app_dir);

    let java_home = match &vm_args.lib {
        Some(lib) => jvm::home_of(lib)
            .ok_or("--vm: not a JDK's libjvm.so")?
            .to_owned(),
        None => jvm::find_java_home()?,
    };
    let libjvm = match &vm_args.lib {
        Some(lib) => lib.clone(),
        None => jvm::find_libjvm()?,
    };
    // Before the cache, which would otherwise record for a JDK that cannot run the app.
    jvm::check_version(&java_home)?;
    // Ahead of the command line's options, so a `-J-Xmx` there wins; it shapes the cache.
    if let Some(opt) = raised_heap(&prefix, &manifest.package) {
        vm_args.opts.insert(0, opt);
    }
    // An app that uses the arm64 bridge (below) has its heap above the bridge's window; it
    // shapes the cache too.
    let bridge = crate::arm64_bridge::for_app(&app_dir);
    if bridge.is_some() {
        vm_args
            .opts
            .insert(0, crate::arm64_bridge::HEAP_BASE.to_owned());
    }
    // The first process this run starts (`aot-cache live`, below, then the sandbox's).
    if let Some(scope) = scope {
        scope.finish();
    }
    // In the cgroup it stays in: the processes it starts, and the app's cgroup namespace,
    // take this one's.
    sandbox::limits::apply(&manifest.package);
    // In the app's scope, before anything of the app starts (`app_log`).
    if let Some(file) = log_file {
        crate::app_log::start(file, verbose());
    }
    let aot = cds::AotCache::new(
        &app_dir,
        &java_home,
        &class_path,
        &jar.path,
        &vm_args.opts,
        Some(&framework),
    );
    let mut cds = aot.opts(jar.current && !translated, headless)?;
    if let Some(recorded) = cds.recorded.take() {
        supervisor::recording(recorded);
    }
    let mut opts = Vec::new();
    // Wall-clock launch time, for the framework's time-to-first-frame log.
    opts.push(format!("-Ddroiduin.launch_ms={}", launched.as_millis()));
    // The package's uid (Process.myUid); an APK file run without an install has the first
    // app uid, which no install gets (`packages::FIRST_UID`).
    let uid = packages::uid(&prefix.packages_list(), &manifest.package)
        .inspect_err(|e| eprintln!("W/droiduin: no uid for {}: {e}", manifest.package))
        .ok()
        .flatten();
    opts.push(format!(
        "-Ddroiduin.uid={}",
        uid.unwrap_or(packages::FIRST_UID - 1)
    ));
    let mut ro = vec![framework.clone()];
    for apk in crate::apk_set::app_apks(&apk)? {
        ro.push(apk.canonicalize()?);
    }
    let storage_props = sandbox.storage_props();
    // As the broker counts them (`Index::processes`). An APK run without an install is no
    // package to the broker, which then can't reach its services and providers in other
    // processes: only its activities get processes, as without an index.
    let index = system::index::Index::read(&app_dir);
    let mut processes = vec![manifest.package.clone()];
    match uid.is_none() || index.components.is_empty() {
        true => processes.extend(manifest.processes.iter().cloned()),
        false => {
            let names = index.processes(&manifest.package);
            processes.extend(names.into_iter().map(str::to_owned));
        }
    }
    // A background start for another process than the main one starts that process, not the
    // main one to pass the work on. (A running app gets the start as a launch message.)
    let named = process.filter(|_| background);
    let first = named.and_then(|name| processes.iter().position(|p| *p == name));
    let user = android_user(uid.unwrap_or(packages::FIRST_UID - 1));
    // On the host: inside, `/etc/passwd` names the app (`sandbox`).
    let hidden = app_env::Hidden::capture(&prefix.root);
    crate::keystore_key::fetch(&prefix, &manifest.package);
    let entered = sandbox.enter(sandbox::Setup {
        ro,
        jdk: &java_home,
        framework: &framework,
        user: &user,
        vm_opts: &vm_args.opts,
        headless,
        processes: &processes,
        first: first.unwrap_or(0),
        background,
        isolated: isolated.filter(|_| background),
        listener: Some(&primary),
        internet: manifest
            .permissions
            .iter()
            .any(|p| p == "android.permission.INTERNET"),
    });
    let (entered, role) = entered.map_err(|why| {
        if unread {
            notify_not_started(&prefix, &manifest.package, &why);
        }
        not_started(&manifest.package, why, &last_exit, logged)
    })?;
    crate::keystore_key::settle();
    if role.index != 0 || !role.fresh {
        cds.not_recording();
    }
    supervisor::set_recording(cds.records());
    let in_vm = VmPaths {
        mapped: entered != sandbox::Entered::Host,
        java_home: &java_home,
        framework: &framework,
    };
    opts.splice(0..0, cds.opts.iter().map(|o| in_vm.option(o)));
    let mut primary = primary;
    // An isolated process has no data dir, and no instance of its own to tell of.
    if entered == sandbox::Entered::Sandboxed
        && supervisor::isolated().is_none()
        && let Err(e) = primary.reopen(&sandbox::paths::android_path(&data_dir), APP_INSTANCE)
    {
        // Entering the sandbox closed the host's (`sandbox`): a later launch then can't
        // tell that this process is ending.
        eprintln!("W/droiduin: the instance lock is not open in the sandbox: {e}");
    }
    let primary = process_setup(role, primary, &processes, &mut opts, &mut intent)?;
    // Android's: an empty home, and the name bionic gives the app's (or isolated) uid.
    let vm_uid = supervisor::isolated().map_or(uid.unwrap_or(packages::FIRST_UID - 1), |i| i.uid);
    opts.push("-Duser.home=".to_owned());
    opts.push(format!("-Duser.name={}", android_user(vm_uid)));
    // An isolated process has no window, and a sandboxed one got its connection already.
    let headless = headless || role.start == Start::Isolated;
    if let Some(i) = supervisor::isolated()
        && entered != sandbox::Entered::Sandboxed
    {
        let conn = crate::broker::open_as(&prefix, i.uid, &manifest.package)?;
        crate::natives::binder::set_isolated(conn);
    }
    if role.start != Start::First {
        // Translated by the first process, unless that failed.
        jar = AppJar::check(&apk, &app_dir, &libraries)?;
    }
    if entered == sandbox::Entered::Host {
        opts.extend(storage_props);
    } else {
        // The framework reports the Android paths the view maps (`sandbox::paths`).
        opts.push("-Ddroiduin.android_paths=1".into());
    }
    // The app's native library directory (ApplicationInfo.nativeLibraryDir,
    // `/data/app/<pkg>/lib/x86_64`, or `arm64` when the bridge runs all its code), where
    // droiduin.runtime.ProcessLauncher runs bionic executables through exec-native. As in
    // bionic's app namespace, `DT_NEEDED` entries and `dlopen` by name always look there,
    // also for libraries loaded from elsewhere before any from it (Facebook's superpack
    // libraries that need libbreakpad.so).
    // An app that uses the arm64 bridge may load arm64 libraries; when all its native code
    // runs through it, its process is an arm64 app's (`Build.CPU_ABI`, `os.arch`,
    // `ApplicationInfo.primaryCpuAbi`), as ART's native bridge makes it, and is told of no
    // other ABI (`crate::device`).
    let bridged = bridge.is_some();
    let arm_only = bridge.is_some_and(|b| b.whole);
    if bridged {
        crate::arm64_bridge::enable();
    }
    if arm_only {
        opts.push(format!("-Ddroiduin.app_abi={}", crate::arm64_bridge::ABI));
    }
    // Other apps' `primaryCpuAbi`, which `ro.product.cpu.abi` isn't in an ARM-only process.
    opts.push(format!("-Ddroiduin.host_abi={}", crate::device::ABI));
    let native_lib_dir = sandbox::paths::android_path(&install::native_library_dir(&app_dir));
    crate::ndk::add_search_dirs(native_lib_dir.as_os_str());
    opts.push(format!(
        "-Ddroiduin.native_lib_dir={}",
        native_lib_dir.display()
    ));
    if entered == sandbox::Entered::Sandboxed {
        crate::natives::documents::set_mounts(document_mounts);
    }
    // The app's environment and working directory (`app_env`), before anything reads them.
    let cache = app_dir.join(sandbox::APP_CACHE);
    let mut dirs = match entered {
        sandbox::Entered::Sandboxed => {
            prefix::set_process_root(prefix.root.clone());
            app_env::Dirs::sandboxed(sandbox::paths::android_path(&cache))
        }
        _ => app_env::Dirs::host(&prefix.root, cache),
    };
    // As ActivityThread.setupGraphicsSupport: temporary files in the app's cache dir
    // (Context.getCacheDir), for native code (TMPDIR, which the programs it starts inherit)
    // and Java (java.io.tmpdir); not in isolated processes. Here, as every process of the
    // app starts, before the VM reads its environment.
    if supervisor::isolated().is_none() {
        let tmp = sandbox::paths::android_path(&data_dir.join("cache"));
        opts.push(format!("-Djava.io.tmpdir={}", tmp.display()));
        dirs.tmp = Some(tmp);
    }
    app_env::apply(&dirs, &hidden);
    let name = match supervisor::isolated() {
        Some(i) => format!("{}:{}", manifest.package, i.name),
        None => processes[role.index].clone(),
    };
    // A native crash (`crash`): no core dump, and the JVM's fatal error report (hs_err),
    // which by default goes to the working directory, the sandbox's `/`, and is lost with
    // it: in the app's data dir, one per process, from where the run moves it to the logs
    // (`supervisor::finish`); none in an isolated process. `-J` options override both.
    let report = prefix.jvm_error_file(&manifest.package);
    let seen = sandbox::paths::android_path(&report);
    let report = supervisor::isolated()
        .is_none()
        .then_some((report.as_path(), seen.as_path()));
    opts.extend(crate::crash::prepare(&name, report, &vm_args.opts));
    app_env::set_command_line(&name);
    env::set_current_dir("/")?;
    // Before any driver loads, in this process and its helpers.
    // SAFETY: the process is single-threaded here (no other thread reads the environment).
    if let Some(gpu) = unsafe { gpu_driver::select() }
        && verbose()
    {
        eprintln!("I/droiduin: GPU drivers for {gpu}");
    }
    // SAFETY: as above.
    match unsafe { gpu_driver::wayland_platform::select() } {
        Some(WaylandPlatform::EglWayland(list)) if verbose() => {
            eprintln!("I/droiduin: NVIDIA EGL Wayland platform egl-wayland ({list})");
        }
        Some(WaylandPlatform::Wayland2Only) => eprintln!(
            "W/droiduin: NVIDIA's EGL has egl-wayland2 only, which leaves sRGB window surfaces \
             unencoded: games in linear color space (Unity's) look dark; install egl-wayland"
        ),
        _ => {}
    }
    // The environment is final here: its helpers' too.
    crate::webview::launcher::environment();
    // Threads only from here: entering the sandbox needs a single-threaded process.
    let settings = live_settings::start(&prefix.root);
    if !headless {
        crate::display::prewarm();
    }
    opts.extend(vm_args.opts);
    let t0 = Instant::now();
    let libraries: Vec<PathBuf> = libraries.iter().map(|l| in_vm.path(l)).collect();
    let class_path = self::class_path(&in_vm.path(&framework), &libraries);
    let vm = app_vm(
        &in_vm.path(&framework),
        &class_path,
        Some(&in_vm.path(&libjvm)),
        opts,
    )?;
    let t_vm = t0.elapsed();

    let t0 = Instant::now();
    let cached = jar.current;
    jar.update(&JvmClassInfo::with_vm(&vm, &class_path))?;
    eprintln!(
        "I/droiduin: JVM start {} ms ({}), translate {} ms ({})",
        t_vm.as_millis(),
        cds.summary,
        t0.elapsed().as_millis(),
        if cached { "cached" } else { "cold" },
    );

    let t0 = Instant::now();
    let settings_took = settings
        .join()
        .map_err(|_| "the settings thread panicked")?;
    if verbose() {
        eprintln!(
            "I/droiduin: settings {} us (waited {} us)",
            settings_took.as_micros(),
            t0.elapsed().as_micros()
        );
    }
    // Before the framework initializes android.os.Build, which reads it once.
    live_settings::set_package(manifest.package.clone());
    // The device lists arm64-v8a too when ARM translation is usable, and alone for an app
    // that runs through it whole.
    let arm = bridged
        || live_settings::with(|s| crate::arm64_bridge::installed_with(Some(&s.store)).is_some())
            == Some(true);
    crate::device::init(
        live_settings::with(|s| s.permissions.device(&manifest.package)).unwrap_or_default(),
        arm,
        arm_only,
    );

    let mut launcher_args = vec![
        manifest.package,
        activity,
        sandbox::paths::android_path(&apk.canonicalize()?)
            .display()
            .to_string(),
        // The framework's own (host) path of the prefix: it tells the app the Android one.
        data_dir.display().to_string(),
        manifest.application.unwrap_or_default(),
        format!("0x{:08x}", manifest.theme),
        manifest.label,
        in_vm.path(&jar.path).display().to_string(),
    ];
    launcher_args.extend(intent.args);
    let launcher_args: Vec<&String> = launcher_args.iter().collect();
    let mut env = vm.get_env()?;
    if let Some(primary) = primary {
        launch::serve(primary, env.get_java_vm()?);
    }
    live_settings::attach_vm(env.get_java_vm()?);
    exec::run_main(&mut env, LAUNCHER_CLASS, &launcher_args)?;
    exit_vm(&mut env)
}

/// The error of a run that did not start `package` (its sandbox could not be set up:
/// `sandbox::refusal`), after recording `why` as its last exit at `record`, for the hub (also
/// of a launch from the app menu, which shows no terminal); `logged`: the run opened its log.
fn not_started(package: &str, why: String, record: &Path, logged: bool) -> String {
    let exit = prefix::last_exit::LastExit {
        status: 1,
        reason: Some(why.clone()),
        logged,
    };
    if let Err(e) = exit.write(record) {
        eprintln!("W/droiduin: exit not recorded at {}: {e}", record.display());
    }
    format!("{package}: {why}")
}

/// Whether this run's errors reach someone: its stderr is a terminal or a pipe.
fn errors_read() -> bool {
    use std::{io::IsTerminal as _, os::unix::fs::FileTypeExt as _};
    std::io::stderr().is_terminal()
        || fs::metadata("/proc/self/fd/2").is_ok_and(|m| m.file_type().is_fifo())
}

/// Tells the desktop that `package` didn't start, and why (`why`, a `sandbox::refusal`: the
/// cause and the way out, its page in the hub), for a run whose errors nobody reads: a
/// notification of Droiduin's own through the desktop's notification server; nothing
/// without one.
fn notify_not_started(prefix: &Prefix, package: &str, why: &str) {
    use crate::natives::notifications;
    let label = crate::consent::label(prefix, package);
    let summary = format!("{label} didn't start");
    let body = prefix::last_exit::not_started(why).unwrap_or_else(|| why.to_owned());
    let hints = vec![("urgency", dbus_lite::Arg::Byte(1))];
    let app_id = crate::desktop::app_id(package);
    match notifications::connect().and_then(|mut conn| {
        notifications::notify_own(&mut conn, &app_id, [&summary, &body], hints, -1)
    }) {
        Ok(_) => eprintln!("I/droiduin: {package} didn't start: told the desktop"),
        Err(e) => eprintln!("I/droiduin: {package} didn't start, the desktop not told: {e}"),
    }
}

/// The paths the app's VM uses for host paths (see `sandbox::paths`): where the sandbox maps
/// Android's paths, the JDK and framework dir at Android's (`sandbox::paths::JDK`,
/// `FRAMEWORK`) and the prefix's at theirs; without namespaces the host paths themselves.
struct VmPaths<'a> {
    mapped: bool,
    java_home: &'a Path,
    framework: &'a Path,
}

impl VmPaths<'_> {
    fn path(&self, host: &Path) -> PathBuf {
        if !self.mapped {
            return host.to_owned();
        }
        if let Ok(rest) = host.strip_prefix(self.framework) {
            return Path::new(sandbox::paths::FRAMEWORK).join(rest);
        }
        if let Ok(rest) = host.strip_prefix(self.java_home) {
            return Path::new(sandbox::paths::JDK).join(rest);
        }
        sandbox::paths::android_path(host)
    }

    /// VM option `opt` with the path it names, if any (`-XX:AOTCache=<path>`), mapped.
    fn option(&self, opt: &str) -> String {
        match opt.split_once('=') {
            Some((name, value)) if value.starts_with('/') => {
                format!("{name}={}", self.path(Path::new(value)).display())
            }
            _ => opt.to_owned(),
        }
    }
}

/// The name Android's bionic gives `uid` (`AID_APP_START` 10000 on: `u<user>_a<n>`;
/// isolated ones, `AID_ISOLATED_START` 90000 on: `u<user>_i<n>`), which `user.name` and the
/// sandbox's `/etc/passwd` report.
fn android_user(uid: u32) -> String {
    let (user, app) = (uid / 100_000, uid % 100_000);
    match app {
        90_000.. => format!("u{user}_i{}", app - 90_000),
        _ => format!("u{user}_a{}", app.saturating_sub(10_000)),
    }
}

/// Caps the C library's malloc arenas at 8 for this process and the app processes it forks
/// (the VM runs in them, through JNI); set before any thread starts. glibc otherwise gives
/// threads up to 8 arenas per CPU, and each keeps its own free memory: the VM's compiler and
/// GC threads, Skia, the driver and the app's own threads spread over dozens. Settled RSS
/// (`tests/bench/memory.sh --gpu --use`, medians, with [`VM_FLAGS`]): Markor 242 -> 237 MB,
/// Feeder 315 -> 307, NewPipe 340 -> 331; first frame and scroll frame times unchanged. Fewer
/// arenas save more (2: -6 / -19 / -20 MB) but slow allocation-bound parallel work, such as
/// a translation this process makes when the app's jar is stale (NewPipe 0.50 s; 2 arenas
/// 0.75 s, 4 0.60 s, 8 0.53 s). Setting `MALLOC_ARENA_MAX` from here would be too late: glibc
/// reads it before `main`.
///
/// Also fixes the size from which an allocation gets its own mapping at 256 KiB. glibc
/// starts at 128 KiB and raises that to the size of each such block freed (up to 32 MB), so
/// soon the big, short-lived buffers (decoded pictures, codec buffers, bitmaps) come from
/// the arenas, which keep them when freed and fragment. With own mappings they go back to
/// the kernel at `free`. Four video decoders alive, one replaced each second beside a
/// playing one (the codec test's PlaybackActivity, 30 s): free memory kept 194-271 -> 12-17
/// MB; NewPipe playing: 85 -> 45 MB, RSS 370 -> 355. Decode and render times per frame, CPU
/// and scroll frame times (`tests/bench/scroll.sh`) unchanged.
///
/// Measured and not adopted, on video playing beside decoders replaced each second and twelve
/// threads churning bitmaps and direct buffers (`tests/bench/churn.sh`, 120 s, resident
/// 531-546 MB as is): 2, 4 or glibc's own number of arenas (541, 534, 518 MB, the last with
/// trims of up to 95 ms), own mappings from 128, 64 or 32 KiB (531, 521, 522 MB),
/// `M_TRIM_THRESHOLD` 128 KiB with no `M_TOP_PAD` (549 MB): all within the spread between
/// runs. The VM's trim every 5 s (`VM_FLAGS`) is what keeps freed arena memory from staying
/// resident (575 MB without it; every second: 553 MB). jemalloc and tcmalloc preloaded, as
/// packaged: 998 and 816 MB.
fn tune_malloc() {
    // SAFETY: plain libc calls with valid parameters; no other thread runs yet.
    unsafe {
        libc::mallopt(libc::M_ARENA_MAX, 8);
        libc::mallopt(libc::M_MMAP_THRESHOLD, 256 * 1024);
    }
}

/// Readies app process `role` (see `supervisor`) before its VM starts: its VM options, the
/// activation token for its first window, and the intent of the desktop launch that started
/// it. Returns the launch socket for the main process to serve.
fn process_setup(
    role: Role,
    primary: Primary,
    processes: &[String],
    opts: &mut Vec<String>,
    intent: &mut launch::Intent,
) -> Result<Option<Primary>> {
    opts.push(format!("-Ddroiduin.processes={}", processes.join(",")));
    opts.push(format!("-Ddroiduin.process={}", role.index));
    if let Some(isolated) = supervisor::isolated() {
        // Later options win: the isolated uid over the app's.
        opts.push(format!("-Ddroiduin.uid={}", isolated.uid));
        opts.push(format!("-Ddroiduin.process.isolated={}", isolated.name));
        opts.push("-Ddroiduin.headless=1".to_owned());
        // It attaches to droiduin-system, which binds its service.
        intent.args = vec!["--background".to_owned()];
        // SAFETY: the process is single-threaded here (no other thread reads the environment).
        unsafe { env::remove_var("XDG_ACTIVATION_TOKEN") };
        return Ok(None);
    }
    if role.start == Start::First {
        // The supervisor keeps the launch socket while no main process runs.
        return Ok((role.index == 0).then_some(primary));
    }
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH);
    opts.push(format!(
        "-Ddroiduin.launch_ms={}",
        now.unwrap_or_default().as_millis()
    ));
    let token = match role.start {
        Start::Launch => {
            let request = supervisor::take_launch().ok_or("no launch to take")?;
            let token = request.message.first().cloned().unwrap_or_default();
            intent.args = request.message.get(1..).unwrap_or_default().to_vec();
            let _ = request.reply("delivered");
            token
        }
        Start::Again => {
            intent.args.clear();
            String::new()
        }
        _ => {
            let (token, kind) = supervisor::first_envelope()?;
            opts.push(format!("-Ddroiduin.process.envelope={kind}"));
            token
        }
    };
    // SAFETY: the process is single-threaded here (no other thread reads the environment).
    unsafe {
        match token.is_empty() {
            true => env::remove_var("XDG_ACTIVATION_TOKEN"),
            false => env::set_var("XDG_ACTIVATION_TOKEN", token),
        }
    }
    Ok((role.index == 0).then_some(primary))
}

/// The environment Android's init gives every process (`init.environ.rc`), which apps and
/// their native code read with `getenv` (NetEase's app protection builds a `std::string`
/// from `getenv("ANDROID_ROOT")` unchecked). The paths are those the sandbox provides or,
/// for the APEX roots, Android's fixed ones. Not set: the class path variables
/// (`BOOTCLASSPATH`, ...), which would name jars that do not exist here.
///
/// Spec reference: AOSP `system/core/rootdir/init.environ.rc.in` @ android-15.0.0_r36.
const ANDROID_ENVIRONMENT: [(&str, &str); 10] = [
    ("ANDROID_BOOTLOGO", "1"),
    ("ANDROID_ROOT", "/system"),
    ("ANDROID_ASSETS", "/system/app"),
    ("ANDROID_DATA", "/data"),
    ("ANDROID_STORAGE", "/storage"),
    ("ANDROID_ART_ROOT", "/apex/com.android.art"),
    ("ANDROID_I18N_ROOT", "/apex/com.android.i18n"),
    ("ANDROID_TZDATA_ROOT", "/apex/com.android.tzdata"),
    ("EXTERNAL_STORAGE", "/sdcard"),
    ("ASEC_MOUNTPOINT", "/mnt/asec"),
];

/// Set (to `1`) while detailed logs are on, for the app's processes and helpers.
const VERBOSE_ENV: &str = "DROIDUIN_VERBOSE";

/// Turns detailed logs on for this process and the ones it starts (`on`), or leaves them as
/// the environment says (an inherited `DROIDUIN_VERBOSE=1` keeps them on).
fn set_verbose(on: bool) {
    if on {
        // SAFETY: the process is single-threaded here (no other thread reads the environment).
        unsafe { env::set_var(VERBOSE_ENV, "1") };
    }
}

/// Whether detailed logs are on (see `run`): Droiduin's own diagnostic lines (window and
/// input events, frame and media statistics, timings) print only then. Warnings, errors and
/// one-time notes useful in any report always print.
pub(crate) fn verbose() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| env::var_os(VERBOSE_ENV).is_some_and(|v| v == "1"))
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

/// The `-Xmx` option of `package`'s raised memory limit (`settings::heap`), as the user
/// chose it on its hub page and this machine allows; `None` for the default (in
/// [`VM_FLAGS`]).
fn raised_heap(prefix: &Prefix, package: &str) -> Option<String> {
    let chosen = settings::Permissions::load(&settings::permissions_path(&prefix.root))
        .inspect_err(|e| eprintln!("W/droiduin: permissions: {e}"))
        .ok()?
        .max_heap(package);
    let mb = settings::heap::limit(chosen, settings::heap::ram_mb());
    (mb != settings::heap::DEFAULT_MB).then(|| format!("-Xmx{mb}m"))
}

/// The class path of an app's VM: `framework/framework.jar`, then the jars of the shared
/// `libraries` it uses (the framework's `ApplicationInfo.sharedLibraryFiles` reads them back
/// from it).
pub(crate) fn class_path(framework: &Path, libraries: &[PathBuf]) -> OsString {
    let mut path = framework.join("framework.jar").into_os_string();
    for jar in libraries {
        path.push(":");
        path.push(jar);
    }
    path
}

/// The tuning options every app VM starts with, before the `-J` ones (which override them).
/// They shape the AOT cache too, so `cds` names and creates it with them.
///
/// - `-Xmx512m`: the app's memory limit (`settings::heap::DEFAULT_MB`), Android's `largeHeap`
///   size, unless the user raised it ([`raised_heap`]). The JVM's default is a quarter of
///   RAM (16 GB here): libraries that size caches from `Runtime.maxMemory()` (an `LruCache` of
///   an eighth) could grow to gigabytes, and G1 sizes its structures for that heap.
///   ActivityManager's large memory class reports it.
/// - `-XX:MaxDirectMemorySize=64g`: direct `ByteBuffer`s are otherwise capped at the max
///   heap, which `-Xmx` just lowered to 512 MB; Android doesn't cap them. A limit, not a
///   reservation.
/// - `-XX:+ExplicitGCInvokesConcurrent`: `System.gc()` starts a concurrent G1 cycle (app
///   threads see its young pause only) instead of a full stop-the-world collection, as ART's
///   explicit GC is concurrent too. Bitmaps request one from a daemon thread when their native
///   pixels grow past the level after the last collection (`android.graphics.Bitmap`,
///   AOSP's `NativeAllocationRegistry` counterpart), so pixels of dropped bitmaps don't wait
///   for the Java heap to fill.
///
/// Measured for settled RSS (`tests/bench/memory.sh --gpu`, medians, JDK 25, 64 GB machine;
/// OpenCalc / Markor / Feeder / NewPipe at about 230 / 275 / 395 / 405 MB before):
/// - `-Xms16m`: G1 otherwise starts with 1/64 of RAM (~1 GB here) and touches eden regions
///   of that heap before its first collection: -7 / -10 / -21 / -17 MB, first frame and
///   scroll frame times unchanged (two or three young pauses of ~1-3 ms at startup instead
///   of none). The maximum heap, which apps read, is unchanged.
/// - No `-XX:TrimNativeHeapInterval=5000` (every 5 s a VM thread returns the C library heap's
///   free memory to the OS): [`crate::heap_trim`] does the same 5 s after looper activity and
///   every 5 s while it goes on, but not while the app sits idle. malloc otherwise keeps what
///   the process freed after a peak, mostly C2's compiler arenas (peaking at ~70 MB): -5 / -23
///   / -65 / -43 MB. A trim takes 1-1.5 ms off the app's threads; first frame and scroll frame
///   times unchanged.
/// - `-XX:-AOTRecordTraining -XX:-AOTReplayTraining` (diagnostic): the AOT cache keeps no
///   method profiles from its recording run (JEP 515), so the JIT starts from scratch as it
///   did before the cache. Replaying them compiles the recorded hot methods early, at a
///   memory cost after use (`--gpu --use`, calc / OpenCalc / Markor / Feeder / NewPipe at
///   182 / 212 / 239 / 307 / 332 MB before): -2 / -3 / -8 / -13 / -13 MB, 3 MB of it the
///   cache's resident profiles, the rest C heap. First frame unchanged (calc -4 ms, OpenCalc
///   and Markor -14, Feeder +2, NewPipe +4, all within run-to-run spread) and so are scroll
///   frame times, the first cold pass included (`tests/bench/scroll.sh`). Diagnostic flags
///   may go away in a later JDK: `-XX:+IgnoreUnrecognizedVMOptions` lets that VM start
///   without them instead of refusing every app (it also skips unknown `-J-XX:` options).
///
/// For an idle app's wakeups (context switches a second, release build, idle window). Each
/// of these service threads otherwise wakes on a timer for the life of the process, whatever
/// the app does; together they kept an idle app at 4.1-4.4 wakeups a second (calc, NewPipe and
/// LibreSudoku, shown or hidden; Ryzen AI 9 HX 370 laptop), 0.6-0.7 with these and [`crate::heap_trim`]. What
/// remains has no flag: the compiler threads' 5 s wait for work and HotSpot's arena chunk
/// pool cleaner (every 5 s), 0.2 a second each:
/// - `-XX:AsyncDeflationInterval=60000` (diagnostic): the monitor deflation thread checks
///   whether inflated monitors pass `MonitorUsedDeflationThreshold` (90% of 1024 per thread)
///   every minute instead of every second. It deflates every minute regardless
///   (`GuaranteedAsyncDeflationInterval`), and at once when the VM asks for it, so only the
///   memory of an app that inflates monitors by the ten thousand waits longer: 1 wakeup a
///   second fewer than the 1000 ms used before (4 fewer than HotSpot's 250).
/// - `-XX:ServiceThreadCleanupInterval=60000` (diagnostic): the service thread looks every
///   minute instead of every second for cleanup work nobody woke it for (empty blocks of JNI
///   handle storage, old oop map cache entries); everything else wakes it: 1 a second fewer.
/// - `-XX:G1PeriodicGCInterval=3155760000000` (100 years: off, as the default 0 is): with 0,
///   G1's service thread still checks every second whether the flag was set at run time
///   (it is manageable): 1 a second fewer.
/// - `-XX:-G1UseConcRefinement` (diagnostic): no concurrent refinement thread. While a few
///   dirty cards wait (below its threshold) after the last collection, it checks them 20
///   times a second, indefinitely in an idle app (AntennaPod, Feeder, NewPipe: 20 of ~24
///   wakeups a second); the cards are refined in the next young pause instead. Pauses over
///   `tests/bench/scroll.sh` runs stay at 0-2.5 ms in all (lists, views-list, libresudoku),
///   frame times unchanged.
///
/// Measured and not adopted: a periodic GC (`-XX:G1PeriodicGCInterval` of seconds or minutes:
/// its concurrent cycles grow and touch a small heap: +2..6 MB), `-XX:+UseCompactObjectHeaders`
/// (live heaps are 13-25 MB, so it saves nothing; the AOT cache grows 2-3 MB),
/// `-XX:G1HeapRegionSize=2m` and `-Xms8m`/`32m`/`64m` (no better than 16m),
/// `-XX:-AOTClassLinking` (NewPipe's first frame +46 ms for -8 MB),
/// `-XX:ArchiveRelocationMode=0`. The VM otherwise maps the AOT cache at a random
/// address and patches its pointers, which writes nearly every page: 16-46 MB of it becomes
/// the process's own memory. Mapped where it was created, its read-only half stays page cache
/// (shared by the app's processes, reclaimable): -8 / -12 / -15 / -20 / -23 MB anonymous,
/// RSS and PSS unchanged for one process, but NewPipe's first frame +10-13 ms (the page faults
/// that relocation took on its worker threads land on the app's), still +5 with the cache
/// prefaulted (`MADV_POPULATE_WRITE`) on 4 threads after the VM starts. Earlier, on calc and
/// for startup: `-XX:+UseSerialGC` (raised RSS), `-XX:TieredStopAtLevel=1` (46% slower CPU
/// work), `-XX:-UsePerfData`, `-Xss256k`, `-XX:MaxMetaspaceSize`.
pub(crate) const VM_FLAGS: &[&str] = &[
    "-Xmx512m",
    "-XX:MaxDirectMemorySize=64g",
    "-XX:+ExplicitGCInvokesConcurrent",
    "-Xms16m",
    "-XX:+IgnoreUnrecognizedVMOptions",
    "-XX:+UnlockDiagnosticVMOptions",
    "-XX:-AOTRecordTraining",
    "-XX:-AOTReplayTraining",
    "-XX:AsyncDeflationInterval=60000",
    "-XX:ServiceThreadCleanupInterval=60000",
    "-XX:G1PeriodicGCInterval=3155760000000",
    "-XX:-G1UseConcRefinement",
];

/// Starts a VM with `class_path` (see [`class_path`]; apps load through their own class
/// loader), with the framework resources beside it, then [`VM_FLAGS`], then `opts`.
pub(crate) fn app_vm(
    framework: &Path,
    class_path: &OsString,
    lib: Option<&Path>,
    opts: Vec<String>,
) -> Result<JavaVM> {
    let mut all = vec![
        format!("-Djava.class.path={}", class_path.display()),
        // Resources load lazily; a missing framework-res.apk only fails apps that use them.
        format!(
            "-Ddroiduin.framework_res={}",
            framework.join("framework-res.apk").display()
        ),
        // Bundled fonts (framework/fonts/build.sh); without them text uses the system fonts.
        format!("-Ddroiduin.fonts={}", framework.join("fonts").display()),
        // http: URLs use droiduin.security.http.Handler, which honors the app's cleartext
        // traffic policy; the JDK loads it at the first http: URL (see export_jdk_internals).
        "-Djava.protocol.handler.pkgs=droiduin.security".to_owned(),
        // Android's HttpURLConnection (OkHttp) lets apps set Host and other restricted headers
        // (HTTP-DNS clients connect to an IP and pass the domain in Host); the JDK drops them
        // unless this property is set.
        "-Dsun.net.http.allowRestrictedHeaders=true".to_owned(),
        // The device's kernel, as uname and /proc say, not the host's.
        format!("-Dos.version={}", crate::device::KERNEL_RELEASE),
    ];
    all.extend(VM_FLAGS.iter().map(|f| f.to_string()));
    all.extend(opts);
    let lib = match lib {
        Some(lib) => lib.to_owned(),
        None => jvm::find_libjvm()?,
    };
    let vm = jvm::create_vm(&lib, &all)?;
    let mut env = vm.get_env()?;
    open_java_base(&mut env)?;
    export_jdk_internals(&mut env)?;
    Ok(vm)
}

/// Opens java.base's `java.*` and `javax.*` packages to every unnamed module (the framework's
/// and the apps' class loaders), as `--add-opens` would: Android has no module
/// encapsulation, and apps reflect into core classes' private members (microG swaps
/// `KeyStore.keyStoreSpi`, libraries read `Thread`, `Throwable` or collection fields). The
/// JDK's own internal packages (`jdk.internal.*`, `sun.*`), which Android doesn't have, stay
/// closed. No sun.misc.Unsafe path opens with this: `jdk.unsupported` opens that one already,
/// and the translator's redirects keep apps off it.
///
/// At run time through JNI, which calls `Module`'s package-private method without access
/// checks, rather than as VM options: any `--add-opens` turns off the AOT cache's archived
/// module graph ("full module graph: disabled", `-Xlog:cds`) and the class linking built on
/// it. 58 packages on JDK 25: 0.6-0.7 ms per launch (release build, calc headless; time to
/// Resumed unchanged).
fn open_java_base(env: &mut JNIEnv) -> Result<()> {
    use jni::{
        objects::{JObjectArray, JString},
        signature::{Primitive, ReturnType},
        sys::jvalue,
    };
    env.with_local_frame(16, |env| -> jni::errors::Result<()> {
        let object = env.find_class("java/lang/Object")?;
        let base = env
            .call_method(&object, "getModule", "()Ljava/lang/Module;", &[])?
            .l()?;
        let packages = env
            .call_method(&base, "getPackages", "()Ljava/util/Set;", &[])?
            .l()?;
        let packages = JObjectArray::from(
            env.call_method(&packages, "toArray", "()[Ljava/lang/Object;", &[])?
                .l()?,
        );
        let open = env.get_method_id(
            "java/lang/Module",
            "implAddOpensToAllUnnamed",
            "(Ljava/lang/String;)V",
        )?;
        for i in 0..env.get_array_length(&packages)? {
            let name = JString::from(env.get_object_array_element(&packages, i)?);
            let wanted = {
                let s = env.get_string(&name)?;
                let s = s.to_bytes();
                s.starts_with(b"java.") || s.starts_with(b"javax.")
            };
            if wanted {
                // SAFETY: `open` is Module's (String)void method and `base` a Module.
                unsafe {
                    env.call_method_unchecked(
                        &base,
                        open,
                        ReturnType::Primitive(Primitive::Void),
                        &[jvalue { l: name.as_raw() }],
                    )
                }?;
            }
            env.delete_local_ref(name)?;
        }
        Ok(())
    })?;
    Ok(())
}

/// Exports two JDK internal packages to the framework's module only (the system class
/// loader's unnamed module; apps' class loaders stay without them):
/// - `sun.net.www.protocol.http`: the framework's `http:` handler extends the JDK's handler
///   and connection classes to check the app's cleartext traffic policy before connecting
///   (`framework/jdk-http`);
/// - `jdk.internal.ref`: `android.system.SystemCleaner` is the JDK's common cleaner, so the
///   process runs one cleaner thread.
///
/// Through JNI as [`open_java_base`], whose calls already made the method's path ready:
/// microseconds.
fn export_jdk_internals(env: &mut JNIEnv) -> Result<()> {
    use jni::{
        signature::{Primitive, ReturnType},
        sys::jvalue,
    };
    env.with_local_frame(8, |env| -> jni::errors::Result<()> {
        let object = env.find_class("java/lang/Object")?;
        let base = env
            .call_method(&object, "getModule", "()Ljava/lang/Module;", &[])?
            .l()?;
        let loader = env
            .call_static_method(
                "java/lang/ClassLoader",
                "getSystemClassLoader",
                "()Ljava/lang/ClassLoader;",
                &[],
            )?
            .l()?;
        let framework = env
            .call_method(&loader, "getUnnamedModule", "()Ljava/lang/Module;", &[])?
            .l()?;
        let export = env.get_method_id(
            "java/lang/Module",
            "implAddExports",
            "(Ljava/lang/String;Ljava/lang/Module;)V",
        )?;
        for package in ["sun.net.www.protocol.http", "jdk.internal.ref"] {
            let name = env.new_string(package)?;
            // SAFETY: `export` is Module's (String, Module)void method and `base` a Module.
            unsafe {
                env.call_method_unchecked(
                    &base,
                    export,
                    ReturnType::Primitive(Primitive::Void),
                    &[
                        jvalue { l: name.as_raw() },
                        jvalue {
                            l: framework.as_raw(),
                        },
                    ],
                )
            }?;
            env.delete_local_ref(name)?;
        }
        Ok(())
    })?;
    Ok(())
}

/// Ends the process through `System.exit(0)`, so the VM runs its exit work, where the
/// framework left that to it: the app process ends itself as Android kills one
/// (`droiduin.app.Processes.end`) but where frame stats are written at exit (a shutdown hook).
fn exit_vm(env: &mut JNIEnv) -> Result<()> {
    env.call_static_method("java/lang/System", "exit", "(I)V", &[JValue::Int(0)])?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn uids_have_android_names() {
        assert_eq!(android_user(10_000), "u0_a0");
        assert_eq!(android_user(10_123), "u0_a123");
        assert_eq!(android_user(99_001), "u0_i9001");
        assert_eq!(android_user(1_010_005), "u10_a5");
    }

    #[test]
    fn memory_limit_is_the_default_unless_raised() {
        let default = format!("-Xmx{}m", settings::heap::DEFAULT_MB);
        assert!(VM_FLAGS.contains(&default.as_str()));
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/heap");
        let _ = fs::remove_dir_all(&root);
        let prefix = Prefix { root };
        assert_eq!(raised_heap(&prefix, "a.b"), None);
        let path = settings::permissions_path(&prefix.root);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        settings::update_permissions(&path, |p| p.set_max_heap("a.b", 1024)).unwrap();
        // 1 GB is allowed on any machine with 4 GB of RAM.
        assert_eq!(raised_heap(&prefix, "a.b").as_deref(), Some("-Xmx1024m"));
        assert_eq!(raised_heap(&prefix, "c.d"), None);
        fs::remove_dir_all(&prefix.root).unwrap();
    }
}
