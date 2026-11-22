//! Native state behind one `android.content.res.AssetManager`: the loaded
//! APKs (framework first, cookie 0), their combined [`ResourceTable`], the
//! caches every theme of that AssetManager shares, and file access to the APKs
//! (`assets/` listing, entries opened as streams or as file ranges).
//!
//! Ownership: each APK's `resources.arsc` is read once into a boxed slice
//! that [`Assets`] owns for its whole life; the table borrows those slices.
//! The borrow is widened to `'static` inside this module only, and the table
//! is declared before the bytes so it is dropped first. A boxed slice never
//! moves its heap data, so moving `Assets` (or the `Vec` of APKs) keeps the
//! borrow valid. This is simpler than a self-referencing crate and needs no
//! leak. AOSP mmaps the arsc instead; that saves the copy (18 MB for
//! framework-res) but needs `libc`, which this crate does not depend on yet.

use std::collections::HashMap;
use std::fs::File;
use std::io::Read;
use std::sync::{Arc, Mutex, OnceLock, RwLock, RwLockReadGuard};

use apk::{Config, ResolvedBag, ResourceTable};
use zip::{CompressionMethod, ZipArchive};

use super::palette::{self, Overrides};

/// The APKs of one AssetManager and their resource table.
pub(crate) struct Assets {
    /// Borrows `apks[*].arsc`: must be declared (and so dropped) before `apks`.
    tables: RwLock<Tables>,
    apks: Vec<Apk>,
}

struct Apk {
    /// The APK's path: the process-wide key of its decoded images.
    path: Arc<str>,
    /// `resources.arsc`, borrowed by `Assets::tables`. Never mutated or replaced.
    arsc: Box<[u8]>,
    zip: Mutex<ZipArchive<File>>,
    /// Decompressed XML files by path, shared by every parser opened on them.
    xml: Mutex<HashMap<String, Arc<[u8]>>>,
    /// Sorted names of the `assets/` entries without that prefix, built on the
    /// first [`Assets::list`].
    asset_names: OnceLock<Box<[Box<str>]>>,
}

/// Why an APK entry can't be opened.
#[derive(Debug, PartialEq)]
pub(crate) enum OpenError {
    Missing,
    /// The entry is compressed, so it has no file range (`openFd`).
    Compressed,
    Io(String),
}

/// The resource table under the current configuration, plus caches that a
/// configuration change invalidates.
pub(crate) struct Tables {
    table: ResourceTable<'static>,
    /// Bumped by every configuration change; themes rebuild when it moves.
    generation: u64,
    /// Parent-merged style bags (AOSP `cached_bags_`); `None` caches a miss.
    bags: Mutex<HashMap<u32, Option<Arc<ResolvedBag>>>>,
    /// Material You colors replacing framework-res values ([`palette`]).
    overrides: Option<Overrides>,
    /// The [`palette::generation`] `overrides` belongs to.
    overrides_generation: u64,
}

impl Assets {
    /// Loads the APKs at `paths`; the cookie of `paths[i]` is `i`.
    pub fn open(paths: &[String]) -> Result<Assets, String> {
        let mut apks = Vec::with_capacity(paths.len());
        for path in paths {
            let file = File::open(path).map_err(|e| format!("{path}: {e}"))?;
            let mut zip = ZipArchive::new(file).map_err(|e| format!("{path}: {e}"))?;
            let arsc = {
                let mut f = zip
                    .by_name("resources.arsc")
                    .map_err(|e| format!("{path}: resources.arsc: {e}"))?;
                let mut bytes = Vec::with_capacity(f.size() as usize);
                f.read_to_end(&mut bytes)
                    .map_err(|e| format!("{path}: resources.arsc: {e}"))?;
                bytes.into_boxed_slice()
            };
            apks.push(Apk {
                path: path.as_str().into(),
                arsc,
                zip: Mutex::new(zip),
                xml: Mutex::new(HashMap::new()),
                asset_names: OnceLock::new(),
            });
        }
        let arscs: Vec<&'static [u8]> = apks
            .iter()
            // SAFETY: the slice lives in a `Box` owned by `apks`, which moves
            // into the returned `Assets` and is neither mutated nor dropped
            // before `tables` (field order). Only `Tables::table` hands it out,
            // reborrowed for the lifetime of `&Tables`.
            .map(|a| unsafe { &*std::ptr::from_ref::<[u8]>(&a.arsc) })
            .collect();
        let table = ResourceTable::new(&arscs).map_err(|e| format!("resources.arsc: {e}"))?;
        Ok(Assets {
            tables: RwLock::new(Tables {
                table,
                generation: 0,
                bags: Mutex::new(HashMap::new()),
                overrides: None,
                overrides_generation: 0,
            }),
            apks,
        })
    }

    /// The tables, after picking up a palette change: like a configuration change, it
    /// invalidates the themes and bag caches.
    pub fn tables(&self) -> RwLockReadGuard<'_, Tables> {
        let t = self.tables.read().unwrap_or_else(|e| e.into_inner());
        let generation = palette::generation();
        if t.overrides_generation == generation {
            return t;
        }
        drop(t);
        let mut t = self.tables.write().unwrap_or_else(|e| e.into_inner());
        if t.overrides_generation != generation {
            t.overrides = palette::overrides(&t.table);
            t.overrides_generation = generation;
            t.generation += 1;
            t.bags.get_mut().unwrap_or_else(|e| e.into_inner()).clear();
        }
        drop(t);
        self.tables.read().unwrap_or_else(|e| e.into_inner())
    }

    /// Selects the device configuration; themes rebuild on their next use.
    pub fn set_config(&self, config: &Config) {
        let mut t = self.tables.write().unwrap_or_else(|e| e.into_inner());
        if t.table.config() == config {
            return;
        }
        t.table.set_config(config);
        t.generation += 1;
        t.bags.get_mut().unwrap_or_else(|e| e.into_inner()).clear();
    }

    fn apk(&self, cookie: usize) -> Result<&Apk, String> {
        self.apks
            .get(cookie)
            .ok_or_else(|| format!("bad asset cookie {cookie}"))
    }

    /// The bytes of XML file `path` in the APK with `cookie`, decompressed
    /// once and cached.
    pub fn file(&self, cookie: usize, path: &str) -> Result<Arc<[u8]>, String> {
        let apk = self.apk(cookie)?;
        let mut cache = apk.xml.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(bytes) = cache.get(path) {
            return Ok(bytes.clone());
        }
        let bytes = apk.read(path)?;
        cache.insert(path.to_owned(), bytes.clone());
        Ok(bytes)
    }

    /// The bytes of file `path` in the APK with `cookie`, uncached (images
    /// are cached decoded instead).
    pub fn read(&self, cookie: usize, path: &str) -> Result<Arc<[u8]>, String> {
        self.apk(cookie)?.read(path)
    }

    /// The path of the APK with `cookie`.
    pub fn apk_path(&self, cookie: usize) -> Result<&Arc<str>, String> {
        Ok(&self.apk(cookie)?.path)
    }

    /// The APKs to search for an entry: `cookie`'s, or with `None` all of them
    /// from the last loaded (the app) to the framework, as AOSP searches.
    fn search(&self, cookie: Option<usize>) -> impl Iterator<Item = (usize, &Apk)> {
        let range = match cookie {
            Some(c) => c..(c + 1).min(self.apks.len()),
            None => 0..self.apks.len(),
        };
        range.rev().map(|i| (i, &self.apks[i]))
    }

    /// Runs `f` on entry `path` (its uncompressed size and a reader), in the APK
    /// with `cookie` or the first APK of [`search`](Self::search) that has it.
    /// The APK's zip stays locked while `f` reads.
    pub fn with_entry<R>(
        &self,
        cookie: Option<usize>,
        path: &str,
        f: impl FnOnce(u64, &mut dyn Read) -> R,
    ) -> Result<R, OpenError> {
        for (_, apk) in self.search(cookie) {
            let mut zip = apk.zip.lock().unwrap_or_else(|e| e.into_inner());
            let Some(i) = zip.index_for_name(path) else {
                continue;
            };
            let mut entry = zip.by_index(i).map_err(|e| OpenError::Io(e.to_string()))?;
            return Ok(f(entry.size(), &mut entry));
        }
        Err(OpenError::Missing)
    }

    /// The APK path, data offset and length of uncompressed entry `path`
    /// (searched as [`with_entry`](Self::with_entry)).
    pub fn entry_range(
        &self,
        cookie: Option<usize>,
        path: &str,
    ) -> Result<(&Arc<str>, u64, u64), OpenError> {
        for (_, apk) in self.search(cookie) {
            let mut zip = apk.zip.lock().unwrap_or_else(|e| e.into_inner());
            let Some(i) = zip.index_for_name(path) else {
                continue;
            };
            let entry = zip
                .by_index_raw(i)
                .map_err(|e| OpenError::Io(e.to_string()))?;
            if entry.compression() != CompressionMethod::Stored {
                return Err(OpenError::Compressed);
            }
            let start = entry
                .data_start()
                .ok_or_else(|| OpenError::Io(format!("{path}: no data offset")))?;
            return Ok((&apk.path, start, entry.size()));
        }
        Err(OpenError::Missing)
    }

    /// The names in `assets/<dir>` of every APK (files and directories), sorted
    /// and without duplicates; empty for a missing directory, as in AOSP.
    pub fn list(&self, dir: &str) -> Vec<&str> {
        let dir = dir.trim_matches('/');
        let mut out = Vec::new();
        for apk in &self.apks {
            list_dir(apk.asset_names(), dir, &mut out);
        }
        out.sort_unstable();
        out.dedup();
        out
    }
}

/// Appends the direct children of `dir` ("" for the root) in sorted entry
/// names `names` to `out`.
fn list_dir<'a>(names: &'a [Box<str>], dir: &str, out: &mut Vec<&'a str>) {
    let prefix_len = if dir.is_empty() { 0 } else { dir.len() + 1 };
    let in_dir = |n: &str| {
        dir.is_empty()
            || (n.len() > dir.len() && n.starts_with(dir) && n.as_bytes()[dir.len()] == b'/')
    };
    let start = names.partition_point(|n| &**n < dir);
    let mut last = "";
    for n in names[start..].iter().take_while(|n| n.starts_with(dir)) {
        if !in_dir(n) {
            continue;
        }
        let rest = &n[prefix_len..];
        let child = rest.split('/').next().unwrap_or(rest);
        if !child.is_empty() && child != last {
            out.push(child);
            last = child;
        }
    }
}

impl Apk {
    fn asset_names(&self) -> &[Box<str>] {
        self.asset_names.get_or_init(|| {
            let zip = self.zip.lock().unwrap_or_else(|e| e.into_inner());
            let mut names: Vec<Box<str>> = zip
                .file_names_raw()
                .filter_map(|n| std::str::from_utf8(n.strip_prefix(b"assets/")?).ok())
                .map(Into::into)
                .collect();
            names.sort_unstable();
            names.into_boxed_slice()
        })
    }

    fn read(&self, path: &str) -> Result<Arc<[u8]>, String> {
        let mut zip = self.zip.lock().unwrap_or_else(|e| e.into_inner());
        let mut f = zip.by_name(path).map_err(|e| format!("{path}: {e}"))?;
        let mut bytes = Vec::with_capacity(f.size() as usize);
        f.read_to_end(&mut bytes)
            .map_err(|e| format!("{path}: {e}"))?;
        Ok(bytes.into())
    }
}

impl Tables {
    pub fn table(&self) -> &ResourceTable<'_> {
        &self.table
    }

    pub fn generation(&self) -> u64 {
        self.generation
    }

    /// The Material You color replacing framework-res color `resid`, if any.
    pub fn color_override(&self, resid: u32) -> Option<u32> {
        palette::lookup(self.overrides.as_deref()?, resid)
    }

    /// Style bag `id` with its parents merged, cached until the next
    /// configuration change.
    pub fn bag(&self, id: u32) -> Option<Arc<ResolvedBag>> {
        let mut bags = self.bags.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(b) = bags.get(&id) {
            return b.clone();
        }
        let bag = self.table.resolved_bag(id).ok().flatten().map(Arc::new);
        bags.insert(id, bag.clone());
        bag
    }
}

#[cfg(test)]
mod tests {
    use super::list_dir;

    #[test]
    fn lists_direct_children() {
        let names: Vec<Box<str>> = [
            "a-x/1",
            "a.txt",
            "a/",
            "a/b",
            "a/c/d",
            "ab",
            "fonts/r.ttf",
            "top",
        ]
        .into_iter()
        .map(Into::into)
        .collect();
        let list = |dir| {
            let mut out = Vec::new();
            list_dir(&names, dir, &mut out);
            out
        };
        assert_eq!(list(""), ["a-x", "a.txt", "a", "ab", "fonts", "top"]);
        assert_eq!(list("a"), ["b", "c"]);
        assert_eq!(list("a/c"), ["d"]);
        assert_eq!(list("fonts"), ["r.ttf"]);
        assert!(list("missing").is_empty());
        assert!(list("top").is_empty());
    }
}
