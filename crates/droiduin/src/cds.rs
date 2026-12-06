//! The app's ahead-of-time cache for `droiduin run` (no zygote, but a cache that makes a cold
//! VM cheap): a JDK 25 AOT cache (JEP 483, 514), which holds the JDK, framework and app
//! classes an app's runs load, already parsed, linked and partly initialized. It keeps no
//! method profiles (JEP 515), which cost memory for no measured gain (`run::VM_FLAGS`).
//!
//! Files, all in the app dir (`data/app/<pkg>/`):
//! - `aot-<id>.aot`, the cache. `<id>` hashes what HotSpot checks it against: the JDK's
//!   identity, the class path (framework.jar and the shared libraries' jars), the app's
//!   translation (`classes.jar`, rewritten when the APK or the translator changes) and the
//!   VM flags that shape it (`run::VM_FLAGS`, then `-XX:` and heap options: the app's raised
//!   memory limit, the heap's placement for an app that uses the ARM bridge
//!   (`arm64_bridge::HEAP_BASE`) and those given with `-J`; the creation gets them too; the
//!   heap's size and place decide how the VM compresses object pointers, which the cache
//!   records, and a run that compresses them otherwise rewrites its archived heap). Anything else
//!   names another file, so a stale cache is never mapped (HotSpot would print errors and run
//!   without any class sharing).
//! - `aot.aotconf`, the training data of the run that recorded it (`-XX:AOTMode=record`),
//!   which HotSpot writes when the VM exits and the creation deletes when done.
//! - `aot.recorded`: not empty once the recording process has exited by itself, its training
//!   data whole (`crate::supervisor::recording` writes it). A recording run that was killed
//!   (a stop it outlasted, a force quit, a crash of the VM) leaves it empty, and its training
//!   data, none or a part, is discarded: the next launch records again.
//! - `aot.lock`: held by a recording run for its lifetime (its waiting `run` and supervisor: a
//!   sandboxed app process gives its copy up as it enters) and by the creation.
//! - `aot.headless`: the cache was recorded headless (icon rendering, tests) and lacks the
//!   display classes, so the first live run records it again.
//! - `aot.failed`: the `<id>` whose creation failed, so launches stop recording for it.
//! - `aot.first`: the `<id>` whose first run mapped the shared base archive instead of
//!   recording, so the next launch records.
//! - `aot.log`: the last creation's output.
//! - `aot-new/`: where the creation, confined (`crate::sandbox::confine`), writes the cache
//!   before it is moved into place; the creation reads the rest of the app dir only.
//!
//! Lifecycle: a launch maps the cache when it exists. The first launch without it (for this
//! `<id>`: a new install, an update of the app, the framework or the JDK) maps the shared
//! base archive of the JDK and framework classes ([`base`]) and records nothing: a recording
//! run maps no archive at all (JDK 25), so the app's first launch would load every class
//! from the jars. Each run without the cache that doesn't record maps the base too. The next
//! launch, or the first when there is no base archive (not built yet, the run has VM flags of
//! its own, or its translation is stale and rewritten by the run), has the run's main process
//! record, its processes holding the lock, and the run starts `droiduin aot-cache` detached
//! beforehand, which waits for that lock, so the cache is created (`java -XX:AOTMode=create`,
//! at nice 10) only once the app has exited and no running app waits for it (from nothing,
//! quietly, when no main process ran or it left no training data). It names the cache from the files
//! as they are then (a run that translated the app rewrote `classes.jar`), renames it into
//! place only if they did not change meanwhile, and deletes older caches and the CDS archives
//! of older Droiduin versions. A launch while the creation runs (the app was closed just now)
//! waits for it, up to [`CREATION_WAIT`], then starts without a cache (with the base
//! archive); after a failed creation it starts without one too: the cache never fails a
//! launch. No window shows during
//! the wait: the starting window is the framework's, drawn once the VM runs.
//!
//! The training data is written as the recording process exits, after its window is gone
//! (a close hides it at once): JDK 25's `AOT.end_recording` diagnostic command could write it
//! mid-run, but the dump is a stop-the-world pause of 0.6-1.2 s for Markor or AntennaPod
//! (seconds for larger apps), which a running app would show as a freeze, and a headless
//! training run lacks the display classes (`aot.headless`). Meanwhile the ending process
//! takes no launches (`launch::stop_serving`), so a relaunch waits for it instead of being
//! lost.
//!
//! The cache has no dynamic top layer (`-XX:ArchiveClassesAtExit` over it, for the classes a
//! later run loads outside it): JDK 25's dynamic dump crashes the VM at exit (SIGSEGV in
//! `FileMapInfo::remove_bitmap_zeros`) over an AOT cache, which would change the app's exit
//! status.
//!
//! Only the **main process** records, and only the first one of a run, whether the run
//! started with it or with another process (`crate::supervisor`; a background start for a
//! service in a process of its own): another process's run loads none of the display classes
//! the main process needs, and a cache made from it would leave every launch to load them
//! unshared. The app's other processes, and a main process started again, map the cache when
//! the run began with one and the base archive otherwise ([`Opts::not_recording`]).

use std::{
    env,
    ffi::OsStr,
    fs::{self, File},
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    thread,
    time::{Duration, Instant},
};

use prefix::Prefix;

use crate::{Result, USAGE, jvm, run::VM_FLAGS, sandbox::confine};

pub(crate) mod base;

/// Prefix of the cache's file name, `aot-<id>.aot`.
const CACHE_PREFIX: &str = "aot-";

/// Where the creation writes the cache, in the app dir (see [`AotCache::create`]).
pub(crate) const CREATION_DIR: &str = "aot-new";

/// The training data of a recording run, written by its VM (see the module docs).
pub(crate) const TRAINING_DATA: &str = "aot.aotconf";

/// What an app's cache depends on: see the module docs.
pub(crate) struct AotCache {
    app_dir: PathBuf,
    java_home: PathBuf,
    class_path: PathBuf,
    app_jar: PathBuf,
    /// The `-J` options that shape the cache, also given to the creation.
    flags: Vec<String>,
    /// The shared base archive; `None` when this run's VM flags differ from its own.
    base: Option<base::Base>,
}

impl AotCache {
    /// The cache of the app in `app_dir`, whose VM runs JDK `java_home` with `class_path`
    /// (`:`-separated) and VM options `vm_opts`, and loads its classes from `app_jar`. Its
    /// runs without the cache map the base archive of the framework in `framework`, if any.
    pub(crate) fn new(
        app_dir: &Path,
        java_home: &Path,
        class_path: &OsStr,
        app_jar: &Path,
        vm_opts: &[String],
        framework: Option<&Path>,
    ) -> AotCache {
        let flags: Vec<String> = vm_opts
            .iter()
            .filter(|o| shapes_cache(o))
            .cloned()
            .collect();
        AotCache {
            app_dir: app_dir.to_owned(),
            java_home: java_home.to_owned(),
            class_path: class_path.into(),
            app_jar: app_jar.to_owned(),
            // The heap's placement for the bridge leaves the base archive usable (HotSpot
            // rewrites its archived heap's pointers, a first run's cost).
            base: framework
                .filter(|_| flags.iter().all(|f| f == crate::arm64_bridge::HEAP_BASE))
                .map(|f| base::Base::new(f, java_home)),
            flags,
        }
    }

    /// The VM option that maps the base archive, when it is built (else its build starts).
    fn base_opt(&self) -> Option<String> {
        let archive = self.base.as_ref()?.archive()?;
        Some(format!("-XX:SharedArchiveFile={}", archive.display()))
    }

    fn file(&self, name: &str) -> PathBuf {
        self.app_dir.join(name)
    }

    /// Whether the cache is being created: the training data of a run that exited lately is
    /// there. A lock held without it (or with the empty file a recording run starts with) is
    /// a recording run's, and older data means a stuck creation: neither is waited for.
    fn creating(&self) -> bool {
        fs::metadata(self.file(TRAINING_DATA)).is_ok_and(|m| {
            m.len() > 0
                && m.modified()
                    .is_ok_and(|t| t.elapsed().is_ok_and(|age| age < CREATION_FRESH))
        })
    }

    /// `aot-<id>.aot` for the files as they are now; `None` when one cannot be identified.
    fn path(&self) -> Option<PathBuf> {
        let mut id = jvm::jdk_id(&self.java_home)?;
        for entry in env::split_paths(&self.class_path).chain([self.app_jar.clone()]) {
            id.push(0);
            jvm::content_id(&entry, &mut id).ok()?;
        }
        for flag in VM_FLAGS
            .iter()
            .copied()
            .chain(self.flags.iter().map(String::as_str))
        {
            id.push(0);
            id.extend_from_slice(flag.as_bytes());
        }
        Some(self.file(&format!("{CACHE_PREFIX}{:016x}.aot", jvm::fnv1a(&id))))
    }

    /// The VM options for the processes of a run (but [`not_recording`]'s part for those that
    /// don't record), and a summary for the log. `current`:
    /// whether the app's translation is current (else this run rewrites `classes.jar`, and no
    /// cache made from the old one may be mapped). May take the lock for the lifetime of this
    /// process and those forked from it, and start the creation, or wait for one (see the
    /// module docs). The file is there when the run records: `aot.recorded`, for
    /// `crate::supervisor::recording`.
    pub(crate) fn opts(&self, current: bool, headless: bool) -> Result<Opts> {
        self.opts_waiting(current, headless, CREATION_WAIT)
    }

    /// [`Self::opts`], waiting up to `wait` for a creation in progress.
    fn opts_waiting(&self, current: bool, headless: bool, wait: Duration) -> Result<Opts> {
        let path = self.path().filter(|_| current);
        // A cache recorded headless lacks the display classes a live run loads.
        let usable = || {
            path.as_deref()
                .filter(|p| p.is_file() && (headless || !self.file("aot.headless").exists()))
        };
        let mapped = |path: &Path, waited: &str| {
            Ok(Opts::new(
                vec![format!("-XX:AOTCache={}", path.display())],
                format!("AOT cache{waited}"),
            ))
        };
        // A run without the cache that doesn't record.
        let without = |summary: String| {
            let mut opts = Opts::new(Vec::new(), summary);
            opts.map_base(self.base_opt());
            Ok(opts)
        };
        if let Some(path) = usable() {
            return mapped(path, "");
        }
        fs::create_dir_all(&self.app_dir)?;
        let lock = AotLock::open(&self.app_dir)?;
        let mut locked = lock.0.try_lock().is_ok();
        let mut waited = String::new();
        if !locked && path.is_some() && self.creating() {
            // Waiting a little beats a whole run without the cache.
            let t0 = Instant::now();
            locked = wait_for_lock(&lock.0, wait);
            waited = format!(", waited {} ms for it", t0.elapsed().as_millis());
            if let Some(path) = usable() {
                return mapped(path, &waited);
            }
        }
        let failed = fs::read_to_string(self.file("aot.failed")).ok();
        if let (Some(path), Some(failed)) = (&path, failed)
            && path.file_name().is_some_and(|n| *n == *failed)
        {
            return without(format!("no AOT cache: its creation failed{waited}"));
        }
        if !locked {
            return without(format!("no AOT cache yet: creating it{waited}"));
        }
        // The first run for this cache maps the base archive and leaves the recording to the
        // next. A stale translation, which this run rewrites, names no cache: it records.
        let base = self.base_opt();
        if let (Some(path), Some(_)) = (&path, &base)
            && self.first_run(path)
        {
            let mut opts = Opts::new(Vec::new(), FIRST_RUN.to_owned());
            opts.map_base(base);
            return Ok(opts);
        }
        let config = self.file(TRAINING_DATA);
        // An older run's training data (it was never turned into a cache) goes. The file is
        // there, empty, before the VM writes it: the sandbox shows the app dir read-only but
        // for this file.
        let _ = fs::remove_file(&config);
        if let Err(e) = File::create_new(&config) {
            eprintln!("W/droiduin: AOT cache: {}: {e}", config.display());
        }
        let started = File::create(self.file("aot.recorded"))
            .and_then(|recorded| self.create_in_background(headless).map(|()| recorded));
        let recorded = match started {
            Ok(recorded) => recorded,
            Err(e) => {
                eprintln!("W/droiduin: AOT cache: cannot start its creation: {e}");
                drop(lock);
                return without("no AOT cache".to_owned());
            }
        };
        // Held until every process of this run has exited (forked ones inherit it).
        std::mem::forget(lock);
        Ok(Opts {
            opts: vec![
                RECORD.to_owned(),
                format!("-XX:AOTConfiguration={}", config.display()),
                // Recording warns about every class it skips, into the app's log.
                "-Xlog:aot=error".to_owned(),
            ],
            summary: RECORDING.to_owned(),
            recorded: Some(recorded),
            // For the run's processes that don't record.
            base,
        })
    }

    /// Whether this is the first run for cache `path`, which then notes it (`aot.first`).
    fn first_run(&self, path: &Path) -> bool {
        let first = self.file("aot.first");
        let name = path.file_name().unwrap_or_default().as_encoded_bytes();
        if fs::read(&first).ok().as_deref() == Some(name) {
            return false;
        }
        fs::write(&first, name)
            .inspect_err(|e| eprintln!("W/droiduin: AOT cache: first run not noted: {e}"))
            .is_ok()
    }

    /// Starts `droiduin aot-cache` detached (its own process group, so a terminal's Ctrl-C
    /// to the app spares it); it logs to `aot.log`.
    fn create_in_background(&self, headless: bool) -> std::io::Result<()> {
        let log = File::create(self.file("aot.log"))?;
        let mut cmd = Command::new(crate::self_exe()?);
        cmd.arg("aot-cache")
            .arg(if headless { "headless" } else { "live" })
            .arg(&self.app_dir)
            .arg(&self.java_home)
            .arg(&self.class_path)
            .arg(&self.app_jar)
            .args(&self.flags)
            .stdin(Stdio::null())
            .stdout(log.try_clone()?)
            .stderr(log)
            .process_group(0)
            .spawn()?;
        Ok(())
    }

    /// Waits for the recording run to exit, then creates the cache from its training data
    /// (module docs).
    fn create(&self, headless: bool) -> Result<()> {
        let lock = AotLock::open(&self.app_dir)?;
        lock.0.lock()?;
        let config = self.file(TRAINING_DATA);
        let written = |file: &Path| fs::metadata(file).is_ok_and(|m| m.len() > 0);
        if !written(&config) || !written(&self.file("aot.recorded")) {
            // The recording process ended without the VM's exit work or during it (killed,
            // crashed), or none ran: no training data, or a part that would fail the creation
            // and with it every later recording.
            if fs::remove_file(&config).is_ok() {
                eprintln!("I/droiduin: AOT cache: the recording did not finish; discarded");
            }
            return Ok(());
        }
        let path = self
            .path()
            .ok_or("cannot identify the JDK or the class path")?;
        // Made in a dir of its own, the only one the creation writes, and moved into place
        // only as a regular file: a creation the training data took over could otherwise
        // write the rest of the app dir (its signers, its component index).
        let out = self.file(CREATION_DIR);
        let _ = fs::remove_dir_all(&out);
        fs::create_dir(&out)?;
        let tmp = out.join(path.file_name().unwrap_or_default());
        let t0 = Instant::now();
        // SAFETY: plain libc call; lowers this process's priority, which java inherits.
        unsafe { libc::nice(10) };
        // Confined (`sandbox::confine`): the training data is the app's VM's, which the app
        // can write, and HotSpot maps it as metadata it trusts.
        let mut ro = vec![self.java_home.clone(), self.app_dir.clone()];
        ro.extend(env::split_paths(&self.class_path).filter(|p| !p.starts_with(&self.app_dir)));
        let java = self.java_home.join("bin/java");
        let status = confine::command(&java, &ro, std::slice::from_ref(&out))?
            .env_remove("JDK_JAVA_OPTIONS")
            .arg("-XX:AOTMode=create")
            .arg(format!("-XX:AOTConfiguration={}", config.display()))
            .arg(format!("-XX:AOTCache={}", tmp.display()))
            // Exactly the class path `run::app_vm` gives apps: HotSpot checks it.
            .arg(format!("-Djava.class.path={}", self.class_path.display()))
            .args(VM_FLAGS)
            .args(&self.flags)
            .status();
        let _ = fs::remove_file(&config);
        let _ = fs::remove_file(self.file("aot.recorded"));
        let regular = fs::symlink_metadata(&tmp).is_ok_and(|m| m.file_type().is_file());
        let created = status.as_ref().is_ok_and(|s| s.success()) && regular;
        if !created || self.path().as_ref() != Some(&path) {
            let _ = fs::remove_dir_all(&out);
            if !created {
                let name = path.file_name().unwrap_or_default();
                fs::write(self.file("aot.failed"), name.as_encoded_bytes())?;
                return Err(format!("java -XX:AOTMode=create failed: {status:?}").into());
            }
            return Err("the JDK, class path or app changed during the creation".into());
        }
        fs::rename(&tmp, &path)?;
        let _ = fs::remove_dir_all(&out);
        match headless {
            true => fs::write(self.file("aot.headless"), "")?,
            false => drop(fs::remove_file(self.file("aot.headless"))),
        }
        let _ = fs::remove_file(self.file("aot.failed"));
        remove_caches(&self.app_dir, Some(&path));
        // The class data sharing archives of earlier versions: a framework base archive
        // shared by all apps, and one per app.
        if let Ok(prefix) = Prefix::from_env() {
            let _ = fs::remove_dir_all(prefix.root.join("data/dalvik-cache"));
        }
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: AOT cache: created {} ({} MB) in {} ms",
                path.display(),
                fs::metadata(&path).map_or(0, |m| m.len() >> 20),
                t0.elapsed().as_millis()
            );
        }
        Ok(())
    }
}

/// What [`AotCache::opts`] decided for a run.
pub(crate) struct Opts {
    /// The VM options of the run's processes (but [`Opts::not_recording`]'s part).
    pub(crate) opts: Vec<String>,
    /// For the log.
    pub(crate) summary: String,
    /// `aot.recorded`, when the run records.
    pub(crate) recorded: Option<File>,
    /// The option that maps the base archive, for the processes of a recording run that
    /// don't record.
    base: Option<String>,
}

impl Opts {
    fn new(opts: Vec<String>, summary: String) -> Opts {
        Opts {
            opts,
            summary,
            recorded: None,
            base: None,
        }
    }

    /// Adds `base`'s option, and says so in the summary.
    fn map_base(&mut self, base: Option<String>) {
        if let Some(base) = base {
            self.opts.push(base);
            self.summary.push_str(BASE);
        }
    }

    /// Makes these the options of an app process that does not record (any but the run's
    /// first main process): without the recording, with the base archive instead.
    pub(crate) fn not_recording(&mut self) {
        if !self.records() {
            return;
        }
        self.opts
            .retain(|o| o != RECORD && !o.starts_with("-XX:AOTConfiguration="));
        self.summary = "no AOT cache yet: this process does not record it".to_owned();
        let base = self.base.take();
        self.map_base(base);
    }

    /// Whether these options record the cache.
    pub(crate) fn records(&self) -> bool {
        self.opts.iter().any(|o| o == RECORD)
    }
}

/// What [`AotCache::opts`] says of an app's first run, which maps the base archive.
const FIRST_RUN: &str = "no AOT cache yet: its first run; the next records it";

/// What the summary of a run that maps the base archive ends with.
const BASE: &str = ", shared base archive";

/// How long a launch waits for the cache being created before it starts without one: a launch
/// right after the recording run exits waits for the rest of the creation (measured at nice 10
/// on a 16-thread desktop: calc 0.3 s, AntennaPod 0.6 s, NewPipe 0.9 s, Instagram 1.5-2 s
/// logged out and ~5 s logged in), up to twice the longest for slower machines. Without the
/// cache the whole session runs slower and larger (Instagram +120 MB).
const CREATION_WAIT: Duration = Duration::from_secs(10);

/// Training data older than this is not a creation in progress ([`AotCache::creating`]).
const CREATION_FRESH: Duration = Duration::from_secs(60);

/// A lock file (`aot.lock`, the base archive's `aot-base.lock`), unlocked when dropped. Closing it would not be enough: a process forked
/// meanwhile (another thread spawning one) shares the lock through its copy of the file
/// descriptor until it execs, so a launch or [`busy`] would see a run or creation that has
/// ended.
struct AotLock(File);

impl AotLock {
    fn open(app_dir: &Path) -> std::io::Result<AotLock> {
        Self::create(&app_dir.join("aot.lock"))
    }

    fn create(path: &Path) -> std::io::Result<AotLock> {
        File::create(path).map(AotLock)
    }
}

impl Drop for AotLock {
    fn drop(&mut self) {
        let _ = self.0.unlock();
    }
}

/// Waits up to `bound` to take `lock`; whether it did.
fn wait_for_lock(lock: &File, bound: Duration) -> bool {
    let t0 = Instant::now();
    loop {
        if lock.try_lock().is_ok() {
            return true;
        }
        if t0.elapsed() >= bound {
            return false;
        }
        thread::sleep(Duration::from_millis(20));
    }
}

/// Whether VM option `opt` shapes the cache (HotSpot checks GC, heap and object layout
/// flags): `-XX:` flags but the flight recorder's, and heap sizes. Properties and logging
/// don't.
fn shapes_cache(opt: &str) -> bool {
    (opt.starts_with("-XX:")
        && !opt.starts_with("-XX:StartFlightRecording")
        && !opt.starts_with("-XX:FlightRecorder"))
        || opt.starts_with("-Xm")
}

/// The VM option of a process that records the cache.
const RECORD: &str = "-XX:AOTMode=record";

/// What [`AotCache::opts`] says of a run that records.
const RECORDING: &str = "recording the AOT cache";

/// Whether a run of the app in `app_dir` that records its cache is going on, or its creation:
/// the lock is held.
pub(crate) fn busy(app_dir: &Path) -> bool {
    File::open(app_dir.join("aot.lock")).is_ok_and(|file| {
        let lock = AotLock(file);
        lock.0.try_lock().is_err()
    })
}

/// Whether a file named `name` in an app dir is an AOT cache (`aot-<id>.aot`) or a CDS archive
/// of earlier versions (`app.jsa` and its marker): what [`remove_caches`] deletes.
pub(crate) fn is_cache_file(name: &str) -> bool {
    (name.starts_with(CACHE_PREFIX) && name.contains(".aot")) || name.starts_with("app.jsa")
}

/// Deletes the AOT caches in `app_dir` but `keep`, and the CDS archive of earlier versions
/// (`app.jsa` and its marker).
pub(crate) fn remove_caches(app_dir: &Path, keep: Option<&Path>) {
    let Ok(entries) = fs::read_dir(app_dir) else {
        return;
    };
    for e in entries.flatten() {
        let name = e.file_name();
        let name = name.to_string_lossy();
        if is_cache_file(&name) && keep != Some(&e.path()) {
            let _ = fs::remove_file(e.path());
        }
    }
}

/// `droiduin aot-cache headless|live <app-dir> <java-home> <class-path> <app-jar> [flag...]`
/// (internal; `run` starts it): creates the app's AOT cache once the recording run exits.
pub fn create(args: &[String]) -> Result<()> {
    let [mode, app_dir, java_home, class_path, app_jar, flags @ ..] = args else {
        return Err(USAGE.into());
    };
    let cache = AotCache::new(
        Path::new(app_dir),
        Path::new(java_home),
        OsStr::new(class_path),
        Path::new(app_jar),
        flags,
        None,
    );
    cache.create(mode == "headless")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_dir(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/droiduin-tests")
            .join(name);
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    /// A cache over files in `dir`, made once (no JDK: `java_home` is `dir`, with a
    /// `lib/modules`), with no base archive.
    fn cache(dir: &Path, flags: &[&str]) -> AotCache {
        fs::create_dir_all(dir.join("lib")).unwrap();
        for file in ["lib/modules", "framework.jar", "classes.jar"] {
            if !dir.join(file).exists() {
                fs::write(dir.join(file), "x").unwrap();
            }
        }
        let flags: Vec<String> = flags.iter().map(|f| f.to_string()).collect();
        AotCache::new(
            dir,
            dir,
            dir.join("framework.jar").as_os_str(),
            &dir.join("classes.jar"),
            &flags,
            None,
        )
    }

    /// [`cache`] over a framework in `dir` with a built base archive, and its option.
    fn cache_with_base(dir: &Path, flags: &[&str]) -> (AotCache, String) {
        let c = cache(dir, flags);
        fs::write(dir.join("aot-base.classlist"), "java/lang/Object").unwrap();
        let archive = base::Base::new(dir, dir).path().unwrap();
        fs::write(&archive, "").unwrap();
        let c = AotCache::new(
            &c.app_dir,
            &c.java_home,
            c.class_path.as_os_str(),
            &c.app_jar,
            &c.flags,
            Some(dir),
        );
        (c, format!("-XX:SharedArchiveFile={}", archive.display()))
    }

    /// The first run for a cache maps the base archive and records nothing; the next records
    /// (its other processes map the base). Runs without the cache that don't record map it.
    #[test]
    fn first_run_maps_the_base_then_the_next_records() {
        let dir = test_dir("aot-first");
        let (c, base_opt) = cache_with_base(&dir, &[]);
        let wait = Duration::from_millis(300);
        let first = c.opts_waiting(true, false, wait).unwrap();
        assert_eq!(first.opts, [base_opt.as_str()]);
        assert_eq!(first.summary, format!("{FIRST_RUN}{BASE}"));
        assert!(first.recorded.is_none() && !first.records() && !busy(&dir));
        // Noted for this cache only: the next run records, and a new cache starts over.
        let path = c.path().unwrap();
        assert!(!c.first_run(&path));
        assert!(c.first_run(&path.with_file_name("aot-1.aot")));
        assert!(c.first_run(&path));
        // The recording run's other processes map the base.
        let mut second = Opts {
            opts: vec![RECORD.to_owned(), "-XX:AOTConfiguration=/a".to_owned()],
            summary: RECORDING.to_owned(),
            recorded: None,
            base: Some(base_opt.clone()),
        };
        second.not_recording();
        assert_eq!(second.opts, [base_opt.as_str()]);
        assert_eq!(
            second.summary,
            format!("no AOT cache yet: this process does not record it{BASE}")
        );
        // A launch while the last run's processes end, or after a failed creation.
        let lock = File::create(dir.join("aot.lock")).unwrap();
        lock.lock().unwrap();
        let ending = c.opts_waiting(true, false, wait).unwrap();
        assert_eq!(ending.opts, [base_opt.as_str()]);
        assert_eq!(
            ending.summary,
            format!("no AOT cache yet: creating it{BASE}")
        );
        drop(lock);
        let name = path.file_name().unwrap().as_encoded_bytes();
        fs::write(dir.join("aot.failed"), name).unwrap();
        let failed = c.opts_waiting(true, false, wait).unwrap();
        assert_eq!(
            failed.summary,
            format!("no AOT cache: its creation failed{BASE}")
        );
        fs::remove_file(dir.join("aot.failed")).unwrap();
        // The cache, once created; a run with VM flags of its own never maps the base, but
        // the bridge's heap placement, which names a cache of its own, keeps it.
        fs::write(&path, "").unwrap();
        assert_eq!(c.opts_waiting(true, false, wait).unwrap().opts.len(), 1);
        let (flagged, _) = cache_with_base(&dir, &["-Xmx64g"]);
        assert!(flagged.base.is_none());
        let (bridged, _) = cache_with_base(&dir, &[crate::arm64_bridge::HEAP_BASE]);
        assert!(bridged.base.is_some() && bridged.path() != c.path());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn launch_maps_waits_or_starts_without() {
        let dir = test_dir("aot-launch");
        let c = cache(&dir, &[]);
        let path = c.path().unwrap();
        fs::write(&path, "").unwrap();
        let wait = Duration::from_millis(300);
        let summary = |current, headless| c.opts_waiting(current, headless, wait).unwrap().summary;
        assert_eq!(summary(true, false), "AOT cache");
        // A headless cache serves headless runs only.
        fs::write(dir.join("aot.headless"), "").unwrap();
        assert_eq!(summary(true, true), "AOT cache");
        // The lock without fresh training data is a recording run's: no wait.
        let lock = File::create(dir.join("aot.lock")).unwrap();
        lock.lock().unwrap();
        assert_eq!(summary(true, false), "no AOT cache yet: creating it");
        // With it, a creation in progress: a live run waits for it, then starts without.
        fs::write(dir.join("aot.aotconf"), "x").unwrap();
        let s = summary(true, false);
        assert!(
            s.starts_with("no AOT cache yet: creating it, waited "),
            "{s}"
        );
        // A stale translation never waits for a cache of the old one.
        assert_eq!(summary(false, false), "no AOT cache yet: creating it");
        // The creation finishes during the wait: the run maps what it made.
        let creation = thread::spawn({
            let dir = dir.clone();
            move || {
                thread::sleep(Duration::from_millis(50));
                fs::remove_file(dir.join("aot.headless")).unwrap();
                fs::remove_file(dir.join("aot.aotconf")).unwrap();
                drop(lock);
            }
        });
        let s = summary(true, false);
        creation.join().unwrap();
        assert!(s.starts_with("AOT cache, waited "), "{s}");
        // A failed creation stops recording for that cache only.
        fs::remove_file(&path).unwrap();
        fs::write(
            dir.join("aot.failed"),
            path.file_name().unwrap().as_encoded_bytes(),
        )
        .unwrap();
        assert_eq!(summary(true, false), "no AOT cache: its creation failed");
        fs::remove_dir_all(dir).unwrap();
    }

    /// Training data of a recording process that did not exit by itself (none noted in
    /// `aot.recorded`) is discarded without a creation, which would fail on a part of it and
    /// stop every later recording.
    #[test]
    fn creation_discards_an_unfinished_recording() {
        let dir = test_dir("aot-unfinished");
        let c = cache(&dir, &[]);
        for (data, recorded) in [
            ("", None),
            ("part", None),
            ("part", Some("")),
            ("", Some("1")),
        ] {
            fs::write(dir.join("aot.aotconf"), data).unwrap();
            match recorded {
                Some(r) => fs::write(dir.join("aot.recorded"), r).unwrap(),
                None => drop(fs::remove_file(dir.join("aot.recorded"))),
            }
            c.create(false).unwrap();
            assert!(!dir.join("aot.aotconf").exists(), "{data:?} {recorded:?}");
            assert!(!dir.join("aot.failed").exists(), "{data:?} {recorded:?}");
        }
        // A finished one is created from (here by a JDK without a `java`, which fails).
        fs::write(dir.join("aot.aotconf"), "whole").unwrap();
        fs::write(dir.join("aot.recorded"), "1").unwrap();
        assert!(c.create(false).is_err());
        assert!(dir.join("aot.failed").exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn other_processes_never_record() {
        let mut opts = Opts::new(
            [
                "-XX:AOTMode=record",
                "-XX:AOTConfiguration=/a/aot.aotconf",
                "-Dx=1",
            ]
            .map(String::from)
            .to_vec(),
            RECORDING.to_owned(),
        );
        opts.not_recording();
        assert_eq!(opts.opts, ["-Dx=1"]);
        assert_eq!(
            opts.summary,
            "no AOT cache yet: this process does not record it"
        );
        // A mapped cache stays.
        let mut opts = Opts::new(
            vec!["-XX:AOTCache=/a/aot-1.aot".to_owned()],
            "AOT cache".to_owned(),
        );
        opts.not_recording();
        assert_eq!(opts.opts, ["-XX:AOTCache=/a/aot-1.aot"]);
        assert_eq!(opts.summary, "AOT cache");
    }

    #[test]
    fn remove_caches_keeps_one_and_other_files() {
        let dir = test_dir("aot-remove");
        for n in [
            "aot-01.aot",
            "aot-02.aot",
            "aot-03.aot.tmp",
            "app.jsa",
            "app.jsa.headless",
        ] {
            fs::write(dir.join(n), "").unwrap();
        }
        fs::write(dir.join("classes.jar"), "").unwrap();
        remove_caches(&dir, Some(&dir.join("aot-02.aot")));
        let mut left: Vec<_> = fs::read_dir(&dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .collect();
        left.sort();
        assert_eq!(left, ["aot-02.aot", "classes.jar"]);
        fs::remove_dir_all(dir).unwrap();
    }
}
