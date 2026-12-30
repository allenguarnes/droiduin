//! Dex (bare, or `classes*.dex` inside an APK/jar) to a jar of JVM classes: the
//! `droiduin translate` command, and the cached translation of an app's APK (and its
//! splits) that `run` and `install` use.
//!
//! An APK's code is untrusted, so `install` and `run` don't translate it in their own process:
//! [`AppJar::update_confined`] runs `droiduin translate-apk` ([`translate_apk`]) confined
//! (`sandbox::confine`), reading only the JDK, the framework, this binary and the APKs, and
//! writing the jars to a staging dir, from which they are renamed into place.
//!
//! Classes translate in parallel. A method the translator cannot translate gets a body
//! that throws `java.lang.VerifyError`, and a class it cannot write a stand-in whose static
//! initializer does (`dex2class::translate::Fallback`): ART rejects only what fails
//! verification, and an app often never runs it. The translation succeeds with a warning
//! naming them (`droiduin: warning: ...` lines on stderr, which the app log keeps as
//! warnings). With `DROIDUIN_TRANSLATE_STRICT=1` (development: the translator's tests) any
//! such failure fails the class instead: it is reported and skipped, the jar is still
//! written, and the translation reports an error.

use std::{
    collections::HashMap,
    env,
    ffi::{OsStr, OsString},
    fmt::Write as _,
    fs::{self, File},
    io::{self, Read, Seek, SeekFrom, Write},
    os::unix::fs::{FileExt, OpenOptionsExt as _},
    path::{Path, PathBuf},
    process::Stdio,
    sync::{
        atomic::{AtomicUsize, Ordering::Relaxed},
        mpsc,
    },
    thread,
    time::{Duration, Instant},
};

use dex2class::{
    TRANSLATOR_VERSION,
    dex::{ClassDef, Dex, access},
    translate::{App, ClassInfo, ClassKind, Fallback, Supers, Translated, Translator},
};
use zip::{CompressionMethod, ZipWriter, write::SimpleFileOptions};

use crate::{
    Result, USAGE,
    jvm::{self, JvmClassInfo},
    run::{VmArgs, app_vm},
    sandbox::confine,
};

pub fn run(args: &[String]) -> Result<()> {
    let (classpath, args) = match args {
        [flag, cp, rest @ ..] if flag == "--classpath" => (Some(cp.as_ref()), rest),
        _ => (None, args),
    };
    let [input, output] = args else {
        return Err(USAGE.into());
    };
    let host = JvmClassInfo::new(classpath);
    let result = translate(Path::new(input), Path::new(output), &host);
    host.save();
    result
}

/// An app's translated `classes.jar` in its app dir, and whether it is current: its stamp
/// (translator version, the shared libraries the translation saw (`Manifest::library_jars`),
/// plus the size and CRC-32 of every `classes*.dex`, read from the zip directory) matches the
/// APK and its installed splits (`apk_set::app_apks`). The feature splits' dex joins the same
/// jar: splits share one class loader, as non-isolated splits do on Android. With
/// `android:isolatedSplits` (`isolated` in the stamp) each split with code gets a jar of its
/// own instead, `split_<name>.jar` beside `classes.jar` ([`split_jar`]), which the framework
/// loads through the split's own class loader (`droiduin.app.SplitLoaders`), as AOSP
/// `LoadedApk` gives each isolated split one. All of them translate together, so a class of
/// the base gets the constructors a split's code calls (`dex2class` `codegen::init`), and are
/// current together.
/// `classes.jar.partial` marks a translation that used classes it could not see, and
/// `classes.jar.lock` is held while one is made. APKs without dex get an empty jar.
pub(crate) struct AppJar {
    pub path: PathBuf,
    pub current: bool,
    stamp: String,
    apks: Vec<PathBuf>,
    /// `path`, then the jars of the isolated splits with code.
    jars: Vec<PathBuf>,
    isolated: bool,
}

impl AppJar {
    pub fn check(apk: &Path, app_dir: &Path, libraries: &[PathBuf]) -> Result<AppJar> {
        let path = app_dir.join("classes.jar");
        let apks = crate::apk_set::app_apks(apk)?;
        let mut stamp = stamp(apk)?;
        for jar in libraries {
            let name = jar.file_name().unwrap_or_default();
            let _ = writeln!(stamp, "library={}", name.display());
        }
        let isolated = apks.len() > 1 && crate::manifest::isolated_splits(apk)?;
        if isolated {
            stamp.push_str(ISOLATED);
        }
        let mut jars = vec![path.clone()];
        for split in &apks[1..] {
            let _ = writeln!(
                stamp,
                "[{}]",
                split.file_name().unwrap_or_default().display()
            );
            let dexes = dex_stamp(split, &mut stamp)?;
            if isolated && dexes > 0 {
                jars.push(split_jar(&path, split));
            }
        }
        let current = jars.iter().all(|j| j.is_file())
            && fs::read_to_string(path.with_extension("jar.stamp")).is_ok_and(|s| s == stamp);
        Ok(AppJar {
            path,
            current,
            stamp,
            apks,
            jars,
            isolated,
        })
    }

    /// The translation of installed package `apk` (an app dir's `base.apk`) as its install
    /// (or its last run) left it: `None` without a stamp, else the jar, whether it is current,
    /// the shared libraries its stamp names, and whether it is partial.
    pub fn installed(apk: &Path) -> Option<InstalledJar> {
        let dir = apk
            .parent()
            .filter(|_| apk.file_name().is_some_and(|n| n == "base.apk"))?;
        let recorded = fs::read_to_string(dir.join("classes.jar.stamp")).ok()?;
        let libraries: Vec<String> = recorded
            .lines()
            .filter_map(|l| l.strip_prefix("library="))
            .filter(|name| name.ends_with(".jar") && !name.contains('/'))
            .map(str::to_owned)
            .collect();
        // The stamp holds the library jars' file names only.
        let jars: Vec<PathBuf> = libraries.iter().map(PathBuf::from).collect();
        let jar = AppJar::check(apk, dir, &jars).ok()?;
        let partial = jar.path.with_extension("jar.partial").exists();
        Some(InstalledJar {
            path: jar.path,
            current: jar.current,
            libraries,
            partial,
            isolated: jar.isolated,
        })
    }

    /// Translates the APKs unless the jar is current, with `host` answering for non-app
    /// classes, in this process: a `run`'s own, in the app's sandbox (in practice current
    /// there, see [`AppJar::update_confined`]).
    pub fn update(&mut self, host: &JvmClassInfo) -> Result<()> {
        if self.current {
            return Ok(());
        }
        let Some(_lock) = self.begin()? else {
            return Ok(());
        };
        let dir = self.path.parent().unwrap_or(Path::new("")).to_owned();
        let result = translate_apks(&self.apks, self.isolated, &dir, host);
        host.save();
        if let Err(e) = result {
            for jar in &self.jars {
                let _ = fs::remove_file(staged(&dir, jar));
            }
            return Err(e);
        }
        self.finish(&dir, host.saw_missing())
    }

    /// Translates the APKs unless the jar is current, in a confined `droiduin translate-apk`
    /// (see the module docs) whose VM has `class_path` and the options `opts`, and is `lib`'s
    /// if given. Returns how long that took, without the VM's start.
    pub fn update_confined(
        &mut self,
        framework: &Path,
        class_path: &OsStr,
        lib: Option<&Path>,
        opts: &[String],
    ) -> Result<Duration> {
        if self.current {
            return Ok(Duration::ZERO);
        }
        let t0 = Instant::now();
        let Some(_lock) = self.begin()? else {
            return Ok(t0.elapsed());
        };
        let waited = t0.elapsed();
        // In the app dir, so the jars are renamed, not copied.
        let stage = self.path.with_file_name(".translate");
        let _ = fs::remove_dir_all(&stage);
        fs::create_dir(&stage)?;
        let result = self
            .translate_confined(&stage, framework, class_path, lib, opts)
            .and_then(|(partial, took)| {
                self.finish(&stage, partial)?;
                Ok(waited + took)
            });
        let _ = fs::remove_dir_all(&stage);
        result
    }

    /// Runs the confined translation into `stage`; returns whether it is partial and how long
    /// it took.
    fn translate_confined(
        &self,
        stage: &Path,
        framework: &Path,
        class_path: &OsStr,
        lib: Option<&Path>,
        opts: &[String],
    ) -> Result<(bool, Duration)> {
        let exe = crate::self_exe()?;
        let lib = match lib {
            Some(lib) => std::path::absolute(lib)?,
            None => jvm::find_libjvm()?,
        };
        let mut ro = vec![exe.parent().ok_or("no dir of this binary")?.to_owned()];
        // The runtime a packaged install finds by its marker, as for the icons (`crate::icons`).
        if let Some(root) = prefix::system_install() {
            ro.push(root.join(prefix::PACKAGED));
        }
        // The VM's JDK, and the one that names the class info cache.
        let java_home = jvm::find_java_home().ok();
        let vm_home = jvm::home_of(&lib).unwrap_or(&lib).to_owned();
        ro.extend(java_home.filter(|home| *home != vm_home));
        ro.push(vm_home);
        // With the class path's jars, and what links in a `--framework` dir lead to.
        ro.push(framework.to_owned());
        ro.extend(
            (fs::read_dir(framework)?.flatten())
                .filter(|e| e.file_type().is_ok_and(|t| t.is_symlink()))
                .filter_map(|e| fs::canonicalize(e.path()).ok()),
        );
        ro.extend(jvm::cache_path(Some(class_path)).filter(|p| p.is_file()));
        ro.extend(self.apks.iter().cloned());
        let mut cmd = confine::command(&exe, &ro, &[stage.to_owned()])?;
        cmd.arg("translate-apk")
            .arg("--framework")
            .arg(framework)
            .arg("--vm")
            .arg(&lib)
            .args(opts.iter().map(|o| format!("-J{o}")))
            .arg(class_path)
            .arg(if self.isolated { "isolated" } else { "joined" })
            .arg(stage)
            .args(&self.apks)
            .stdin(Stdio::null());
        let status = cmd.status()?;
        let report = status.success().then(|| read_report(stage)).flatten();
        match report {
            Some(Ok(done)) => Ok(done),
            Some(Err(e)) => Err(e.into()),
            None => Err(format!(
                "translating {}: the translation process failed ({status})",
                self.apks[0].display()
            )
            .into()),
        }
    }

    /// Locks the app dir for a translation; `None` when another process made it meanwhile
    /// (the jar is current now).
    fn begin(&mut self) -> Result<Option<File>> {
        let stamp_path = self.path.with_extension("jar.stamp");
        if let Some(dir) = self.path.parent() {
            fs::create_dir_all(dir)?;
        }
        // One translation of the app dir at a time: `droiduin setup` translates microG's
        // (`install::translate_installed`) while microG may start and translate it itself.
        // The second one to get here finds the jar current.
        let lock = fs::OpenOptions::new()
            .create(true)
            .truncate(false)
            .write(true)
            .open(self.path.with_extension("jar.lock"))?;
        lock.lock()?;
        if self.path.is_file() && fs::read_to_string(&stamp_path).is_ok_and(|s| s == self.stamp) {
            self.current = true;
            return Ok(None);
        }
        // Written under temporary names so an interrupted run never leaves a jar that looks
        // complete; the stamp is written last.
        let _ = fs::remove_file(&stamp_path);
        Ok(Some(lock))
    }

    /// Moves the jars [`translate_apks`] wrote to `dir` into place and records them as
    /// current; `partial`: the translation used classes it could not see.
    fn finish(&mut self, dir: &Path, partial: bool) -> Result<()> {
        // Plain files only: what a confined translation left could be links out of `dir`.
        for jar in &self.jars {
            let tmp = staged(dir, jar);
            if !fs::symlink_metadata(&tmp).is_ok_and(|m| m.is_file()) {
                return Err(format!("{}: no jar written", tmp.display()).into());
            }
        }
        // Code that used classes the translation could not see (a plugin's host app's)
        // throws there; `crate::natives::dex_loader` then translates it again for its loader.
        let marker = self.path.with_extension("jar.partial");
        match partial {
            true => fs::write(&marker, "")?,
            false => {
                let _ = fs::remove_file(&marker);
            }
        }
        // The splits' first: `classes.jar` names the AOT cache (`crate::cds`).
        for jar in self.jars.iter().rev() {
            fs::rename(staged(dir, jar), jar)?;
        }
        remove_stale_split_jars(&self.path, &self.jars);
        fs::write(self.path.with_extension("jar.stamp"), &self.stamp)?;
        self.current = true;
        Ok(())
    }
}

/// Where a translation in `dir` writes `jar` before it moves into place.
fn staged(dir: &Path, jar: &Path) -> PathBuf {
    let mut name = jar.file_name().unwrap_or_default().to_owned();
    name.push(".tmp");
    dir.join(name)
}

/// Translates `apks` (an app's base, then its splits) to the jars of [`AppJar`], under their
/// [`staged`] names in `dir`.
fn translate_apks(apks: &[PathBuf], isolated: bool, dir: &Path, host: &JvmClassInfo) -> Result<()> {
    let base = Path::new("classes.jar");
    // Each jar and how many of the dex files (in order) go to it: the base's (with the
    // splits' unless isolated), then each isolated split's.
    let mut jars: Vec<(PathBuf, usize)> = vec![(staged(dir, base), 0)];
    (|| {
        let mut dexes = Vec::new();
        for (i, apk) in apks.iter().enumerate() {
            let own = read_dexes(apk)?;
            if isolated && i > 0 && !own.is_empty() {
                jars.push((staged(dir, &split_jar(base, apk)), own.len()));
            } else {
                jars[0].1 += own.len();
            }
            dexes.extend(own);
        }
        if dexes.is_empty() {
            // No code (`android:hasCode="false"`, or a package of resources only): an
            // empty jar, so the class path, the AOT cache and other apps' class loaders
            // need no special case.
            ZipWriter::new(File::create(&jars[0].0)?).finish()?;
            return Ok(());
        }
        let outputs: Vec<(&Path, usize)> = jars.iter().map(|(j, n)| (j.as_path(), *n)).collect();
        translate_into(&dexes, &outputs, host)
    })()
    .map_err(|e: Box<dyn std::error::Error>| {
        format!("translating {}: {e}", apks[0].display()).into()
    })
}

/// What a confined translation reports, in its staging dir: a JSON object with `error` (the
/// message), or `partial` and `ms`, the time it took.
const REPORT: &str = "report.json";

/// `droiduin translate-apk --framework <dir> [--vm <libjvm.so>] [-J<vm-option>]... <class-path>
/// joined|isolated <out-dir> <base.apk> [<split.apk>...]` (internal, confined: see the module
/// docs): translates the APKs into `out-dir` and writes [`REPORT`] there.
pub fn translate_apk(args: &[String]) -> Result<()> {
    let (vm_args, rest) = VmArgs::parse(args)?;
    let (Some(framework), [class_path, splits, out, apks @ ..]) = (&vm_args.framework, rest) else {
        return Err(USAGE.into());
    };
    if apks.is_empty() {
        return Err(USAGE.into());
    }
    let out = Path::new(out);
    let apks: Vec<PathBuf> = apks.iter().map(PathBuf::from).collect();
    let class_path = OsString::from(class_path);
    let result = (|| {
        let vm = app_vm(framework, &class_path, vm_args.lib.as_deref(), vm_args.opts)?;
        let t0 = Instant::now();
        // Its new answers are not saved: other apps' translations use the cache, and this
        // process is only as trusted as the APK.
        let host = JvmClassInfo::with_vm(&vm, &class_path);
        translate_apks(&apks, splits == "isolated", out, &host)?;
        Ok((host.saw_missing(), t0.elapsed()))
    })();
    let report = match result {
        Ok((partial, took)) => {
            serde_json::json!({ "partial": partial, "ms": took.as_millis() as u64 })
        }
        Err(e) => {
            let e: Box<dyn std::error::Error> = e;
            serde_json::json!({ "error": e.to_string() })
        }
    };
    Ok(fs::write(out.join(REPORT), report.to_string())?)
}

/// The [`REPORT`] in `stage`: the error, or whether the translation is partial and how long it
/// took. `None` when there is none, or not a plain file with one.
fn read_report(stage: &Path) -> Option<std::result::Result<(bool, Duration), String>> {
    let file = File::options()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(stage.join(REPORT))
        .ok()?;
    if !file.metadata().ok()?.is_file() {
        return None;
    }
    let report: serde_json::Value = serde_json::from_reader(file.take(1 << 20)).ok()?;
    if let Some(e) = report.get("error") {
        return Some(Err(e.as_str()?.to_owned()));
    }
    let ms = report.get("ms")?.as_u64()?;
    Some(Ok((
        report.get("partial")?.as_bool()?,
        Duration::from_millis(ms),
    )))
}

/// The stamp line of a translation with a jar per isolated split.
const ISOLATED: &str = "isolated\n";

/// The jar of installed isolated split `split` (`split_<name>.apk`) beside app jar `jar`:
/// `split_<name>.jar`.
pub(crate) fn split_jar(jar: &Path, split: &Path) -> PathBuf {
    let mut name = split.file_stem().unwrap_or_default().to_owned();
    name.push(".jar");
    jar.with_file_name(name)
}

/// Removes the split jars beside `jar` that are not among `jars`: of splits since removed, or
/// of a translation that was isolated.
fn remove_stale_split_jars(jar: &Path, jars: &[PathBuf]) {
    let Some(dir) = jar.parent() else {
        return;
    };
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        let name = entry.file_name();
        let is_split_jar = name
            .to_str()
            .is_some_and(|n| n.starts_with(crate::apk_set::SPLIT_PREFIX) && n.ends_with(".jar"));
        let path = entry.path();
        if is_split_jar && !jars.contains(&path) {
            let _ = fs::remove_file(path);
        }
    }
}

/// An installed package's translation, read by [`AppJar::installed`] for loaders of the
/// package's code in other apps.
pub(crate) struct InstalledJar {
    pub path: PathBuf,
    pub current: bool,
    /// The file names of the shared library jars (beside framework.jar) it was translated
    /// with: the package's loader sees them.
    pub libraries: Vec<String>,
    /// Whether it used classes it could not see (`classes.jar.partial`). A loader that sees
    /// what the translation saw (the framework and `libraries`) can use it all the same.
    pub partial: bool,
    /// Whether its isolated splits have jars of their own ([`split_jar`]).
    pub isolated: bool,
}

/// The cache stamp of `apk`'s translation.
pub(crate) fn stamp(apk: &Path) -> Result<String> {
    let mut stamp = format!("translator={TRANSLATOR_VERSION}\n");
    dex_stamp(apk, &mut stamp)?;
    Ok(stamp)
}

/// Appends a line per `classes*.dex` of `apk` to `stamp`: its size and CRC-32. Returns how
/// many there are.
fn dex_stamp(apk: &Path, stamp: &mut String) -> Result<usize> {
    let mut zip = crate::apk_set::zip(apk)?;
    let names = dex_names(&zip);
    for name in &names {
        // Raw: the directory's size and CRC, without decompressing.
        let i = zip.index_for_name(name).ok_or("dex entry vanished")?;
        let entry = zip.by_index_raw(i)?;
        let _ = writeln!(
            stamp,
            "{name} size={} crc32={:08x}",
            entry.size(),
            entry.crc32()
        );
    }
    Ok(names.len())
}

/// Translates `input` to the jar `output` with `host` answering for non-app classes.
fn translate(input: &Path, output: &Path, host: &JvmClassInfo) -> Result<()> {
    let dexes = read_dexes(input)?;
    if dexes.is_empty() {
        return Err(format!("{}: no classes*.dex found", input.display()).into());
    }
    translate_dexes(&dexes, output, host)
}

/// Translates `dexes`, which call each other, to the jar `output` with `host` answering
/// for classes they do not define.
pub(crate) fn translate_dexes(dexes: &[Dex], output: &Path, host: &JvmClassInfo) -> Result<()> {
    translate_into(dexes, &[(output, dexes.len())], host)
}

/// [`translate_dexes`] to several jars: each of `outputs` takes the classes of the next `n`
/// dex files, in order (an app's base, then its isolated splits: see [`AppJar`]).
fn translate_into(dexes: &[Dex], outputs: &[(&Path, usize)], host: &JvmClassInfo) -> Result<()> {
    let mut jars = Vec::with_capacity(outputs.len());
    // The jar of each dex file.
    let mut jar_of = Vec::with_capacity(dexes.len());
    for (i, (path, n)) in outputs.iter().enumerate() {
        jars.push(ZipWriter::new(JarOut::new(File::create(path)?)));
        jar_of.extend(std::iter::repeat_n(i, *n));
    }
    if jar_of.len() != dexes.len() {
        return Err("translate: outputs do not cover the dex files".into());
    }
    // Stored, not deflated: the app class loader then skips inflating every class at
    // start (~5 ms on a mid-size app, measured), for ~2-3x the jar size on disk.
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);
    let info = AppClassInfo::new(dexes, host);
    let app = App::new(dexes, &info);
    let translators: Vec<_> = (0..dexes.len()).map(|d| Translator::new(&app, d)).collect();
    let sizes: Vec<usize> = dexes.iter().map(|d| d.classes.len()).collect();
    let mut failed = 0usize;
    let mut fallbacks = Vec::new();
    translate_all(&translators, &sizes, strict(), |d, result| {
        match result {
            Ok(class) => {
                let jar = &mut jars[jar_of[d]];
                jar.start_file(format!("{}.class", class.name), opts)?;
                jar.write_all(&class.bytes)?;
                fallbacks.extend(class.fallbacks);
            }
            Err(e) => {
                eprintln!("droiduin: translate: {e}");
                failed += 1;
            }
        }
        Ok(())
    })?;
    for jar in jars {
        jar.finish()?.flush()?;
    }
    warn(&fallbacks);
    match failed {
        0 => Ok(()),
        n => Err(format!("translate: {n} class(es) failed").into()),
    }
}

/// The jar's file, buffered for how `ZipWriter` writes it: each entry's local header is
/// rewritten (CRC and sizes) once its data is written, through `stream_position` and two seeks.
/// On a `BufWriter<File>` every one of those is an `lseek` and every seek a flush: several
/// system calls per class on the thread that writes the jar while classes translate. Here the
/// position is tracked, seeks within the unwritten tail stay in memory, and the tail is written
/// at its offset (`pwrite`) once it grows past [`Self::FLUSH_AT`]. A write before the tail (a
/// header further back than that) goes straight to its offset, so the file's bytes are the same.
struct JarOut {
    file: File,
    /// Bytes not yet written, from file offset `base`.
    tail: Vec<u8>,
    base: u64,
    pos: u64,
}

impl JarOut {
    /// Tail size that is written out (all but the last [`Self::KEEP`] bytes, which may hold
    /// the current entry's header).
    const FLUSH_AT: usize = 1 << 20;
    const KEEP: usize = 64 << 10;

    fn new(file: File) -> Self {
        JarOut {
            file,
            tail: Vec::with_capacity(Self::FLUSH_AT + Self::KEEP),
            base: 0,
            pos: 0,
        }
    }

    fn end(&self) -> u64 {
        self.base + self.tail.len() as u64
    }

    /// Writes all of the tail but its last `keep` bytes.
    fn write_out(&mut self, keep: usize) -> io::Result<()> {
        let n = self.tail.len().saturating_sub(keep);
        if n > 0 {
            self.file.write_all_at(&self.tail[..n], self.base)?;
            self.tail.drain(..n);
            self.base += n as u64;
        }
        Ok(())
    }
}

impl Write for JarOut {
    fn write(&mut self, data: &[u8]) -> io::Result<usize> {
        if self.pos < self.base {
            // Before the tail: in place in the file, up to where the tail starts.
            let n = data.len().min((self.base - self.pos) as usize);
            self.file.write_all_at(&data[..n], self.pos)?;
            self.pos += n as u64;
            return Ok(n);
        }
        if self.pos > self.end() {
            // A seek past the end: a hole of zeros, as a file gets.
            let gap = (self.pos - self.end()) as usize;
            self.tail.resize(self.tail.len() + gap, 0);
        }
        let at = (self.pos - self.base) as usize;
        let overlap = data.len().min(self.tail.len() - at);
        self.tail[at..at + overlap].copy_from_slice(&data[..overlap]);
        self.tail.extend_from_slice(&data[overlap..]);
        self.pos += data.len() as u64;
        if self.tail.len() >= Self::FLUSH_AT {
            self.write_out(Self::KEEP)?;
        }
        Ok(data.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        self.write_out(0)?;
        self.file.flush()
    }
}

impl Seek for JarOut {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        // The file holds nothing past `base`: written only from the tail and before it.
        let end = self.end();
        let pos = match to {
            SeekFrom::Start(p) => Some(p),
            SeekFrom::Current(d) => self.pos.checked_add_signed(d),
            SeekFrom::End(d) => end.checked_add_signed(d),
        };
        self.pos = pos.ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
        Ok(self.pos)
    }

    fn stream_position(&mut self) -> io::Result<u64> {
        Ok(self.pos)
    }
}

/// Whether a method or class the translator cannot translate fails its class
/// (`DROIDUIN_TRANSLATE_STRICT=1`), instead of throwing `VerifyError` when used.
fn strict() -> bool {
    env::var_os("DROIDUIN_TRANSLATE_STRICT").is_some_and(|v| v == "1")
}

/// Prints the warning naming the methods and classes that throw `VerifyError` instead of
/// their code, if any.
fn warn(fallbacks: &[Fallback]) {
    if fallbacks.is_empty() {
        return;
    }
    let classes = fallbacks.iter().filter(|f| f.class).count();
    eprintln!(
        "droiduin: warning: could not translate {} method(s) and {classes} class(es); \
         they throw java.lang.VerifyError when used:",
        fallbacks.len() - classes
    );
    for f in fallbacks {
        let kind = if f.class { "class " } else { "" };
        eprintln!("droiduin: warning:   {kind}{f}");
    }
}

/// Answers for classes defined in any dex of the app first (a multidex app calls
/// across its dex files), then asks the host JVM, which cannot see app classes (or, for
/// dex loaded at runtime, the loader's parent). An app class is missing when a class on
/// its superclass or superinterface chain is.
struct AppClassInfo<'a> {
    app: HashMap<String, AppClass>,
    host: &'a JvmClassInfo,
}

struct AppClass {
    kind: ClassKind,
    supers: Supers,
}

impl<'a> AppClassInfo<'a> {
    fn new(dexes: &[Dex], host: &'a JvmClassInfo) -> Self {
        let name = |dex: &Dex, t: u32| {
            let desc = dex.type_desc(t);
            Some(desc.strip_prefix('L')?.strip_suffix(';')?.to_owned())
        };
        let supers = |dex: &Dex, def: &ClassDef| Supers {
            superclass: def.superclass.and_then(|t| name(dex, t)),
            interfaces: def
                .interfaces
                .iter()
                .filter_map(|&t| name(dex, t))
                .collect(),
        };
        let mut app: HashMap<String, AppClass> = dexes
            .iter()
            .flat_map(|dex| {
                dex.classes.iter().filter_map(move |def| {
                    let interface = def.access & access::INTERFACE != 0;
                    let kind = match interface {
                        true => ClassKind::Interface,
                        false => ClassKind::Class,
                    };
                    let supers = supers(dex, def);
                    Some((name(dex, def.ty)?, AppClass { kind, supers }))
                })
            })
            .collect();
        let mut missing: HashMap<String, bool> = HashMap::new();
        let names: Vec<String> = app.keys().cloned().collect();
        for n in &names {
            if is_missing(n, &app, host, &mut missing, 0) {
                app.get_mut(n).unwrap().kind = ClassKind::Missing;
            }
        }
        AppClassInfo { app, host }
    }
}

/// Whether class `name` cannot be loaded: it, or a class on its superclass or
/// superinterface chain, is unknown to both `app` and `host`. Memoized in `memo`.
fn is_missing(
    name: &str,
    app: &HashMap<String, AppClass>,
    host: &JvmClassInfo,
    memo: &mut HashMap<String, bool>,
    depth: u32,
) -> bool {
    if let Some(&m) = memo.get(name) {
        return m;
    }
    let m = match app.get(name) {
        // Dex forbids cycles; the bound only keeps a malformed one finite.
        Some(_) if depth > 64 => true,
        Some(c) => c
            .supers
            .superclass
            .iter()
            .chain(&c.supers.interfaces)
            .any(|s| is_missing(s, app, host, memo, depth + 1)),
        None => host.kind(name) == ClassKind::Missing,
    };
    memo.insert(name.to_owned(), m);
    m
}

impl ClassInfo for AppClassInfo<'_> {
    fn kind(&self, internal_name: &str) -> ClassKind {
        match self.app.get(internal_name) {
            Some(c) => c.kind,
            None => self.host.kind(internal_name),
        }
    }

    fn supers(&self, internal_name: &str) -> Option<Supers> {
        match self.app.get(internal_name) {
            Some(c) => Some(c.supers.clone()),
            None => self.host.supers(internal_name),
        }
    }

    fn member_access(&self, internal_name: &str, name: &str, desc: &str) -> Option<u16> {
        match self.app.contains_key(internal_name) {
            true => None,
            false => self.host.member_access(internal_name, name, desc),
        }
    }

    fn declares_bypass(&self, internal_name: &str, desc: &str) -> bool {
        !self.app.contains_key(internal_name) && self.host.declares_bypass(internal_name, desc)
    }
}

/// Parses `path` as a bare dex file, or as a zip holding `classes.dex`, `classes2.dex`, ...
/// (none for a zip of resources only), those in parallel.
pub(crate) fn read_dexes(path: &Path) -> Result<Vec<Dex>> {
    let mut file = File::open(path)?;
    let mut magic = [0u8; 4];
    file.read_exact(&mut magic)?;
    if &magic == b"dex\n" {
        return Ok(vec![Dex::parse(&std::fs::read(path)?)?]);
    }

    let names = dex_names(&crate::apk_set::zip(path)?);
    let read = |name: &str| -> Result<Dex> {
        let mut zip = crate::apk_set::zip(path)?;
        let data = crate::apk_set::read_entry(&mut zip.by_name(name)?)?;
        Ok(Dex::parse(&data).map_err(|e| format!("{name}: {e}"))?)
    };
    // Each dex read and parsed on a thread of its own, from its own handle on the zip.
    thread::scope(|s| {
        let handles: Vec<_> = (names.iter())
            .map(|name| s.spawn(move || read(name).map_err(|e| e.to_string())))
            .collect();
        (handles.into_iter())
            .map(|h| Ok(h.join().expect("dex reader panicked")?))
            .collect()
    })
}

/// `classes.dex`, `classes2.dex`, ..., `classes10.dex` of `zip`, in numeric order.
pub(crate) fn dex_names(zip: &crate::apk_set::Zip) -> Vec<String> {
    let mut names: Vec<String> = zip
        .file_names()
        .filter_map(|n| n.ok())
        .filter(|n| n.starts_with("classes") && n.ends_with(".dex") && !n.contains('/'))
        .map(|n| n.into_owned())
        .collect();
    names.sort_by_key(|n| n["classes".len()..n.len() - 4].parse::<u32>().unwrap_or(1));
    names
}

/// Translates every class of every dex (`sizes[d]` classes for `translators[d]`; `strict`:
/// see [`strict`]) across all cores, and hands the results, with their dex's index, to `sink`
/// on this thread in dex and class order, each as soon as it and those before it are done:
/// the jar is written while classes translate.
fn translate_all(
    translators: &[Translator],
    sizes: &[usize],
    strict: bool,
    mut sink: impl FnMut(usize, dex2class::Result<Translated>) -> Result<()>,
) -> Result<()> {
    // The first class number of each dex.
    let starts: Vec<usize> = sizes
        .iter()
        .scan(0, |n, &size| Some(std::mem::replace(n, *n + size)))
        .collect();
    let total: usize = sizes.iter().sum();
    let workers = thread::available_parallelism()
        .map_or(1, |p| p.get())
        .min(total.max(1));
    let next = AtomicUsize::new(0);
    let (tx, rx) = mpsc::channel();
    thread::scope(|s| {
        for _ in 0..workers {
            let (tx, next, starts) = (tx.clone(), &next, &starts);
            s.spawn(move || {
                loop {
                    let i = next.fetch_add(1, Relaxed);
                    if i >= total {
                        break;
                    }
                    let d = starts.partition_point(|&b| b <= i) - 1;
                    let (t, class) = (&translators[d], i - starts[d]);
                    let result = match strict {
                        true => t.translate_class(class).map(|(name, bytes)| Translated {
                            name,
                            bytes,
                            fallbacks: Vec::new(),
                        }),
                        false => t.translate_class_lenient(class),
                    };
                    // The receiver is gone when `sink` failed: stop.
                    if tx.send((i, result)).is_err() {
                        break;
                    }
                }
            });
        }
        drop(tx);
        // Results that arrived before an earlier class's.
        let mut early = HashMap::new();
        let mut want = 0;
        for (i, result) in rx {
            early.insert(i, result);
            while let Some(result) = early.remove(&want) {
                sink(starts.partition_point(|&b| b <= want) - 1, result)?;
                want += 1;
            }
        }
        Ok(())
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn write_entries<W: Write + Seek>(w: &mut ZipWriter<W>) {
        let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);
        for (i, size) in [10, 3 << 20, 70_000, 1, 1 << 20, 0, 5000]
            .into_iter()
            .enumerate()
        {
            w.start_file(format!("c{i}.class"), opts).unwrap();
            let data: Vec<u8> = (0..size).map(|b| (b * 7 + i) as u8).collect();
            w.write_all(&data).unwrap();
        }
    }

    #[test]
    fn split_jar_keeps_dotted_names() {
        let jar = Path::new("/data/app/p/classes.jar");
        assert_eq!(
            split_jar(jar, Path::new("/data/app/p/split_feature.v2.apk")),
            Path::new("/data/app/p/split_feature.v2.jar")
        );
    }

    /// A jar written through [`JarOut`] is byte for byte the one a `BufWriter` writes, with
    /// entries large enough that headers fall before the buffered tail.
    #[test]
    fn jar_out_writes_what_a_bufwriter_writes() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/jar-out");
        fs::create_dir_all(&dir).unwrap();
        let buffered = dir.join("buffered.jar");
        let mut w = ZipWriter::new(io::BufWriter::new(File::create(&buffered).unwrap()));
        write_entries(&mut w);
        w.finish().unwrap().flush().unwrap();
        let ours = dir.join("ours.jar");
        let mut w = ZipWriter::new(JarOut::new(File::create(&ours).unwrap()));
        write_entries(&mut w);
        w.finish().unwrap().flush().unwrap();
        assert!(fs::read(&buffered).unwrap() == fs::read(&ours).unwrap());
        fs::remove_dir_all(&dir).unwrap();
    }
}
