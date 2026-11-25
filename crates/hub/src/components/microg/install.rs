//! Installing microG (`super`): its pinned release, downloading the two APKs (size and SHA-256
//! checked as they arrive, cancellable), installing them as packages with `droiduin install
//! --installer droiduin-component` (the only way their names install, see `prefix::microg`;
//! the install also checks microG's signing certificate), checking the installed APKs, and
//! removing them.
//!
//! ```text
//! components/microg/<VERSION>/MANIFEST   one `<package> <size> <sha256> <url>` line per APK
//! ```
//!
//! The APKs live where every package does (`data/app/<pkg>/base.apk`); the component
//! directory records the version the hub installed and what it checked.
//!
//! `DROIDUIN_MICROG_RELEASE` names a file of `<package> <size> <sha256> <url>` lines that
//! stands in for the pinned downloads, for tests (small test-signed APKs served locally).

use std::{
    fs,
    io::{self, Read, Write as _},
    path::Path,
    sync::atomic::{AtomicBool, Ordering},
};

use prefix::{Prefix, components::Component, microg, packages};
use sha2::{Digest as _, Sha256};

/// The microG release this hub installs (GitHub microg/GmsCore tag `v<VERSION>`).
pub const VERSION: &str = "0.3.18.252432";

const RELEASE: &str = "https://github.com/microg/GmsCore/releases/download/v0.3.18.252432";

/// One APK to download and install.
#[derive(Debug, Clone, PartialEq)]
pub struct Download {
    pub package: String,
    pub size: u64,
    /// Lowercase hex.
    pub sha256: String,
    pub url: String,
}

/// The pinned APKs: GmsCore and the Companion, the plain builds (not `-hw`, not the
/// `org.microg.gms` user build), both signed with microG's certificate
/// ([`microg::CERT_SHA256`]).
fn pinned() -> Vec<Download> {
    let apk = |package: &str, file: &str, size, sha256: &str| Download {
        package: package.into(),
        size,
        sha256: sha256.into(),
        url: format!("{RELEASE}/{file}"),
    };
    vec![
        apk(
            "com.google.android.gms",
            "com.google.android.gms-252432036.apk",
            108_520_063,
            "1094fa60ace2367ac52bd08d1bd4f33fa8144ba930e355121b28234b8ebbf382",
        ),
        apk(
            "com.android.vending",
            "com.android.vending-84022636.apk",
            4_212_484,
            "3f1bde2f72bca746fbb53b61a32c2a85fcb026f886ee96d6fe9a05de9a6c6d5b",
        ),
    ]
}

/// What to download: the pinned APKs, or `DROIDUIN_MICROG_RELEASE`'s.
pub fn downloads() -> Result<Vec<Download>, String> {
    match std::env::var_os("DROIDUIN_MICROG_RELEASE").filter(|p| !p.is_empty()) {
        Some(path) => release(Path::new(&path)),
        None => Ok(pinned()),
    }
}

/// `<package> <size> <sha256> <url>` lines (the stand-in release, and the installed MANIFEST).
fn parse(text: &str) -> Result<Vec<Download>, String> {
    text.lines()
        .filter(|l| !l.trim().is_empty())
        .map(
            |line| match line.split_whitespace().collect::<Vec<_>>()[..] {
                [package, size, sha256, url] if microg::is_reserved(package) => Ok(Download {
                    package: package.into(),
                    size: size.parse().map_err(|_| format!("bad size in {line:?}"))?,
                    sha256: sha256.to_ascii_lowercase(),
                    url: url.into(),
                }),
                _ => Err(format!("bad line {line:?}")),
            },
        )
        .collect()
}

fn release(path: &Path) -> Result<Vec<Download>, String> {
    let text = fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
    parse(&text).map_err(|e| format!("{}: {e}", path.display()))
}

fn manifest(downloads: &[Download]) -> String {
    downloads
        .iter()
        .map(|d| format!("{} {} {} {}\n", d.package, d.size, d.sha256, d.url))
        .collect()
}

/// Bytes a download fetches.
pub fn download_size() -> u64 {
    downloads().map_or(0, |d| d.iter().map(|d| d.size).sum())
}

/// The component under the prefix: which version the hub installed.
pub fn component(prefix: &Prefix) -> Component {
    Component::new(prefix.root.join("components/microg"))
}

/// What is installed.
#[derive(Debug, Clone, PartialEq)]
pub enum State {
    NotInstalled,
    /// The version this hub installs.
    Installed,
    /// An older version (this hub installs [`VERSION`]).
    Outdated(String),
}

pub fn state(component: &Component) -> State {
    match component.current() {
        None => State::NotInstalled,
        Some(v) if v == VERSION => State::Installed,
        Some(v) => State::Outdated(v),
    }
}

/// Where an install is.
#[derive(Debug, Clone, PartialEq)]
pub enum Progress {
    Downloading {
        done: u64,
        total: u64,
    },
    /// Installing (translating) this package.
    Installing(String),
}

/// The error a cancelled install ends with.
pub const CANCELLED: &str = "cancelled";

/// Runs `droiduin` with these arguments; `Err` is why it failed.
pub type Cli<'a> = dyn FnMut(&[&str]) -> Result<(), String> + 'a;

/// Opens a URL for reading.
pub type Fetch<'a> = dyn FnMut(&str) -> Result<Box<dyn Read>, String> + 'a;

/// Downloads and checks the APKs, installs them as packages (an update keeps their data),
/// then records [`VERSION`] as installed and forgets the version it replaced.
pub fn install(
    prefix: &Prefix,
    cancel: &AtomicBool,
    progress: &mut dyn FnMut(Progress),
    fetch: &mut Fetch<'_>,
    cli: &mut Cli<'_>,
) -> Result<(), String> {
    let downloads = downloads()?;
    let component = component(prefix);
    fs::create_dir_all(&component.dir).map_err(|e| format!("{}: {e}", component.dir.display()))?;
    let tmp = component.dir.join(format!(".tmp-{}", std::process::id()));
    let result = (|| {
        remove(&tmp)?;
        fs::create_dir_all(&tmp).map_err(|e| format!("{}: {e}", tmp.display()))?;
        let total = downloads.iter().map(|d| d.size).sum();
        let mut done = 0;
        for d in &downloads {
            let to = tmp.join(format!("{}.apk", d.package));
            let body = fetch(&d.url)?;
            let mut out = fs::File::create(&to).map_err(|e| format!("{}: {e}", to.display()))?;
            let mut report = |n| {
                progress(Progress::Downloading {
                    done: done + n,
                    total,
                })
            };
            copy_checked(body, &mut out, d, cancel, &mut report)?;
            done += d.size;
        }
        for d in &downloads {
            progress(Progress::Installing(d.package.clone()));
            let apk = tmp.join(format!("{}.apk", d.package));
            let apk = apk.to_string_lossy();
            cli(&["install", "--installer", microg::INSTALLER, &apk])?;
        }
        let dir = component.version_dir(VERSION);
        fs::create_dir_all(&dir).map_err(|e| format!("{}: {e}", dir.display()))?;
        fs::write(dir.join("MANIFEST"), manifest(&downloads))
            .map_err(|e| format!("{}: {e}", dir.display()))?;
        component.activate(VERSION).map_err(|e| e.to_string())?;
        component.drop_previous().map_err(|e| e.to_string())?;
        Ok(())
    })();
    _ = remove(&tmp);
    result
}

/// Copies `body` to `out`, checking `d`'s size and SHA-256; reports bytes done every 4 MiB.
fn copy_checked(
    mut body: Box<dyn Read>,
    out: &mut fs::File,
    d: &Download,
    cancel: &AtomicBool,
    progress: &mut dyn FnMut(u64),
) -> Result<(), String> {
    let mut hasher = Sha256::new();
    let mut buf = vec![0; 1 << 16];
    let mut n: u64 = 0;
    let mut reported = 0;
    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err(CANCELLED.into());
        }
        let read = match body.read(&mut buf) {
            Ok(0) => break,
            Ok(read) => read,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(format!("{}: {e}", d.url)),
        };
        n += read as u64;
        if n > d.size {
            return Err(format!("{}: larger than {} bytes", d.url, d.size));
        }
        hasher.update(&buf[..read]);
        out.write_all(&buf[..read]).map_err(|e| e.to_string())?;
        if n - reported >= 4 << 20 {
            reported = n;
            progress(n);
        }
    }
    progress(n);
    check(&d.package, n, &hex(&hasher.finalize()), d)
}

fn check(what: &str, size: u64, sha256: &str, d: &Download) -> Result<(), String> {
    if size != d.size {
        return Err(format!("{what}: {size} bytes, expected {}", d.size));
    }
    if sha256 != d.sha256 {
        return Err(format!("{what}: SHA-256 {sha256}, expected {}", d.sha256));
    }
    Ok(())
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// Checks that both packages are installed from the component and that their APKs are the
/// ones it downloaded (size and SHA-256).
pub fn verify(prefix: &Prefix, component: &Component) -> Result<(), String> {
    let dir = component.current_dir().ok_or("not installed")?;
    let text = fs::read_to_string(dir.join("MANIFEST")).map_err(|e| format!("MANIFEST: {e}"))?;
    let listed = packages::read(&prefix.packages_list()).map_err(|e| e.to_string())?;
    for d in parse(&text)? {
        let ours = listed
            .iter()
            .any(|p| p.name == d.package && p.installer.as_deref() == Some(microg::INSTALLER));
        if !ours {
            return Err(format!("{} is not installed", d.package));
        }
        let apk = prefix.app_dir(&d.package).join("base.apk");
        let mut file = fs::File::open(&apk).map_err(|e| format!("{}: {e}", apk.display()))?;
        let mut hasher = Sha256::new();
        let size =
            io::copy(&mut file, &mut hasher).map_err(|e| format!("{}: {e}", apk.display()))?;
        check(&d.package, size, &hex(&hasher.finalize()), &d)?;
    }
    Ok(())
}

/// Uninstalls the packages the component installed (with their data), then forgets it.
pub fn uninstall(prefix: &Prefix, component: &Component, cli: &mut Cli<'_>) -> Result<(), String> {
    let listed = packages::read(&prefix.packages_list()).map_err(|e| e.to_string())?;
    for p in listed
        .iter()
        .filter(|p| microg::is_reserved(&p.name))
        .filter(|p| p.installer.as_deref() == Some(microg::INSTALLER))
    {
        cli(&["uninstall", &p.name])?;
    }
    component.remove_all().map_err(|e| e.to_string())
}

fn remove(dir: &Path) -> Result<(), String> {
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(format!("{}: {e}", dir.display())),
        _ => Ok(()),
    }
}

/// [`Cli`] through the `droiduin` binary: its last output line is the error.
pub fn droiduin(args: &[&str]) -> Result<(), String> {
    eprintln!("hub: components: droiduin {}", args.join(" "));
    let out = std::process::Command::new(crate::paths::droiduin())
        .args(args)
        .stdin(std::process::Stdio::null())
        .output()
        .map_err(|e| format!("droiduin: {e}"))?;
    if out.status.success() {
        return Ok(());
    }
    let text = String::from_utf8_lossy(&out.stderr);
    let last = text.lines().rev().find(|l| !l.trim().is_empty());
    Err(last.map_or_else(
        || format!("droiduin {}: {}", args[0], out.status),
        |l| l.trim_start_matches("droiduin: ").to_owned(),
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn prefix(name: &str) -> Prefix {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/hub-tests/microg-{name}-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&root);
        fs::create_dir_all(root.join("data/system")).unwrap();
        Prefix { root }
    }

    fn download(package: &str, body: &[u8]) -> Download {
        Download {
            package: package.into(),
            size: body.len() as u64,
            sha256: hex(&Sha256::digest(body)),
            url: format!("http://example.invalid/{package}.apk"),
        }
    }

    #[test]
    fn pins_the_plain_builds() {
        let pinned = pinned();
        let packages: Vec<&str> = pinned.iter().map(|d| d.package.as_str()).collect();
        assert_eq!(packages, microg::PACKAGES);
        for d in &pinned {
            assert!(
                d.url.ends_with(".apk") && !d.url.ends_with("-hw.apk"),
                "{}",
                d.url
            );
            assert!(
                d.url.contains(&format!("/v{VERSION}/{}-", d.package)),
                "{}",
                d.url
            );
            assert_eq!(d.sha256.len(), 64);
        }
        // The manifest round-trips.
        assert_eq!(parse(&manifest(&pinned)).unwrap(), pinned);
        assert!(
            parse("com.example.app 1 00 http://x").is_err(),
            "not microG's"
        );
    }

    #[test]
    fn checks_size_and_digest() {
        let d = download("com.google.android.gms", b"apk");
        let p = prefix("check");
        let to = p.root.join("out.apk");
        let cancel = AtomicBool::new(false);
        let copy = |body: &'static [u8]| {
            let mut out = fs::File::create(&to).unwrap();
            copy_checked(Box::new(body), &mut out, &d, &cancel, &mut |_| {})
        };
        assert_eq!(copy(b"apk"), Ok(()));
        assert!(copy(b"apl").unwrap_err().contains("SHA-256"));
        assert!(copy(b"ap").unwrap_err().contains("2 bytes"));
        assert!(copy(b"apk!").unwrap_err().contains("larger"));
        cancel.store(true, Ordering::Relaxed);
        assert_eq!(copy(b"apk"), Err(CANCELLED.into()));
        fs::remove_dir_all(p.root).unwrap();
    }

    /// Installs through a stand-in CLI that records the install in packages.list as
    /// `droiduin install` would (copying the APK to base.apk), then checks and removes it.
    #[test]
    fn installs_verifies_and_uninstalls() {
        let p = prefix("install");
        let bodies: Vec<(&str, &[u8])> = vec![
            ("com.google.android.gms", b"gms apk"),
            ("com.android.vending", b"companion apk"),
        ];
        let downloads: Vec<Download> = bodies.iter().map(|(n, b)| download(n, b)).collect();
        let release = p.root.join("release");
        fs::write(&release, manifest(&downloads)).unwrap();
        // SAFETY (env): the only test in this crate reading DROIDUIN_MICROG_RELEASE.
        unsafe { std::env::set_var("DROIDUIN_MICROG_RELEASE", &release) };
        let mut fetch = |url: &str| -> Result<Box<dyn Read>, String> {
            let (_, body) = bodies.iter().find(|(n, _)| url.contains(n)).unwrap();
            Ok(Box::new(*body))
        };
        let mut calls = Vec::new();
        let list = p.packages_list();
        let mut cli = |args: &[&str]| -> Result<(), String> {
            calls.push(args.join(" "));
            match args {
                ["install", "--installer", installer, apk] => {
                    let name = Path::new(apk).file_stem().unwrap().to_str().unwrap();
                    let dir = p.app_dir(name);
                    fs::create_dir_all(&dir).unwrap();
                    fs::copy(apk, dir.join("base.apk")).unwrap();
                    let line = format!("{name}\t1\t1\t{name}\t-\t0\t{installer}\n");
                    let old = fs::read_to_string(&list).unwrap_or_default();
                    fs::write(&list, old + &line).unwrap();
                }
                ["uninstall", name] => {
                    let old = fs::read_to_string(&list).unwrap();
                    let kept: String = old
                        .lines()
                        .filter(|l| !l.starts_with(&format!("{name}\t")))
                        .map(|l| format!("{l}\n"))
                        .collect();
                    fs::write(&list, kept).unwrap();
                    fs::remove_dir_all(p.app_dir(name)).unwrap();
                }
                _ => panic!("{args:?}"),
            }
            Ok(())
        };
        let c = component(&p);
        let mut seen = Vec::new();
        let cancel = AtomicBool::new(false);
        install(&p, &cancel, &mut |s| seen.push(s), &mut fetch, &mut cli).unwrap();
        assert_eq!(state(&c), State::Installed);
        assert_eq!(
            seen.last(),
            Some(&Progress::Installing("com.android.vending".into()))
        );
        assert!(seen.contains(&Progress::Downloading {
            done: 20,
            total: 20
        }));
        assert_eq!(verify(&p, &c), Ok(()));
        // A damaged APK fails the check.
        fs::write(
            p.app_dir("com.android.vending").join("base.apk"),
            b"other apk",
        )
        .unwrap();
        assert!(verify(&p, &c).unwrap_err().contains("com.android.vending"));
        uninstall(&p, &c, &mut cli).unwrap();
        assert_eq!(state(&c), State::NotInstalled);
        assert!(verify(&p, &c).is_err());
        // Nothing left in the component's directory: no download, no version.
        assert_eq!(fs::read_dir(&c.dir).unwrap().count(), 0);
        let tail: Vec<&str> = calls.iter().map(|c| c.split(' ').next().unwrap()).collect();
        assert_eq!(tail, ["install", "install", "uninstall", "uninstall"]);
        assert!(calls[0].starts_with("install --installer droiduin-component "));
        unsafe { std::env::remove_var("DROIDUIN_MICROG_RELEASE") };
        fs::remove_dir_all(p.root).unwrap();
    }
}
