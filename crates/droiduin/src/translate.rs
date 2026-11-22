//! Dex (bare, or `classes*.dex` inside an APK/jar) to a jar of JVM classes: the
//! `droiduin translate` command, and the cached translation of an app's APK that `run`
//! and `install` use.
//!
//! Classes translate in parallel. A class that fails is reported and skipped;
//! the jar is still written, and the translation reports an error.

use std::{
    collections::HashMap,
    fmt::Write as _,
    fs::{self, File},
    io::{Read, Write},
    path::{Path, PathBuf},
    thread,
};

use dex2class::{
    TRANSLATOR_VERSION,
    dex::{Dex, access},
    translate::{ClassInfo, Translator},
};
use zip::{CompressionMethod, ZipArchive, ZipWriter, write::SimpleFileOptions};

use crate::{Result, USAGE, jvm::JvmClassInfo};

pub fn run(args: &[String]) -> Result<()> {
    let [input, output] = args else {
        return Err(USAGE.into());
    };
    let host = JvmClassInfo::new();
    let result = translate(Path::new(input), Path::new(output), &host);
    host.save();
    result
}

/// An app's translated `classes.jar` in its app dir, and whether it is current: its stamp
/// (translator version plus the size and CRC-32 of every `classes*.dex`, read from the zip
/// directory) matches the APK.
pub(crate) struct AppJar {
    pub path: PathBuf,
    pub current: bool,
    stamp: String,
}

impl AppJar {
    pub fn check(apk: &Path, app_dir: &Path) -> Result<AppJar> {
        let path = app_dir.join("classes.jar");
        let stamp = stamp(apk)?;
        let current = path.is_file()
            && fs::read_to_string(path.with_extension("jar.stamp")).is_ok_and(|s| s == stamp);
        Ok(AppJar {
            path,
            current,
            stamp,
        })
    }

    /// Translates `apk` unless the jar is current, with `host` answering for non-app classes.
    pub fn update(&mut self, apk: &Path, host: &JvmClassInfo) -> Result<()> {
        if self.current {
            return Ok(());
        }
        let stamp_path = self.path.with_extension("jar.stamp");
        if let Some(dir) = self.path.parent() {
            fs::create_dir_all(dir)?;
        }
        // Write under a temporary name so an interrupted run never leaves a jar
        // that looks complete; the stamp is written last.
        let _ = fs::remove_file(&stamp_path);
        let tmp = self.path.with_extension("jar.tmp");
        let result = translate(apk, &tmp, host);
        host.save();
        result.map_err(|e| format!("translating {}: {e}", apk.display()))?;
        fs::rename(&tmp, &self.path)?;
        fs::write(&stamp_path, &self.stamp)?;
        self.current = true;
        Ok(())
    }
}

/// The cache stamp of `apk`'s translation.
pub(crate) fn stamp(apk: &Path) -> Result<String> {
    let mut zip = ZipArchive::new(File::open(apk)?)?;
    let mut stamp = format!("translator={TRANSLATOR_VERSION}\n");
    for name in dex_names(&zip) {
        // Raw: the directory's size and CRC, without decompressing.
        let i = zip.index_for_name(&name).ok_or("dex entry vanished")?;
        let entry = zip.by_index_raw(i)?;
        let _ = writeln!(
            stamp,
            "{name} size={} crc32={:08x}",
            entry.size(),
            entry.crc32()
        );
    }
    Ok(stamp)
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
    let mut jar = ZipWriter::new(File::create(output)?);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    let info = AppClassInfo::new(dexes, host);
    let mut failed = 0usize;
    for dex in dexes {
        for result in translate_all(&Translator::new(dex, &info), dex.classes.len()) {
            match result {
                Ok((name, bytes)) => {
                    jar.start_file(format!("{name}.class"), opts)?;
                    jar.write_all(&bytes)?;
                }
                Err(e) => {
                    eprintln!("droiduin: translate: {e}");
                    failed += 1;
                }
            }
        }
    }
    jar.finish()?;
    match failed {
        0 => Ok(()),
        n => Err(format!("translate: {n} class(es) failed").into()),
    }
}

/// Answers for classes defined in any dex of the app first (a multidex app calls
/// across its dex files), then asks the host JVM, which cannot see app classes (or, for
/// dex loaded at runtime, the loader's parent).
struct AppClassInfo<'a> {
    app: HashMap<String, bool>,
    host: &'a JvmClassInfo,
}

impl<'a> AppClassInfo<'a> {
    fn new(dexes: &[Dex], host: &'a JvmClassInfo) -> Self {
        let app = dexes
            .iter()
            .flat_map(|dex| {
                dex.classes.iter().filter_map(|def| {
                    let desc = dex.type_desc(def.ty);
                    let name = desc.strip_prefix('L')?.strip_suffix(';')?.to_owned();
                    Some((name, def.access & access::INTERFACE != 0))
                })
            })
            .collect();
        AppClassInfo { app, host }
    }
}

impl ClassInfo for AppClassInfo<'_> {
    fn is_interface(&self, internal_name: &str) -> bool {
        match self.app.get(internal_name) {
            Some(&interface) => interface,
            None => self.host.is_interface(internal_name),
        }
    }
}

/// Parses `path` as a bare dex file, or as a zip holding `classes.dex`, `classes2.dex`, ...
/// (none for a zip of resources only).
pub(crate) fn read_dexes(path: &Path) -> Result<Vec<Dex>> {
    let mut file = File::open(path)?;
    let mut magic = [0u8; 4];
    file.read_exact(&mut magic)?;
    if &magic == b"dex\n" {
        return Ok(vec![Dex::parse(&std::fs::read(path)?)?]);
    }

    let mut zip = ZipArchive::new(File::open(path)?)?;
    dex_names(&zip)
        .iter()
        .map(|name| {
            let mut entry = zip.by_name(name)?;
            let mut data = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut data)?;
            Ok(Dex::parse(&data).map_err(|e| format!("{name}: {e}"))?)
        })
        .collect()
}

/// `classes.dex`, `classes2.dex`, ..., `classes10.dex` of `zip`, in numeric order.
fn dex_names(zip: &ZipArchive<File>) -> Vec<String> {
    let mut names: Vec<String> = zip
        .file_names()
        .filter_map(|n| n.ok())
        .filter(|n| n.starts_with("classes") && n.ends_with(".dex") && !n.contains('/'))
        .map(|n| n.into_owned())
        .collect();
    names.sort_by_key(|n| n["classes".len()..n.len() - 4].parse::<u32>().unwrap_or(1));
    names
}

/// Translates all `n` classes of `translator`'s dex across all cores, in class order.
fn translate_all(translator: &Translator, n: usize) -> Vec<dex2class::Result<(String, Vec<u8>)>> {
    let workers = thread::available_parallelism()
        .map_or(1, |p| p.get())
        .min(n.max(1));
    let mut results: Vec<_> = thread::scope(|s| {
        let handles: Vec<_> = (0..workers)
            .map(|w| {
                s.spawn(move || {
                    (w..n)
                        .step_by(workers)
                        .map(|i| (i, translator.translate_class(i)))
                        .collect::<Vec<_>>()
                })
            })
            .collect();
        handles
            .into_iter()
            .flat_map(|h| h.join().expect("translate worker panicked"))
            .collect()
    });
    results.sort_unstable_by_key(|(i, _)| *i);
    results.into_iter().map(|(_, r)| r).collect()
}
