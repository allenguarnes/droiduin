//! The settings the hub edits: the prefix's `settings` store, its host-resolved effective
//! values, the runtime permissions, and live updates from `settings::watch` (store and
//! permission files, desktop portal), held in one entity that the pages and the theme
//! observe.

use std::path::PathBuf;

use gpui::{AppContext as _, Context, Entity};
use settings::{Effective, Snapshot, Store, Watcher};

pub struct Prefs {
    path: PathBuf,
    permissions_path: PathBuf,
    snapshot: Snapshot,
    _watcher: Option<Watcher>,
}

impl Prefs {
    pub fn new(cx: &mut gpui::App, root: &std::path::Path) -> Entity<Prefs> {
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
