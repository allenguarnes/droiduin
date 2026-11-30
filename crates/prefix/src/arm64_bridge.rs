//! Installing the arm64 bridge component (`components/arm64-bridge`, ARM translation: what
//! the source tree's `bridge/package.sh` makes) from its archive, for the hub's Components page
//! and `droiduin component build arm64-bridge`: a `.tar.zst` of one directory named
//! after the version, holding the component's files and `SHA256SUMS`, their SHA-256 in
//! `sha256sum`'s format. The archive is unpacked beside the installed versions, every file
//! is checked against the list (none missing, none extra), and only then does the version
//! take its place and become the active one.

use std::{
    collections::BTreeSet,
    fs,
    io::{self, BufReader, Read as _},
    os::unix::fs::PermissionsExt as _,
    path::{Component as PathPart, Path, PathBuf},
};

use crate::components::{Component, valid_version};
use sha2::{Digest as _, Sha256};

/// The list of the component's files, in its directory.
const SUMS: &str = "SHA256SUMS";

/// The file without which it is not this component: the library Droiduin loads.
const ENTRY: &str = "lib/libdroiduin_arm64_bridge.so";

/// More than any version unpacks to (0.3: 31 MB): an archive that claims more is refused.
const MAX_BYTES: u64 = 1 << 30;

/// Installs the archive at `archive` and makes it the active version, removing the one it
/// replaces. Returns the version installed.
pub fn install(component: &Component, archive: &Path) -> Result<String, String> {
    let incoming = component
        .dir
        .join(format!(".incoming-{}", std::process::id()));
    _ = fs::remove_dir_all(&incoming);
    let result = unpack(archive, &incoming)
        .map_err(|e| format!("not an ARM translation archive ({e})"))
        .and_then(|version| {
            verify(&incoming.join(&version))?;
            let dir = component.version_dir(&version);
            let place = || -> io::Result<()> {
                if dir.exists() {
                    fs::remove_dir_all(&dir)?;
                }
                fs::rename(incoming.join(&version), &dir)?;
                component.activate(&version)?;
                component.drop_previous().map(|_| ())
            };
            place().map_err(|e| e.to_string())?;
            Ok(version)
        });
    _ = fs::remove_dir_all(&incoming);
    result
}

/// Unpacks the `.tar.zst` at `archive` into `to`: one top directory, whose name (the
/// version) is returned, of directories and regular files.
fn unpack(archive: &Path, to: &Path) -> io::Result<String> {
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
/// no other file, and the library Droiduin loads among them.
pub fn verify(dir: &Path) -> Result<(), String> {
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
    if !listed.contains(ENTRY) {
        return Err(format!("{SUMS} lists no {ENTRY}"));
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
    Ok(())
}

fn sha256(path: &Path) -> io::Result<String> {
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

    /// A component directory `dir/1.0` with the entry library and one more file, listed.
    fn version(dir: &Path) -> PathBuf {
        let v = dir.join("1.0");
        fs::create_dir_all(v.join("lib")).unwrap();
        fs::write(v.join(ENTRY), "entry").unwrap();
        fs::write(v.join("NOTICE"), "notice").unwrap();
        let sums = [ENTRY, "NOTICE"]
            .map(|f| format!("{}  {f}\n", sha256(&v.join(f)).unwrap()))
            .concat();
        fs::write(v.join(SUMS), sums).unwrap();
        v
    }

    #[test]
    fn verifies_every_file_against_the_list() {
        // Under target/, never /tmp.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/arm-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let v = version(&dir);
        verify(&v).unwrap();
        // A file the list doesn't have, a changed one, a missing one.
        fs::write(v.join("lib/extra.so"), "x").unwrap();
        assert_eq!(verify(&v).unwrap_err(), "lib/extra.so: not in SHA256SUMS");
        fs::remove_file(v.join("lib/extra.so")).unwrap();
        fs::write(v.join("NOTICE"), "changed").unwrap();
        assert!(verify(&v).unwrap_err().starts_with("NOTICE: SHA-256 "));
        fs::remove_file(v.join("NOTICE")).unwrap();
        assert!(verify(&v).unwrap_err().starts_with("NOTICE: "));
        // A list that names a file outside, or lacks the entry library.
        fs::write(v.join(SUMS), format!("{}  ../x\n", "0".repeat(64))).unwrap();
        assert!(
            verify(&v)
                .unwrap_err()
                .contains("not a file of the component")
        );
        fs::write(v.join(SUMS), "").unwrap();
        assert!(verify(&v).unwrap_err().contains("lists no lib/"));
        // Not an archive at all: nothing is installed.
        let component = Component::new(dir.join("component"));
        fs::create_dir_all(&component.dir).unwrap();
        let e = install(&component, &v.join(ENTRY)).unwrap_err();
        assert!(e.starts_with("not an ARM translation archive"), "{e}");
        assert_eq!(component.current(), None);
        fs::remove_dir_all(dir).unwrap();
    }
}
