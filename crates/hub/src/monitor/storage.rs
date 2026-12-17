//! An installed app's storage, as Android's app info splits it: the app (`data/app/<pkg>`:
//! its APK, translated jar and AOT cache), its data (`data/data/<pkg>` and its own dirs in
//! the prefix's shared storage, `data/media/0/Android/{data,obb}/<pkg>`), of which the cache
//! (`cache`, `code_cache` and `Android/data/<pkg>/cache`), and its media
//! (`data/media/0/Android/media/<pkg>`). Sizes are the disk space the files take (allocated
//! blocks), symbolic links not followed.
//!
//! Clear cache empties the cache dirs and keeps them, as Android's does; the app may run.

use std::{
    fs, io,
    os::unix::fs::MetadataExt as _,
    path::{Path, PathBuf},
};

use prefix::Prefix;

/// Bytes an app takes on disk.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub(super) struct Storage {
    pub app: u64,
    /// Its data, the cache included.
    pub data: u64,
    pub cache: u64,
    pub media: u64,
}

impl Storage {
    pub fn total(&self) -> u64 {
        self.app + self.data + self.media
    }
}

/// `package`'s own dirs in the prefix's shared storage (`Android/<kind>/<package>`).
fn shared(prefix: &Prefix, kind: &str, package: &str) -> PathBuf {
    prefix
        .root
        .join("data/media/0/Android")
        .join(kind)
        .join(package)
}

/// `package`'s cache dirs.
fn cache_dirs(prefix: &Prefix, package: &str) -> [PathBuf; 3] {
    let data = prefix.data_dir(package);
    [
        data.join("cache"),
        data.join("code_cache"),
        shared(prefix, "data", package).join("cache"),
    ]
}

/// Walks `package`'s dirs (slow on big ones: call it off the UI thread).
pub(super) fn measure(prefix: &Prefix, package: &str) -> Storage {
    let cache = cache_dirs(prefix, package).iter().map(|d| size(d)).sum();
    Storage {
        app: size(&prefix.app_dir(package)),
        data: size(&prefix.data_dir(package))
            + size(&shared(prefix, "data", package))
            + size(&shared(prefix, "obb", package)),
        cache,
        media: size(&shared(prefix, "media", package)),
    }
}

/// Empties `package`'s cache dirs. `package` comes from packages.list; one that could leave
/// its dirs is refused.
pub(super) fn clear_cache(prefix: &Prefix, package: &str) -> io::Result<()> {
    if package.is_empty() || package.contains('/') || package.starts_with('.') {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "not a package name",
        ));
    }
    for dir in cache_dirs(prefix, package) {
        let entries = match fs::read_dir(&dir) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => continue,
            entries => entries?,
        };
        for entry in entries {
            let entry = entry?;
            match entry.file_type()?.is_dir() {
                true => prefix::remove_dir_all(&entry.path())?,
                false => fs::remove_file(entry.path())?,
            }
        }
    }
    Ok(())
}

/// The disk space of `path` and everything under it.
fn size(path: &Path) -> u64 {
    let Ok(meta) = fs::symlink_metadata(path) else {
        return 0;
    };
    let mut total = meta.blocks() * 512;
    if meta.is_dir()
        && let Ok(entries) = fs::read_dir(path)
    {
        total += entries.flatten().map(|e| size(&e.path())).sum::<u64>();
    }
    total
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cache_is_part_of_data_and_clearing_keeps_the_dirs() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/hub-tests/monitor-storage-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&root);
        let prefix = Prefix { root: root.clone() };
        let data = prefix.data_dir("com.a");
        let kib = vec![7u8; 64 << 10];
        for (dir, file) in [
            (prefix.app_dir("com.a"), "base.apk"),
            (data.join("files"), "f"),
            (data.join("cache/http"), "c"),
            (data.join("code_cache"), "c"),
            (shared(&prefix, "data", "com.a").join("cache"), "c"),
            (shared(&prefix, "media", "com.a"), "m"),
        ] {
            fs::create_dir_all(&dir).unwrap();
            fs::write(dir.join(file), &kib).unwrap();
        }
        let before = measure(&prefix, "com.a");
        // Each file takes at least its 64 KiB; dirs add their own blocks.
        assert!(before.app >= 64 << 10);
        assert!(before.cache >= 3 * (64 << 10));
        assert!(before.data >= before.cache + (64 << 10));
        assert!(before.media >= 64 << 10);
        clear_cache(&prefix, "com.a").unwrap();
        let after = measure(&prefix, "com.a");
        assert!(after.cache < 64 << 10);
        assert!(data.join("cache").is_dir() && data.join("code_cache").is_dir());
        assert!(data.join("files/f").is_file());
        assert_eq!(after.app, before.app);
        assert!(clear_cache(&prefix, "../x").is_err());
        fs::remove_dir_all(&root).unwrap();
    }
}
