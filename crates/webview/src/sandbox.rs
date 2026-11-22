//! Chromium's renderer sandbox, and what the helper allows without it.
//!
//! WebView pages are untrusted web content, so renderers run in Chromium's Linux sandbox, in
//! its namespace form: the zygote and every renderer it forks get new user, PID and network
//! namespaces and an empty file system root, and renderers add a seccomp-BPF syscall filter
//! and `no_new_privs`. It needs unprivileged user namespaces. The setuid `chrome-sandbox`
//! helper is never used: we install no setuid binaries.
//!
//! [`detect`] checks this at start-up: the kernel has seccomp, and a child process
//! ([`probe`], `--probe-sandbox`) can create the namespaces Chromium creates and map its ids
//! there. Without them Chromium cannot sandbox anything; the helper then starts it with
//! `no_sandbox` and refuses network (remote) content ([`remote_allowed`]): the app's own
//! pages (`file:`, `data:`, assets, `loadDataWithBaseURL`) still load, and a refused page
//! shows why (see `resource`).
//!
//! `DROIDUIN_WEBVIEW_ASSUME_NO_USERNS=1` makes [`detect`] report no user namespaces, so tests
//! can exercise the fallback on a host that has them.

use std::{
    process::{Command, ExitCode, Stdio},
    sync::atomic::{AtomicBool, Ordering},
};

use rustix::thread::UnshareFlags;

static ACTIVE: AtomicBool = AtomicBool::new(false);

/// Whether renderers are sandboxed, so remote content may load.
pub fn remote_allowed() -> bool {
    ACTIVE.load(Ordering::Relaxed)
}

/// Checks that Chromium's sandbox can run here and records the answer (before CEF starts).
/// The error says what is missing.
pub fn detect() -> Result<(), String> {
    let result = check();
    ACTIVE.store(result.is_ok(), Ordering::Relaxed);
    result
}

fn check() -> Result<(), String> {
    if std::env::var_os("DROIDUIN_WEBVIEW_ASSUME_NO_USERNS").is_some_and(|v| v == "1") {
        return Err(
            "user namespaces assumed unavailable (DROIDUIN_WEBVIEW_ASSUME_NO_USERNS)".into(),
        );
    }
    let status = std::fs::read_to_string("/proc/self/status").unwrap_or_default();
    if !status.lines().any(|l| l.starts_with("Seccomp:")) {
        return Err("the kernel has no seccomp support".into());
    }
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let probed = Command::new(exe)
        .arg("--probe-sandbox")
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map_err(|e| format!("cannot run the sandbox probe: {e}"))?;
    if probed.success() {
        return Ok(());
    }
    let setting = |path: &str| {
        std::fs::read_to_string(path)
            .map(|v| format!(", {path} = {}", v.trim()))
            .unwrap_or_default()
    };
    Err(format!(
        "unprivileged user namespaces are unavailable{}{}",
        setting("/proc/sys/kernel/unprivileged_userns_clone"),
        setting("/proc/sys/user/max_user_namespaces")
    ))
}

/// The probe process: enters new user, PID and network namespaces and maps its ids, as
/// Chromium's namespace sandbox does. Exits 0 if that worked.
pub fn probe() -> ExitCode {
    let uid = rustix::process::getuid().as_raw();
    let gid = rustix::process::getgid().as_raw();
    // SAFETY: this process is single-threaded and exits right after.
    let unshared = unsafe {
        rustix::thread::unshare_unsafe(
            UnshareFlags::NEWUSER | UnshareFlags::NEWPID | UnshareFlags::NEWNET,
        )
    };
    let mapped = unshared.is_ok()
        && std::fs::write("/proc/self/setgroups", "deny").is_ok()
        && std::fs::write("/proc/self/uid_map", format!("{uid} {uid} 1")).is_ok()
        && std::fs::write("/proc/self/gid_map", format!("{gid} {gid} 1")).is_ok();
    if mapped {
        ExitCode::SUCCESS
    } else {
        ExitCode::FAILURE
    }
}
