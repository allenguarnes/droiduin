//! The prefix's `data/system` as a sandboxed app sees it: a directory in the per-run dir that
//! the view shows in its place, read-only (`mounts::View::system`), which `run` fills before
//! the app starts and the sandbox host keeps current (`super::host`). Android keeps these in
//! the system server and answers each app only what it may know; here the files the
//! framework reads hold only that:
//! - `packages.list`: the app's own line and those of the packages it sees
//!   (`crate::visibility`: Android 11+ package visibility), never the whole list;
//! - `queryable`: the packages that interacted with the app;
//! - `permissions.toml`: the user's global choices and the app's own permissions, never other
//!   apps' grants, nor whether its network activity is recorded (`settings::netlog`), nor the
//!   network settings only the broker applies (IP block rules, DNS servers, blocked domains
//!   and lists, Private DNS, the SOCKS proxy): the framework reads the HTTP proxy alone;
//! - `settings.toml` and `media_codecs.toml` as they are.
//!
//! Nothing else is there (the access log, `permission_access.toml`, among them). A file is
//! rewritten only when its text changes (the framework watches the directory), through a
//! rename, as the originals are.

use std::{
    fs, io,
    path::{Path, PathBuf},
};

use prefix::{
    Prefix,
    packages::{self, Package},
};
use settings::Permissions;

/// Files shown as they are.
const COPIED: [&str; 2] = ["settings.toml", "media_codecs.toml"];

/// The directory of `run_dir` the view shows at the prefix's `data/system`.
pub(super) fn dir(run_dir: &Path) -> PathBuf {
    run_dir.join("system")
}

/// Brings `dir` up to date for `package`. Returns the packages it sees.
pub(super) fn write(prefix: &Prefix, package: &str, dir: &Path) -> io::Result<Vec<Package>> {
    fs::create_dir_all(dir)?;
    let all = packages::read(&prefix.packages_list())?;
    let own = all.iter().find(|p| p.name == package).cloned();
    let visible = crate::visibility::visible_of(prefix, package, all);
    let mut list: Vec<Package> = own.into_iter().chain(visible.iter().cloned()).collect();
    list.sort_by(|a, b| a.name.cmp(&b.name));
    put(dir, "packages.list", &packages::format(&list))?;
    let queryable: String = system::visibility::interacted(&prefix.queryable(), package)
        .iter()
        .map(|v| format!("{package}\t{v}\n"))
        .collect();
    put(dir, "queryable", &queryable)?;
    let mut permissions = Permissions::load(&settings::permissions_path(&prefix.root))?;
    permissions.apps.retain(|name, _| name == package);
    permissions.activity_log = false;
    for app in permissions.apps.values_mut() {
        app.activity_log = false;
        app.blocked.clear();
    }
    // Network settings only Droiduin's broker applies; the HTTP proxy, which the framework
    // reports (`ConnectivityManager.getDefaultProxy()`), stays.
    permissions.blocked.clear();
    permissions.dns = Default::default();
    permissions.proxy.socks = None;
    permissions.proxy.block_unproxied = true;
    put(dir, "permissions.toml", &permissions.format())?;
    let system = prefix.root.join("data/system");
    for name in COPIED {
        match fs::read_to_string(system.join(name)) {
            Ok(text) => put(dir, name, &text)?,
            Err(e) if e.kind() == io::ErrorKind::NotFound => {
                match fs::remove_file(dir.join(name)) {
                    Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
                    _ => {}
                }
            }
            Err(e) => return Err(e),
        }
    }
    Ok(visible)
}

/// Writes `text` to `dir/name` unless it holds that already.
fn put(dir: &Path, name: &str, text: &str) -> io::Result<()> {
    let path = dir.join(name);
    if fs::read(&path).is_ok_and(|old| old == text.as_bytes()) {
        return Ok(());
    }
    let tmp = dir.join(format!(".{name}.tmp{}", std::process::id()));
    fs::write(&tmp, text)?;
    fs::rename(&tmp, &path)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Another app's line and grants never reach the app's view; its own do, and the files
    /// it reads as they are.
    #[test]
    fn shows_the_app_only_what_it_may_know() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("system-view-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        let prefix = Prefix { root: root.clone() };
        let system = root.join("data/system");
        fs::create_dir_all(&system).unwrap();
        let line = |name: &str, uid| Package {
            name: name.into(),
            version_code: 1,
            version_name: "1".into(),
            label: name.into(),
            apk: format!("/p/{name}/base.apk"),
            install_time_ms: 0,
            installer: None,
            uid: Some(uid),
        };
        let mut installed = Package {
            installer: Some("com.me".into()),
            ..line("com.installed", 10_003)
        };
        installed.label = "Installed".into();
        let all = [line("com.me", 10_001), line("com.other", 10_002), installed];
        fs::write(prefix.packages_list(), packages::format(&all)).unwrap();
        fs::write(
            system.join("permissions.toml"),
            "[network]\nactivity_log = \"true\"\nblock = \"192.0.2.0/24\"\n\
             socks_proxy = \"127.0.0.1:1080\"\nhttp_proxy = \"proxy.test:3128\"\n\
             dns_servers = \"192.0.2.53\"\nblock_domains = \"ads.test\"\n\
             block_lists = \"https://lists.test/a\"\nprivate_dns = \"off\"\n\
             [app.\"com.me\"]\ncamera = \"allow\"\nactivity_log = \"true\"\nblock = \"10.0.0.0/8\"\n\
             [app.\"com.other\"]\nlocation = \"allow\"\n",
        )
        .unwrap();
        fs::write(system.join("settings.toml"), "[global]\n").unwrap();
        fs::write(system.join("permission_access.toml"), "x").unwrap();
        system::visibility::record(&prefix.queryable(), "com.other", "com.me").unwrap();
        let dir = dir(&root.join("run"));

        let seen = write(&prefix, "com.me", &dir).unwrap();
        let names: Vec<&str> = seen.iter().map(|p| p.name.as_str()).collect();
        assert_eq!(names, ["com.installed"]);
        let list = packages::read(&dir.join("packages.list")).unwrap();
        let names: Vec<&str> = list.iter().map(|p| p.name.as_str()).collect();
        assert_eq!(names, ["com.installed", "com.me"]);
        let permissions = Permissions::load(&dir.join("permissions.toml")).unwrap();
        assert_eq!(permissions.apps.keys().collect::<Vec<_>>(), ["com.me"]);
        // Whether its network activity is recorded isn't the app's to know, nor the network
        // settings only Droiduin applies (block rules, DNS, the SOCKS proxy); the HTTP proxy,
        // which the framework reports, stays.
        assert!(!permissions.activity_logged("com.me"));
        assert!(permissions.blocked_for("com.me").next().is_none());
        assert_eq!(permissions.dns, settings::dns::DnsSettings::default());
        assert_eq!(permissions.proxy.socks, None);
        assert_eq!(
            permissions.proxy.http.map(|h| h.to_string()).as_deref(),
            Some("proxy.test:3128")
        );
        assert_eq!(
            fs::read_to_string(dir.join("settings.toml")).unwrap(),
            "[global]\n"
        );
        assert!(!dir.join("permission_access.toml").exists());
        assert_eq!(fs::read_to_string(dir.join("queryable")).unwrap(), "");

        // com.me interacted with com.other: com.other sees it.
        let seen = write(&prefix, "com.other", &dir).unwrap();
        assert_eq!(seen.len(), 1);
        assert_eq!(seen[0].name, "com.me");
        let permissions = Permissions::load(&dir.join("permissions.toml")).unwrap();
        assert_eq!(permissions.apps.keys().collect::<Vec<_>>(), ["com.other"]);
        fs::remove_dir_all(&root).unwrap();
    }
}
