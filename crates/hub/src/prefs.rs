//! The settings the hub edits: the prefix's `settings` store, its host-resolved effective
//! values, the runtime permissions, and live updates from `settings::watch` (store and
//! permission files, desktop portal), held in one entity that the pages and the theme
//! observe.

use std::path::PathBuf;

use gpui::{AppContext as _, Context, Entity, Subscription};
use gpui_component::slider::{SliderEvent, SliderState};
use settings::{Effective, Snapshot, Store, Watcher};

/// A slider writing a `Pref<f32>`-like value to the store on release; the page re-renders
/// while it is dragged, for the value shown beside it.
pub fn slider<T: 'static>(
    prefs: &Entity<Prefs>,
    range: (f32, f32, f32),
    value: f32,
    write: fn(&mut Store, f32),
    cx: &mut Context<T>,
) -> (Entity<SliderState>, Subscription) {
    let (min, max, step) = range;
    let state = cx.new(|_| {
        SliderState::new()
            .min(min)
            .max(max)
            .step(step)
            .default_value(value)
    });
    let prefs = prefs.clone();
    let sub = cx.subscribe(&state, move |_, _, e: &SliderEvent, cx| match e {
        SliderEvent::Change(_) => cx.notify(),
        SliderEvent::Release(v) => {
            let v = v.start();
            prefs.update(cx, |p, cx| p.edit(cx, |s| write(s, v)));
        }
    });
    (state, sub)
}

pub struct Prefs {
    path: PathBuf,
    permissions_path: PathBuf,
    snapshot: Snapshot,
    _watcher: Option<Watcher>,
}

impl Prefs {
    pub fn new(cx: &mut gpui::App, root: &std::path::Path) -> Entity<Prefs> {
        prune_uninstalled(root);
        let path = settings::store_path(root);
        cx.new(|cx: &mut Context<Prefs>| {
            let (tx, rx) = async_channel::unbounded();
            let (watcher, snapshot) =
                match settings::watch(&path, move |s| _ = tx.send_blocking(s.clone())) {
                    Ok((w, s)) => (Some(w), s),
                    Err(e) => {
                        eprintln!("hub: watching {} failed: {e}", path.display());
                        let store = Store::load(&path).unwrap_or_default();
                        let host = settings::Host::detect();
                        let effective = Effective::resolve(&store, &host);
                        let permissions =
                            settings::Permissions::load(&settings::permissions_path(root))
                                .unwrap_or_default();
                        let s = Snapshot {
                            store,
                            host,
                            effective,
                            permissions,
                        };
                        (None, s)
                    }
                };
            cx.spawn(async move |this, cx| {
                while let Ok(snapshot) = rx.recv().await {
                    let alive = this.update(cx, |p, cx| {
                        p.snapshot = snapshot;
                        cx.notify();
                    });
                    if alive.is_err() {
                        break;
                    }
                }
            })
            .detach();
            Prefs {
                permissions_path: settings::permissions_path(root),
                path,
                snapshot,
                _watcher: watcher,
            }
        })
    }

    pub fn store(&self) -> &Store {
        &self.snapshot.store
    }

    pub fn host(&self) -> &settings::Host {
        &self.snapshot.host
    }

    pub fn effective(&self) -> &Effective {
        &self.snapshot.effective
    }

    pub fn permissions(&self) -> &settings::Permissions {
        &self.snapshot.permissions
    }

    /// Applies `edit` to the permissions under their lock (apps write them too) and saves
    /// them. Running apps see the change through their own watch.
    pub fn edit_permissions(
        &mut self,
        cx: &mut Context<Prefs>,
        edit: impl FnOnce(&mut settings::Permissions),
    ) {
        let path = &self.permissions_path;
        match settings::update_permissions(path, edit) {
            Ok(saved) => {
                eprintln!("hub: permissions saved");
                self.snapshot.permissions = saved;
                cx.notify();
            }
            Err(e) => eprintln!("hub: saving {} failed: {e}", path.display()),
        }
    }

    /// Applies `edit` to the store and saves it. The page updates at once; the watcher's
    /// echo of the same save then changes nothing.
    pub fn edit(&mut self, cx: &mut Context<Prefs>, edit: impl FnOnce(&mut Store)) {
        let mut store = self.snapshot.store.clone();
        edit(&mut store);
        if store == self.snapshot.store {
            return;
        }
        if let Err(e) = store.save(&self.path) {
            eprintln!("hub: saving {} failed: {e}", self.path.display());
        }
        self.snapshot.effective = Effective::resolve(&store, &self.snapshot.host);
        self.snapshot.store = store;
        eprintln!("hub: settings saved: {:?}", self.snapshot.effective);
        cx.notify();
    }
}

/// Drops the permissions of packages that are no longer installed, which uninstalls before
/// they forgot an app's permissions (or an app still running when it was uninstalled) left
/// behind. Runs under the permissions' lock (see `settings::retain_apps`); an app counts as
/// installed while it is listed, its app dir exists, or it runs, and an unreadable package
/// list keeps everything.
fn prune_uninstalled(root: &std::path::Path) {
    let prefix = prefix::Prefix {
        root: root.to_owned(),
    };
    let mut listed = None;
    let result = settings::retain_apps(&settings::permissions_path(root), |package| {
        let listed = listed.get_or_insert_with(|| prefix::packages::read(&prefix.packages_list()));
        let Ok(listed) = listed else {
            return true;
        };
        let keep = listed.iter().any(|p| p.name == package)
            || prefix.app_dir(package).exists()
            || prefix::instance::running(&prefix.data_dir(package), prefix::APP_INSTANCE);
        if !keep {
            eprintln!("hub: forgot the permissions of {package} (not installed)");
        }
        keep
    });
    if let Err(e) = result {
        eprintln!("hub: pruning permissions failed: {e}");
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use settings::{Grant, Group};

    #[test]
    fn prunes_only_packages_not_installed() {
        let root = std::env::temp_dir().join(format!("hub-prune-{}", std::process::id()));
        let prefix = prefix::Prefix { root: root.clone() };
        prefix::packages::update(&prefix.packages_list(), |list| {
            list.push(prefix::packages::Package {
                name: "listed.app".into(),
                version_code: 1,
                version_name: "1".into(),
                label: "Listed".into(),
                apk: String::new(),
                install_time_ms: 0,
                installer: None,
                uid: None,
            })
        })
        .unwrap();
        // Being installed: its app dir is in place, its line not written yet.
        std::fs::create_dir_all(prefix.app_dir("installing.app")).unwrap();
        let path = settings::permissions_path(&root);
        settings::update_permissions(&path, |p| {
            for pkg in ["listed.app", "installing.app", "gone.app"] {
                p.set_grant(pkg, Group::Location, Some(Grant::Allow));
            }
        })
        .unwrap();

        prune_uninstalled(&root);
        let p = settings::Permissions::load(&path).unwrap();
        assert_eq!(
            p.apps.keys().collect::<Vec<_>>(),
            ["installing.app", "listed.app"]
        );
        std::fs::remove_dir_all(&root).unwrap();
    }
}
