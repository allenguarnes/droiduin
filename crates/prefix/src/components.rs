//! Hub-managed components under `components/<name>/` in the prefix: one directory per
//! installed version, a `current` file naming the active one, and `previous` naming the one
//! it replaced (kept for rollback, unless the component offers none:
//! [`Component::drop_previous`]). The hub installs and switches versions; the runtime only
//! reads `current`. Components: CEF (`cef`), behind `android.webkit.WebView`, Kokoro
//! (`speech/kokoro`), the natural text-to-speech voices, and the arm64 bridge
//! (`arm64-bridge`), the ARM translation runtime.
//!
//! ```text
//! components/cef/<version>/   libcef.so, resources, locales/ (a CEF minimal distribution's
//!                             Release/ and Resources/ merged)
//! components/cef/current      "<version>\n"
//! components/cef/previous     "<version>\n"
//! components/<name>/packages  package names a component installed
//!                             (`droiduin component install`)
//! ```

use std::{
    collections::BTreeSet,
    fs, io,
    io::{BufReader, Read as _},
    os::unix::fs::PermissionsExt as _,
    path::{Component as PathPart, Path, PathBuf},
};

use sha2::{Digest as _, Sha256};

/// One component's directory.
#[derive(Debug, Clone)]
pub struct Component {
    pub dir: PathBuf,
}

impl Component {
    pub fn new(dir: PathBuf) -> Component {
        Component { dir }
    }

    /// Where `version` is (or would be) installed.
    pub fn version_dir(&self, version: &str) -> PathBuf {
        self.dir.join(version)
    }

    /// The active version, if its directory exists.
    pub fn current(&self) -> Option<String> {
        self.read_pointer("current")
    }

    /// The active version's directory.
    pub fn current_dir(&self) -> Option<PathBuf> {
        self.current().map(|v| self.version_dir(&v))
    }

    /// The version the active one replaced, if its directory still exists.
    pub fn previous(&self) -> Option<String> {
        self.read_pointer("previous")
    }

    fn read_pointer(&self, name: &str) -> Option<String> {
        let text = fs::read_to_string(self.dir.join(name)).ok()?;
        let version = text.trim();
        (valid_version(version) && self.version_dir(version).is_dir()).then(|| version.to_owned())
    }

    fn write_pointer(&self, name: &str, version: Option<&str>) -> io::Result<()> {
        let path = self.dir.join(name);
        let Some(version) = version else {
            return match fs::remove_file(&path) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
                _ => Ok(()),
            };
        };
        let tmp = self.dir.join(format!(".{name}.tmp{}", std::process::id()));
        fs::write(&tmp, format!("{version}\n"))?;
        fs::rename(&tmp, &path)
    }

    /// Makes the installed `version` active, remembering the active one as previous.
    pub fn activate(&self, version: &str) -> io::Result<()> {
        if !valid_version(version) || !self.version_dir(version).is_dir() {
            return Err(io::Error::new(
                io::ErrorKind::NotFound,
                format!("{version} is not installed"),
            ));
        }
        let old = self.current();
        if old.as_deref() == Some(version) {
            return Ok(());
        }
        // `current` last: a reader sees either the old or the new version.
        self.write_pointer("previous", old.as_deref())?;
        self.write_pointer("current", Some(version))
    }

    /// Swaps the active and previous versions. Errors when there is no previous one.
    pub fn roll_back(&self) -> io::Result<String> {
        let previous = self.previous().ok_or_else(|| {
            io::Error::new(
                io::ErrorKind::NotFound,
                "no previous version to roll back to",
            )
        })?;
        let current = self.current();
        self.write_pointer("previous", current.as_deref())?;
        self.write_pointer("current", Some(&previous))?;
        Ok(previous)
    }

    /// Removes installed versions other than the current and previous ones (best effort:
    /// a version that can't be removed now is tried again at the next prune).
    pub fn prune(&self) {
        let keep = [self.current(), self.previous()];
        for version in self.versions() {
            if !keep.iter().flatten().any(|k| *k == version) {
                _ = fs::remove_dir_all(self.version_dir(&version));
            }
        }
    }

    /// Forgets the previous version and removes every installed one but the current, for a
    /// component that offers no rollback. Returns the previous version, if there was one.
    pub fn drop_previous(&self) -> io::Result<Option<String>> {
        let previous = self.previous();
        self.write_pointer("previous", None)?;
        self.prune();
        Ok(previous)
    }

    /// Removes every installed version and the pointers to them; anything else in the
    /// component's directory (the hub's update state) stays.
    pub fn remove_all(&self) -> io::Result<()> {
        for name in ["current", "previous"] {
            match fs::remove_file(self.dir.join(name)) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
                _ => {}
            }
        }
        for version in self.versions() {
            match fs::remove_dir_all(self.version_dir(&version)) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
                _ => {}
            }
        }
        Ok(())
    }

    /// Installed version directories (names), in no particular order.
    pub fn versions(&self) -> Vec<String> {
        let Ok(entries) = fs::read_dir(&self.dir) else {
            return Vec::new();
        };
        entries
            .flatten()
            .filter(|e| e.file_type().is_ok_and(|t| t.is_dir()))
            .filter_map(|e| e.file_name().into_string().ok())
            .filter(|n| valid_version(n))
            .collect()
    }

    /// The packages this component installed, recorded by [`Component::record_packages`]:
    /// one name per line, empty when it has installed none. `droiduin component remove`
    /// uninstalls these.
    pub fn installed_packages(&self) -> Vec<String> {
        fs::read_to_string(self.dir.join(PACKAGES_FILE))
            .unwrap_or_default()
            .lines()
            .filter(|line| !line.is_empty())
            .map(str::to_owned)
            .collect()
    }

    /// Records that this component installed the packages named, for
    /// [`Component::installed_packages`].
    pub fn record_packages(&self, names: &[&str]) -> io::Result<()> {
        let owned: BTreeSet<String> = self
            .installed_packages()
            .into_iter()
            .chain(names.iter().map(|n| (*n).to_owned()))
            .collect();
        let text = owned.iter().map(|n| format!("{n}\n")).collect::<String>();
        fs::write(self.dir.join(PACKAGES_FILE), text)
    }

    /// Forgets what [`Component::record_packages`] recorded.
    pub fn forget_packages(&self) -> io::Result<()> {
        match fs::remove_file(self.dir.join(PACKAGES_FILE)) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(()),
            r => r,
        }
    }
}

/// A version name usable as a directory: no separators, not hidden, not `.`/`..`.
pub fn valid_version(version: &str) -> bool {
    !version.is_empty()
        && !version.starts_with('.')
        && !version.contains(['/', '\0', '\n'])
        && Path::new(version).file_name().is_some()
}

/// The list of a version's files, in its directory.
pub const SUMS: &str = "SHA256SUMS";

/// The packages the component installed, in its directory, one name per line: written by
/// `droiduin component install`, read by `droiduin component remove`.
const PACKAGES_FILE: &str = "packages";

/// More than any component version unpacks to: an archive that claims more is refused.
const MAX_BYTES: u64 = 1 << 30;

impl Component {
    /// Installs the archive at `archive` and makes it the active version, removing the one
    /// it replaces: a `.tar.zst` of one directory named after the version, holding the
    /// component's files and `SHA256SUMS`, their SHA-256 in `sha256sum`'s format. Everything
    /// is unpacked and checked beside the installed versions, and only then does the version
    /// take its place ([`prefix::arm64_bridge`] installs its archive the same way, asking
    /// one file more). Returns the version installed.
    ///
    /// [`prefix::arm64_bridge`]: crate::arm64_bridge
    pub fn install(&self, archive: &Path) -> Result<String, String> {
        let incoming = self.dir.join(format!(".incoming-{}", std::process::id()));
        _ = fs::remove_dir_all(&incoming);
        let result = unpack(archive, &incoming)
            .map_err(|e| format!("not a component archive ({e})"))
            .and_then(|version| {
                check(&incoming.join(&version))?;
                self.place(&incoming, &version).map_err(|e| e.to_string())?;
                Ok(version)
            });
        _ = fs::remove_dir_all(&incoming);
        result
    }

    /// Moves the checked `version`, unpacked into `incoming`, into place, activates it and
    /// drops the version it replaces.
    pub(crate) fn place(&self, incoming: &Path, version: &str) -> io::Result<()> {
        let dir = self.version_dir(version);
        if dir.exists() {
            fs::remove_dir_all(&dir)?;
        }
        fs::rename(incoming.join(version), &dir)?;
        self.activate(version)?;
        self.drop_previous()?;
        Ok(())
    }
}

/// Unpacks the `.tar.zst` at `archive` into `to`: one top directory, whose name (the
/// version) is returned, of directories and regular files.
pub(crate) fn unpack(archive: &Path, to: &Path) -> io::Result<String> {
    let invalid = |why: &str| io::Error::new(io::ErrorKind::InvalidData, why.to_owned());
    let file = BufReader::with_capacity(1 << 20, fs::File::open(archive)?);
    let zstd = ruzstd::decoding::StreamingDecoder::new(file)
        .map_err(|e| invalid(&format!("not zstd: {e}")))?;
    let mut tar = tar::Archive::new(zstd);
    let mut version: Option<String> = None;
    let mut bytes = 0;
    for entry in tar.entries()? {
        let mut entry = entry?;
        let path = entry.path()?.into_owned();
        // `<version>/<file>`, of plain names: nothing absolute, no `..`.
        let mut parts = Vec::new();
        for part in path.components() {
            match part {
                PathPart::Normal(p) => parts.push(p.to_str().ok_or_else(|| invalid("a name"))?),
                PathPart::CurDir => {}
                _ => return Err(invalid("a path outside the archive's directory")),
            }
        }
        let Some((top, rest)) = parts.split_first() else {
            continue;
        };
        match &version {
            None if valid_version(top) => version = Some((*top).to_owned()),
            Some(v) if v == top => {}
            _ => return Err(invalid("not one directory named after a version")),
        }
        let out = to.join(top).join(rest.iter().collect::<PathBuf>());
        match entry.header().entry_type() {
            tar::EntryType::Directory => fs::create_dir_all(&out)?,
            tar::EntryType::Regular if !rest.is_empty() => {
                bytes += entry.size();
                if bytes > MAX_BYTES {
                    return Err(invalid("too large"));
                }
                if let Some(parent) = out.parent() {
                    fs::create_dir_all(parent)?;
                }
                io::copy(&mut entry, &mut fs::File::create(&out)?)?;
                let mode = entry.header().mode().unwrap_or(0o644) & 0o755 | 0o600;
                fs::set_permissions(&out, fs::Permissions::from_mode(mode))?;
            }
            _ => return Err(invalid("a link or special file")),
        }
    }
    version.ok_or_else(|| invalid("empty"))
}

/// Checks the version in `dir` against its list: every listed file there with that SHA-256,
/// no other file. Returns the listed names.
pub(crate) fn check(dir: &Path) -> Result<BTreeSet<String>, String> {
    let sums = fs::read_to_string(dir.join(SUMS)).map_err(|e| format!("{SUMS}: {e}"))?;
    let mut listed = BTreeSet::new();
    for line in sums.lines() {
        let (want, name) = line
            .split_once("  ")
            .filter(|(sum, name)| sum.len() == 64 && !name.starts_with('/'))
            .ok_or_else(|| format!("{SUMS}: malformed line"))?;
        if Path::new(name)
            .components()
            .any(|c| !matches!(c, PathPart::Normal(_)))
        {
            return Err(format!("{SUMS}: {name}: not a file of the component"));
        }
        let got = sha256(&dir.join(name)).map_err(|e| format!("{name}: {e}"))?;
        if !got.eq_ignore_ascii_case(want) {
            return Err(format!("{name}: SHA-256 {got}, expected {want}"));
        }
        listed.insert(name.to_owned());
    }
    let mut dirs = vec![dir.to_owned()];
    while let Some(d) = dirs.pop() {
        for entry in fs::read_dir(&d).map_err(|e| e.to_string())? {
            let path = entry.map_err(|e| e.to_string())?.path();
            let name = path.strip_prefix(dir).unwrap_or(&path).to_string_lossy();
            match fs::symlink_metadata(&path) {
                Ok(m) if m.is_dir() => dirs.push(path.clone()),
                Ok(m) if m.is_file() && (name == SUMS || listed.contains(&*name)) => {}
                _ => return Err(format!("{name}: not in {SUMS}")),
            }
        }
    }
    Ok(listed)
}

pub(crate) fn sha256(path: &Path) -> io::Result<String> {
    let mut file = fs::File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0; 1 << 16];
    loop {
        match file.read(&mut buf)? {
            0 => break,
            n => hasher.update(&buf[..n]),
        }
    }
    Ok(hasher
        .finalize()
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn activate_and_roll_back() {
        // Under target/, never /tmp.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let c = Component::new(dir.clone());
        assert_eq!(c.current(), None);
        assert!(c.activate("1.0").is_err(), "not installed");
        fs::create_dir_all(c.version_dir("1.0")).unwrap();
        fs::create_dir_all(c.version_dir("2.0+g1")).unwrap();
        c.activate("1.0").unwrap();
        assert_eq!((c.current(), c.previous()), (Some("1.0".into()), None));
        c.activate("2.0+g1").unwrap();
        assert_eq!(c.current().as_deref(), Some("2.0+g1"));
        assert_eq!(c.previous().as_deref(), Some("1.0"));
        assert_eq!(c.current_dir(), Some(dir.join("2.0+g1")));
        assert_eq!(c.roll_back().unwrap(), "1.0");
        assert_eq!(c.current().as_deref(), Some("1.0"));
        assert_eq!(c.previous().as_deref(), Some("2.0+g1"));
        let mut versions = c.versions();
        versions.sort();
        assert_eq!(versions, ["1.0", "2.0+g1"]);
        // Pruning keeps only the current and previous versions.
        fs::create_dir_all(c.version_dir("0.9")).unwrap();
        c.prune();
        let mut versions = c.versions();
        versions.sort();
        assert_eq!(versions, ["1.0", "2.0+g1"]);
        // A pointer to a removed version reads as none.
        fs::remove_dir(c.version_dir("2.0+g1")).unwrap();
        assert_eq!(c.previous(), None);
        assert!(c.roll_back().is_err());
        // Dropping the previous version leaves only the current one.
        fs::create_dir_all(c.version_dir("2.0+g1")).unwrap();
        c.activate("2.0+g1").unwrap();
        assert_eq!(c.drop_previous().unwrap().as_deref(), Some("1.0"));
        assert_eq!(
            (c.current().as_deref(), c.previous()),
            (Some("2.0+g1"), None)
        );
        assert_eq!(c.versions(), ["2.0+g1"]);
        assert!(!dir.join("previous").exists());
        assert_eq!(c.drop_previous().unwrap(), None);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn version_names_stay_inside_the_directory() {
        assert!(valid_version("158.0.3+g8c29be2+chromium-158.0.8127.18"));
        for bad in ["", ".", "..", ".tmp", "a/b", "a\nb"] {
            assert!(!valid_version(bad), "{bad:?}");
        }
    }

    /// A directory with a version `1.0` of a component: an app and a manifest, listed in
    /// its `SHA256SUMS`.
    fn unpacked(dir: &Path) -> PathBuf {
        let v = dir.join("1.0");
        fs::create_dir_all(v.join("apps")).unwrap();
        fs::write(v.join("apps/a.apk"), "apk").unwrap();
        fs::write(v.join("MANIFEST.txt"), "manifest").unwrap();
        let sums = ["apps/a.apk", "MANIFEST.txt"]
            .map(|f| format!("{}  {f}\n", sha256(&v.join(f)).unwrap()))
            .concat();
        fs::write(v.join(SUMS), sums).unwrap();
        v
    }

    #[test]
    fn checks_a_version_against_its_list() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-check-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let v = unpacked(&dir);
        let listed = check(&v).unwrap();
        assert_eq!(
            listed.iter().collect::<Vec<_>>(),
            ["MANIFEST.txt", "apps/a.apk"]
        );
        // A file the list doesn't have, a changed one, a missing one, a list line that is
        // not `sha256sum` output, and a name outside the version are all refused.
        fs::write(v.join("apps/extra"), "x").unwrap();
        assert_eq!(check(&v).unwrap_err(), "apps/extra: not in SHA256SUMS");
        fs::remove_file(v.join("apps/extra")).unwrap();
        fs::write(v.join("MANIFEST.txt"), "changed").unwrap();
        assert!(check(&v).unwrap_err().starts_with("MANIFEST.txt: SHA-256 "));
        fs::remove_file(v.join("MANIFEST.txt")).unwrap();
        assert!(check(&v).unwrap_err().starts_with("MANIFEST.txt: "));
        fs::write(v.join(SUMS), "not a sums line\n").unwrap();
        assert_eq!(check(&v).unwrap_err(), "SHA256SUMS: malformed line");
        fs::write(v.join(SUMS), format!("{}  ../x\n", "0".repeat(64))).unwrap();
        assert!(
            check(&v)
                .unwrap_err()
                .contains("not a file of the component")
        );
        // Without the list it is not a component version at all.
        fs::remove_file(v.join(SUMS)).unwrap();
        assert!(check(&v).unwrap_err().starts_with("SHA256SUMS: "));
        fs::remove_dir_all(&dir).unwrap();
    }

    /// The shared last step of installing a component from an archive.
    #[test]
    fn places_a_checked_version_and_replaces_the_old_one() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-place-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let component = Component::new(dir.join("test-component"));
        fs::create_dir_all(&component.dir).unwrap();
        let incoming = dir.join("incoming");
        unpacked(&incoming);
        component.place(&incoming, "1.0").unwrap();
        assert_eq!(component.current().as_deref(), Some("1.0"));
        assert_eq!(component.versions(), ["1.0"]);
        // A new version replaces the old one's directory whole, whatever it held, and
        // offers no rollback.
        fs::write(component.version_dir("1.0").join("leftover"), "x").unwrap();
        unpacked(&dir.join("incoming2"));
        component.place(&dir.join("incoming2"), "1.0").unwrap();
        assert_eq!(component.current().as_deref(), Some("1.0"));
        assert!(!component.version_dir("1.0").join("leftover").exists());
        assert_eq!(component.previous(), None);
        // A version the directory does not hold is not activated.
        assert!(component.place(&dir.join("nowhere"), "1.0").is_err());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn records_the_packages_it_installed() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-packages-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let component = Component::new(dir.join("test-component"));
        fs::create_dir_all(&component.dir).unwrap();
        assert_eq!(component.installed_packages(), [] as [String; 0]);
        component.record_packages(&["b.test", "a.test"]).unwrap();
        component.record_packages(&["a.test", "c.test"]).unwrap();
        assert_eq!(
            component.installed_packages(),
            ["a.test", "b.test", "c.test"]
        );
        fs::remove_dir_all(&dir).unwrap();
    }

    /// The version as an archive of the format [`unpack`] reads: a tar of `1.0/...` inside
    /// a hand-built zstd frame (no content size, no checksum, one raw block), the shape
    /// `zstd --no-check -1` produces.
    fn archive(v: &Path, to: &Path) -> PathBuf {
        let mut tar = Vec::new();
        {
            let mut builder = tar::Builder::new(&mut tar);
            for file in walk(v) {
                let name = format!("1.0/{}", file.strip_prefix(v).unwrap().to_string_lossy());
                let mut header = tar::Header::new_gnu();
                header.set_path(name).unwrap();
                header.set_size(fs::read(&file).unwrap().len() as u64);
                header.set_mode(0o644);
                header.set_entry_type(tar::EntryType::Regular);
                header.set_cksum();
                builder
                    .append(&header, fs::File::open(&file).unwrap())
                    .unwrap();
            }
            builder.into_inner().unwrap();
        }
        let size = tar.len();
        assert!(size < 1 << 17, "one raw block");
        // Last block, raw type: (1 | size << 3), three bytes little-endian.
        let block = 1u32 | ((size as u32) << 3);
        let mut frame = vec![
            0x28,
            0xB5,
            0x2F,
            0xFD,
            0x00,
            0x88,
            block as u8,
            (block >> 8) as u8,
            (block >> 16) as u8,
        ];
        frame.extend(tar);
        fs::write(to, frame).unwrap();
        to.to_owned()
    }

    fn walk(dir: &Path) -> Vec<PathBuf> {
        let mut files = Vec::new();
        for entry in fs::read_dir(dir).unwrap() {
            let path = entry.unwrap().path();
            if path.is_dir() {
                files.extend(walk(&path));
            } else {
                files.push(path);
            }
        }
        files.sort();
        files
    }

    /// Installing an archive: unpack, check, take the old version's place.
    #[test]
    fn installs_a_version_from_an_archive() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-archive-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let component = Component::new(dir.join("test-component"));
        fs::create_dir_all(&component.dir).unwrap();
        let built = unpacked(&dir);
        let zst = archive(&built, &dir.join("archive.tar.zst"));
        assert_eq!(component.install(&zst).unwrap(), "1.0");
        assert_eq!(component.current().as_deref(), Some("1.0"));
        assert_eq!(component.versions(), ["1.0"]);
        let v = component.version_dir("1.0");
        assert_eq!(fs::read(v.join("apps/a.apk")).unwrap(), b"apk");
        assert!(v.join(SUMS).is_file());
        // The same archive again replaces the version whole.
        fs::write(v.join("junk"), "x").unwrap();
        assert_eq!(component.install(&zst).unwrap(), "1.0");
        assert!(!component.version_dir("1.0").join("junk").exists());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn refuses_what_is_not_an_archive() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-install-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let component = Component::new(dir.join("test-component"));
        fs::create_dir_all(&component.dir).unwrap();
        fs::write(dir.join("not-an-archive"), "x").unwrap();
        let e = component.install(&dir.join("not-an-archive")).unwrap_err();
        assert!(e.starts_with("not a component archive"), "{e}");
        assert_eq!(component.current(), None);
        // Nothing is left behind of the refused install.
        assert_eq!(component.versions(), [] as [String; 0]);
        fs::remove_dir_all(&dir).unwrap();
    }
}
