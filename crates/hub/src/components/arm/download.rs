//! "Download": the ARM translation archive published with this release of Droiduin, as a
//! file of its GitHub release ([`RELEASES`]). A release build carries the archive's
//! SHA-256, size and file name ([`BUILT`]: `packaging/build.sh` makes the archive before it
//! builds the hub), never fetched from where the archive is: the download is checked against
//! them as it arrives, into a temporary file in the component's directory, and then installed
//! as "Install from file…" installs a file (`prefix::arm64_bridge`). A build from source has
//! none, and offers no download.
//!
//! `DROIDUIN_ARM_COMPONENT_DOWNLOAD` names a file of one `<sha256> <size> <url>` line that
//! stands in for the published archive (tests: one served locally).

use std::{fs, io::Read, sync::atomic::AtomicBool};

use prefix::{arm64_bridge, components::Component};

use crate::http;

/// Where releases' files are: `<RELEASES>/v<version>/<file>`.
const RELEASES: &str = "https://github.com/allenguarnes/droiduin/releases/download";

/// `<sha256> <size> <file name>` of the archive this hub was released with
/// (`packaging/build.sh` sets it); unset in a build from source.
const BUILT: Option<&str> = option_env!("DROIDUIN_ARM_COMPONENT");

/// The archive Download fetches.
#[derive(Debug, Clone, PartialEq)]
pub struct Published {
    pub url: String,
    pub size: u64,
    /// Lowercase hex.
    pub sha256: String,
}

/// What Download fetches: the stand-in, else the archive this build was released with;
/// `None` (no download) in a build from source.
pub fn published() -> Option<Published> {
    let (line, url): (String, fn(&str) -> String) =
        match std::env::var_os("DROIDUIN_ARM_COMPONENT_DOWNLOAD").filter(|p| !p.is_empty()) {
            Some(path) => (fs::read_to_string(path).unwrap_or_default(), str::to_owned),
            None => (BUILT?.to_owned(), release_url),
        };
    let published = parse(&line, url);
    if published.is_none() {
        eprintln!("hub: components: no ARM translation download: malformed {line:?}");
    }
    published
}

/// The URL of this version's release file `file`.
fn release_url(file: &str) -> String {
    format!("{RELEASES}/v{}/{file}", env!("CARGO_PKG_VERSION"))
}

/// `<sha256> <size> <where>`, `where` made a URL by `url`.
fn parse(line: &str, url: fn(&str) -> String) -> Option<Published> {
    match line.split_whitespace().collect::<Vec<_>>()[..] {
        [sha256, size, place]
            if sha256.len() == 64 && sha256.bytes().all(|b| b.is_ascii_hexdigit()) =>
        {
            Some(Published {
                url: url(place),
                size: size.parse().ok()?,
                sha256: sha256.to_ascii_lowercase(),
            })
        }
        _ => None,
    }
}

/// Opens a URL for reading.
pub type Fetch<'a> = dyn FnMut(&str) -> Result<Box<dyn Read>, String> + 'a;

/// Downloads `published` (reporting bytes done; [`http::CANCELLED`] once `cancel` is set),
/// then installs it. Returns the version installed. The download is removed either way.
pub fn install(
    component: &Component,
    published: &Published,
    cancel: &AtomicBool,
    progress: &mut dyn FnMut(u64),
    fetch: &mut Fetch<'_>,
) -> Result<String, String> {
    fs::create_dir_all(&component.dir).map_err(|e| format!("{}: {e}", component.dir.display()))?;
    let archive = (component.dir).join(format!(".download-{}.tar.zst", std::process::id()));
    let result = (|| {
        let body = fetch(&published.url)?;
        let mut out =
            fs::File::create(&archive).map_err(|e| format!("{}: {e}", archive.display()))?;
        let name = published.url.rsplit('/').next().unwrap_or(&published.url);
        let want = http::Want {
            name,
            size: published.size,
            sha256: &published.sha256,
        };
        http::copy_checked(body, &mut out, &want, cancel, progress)?;
        drop(out);
        arm64_bridge::install(component, &archive)
    })();
    _ = fs::remove_file(&archive);
    result
}

#[cfg(test)]
mod tests {
    use std::{path::Path, sync::atomic::Ordering};

    use sha2::{Digest as _, Sha256};

    use super::*;

    fn scratch(name: &str) -> std::path::PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/hub-tests/arm-download-{name}-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    /// A component archive of version 9.9 (as `bridge/package.sh` makes it, in small).
    fn archive() -> Vec<u8> {
        let lib = b"stand-in";
        let sums = format!(
            "{}  lib/libdroiduin_arm64_bridge.so\n",
            http::hex(&Sha256::digest(lib))
        );
        let mut tar = tar::Builder::new(Vec::new());
        for (path, body) in [
            ("9.9/lib/libdroiduin_arm64_bridge.so", &lib[..]),
            ("9.9/SHA256SUMS", sums.as_bytes()),
        ] {
            let mut header = tar::Header::new_gnu();
            header.set_size(body.len() as u64);
            header.set_mode(0o644);
            header.set_cksum();
            tar.append_data(&mut header, path, body).unwrap();
        }
        zstd_stored(&tar.into_inner().unwrap())
    }

    /// `data` as one zstd frame of stored (uncompressed) blocks (RFC 8878, section 3.1.1).
    fn zstd_stored(data: &[u8]) -> Vec<u8> {
        let mut out = vec![0x28, 0xb5, 0x2f, 0xfd];
        // Single segment, 4-byte content size, no checksum or dictionary.
        out.push(0xa0);
        out.extend((data.len() as u32).to_le_bytes());
        let blocks: Vec<&[u8]> = data.chunks(128 << 10).collect();
        for (i, block) in blocks.iter().enumerate() {
            let last = (i + 1 == blocks.len()) as u32;
            out.extend(&((block.len() as u32) << 3 | last).to_le_bytes()[..3]);
            out.extend(*block);
        }
        out
    }

    fn published(url: String, body: &[u8]) -> Published {
        Published {
            url,
            size: body.len() as u64,
            sha256: http::hex(&Sha256::digest(body)),
        }
    }

    #[test]
    fn parses_the_release_value_and_the_stand_in() {
        let sha = "AB".repeat(32);
        let line = format!("{sha} 4194304 droiduin-arm64-bridge-1.0-x86_64.tar.zst");
        let p = parse(&line, release_url).unwrap();
        assert_eq!(p.sha256, "ab".repeat(32));
        assert_eq!(p.size, 4 << 20);
        assert_eq!(
            p.url,
            format!(
                "https://github.com/allenguarnes/droiduin/releases/download/v{}/\
                 droiduin-arm64-bridge-1.0-x86_64.tar.zst",
                env!("CARGO_PKG_VERSION")
            )
        );
        let url = "http://127.0.0.1:1/a.tar.zst";
        assert_eq!(
            parse(&format!("{sha} 1 {url}"), str::to_owned).unwrap().url,
            url
        );
        for bad in ["", "ab 1 x", &format!("{sha} big x"), &format!("{sha} 1")] {
            assert_eq!(parse(bad, release_url), None, "{bad}");
        }
        // A build from source has no published archive; a release build's parses.
        if let Some(built) = BUILT {
            assert!(parse(built, release_url).is_some(), "{built}");
        }
    }

    /// Downloads over HTTP, checks and installs; a download whose size or SHA-256 differs
    /// from what the hub carries installs nothing and leaves nothing behind.
    #[test]
    fn downloads_checks_and_installs() {
        let dir = scratch("install");
        let component = Component::new(dir.join("components/arm64-bridge"));
        let good = archive();
        let mut changed = good.clone();
        *changed.last_mut().unwrap() ^= 1;
        let base = http::serve(vec![
            ("/good.tar.zst".into(), good.clone()),
            ("/changed.tar.zst".into(), changed.clone()),
        ]);
        let cancel = AtomicBool::new(false);
        let leftovers = || fs::read_dir(&component.dir).unwrap().count();
        let run = |p: &Published| {
            let mut seen = 0;
            let result = install(
                &component,
                p,
                &cancel,
                &mut |n| seen = n,
                &mut |url: &str| http::open(url),
            );
            (result, seen)
        };

        // Another SHA-256: refused, naming both.
        let mut p = published(format!("{base}/changed.tar.zst"), &good);
        let (result, _) = run(&p);
        let e = result.unwrap_err();
        let got = http::hex(&Sha256::digest(&changed));
        assert_eq!(
            e,
            format!("changed.tar.zst: SHA-256 {got}, expected {}", p.sha256)
        );
        assert_eq!((component.current(), leftovers()), (None, 0));
        // Another size: refused.
        p.url = format!("{base}/good.tar.zst");
        p.size += 1;
        assert!(run(&p).0.unwrap_err().contains("bytes, expected"));
        p.size -= 2;
        assert!(run(&p).0.unwrap_err().contains("larger than"));
        assert_eq!((component.current(), leftovers()), (None, 0));
        // Not there: refused.
        let missing = published(format!("{base}/missing.tar.zst"), &good);
        assert!(run(&missing).0.is_err());

        // The published archive: installed, the download gone.
        let p = published(format!("{base}/good.tar.zst"), &good);
        let (result, seen) = run(&p);
        assert_eq!(result, Ok("9.9".into()));
        assert_eq!(seen, good.len() as u64);
        assert_eq!(component.current().as_deref(), Some("9.9"));
        let names: Vec<_> = fs::read_dir(&component.dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .filter(|n| n.starts_with('.'))
            .collect();
        assert!(names.is_empty(), "{names:?}");

        // Cancelled: nothing more installed, nothing left.
        component.remove_all().unwrap();
        cancel.store(true, Ordering::Relaxed);
        assert_eq!(run(&p).0, Err(http::CANCELLED.into()));
        assert_eq!((component.current(), leftovers()), (None, 0));
        fs::remove_dir_all(dir).unwrap();
    }
}
