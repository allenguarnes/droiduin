//! The installed packages as the activity manager sees them: `packages.list` (names and
//! uids) and each package's component index and signers (`system::index`, written at
//! install), read on first use and again whenever `packages.list` changes (every install
//! and uninstall rewrites it), so the broker never watches files or polls.
//!
//! Also the permission model: whether a uid holds a permission (the user's answers for
//! runtime ones, `system::permissions` for the rest, with the platform's protection levels
//! read from framework-res once needed), and whether one package sees another (Android 11
//! package visibility, `system::visibility`, with the interactions it records: a package sees
//! the ones that started or bound its components); and which app a web link opens in (App
//! Links, `system::domains`). Also which packages are stopped (`prefix::stopped`): installed
//! and not launched since, or force stopped.

use std::{collections::HashMap, fs, path::PathBuf, sync::OnceLock, time::SystemTime};

use prefix::{Prefix, packages};
use settings::{Grant, Group};
use system::{
    component_states::{self, States},
    domains::{self, Domains},
    index::{Component, ENABLED, Index, Kind},
    intent::Intent,
    permissions::{self, Platform},
    visibility::{self, Viewer},
};

use super::FRAMEWORK_ENV;

/// `Process.SYSTEM_UID`: the broker's own calls.
pub(crate) const SYSTEM_UID: u32 = 1000;

pub(crate) struct Package {
    pub name: String,
    pub uid: u32,
    pub installer: Option<String>,
    /// When it was last installed (`packages.list`).
    install_time_ms: u64,
    /// Its component index, with the enabled states the app set
    /// (`system::component_states`) applied.
    pub index: Index,
    /// The manifest's `enabled` of each of `index`'s components, in its order.
    manifest_enabled: Vec<bool>,
    /// The enabled states the app set, by class name.
    states: States,
    /// Its signing key (`system::permissions::signers`).
    signers: Vec<String>,
}

impl Package {
    /// Whether it is a system package of Droiduin's: microG's from the hub, or a preinstalled
    /// one (`permissions::registration_rank`).
    pub fn system(&self) -> bool {
        !permissions::registration_rank(&self.name, self.installer.as_deref(), self.uid).0
    }

    /// Whether an app running as `uid` may reach `c`, one of this package's components, before
    /// its `android:permission` is checked, as AOSP's `ActivityManager.checkComponentPermission`:
    /// an exported component, or any of its own uid's, or any for root and the system
    /// (`canAccessUnexportedComponents`).
    pub fn reachable_by(&self, uid: u32, c: &Component) -> bool {
        c.exported() || uid == self.uid || uid == 0 || uid == SYSTEM_UID
    }

    /// When it was last installed (Unix ms; 0: unknown).
    pub fn install_time_ms(&self) -> u64 {
        self.install_time_ms
    }

    /// A package given whole (tests).
    #[cfg(test)]
    pub fn of(name: &str, uid: u32, index: Index, signers: &[&str]) -> Package {
        Package::new(
            name.into(),
            uid,
            None,
            0,
            index,
            States::new(),
            signers.iter().map(|s| s.to_string()).collect(),
        )
    }

    fn new(
        name: String,
        uid: u32,
        installer: Option<String>,
        install_time_ms: u64,
        index: Index,
        states: States,
        signers: Vec<String>,
    ) -> Package {
        let manifest_enabled = index.components.iter().map(Component::enabled).collect();
        let mut p = Package {
            name,
            uid,
            installer,
            install_time_ms,
            index,
            manifest_enabled,
            states,
            signers,
        };
        for i in 0..p.index.components.len() {
            p.apply_state(i);
        }
        p
    }

    /// Sets component `index`'s enabled flag from its state and its manifest's.
    fn apply_state(&mut self, index: usize) {
        let c = &mut self.index.components[index];
        let state = self
            .states
            .get(&c.name)
            .copied()
            .unwrap_or(component_states::DEFAULT);
        if component_states::enabled(state, self.manifest_enabled[index]) {
            c.flags |= ENABLED;
        } else {
            c.flags &= !ENABLED;
        }
    }

    /// Sets the enabled states of components `changes` (class, state) names, as the app
    /// asked, and stores them in `app_dir` (none: tests); false when a state is unknown
    /// (then nothing changes). Names of no component of the package are skipped: the app
    /// checked its own manifest.
    fn set_states(&mut self, changes: &[(String, u8)], app_dir: Option<&std::path::Path>) -> bool {
        if changes
            .iter()
            .any(|(_, state)| *state > component_states::LAST)
        {
            return false;
        }
        for (class, state) in changes {
            if !self.index.components.iter().any(|c| c.name == *class) {
                continue;
            }
            match *state {
                component_states::DEFAULT => self.states.remove(class),
                state => self.states.insert(class.clone(), state),
            };
            for i in 0..self.index.components.len() {
                if self.index.components[i].name == *class {
                    self.apply_state(i);
                }
            }
        }
        if let Some(Err(e)) = app_dir.map(|dir| component_states::write(dir, &self.states)) {
            eprintln!(
                "droiduin-system: cannot store {}'s component states: {e}",
                self.name
            );
        }
        true
    }
}

pub(crate) struct Packages {
    prefix: Option<Prefix>,
    list: PathBuf,
    stamp: Option<SystemTime>,
    all: Vec<Package>,
    by_name: HashMap<String, usize>,
    /// The platform's permissions, read on the first check that needs them.
    platform: OnceLock<Platform>,
    /// The packages that interacted with each package, since the broker started (recorded in
    /// the prefix's `queryable` file, for the apps' own views).
    interacted: HashMap<String, Vec<String>>,
    /// Where a component replaces another package's service: each target package of a
    /// `droiduin.overlay` pair declared by a package installed with
    /// `prefix::microg::INSTALLER` ([`Index::overlays`]), its actions with the declaring
    /// services, best filter priority first ([`Overlay`]). Built by [`Packages::rank`], read
    /// by [`Packages::resolve`]: a bind with no target and action named of no overlay looks
    /// nothing up.
    overlays: HashMap<String, HashMap<String, Vec<Overlay>>>,
}

/// One [`Packages::overlays`] candidate: `all`'s index of the declaring package and of its
/// service, and that service's best filter priority for the action.
struct Overlay {
    priority: i32,
    package: usize,
    component: usize,
}

impl Packages {
    pub fn new(prefix: Option<Prefix>) -> Packages {
        let list = prefix
            .as_ref()
            .map(Prefix::packages_list)
            .unwrap_or_default();
        // Interactions last while the broker runs, as Android's until a reboot.
        if let Some(p) = &prefix {
            let _ = fs::remove_file(p.queryable());
        }
        Packages {
            prefix,
            list,
            stamp: None,
            all: Vec::new(),
            by_name: HashMap::new(),
            platform: OnceLock::new(),
            interacted: HashMap::new(),
            overlays: HashMap::new(),
        }
    }

    /// Packages given whole, with no prefix to read (tests).
    #[cfg(test)]
    pub fn of(all: Vec<Package>) -> Packages {
        let mut p = Packages::new(None);
        p.all = all;
        p.rank();
        p
    }

    pub fn prefix(&self) -> Option<&Prefix> {
        self.prefix.as_ref()
    }

    /// Re-reads everything when `packages.list` changed since the last read.
    pub fn refresh(&mut self) {
        let Some(prefix) = &self.prefix else { return };
        let stamp = fs::metadata(&self.list).and_then(|m| m.modified()).ok();
        if stamp.is_some() && stamp == self.stamp {
            return;
        }
        self.stamp = stamp;
        self.all.clear();
        self.by_name.clear();
        for p in packages::read(&self.list).unwrap_or_default() {
            let Some(uid) = p.uid else { continue };
            let dir = prefix.app_dir(&p.name);
            self.all.push(Package::new(
                p.name,
                uid,
                p.installer,
                p.install_time_ms,
                Index::read(&dir),
                component_states::read(&dir),
                permissions::signers(&dir),
            ));
        }
        self.rank();
    }

    /// Puts the packages in registration order and indexes them by name: where two register
    /// one name (an account type, a provider authority, a permission), the first wins
    /// (`permissions::registration_rank`), never the alphabetically first, which an app
    /// could pick its name for.
    fn rank(&mut self) {
        self.all.sort_by_key(|p| {
            permissions::registration_rank(&p.name, p.installer.as_deref(), p.uid)
        });
        self.by_name.clear();
        for (i, p) in self.all.iter().enumerate() {
            self.by_name.insert(p.name.clone(), i);
        }
        self.rank_overlays();
    }

    /// Builds [`Packages::overlays`]: each `droiduin.overlay` pair of a package installed
    /// with `prefix::microg::INSTALLER` (a component), pointing at one of its own enabled
    /// services with a filter of that action, best filter priority first (equal priorities
    /// keep registration order, as [`Packages::resolve`] does).
    fn rank_overlays(&mut self) {
        let mut overlays: HashMap<String, HashMap<String, Vec<Overlay>>> = HashMap::new();
        for (i, p) in self.all.iter().enumerate() {
            if p.installer.as_deref() != Some(prefix::microg::INSTALLER) {
                continue;
            }
            for (target, action) in &p.index.overlays {
                for (j, c) in p.index.components.iter().enumerate() {
                    if c.kind != Kind::Service || !c.enabled() {
                        continue;
                    }
                    let Some(priority) = c
                        .filters
                        .iter()
                        .filter(|f| f.actions.iter().any(|a| a == action))
                        .map(|f| f.priority)
                        .max()
                    else {
                        continue;
                    };
                    overlays
                        .entry(target.clone())
                        .or_default()
                        .entry(action.clone())
                        .or_default()
                        .push(Overlay {
                            priority,
                            package: i,
                            component: j,
                        });
                }
            }
        }
        for candidates in overlays
            .values_mut()
            .flat_map(|by_action| by_action.values_mut())
        {
            candidates.sort_by_key(|o| std::cmp::Reverse(o.priority));
        }
        self.overlays = overlays;
    }

    /// Whether `p` is stopped (`prefix::stopped`); a system package never is, nor one of a
    /// broker without a prefix (tests).
    pub fn stopped(&self, p: &Package) -> bool {
        !p.system()
            && self
                .prefix
                .as_ref()
                .is_some_and(|x| prefix::stopped::is(x, &p.name))
    }

    /// `package` is launched or used: no longer stopped (AOSP
    /// `setPackageStoppedState(false)`).
    pub fn unstop(&self, package: &str) {
        if let Some(x) = &self.prefix
            && prefix::stopped::is(x, package)
            && let Err(e) = prefix::stopped::set(x, package, false)
        {
            eprintln!("W/droiduin-system: {package}'s stopped state stays: {e}");
        }
    }

    pub fn get(&self, name: &str) -> Option<&Package> {
        self.by_name.get(name).map(|&i| &self.all[i])
    }

    pub fn by_uid(&self, uid: u32) -> Option<&Package> {
        self.all.iter().find(|p| p.uid == uid)
    }

    /// Sets enabled states of app uid `uid`'s own components ([`Package::set_states`]);
    /// false when `uid` is no package's or a change is refused.
    pub fn set_states(&mut self, uid: u32, changes: &[(String, u8)]) -> bool {
        let Some(p) = self.all.iter_mut().find(|p| p.uid == uid) else {
            return false;
        };
        let dir = self.prefix.as_ref().map(|prefix| prefix.app_dir(&p.name));
        p.set_states(changes, dir.as_deref())
    }

    /// The enabled account authenticator service for account type `kind`, and its package
    /// (the first registration, `permissions::registration_rank`, as Android keeps the first
    /// registration of a type).
    pub fn authenticator(&self, kind: &str) -> Option<(&Package, &Component)> {
        self.all.iter().find_map(|p| {
            let c = p.index.components.iter().find(|c| {
                c.kind == Kind::Service
                    && c.enabled()
                    && c.authenticator
                        .as_ref()
                        .is_some_and(|a| a.account_type == kind)
            })?;
            Some((p, c))
        })
    }

    /// Every enabled authenticator, first registrations first.
    pub fn authenticators(&self) -> impl Iterator<Item = (&Package, &Component)> {
        self.all.iter().flat_map(|p| {
            p.index
                .components
                .iter()
                .filter(|c| c.kind == Kind::Service && c.enabled() && c.authenticator.is_some())
                .map(move |c| (p, c))
        })
    }

    /// Whether two packages are signed by the same key.
    pub fn same_signers(&self, a: &Package, b: &Package) -> bool {
        permissions::same_signers(&a.signers, &b.signers)
    }

    /// The enabled provider with `authority`, and its package.
    pub fn provider(&self, authority: &str) -> Option<(&Package, &Component)> {
        self.all.iter().find_map(|p| {
            let c = p.index.components.iter().find(|c| {
                c.kind == Kind::Provider
                    && c.enabled()
                    && c.authorities.iter().any(|a| a == authority)
            })?;
            Some((p, c))
        })
    }

    /// The enabled components of `kind` `intent` resolves to, best first: its component when
    /// it names one, else those whose filters match (in packages `sees` allows, when given),
    /// by filter priority. `default_only` asks for `CATEGORY_DEFAULT` (activity starts).
    /// An activity filter's priority above 0 counts only for microG's packages, as AOSP
    /// `ComponentResolver.adjustPriority` keeps it for privileged apps alone: any app could
    /// otherwise take every share, camera or sign-in intent. For a service, a component
    /// overlaying its target package and action goes first instead ([`Packages::overlays`]).
    pub fn resolve(
        &self,
        kind: Kind,
        intent: &Intent,
        default_only: bool,
        sees: Option<&str>,
    ) -> Vec<(&Package, &Component)> {
        if let Some((package, class)) = &intent.component {
            let found: Vec<(&Package, &Component)> = self
                .get(package)
                .and_then(|p| Some((p, p.index.component(kind, class)?)))
                .filter(|(_, c)| c.enabled())
                .into_iter()
                .collect();
            if kind != Kind::Service {
                return found;
            }
            // A component that declared this `<package>` and action in its
            // `droiduin.overlay` meta-data takes the service, whatever the target's own
            // manifest says (Android's signature-permission override).
            let overlays = self.overlay_matches(intent, sees);
            return if overlays.is_empty() { found } else { overlays };
        }
        let mut found: Vec<(i32, &Package, &Component)> = Vec::new();
        for p in &self.all {
            if intent.package.as_ref().is_some_and(|only| *only != p.name)
                || sees.is_some_and(|from| !self.sees(from, &p.name))
            {
                continue;
            }
            for c in &p.index.components {
                if c.kind != kind || !c.enabled() {
                    continue;
                }
                let clamp = kind == Kind::Activity && !p.system();
                let best = c
                    .filters
                    .iter()
                    .filter(|f| f.matches(intent, default_only))
                    .map(|f| if clamp { f.priority.min(0) } else { f.priority })
                    .max();
                if let Some(priority) = best {
                    found.push((priority, p, c));
                }
            }
        }
        // Stable: equal priorities keep install order.
        found.sort_by_key(|(priority, ..)| std::cmp::Reverse(*priority));
        let mut found = found
            .into_iter()
            .map(|(_, p, c)| (p, c))
            .collect::<Vec<_>>();
        if kind != Kind::Service {
            return found;
        }
        let mut overlays = self.overlay_matches(intent, sees);
        overlays.append(&mut found);
        overlays
    }

    /// The services [`Packages::overlays`] says replace `intent`'s: when it names a target
    /// package (its component's or its own) and a non-empty action, the declaring packages'
    /// services for that pair, best filter priority first, when `sees` can see the target
    /// (`None`: the system's own calls, as in [`Packages::resolve`]).
    fn overlay_matches(&self, intent: &Intent, sees: Option<&str>) -> Vec<(&Package, &Component)> {
        let target = match (&intent.component, &intent.package) {
            (Some((package, _)), _) | (None, Some(package)) => package,
            (None, None) => return Vec::new(),
        };
        let action = match intent.action.as_deref() {
            Some(action) if !action.is_empty() => action,
            _ => return Vec::new(),
        };
        let Some(candidates) = self
            .overlays
            .get(target)
            .and_then(|by_action| by_action.get(action))
        else {
            return Vec::new();
        };
        candidates
            .iter()
            .filter_map(|o| {
                // Gate visibility on the target the intent addresses, not the declaring
                // component: Android's signature-permission override reaches every binder to
                // the target, and an uninstalled target is visible to everyone, having no
                // index to hide.
                let target_seen = |from: &str| self.get(target).is_none() || self.sees(from, target);
                (!sees.is_some_and(|from| !target_seen(from)))
                    .then(|| {
                        let p = &self.all[o.package];
                        (p, &p.index.components[o.component])
                    })
            })
            .collect()
    }

    /// Whether `from` may bind `found` (a [`Packages::resolve`] service answer for `intent`):
    /// when it sees the answer's package, or through the target the intent names when the
    /// answer is one of [`Packages::overlay_matches`]'s — the gate that redirect applies, so
    /// a caller that only knows the target's package name can bind an overlay's service.
    pub(super) fn bindable(&self, from: &str, intent: &Intent, found: &Package) -> bool {
        self.sees(from, &found.name)
            || self
                .overlay_matches(intent, Some(from))
                .iter()
                .any(|(p, _)| p.uid == found.uid)
    }

    /// The activity of `found` (a web link's matches, [`Packages::resolve`] order) that a
    /// link to `host` opens in, as AOSP's `filterToApprovedApp`: of the packages with the
    /// highest approval for the host ([`domains::approval`], with the user's "Open by
    /// default" choices), the last installed one, and of its activities the last declared.
    /// `None` when no package is approved: the link goes to the browser. Also the packages
    /// of `found` with domain checks due.
    pub fn approved<'a>(
        &self,
        found: &[(&'a Package, &'a Component)],
        host: &str,
    ) -> (Option<(&'a Package, &'a Component)>, Vec<String>) {
        let Some(prefix) = &self.prefix else {
            return (None, Vec::new());
        };
        let user = settings::Permissions::load(&settings::permissions_path(&prefix.root))
            .unwrap_or_default();
        let now = domains::now();
        let mut due = Vec::new();
        let mut best: Option<(u8, &Package)> = None;
        for (p, _) in found {
            if due.contains(&p.name) || best.is_some_and(|(_, b)| b.name == p.name) {
                continue;
            }
            let states = Domains::read(&prefix.app_dir(&p.name));
            if states.due(now).next().is_some() {
                due.push(p.name.clone());
            }
            let (allowed, chosen) = user.link_handling(&p.name);
            let level = domains::approval(&states, allowed, chosen, host);
            let better = match best {
                None => level > 0,
                Some((l, b)) => level > l || level == l && p.install_time_ms > b.install_time_ms,
            };
            if better {
                best = Some((level, p));
            }
        }
        let chosen = best.and_then(|(_, p)| {
            found
                .iter()
                .filter(|(q, _)| q.name == p.name)
                .max_by_key(|(q, c)| q.index.components.iter().position(|x| x == *c))
                .copied()
        });
        (chosen, due)
    }

    /// Whether `uid` holds `permission` (none needed: yes), as that app's own check says
    /// (`droiduin.app.Permissions`). The system and a package's own uid hold everything of
    /// theirs; otherwise the package must request it, and then holds a runtime one when the
    /// user's answer for its group grants it (or would without asking), any other as
    /// `system::permissions` decides.
    pub fn holds(&self, uid: u32, permission: Option<&str>, owner: Option<&str>) -> bool {
        self.holds_as(uid, permission, owner, false)
    }

    /// Whether `uid` holds `permission` with the user's own data: [`Packages::holds`], and for
    /// a runtime one only with the answer Allow, never Allow privately (stand-in data).
    pub fn holds_real(&self, uid: u32, permission: &str) -> bool {
        self.holds_as(uid, Some(permission), None, true)
    }

    /// Whether app `from` may hand app `to` what `permission` guards, as an app-op check
    /// for another app asks (a location provider checks its clients so before each delivery):
    /// `to` must hold it, and holding it only with stand-in data (Allow privately), it may
    /// get nothing from an app that holds it with the user's own data (Allow), whatever that
    /// app computed from it. One rule for every runtime permission and every app passing its
    /// data on: the user's data never reaches an app through another one.
    pub fn may_pass(&self, from: u32, to: u32, permission: &str) -> bool {
        self.holds(to, Some(permission), None)
            && (self.holds_real(to, permission) || !self.holds_real(from, permission))
    }

    fn holds_as(
        &self,
        uid: u32,
        permission: Option<&str>,
        owner: Option<&str>,
        real: bool,
    ) -> bool {
        let Some(permission) = permission else {
            return true;
        };
        if uid == SYSTEM_UID {
            return true;
        }
        let Some(caller) = self.by_uid(uid) else {
            return false;
        };
        if owner == Some(caller.name.as_str()) {
            return true;
        }
        if !caller.index.uses.iter().any(|u| u == permission) {
            return false;
        }
        // A preinstalled package holds what it requests, as Android's default grants (runtime
        // permissions) and privileged allowlist (GET_ACCOUNTS_PRIVILEGED...) give its own
        // system apps: Calendar Storage must see every account to keep their calendars.
        if prefix::preinstalled::is(&caller.name, caller.installer.as_deref()) {
            return true;
        }
        let target_sdk = caller.index.target_sdk;
        if let Some(group) = Group::of(permission) {
            let user = self
                .prefix
                .as_ref()
                .and_then(|p| {
                    settings::Permissions::load(&settings::permissions_path(&p.root)).ok()
                })
                .unwrap_or_default();
            // Allow privately gives a group with a store of Droiduin's own (the calendar,
            // contacts, call log) the app's own store, in its process: the shared one only
            // with Allow, or while `droiduin calendar|contacts|call-log move` moves its data.
            let store = Group::store_of(permission);
            if store.is_some() && user.moving(&caller.name, group) {
                return true;
            }
            return user
                .grant(&caller.name, group)
                .or_else(|| group.unasked_grant(user.new_requests, target_sdk))
                .is_some_and(|g| match real || store.is_some() {
                    true => g == Grant::Allow,
                    false => g.is_granted(),
                });
        }
        // The definition of the package guarding its component with the permission wins over
        // any other app's: an app can't define another's permission to give it to itself.
        let defines = |p: &&Package| p.index.permissions.iter().any(|d| d.name == permission);
        let definer = owner
            .and_then(|o| self.get(o))
            .filter(defines)
            .or_else(|| self.all.iter().find(defines));
        permissions::holds(self.platform(), permission, target_sdk, || {
            let p = definer?;
            let d = p.index.permissions.iter().find(|d| d.name == permission)?;
            Some((
                d.protection,
                p.name == caller.name || self.same_signers(p, caller),
            ))
        })
    }

    /// The platform's permissions, from the framework the broker's apps run with
    /// (`DROIDUIN_FRAMEWORK`, else the prefix's); none without a prefix.
    fn platform(&self) -> &Platform {
        self.platform.get_or_init(|| {
            let Some(prefix) = &self.prefix else {
                return Platform::default();
            };
            let framework = std::env::var_os(FRAMEWORK_ENV)
                .filter(|f| !f.is_empty())
                .map_or_else(|| prefix.system_framework(), PathBuf::from);
            Platform::read(&framework)
        })
    }

    /// Whether package `from` sees package `to` (`system::visibility`).
    /// `caller` started or bound a component of `recipient`, used one of its providers, or
    /// started one of its activities: `recipient` sees it from now on (AOSP
    /// `grantImplicitAccess`).
    pub fn interacted(&mut self, recipient: &str, caller: &str) {
        if recipient == caller || self.sees(recipient, caller) {
            return;
        }
        self.interacted
            .entry(recipient.to_owned())
            .or_default()
            .push(caller.to_owned());
        if let Some(p) = &self.prefix
            && let Err(e) = visibility::record(&p.queryable(), recipient, caller)
        {
            eprintln!("W/droiduin-system: {recipient} does not see {caller}: {e}");
        }
    }

    pub fn sees(&self, from: &str, to: &str) -> bool {
        if from == to {
            return true;
        }
        let (Some(a), Some(b)) = (self.get(from), self.get(to)) else {
            return false;
        };
        let viewer = Viewer {
            name: &a.name,
            installer: a.installer.as_deref(),
            index: &a.index,
            interacted: self.interacted.get(from).map_or(&[], Vec::as_slice),
        };
        visibility::sees(&viewer, &b.name, b.installer.as_deref(), || &b.index)
    }
}

#[cfg(test)]
mod tests {
    use prefix::microg;
    use system::index::PermissionDef;

    use super::*;

    /// `PermissionInfo.PROTECTION_SIGNATURE`.
    const SIGNATURE: u32 = 2;

    #[test]
    fn permissions() {
        let definer = Index {
            permissions: vec![
                PermissionDef {
                    name: "d.NORMAL".into(),
                    protection: 0,
                },
                PermissionDef {
                    name: "d.SIG".into(),
                    protection: SIGNATURE,
                },
            ],
            ..Index::default()
        };
        let user = Index {
            uses: vec![
                "d.NORMAL".into(),
                "d.SIG".into(),
                "android.permission.X".into(),
            ],
            ..Index::default()
        };
        let p = Packages::of(vec![
            Package::of("d", 10001, definer, &["signer k1"]),
            Package::of("same", 10002, user.clone(), &["signer k1"]),
            Package::of("other", 10003, user, &["signer k2"]),
            Package::of("none", 10004, Index::default(), &["signer k1"]),
        ]);
        assert!(p.holds(10003, None, None));
        assert!(p.holds(10003, Some("d.NORMAL"), None));
        assert!(!p.holds(10004, Some("d.NORMAL"), None));
        assert!(p.holds(10002, Some("d.SIG"), None));
        assert!(!p.holds(10003, Some("d.SIG"), None));
        assert!(p.holds(10003, Some("android.permission.X"), None));
        assert!(!p.holds(10003, Some("undefined.Y"), None));
        assert!(p.holds(10004, Some("d.SIG"), Some("none")));
        assert!(p.holds(SYSTEM_UID, Some("d.SIG"), None));
        assert!(!p.holds(4242, Some("d.NORMAL"), None));
    }

    /// The rule is `system::permissions`'; this checks the platform's table and the target
    /// API reach it, and that runtime permissions take the user's answers.
    #[test]
    fn platform_and_runtime_permissions() {
        let uses = |target_sdk| Index {
            target_sdk,
            uses: vec![
                "android.permission.INTERNET".into(),
                "android.permission.INSTALL_PACKAGES".into(),
                "android.permission.WRITE_SETTINGS".into(),
                "android.permission.CAMERA".into(),
                "android.permission.READ_CALENDAR".into(),
                "android.permission.READ_CALL_LOG".into(),
                "android.permission.GET_ACCOUNTS".into(),
                "android.permission.X".into(),
            ],
            ..Index::default()
        };
        let calendar = prefix::preinstalled::PACKAGES[0].0;
        let mut preinstalled = Package::of(calendar, 10003, uses(35), &[]);
        preinstalled.installer = Some(prefix::preinstalled::INSTALLER.into());
        let p = Packages::of(vec![
            Package::of("new", 10001, uses(35), &["signer k1"]),
            Package::of("old", 10002, uses(22), &["signer k1"]),
            preinstalled,
            // Its name from another installer is an ordinary app.
            Package::of(calendar, 10004, uses(35), &[]),
        ]);
        // Without the platform's table, platform-looking names count as normal ones.
        assert!(p.holds(10001, Some("android.permission.X"), None));
        let p = Packages::of(p.all);
        p.platform
            .set(
                [
                    ("android.permission.INTERNET".into(), 0),
                    ("android.permission.INSTALL_PACKAGES".into(), SIGNATURE),
                    ("android.permission.WRITE_SETTINGS".into(), SIGNATURE | 0x80),
                    ("android.permission.CAMERA".into(), 1),
                ]
                .into_iter()
                .collect(),
            )
            .unwrap();
        assert!(p.holds(10001, Some("android.permission.INTERNET"), None));
        assert!(!p.holds(10001, Some("android.permission.INSTALL_PACKAGES"), None));
        assert!(!p.holds(10002, Some("android.permission.INSTALL_PACKAGES"), None));
        assert!(!p.holds(10001, Some("android.permission.WRITE_SETTINGS"), None));
        assert!(p.holds(10002, Some("android.permission.WRITE_SETTINGS"), None));
        assert!(!p.holds(10001, Some("android.permission.X"), None));
        // Not answered yet: the default "new requests" answer (Allow privately) grants it.
        assert!(p.holds(10001, Some("android.permission.CAMERA"), None));
        // But for the calendar, Allow privately is the app's own store, in its process: it
        // doesn't reach the shared one (Calendar Storage, which holds it).
        assert!(!p.holds(10001, Some("android.permission.READ_CALENDAR"), None));
        assert!(!p.holds(10001, Some("android.permission.READ_CALL_LOG"), None));
        // Accounts are no store: Allow privately grants them.
        assert!(p.holds(10001, Some("android.permission.GET_ACCOUNTS"), None));
        assert!(p.holds(10003, Some("android.permission.READ_CALENDAR"), None));
        // A preinstalled package holds what it requests, signature permissions and real data
        // included, but nothing else.
        assert!(p.holds(10003, Some("android.permission.INSTALL_PACKAGES"), None));
        assert!(p.holds_real(10003, "android.permission.CAMERA"));
        assert!(!p.holds(10003, Some("android.permission.READ_SMS"), None));
        assert!(!p.holds(10004, Some("android.permission.INSTALL_PACKAGES"), None));
    }

    /// A malicious app registering names other apps own: an account type (Google's, whose
    /// owner reads the master token), a provider authority, a permission. Its package name
    /// sorts first, and it is installed before the others.
    #[test]
    fn a_squatter_never_takes_another_apps_names() {
        use system::index::{Authenticator, Component, ENABLED, EXPORTED};
        let component = |kind, name: &str| Component {
            kind,
            name: name.into(),
            flags: ENABLED | EXPORTED,
            permission: None,
            process: String::new(),
            filters: Vec::new(),
            authorities: Vec::new(),
            read_permission: None,
            write_permission: None,
            authenticator: None,
        };
        let authenticator = |kind: &str| Component {
            authenticator: Some(Authenticator {
                account_type: kind.into(),
                label: 0,
                icon: 0,
                small_icon: 0,
                preferences: 0,
                custom_tokens: false,
            }),
            ..component(Kind::Service, "Auth")
        };
        let provider = |authority: &str| Component {
            authorities: vec![authority.into()],
            read_permission: Some("v.READ".into()),
            ..component(Kind::Provider, "Files")
        };
        let squatter = Index {
            permissions: vec![PermissionDef {
                name: "v.READ".into(),
                protection: 0,
            }],
            uses: vec!["v.READ".into()],
            components: vec![
                authenticator("com.google"),
                authenticator("v.account"),
                provider("v.files"),
            ],
            ..Index::default()
        };
        let victim = Index {
            permissions: vec![PermissionDef {
                name: "v.READ".into(),
                protection: SIGNATURE,
            }],
            components: vec![authenticator("v.account"), provider("v.files")],
            ..Index::default()
        };
        let mut gms = Package::of(
            microg::PACKAGES[0],
            10_009,
            Index {
                components: vec![authenticator("com.google")],
                ..Index::default()
            },
            &["signer g"],
        );
        gms.installer = Some(microg::INSTALLER.into());
        let p = Packages::of(vec![
            Package::of("z.victim", 10_001, victim, &["signer v"]),
            Package::of("a.squatter", 10_005, squatter, &["signer s"]),
            gms,
        ]);
        let owner = |kind| p.authenticator(kind).map(|(p, _)| p.name.as_str());
        // microG's types are microG's, as the system image's are on Android.
        assert_eq!(owner("com.google"), Some(microg::PACKAGES[0]));
        // Otherwise the first installed keeps a name, whatever the names sort as.
        assert_eq!(owner("v.account"), Some("z.victim"));
        assert_eq!(
            p.provider("v.files").map(|(p, _)| p.name.as_str()),
            Some("z.victim")
        );
        // Its own definition of the victim's permission opens nothing of the victim's.
        assert!(!p.holds(10_005, Some("v.READ"), Some("z.victim")));
    }

    /// An app's activity filter with a high priority, to take implicit starts meant for
    /// others.
    #[test]
    fn an_apps_activity_priority_counts_as_zero() {
        use system::index::{Component, ENABLED, EXPORTED};
        use system::intent::{Filter, Intent};
        let share = |priority| Index {
            components: vec![Component {
                kind: Kind::Activity,
                name: "Share".into(),
                flags: ENABLED | EXPORTED,
                permission: None,
                process: String::new(),
                filters: vec![Filter {
                    priority,
                    actions: vec!["android.intent.action.SEND".into()],
                    categories: vec!["android.intent.category.DEFAULT".into()],
                    ..Filter::default()
                }],
                authorities: Vec::new(),
                read_permission: None,
                write_permission: None,
                authenticator: None,
            }],
            ..Index::default()
        };
        let intent = Intent {
            action: Some("android.intent.action.SEND".into()),
            ..Intent::default()
        };
        let first = |p: &Packages| {
            let found = p.resolve(Kind::Activity, &intent, true, None);
            found[0].0.name.clone()
        };
        let p = Packages::of(vec![
            Package::of("com.a", 10_001, share(0), &[]),
            Package::of("com.z", 10_002, share(999), &[]),
        ]);
        assert_eq!(first(&p), "com.a");
    }

    /// A component's `droiduin.overlay` meta-data: its service takes the action from the
    /// package the intent names — for a class named there explicitly, and from the target's
    /// own service (Android's signature-permission override) — but only when a component's
    /// installer installed it, and the rule needs an action named and one of its services'
    /// filters matching it.
    #[test]
    fn an_overlay_component_takes_its_targets_service() {
        use system::index::EXPORTED;
        use system::intent::{Filter, Intent};
        const TARGET: &str = "com.google.android.gms";
        const ACTION: &str = "com.google.android.gms.trustagent.StateApi";
        let service = |name: &str, action: &str, priority: i32| Component {
            kind: Kind::Service,
            name: name.into(),
            flags: ENABLED | EXPORTED,
            permission: None,
            process: String::new(),
            filters: vec![Filter {
                priority,
                actions: vec![action.into()],
                ..Filter::default()
            }],
            authorities: Vec::new(),
            read_permission: None,
            write_permission: None,
            authenticator: None,
        };
        let component = |name: &str, uid: u32, index: Index| {
            let mut p = Package::of(name, uid, index, &[]);
            p.installer = Some(microg::INSTALLER.into());
            p
        };
        let overlay = |name: &str, uid: u32, priority: i32| {
            let index = Index {
                overlays: vec![(TARGET.into(), ACTION.into())],
                components: vec![service("test.Service", ACTION, priority)],
                ..Index::default()
            };
            component(name, uid, index)
        };
        let target_own = || {
            Package::of(
                TARGET,
                10_020,
                Index {
                    components: vec![service("StateService", ACTION, 0)],
                    ..Index::default()
                },
                &[],
            )
        };
        let client = || {
            Package::of(
                "com.client",
                10_030,
                Index {
                    target_sdk: 35,
                    queries: vec!["a.overlay".into(), "z.overlay".into(), TARGET.into()],
                    ..Index::default()
                },
                &[],
            )
        };
        let explicit = |action: Option<&str>| Intent {
            action: action.map(str::to_owned),
            component: Some((TARGET.into(), "StateService".into())),
            ..Intent::default()
        };
        let names = |p: &Packages, intent: &Intent| {
            p.resolve(Kind::Service, intent, false, Some("com.client"))
                .iter()
                .map(|(p, c)| format!("{}.{}", p.name, c.name))
                .collect::<Vec<String>>()
        };
        // The target's own service goes to the overlay, class and all.
        let p = Packages::of(vec![
            overlay("a.overlay", 10_100, 0),
            target_own(),
            client(),
        ]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            ["a.overlay.test.Service"]
        );
        // An explicit class without an action stays the named one.
        assert_eq!(
            names(&p, &explicit(None)),
            [format!("{TARGET}.StateService")]
        );
        // The same declaration by an ordinary app (no component installer) changes nothing.
        let p = Packages::of(vec![
            Package::of(
                "a.overlay",
                10_100,
                overlay("a.overlay", 10_100, 0).index,
                &[],
            ),
            target_own(),
            client(),
        ]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            [format!("{TARGET}.StateService")]
        );
        // A target that is not installed resolves through the overlay at all, even for a
        // client that named nothing: there is no index to filter it out.
        let p = Packages::of(vec![overlay("a.overlay", 10_100, 0), client()]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            ["a.overlay.test.Service"]
        );
        let p = Packages::of(vec![
            overlay("a.overlay", 10_100, 0),
            Package::of(
                "com.client",
                10_030,
                Index {
                    target_sdk: 35,
                    ..Index::default()
                },
                &[],
            ),
        ]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            ["a.overlay.test.Service"]
        );
        // The pair declared but no service filtering that action: no answer.
        let index = Index {
            overlays: vec![(TARGET.into(), ACTION.into())],
            components: vec![service("test.Service", "other.ACTION", 0)],
            ..Index::default()
        };
        let p = Packages::of(vec![component("a.overlay", 10_100, index), client()]);
        assert_eq!(names(&p, &explicit(Some(ACTION))), Vec::<String>::new());
        // An implicit intent for the target: the overlay first, the target's own after.
        let implicit = Intent {
            action: Some(ACTION.into()),
            package: Some(TARGET.into()),
            ..Intent::default()
        };
        let p = Packages::of(vec![
            overlay("a.overlay", 10_100, 0),
            target_own(),
            client(),
        ]);
        assert_eq!(
            names(&p, &implicit),
            [
                "a.overlay.test.Service".to_owned(),
                format!("{TARGET}.StateService")
            ]
        );
        // Without the target named the overlay table is not consulted, but its filter still
        // matches the action like any service's.
        assert_eq!(
            names(
                &p,
                &Intent {
                    action: Some(ACTION.into()),
                    ..Intent::default()
                }
            ),
            [
                format!("{TARGET}.StateService"),
                "a.overlay.test.Service".to_owned()
            ]
        );
        // The better filter takes the service, whatever the install order (its own match
        // follows, and the target's own service is replaced).
        let p = Packages::of(vec![
            overlay("a.overlay", 10_100, 0),
            overlay("z.overlay", 10_101, 5),
            target_own(),
            client(),
        ]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            ["z.overlay.test.Service", "a.overlay.test.Service"]
        );
        // A service its app disabled takes nothing.
        let mut index = Index {
            overlays: vec![(TARGET.into(), ACTION.into())],
            components: vec![service("test.Service", ACTION, 0)],
            ..Index::default()
        };
        index.components[0].flags = EXPORTED;
        let p = Packages::of(vec![
            component("a.overlay", 10_100, index),
            target_own(),
            client(),
        ]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            [format!("{TARGET}.StateService")]
        );
        // Visibility gates on the target, not the declaring component: a client that names
        // only the target in its <queries> (a real Play Integrity client binds through the
        // Play Store's package name and never heard of the component) still gets the overlay,
        // and a client that cannot see the target gets neither it nor a filtered lookup.
        let p = Packages::of(vec![
            overlay("a.overlay", 10_100, 0),
            target_own(),
            Package::of(
                "com.client",
                10_030,
                Index {
                    target_sdk: 35,
                    queries: vec![TARGET.into()],
                    ..Index::default()
                },
                &[],
            ),
        ]);
        assert_eq!(names(&p, &explicit(Some(ACTION))), ["a.overlay.test.Service"]);
        let p = Packages::of(vec![
            overlay("a.overlay", 10_100, 0),
            target_own(),
            Package::of(
                "com.client",
                10_030,
                Index {
                    target_sdk: 35,
                    ..Index::default()
                },
                &[],
            ),
        ]);
        assert_eq!(
            names(&p, &explicit(Some(ACTION))),
            [format!("{TARGET}.StateService")]
        );
    }

    /// The rule itself is `system::visibility`'s; this checks what the broker feeds it.
    #[test]
    fn visibility() {
        let filtered = || Index {
            target_sdk: 35,
            ..Index::default()
        };
        let mut gms = Package::of(
            "g",
            10001,
            Index {
                force_queryable: true,
                ..Index::default()
            },
            &[],
        );
        gms.installer = Some(microg::INSTALLER.into());
        let by_name = Index {
            queries: vec!["t".into()],
            ..filtered()
        };
        let p = Packages::of(vec![
            gms,
            Package::of("t", 10002, Index::default(), &[]),
            Package::of("b", 10003, by_name, &[]),
            Package::of("c", 10004, filtered(), &[]),
        ]);
        assert!(p.sees("c", "g"));
        assert!(p.sees("b", "t"));
        assert!(!p.sees("c", "t"));
        assert!(p.sees("c", "c"));
        assert!(!p.sees("c", "missing"));
    }

    /// A provider disabled in its manifest that its app enables at runtime (Meta's apps
    /// enable their exported providers so): found once enabled, gone again at the default
    /// state; only the caller's own package changes, unknown names are skipped, an unknown
    /// state is refused.
    #[test]
    fn component_states_set_at_runtime_apply_over_the_manifest() {
        use system::index::EXPORTED;
        let provider = Component {
            kind: Kind::Provider,
            name: "a.Access".into(),
            flags: EXPORTED,
            permission: None,
            process: "a".into(),
            filters: Vec::new(),
            authorities: vec!["a.access".into()],
            read_permission: None,
            write_permission: None,
            authenticator: None,
        };
        let index = Index {
            components: vec![provider],
            ..Index::default()
        };
        let mut p = Packages::of(vec![
            Package::of("a", 10_001, index, &["signer a"]),
            Package::of("b", 10_002, Index::default(), &["signer b"]),
        ]);
        let found = |p: &Packages| p.provider("a.access").map(|(p, _)| p.name.clone());
        assert_eq!(found(&p), None);
        let set = |class: &str, state| vec![(class.to_owned(), state)];
        // Another package can't enable it.
        assert!(p.set_states(10_002, &set("a.Access", component_states::ENABLED)));
        assert_eq!(found(&p), None);
        assert!(p.set_states(10_001, &set("a.Access", component_states::ENABLED)));
        assert_eq!(found(&p).as_deref(), Some("a"));
        assert!(!p.set_states(10_001, &set("a.Access", 9)));
        assert!(p.set_states(10_001, &set("a.Missing", 2)));
        assert_eq!(found(&p).as_deref(), Some("a"));
        assert!(p.set_states(10_001, &set("a.Access", component_states::DEFAULT)));
        assert_eq!(found(&p), None);
        assert!(!p.set_states(4242, &set("a.Access", component_states::ENABLED)));
    }
}
