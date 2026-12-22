//! The process's view of Droiduin's settings (`crates/settings`): resolved once at startup,
//! on a thread that runs while the JVM starts, then kept current by [`settings::watch`] on
//! its own thread (inotify on the store, the portal's change signal; no polling).
//!
//! Readers: the framework through `natives::settings` (`droiduin.settings.SystemSettings`:
//! one call at startup and one after each change), the display for the renderer and the
//! density factor and render scale. Environment variables win over the store for the display:
//! `DROIDUIN_RENDERER`, then `droiduin.renderer`; `DROIDUIN_DENSITY_FACTOR`, then the app's
//! own `density_factor` (the permissions file), then `droiduin.density_factor`;
//! `DROIDUIN_RENDER_SCALE`, then the app's own `render_scale`, then `droiduin.render_scale`.
//!
//! After a change the watcher thread updates the snapshot, then calls
//! `SystemSettings.onChanged(String[])` with the changed `Settings` keys (`<ns>/<key>`),
//! which posts the rest to the main Looper.
//!
//! The snapshot holds the runtime permissions too (`natives::permissions`). When a change
//! takes back a group the app held (Allow or Allow privately before, anything else after),
//! the watcher calls `droiduin.app.Permissions.onRevoked(String)`, which stops the process
//! as Android does. Storage or location going from Allow to Allow privately counts as taken
//! back: the sandbox was opened for them at launch. A change of the app's device identity
//! (`crate::device`, fixed at launch) stops it the same way, through
//! `Permissions.onIdentityChanged()`.
//!
//! A change of the app's background restriction (the hub's "Background activity", the app's
//! own or the default for apps) goes to the supervisor (`supervisor::task_state`), which ends
//! a restricted app's processes once none has a window.
//!
//! The app's own Theme (`night_mode` in the permissions file) wins over `droiduin.night_mode`
//! in the snapshot's effective settings ([`Snapshot::resolve_for`]), so a change of it is a
//! change of the night mode like any other.
//!
//! The app's own languages (`LocaleManager`) live in the permissions file too; a change of
//! them, by the app or in the hub, reaches the framework like a settings change, as
//! `SystemSettings.onChanged` with no keys, which applies it as a configuration change. So
//! does the HTTP proxy (`settings::proxy`); a change of it calls
//! `android.net.ConnectivityManager.onProxyChanged()`. A change of the app's key mapping
//! (`settings::keymap`: its switch, its layout, whether its keys show) made outside the
//! process (the Hub) calls `droiduin.display.Bridge.onKeyMappingChanged()`, which has the
//! display follow it on the main thread. The Hub asking for the app's key mapping editor
//! (`key_edit`, for a window without Droiduin's title bar) calls
//! `Bridge.onKeyEditRequested()`, which opens it on the main thread.
//!
//! In the sandbox the store and the permissions are read-only; the app's writes go through
//! the host process (`crate::sandbox::request`), which checks them.

use std::{
    io,
    path::{Path, PathBuf},
    sync::{Mutex, OnceLock, RwLock},
    thread::{self, JoinHandle},
    time::{Duration, Instant},
};

use jni::{JavaVM, objects::JValue, sys::jsize};
use settings::{Grant, Group, Namespace, Permissions, Renderer, Snapshot, Store, Watcher};

const SYSTEM_SETTINGS: &str = "droiduin/settings/SystemSettings";
const PERMISSIONS: &str = "droiduin/app/Permissions";
const CONNECTIVITY: &str = "android/net/ConnectivityManager";
const BRIDGE: &str = "droiduin/display/Bridge";

/// `None` until [`start`]'s thread finished, and in processes that never call it.
static CURRENT: RwLock<Option<Snapshot>> = RwLock::new(None);
static STORE_PATH: OnceLock<PathBuf> = OnceLock::new();
/// Kept for the process lifetime; dropping it would stop the watch.
static WATCHER: Mutex<Option<Watcher>> = Mutex::new(None);
static VM: OnceLock<JavaVM> = OnceLock::new();
/// The app's package, once the framework named it ([`set_package`]).
static PACKAGE: OnceLock<String> = OnceLock::new();
/// The installer `packages.list` records for the app, once [`installer`] read it.
static INSTALLER: OnceLock<Option<String>> = OnceLock::new();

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
                set(Snapshot::defaults());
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

fn set(mut snapshot: Snapshot) {
    let mut current = CURRENT.write().unwrap_or_else(|e| e.into_inner());
    snapshot.resolve_for(package());
    *current = Some(snapshot);
}

/// Runs `f` on the current snapshot; `None` before [`start`] finished.
pub(crate) fn with<R>(f: impl FnOnce(&Snapshot) -> R) -> Option<R> {
    CURRENT
        .read()
        .unwrap_or_else(|e| e.into_inner())
        .as_ref()
        .map(f)
}

/// The density factor and the render scale of this app's windows: its own, else the
/// `droiduin.density_factor` and `droiduin.render_scale` settings.
pub(crate) fn display_scaling() -> Option<(f32, f32)> {
    with(|s| (s.density_factor(package()), s.render_scale(package())))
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
    if crate::sandbox::host_socket().is_some() {
        match value {
            Some(v) => crate::sandbox::request(&["put", ns.name(), key, v])?,
            None => crate::sandbox::request(&["remove", ns.name(), key])?,
        }
    } else {
        store.save(path)?;
    }
    let mut current = CURRENT.write().unwrap_or_else(|e| e.into_inner());
    if let Some(s) = current.as_mut() {
        s.store = store;
        s.resolve_for(package());
    }
    Ok(())
}

/// Reads the store again now, so the app sees a change made for it outside its process
/// (Droiduin's dialog choosing its autofill service) before the watcher reports it.
pub(crate) fn refresh() -> io::Result<()> {
    let path = STORE_PATH
        .get()
        .ok_or_else(|| io::Error::other("settings are not loaded"))?;
    let store = Store::load(path)?;
    let mut current = CURRENT.write().unwrap_or_else(|e| e.into_inner());
    if let Some(s) = current.as_mut() {
        s.store = store;
        s.resolve_for(package());
    }
    Ok(())
}

/// The app's package, once [`set_package`] ran.
pub(crate) fn package() -> Option<&'static str> {
    PACKAGE.get().map(String::as_str)
}

/// The installer of the app, `package`; `None` while the settings are not read, or without
/// one.
fn installer(package: &str) -> Option<&'static str> {
    let list = STORE_PATH.get()?.with_file_name("packages.list");
    INSTALLER
        .get_or_init(|| {
            let installed = prefix::packages::read(&list)
                .inspect_err(|e| eprintln!("W/droiduin: {}: {e}", list.display()))
                .unwrap_or_default();
            installed.into_iter().find(|p| p.name == package)?.installer
        })
        .as_deref()
}

/// Whether the app's background activity is restricted (the hub's "Background activity"
/// disabled for it, or by default); false before the settings are read.
pub(crate) fn background_restricted() -> bool {
    with(|s| package().is_some_and(|p| s.permissions.background_restricted(p, installer(p))))
        .unwrap_or(false)
}

fn permissions_path() -> io::Result<PathBuf> {
    STORE_PATH
        .get()
        .map(|p| p.with_file_name("permissions.toml"))
        .ok_or_else(|| io::Error::other("settings are not loaded"))
}

/// Names the app whose permissions the framework asks about, and whose Theme applies.
pub(crate) fn set_package(name: String) {
    if PACKAGE.set(name).is_ok()
        && let Some(s) = CURRENT.write().unwrap_or_else(|e| e.into_inner()).as_mut()
    {
        s.resolve_for(package());
    }
}

/// Records the groups the app's manifest declares, for the hub (installs made before
/// runtime permissions have none recorded yet).
pub(crate) fn declare(declared: Vec<Group>) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    // A preinstalled package holds what it requests (the broker grants it): nothing for the
    // user to answer. Its name is reserved, so no app is it.
    if prefix::preinstalled::is_reserved(package) {
        return Ok(());
    }
    let known = with(|s| s.permissions.apps.get(package).map(|a| a.declared.clone()));
    if known.flatten().as_ref() == Some(&declared) {
        return Ok(());
    }
    let keys: Vec<&str> = declared.iter().map(|g| g.key()).collect();
    let request = [&["declare"][..], &keys].concat();
    edit_permissions(&request, |p| {
        p.apps.entry(package.to_owned()).or_default().declared = declared
    })
}

/// Stores the app's answer for `group`, and updates the snapshot at once so the app reads
/// its own write.
pub(crate) fn set_grant(group: Group, grant: Grant) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    edit_permissions(&["grant", group.key(), grant.key()], |p| {
        p.set_grant(package, group, Some(grant))
    })
}

/// Asks the user whether the app may have `group` (`crate::consent`: outside the app, through
/// the host process in the sandbox), which stores the answer, then updates the snapshot to
/// it. The stored answer; `None` when the user dismissed the dialog.
pub(crate) fn ask(group: Group) -> io::Result<Option<Grant>> {
    let path = permissions_path()?;
    let answer = if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["ask", group.key()], true)?;
        values.first().and_then(|k| Grant::from_key(k))
    } else {
        let (prefix, package) = crate::consent::own()?;
        crate::consent::ask_permission(&prefix, package, group)?
    };
    let saved = Permissions::load(&path)?;
    if let Some(s) = CURRENT.write().unwrap_or_else(|e| e.into_inner()).as_mut() {
        s.permissions = saved;
    }
    Ok(answer)
}

/// Makes `change`, or in the sandbox (where the prefix's `data/system` is read-only) asks
/// the host process for `request`, which checks it.
pub(crate) fn edit_permissions(
    request: &[&str],
    change: impl FnOnce(&mut Permissions),
) -> io::Result<()> {
    let path = permissions_path()?;
    let saved = if crate::sandbox::host_socket().is_some() {
        crate::sandbox::request(request)?;
        Permissions::load(&path)?
    } else {
        settings::update_permissions(&path, change)?
    };
    if let Some(s) = CURRENT.write().unwrap_or_else(|e| e.into_inner()).as_mut() {
        s.permissions = saved;
    }
    Ok(())
}

/// Sets the app's own languages (BCP-47 tags in priority order, empty for the system's),
/// and updates the snapshot at once so the app reads its own write.
pub(crate) fn set_locales(tags: Vec<String>) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    let joined = tags.join(",");
    edit_permissions(&["locales", &joined], |p| {
        p.apps.entry(package.to_owned()).or_default().locales = tags
    })
}

/// Sets (or with `None`, removes) the languages the app says it supports
/// (`LocaleManager.setOverrideLocaleConfig`).
pub(crate) fn set_locale_config(tags: Option<Vec<String>>) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    let joined = tags.as_ref().map(|t| t.join(","));
    let request: &[&str] = match &joined {
        Some(j) => &["locale-config", j],
        None => &["locale-config"],
    };
    edit_permissions(request, |p| {
        p.apps.entry(package.to_owned()).or_default().locale_config = tags
    })
}

/// Stores the app's own window size mode (the title bar's size menu), as the Hub's app page
/// does; `None`: the app uses the default mode.
pub(crate) fn set_window_mode(mode: Option<settings::SizeMode>) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    let key = mode.map_or_else(|| "default".to_owned(), |m| m.key());
    edit_permissions(&["window", &key], |p| {
        p.apps.entry(package.to_owned()).or_default().window = mode
    })
}

/// Stores the app's Touch input switch (the title bar's menu), as the Hub's app page does.
pub(crate) fn set_touch_input(on: bool) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    edit_permissions(&["touch-input", if on { "true" } else { "false" }], |p| {
        p.apps.entry(package.to_owned()).or_default().touch_input = on
    })
}

/// Stores the app's Key mapping switch (the title bar's menu), as the Hub's app page does.
pub(crate) fn set_key_mapping(on: bool) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    edit_permissions(&["key-mapping", if on { "true" } else { "false" }], |p| {
        p.apps.entry(package.to_owned()).or_default().key_mapping = on
    })
}

/// Stores whether the app's bound keys show over it while it runs (the title bar's menu).
pub(crate) fn set_key_hints(on: bool) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    edit_permissions(&["key-hints", if on { "true" } else { "false" }], |p| {
        p.apps.entry(package.to_owned()).or_default().key_hints = on
    })
}

/// Stores the app's bound keys (the key mapping editor).
pub(crate) fn set_key_layout(layout: settings::KeyLayout) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    edit_permissions(&["key-layout", &layout.format()], |p| {
        p.apps.entry(package.to_owned()).or_default().key_layout = Some(layout)
    })
}

/// The app's bound keys as they are stored, its Key mapping on or off.
pub(crate) fn key_layout() -> Option<settings::KeyLayout> {
    let package = package()?;
    with(|s| s.permissions.apps.get(package)?.key_layout.clone()).flatten()
}

/// The app's key mapping as the display follows it: its layout while the mapping is on, and
/// whether its keys show over it.
pub(crate) fn key_mapping() -> (Option<settings::KeyLayout>, bool) {
    package()
        .and_then(|p| {
            with(|s| {
                (
                    s.permissions.key_mapping(p).cloned(),
                    s.permissions.key_hints(p),
                )
            })
        })
        .unwrap_or((None, false))
}

/// What `read` makes of the app's layout while its key mapping is on, without a copy of
/// it (the input path asks at each mapped key and controller motion).
pub(crate) fn key_mapping_with<R>(read: impl FnOnce(&settings::KeyLayout) -> R) -> Option<R> {
    with(|s| s.permissions.key_mapping(package()?).map(read)).flatten()
}

/// Records a real access to `group` for the hub's recent access list.
pub(crate) fn record_access(group: Group) -> io::Result<()> {
    let package = package().ok_or_else(|| io::Error::other("no package"))?;
    let ms = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64);
    if crate::sandbox::host_socket().is_some() {
        return crate::sandbox::request(&["access", group.key()]);
    }
    let path = permissions_path()?.with_file_name("permission_access.toml");
    settings::AccessLog::record(&path, package, group, ms)
}

/// The groups app `package` held in `prev` and no longer holds in `next`. Storage and location
/// that go from Allow to Allow privately count too: the sandbox opened for them at launch;
/// and a group with a private store (the calendar) going between Allow and Allow privately
/// either way: the app sees the other store from its next start, as Android kills an app
/// whose permission is revoked.
fn revoked(package: &str, prev: &Permissions, next: &Permissions) -> Vec<Group> {
    let held = |p: &Permissions, g| p.grant(package, g).is_some_and(Grant::is_granted);
    let allowed = |p: &Permissions, g| p.grant(package, g) == Some(Grant::Allow);
    let private = |p: &Permissions, g| p.grant(package, g) == Some(Grant::Private);
    Group::ALL
        .into_iter()
        .filter(|&g| {
            (held(prev, g) && !held(next, g))
                // Allow -> Allow privately swaps real data for stand-ins.
                || (g.choices().contains(&Grant::Private)
                    && allowed(prev, g)
                    && !allowed(next, g))
                // Allow privately -> Allow swaps the app's own store for the shared one.
                || (g.has_private_store()
                    && private(prev, g)
                    && allowed(next, g))
        })
        .collect()
}

/// Watcher-thread callback: swap in `next`, then tell the framework.
fn on_change(next: &Snapshot) {
    let (settings, revoked, identity, proxy, restriction, keys, edit) = {
        let mut current = CURRENT.write().unwrap_or_else(|e| e.into_inner());
        // `next` was read before this lock: a `put` or permission edit that committed since
        // (it writes the file, then updates CURRENT under this lock) would be undone. Read the
        // files again under the lock, so the app always reads back its own writes.
        let mut next = next.clone();
        if let Some(path) = STORE_PATH.get()
            && let Ok(store) = Store::load(path)
        {
            next.store = store;
        }
        if let Ok(permissions) = permissions_path().and_then(|p| Permissions::load(&p)) {
            next.permissions = permissions;
        }
        next.resolve_for(package());
        let next = &next;
        let out = match current.as_ref() {
            Some(prev) => (
                if next.settings_differ(prev) {
                    Some(next.changed_settings(prev))
                } else {
                    // The app's languages are a configuration change with no Settings key.
                    package()
                        .is_some_and(|p| prev.permissions.locales(p) != next.permissions.locales(p))
                        .then(Vec::new)
                },
                package().map_or_else(Vec::new, |p| {
                    revoked(p, &prev.permissions, &next.permissions)
                }),
                package().is_some_and(|p| prev.permissions.device(p) != next.permissions.device(p)),
                http_proxy_changed(&prev.permissions, &next.permissions),
                package().is_some_and(|p| {
                    let restricted = |s: &Permissions| s.background_restricted(p, installer(p));
                    restricted(&prev.permissions) != restricted(&next.permissions)
                }),
                package().is_some_and(|p| {
                    let keys = |s: &Permissions| (s.key_mapping(p).cloned(), s.key_hints(p));
                    keys(&prev.permissions) != keys(&next.permissions)
                }),
                package().is_some_and(|p| {
                    let asked = next.permissions.key_edit(p);
                    asked != 0 && asked != prev.permissions.key_edit(p)
                }),
            ),
            None => (
                Some(Vec::new()),
                Vec::new(),
                false,
                false,
                false,
                false,
                false,
            ),
        };
        *current = Some(next.clone());
        out
    };
    // The supervisor ends a restricted app's processes once its windows are gone.
    if restriction {
        let _ = crate::supervisor::task_state(None);
    }
    let Some(vm) = VM.get() else {
        return;
    };
    if let Some(changed) = settings
        && let Err(e) = notify(vm, &changed)
    {
        eprintln!("W/droiduin: settings change not delivered: {e}");
    }
    if proxy && let Err(e) = call_static(vm, CONNECTIVITY, "onProxyChanged") {
        eprintln!("W/droiduin: proxy change not delivered: {e}");
    }
    if keys && let Err(e) = call_static(vm, BRIDGE, "onKeyMappingChanged") {
        eprintln!("W/droiduin: key mapping change not delivered: {e}");
    }
    if edit && let Err(e) = call_static(vm, BRIDGE, "onKeyEditRequested") {
        eprintln!("W/droiduin: key mapping editor request not delivered: {e}");
    }
    // A revoked group or a new identity: either stops the app.
    let stop = match revoked.first() {
        Some(&group) => Some(Some(group)),
        None => identity.then_some(None),
    };
    if let Some(group) = stop
        && let Err(e) = notify_stop(vm, group)
    {
        eprintln!("W/droiduin: stopping the app after a change: {e}");
    }
}

/// Whether the HTTP proxy apps see changed.
fn http_proxy_changed(prev: &Permissions, next: &Permissions) -> bool {
    let http = |p: &Permissions| (p.proxy.http.clone(), p.proxy.http_bypass.clone());
    http(prev) != http(next)
}

/// Calls the static `()V` method `name` of `class` on this (attached) thread.
fn call_static(vm: &JavaVM, class: &str, name: &str) -> jni::errors::Result<()> {
    let mut env = vm.attach_current_thread_permanently()?;
    let result = env.call_static_method(class, name, "()V", &[]).map(drop);
    if env.exception_check()? {
        env.exception_describe()?;
        env.exception_clear()?;
    }
    result
}

/// Calls `Permissions.onRevoked(group)`, or without a group
/// `Permissions.onIdentityChanged()`, on this (attached) thread: both stop the app.
fn notify_stop(vm: &JavaVM, group: Option<Group>) -> jni::errors::Result<()> {
    let mut env = vm.attach_current_thread_permanently()?;
    let result = (|| {
        match group {
            Some(group) => {
                let key = env.new_string(group.key())?;
                env.call_static_method(
                    PERMISSIONS,
                    "onRevoked",
                    "(Ljava/lang/String;)V",
                    &[JValue::Object(&key)],
                )?;
            }
            None => {
                env.call_static_method(PERMISSIONS, "onIdentityChanged", "()V", &[])?;
            }
        }
        Ok(())
    })();
    if env.exception_check()? {
        env.exception_describe()?;
        env.exception_clear()?;
    }
    result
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn switching_calendar_stores_restarts_the_app() {
        let with = |calendar: Option<Grant>, location: Option<Grant>| {
            let mut p = Permissions::default();
            p.set_grant("a.b", Group::Calendar, calendar);
            p.set_grant("a.b", Group::Location, location);
            p
        };
        let (allow, private) = (Some(Grant::Allow), Some(Grant::Private));
        // Either way between the shared and the private calendar store.
        assert_eq!(
            revoked("a.b", &with(private, None), &with(allow, None)),
            [Group::Calendar]
        );
        assert_eq!(
            revoked("a.b", &with(allow, None), &with(private, None)),
            [Group::Calendar]
        );
        // Allow privately to Allow is no revocation for a group with stand-in data.
        assert!(revoked("a.b", &with(None, private), &with(None, allow)).is_empty());
        // A first answer takes nothing back.
        assert!(revoked("a.b", &with(None, None), &with(allow, None)).is_empty());
    }
}
