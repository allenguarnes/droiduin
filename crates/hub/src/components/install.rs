//! Installing, updating, rolling back and removing the CEF component (`prefix::components`).
//!
//! An install downloads the build's `.tar.bz2` next to the component (never `/tmp`), checks
//! its size and the index's SHA-1 while it streams in, extracts only the runtime files
//! (`Release/*` and `Resources/*`, merged into one directory) into a hidden temporary
//! directory, strips `libcef.so`'s debug info when binutils' `strip` is installed (about 1 GB
//! of the 1.5 GB), runs the check (`droiduin-webview --check <dir>`: libcef loads and supports
//! our API version), and only then renames it into place and activates it. The previous
//! version stays for rollback; older ones are removed.
//!
//! The update state (auto-update, last check, a version that failed its check) is the
//! `updates` file in the component directory, `key=value` lines.

use std::{
    fs,
    io::{self, BufReader, Read, Write as _},
    path::{Component as PathPart, Path, PathBuf},
    process::Command,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use prefix::components::Component;

use super::index::{self, Build};

/// What a running install is doing, for the page.
#[derive(Debug, Clone, PartialEq)]
pub enum Progress {
    Index,
    Downloading { done: u64, total: u64 },
    Extracting,
    Checking,
}

impl Progress {
    pub fn describe(&self) -> String {
        match self {
            Progress::Index => "Checking for updates…".into(),
            Progress::Downloading { done, total } => {
                format!("Downloading… {} of {} MB", done >> 20, total >> 20)
            }
            Progress::Extracting => "Extracting…".into(),
            Progress::Checking => "Checking the new version…".into(),
        }
    }
}

const INDEX_LIMIT: u64 = 64 << 20;

fn agent() -> ureq::Agent {
    use ureq::tls::{RootCerts, TlsConfig};
    ureq::Agent::config_builder()
        .tls_config(
            TlsConfig::builder()
                .root_certs(RootCerts::PlatformVerifier)
                .build(),
        )
        .timeout_connect(Some(Duration::from_secs(30)))
        .build()
        .into()
}

/// The newest compatible build in the index at `url`.
pub fn newest(url: &str, api_version: u32) -> Result<Build, String> {
    let text = agent()
        .get(url)
        .call()
        .map_err(|e| format!("{url}: {e}"))?
        .body_mut()
        .with_config()
        .limit(INDEX_LIMIT)
        .read_to_string()
        .map_err(|e| format!("{url}: {e}"))?;
    index::newest(&text, api_version)
}

/// True if `build` is newer than the installed `current` (or nothing is installed).
pub fn is_newer(build: &Build, current: Option<&str>) -> bool {
    current.is_none_or(|c| index::numbers(&build.version) > index::numbers(c))
}

/// Downloads, verifies, extracts and checks `build` from the index at `index_url`, then makes
/// it the active version. `check` vets the extracted directory.
pub fn install(
    cef: &Component,
    build: &Build,
    index_url: &str,
    check: &dyn Fn(&Path) -> Result<(), String>,
    progress: &dyn Fn(Progress),
) -> Result<(), String> {
    let dest = cef.version_dir(&build.version);
    if !dest.is_dir() {
        fs::create_dir_all(&cef.dir).map_err(|e| format!("{}: {e}", cef.dir.display()))?;
        let archive = cef.dir.join(format!(".download-{}", std::process::id()));
        let tmp = cef.dir.join(format!(".tmp-{}", std::process::id()));
        let result = (|| {
            download(&build.url(index_url), build, &archive, progress)?;
            progress(Progress::Extracting);
            remove(&tmp).map_err(|e| e.to_string())?;
            extract(&archive, &tmp).map_err(|e| format!("extracting: {e}"))?;
            _ = fs::remove_file(&archive);
            strip_debug_info(&tmp.join("libcef.so"));
            progress(Progress::Checking);
            check(&tmp)?;
            fs::rename(&tmp, &dest).map_err(|e| format!("{}: {e}", dest.display()))
        })();
        _ = fs::remove_file(&archive);
        if result.is_err() {
            _ = remove(&tmp);
        }
        result?;
    }
    cef.activate(&build.version).map_err(|e| e.to_string())?;
    prune(cef);
    Ok(())
}

fn download(
    url: &str,
    build: &Build,
    to: &Path,
    progress: &dyn Fn(Progress),
) -> Result<(), String> {
    let mut response = agent().get(url).call().map_err(|e| format!("{url}: {e}"))?;
    let mut body = response
        .body_mut()
        .with_config()
        .limit(build.size + 1)
        .reader();
    let mut file = fs::File::create(to).map_err(|e| format!("{}: {e}", to.display()))?;
    let mut sha1 = sha1_smol::Sha1::new();
    let mut buf = vec![0; 1 << 20];
    let mut done = 0u64;
    let mut reported = 0u64;
    loop {
        let n = body.read(&mut buf).map_err(|e| format!("{url}: {e}"))?;
        if n == 0 {
            break;
        }
        sha1.update(&buf[..n]);
        file.write_all(&buf[..n])
            .map_err(|e| format!("{}: {e}", to.display()))?;
        done += n as u64;
        if done - reported >= 4 << 20 {
            reported = done;
            progress(Progress::Downloading {
                done,
                total: build.size,
            });
        }
    }
    if done != build.size {
        return Err(format!(
            "download size {done} differs from the index's {}",
            build.size
        ));
    }
    let digest = sha1.digest().to_string();
    if digest != build.sha1 {
        return Err(format!(
            "checksum mismatch: SHA-1 {digest}, the index says {}",
            build.sha1
        ));
    }
    Ok(())
}

/// Extracts `<top>/Release/*` and `<top>/Resources/*` of the `.tar.bz2` `archive` into `dir`.
fn extract(archive: &Path, dir: &Path) -> io::Result<()> {
    let file = fs::File::open(archive)?;
    let bz = crabz2::Crabz2Reader::new(BufReader::with_capacity(1 << 20, file));
    let mut tar = tar::Archive::new(bz);
    fs::create_dir_all(dir)?;
    let mut files = 0;
    for entry in tar.entries()? {
        let mut entry = entry?;
        let Some(rel) = runtime_path(&entry.path()?) else {
            continue;
        };
        let to = dir.join(&rel);
        match entry.header().entry_type() {
            tar::EntryType::Directory => fs::create_dir_all(&to)?,
            tar::EntryType::Regular => {
                if let Some(parent) = to.parent() {
                    fs::create_dir_all(parent)?;
                }
                let mut out = fs::File::create(&to)?;
                io::copy(&mut entry, &mut out)?;
                let mode = entry.header().mode().unwrap_or(0o644) & 0o755 | 0o600;
                use std::os::unix::fs::PermissionsExt as _;
                fs::set_permissions(&to, fs::Permissions::from_mode(mode))?;
                files += 1;
            }
            // Links and the rest: not part of the runtime files.
            _ => {}
        }
    }
    if files == 0 || !dir.join("libcef.so").is_file() {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "the archive has no Release/libcef.so",
        ));
    }
    Ok(())
}

/// The install-relative path of an archive member under `<top>/Release/` or
/// `<top>/Resources/`; `None` for anything else or a path that would escape.
fn runtime_path(path: &Path) -> Option<PathBuf> {
    let mut parts = path.components();
    let PathPart::Normal(_) = parts.next()? else {
        return None;
    };
    match parts.next()? {
        PathPart::Normal(d) if d == "Release" || d == "Resources" => {}
        _ => return None,
    }
    let rest: PathBuf = parts.clone().collect();
    let safe = parts.all(|p| matches!(p, PathPart::Normal(_)));
    (safe && !rest.as_os_str().is_empty()).then_some(rest)
}

/// Drops debug sections from `lib` with binutils' `strip`, if installed; best effort.
fn strip_debug_info(lib: &Path) {
    match Command::new("strip").arg("--strip-debug").arg(lib).status() {
        Ok(s) if s.success() => {}
        Ok(s) => eprintln!("hub: strip {}: {s}", lib.display()),
        Err(_) => eprintln!("hub: no strip on PATH; keeping libcef.so's debug info"),
    }
}

/// Removes versions other than the current and previous ones, and leftovers.
fn prune(cef: &Component) {
    let keep = [cef.current(), cef.previous()];
    for version in cef.versions() {
        if !keep.iter().flatten().any(|k| *k == version) {
            _ = remove(&cef.version_dir(&version));
        }
    }
}

/// Removes every installed version (keeping the update state).
pub fn uninstall(cef: &Component) -> io::Result<()> {
    for name in ["current", "previous"] {
        match fs::remove_file(cef.dir.join(name)) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
    }
    for version in cef.versions() {
        remove(&cef.version_dir(&version))?;
    }
    Ok(())
}

fn remove(dir: &Path) -> io::Result<()> {
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

/// `droiduin-webview --check <dir>`.
pub fn helper_check(helper: &Path) -> impl Fn(&Path) -> Result<(), String> + use<> {
    let helper = helper.to_owned();
    move |dir: &Path| {
        let out = Command::new(&helper)
            .arg("--check")
            .arg(dir)
            .output()
            .map_err(|e| format!("{}: {e}", helper.display()))?;
        if out.status.success() {
            Ok(())
        } else {
            Err(format!(
                "the new version failed its check: {}",
                String::from_utf8_lossy(&out.stderr).trim()
            ))
        }
    }
}

/// The CEF API version `droiduin-webview` was built for.
pub fn helper_api_version(helper: &Path) -> Result<u32, String> {
    let out = Command::new(helper)
        .arg("--api-version")
        .output()
        .map_err(|e| format!("{}: {e}", helper.display()))?;
    String::from_utf8_lossy(&out.stdout)
        .trim()
        .parse()
        .map_err(|_| format!("{} --api-version failed", helper.display()))
}

/// Update settings and history, in `<component>/updates`.
#[derive(Debug, Clone, PartialEq)]
pub struct UpdateState {
    pub auto: bool,
    /// Last index check, seconds since the epoch (0: never).
    pub checked: u64,
    /// The newest version the last check found.
    pub latest: Option<String>,
    /// A version whose install failed its check: not retried automatically.
    pub failed: Option<String>,
}

impl Default for UpdateState {
    fn default() -> UpdateState {
        UpdateState {
            auto: true,
            checked: 0,
            latest: None,
            failed: None,
        }
    }
}

impl UpdateState {
    fn path(cef: &Component) -> PathBuf {
        cef.dir.join("updates")
    }

    pub fn load(cef: &Component) -> UpdateState {
        let mut s = UpdateState::default();
        let text = fs::read_to_string(Self::path(cef)).unwrap_or_default();
        for line in text.lines() {
            match line.split_once('=') {
                Some(("auto", v)) => s.auto = v != "0",
                Some(("checked", v)) => s.checked = v.parse().unwrap_or(0),
                Some(("latest", v)) if !v.is_empty() => s.latest = Some(v.to_owned()),
                Some(("failed", v)) if !v.is_empty() => s.failed = Some(v.to_owned()),
                _ => {}
            }
        }
        s
    }

    pub fn save(&self, cef: &Component) -> io::Result<()> {
        fs::create_dir_all(&cef.dir)?;
        let text = format!(
            "auto={}\nchecked={}\nlatest={}\nfailed={}\n",
            u8::from(self.auto),
            self.checked,
            self.latest.as_deref().unwrap_or(""),
            self.failed.as_deref().unwrap_or("")
        );
        let tmp = cef.dir.join(format!(".updates.tmp{}", std::process::id()));
        fs::write(&tmp, text)?;
        fs::rename(tmp, Self::path(cef))
    }

    /// True when the last check is a day old (or the clock went backwards).
    pub fn due(&self, now: u64) -> bool {
        now < self.checked || now - self.checked >= 24 * 3600
    }
}

pub fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{io::BufRead as _, net::TcpListener, sync::Mutex};

    const FIXTURE: &str =
        "tests/fixtures/cef_binary_158.1.0+gtest+chromium-158.0.0.1_linux64_minimal.tar.bz2";

    /// A directory under target/ for one test.
    fn scratch(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/hub-tests/components")
            .join(format!("{name}-{}", std::process::id()));
        _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    /// Serves `files` (path, body) over HTTP on 127.0.0.1 until the test ends; returns the
    /// base URL.
    fn serve(files: Vec<(String, Vec<u8>)>) -> String {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", listener.local_addr().unwrap());
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let mut reader = io::BufReader::new(stream.try_clone().unwrap());
                let mut line = String::new();
                _ = reader.read_line(&mut line);
                while let Ok(n) = reader.read_line(&mut String::new())
                    && n > 2
                {}
                let path = line.split(' ').nth(1).unwrap_or("").replace("%2B", "+");
                let body = files.iter().find(|(p, _)| *p == path).map(|(_, b)| b);
                let (status, body) = match body {
                    Some(b) => ("200 OK", &b[..]),
                    None => ("404 Not Found", &b""[..]),
                };
                let head = format!(
                    "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                _ = stream.write_all(head.as_bytes());
                _ = stream.write_all(body);
            }
        });
        base
    }

    fn fixture() -> (Vec<u8>, String) {
        let bytes = fs::read(Path::new(env!("CARGO_MANIFEST_DIR")).join(FIXTURE)).unwrap();
        let mut sha1 = sha1_smol::Sha1::new();
        sha1.update(&bytes);
        (bytes, sha1.digest().to_string())
    }

    fn index_json(file: &str, sha1: &str, size: usize) -> String {
        format!(
            r#"{{"linux64":{{"versions":[{{"cef_version":"158.1.0+gtest+chromium-158.0.0.1","channel":"stable",
            "chromium_version":"158.0.0.1","files":[{{"name":"{file}","sha1":"{sha1}","size":{size},"type":"minimal"}}]}}]}}}}"#
        )
    }

    #[test]
    fn installs_checks_rolls_back_and_uninstalls() {
        let dir = scratch("install");
        let cef = Component::new(dir.join("cef"));
        let (bytes, sha1) = fixture();
        let file = Path::new(FIXTURE)
            .file_name()
            .unwrap()
            .to_str()
            .unwrap()
            .to_owned();
        let index = index_json(&file, &sha1, bytes.len());
        let base = serve(vec![
            ("/index.json".into(), index.into_bytes()),
            (format!("/{file}"), bytes.clone()),
        ]);
        let url = format!("{base}/index.json");

        let build = newest(&url, 15800).unwrap();
        assert!(is_newer(&build, None));
        assert!(is_newer(&build, Some("158.0.3+gold")));
        assert!(!is_newer(&build, Some("158.1.0+gtest+chromium-158.0.0.1")));

        // An older version is installed and active.
        fs::create_dir_all(cef.version_dir("158.0.3+gold")).unwrap();
        cef.activate("158.0.3+gold").unwrap();

        // A failing check leaves everything as it was.
        let failing = |_: &Path| Err::<(), _>("no".to_owned());
        assert!(install(&cef, &build, &url, &failing, &|_| {}).is_err());
        assert_eq!(cef.current().as_deref(), Some("158.0.3+gold"));
        assert_eq!(
            fs::read_dir(&cef.dir)
                .unwrap()
                .filter(|e| {
                    e.as_ref()
                        .unwrap()
                        .file_name()
                        .to_string_lossy()
                        .starts_with('.')
                })
                .count(),
            0,
            "temporary files are cleaned up"
        );

        let seen = Mutex::new(Vec::new());
        let checked = |d: &Path| {
            assert!(d.join("libcef.so").is_file());
            Ok(())
        };
        install(&cef, &build, &url, &checked, &|p| {
            seen.lock().unwrap().push(p)
        })
        .unwrap();
        assert!(seen.lock().unwrap().contains(&Progress::Checking));
        let new = cef.current_dir().unwrap();
        assert_eq!(cef.current().as_deref(), Some(build.version.as_str()));
        assert_eq!(cef.previous().as_deref(), Some("158.0.3+gold"));
        // Release/ and Resources/ merged; nothing else extracted.
        assert!(new.join("libcef.so").is_file());
        assert!(new.join("icudtl.dat").is_file());
        assert!(new.join("locales/en-US.pak").is_file());
        assert!(!new.join("include").exists());
        assert!(!new.join("README.txt").exists());

        assert_eq!(cef.roll_back().unwrap(), "158.0.3+gold");
        assert_eq!(cef.current().as_deref(), Some("158.0.3+gold"));
        uninstall(&cef).unwrap();
        assert_eq!(cef.current(), None);
        assert!(cef.versions().is_empty());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn rejects_a_corrupt_download() {
        let dir = scratch("corrupt");
        let cef = Component::new(dir.join("cef"));
        let (mut bytes, sha1) = fixture();
        let file = "x_minimal.tar.bz2";
        let index = index_json(file, &sha1, bytes.len());
        bytes[100] ^= 0xff;
        let base = serve(vec![
            ("/index.json".into(), index.into_bytes()),
            (format!("/{file}"), bytes),
        ]);
        let url = format!("{base}/index.json");
        let build = newest(&url, 15800).unwrap();
        let err = install(&cef, &build, &url, &|_| Ok(()), &|_| {}).unwrap_err();
        assert!(err.contains("checksum mismatch"), "{err}");
        assert_eq!(cef.current(), None);
        fs::remove_dir_all(dir).unwrap();
    }

    /// A real install from `DROIDUIN_CEF_INDEX` (e.g. a local server over a cached index and
    /// build), checked by target/debug/droiduin-webview; prints sizes and timings.
    #[test]
    #[ignore = "needs DROIDUIN_CEF_INDEX serving a real CEF build; takes minutes"]
    fn installs_a_real_build() {
        let dir = scratch("real");
        let cef = Component::new(dir.join("cef"));
        let helper =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/debug/droiduin-webview");
        let url = index::url();
        let started = std::time::Instant::now();
        let build = newest(&url, helper_api_version(&helper).unwrap()).unwrap();
        let last = Mutex::new(String::new());
        install(&cef, &build, &url, &helper_check(&helper), &|p| {
            let d = p.describe();
            let mut last = last.lock().unwrap();
            if !matches!(p, Progress::Downloading { .. }) || last.is_empty() {
                eprintln!("{:?} {d}", started.elapsed());
            }
            *last = d;
        })
        .unwrap();
        let out = Command::new("du")
            .arg("-sb")
            .arg(cef.current_dir().unwrap())
            .output()
            .unwrap();
        eprintln!(
            "{:?} installed {} ({} bytes downloaded): {}",
            started.elapsed(),
            build.version,
            build.size,
            String::from_utf8_lossy(&out.stdout).trim()
        );
    }

    #[test]
    fn archive_paths_stay_in_the_runtime_dirs() {
        let p = |s: &str| runtime_path(Path::new(s));
        assert_eq!(p("top/Release/libcef.so"), Some("libcef.so".into()));
        assert_eq!(
            p("top/Resources/locales/a.pak"),
            Some("locales/a.pak".into())
        );
        assert_eq!(p("top/include/x.h"), None);
        assert_eq!(p("top/Release"), None);
        assert_eq!(p("top/Release/../../x"), None);
        assert_eq!(p("/abs/Release/x"), None);
    }

    #[test]
    fn update_state_round_trips_and_is_due_daily() {
        let dir = scratch("state");
        let cef = Component::new(dir.clone());
        assert_eq!(UpdateState::load(&cef), UpdateState::default());
        let s = UpdateState {
            auto: false,
            checked: 1000,
            latest: Some("158.0.3+g".into()),
            failed: None,
        };
        s.save(&cef).unwrap();
        assert_eq!(UpdateState::load(&cef), s);
        assert!(!s.due(1000 + 3600));
        assert!(s.due(1000 + 24 * 3600));
        assert!(s.due(10));
        fs::remove_dir_all(dir).unwrap();
    }
}
