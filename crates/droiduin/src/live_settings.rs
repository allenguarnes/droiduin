//! The process's view of Droiduin's settings (`crates/settings`): resolved once at startup,
//! on a thread that runs while the JVM starts, then kept current by [`settings::watch`] on
//! its own thread (inotify on the store, the portal's change signal; no polling).
//!
//! Readers: the framework through `natives::settings` (`droiduin.settings.SystemSettings`:
//! one call at startup and one after each change), the display for the renderer and the
//! density factor. Environment variables win over the store for the display:
//! `DROIDUIN_RENDERER`, then `droiduin.renderer`; `DROIDUIN_DENSITY_FACTOR`, then
//! `droiduin.density_factor`.
//!
//! After a change the watcher thread updates the snapshot, then calls
//! `SystemSettings.onChanged(String[])` with the changed `Settings` keys (`<ns>/<key>`),
//! which posts the rest to the main Looper.

use std::{
    io,
    path::{Path, PathBuf},
    sync::{Mutex, OnceLock, RwLock},
    thread::{self, JoinHandle},
    time::{Duration, Instant},
};

use jni::{JavaVM, objects::JValue, sys::jsize};
use settings::{Effective, Namespace, Renderer, Snapshot, Store, Watcher};

const SYSTEM_SETTINGS: &str = "droiduin/settings/SystemSettings";

/// `None` until [`start`]'s thread finished, and in processes that never call it.
static CURRENT: RwLock<Option<Snapshot>> = RwLock::new(None);
static STORE_PATH: OnceLock<PathBuf> = OnceLock::new();
/// Kept for the process lifetime; dropping it would stop the watch.
static WATCHER: Mutex<Option<Watcher>> = Mutex::new(None);
static VM: OnceLock<JavaVM> = OnceLock::new();

/// Starts resolving the settings of `prefix` and watching them, on a new thread; join it
/// before the framework or the display reads them. The thread returns how long it took.
pub(crate) fn start(prefix: &Path) -> JoinHandle<Duration> {
    let path = settings::store_path(prefix);
    thread::spawn(move || {
        let t0 = Instant::now();
        match settings::watch(&path, on_change) {
            Ok((watcher, snapshot)) => {
                *WATCHER.lock().unwrap_or_else(|e| e.into_inner()) = Some(watcher);
                set(snapshot);
            }
            Err(e) => {
                eprintln!(
                    "W/droiduin: settings {}: {e}; using defaults, no live updates",
                    path.display()
                );
                set(Snapshot {
                    effective: Effective::resolve(&Store::default(), &settings::Host::default()),
                    store: Store::default(),
                    host: settings::Host::default(),
                });
            }
        }
        let _ = STORE_PATH.set(path);
        t0.elapsed()
    })
}

/// The VM to report later changes to; until it is set, changes only update the snapshot.
pub(crate) fn attach_vm(vm: JavaVM) {
    let _ = VM.set(vm);
}

fn set(snapshot: Snapshot) {
    *CURRENT.write().unwrap_or_else(|e| e.into_inner()) = Some(snapshot);
}

/// Runs `f` on the current snapshot; `None` before [`start`] finished.
pub(crate) fn with<R>(f: impl FnOnce(&Snapshot) -> R) -> Option<R> {
    CURRENT
        .read()
        .unwrap_or_else(|e| e.into_inner())
        .as_ref()
        .map(f)
}

/// `droiduin.density_factor`.
pub(crate) fn density_factor() -> Option<f32> {
    with(|s| s.effective.density_factor)
}

/// `droiduin.renderer` in `DROIDUIN_RENDERER`'s spelling.
pub(crate) fn renderer() -> Option<&'static str> {
    with(|s| match s.effective.renderer {
        Renderer::Auto => "auto",
        Renderer::Vulkan => "vulkan",
        Renderer::Gl => "gl",
        Renderer::Raster => "raster",
    })
}

/// An app's `Settings.<ns>.putString`: load, modify, save (`value` `None` removes the key),
/// and update the snapshot at once so the app reads its own write. The watcher reports the
/// save to the framework like any other change.
pub(crate) fn put(ns: Namespace, key: &str, value: Option<&str>) -> io::Result<()> {
    let path = STORE_PATH
        .get()
        .ok_or_else(|| io::Error::other("settings are not loaded"))?;
    let mut store = Store::load(path)?;
    match value {
        Some(v) => store.set(ns, key, v),
        None => {
            store.remove(ns, key);
        }
    }
    store.save(path)?;
    let mut current = CURRENT.write().unwrap_or_else(|e| e.into_inner());
    if let Some(s) = current.as_mut() {
        s.effective = Effective::resolve(&store, &s.host);
        s.store = store;
    }
    Ok(())
}

/// Watcher-thread callback: swap in `next`, then tell the framework.
fn on_change(next: &Snapshot) {
    let changed = {
        let mut current = CURRENT.write().unwrap_or_else(|e| e.into_inner());
        let changed = current
            .as_ref()
            .map(|prev| next.changed_settings(prev))
            .unwrap_or_default();
        *current = Some(next.clone());
        changed
    };
    if let Some(vm) = VM.get()
        && let Err(e) = notify(vm, &changed)
    {
        eprintln!("W/droiduin: settings change not delivered: {e}");
    }
}

/// Calls `SystemSettings.onChanged(keys)` on this (attached) thread.
fn notify(vm: &JavaVM, changed: &[(Namespace, String)]) -> jni::errors::Result<()> {
    let mut env = vm.attach_current_thread_permanently()?;
    let result = (|| {
        let keys = env.new_object_array(
            changed.len() as jsize,
            "java/lang/String",
            jni::objects::JObject::null(),
        )?;
        for (i, (ns, key)) in changed.iter().enumerate() {
            let s = env.new_string(format!("{}/{key}", ns.name()))?;
            env.set_object_array_element(&keys, i as jsize, s)?;
        }
        env.call_static_method(
            SYSTEM_SETTINGS,
            "onChanged",
            "([Ljava/lang/String;)V",
            &[JValue::Object(&keys)],
        )?;
        Ok(())
    })();
    if env.exception_check()? {
        env.exception_describe()?;
        env.exception_clear()?;
    }
    result
}
