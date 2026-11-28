//! Native state behind one `android.content.res.AssetManager`: the loaded
//! APKs (framework first, cookie 0), their combined [`ResourceTable`], the
//! caches every theme of that AssetManager shares, and file access to the APKs
//! (`assets/` listing, entries opened as streams or as file ranges).
//!
//! `ResourcesLoader` tables (AOSP `ResourcesProvider.loadFromTable`) override the APKs' simple
//! values: each table's entries for the current configuration, except strings (they would need
//! the loader's string pool) and bags. Material Components' dynamic and harmonized colors are
//! such tables.
//!
//! An opened APK is shared by every AssetManager of the process that opens
//! the same file ([`Apk::shared`]): framework-res is parsed once per process,
//! not once per AssetManager (an app has at least two: `Resources.getSystem()`
//! and its own).
//!
//! Ownership: each APK's `resources.arsc` is mapped (or, when compressed,
//! read into a boxed slice) once; [`Assets`] holds an `Arc` of every APK it
//! uses for its whole life, and its table borrows their arsc bytes. The borrow
//! is widened to `'static` inside this module only, and the table is declared
//! before the APKs so it is dropped first. Neither a mapping nor a boxed slice
//! moves its bytes, so moving `Assets` keeps the borrow valid. This is simpler
//! than a self-referencing crate and needs no leak.
//!
//! Every other read of an APK copies the bytes out (XML, images, assets), so after it the
//! mapping's pages except `resources.arsc`'s are released from the process's RSS
//! ([`Mapping::read_once`]), as they are once the central directory is indexed.

use super::super::mapping::{Mapped, Mapping};
use std::collections::HashMap;
use std::fs::File;
use std::io::{Cursor, Read};
use std::os::unix::fs::MetadataExt;
use std::sync::{Arc, LazyLock, Mutex, OnceLock, RwLock, RwLockReadGuard, Weak};

use apk::{Config, ResolvedBag, ResourceTable};
use zip::{CompressionMethod, ZipArchive};

use super::palette::{self, Overrides};

/// The APKs of one AssetManager and their resource table.
pub(crate) struct Assets {
    /// Borrows `apks[*].arsc`: must be declared (and so dropped) before `apks`.
    tables: RwLock<Tables>,
    apks: Vec<Arc<Apk>>,
}

/// One opened APK file, shared process-wide ([`Apk::shared`]).
struct Apk {
    /// The APK's path: the process-wide key of its decoded images.
    path: Arc<str>,
    /// Identifies the file behind `path` when it was opened: device, inode,
    /// modification time (ns). A reinstall replaces the file, so a later open
    /// of the same path gets a new `Apk`.
    file: (u64, u64, i128),
    /// The whole file, mapped.
    map: Mapped,
    /// `resources.arsc`, borrowed by `Assets::tables`. Never mutated or replaced.
    arsc: Arsc,
    /// Reads from `map`: the central directory parses from memory instead of
    /// with a `read` call per field (framework-res, 8,226 entries: 11 ms to
    /// ~1 ms).
    zip: Mutex<ZipArchive<Cursor<Mapped>>>,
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
    /// `resources.arsc` tables of the `ResourcesLoader`s, in precedence order (last wins).
    loaders: Vec<Box<[u8]>>,
    /// Their values under the current configuration, sorted by resource id:
    /// `(resid, data type, data)`.
    loader_values: Vec<(u32, u8, u32)>,
}

impl Assets {
    /// Loads the APKs at `paths`; the cookie of `paths[i]` is `i`.
    pub fn open(paths: &[String]) -> Result<Assets, String> {
        let apks = paths
            .iter()
            .map(|p| Apk::shared(p))
            .collect::<Result<Vec<_>, _>>()?;
        let arscs: Vec<&'static [u8]> = apks
            .iter()
            // SAFETY: the bytes live in the mapping or a `Box` of an `Apk` that
            // `apks` holds an `Arc` of; `apks` moves into the returned `Assets`
            // and is dropped after `tables` (field order), and the bytes never
            // move or change while any `Arc` lives. Only `Tables::table` hands
            // them out, reborrowed for the lifetime of `&Tables`.
            .map(|a| unsafe { &*std::ptr::from_ref::<[u8]>(a.arsc()) })
            .collect();
        let table = ResourceTable::new(&arscs).map_err(|e| format!("resources.arsc: {e}"))?;
        Ok(Assets {
            tables: RwLock::new(Tables {
                table,
                generation: 0,
                bags: Mutex::new(HashMap::new()),
                overrides: None,
                overrides_generation: 0,
                loaders: Vec::new(),
                loader_values: Vec::new(),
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
        if !t.loaders.is_empty() {
            // The tables parsed when set; they cannot fail now.
            t.loader_values = loader_values(&t.loaders, config).unwrap_or_default();
        }
        t.generation += 1;
        t.bags.get_mut().unwrap_or_else(|e| e.into_inner()).clear();
    }

    /// Makes `tables` (whole `resources.arsc` files, lowest precedence first) the loader
    /// tables; themes rebuild on their next use.
    pub fn set_loader_tables(&self, tables: Vec<Box<[u8]>>) -> Result<(), String> {
        let mut t = self.tables.write().unwrap_or_else(|e| e.into_inner());
        t.loader_values = loader_values(&tables, t.table.config())?;
        t.loaders = tables;
        t.generation += 1;
        t.bags.get_mut().unwrap_or_else(|e| e.into_inner()).clear();
        Ok(())
    }

    fn apk(&self, cookie: usize) -> Result<&Apk, String> {
        self.apks
            .get(cookie)
            .map(|a| &**a)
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
        range.rev().map(|i| (i, &*self.apks[i]))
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
            let size = entry.compressed_size();
            let r = f(entry.size(), &mut entry);
            drop(entry);
            apk.read_once(size);
            return Ok(r);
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

/// The bytes of file `path` in the APK at `apk`, through the copy this process's
/// AssetManagers already have open (no second read of its central directory).
pub(crate) fn read_shared(apk: &str, path: &str) -> Result<Arc<[u8]>, String> {
    Apk::shared(apk)?.read(path)
}

/// Every APK opened in this process, by path, while some AssetManager uses it.
static OPEN: LazyLock<Mutex<HashMap<Arc<str>, Weak<Apk>>>> = LazyLock::new(Default::default);

impl Apk {
    /// The APK at `path`: the one already open in this process when it is the
    /// same file, else newly opened.
    fn shared(path: &str) -> Result<Arc<Apk>, String> {
        let err = |e: &dyn std::fmt::Display| format!("{path}: {e}");
        let file = File::open(path).map_err(|e| err(&e))?;
        let meta = file.metadata().map_err(|e| err(&e))?;
        let id = (
            meta.dev(),
            meta.ino(),
            meta.mtime() as i128 * 1_000_000_000 + meta.mtime_nsec() as i128,
        );
        let mut open = OPEN.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(apk) = open.get(path).and_then(Weak::upgrade)
            && apk.file == id
        {
            return Ok(apk);
        }
        let apk = Arc::new(Apk::open(path, file, id)?);
        open.retain(|_, w| w.strong_count() > 0);
        open.insert(apk.path.clone(), Arc::downgrade(&apk));
        Ok(apk)
    }

    fn open(path: &str, file: File, id: (u64, u64, i128)) -> Result<Apk, String> {
        let map = Mapped(Arc::new(
            Mapping::new(&file).map_err(|e| format!("{path}: {e}"))?,
        ));
        let mut zip =
            ZipArchive::new(Cursor::new(map.clone())).map_err(|e| format!("{path}: {e}"))?;
        let err = |e: &dyn std::fmt::Display| format!("{path}: resources.arsc: {e}");
        // A split may carry no resources (an ABI split): an empty table keeps its cookie.
        let arsc = match zip.index_for_name("resources.arsc") {
            Some(i) => Apk::read_arsc(&mut zip, i, &map).map_err(|e| err(&e))?,
            None => Arsc::Empty,
        };
        let apk = Apk {
            path: path.into(),
            file: id,
            map,
            arsc,
            zip: Mutex::new(zip),
            xml: Mutex::new(HashMap::new()),
            asset_names: OnceLock::new(),
        };
        // The central directory is in `zip`'s index now.
        apk.map.0.release_except(apk.arsc_range());
        Ok(apk)
    }

    /// The bytes of `map` read often: `resources.arsc` when mapped.
    fn arsc_range(&self) -> std::ops::Range<usize> {
        match &self.arsc {
            Arsc::Mapped(r) => r.clone(),
            _ => 0..0,
        }
    }

    /// Notes a read of `len` bytes copied out of `map` ([`Mapping::read_once`]).
    fn read_once(&self, len: u64) {
        let len = usize::try_from(len).unwrap_or(usize::MAX);
        self.map.0.read_once(len, self.arsc_range());
    }

    /// Entry `i` of `zip` (`resources.arsc`): its range of `map` when stored, else read out.
    fn read_arsc(
        zip: &mut ZipArchive<Cursor<Mapped>>,
        i: usize,
        map: &Mapped,
    ) -> Result<Arsc, zip::result::ZipError> {
        let raw = zip.by_index_raw(i)?;
        let range = match (raw.compression(), raw.data_start()) {
            (CompressionMethod::Stored, Some(start)) => usize::try_from(start)
                .ok()
                .and_then(|s| Some(s..s.checked_add(usize::try_from(raw.size()).ok()?)?))
                .filter(|r| r.end <= map.as_ref().len()),
            _ => None,
        };
        drop(raw);
        Ok(match range {
            Some(r) => Arsc::Mapped(r),
            None => {
                let mut f = zip.by_index(i)?;
                let mut bytes = Vec::with_capacity(f.size() as usize);
                f.read_to_end(&mut bytes)?;
                Arsc::Read(bytes.into_boxed_slice())
            }
        })
    }

    fn arsc(&self) -> &[u8] {
        match &self.arsc {
            Arsc::Mapped(r) => &self.map.as_ref()[r.clone()],
            Arsc::Read(b) => b,
            Arsc::Empty => &EMPTY_TABLE,
        }
    }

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
        let size = f.compressed_size();
        let mut bytes = Vec::with_capacity(f.size() as usize);
        f.read_to_end(&mut bytes)
            .map_err(|e| format!("{path}: {e}"))?;
        drop(f);
        drop(zip);
        self.read_once(size);
        Ok(bytes.into())
    }
}

/// Where `resources.arsc` is: a range of the mapped APK when stored
/// uncompressed (as `aapt2` stores it), else read out.
enum Arsc {
    Mapped(std::ops::Range<usize>),
    Read(Box<[u8]>),
    /// No `resources.arsc`: [`EMPTY_TABLE`].
    Empty,
}

/// A `ResTable_header` of no packages: type `RES_TABLE_TYPE`, header and chunk size 12.
static EMPTY_TABLE: [u8; 12] = [2, 0, 12, 0, 12, 0, 0, 0, 0, 0, 0, 0];

impl Tables {
    pub fn table(&self) -> &ResourceTable<'_> {
        &self.table
    }

    pub fn generation(&self) -> u64 {
        self.generation
    }

    /// The value replacing resource `resid`, as `(data type, data)`: a loader table's, else
    /// the Material You color replacing a framework-res color.
    pub fn value_override(&self, resid: u32) -> Option<(u8, u32)> {
        if let Ok(i) = self
            .loader_values
            .binary_search_by_key(&resid, |&(id, _, _)| id)
        {
            let (_, ty, data) = self.loader_values[i];
            return Some((ty, data));
        }
        let argb = palette::lookup(self.overrides.as_deref()?, resid)?;
        Some((apk::Value::TYPE_INT_COLOR_ARGB8, argb))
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

/// The simple non-string values of `tables` under `config`, a later table's value of an id
/// replacing an earlier one's; sorted by id.
fn loader_values(tables: &[Box<[u8]>], config: &Config) -> Result<Vec<(u32, u8, u32)>, String> {
    let mut values = HashMap::new();
    for arsc in tables {
        let mut table =
            ResourceTable::new(&[&arsc[..]]).map_err(|e| format!("loader table: {e}"))?;
        table.set_config(config);
        let packages: Vec<u8> = table.packages().map(|p| p.id).collect();
        for pkg in packages {
            for ty in table.types(pkg) {
                let ty = ty.map_err(|e| format!("loader table: {e}"))?;
                let base = (pkg as u32) << 24 | (ty.id as u32) << 16;
                for e in 0..ty.entry_count {
                    let Ok(Some(entry)) = table.entry(base | e) else {
                        continue;
                    };
                    if let Some(v) = entry.value()
                        && v.data_type != apk::Value::TYPE_STRING
                    {
                        values.insert(base | e, (v.data_type, v.data));
                    }
                }
            }
        }
    }
    let mut v: Vec<(u32, u8, u32)> = values.into_iter().map(|(id, (t, d))| (id, t, d)).collect();
    v.sort_unstable_by_key(|&(id, _, _)| id);
    Ok(v)
}

#[cfg(test)]
mod tests {
    use std::io::Write;
    use std::path::PathBuf;

    use zip::ZipWriter;
    use zip::write::SimpleFileOptions;

    use super::*;

    /// An empty `ResTable` chunk: no string pool, no packages.
    const EMPTY_TABLE: [u8; 12] = [2, 0, 12, 0, 12, 0, 0, 0, 0, 0, 0, 0];

    /// Writes an APK at `target/test-assets/<name>` with `resources.arsc`
    /// (stored or deflated) and `assets/a.txt` holding `text`.
    fn apk(name: &str, compress_arsc: bool, text: &str) -> PathBuf {
        let dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-assets");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join(name);
        let tmp = dir.join(format!("{name}.tmp"));
        let mut z = ZipWriter::new(File::create(&tmp).unwrap());
        let method = |deflate| {
            SimpleFileOptions::default().compression_method(if deflate {
                CompressionMethod::Deflated
            } else {
                CompressionMethod::Stored
            })
        };
        z.start_file("resources.arsc", method(compress_arsc))
            .unwrap();
        z.write_all(&EMPTY_TABLE).unwrap();
        z.start_file("assets/a.txt", method(true)).unwrap();
        z.write_all(text.as_bytes()).unwrap();
        z.finish().unwrap();
        // Replaced by rename, as installs do.
        std::fs::rename(&tmp, &path).unwrap();
        path
    }

    fn open(path: &std::path::Path) -> Assets {
        Assets::open(&[path.display().to_string()]).unwrap()
    }

    #[test]
    fn shares_open_apks() {
        let path = apk("shared.apk", false, "one");
        let a = open(&path);
        let b = open(&path);
        assert!(Arc::ptr_eq(&a.apks[0], &b.apks[0]));
        assert!(matches!(a.apks[0].arsc, Arsc::Mapped(_)));
        // Once no AssetManager uses it, the next open is a fresh one.
        let first = Arc::downgrade(&a.apks[0]);
        drop((a, b));
        assert!(first.upgrade().is_none());
        let c = open(&path);
        assert_eq!(&*c.read(0, "assets/a.txt").unwrap(), b"one");
    }

    #[test]
    fn mapping_outlives_replaced_file() {
        let path = apk("replaced.apk", false, "old");
        let old = open(&path);
        // A reinstall replaces the file: new opens see it, the old
        // AssetManager keeps reading its own (now unlinked) file.
        apk("replaced.apk", false, "new");
        let new = open(&path);
        assert!(!Arc::ptr_eq(&old.apks[0], &new.apks[0]));
        std::fs::remove_file(&path).unwrap();
        assert_eq!(&*old.read(0, "assets/a.txt").unwrap(), b"old");
        assert_eq!(&*new.read(0, "assets/a.txt").unwrap(), b"new");
        assert_eq!(old.tables().table().packages().count(), 0);
        drop(new);
        assert_eq!(old.apks[0].arsc(), EMPTY_TABLE);
    }

    #[test]
    fn reads_compressed_arsc() {
        let path = apk("deflated.apk", true, "x");
        let a = open(&path);
        assert!(matches!(a.apks[0].arsc, Arsc::Read(_)));
        assert_eq!(a.apks[0].arsc(), EMPTY_TABLE);
    }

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
