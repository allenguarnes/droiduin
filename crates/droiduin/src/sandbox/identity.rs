//! The `/etc` files a sandboxed app gets of its own, written into the per-run dir and bound
//! over the host's ([`binds`]), so none names the machine, its user or its networks:
//! - `passwd` and `group`: the app's uid and gid named as Android's bionic names an app's
//!   (`u0_a<n>`), home `/`;
//! - `hosts` and `hostname`: Android's (`localhost`; the app's UTS namespace has that name);
//! - `resolv.conf` (wherever `/etc/resolv.conf` leads, often under `/run`): the host's
//!   without search domains, kept current by the network broker (`super::net`);
//! - `machine-id` (and `/var/lib/dbus/machine-id` where it is a copy): one of the app's own,
//!   stable on this machine and unlinkable to the host's or another app's ([`machine_id`]).

use std::{
    fs, io,
    path::{Path, PathBuf},
};

/// The files under `/etc`, by name, each over the host's where the host has one (the view's
/// `/etc` is read-only: nothing new is made there).
const ETC: [&str; 5] = ["passwd", "group", "hosts", "hostname", "machine-id"];

/// The resolver configuration's name in the per-run dir.
pub(super) const RESOLV_CONF: &str = "resolv.conf";

/// Writes the files into `run_dir` for app `package`, whose Android user name is `user`.
pub(super) fn write(run_dir: &Path, user: &str, package: &str) -> io::Result<()> {
    // SAFETY: getuid/getgid cannot fail.
    let (uid, gid) = unsafe { (libc::getuid(), libc::getgid()) };
    let nobody = "nobody:x:65534:65534:nobody:/:/system/bin/sh\n";
    fs::write(
        run_dir.join("passwd"),
        format!(
            "root:x:0:0:root:/:/system/bin/sh\n{user}:x:{uid}:{gid}::/:/system/bin/sh\n{nobody}"
        ),
    )?;
    fs::write(
        run_dir.join("group"),
        format!("root:x:0:\n{user}:x:{gid}:\nnobody:x:65534:\n"),
    )?;
    let host = fs::read_to_string("/etc/resolv.conf").unwrap_or_default();
    fs::write(
        run_dir.join(RESOLV_CONF),
        super::net::app_resolv_conf(&host),
    )?;
    fs::write(
        run_dir.join("hosts"),
        "127.0.0.1       localhost\n::1             ip6-localhost\n",
    )?;
    fs::write(run_dir.join("hostname"), "localhost\n")?;
    let host_id = fs::read_to_string("/etc/machine-id").unwrap_or_default();
    fs::write(
        run_dir.join("machine-id"),
        format!("{}\n", machine_id(host_id.trim(), package)),
    )
}

/// The files in `run_dir` and the paths the view shows them at.
pub(super) fn binds(run_dir: &Path) -> Vec<(PathBuf, PathBuf)> {
    let mut binds: Vec<(PathBuf, PathBuf)> = ETC
        .iter()
        .map(|name| (run_dir.join(name), Path::new("/etc").join(name)))
        .filter(|(_, at)| at.exists())
        .collect();
    if let Ok(resolv) = fs::canonicalize("/etc/resolv.conf") {
        binds.push((run_dir.join(RESOLV_CONF), resolv));
    }
    // Often a link to /etc's, else a copy.
    let dbus_id = Path::new("/var/lib/dbus/machine-id");
    if dbus_id.symlink_metadata().is_ok_and(|m| m.is_file()) {
        binds.push((run_dir.join("machine-id"), dbus_id.to_owned()));
    }
    binds
}

/// The machine id `package` sees: stable for the app on this machine, and unlinkable to the
/// host's or another app's (the host's would tie every app's data to one machine, as no
/// Android app can; Android's own per-app id, `ANDROID_ID`, is per signing key and user).
fn machine_id(host_id: &str, package: &str) -> String {
    use sha2::Digest as _;
    let digest = sha2::Sha256::new()
        .chain_update(b"droiduin machine-id\0")
        .chain_update(host_id.as_bytes())
        .chain_update(b"\0")
        .chain_update(package.as_bytes())
        .finalize();
    digest[..16].iter().map(|b| format!("{b:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn machine_ids_are_per_app() {
        let a = machine_id("0123", "a.b");
        assert_eq!(a.len(), 32);
        assert!(a.bytes().all(|b| b.is_ascii_hexdigit()));
        assert_eq!(a, machine_id("0123", "a.b"));
        assert_ne!(a, machine_id("0123", "c.d"));
        assert_ne!(a, machine_id("4567", "a.b"));
    }
}
