//! The hub's HTTP client, for its components' downloads: TLS checked against the platform's
//! roots, a connect timeout, no overall timeout (large downloads on slow links).

use std::{io::Read, time::Duration};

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
}
