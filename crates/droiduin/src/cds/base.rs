//! The shared base archive: a CDS archive of the JDK and framework classes that apps load at
//! startup, already parsed and linked (`-XX:+AOTClassLinking`), which an app's first run
//! maps while it has no AOT cache of its own (`super`). A recording run maps no archive at
//! all (JDK 25), so without it a first run loads every class from the jars.
//!
//! Files, beside framework.jar in the framework directory (the prefix's `system/framework`,
//! or the one `--framework` names), so every app and prefix on that framework shares one;
//! for a system installation's framework (`prefix::system_install`, read-only and shared by
//! the computer's users) all but the class list go to the prefix's `cache/aot-base` instead:
//! - `aot-base.classlist`: the classes, one internal name a line (`framework/build.sh`
//!   copies it from the source tree, `droiduin setup` installs it; regenerated with
//!   `tests/bench/aot-base-classes.sh`). Without it there is no base archive.
//! - `aot-base-<id>.jsa`, the archive. `<id>` hashes what HotSpot checks it against: the
//!   JDK's identity, framework.jar (path, size, mtime; apps' class paths start with it), the
//!   class list and the VM flags (`run::VM_FLAGS`; a run with flags of its own, such as a
//!   raised heap, maps none). Anything else names another file, so a stale archive is never
//!   mapped, and the build deletes the others.
//! - `aot-base.lock`: held by the build. `aot-base.failed`: the `<id>` whose build failed,
//!   so launches stop starting it. `aot-base.log`: the last build's output.
//!
//! Built by `droiduin setup` once it installed the framework, and by a launch that finds it
//! missing (`droiduin aot-base`, detached, at nice 10): a launch never waits for it.
//!
//! Measured (JDK 25, release; 4.3k classes, 38 MB, built in 1-1.5 s): a first launch to its
//! first frame (`tests/bench/startup.sh --cold`, min of 5, headless cage) as a recording run
//! / with the base: calc 255 / 116 ms, OpenCalc 378 / 211, Markor 472 / 254, AntennaPod
//! 754 / 477, Feeder 831 / 554, NewPipe 637 / 427; the recording (second) and later launches
//! unchanged. It is smaller, too: Markor and NewPipe running at once, RSS 164 + 212 MB
//! recording, 148 + 186 with the base, which the VM relocates, so ~28 MB of it is each
//! process's own and only ~4 MB shared. Maps only with the flags it was dumped with.

use std::{
    ffi::OsStr,
    fs::{self, File},
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::Instant,
};

use crate::{Result, USAGE, jvm, run::VM_FLAGS};

/// The class list beside framework.jar.
const CLASS_LIST: &str = "aot-base.classlist";

/// Prefix of the archive's file name, `aot-base-<id>.jsa`.
const ARCHIVE_PREFIX: &str = "aot-base-";

/// Flags of the dump only: the archive records them.
const DUMP_FLAGS: &[&str] = &["-Xshare:dump", "-XX:+AOTClassLinking"];

/// What the base archive of a framework directory depends on: see the module docs.
pub(crate) struct Base {
    framework: PathBuf,
    /// Where the archive and its lock, failure mark and log go ([`archive_dir`]).
    dir: PathBuf,
    java_home: PathBuf,
}

impl Base {
    /// The base archive of the framework in `framework` for JDK `java_home`.
    pub(crate) fn new(framework: &Path, java_home: &Path) -> Base {
        Base {
            framework: framework.to_owned(),
            dir: archive_dir(framework),
            java_home: java_home.to_owned(),
        }
    }

    /// The framework's own file `name` (framework.jar, the class list).
    fn input(&self, name: &str) -> PathBuf {
        self.framework.join(name)
    }

    /// File `name` of the archive's directory.
    fn file(&self, name: &str) -> PathBuf {
        self.dir.join(name)
    }

    /// `aot-base-<id>.jsa` for the files as they are now; `None` without a class list or when
    /// one cannot be identified.
    pub(super) fn path(&self) -> Option<PathBuf> {
        let mut id = jvm::jdk_id(&self.java_home)?;
        let jar = self.input("framework.jar");
        id.push(0);
        id.extend_from_slice(jar.as_os_str().as_encoded_bytes());
        for file in [jar, self.input(CLASS_LIST)] {
            id.push(0);
            jvm::content_id(&file, &mut id).ok()?;
        }
        for flag in VM_FLAGS.iter().chain(DUMP_FLAGS) {
            id.push(0);
            id.extend_from_slice(flag.as_bytes());
        }
        Some(self.file(&format!("{ARCHIVE_PREFIX}{:016x}.jsa", jvm::fnv1a(&id))))
    }

    /// The archive when it is built. Otherwise starts its build in the background, unless
    /// one runs or the last one failed for these files, and returns `None`.
    pub(crate) fn archive(&self) -> Option<PathBuf> {
        let path = self.path()?;
        if path.is_file() {
            return Some(path);
        }
        if self.failed(&path) || self.building() {
            return None;
        }
        if let Err(e) = build_in_background(&self.java_home, &self.framework) {
            eprintln!("W/droiduin: AOT base archive: cannot start its build: {e}");
        }
        None
    }

    /// Whether the last build failed for `path`.
    fn failed(&self, path: &Path) -> bool {
        fs::read(self.file("aot-base.failed"))
            .is_ok_and(|f| path.file_name().is_some_and(|n| n.as_encoded_bytes() == f))
    }

    /// Whether a build holds the lock.
    fn building(&self) -> bool {
        File::open(self.file("aot-base.lock"))
            .map(super::AotLock)
            .is_ok_and(|lock| lock.0.try_lock().is_err())
    }

    /// Builds the archive, unless it is there, another build runs, or the last one failed
    /// for these files.
    fn build(&self) -> Result<()> {
        fs::create_dir_all(&self.dir)?;
        let lock = super::AotLock::create(&self.file("aot-base.lock"))?;
        if lock.0.try_lock().is_err() {
            return Ok(());
        }
        let path = self
            .path()
            .ok_or("no class list, or the JDK or framework.jar cannot be identified")?;
        if path.is_file() || self.failed(&path) {
            return Ok(());
        }
        let tmp = path.with_extension("jsa.tmp");
        let t0 = Instant::now();
        // SAFETY: plain libc call; lowers this process's priority, which java inherits.
        unsafe { libc::nice(10) };
        let status = Command::new(self.java_home.join("bin/java"))
            .env_remove("JDK_JAVA_OPTIONS")
            .args(DUMP_FLAGS)
            .arg(format!(
                "-XX:SharedClassListFile={}",
                self.input(CLASS_LIST).display()
            ))
            .arg(format!("-XX:SharedArchiveFile={}", tmp.display()))
            // The start of every app's class path (`run::class_path`): HotSpot checks it.
            .arg(format!(
                "-Djava.class.path={}",
                self.input("framework.jar").display()
            ))
            .args(VM_FLAGS)
            // A class of the list missing from the jars (an older framework) is skipped.
            .arg("-Xlog:cds=error")
            .status();
        let built = status.as_ref().is_ok_and(|s| s.success()) && tmp.is_file();
        if !built || self.path().as_ref() != Some(&path) {
            let _ = fs::remove_file(&tmp);
            if !built {
                let name = path.file_name().unwrap_or_default();
                fs::write(self.file("aot-base.failed"), name.as_encoded_bytes())?;
                return Err(format!("java -Xshare:dump failed: {status:?}").into());
            }
            return Err("the JDK, framework.jar or class list changed during the build".into());
        }
        fs::rename(&tmp, &path)?;
        let _ = fs::remove_file(self.file("aot-base.failed"));
        remove_archives(&self.dir, Some(&path));
        eprintln!(
            "I/droiduin: AOT base archive: built {} ({} MB) in {} ms",
            path.display(),
            fs::metadata(&path).map_or(0, |m| m.len() >> 20),
            t0.elapsed().as_millis()
        );
        Ok(())
    }
}

/// Where the base archive of the framework in `framework` goes: beside it, but for a system
/// installation's framework, the prefix's `cache/aot-base` (see the module docs).
fn archive_dir(framework: &Path) -> PathBuf {
    match prefix::system_install() {
        Some(root) if framework.starts_with(root) => prefix::Prefix::from_env()
            .map_or_else(|_| framework.to_owned(), |p| p.root.join(CACHE_DIR)),
        _ => framework.to_owned(),
    }
}

/// The prefix's directory of a system installation's base archive.
pub(crate) const CACHE_DIR: &str = "cache/aot-base";

/// Starts `droiduin aot-base` detached (its own process group, so a terminal's Ctrl-C to the
/// app spares it); it logs to `aot-base.log` beside the archive.
pub(crate) fn build_in_background(java_home: &Path, framework: &Path) -> std::io::Result<()> {
    let dir = archive_dir(framework);
    fs::create_dir_all(&dir)?;
    let log = File::create(dir.join("aot-base.log"))?;
    Command::new(crate::self_exe()?)
        .arg("aot-base")
        .arg(java_home)
        .arg(framework)
        .stdin(Stdio::null())
        .stdout(log.try_clone()?)
        .stderr(log)
        .process_group(0)
        .spawn()?;
    Ok(())
}

/// Deletes the base archives in `dir` but `keep`.
fn remove_archives(dir: &Path, keep: Option<&Path>) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for e in entries.flatten() {
        let name = e.file_name();
        let name = name.to_string_lossy();
        if name.starts_with(ARCHIVE_PREFIX) && name.contains(".jsa") && keep != Some(&e.path()) {
            let _ = fs::remove_file(e.path());
        }
    }
}

/// `droiduin aot-base <java-home> <framework-dir>` (internal; `setup` and `run` start it):
/// builds the framework's base archive for that JDK.
pub fn create(args: &[String]) -> Result<()> {
    let [java_home, framework] = args else {
        return Err(USAGE.into());
    };
    // As `Prefix::framework_dir` gives it to runs: the archive's name hashes the path.
    let framework = std::path::absolute(framework)?;
    Base::new(&framework, Path::new(OsStr::new(java_home))).build()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_dir(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/droiduin-tests")
            .join(name);
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join("lib")).unwrap();
        for file in ["lib/modules", "framework.jar", CLASS_LIST] {
            fs::write(dir.join(file), "x").unwrap();
        }
        dir
    }

    #[test]
    fn archive_name_follows_framework_jar_and_class_list() {
        let dir = test_dir("aot-base-name");
        let base = Base::new(&dir, &dir);
        let path = base.path().unwrap();
        let name = path.file_name().unwrap().to_str().unwrap();
        assert!(
            name.starts_with("aot-base-") && name.ends_with(".jsa"),
            "{name}"
        );
        assert_eq!(base.path().unwrap(), path);
        fs::write(dir.join(CLASS_LIST), "java/lang/Object").unwrap();
        let listed = base.path().unwrap();
        assert_ne!(listed, path);
        fs::write(dir.join("framework.jar"), "rebuilt").unwrap();
        assert_ne!(base.path().unwrap(), listed);
        // No class list, no archive.
        fs::remove_file(dir.join(CLASS_LIST)).unwrap();
        assert_eq!(base.path(), None);
        assert_eq!(base.archive(), None);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn built_archive_is_mapped_and_a_failed_build_not_retried() {
        let dir = test_dir("aot-base-archive");
        let base = Base::new(&dir, &dir);
        let path = base.path().unwrap();
        fs::write(&path, "").unwrap();
        assert_eq!(base.archive(), Some(path.clone()));
        // A failed build for these files is not started again (here: no `bin/java`).
        fs::remove_file(&path).unwrap();
        assert!(base.build().is_err());
        assert!(base.failed(&path));
        assert!(base.build().is_ok());
        assert_eq!(base.archive(), None);
        assert!(!dir.join("aot-base.log").exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn remove_archives_keeps_one_and_other_files() {
        let dir = test_dir("aot-base-remove");
        for n in ["aot-base-01.jsa", "aot-base-02.jsa", "aot-base-03.jsa.tmp"] {
            fs::write(dir.join(n), "").unwrap();
        }
        remove_archives(&dir, Some(&dir.join("aot-base-02.jsa")));
        let mut left: Vec<_> = fs::read_dir(&dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .filter(|n| n.starts_with("aot-base"))
            .collect();
        left.sort();
        assert_eq!(left, ["aot-base-02.jsa", CLASS_LIST]);
        fs::remove_dir_all(dir).unwrap();
    }
}
