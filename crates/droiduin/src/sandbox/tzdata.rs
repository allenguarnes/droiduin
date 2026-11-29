//! Android's time zone database file (`tzdata`), made from the host's zoneinfo: the file
//! bionic's `localtime`, libcore's `ZoneInfoDb` and native time zone code that reads it
//! directly (Rust and ICU-style libraries) open at `/apex/com.android.tzdata/etc/tz/tzdata`
//! (older Android: `/system/usr/share/zoneinfo/tzdata`), which the view shows read-only
//! ([`super::paths::TZDATA`]).
//!
//! Format (AOSP `system/timezone` `ZoneCompactor.java`, big-endian): a header of the version
//! (`tzdata2024a`, NUL-padded to 12 bytes) and the offsets of the index, the data and the end
//! of the data; the index, one entry per zone ID sorted by name (the ID NUL-padded to 40
//! bytes, its data's offset from the data start and length, and an unused 0); then each
//! zone's TZif file, links sharing their target's.
//!
//! The zone and link IDs and the version come from the host's `tzdata.zi` (zic's input, which
//! the zoneinfo of every major distribution ships), the TZif data from the files beside it:
//! the same rules the JVM and the host's libc use. The file is kept in the prefix and remade
//! when the host's version changes ([`ensure`]); a host without `tzdata.zi` gets none.

use std::{
    collections::BTreeMap,
    fs,
    io::{self, BufRead as _, Read as _},
    path::Path,
};

/// The file, in the prefix.
pub(super) const FILE: &str = "system/tzdata";
/// The host's zoneinfo.
const ZONEINFO: &str = "/usr/share/zoneinfo";
/// The header's version field's size, with the NUL.
const VERSION_LEN: usize = 12;
/// `ZoneCompactor`'s `MAXNAME`: an index entry's name field, with the NUL.
const NAME_LEN: usize = 40;

/// Makes `dst` from the host's zoneinfo unless it is there for the host's version already.
/// `Ok(false)` when the host has no `tzdata.zi`.
pub(super) fn ensure(dst: &Path) -> io::Result<bool> {
    ensure_from(Path::new(ZONEINFO), dst)
}

fn ensure_from(zoneinfo: &Path, dst: &Path) -> io::Result<bool> {
    let zi = zoneinfo.join("tzdata.zi");
    let mut first = String::new();
    match fs::File::open(&zi) {
        Ok(f) => io::BufReader::new(f).read_line(&mut first)?,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(false),
        Err(e) => return Err(e),
    };
    let header = header_version(version(&first));
    let mut have = [0; VERSION_LEN];
    if fs::File::open(dst)
        .and_then(|mut f| f.read_exact(&mut have))
        .is_ok()
        && have == header
    {
        return Ok(true);
    }
    let (zones, links) = ids(&fs::read_to_string(&zi)?);
    let mut data = Vec::with_capacity(zones.len());
    for id in zones {
        match fs::read(zoneinfo.join(&id)) {
            Ok(tzif) if tzif.starts_with(b"TZif") => data.push((id, tzif)),
            // zic leaves out zones it can't represent; so does the index.
            Ok(_) => {}
            Err(e) if e.kind() == io::ErrorKind::NotFound => {}
            Err(e) => return Err(e),
        }
    }
    let file = compact(header, &data, &links);
    if let Some(dir) = dst.parent() {
        fs::create_dir_all(dir)?;
    }
    // Atomic: other runs of the prefix may be reading it.
    let tmp = dst.with_extension(format!("tmp{}", std::process::id()));
    fs::write(&tmp, file)?;
    fs::rename(&tmp, dst)?;
    Ok(true)
}

/// The version `tzdata.zi`'s first line names (`# version 2025b`, or `2025b-dirty` from a
/// git build): its release part.
fn version(first_line: &str) -> &str {
    let v = first_line
        .strip_prefix("# version ")
        .unwrap_or_default()
        .trim();
    v.split(|c: char| !c.is_ascii_alphanumeric())
        .next()
        .unwrap_or_default()
}

/// The header's version field: `tzdata<version>`, NUL-padded (cut to fit).
fn header_version(version: &str) -> [u8; VERSION_LEN] {
    let mut field = [0; VERSION_LEN];
    for (dst, src) in field[..VERSION_LEN - 1]
        .iter_mut()
        .zip(b"tzdata".iter().chain(version.as_bytes()))
    {
        *dst = *src;
    }
    field
}

/// The zone IDs (`Z <id> ...` lines) and links (`L <target> <id>`) of `tzdata.zi`.
fn ids(zi: &str) -> (Vec<String>, Vec<(String, String)>) {
    let (mut zones, mut links) = (Vec::new(), Vec::new());
    for line in zi.lines() {
        let mut words = line.split_whitespace();
        match (words.next(), words.next(), words.next()) {
            (Some("Z"), Some(id), _) => zones.push(id.to_owned()),
            (Some("L"), Some(target), Some(id)) => links.push((id.to_owned(), target.to_owned())),
            _ => {}
        }
    }
    (zones, links)
}

/// The `tzdata` file of `zones` (ID, TZif data) and `links` (ID, target ID), as
/// `ZoneCompactor` writes it. IDs too long for the index and links to missing zones are left
/// out.
fn compact(
    version: [u8; VERSION_LEN],
    zones: &[(String, Vec<u8>)],
    links: &[(String, String)],
) -> Vec<u8> {
    // Each ID's data, as (offset, length).
    let mut index: BTreeMap<&str, (u32, u32)> = BTreeMap::new();
    let mut offset = 0u32;
    for (id, tzif) in zones {
        index.insert(id, (offset, tzif.len() as u32));
        offset += tzif.len() as u32;
    }
    for (id, target) in links {
        // Links lead to zones, never to other links (zic's input says so).
        if let Some(&at) = index.get(target.as_str()) {
            index.entry(id).or_insert(at);
        }
    }
    index.retain(|id, _| id.len() < NAME_LEN);
    let index_offset = VERSION_LEN + 12;
    let data_offset = index_offset + index.len() * (NAME_LEN + 12);
    let final_offset = data_offset + offset as usize;
    let mut out = Vec::with_capacity(final_offset);
    out.extend(version);
    for n in [index_offset, data_offset, final_offset] {
        out.extend((n as u32).to_be_bytes());
    }
    for (id, (start, len)) in &index {
        let mut name = [0; NAME_LEN];
        name[..id.len()].copy_from_slice(id.as_bytes());
        out.extend(name);
        for n in [*start, *len, 0] {
            out.extend(n.to_be_bytes());
        }
    }
    for (_, tzif) in zones {
        out.extend(tzif);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Reads `file` as bionic does: the version and each ID's data.
    fn read(file: &[u8]) -> (String, BTreeMap<String, Vec<u8>>) {
        let int = |at| int_at(file, at);
        let text = |b: &[u8]| String::from_utf8(b.split(|&c| c == 0).next().unwrap().to_vec());
        let (index, data, end) = (int(12), int(16), int(20));
        assert_eq!(end, file.len());
        let mut zones = BTreeMap::new();
        for entry in file[index..data].chunks(NAME_LEN + 12) {
            let (start, len) = (int_at(entry, NAME_LEN), int_at(entry, NAME_LEN + 4));
            let at = data + start;
            zones.insert(
                text(&entry[..NAME_LEN]).unwrap(),
                file[at..at + len].to_vec(),
            );
        }
        (text(&file[..VERSION_LEN]).unwrap(), zones)
    }

    fn int_at(b: &[u8], at: usize) -> usize {
        u32::from_be_bytes(b[at..at + 4].try_into().unwrap()) as usize
    }

    #[test]
    fn compacts_as_zone_compactor() {
        let zi = "# version 2025b-dirty\nR X 1 2 - - 0 - -\nZ Europe/Paris 0:9:21 - LMT 1891\n\
                  1 - CE%sT\nZ Asia/Tokyo 9:18:59 - LMT 1887\nL Europe/Paris Europe/Monaco\n\
                  L Nowhere/Zone Nowhere/Link\n";
        assert_eq!(version(zi.lines().next().unwrap()), "2025b");
        let (ids, links) = ids(zi);
        assert_eq!(ids, ["Europe/Paris", "Asia/Tokyo"]);
        let zones: Vec<(String, Vec<u8>)> = ids
            .into_iter()
            .map(|id| (id.clone(), format!("TZif {id}").into_bytes()))
            .collect();
        let file = compact(header_version("2025b"), &zones, &links);
        let (version, read) = read(&file);
        assert_eq!(version, "tzdata2025b");
        let names: Vec<&str> = read.keys().map(String::as_str).collect();
        assert_eq!(names, ["Asia/Tokyo", "Europe/Monaco", "Europe/Paris"]);
        assert_eq!(read["Europe/Monaco"], b"TZif Europe/Paris");
        assert_eq!(read["Asia/Tokyo"], b"TZif Asia/Tokyo");
        assert_eq!(&header_version("2025bbbbbbbbb")[..], b"tzdata2025b\0");
    }

    /// The host's file, when it has a zoneinfo: made once, kept while the version holds.
    #[test]
    fn from_the_host() {
        let zoneinfo = Path::new(ZONEINFO);
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("tzdata-{}", std::process::id()));
        let dst = dir.join("tzdata");
        if !ensure_from(zoneinfo, &dst).unwrap() {
            return;
        }
        let file = fs::read(&dst).unwrap();
        let (version, zones) = read(&file);
        assert!(version.starts_with("tzdata20"), "{version}");
        assert!(zones.len() > 300, "{}", zones.len());
        assert!(zones.values().all(|z| z.starts_with(b"TZif")));
        assert_eq!(zones["UTC"], fs::read(zoneinfo.join("UTC")).unwrap());
        let modified = fs::metadata(&dst).unwrap().modified().unwrap();
        assert!(ensure_from(zoneinfo, &dst).unwrap());
        assert_eq!(fs::metadata(&dst).unwrap().modified().unwrap(), modified);
        fs::remove_dir_all(&dir).unwrap();
    }
}
