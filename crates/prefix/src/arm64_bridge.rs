//! Installing the arm64 bridge component (`components/arm64-bridge`, ARM translation: what
//! the source tree's `bridge/package.sh` makes) from its archive, for the hub's Components page
//! and `droiduin component build arm64-bridge`: a `.tar.zst` of one directory named
//! after the version, holding the component's files and `SHA256SUMS`, their SHA-256 in
//! `sha256sum`'s format. The archive is unpacked beside the installed versions, every file
//! is checked against the list (none missing, none extra), and only then does the version
//! take its place and become the active one — [`crate::components`] does that unpacking and
//! checking for every component; here the one file whose presence makes a version this
//! component: the library Droiduin loads.

use std::{fs, path::Path};

use crate::components::{self, Component, SUMS};

/// The file without which it is not this component: the library Droiduin loads.
const ENTRY: &str = "lib/libdroiduin_arm64_bridge.so";

/// Installs the archive at `archive` and makes it the active version, removing the one it
/// replaces. Returns the version installed.
pub fn install(component: &Component, archive: &Path) -> Result<String, String> {
    let incoming = component
        .dir
        .join(format!(".incoming-{}", std::process::id()));
    _ = fs::remove_dir_all(&incoming);
    let result = components::unpack(archive, &incoming)
        .map_err(|e| format!("not an ARM translation archive ({e})"))
        .and_then(|version| {
            verify(&incoming.join(&version))?;
            component
                .place(&incoming, &version)
                .map_err(|e| e.to_string())?;
            Ok(version)
        });
    _ = fs::remove_dir_all(&incoming);
    result
}

/// Checks the version in `dir` against its list ([`components::check`]) and its entry
/// library.
pub fn verify(dir: &Path) -> Result<(), String> {
    let listed = components::check(dir)?;
    if !listed.contains(ENTRY) {
        return Err(format!("{SUMS} lists no {ENTRY}"));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;

    use super::*;

    /// A component directory `dir/1.0` with the entry library and one more file, listed.
    fn version(dir: &Path) -> PathBuf {
        let v = dir.join("1.0");
        fs::create_dir_all(v.join("lib")).unwrap();
        fs::write(v.join(ENTRY), "entry").unwrap();
        fs::write(v.join("NOTICE"), "notice").unwrap();
        let sums = [ENTRY, "NOTICE"]
            .map(|f| format!("{}  {f}\n", components::sha256(&v.join(f)).unwrap()))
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
        fs::remove_file(v.join(ENTRY)).unwrap();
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
