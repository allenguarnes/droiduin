//! Live changes: one background thread waits on the store's directory (inotify) and the
//! portal's `SettingChanged` signal, re-reads everything after a change, and hands the new
//! [`Snapshot`] to a callback when anything differs. The runtime permissions
//! (`permissions.toml`, next to the store) are part of the snapshot.
//!
//! inotify rather than mtime polling: `rustix` is already a dependency, it costs no wakeups
//! while idle, and it sees the rename that [`Store::save`] does. The directory is watched,
//! not the file, because each save replaces the file's inode.

use std::{
    ffi::OsStr,
    io,
    mem::MaybeUninit,
    os::{fd::OwnedFd, unix::ffi::OsStrExt},
    path::{Path, PathBuf},
    thread::{self, JoinHandle},
    time::Duration,
};

use rustix::{
    event::{EventfdFlags, PollFd, PollFlags, Timespec, eventfd, poll},
    fs::inotify::{self, CreateFlags, WatchFlags},
};

use crate::{
    effective::{self, Effective},
    host,
    host::Host,
    permissions::{self, Permissions},
    store::{Namespace, Store},
};
use dbus_lite::Connection;

/// Changes arriving within this window are applied together (a desktop theme switch sends
/// several portal signals).
const COALESCE: Duration = Duration::from_millis(50);

/// Everything the settings say at one moment.
#[derive(Debug, Clone, PartialEq)]
pub struct Snapshot {
    pub store: Store,
    pub host: Host,
    pub effective: Effective,
    pub permissions: Permissions,
}

impl Snapshot {
    /// Reads the store at `store_path`, the permissions next to it and the host, once.
    pub fn load(store_path: &Path) -> io::Result<Snapshot> {
        Ok(Snapshot::build(
            Store::load(store_path)?,
            Host::detect(),
            Permissions::load(&permissions::beside(store_path))?,
        ))
    }

    /// Defaults: an empty store and permissions, nothing from the host.
    pub fn defaults() -> Snapshot {
        Snapshot::build(Store::default(), Host::default(), Permissions::default())
    }

    /// The density factor ("Display size") of `package`'s windows: its own, else the
    /// `droiduin.density_factor` setting.
    pub fn density_factor(&self, package: Option<&str>) -> f32 {
        package
            .and_then(|p| self.permissions.apps.get(p)?.density_factor)
            .unwrap_or(self.effective.density_factor)
    }

    /// The render scale ("Render resolution") of `package`'s windows: its own, else the
    /// `droiduin.render_scale` setting.
    pub fn render_scale(&self, package: Option<&str>) -> f32 {
        package
            .and_then(|p| self.permissions.apps.get(p)?.render_scale)
            .unwrap_or(self.effective.render_scale)
    }

    /// Makes [`Snapshot::effective`] what the app `package` sees, its own Theme ahead of the
    /// `droiduin.night_mode` setting and the host's; `None`: what apps without one see. A
    /// snapshot from [`watch`] or [`Snapshot::load`] is resolved for no app.
    pub fn resolve_for(&mut self, package: Option<&str>) {
        self.effective = Effective::resolve(&self.store, &self.host);
        if let Some(own) = package.and_then(|p| self.permissions.apps.get(p)?.night_mode) {
            self.effective.night_mode = own;
        }
    }

    /// The `Settings.{Global,Secure,System}` keys whose value apps see
    /// ([`Effective::lookup`]) differs between `prev` and `self`: the ones whose
    /// `content://settings/<ns>/<key>` observers to notify.
    pub fn changed_settings(&self, prev: &Snapshot) -> Vec<(Namespace, String)> {
        let mut changed = Vec::new();
        for ns in [Namespace::Global, Namespace::Secure, Namespace::System] {
            let stored = self.store.entries(ns).chain(prev.store.entries(ns));
            let derived = effective::DERIVED.iter().filter(|(n, _)| *n == ns);
            let keys = stored
                .map(|(k, _)| k)
                .chain(derived.map(|&(_, k)| k))
                .collect::<std::collections::BTreeSet<_>>();
            for key in keys {
                if self.effective.lookup(&self.store, ns, key)
                    != prev.effective.lookup(&prev.store, ns, key)
                {
                    changed.push((ns, key.to_owned()));
                }
            }
        }
        changed
    }

    /// Whether something besides the permissions differs from `prev`.
    pub fn settings_differ(&self, prev: &Snapshot) -> bool {
        (&self.store, &self.host, &self.effective) != (&prev.store, &prev.host, &prev.effective)
    }

    fn build(store: Store, host: Host, permissions: Permissions) -> Snapshot {
        let effective = Effective::resolve(&store, &host);
        Snapshot {
            store,
            host,
            effective,
            permissions,
        }
    }
}

/// A running watch; dropping it stops the thread.
pub struct Watcher {
    stop: OwnedFd,
    thread: Option<JoinHandle<()>>,
}

impl Drop for Watcher {
    fn drop(&mut self) {
        let _ = rustix::io::write(&self.stop, &1u64.to_ne_bytes());
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

/// Starts watching the store at `store_path` and the host. Returns the current snapshot,
/// taken after the watches are in place so no change between the two is lost. `on_change`
/// runs on the watcher thread with each later snapshot that differs from the previous one.
///
/// Without a session bus the watch covers the store only; if the bus goes away later, host
/// values freeze at their last state.
pub fn watch(
    store_path: &Path,
    on_change: impl FnMut(&Snapshot) + Send + 'static,
) -> io::Result<(Watcher, Snapshot)> {
    let dir = store_path
        .parent()
        .filter(|d| !d.as_os_str().is_empty())
        .unwrap_or(Path::new("."));
    std::fs::create_dir_all(dir)?;
    let file_name = store_path
        .file_name()
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "store path has no file name"))?
        .to_owned();
    let permissions_path = permissions::beside(store_path);

    let inotify = inotify::init(CreateFlags::CLOEXEC | CreateFlags::NONBLOCK)?;
    inotify::add_watch(
        &inotify,
        dir,
        WatchFlags::CLOSE_WRITE | WatchFlags::MOVED_TO | WatchFlags::DELETE,
    )?;
    let mut bus = if host::mocked() {
        None
    } else {
        Connection::session().ok()
    };
    if let Some(conn) = &mut bus
        && host::subscribe(conn).is_err()
    {
        bus = None;
    }
    let stop = eventfd(0, EventfdFlags::CLOEXEC)?;

    let snapshot = Snapshot::build(
        Store::load(store_path)?,
        Host::detect_with(bus.as_mut()),
        Permissions::load(&permissions_path)?,
    );
    let state = Loop {
        store_path: store_path.to_owned(),
        file_names: [
            file_name.as_os_str().to_owned().into(),
            permissions_path.file_name().unwrap_or_default().into(),
        ],
        permissions_path,
        inotify,
        bus,
        stop: stop.try_clone()?,
        last: snapshot.clone(),
    };
    let thread = thread::Builder::new()
        .name("settings-watch".into())
        .spawn(move || state.run(on_change))?;
    Ok((
        Watcher {
            stop,
            thread: Some(thread),
        },
        snapshot,
    ))
}

struct Loop {
    store_path: PathBuf,
    /// The store's and the permissions' file names.
    file_names: [Box<OsStr>; 2],
    permissions_path: PathBuf,
    inotify: OwnedFd,
    bus: Option<Connection>,
    stop: OwnedFd,
    last: Snapshot,
}

impl Loop {
    fn run(mut self, mut on_change: impl FnMut(&Snapshot)) {
        loop {
            // Block until something relevant happens, then keep collecting until a quiet
            // window passes. `Err` means stopped.
            match self.wait(None) {
                Ok(true) => {}
                Ok(false) => continue,
                Err(_) => return,
            }
            loop {
                match self.wait(Some(COALESCE)) {
                    Ok(true) => {}
                    Ok(false) => break,
                    Err(_) => return,
                }
            }
            let store = Store::load(&self.store_path).unwrap_or_else(|_| self.last.store.clone());
            let host = Host::detect_with(self.bus.as_mut());
            let permissions = Permissions::load(&self.permissions_path)
                .unwrap_or_else(|_| self.last.permissions.clone());
            let next = Snapshot::build(store, host, permissions);
            if next != self.last {
                on_change(&next);
                self.last = next;
            }
        }
    }

    /// Waits for events. `Ok(true)` if a relevant change arrived, `Ok(false)` on timeout
    /// with nothing relevant, `Err` when stopped (or on a poll failure).
    fn wait(&mut self, timeout: Option<Duration>) -> io::Result<bool> {
        let timeout = timeout.map(|d| Timespec {
            tv_sec: d.as_secs() as _,
            tv_nsec: d.subsec_nanos() as _,
        });
        let (stop_ready, inotify_ready, bus_ready) = {
            let mut fds = vec![
                PollFd::new(&self.stop, PollFlags::IN),
                PollFd::new(&self.inotify, PollFlags::IN),
            ];
            if let Some(bus) = &self.bus {
                fds.push(PollFd::from_borrowed_fd(bus.fd(), PollFlags::IN));
            }
            match poll(&mut fds, timeout.as_ref()) {
                Ok(_) | Err(rustix::io::Errno::INTR) => {}
                Err(e) => return Err(e.into()),
            }
            let ready = |i: usize| fds.get(i).is_some_and(|f| !f.revents().is_empty());
            (ready(0), ready(1), ready(2))
        };
        if stop_ready {
            return Err(io::ErrorKind::Interrupted.into());
        }
        let mut changed = false;
        if inotify_ready {
            changed |= self.drain_inotify();
        }
        if bus_ready {
            changed |= self.drain_bus();
        }
        Ok(changed)
    }

    /// Whether any queued inotify event names the store or the permissions file.
    fn drain_inotify(&mut self) -> bool {
        let mut buf = [MaybeUninit::<u8>::uninit(); 4096];
        let mut reader = inotify::Reader::new(&self.inotify, &mut buf);
        let mut changed = false;
        while let Ok(event) = reader.next() {
            if event.file_name().is_some_and(|n| {
                let n = OsStr::from_bytes(n.to_bytes());
                self.file_names.iter().any(|f| n == &**f)
            }) {
                changed = true;
            }
        }
        changed
    }

    /// Whether a mapped portal setting changed. Losing the bus counts as a change (host
    /// values then come from the fallbacks).
    fn drain_bus(&mut self) -> bool {
        let Some(bus) = &mut self.bus else {
            return false;
        };
        match bus.drain_signals() {
            Ok(signals) => signals
                .iter()
                .any(|s| host::is_setting_changed(&s.interface, &s.member, &s.body)),
            Err(_) => {
                self.bus = None;
                true
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::store::{Namespace, NightMode, Pref, store_path};
    use std::sync::mpsc;

    #[test]
    fn an_apps_own_display_values_win_over_the_settings() {
        let mut store = Store::default();
        let mut permissions = Permissions::default();
        let snapshot = |store: &Store, permissions: &Permissions| {
            Snapshot::build(store.clone(), Host::default(), permissions.clone())
        };
        // Nothing set: no factor, the window's own resolution.
        let s = snapshot(&store, &permissions);
        assert_eq!(
            (s.density_factor(Some("a")), s.render_scale(Some("a"))),
            (1.0, 1.0)
        );
        // The settings apply to every app, and to a process that names none.
        store.set_density_factor(Some(1.25));
        store.set_render_scale(Some(1.5));
        let s = snapshot(&store, &permissions);
        assert_eq!(
            (s.density_factor(Some("a")), s.render_scale(Some("a"))),
            (1.25, 1.5)
        );
        assert_eq!((s.density_factor(None), s.render_scale(None)), (1.25, 1.5));
        // An app's own values win, each on its own; other apps keep the settings'.
        permissions.apps.entry("a".into()).or_default().render_scale = Some(2.0);
        let s = snapshot(&store, &permissions);
        assert_eq!(
            (s.density_factor(Some("a")), s.render_scale(Some("a"))),
            (1.25, 2.0)
        );
        permissions
            .apps
            .entry("a".into())
            .or_default()
            .density_factor = Some(0.8);
        let s = snapshot(&store, &permissions);
        assert_eq!(
            (s.density_factor(Some("a")), s.render_scale(Some("a"))),
            (0.8, 2.0)
        );
        assert_eq!(
            (s.density_factor(Some("b")), s.render_scale(Some("b"))),
            (1.25, 1.5)
        );
        assert_eq!((s.density_factor(None), s.render_scale(None)), (1.25, 1.5));
    }

    #[test]
    fn store_saves_reach_the_callback() {
        let dir = std::env::temp_dir().join(format!("settings-watch-{}", std::process::id()));
        let path = store_path(&dir);
        let (tx, rx) = mpsc::channel();
        let (watcher, first) = watch(&path, move |s| tx.send(s.clone()).unwrap()).unwrap();
        assert_eq!(first.store, Store::default());

        let mut store = Store::default();
        store.set_night_mode(Pref::Set(NightMode::Dark));
        store.set(Namespace::Global, "adb_enabled", "1");
        store.save(&path).unwrap();
        let next = rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(next.store, store);
        assert_eq!(next.effective.night_mode, NightMode::Dark);

        // So does a change to the permissions next to the store.
        let perms = permissions::beside(&path);
        permissions::update(&perms, |p| {
            p.set_grant(
                "a.b",
                permissions::Group::Camera,
                Some(permissions::Grant::Deny),
            )
        })
        .unwrap();
        let next = rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(next.permissions, Permissions::load(&perms).unwrap());
        assert!(!next.settings_differ(&next.clone()));

        // An unrelated file in the directory does not trigger the callback.
        std::fs::write(path.with_file_name("other"), "x").unwrap();
        assert!(rx.recv_timeout(Duration::from_millis(300)).is_err());

        drop(watcher);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn an_apps_own_theme_wins_over_the_setting_and_the_host() {
        let mut s = Snapshot::defaults();
        let night = |s: &mut Snapshot, package| {
            s.resolve_for(package);
            s.effective.night_mode
        };
        s.host.night_mode = Some(NightMode::Dark);
        assert_eq!(night(&mut s, Some("a")), NightMode::Dark);
        s.permissions.apps.entry("a".into()).or_default().night_mode = Some(NightMode::Light);
        assert_eq!(night(&mut s, Some("a")), NightMode::Light);
        // Other apps, and a process that names none, follow the host, then the setting.
        assert_eq!(night(&mut s, Some("b")), NightMode::Dark);
        assert_eq!(night(&mut s, None), NightMode::Dark);
        s.host.night_mode = Some(NightMode::Light);
        s.store.set_night_mode(Pref::Set(NightMode::Dark));
        assert_eq!(night(&mut s, Some("a")), NightMode::Light);
        assert_eq!(night(&mut s, Some("b")), NightMode::Dark);
    }

    #[test]
    fn an_apps_own_theme_changes_live() {
        let dir = std::env::temp_dir().join(format!("settings-theme-{}", std::process::id()));
        let path = store_path(&dir);
        let (tx, rx) = mpsc::channel();
        let (watcher, mut prev) = watch(&path, move |s| tx.send(s.clone()).unwrap()).unwrap();
        prev.resolve_for(Some("a.b"));
        let other = match prev.effective.night_mode {
            NightMode::Light => NightMode::Dark,
            NightMode::Dark => NightMode::Light,
        };
        let set = |own| {
            permissions::update(&permissions::beside(&path), |p| {
                p.apps.entry("a.b".into()).or_default().night_mode = own
            })
            .unwrap();
            rx.recv_timeout(Duration::from_secs(5)).unwrap()
        };
        // Set, then taken back: the app sees what a change of the setting reports.
        for own in [Some(other), None] {
            let mut next = set(own);
            next.resolve_for(Some("a.b"));
            assert!(next.settings_differ(&prev));
            assert_eq!(
                next.changed_settings(&prev),
                [(Namespace::Secure, "ui_night_mode".to_owned())]
            );
            prev = next;
        }
        drop(watcher);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn changed_settings_lists_what_apps_see() {
        let prev = Snapshot::defaults();
        let mut store = Store::default();
        store.set_night_mode(Pref::Set(NightMode::Dark));
        store.set(Namespace::Global, "adb_enabled", "1");
        store.set(Namespace::Droiduin, "renderer", "gl");
        let next = Snapshot::build(store, Host::default(), Permissions::default());
        let changed = next.changed_settings(&prev);
        assert_eq!(
            changed,
            [
                (Namespace::Global, "adb_enabled".to_owned()),
                (Namespace::Secure, "ui_night_mode".to_owned()),
            ]
        );
        assert!(next.changed_settings(&next).is_empty());
    }
}
