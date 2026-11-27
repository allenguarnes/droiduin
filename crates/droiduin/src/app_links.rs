//! App Link verification, Android 12+'s domain verification agent: for each domain an app
//! declares in `android:autoVerify` web filters (`system::domains::declared`), fetches the
//! site's Digital Asset Links file, `https://<domain>/.well-known/assetlinks.json` (a
//! wildcard's domain without `*.`; TLS checked against the platform's roots; no redirects,
//! as Google's verifier), and checks for a statement that delegates
//! `delegate_permission/common.handle_all_urls` to the app: `target` of namespace
//! `android_app`, its package name, and every signer certificate's SHA-256 among its
//! `sha256_cert_fingerprints`. The results go to the app dir's `domains` file
//! (`system::domains`), where the broker reads them to open web links from other apps in
//! the app.
//!
//! Install checks every domain ([`verify_installed`]), waiting at most [`INSTALL_WAIT`]: a
//! site that doesn't answer by then (or at all: offline, a timeout, a server error) leaves its
//! domain pending, and the install goes on. The broker runs `droiduin verify-links <package>`
//! ([`verify_due`]) when a link finds the app with checks due: pending ones, refused ones
//! after a day, verified ones after a week.
//!
//! `DROIDUIN_ASSETLINKS_URL`, for tests, replaces the file's URL: a template whose `{host}`
//! is the domain (say `http://127.0.0.1:8000/{host}/assetlinks.json`), so a test serves
//! its domains from a local server.
//!
//! Spec: <https://developer.android.com/training/app-links/verify-android-applinks>,
//! <https://developers.google.com/digital-asset-links/v1/getting-started>.

use std::{
    fs,
    path::Path,
    sync::mpsc,
    time::{Duration, Instant},
};

use prefix::Prefix;
use system::{
    domains::{self, Answer, Domains},
    index::Index,
};

use crate::{
    Result,
    signers::{certificate_sha256, signer_lines},
};

/// How long an install waits for the sites to answer.
const INSTALL_WAIT: Duration = Duration::from_secs(5);
/// How long `verify-links` waits.
const CHECK_WAIT: Duration = Duration::from_secs(20);
/// One fetch's limit, connecting included.
const FETCH_TIMEOUT: Duration = Duration::from_secs(5);
/// The largest statement list read.
const MAX_BODY: u64 = 1 << 20;
/// At most this many domains are checked per app.
const MAX_DOMAINS: usize = 64;
const URL_ENV: &str = "DROIDUIN_ASSETLINKS_URL";
const HANDLE_ALL_URLS: &str = "delegate_permission/common.handle_all_urls";

/// Install: the domains `app_dir`'s index declares, each checked again (an update may have
/// changed the app's signers or domains), recorded in its `domains` file.
pub(crate) fn verify_installed(package: &str, app_dir: &Path) -> Result<()> {
    let mut states = Domains::new(domains::declared(&Index::read(app_dir)));
    let hosts: Vec<String> = states.entries.iter().map(|e| e.host.clone()).collect();
    if !hosts.is_empty() {
        check(package, app_dir, &mut states, hosts, INSTALL_WAIT);
        let verified: Vec<&str> = states
            .entries
            .iter()
            .filter(|e| e.state == domains::State::Verified)
            .map(|e| e.host.as_str())
            .collect();
        if !verified.is_empty() {
            println!("Opens links of {}", verified.join(" "));
        }
    }
    states.write(app_dir)?;
    Ok(())
}

/// `droiduin verify-links <package>` (internal, for the broker): checks the installed app's
/// domains that are due.
pub fn verify_due(args: &[String]) -> Result<()> {
    let [package] = args else {
        return Err("usage: droiduin verify-links <package>".into());
    };
    let app_dir = Prefix::from_env()?.app_dir(package);
    let mut states = Domains::read(&app_dir);
    let due: Vec<String> = states.due(domains::now()).map(str::to_owned).collect();
    if due.is_empty() {
        return Ok(());
    }
    check(package, &app_dir, &mut states, due, CHECK_WAIT);
    // The app may have been uninstalled meanwhile: write only into its app dir.
    if app_dir.is_dir() {
        states.write(&app_dir)?;
    }
    Ok(())
}

/// Checks `hosts` of `states` (one thread each), waiting at most `wait` for the answers;
/// those not in by then count as no answer.
fn check(package: &str, app_dir: &Path, states: &mut Domains, hosts: Vec<String>, wait: Duration) {
    let fingerprints = fingerprints(app_dir);
    let hosts = &hosts[..hosts.len().min(MAX_DOMAINS)];
    let (tx, rx) = mpsc::channel();
    let mut asked = 0;
    for host in hosts {
        let tx = tx.clone();
        let (host, package, fingerprints) =
            (host.clone(), package.to_owned(), fingerprints.clone());
        let spawned = std::thread::Builder::new()
            .name("app-links".into())
            .spawn(move || {
                let answer = match fingerprints.is_empty() {
                    // An unsigned app is never verified.
                    true => Answer::No,
                    false => ask(domains::site(&host), &package, &fingerprints),
                };
                let _ = tx.send((host, answer));
            });
        asked += usize::from(spawned.is_ok());
    }
    let deadline = Instant::now() + wait;
    let mut answers = Vec::with_capacity(asked);
    while answers.len() < asked {
        match rx.recv_timeout(deadline.saturating_duration_since(Instant::now())) {
            Ok(a) => answers.push(a),
            Err(_) => break,
        }
    }
    let now = domains::now();
    for host in hosts {
        let answer = answers
            .iter()
            .find(|(h, _)| h == host)
            .map_or(Answer::None, |(_, a)| *a);
        if answer == Answer::None {
            eprintln!("W/droiduin: {package}: no answer from {host}: checked again later");
        }
        states.record(host, answer, now);
    }
}

/// The SHA-256 of each signer certificate of the app (`signatures`), lower-case hex.
fn fingerprints(app_dir: &Path) -> Vec<String> {
    let text = fs::read_to_string(app_dir.join("signatures")).unwrap_or_default();
    signer_lines(&text)
        .iter()
        .map(|l| certificate_sha256(&l["signer ".len()..]))
        .filter(|d| !d.is_empty())
        .collect()
}

/// What `site`'s statement list says about `package` signed with `fingerprints`.
fn ask(site: &str, package: &str, fingerprints: &[String]) -> Answer {
    let url = match std::env::var(URL_ENV) {
        Ok(template) if !template.is_empty() => template.replace("{host}", site),
        _ => format!("https://{site}/.well-known/assetlinks.json"),
    };
    use ureq::tls::{RootCerts, TlsConfig};
    let agent: ureq::Agent = ureq::Agent::config_builder()
        .tls_config(
            TlsConfig::builder()
                .root_certs(RootCerts::PlatformVerifier)
                .build(),
        )
        .timeout_global(Some(FETCH_TIMEOUT))
        .max_redirects(0)
        .http_status_as_error(false)
        .build()
        .into();
    let response = match agent.get(&url).call() {
        Ok(r) => r,
        Err(e) => {
            eprintln!("W/droiduin: {url}: {e}");
            return Answer::None;
        }
    };
    let status = response.status().as_u16();
    if status >= 500 || status == 408 || status == 429 {
        return Answer::None;
    }
    if status != 200 {
        return Answer::No;
    }
    match response
        .into_body()
        .into_with_config()
        .limit(MAX_BODY)
        .read_to_vec()
    {
        Ok(body) => match delegates(&body, package, fingerprints) {
            true => Answer::Yes,
            false => Answer::No,
        },
        Err(e) => {
            eprintln!("W/droiduin: {url}: {e}");
            Answer::None
        }
    }
}

/// Whether statement list `json` delegates handling all URLs to `package` signed with every
/// one of `fingerprints` (lower-case hex).
fn delegates(json: &[u8], package: &str, fingerprints: &[String]) -> bool {
    let Ok(serde_json::Value::Array(statements)) = serde_json::from_slice(json) else {
        return false;
    };
    statements.iter().any(|s| {
        let relation = s["relation"]
            .as_array()
            .is_some_and(|r| r.iter().any(|r| r.as_str() == Some(HANDLE_ALL_URLS)));
        let target = &s["target"];
        let listed: Vec<String> = target["sha256_cert_fingerprints"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|f| f.as_str())
            .map(|f| f.replace(':', "").to_ascii_lowercase())
            .collect();
        relation
            && target["namespace"].as_str() == Some("android_app")
            && target["package_name"].as_str() == Some(package)
            && fingerprints.iter().all(|f| listed.contains(f))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_statements() {
        let fp = ["14ab".to_owned()];
        let file = |package: &str, relation: &str, fps: &str| {
            format!(
                r#"[{{"relation": ["{relation}"], "target": {{"namespace": "android_app",
                "package_name": "{package}", "sha256_cert_fingerprints": [{fps}]}}}}]"#
            )
        };
        let yes = file("com.x", HANDLE_ALL_URLS, r#""00:11", "14:AB""#);
        assert!(delegates(yes.as_bytes(), "com.x", &fp));
        assert!(!delegates(yes.as_bytes(), "com.y", &fp));
        // Every signer must be listed.
        assert!(!delegates(
            yes.as_bytes(),
            "com.x",
            &["14ab".into(), "ffff".into()]
        ));
        let other = file(
            "com.x",
            "delegate_permission/common.get_login_creds",
            r#""14:AB""#,
        );
        assert!(!delegates(other.as_bytes(), "com.x", &fp));
        assert!(!delegates(b"{\"not\": \"a list\"}", "com.x", &fp));
        assert!(!delegates(b"<html>", "com.x", &fp));
    }
}
