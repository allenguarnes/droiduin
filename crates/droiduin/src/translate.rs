//! `droiduin translate`: dex (bare, or `classes*.dex` inside an APK/jar) to a jar of JVM classes.
//!
//! Classes translate in parallel. A class that fails is reported and skipped;
//! the jar is still written, and the command exits nonzero.

use std::{
    collections::HashMap,
    fs::File,
    io::{Read, Write},
    path::Path,
    thread,
};

use dex2class::{
    dex::{Dex, access},
    translate::{ClassInfo, Translator},
};
use zip::{CompressionMethod, ZipArchive, ZipWriter, write::SimpleFileOptions};

use crate::{Result, USAGE, jvm::JvmClassInfo};

/// Version of the translator's output. Bump it when translated classes change, so
/// cached translations (`droiduin run`) are redone.
pub(crate) const VERSION: u32 = 1;

pub fn run(args: &[String]) -> Result<()> {
    let [input, output] = args else {
        return Err(USAGE.into());
    };
    let dexes = read_dexes(Path::new(input))?;

    let mut jar = ZipWriter::new(File::create(output)?);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    let host = JvmClassInfo::new();
    let info = AppClassInfo::new(&dexes, &host);
    let mut failed = 0usize;
    for dex in &dexes {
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
    host.save();
    match failed {
        0 => Ok(()),
        n => Err(format!("translate: {n} class(es) failed").into()),
    }
}

/// Answers for classes defined in any dex of the app first (a multidex app calls
/// across its dex files), then asks the host JVM, which cannot see app classes.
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
fn read_dexes(path: &Path) -> Result<Vec<Dex>> {
    let mut file = File::open(path)?;
    let mut magic = [0u8; 4];
    file.read_exact(&mut magic)?;
    if &magic == b"dex\n" {
        return Ok(vec![Dex::parse(&std::fs::read(path)?)?]);
    }

    let mut zip = ZipArchive::new(File::open(path)?)?;
    let mut names: Vec<String> = zip
        .file_names()
        .filter_map(|n| n.ok())
        .filter(|n| n.starts_with("classes") && n.ends_with(".dex") && !n.contains('/'))
        .map(|n| n.into_owned())
        .collect();
    // classes.dex, classes2.dex, ..., classes10.dex in numeric order.
    names.sort_by_key(|n| n["classes".len()..n.len() - 4].parse::<u32>().unwrap_or(1));
    if names.is_empty() {
        return Err(format!("{}: no classes*.dex found", path.display()).into());
    }
    names
        .iter()
        .map(|name| {
            let mut entry = zip.by_name(name)?;
            let mut data = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut data)?;
            Ok(Dex::parse(&data).map_err(|e| format!("{name}: {e}"))?)
        })
        .collect()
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
