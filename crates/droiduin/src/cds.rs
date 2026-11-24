//! Class data sharing for `droiduin run` (no zygote, but archives that make a cold VM cheap):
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
//! - An app's **later processes** (`crate::supervisor`) only read the archives (see
//!   [`later_process`]).
//!

use std::{
    env,
    fs::{self, File},
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::Instant,
};

use prefix::Prefix;

use crate::{Result, USAGE, jvm};

/// The VM options that map the base and app archives (see the module docs), and a summary
/// for the log. May start the base archive build in the background. `jdk_base` is the
/// JDK's default archive, the base until the framework's exists.
pub(crate) fn archive_opts(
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

/// [`archive_opts`]' options for an app process after the first: only the first dumps the
/// class list, and only a main process creates the app archive at exit (another process may
/// map it meanwhile); a secondary process maps the app archive only once it exists.
pub(crate) fn later_process(opts: Vec<String>, main: bool, app: &Path) -> Vec<String> {
    let app_files = format!(":{}", app.display());
    opts.into_iter()
        .filter(|o| !o.starts_with("-XX:DumpLoadedClassList="))
        .filter(|o| main || o != "-XX:+AutoCreateSharedArchive")
        .filter_map(|o| match o.strip_prefix("-XX:SharedArchiveFile=") {
            Some(files) if !main && !app.is_file() => files
                .strip_suffix(&app_files)
                .map(|base| format!("-XX:SharedArchiveFile={base}")),
            _ => Some(o),
        })
        .collect()
}

/// The shared static CDS archive for one framework.jar and the host JDK (module docs).
pub(crate) struct BaseArchive {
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
    pub(crate) fn new(prefix: &Prefix, framework: &Path) -> Option<BaseArchive> {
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

    #[test]
    fn later_processes_only_read_archives() {
        let app = Path::new("/nonexistent/app.jsa");
        let opts = || {
            [
                "-XX:DumpLoadedClassList=/l",
                "-XX:SharedArchiveFile=/b.jsa:/nonexistent/app.jsa",
                "-XX:+AutoCreateSharedArchive",
                "-Dx=1",
            ]
            .map(String::from)
            .to_vec()
        };
        assert_eq!(
            later_process(opts(), true, app),
            [
                "-XX:SharedArchiveFile=/b.jsa:/nonexistent/app.jsa",
                "-XX:+AutoCreateSharedArchive",
                "-Dx=1"
            ]
        );
        assert_eq!(
            later_process(opts(), false, app),
            ["-XX:SharedArchiveFile=/b.jsa", "-Dx=1"]
        );
    }
}
