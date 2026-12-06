//! The hub's HTTP client, for its components' downloads: TLS checked against the platform's
//! roots, a connect timeout, no overall timeout (large downloads on slow links); and copying
//! a download to its file with its size and SHA-256 checked as it arrives ([`copy_checked`]).

use std::{
    io::{self, Read, Write},
    sync::atomic::{AtomicBool, Ordering},
    time::Duration,
};

use sha2::{Digest as _, Sha256};

pub fn agent() -> ureq::Agent {
    agent_with(false)
}

/// The agent, refusing plain HTTP (`https_only`: also a redirect to an `http://` URL).
fn agent_with(https_only: bool) -> ureq::Agent {
    use ureq::tls::{RootCerts, TlsConfig};
    ureq::Agent::config_builder()
        .https_only(https_only)
        .tls_config(
            TlsConfig::builder()
                .root_certs(RootCerts::PlatformVerifier)
                .build(),
        )
        .timeout_connect(Some(Duration::from_secs(30)))
        .build()
        .into()
}

/// `url`'s body as a stream, with no size limit (the caller checks what it reads).
pub fn open(url: &str) -> Result<Box<dyn Read>, String> {
    open_with(agent(), url)
}

/// [`open`] over HTTPS only: an `http://` URL, or a redirect to one, fails.
pub fn open_https(url: &str) -> Result<Box<dyn Read>, String> {
    open_with(agent_with(true), url)
}

fn open_with(agent: ureq::Agent, url: &str) -> Result<Box<dyn Read>, String> {
    let response = agent.get(url).call().map_err(|e| format!("{url}: {e}"))?;
    Ok(Box::new(
        response
            .into_body()
            .into_with_config()
            .limit(u64::MAX)
            .reader(),
    ))
}

/// What a download must be: its size and SHA-256 (lowercase hex), and what names it in
/// errors.
pub struct Want<'a> {
    pub name: &'a str,
    pub size: u64,
    pub sha256: &'a str,
}

/// The error a cancelled [`copy_checked`] ends with.
pub const CANCELLED: &str = "cancelled";

/// Copies `body` to `out`, checking `want`'s size and SHA-256; reports bytes done every
/// 4 MiB and at the end; stops with [`CANCELLED`] once `cancel` is set.
pub fn copy_checked(
    mut body: impl Read,
    out: &mut impl Write,
    want: &Want,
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
            Err(e) => return Err(format!("{}: {e}", want.name)),
        };
        n += read as u64;
        if n > want.size {
            return Err(format!("{}: larger than {} bytes", want.name, want.size));
        }
        hasher.update(&buf[..read]);
        out.write_all(&buf[..read]).map_err(|e| e.to_string())?;
        if n - reported >= 4 << 20 {
            reported = n;
            progress(n);
        }
    }
    progress(n);
    check(want, n, &hex(&hasher.finalize()))
}

/// Whether `size` bytes with SHA-256 `sha256` are what `want` says; the error names both.
pub fn check(want: &Want, size: u64, sha256: &str) -> Result<(), String> {
    if size != want.size {
        return Err(format!(
            "{}: {size} bytes, expected {}",
            want.name, want.size
        ));
    }
    if sha256 != want.sha256 {
        return Err(format!(
            "{}: SHA-256 {sha256}, expected {}",
            want.name, want.sha256
        ));
    }
    Ok(())
}

/// Lowercase hex.
pub fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// Serves `files` (path, body) over HTTP on 127.0.0.1 until the test process ends; returns
/// the base URL. Paths match as requested, with `%2B` read as `+`.
#[cfg(test)]
pub fn serve(files: Vec<(String, Vec<u8>)>) -> String {
    use std::{
        io::{BufRead as _, BufReader, Write as _},
        net::TcpListener,
    };
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    std::thread::spawn(move || {
        for stream in listener.incoming() {
            let Ok(mut stream) = stream else { continue };
            let mut reader = BufReader::new(stream.try_clone().unwrap());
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opens_a_body_and_reports_failures() {
        let base = serve(vec![("/a".into(), b"body".to_vec())]);
        let mut text = String::new();
        open(&format!("{base}/a"))
            .unwrap()
            .read_to_string(&mut text)
            .unwrap();
        assert_eq!(text, "body");
        assert!(open(&format!("{base}/missing")).is_err());
    }

    #[test]
    fn checks_size_and_digest() {
        let sha256 = hex(&Sha256::digest(b"apk"));
        let want = Want {
            name: "a.apk",
            size: 3,
            sha256: &sha256,
        };
        let cancel = AtomicBool::new(false);
        let copy = |body: &[u8]| copy_checked(body, &mut Vec::new(), &want, &cancel, &mut |_| {});
        assert_eq!(copy(b"apk"), Ok(()));
        let e = copy(b"apl").unwrap_err();
        assert!(e.starts_with("a.apk: SHA-256 ") && e.ends_with(&format!("expected {sha256}")));
        assert!(copy(b"ap").unwrap_err().contains("2 bytes"));
        assert!(copy(b"apk!").unwrap_err().contains("larger"));
        cancel.store(true, Ordering::Relaxed);
        assert_eq!(copy(b"apk"), Err(CANCELLED.into()));
    }
}
