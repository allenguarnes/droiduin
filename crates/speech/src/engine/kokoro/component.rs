//! The Kokoro component: what to download (pinned URLs, sizes, SHA-256, licenses), and
//! installing and verifying it, for the hub to call. It lives under the prefix like CEF's
//! (`prefix::components`): one directory per version, `current` and `previous` pointers.
//!
//! ```text
//! components/speech/kokoro/<VERSION>/
//!   model.onnx          Kokoro-82M v1.0, fp16 ONNX (onnx-community), Apache-2.0
//!   voices/<id>.bin     English style packs (af_*, am_*, bf_*, bm_*), Apache-2.0
//!   cmudict.dict        CMU Pronouncing Dictionary, BSD-2-Clause, + CMUDICT-LICENSE
//!   libonnxruntime.so   ONNX Runtime for this CPU architecture, MIT, + ONNXRUNTIME-LICENSE,
//!                       ONNXRUNTIME-THIRD-PARTY-NOTICES (from Microsoft's PyPI wheel)
//!   MANIFEST            file, size, SHA-256, license, source URL; one line each
//! ```
//!
//! An install streams each download into a hidden temporary directory, checking size and
//! SHA-256 as it arrives, extracts the runtime from its wheel (checking the extracted files
//! too), then renames the directory into place and activates it. The previous version
//! stays for rollback; older ones are removed.
//!
//! `DROIDUIN_KOKORO_RELEASE` names a file that stands in for the pinned downloads, for tests
//! (small fake files served locally): one `name size sha256 url` line per file.

use std::{
    fmt::Write as _,
    fs,
    io::{self, Read, Write as _},
    path::{Path, PathBuf},
};

use prefix::components::Component;
use sha2::{Digest, Sha256};

use super::voices::{PACK_BYTES, VOICES};

/// The installed version's directory name: model build and runtime version.
pub const VERSION: &str = "1.0-fp16+onnxruntime-1.32.0";

const HF: &str = "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/1939ad2a8e416c0acfeecc08a694d14ef25f2231";
const CMUDICT: &str =
    "https://raw.githubusercontent.com/cmusphinx/cmudict/74790861f652b15e4ac49015a90074ad62a27690";

/// A file extracted from a downloaded archive.
#[derive(Debug, Clone, PartialEq)]
pub struct Member {
    /// Path inside the archive.
    pub path: &'static str,
    /// Installed name, relative to the version directory.
    pub name: &'static str,
    pub size: u64,
    pub sha256: &'static str,
}

/// One pinned download.
#[derive(Debug, Clone, PartialEq)]
pub struct Download {
    pub url: String,
    pub size: u64,
    pub sha256: &'static str,
    /// SPDX license of what gets installed from it.
    pub license: &'static str,
    /// Installed name for a plain file; empty for an archive (see `members`).
    pub name: String,
    /// Files to extract from a zip archive.
    pub members: &'static [Member],
}

impl Download {
    fn file(
        url: String,
        name: String,
        size: u64,
        sha256: &'static str,
        license: &'static str,
    ) -> Download {
        Download {
            url,
            size,
            sha256,
            license,
            name,
            members: &[],
        }
    }
}

const ORT_NOTICES: [(&str, &str, u64, &str); 2] = [
    (
        "onnxruntime/LICENSE",
        "ONNXRUNTIME-LICENSE",
        1073,
        "2f07c72751aed99790b8a4869cf2311df85a860b22ded05fa22803587a48922c",
    ),
    (
        "onnxruntime/ThirdPartyNotices.txt",
        "ONNXRUNTIME-THIRD-PARTY-NOTICES",
        334_795,
        "d8696258afcf9df7827a5e01d6b6d55ee9b461b4e82020f5f48242deb9cc2270",
    ),
];

const fn member(m: (&'static str, &'static str, u64, &'static str)) -> Member {
    Member {
        path: m.0,
        name: m.1,
        size: m.2,
        sha256: m.3,
    }
}

const ORT_X86_64: &[Member] = &[
    Member {
        path: "onnxruntime/capi/libonnxruntime.so.1.32.0",
        name: "libonnxruntime.so",
        size: 34_824_680,
        sha256: "6c1585d1bbf45b0712ea4a21b705c5fcb4ba04ff2e30f1fbf81a49faf658638f",
    },
    member(ORT_NOTICES[0]),
    member(ORT_NOTICES[1]),
];

const ORT_AARCH64: &[Member] = &[
    Member {
        path: "onnxruntime/capi/libonnxruntime.so.1.32.0",
        name: "libonnxruntime.so",
        size: 27_165_936,
        sha256: "49852228a93995158b2a813d4df487d47a1b76b0eaa894507ef49e91b6d7954a",
    },
    member(ORT_NOTICES[0]),
    member(ORT_NOTICES[1]),
];

/// The ONNX Runtime wheel for `arch` (`std::env::consts::ARCH`). Any CPython ABI tag works:
/// only the C API library and its notices are used.
fn runtime(arch: &str) -> Option<Download> {
    let (url, size, sha256, members) = match arch {
        "x86_64" => (
            "https://files.pythonhosted.org/packages/92/74/1f7c51522822e93aa91f633ebcd75688e2deebeca5901b2e6da8a8c5ad7c/onnxruntime-1.32.0-cp313-cp313-manylinux_2_28_x86_64.whl",
            27_780_404,
            "02ea12a28c069ea8510093d95a7f6ff8126bfd9fc5c0d3381c03b80fb2b424ba",
            ORT_X86_64,
        ),
        "aarch64" => (
            "https://files.pythonhosted.org/packages/96/c7/26be6be3ebe42597a521645a7bb18701ce0716af87af0cd2c9281d2e84a5/onnxruntime-1.32.0-cp313-cp313-manylinux_2_28_aarch64.whl",
            23_195_811,
            "54d02baff2df38777b4c3cc7af326406fe8b8a48f54720f4c446d2d327920a79",
            ORT_AARCH64,
        ),
        _ => return None,
    };
    Some(Download {
        url: url.to_owned(),
        size,
        sha256,
        license: "MIT",
        name: String::new(),
        members,
    })
}

/// Everything to download on this machine, or why it can't be installed here.
pub fn downloads() -> Result<Vec<Download>, String> {
    match std::env::var_os("DROIDUIN_KOKORO_RELEASE").filter(|p| !p.is_empty()) {
        Some(path) => {
            static RELEASE: std::sync::OnceLock<Result<Vec<Download>, String>> =
                std::sync::OnceLock::new();
            RELEASE.get_or_init(|| release(Path::new(&path))).clone()
        }
        None => downloads_for(std::env::consts::ARCH),
    }
}

/// A stand-in release file: `name size sha256 url` per line, plain files only.
fn release(path: &Path) -> Result<Vec<Download>, String> {
    let text = fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
    text.lines()
        .filter(|l| !l.trim().is_empty())
        .map(
            |line| match line.split_whitespace().collect::<Vec<_>>()[..] {
                [name, size, sha256, url] => Ok(Download::file(
                    url.to_owned(),
                    name.to_owned(),
                    size.parse().map_err(|_| format!("bad size in {line:?}"))?,
                    // Read once per process (`downloads`), so leaking it is bounded.
                    String::leak(sha256.to_ascii_lowercase()),
                    "test",
                )),
                _ => Err(format!("{}: bad line {line:?}", path.display())),
            },
        )
        .collect()
}

fn downloads_for(arch: &str) -> Result<Vec<Download>, String> {
    let runtime = runtime(arch).ok_or_else(|| format!("no ONNX Runtime build for {arch}"))?;
    let mut out = vec![
        Download::file(
            format!("{HF}/onnx/model_fp16.onnx"),
            "model.onnx".into(),
            163_234_740,
            "ba4527a874b42b21e35f468c10d326fdff3c7fc8cac1f85e9eb6c0dfc35c334a",
            "Apache-2.0",
        ),
        Download::file(
            format!("{CMUDICT}/cmudict.dict"),
            "cmudict.dict".into(),
            3_618_488,
            "81917843c7f44ce2b094ac63873c2c7a4cf802040792c455ba3ca406891c3d22",
            "BSD-2-Clause",
        ),
        Download::file(
            format!("{CMUDICT}/LICENSE"),
            "CMUDICT-LICENSE".into(),
            1754,
            "bd4ce8e44170a5f9f481310ca85c51de3c4f851a65e679b40e603b143bd3542a",
            "BSD-2-Clause",
        ),
        runtime,
    ];
    out.extend(VOICES.iter().map(|v| {
        Download::file(
            format!("{HF}/{}", v.file()),
            v.file(),
            PACK_BYTES,
            v.sha256,
            "Apache-2.0",
        )
    }));
    Ok(out)
}

/// Bytes to download on this machine.
pub fn download_size() -> u64 {
    downloads().map_or(0, |d| d.iter().map(|d| d.size).sum())
}

/// Installed files: `(name, size, sha256)`.
fn installed(downloads: &[Download]) -> impl Iterator<Item = (&str, u64, &str)> {
    downloads.iter().flat_map(|d| {
        let plain = (!d.name.is_empty()).then_some((d.name.as_str(), d.size, d.sha256));
        plain
            .into_iter()
            .chain(d.members.iter().map(|m| (m.name, m.size, m.sha256)))
    })
}

/// The component under a prefix root.
pub fn component(prefix_root: &Path) -> Component {
    Component::new(prefix_root.join("components/speech/kokoro"))
}

/// Checks every installed file's size and SHA-256 (reads about 400 MB).
pub fn verify(dir: &Path) -> Result<(), String> {
    for (name, size, sha256) in installed(&downloads()?) {
        let path = dir.join(name);
        let mut file = fs::File::open(&path).map_err(|e| format!("{}: {e}", path.display()))?;
        let (got_size, digest) = hash(&mut file, u64::MAX, &mut |_| {})
            .map_err(|e| format!("{}: {e}", path.display()))?;
        check(name, got_size, &digest, size, sha256)?;
    }
    Ok(())
}

/// Bytes done and total, while installing.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Progress {
    pub done: u64,
    pub total: u64,
}

/// Opens a URL for reading. The hub passes its HTTP client; tests read local files.
pub type Fetch<'a> = dyn FnMut(&str) -> Result<Box<dyn Read>, String> + 'a;

/// Downloads, verifies and activates [`VERSION`] (nothing to download if it is installed).
pub fn install(
    component: &Component,
    fetch: &mut Fetch<'_>,
    progress: &mut dyn FnMut(Progress),
) -> Result<(), String> {
    install_from(component, &downloads()?, fetch, progress)
}

fn install_from(
    component: &Component,
    downloads: &[Download],
    fetch: &mut Fetch<'_>,
    progress: &mut dyn FnMut(Progress),
) -> Result<(), String> {
    let dest = component.version_dir(VERSION);
    if !dest.is_dir() {
        fs::create_dir_all(&component.dir)
            .map_err(|e| format!("{}: {e}", component.dir.display()))?;
        let tmp = component.dir.join(format!(".tmp-{}", std::process::id()));
        let result = (|| {
            remove(&tmp).map_err(|e| e.to_string())?;
            fs::create_dir_all(tmp.join("voices"))
                .map_err(|e| format!("{}: {e}", tmp.display()))?;
            let total = downloads.iter().map(|d| d.size).sum();
            let mut done = 0;
            for d in downloads {
                fetch_one(d, &tmp, fetch, &mut |n| {
                    progress(Progress {
                        done: done + n,
                        total,
                    })
                })?;
                done += d.size;
            }
            fs::write(tmp.join("MANIFEST"), manifest(downloads))
                .map_err(|e| format!("{}: {e}", tmp.display()))?;
            fs::rename(&tmp, &dest).map_err(|e| format!("{}: {e}", dest.display()))
        })();
        if result.is_err() {
            _ = remove(&tmp);
        }
        result?;
    }
    component.activate(VERSION).map_err(|e| e.to_string())?;
    component.prune();
    Ok(())
}

/// One download into `dir`: a plain file, or an archive whose members get extracted.
fn fetch_one(
    d: &Download,
    dir: &Path,
    fetch: &mut Fetch<'_>,
    progress: &mut dyn FnMut(u64),
) -> Result<(), String> {
    let archive = dir.join(".archive");
    let to = if d.members.is_empty() {
        dir.join(&d.name)
    } else {
        archive.clone()
    };
    let mut body = fetch(&d.url)?;
    let mut file = fs::File::create(&to).map_err(|e| format!("{}: {e}", to.display()))?;
    let (size, digest) = copy_hashed(&mut body, &mut file, d.size + 1, progress)
        .map_err(|e| format!("{}: {e}", d.url))?;
    file.flush().map_err(|e| format!("{}: {e}", to.display()))?;
    check(&d.url, size, &digest, d.size, d.sha256)?;
    if d.members.is_empty() {
        return Ok(());
    }
    let result = extract(&archive, dir, d.members);
    _ = fs::remove_file(&archive);
    result
}

fn extract(archive: &Path, dir: &Path, members: &[Member]) -> Result<(), String> {
    let file = fs::File::open(archive).map_err(|e| format!("{}: {e}", archive.display()))?;
    let mut zip = zip::ZipArchive::new(file).map_err(|e| format!("bad archive: {e}"))?;
    for m in members {
        let mut entry = zip
            .by_name(m.path)
            .map_err(|e| format!("{}: {e}", m.path))?;
        let to = dir.join(m.name);
        let mut out = fs::File::create(&to).map_err(|e| format!("{}: {e}", to.display()))?;
        let (size, digest) = copy_hashed(&mut entry, &mut out, m.size + 1, &mut |_| {})
            .map_err(|e| format!("{}: {e}", m.path))?;
        check(m.path, size, &digest, m.size, m.sha256)?;
    }
    Ok(())
}

/// Copies at most `limit` bytes, hashing them; reports bytes done every 4 MB.
fn copy_hashed(
    from: &mut dyn Read,
    to: &mut dyn io::Write,
    limit: u64,
    progress: &mut dyn FnMut(u64),
) -> io::Result<(u64, String)> {
    let mut sha = Sha256::new();
    let mut buf = vec![0; 1 << 20];
    let (mut done, mut reported) = (0u64, 0u64);
    let mut from = from.take(limit);
    loop {
        let n = from.read(&mut buf)?;
        if n == 0 {
            break;
        }
        sha.update(&buf[..n]);
        to.write_all(&buf[..n])?;
        done += n as u64;
        if done - reported >= 4 << 20 {
            reported = done;
            progress(done);
        }
    }
    progress(done);
    Ok((done, hex(&sha.finalize())))
}

fn hash(
    from: &mut dyn Read,
    limit: u64,
    progress: &mut dyn FnMut(u64),
) -> io::Result<(u64, String)> {
    copy_hashed(from, &mut io::sink(), limit, progress)
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().fold(String::with_capacity(64), |mut s, b| {
        _ = write!(s, "{b:02x}");
        s
    })
}

fn check(
    what: &str,
    size: u64,
    digest: &str,
    want_size: u64,
    want_sha256: &str,
) -> Result<(), String> {
    if size != want_size {
        return Err(format!("{what}: {size} bytes, expected {want_size}"));
    }
    if digest != want_sha256 {
        return Err(format!("{what}: SHA-256 {digest}, expected {want_sha256}"));
    }
    Ok(())
}

/// `name size sha256 license url`, one installed file per line.
fn manifest(downloads: &[Download]) -> String {
    let mut out = format!("# Kokoro component {VERSION}: name size sha256 license source\n");
    for d in downloads {
        if !d.name.is_empty() {
            _ = writeln!(
                out,
                "{} {} {} {} {}",
                d.name, d.size, d.sha256, d.license, d.url
            );
        }
        for m in d.members {
            _ = writeln!(
                out,
                "{} {} {} {} {}#{}",
                m.name, m.size, m.sha256, d.license, d.url, m.path
            );
        }
    }
    out
}

fn remove(dir: &Path) -> io::Result<()> {
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

/// The library, model and dictionary paths of an installed version.
pub(crate) struct Paths {
    pub(crate) runtime: PathBuf,
    pub(crate) model: PathBuf,
    pub(crate) dictionary: PathBuf,
}

impl Paths {
    pub(crate) fn new(dir: &Path) -> Paths {
        Paths {
            runtime: dir.join("libonnxruntime.so"),
            model: dir.join("model.onnx"),
            dictionary: dir.join("cmudict.dict"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn scratch(name: &str) -> PathBuf {
        // Under target/, never /tmp.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/speech-tests/{name}-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn sha(bytes: &[u8]) -> &'static str {
        hex(&Sha256::digest(bytes)).leak()
    }

    #[test]
    fn every_arch_has_a_complete_pinned_set() {
        for arch in ["x86_64", "aarch64"] {
            let d = downloads_for(arch).unwrap();
            assert_eq!(d.len(), 4 + VOICES.len());
            for (name, size, sha256) in installed(&d) {
                assert!(size > 0 && sha256.len() == 64, "{name}");
            }
            assert!(installed(&d).any(|(n, ..)| n == "libonnxruntime.so"));
            assert!(d.iter().all(|d| d.url.starts_with("https://")));
        }
        assert!(downloads_for("riscv64").is_err());
        assert!(download_size() > 150 << 20);
    }

    #[test]
    fn reads_a_stand_in_release() {
        let dir = scratch("release");
        let file = dir.join("release");
        fs::write(
            &file,
            format!(
                "model.onnx 5 {} http://127.0.0.1:1/model\n\n",
                sha(b"model")
            ),
        )
        .unwrap();
        let d = release(&file).unwrap();
        assert_eq!(d.len(), 1);
        assert_eq!((d[0].name.as_str(), d[0].size), ("model.onnx", 5));
        assert_eq!(d[0].sha256, sha(b"model"));
        fs::write(&file, "model.onnx five x y\n").unwrap();
        assert!(release(&file).is_err());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn installs_verifies_and_rejects_corruption() {
        let dir = scratch("component");
        // A zip with one member, and a plain file.
        let mut zip_bytes = Vec::new();
        {
            let mut w = zip::ZipWriter::new(io::Cursor::new(&mut zip_bytes));
            w.start_file("pkg/lib.so", zip::write::SimpleFileOptions::default())
                .unwrap();
            w.write_all(b"library").unwrap();
            w.finish().unwrap();
        }
        let members: &'static [Member] = vec![Member {
            path: "pkg/lib.so",
            name: "libonnxruntime.so",
            size: 7,
            sha256: sha(b"library"),
        }]
        .leak();
        let downloads = vec![
            Download::file(
                "mem://model".into(),
                "model.onnx".into(),
                5,
                sha(b"model"),
                "Apache-2.0",
            ),
            Download {
                url: "mem://wheel".into(),
                size: zip_bytes.len() as u64,
                sha256: sha(&zip_bytes),
                license: "MIT",
                name: String::new(),
                members,
            },
        ];
        let serve = |body: Vec<u8>| -> Result<Box<dyn Read>, String> {
            Ok(Box::new(io::Cursor::new(body)))
        };
        let c = Component::new(dir.join("kokoro"));
        let mut reported = 0;
        let zip_clone = zip_bytes.clone();
        let mut fetch = |url: &str| match url {
            "mem://model" => serve(b"model".to_vec()),
            _ => serve(zip_clone.clone()),
        };
        install_from(&c, &downloads, &mut fetch, &mut |p| reported = p.done).unwrap();
        assert_eq!(c.current().as_deref(), Some(VERSION));
        let v = c.current_dir().unwrap();
        assert_eq!(fs::read(v.join("libonnxruntime.so")).unwrap(), b"library");
        assert_eq!(fs::read(v.join("model.onnx")).unwrap(), b"model");
        assert!(
            fs::read_to_string(v.join("MANIFEST"))
                .unwrap()
                .contains("libonnxruntime.so 7 ")
        );
        assert_eq!(reported, 5 + zip_bytes.len() as u64);
        assert!(!v.join(".archive").exists());

        // A corrupted download fails and leaves nothing behind.
        let c2 = Component::new(dir.join("kokoro2"));
        let mut bad = |url: &str| match url {
            "mem://model" => serve(b"mode!".to_vec()),
            _ => serve(zip_bytes.clone()),
        };
        let err = install_from(&c2, &downloads, &mut bad, &mut |_| {}).unwrap_err();
        assert!(err.contains("SHA-256"), "{err}");
        assert_eq!(c2.current(), None);
        assert!(c2.versions().is_empty());
        let mut long = |_: &str| serve(b"model and more".to_vec());
        let err = install_from(&c2, &downloads, &mut long, &mut |_| {}).unwrap_err();
        assert!(err.contains("bytes"), "{err}");
        fs::remove_dir_all(dir).unwrap();
    }
}
