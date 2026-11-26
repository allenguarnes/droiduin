//! The installed packages as the activity manager sees them: `packages.list` (names and
//! uids) and each package's component index and signers (`system::index`, written at
//! install), read on first use and again whenever `packages.list` changes (every install
//! and uninstall rewrites it), so the broker never watches files or polls.
//!
//! Also the permission model: whether a uid holds a permission, and whether one package
//! sees another (Android 11 package visibility).

use std::{
    collections::HashMap,
    fs,
    path::{Path, PathBuf},
    time::SystemTime,
};

use prefix::{Prefix, packages};
use system::{
    index::{Component, Index, Kind},
    intent::{Filter, Intent},
};

/// `PermissionInfo.PROTECTION_MASK_BASE` and its values.
const PROTECTION_MASK_BASE: u32 = 0xf;
const PROTECTION_DANGEROUS: u32 = 1;
const PROTECTION_SIGNATURE: u32 = 2;
const PROTECTION_SIGNATURE_OR_SYSTEM: u32 = 3;
/// `Process.SYSTEM_UID`: the broker's own calls.
pub(crate) const SYSTEM_UID: u32 = 1000;
const QUERY_ALL_PACKAGES: &str = "android.permission.QUERY_ALL_PACKAGES";

pub(crate) struct Package {
    pub name: String,
    pub uid: u32,
    pub installer: Option<String>,
    pub index: Index,
    /// The `signer` lines of `signatures`: equal sets mean the same signing key.
    signers: Vec<String>,
}

pub(crate) struct Packages {
    prefix: Option<Prefix>,
    list: PathBuf,
    stamp: Option<SystemTime>,
    all: Vec<Package>,
    by_name: HashMap<String, usize>,
}

impl Packages {
    pub fn new(prefix: Option<Prefix>) -> Packages {
        let list = prefix
            .as_ref()
            .map(Prefix::packages_list)
            .unwrap_or_default();
        Packages {
            prefix,
            list,
            stamp: None,
            all: Vec::new(),
            by_name: HashMap::new(),
        }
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
            self.by_name.insert(p.name.clone(), self.all.len());
            self.all.push(Package {
                index: Index::read(&dir),
                signers: signers(&dir),
                installer: p.installer,
                uid,
                name: p.name,
            });
        }
    }

    pub fn get(&self, name: &str) -> Option<&Package> {
        self.by_name.get(name).map(|&i| &self.all[i])
    }

    pub fn by_uid(&self, uid: u32) -> Option<&Package> {
        self.all.iter().find(|p| p.uid == uid)
    }

    /// The enabled account authenticator service for account type `kind`, and its package
    /// (the first installed, as Android keeps the first registration of a type).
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

    /// Every enabled authenticator, by package install order.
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
        !a.signers.is_empty() && a.signers == b.signers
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
    pub fn resolve(
        &self,
        kind: Kind,
        intent: &Intent,
        default_only: bool,
        sees: Option<&str>,
    ) -> Vec<(&Package, &Component)> {
        if let Some((package, class)) = &intent.component {
            return self
                .get(package)
                .and_then(|p| Some((p, p.index.component(kind, class)?)))
                .filter(|(_, c)| c.enabled())
                .into_iter()
                .collect();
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
                let best = c
                    .filters
                    .iter()
                    .filter(|f| f.matches(intent, default_only))
                    .map(|f| f.priority)
                    .max();
                if let Some(priority) = best {
                    found.push((priority, p, c));
                }
            }
        }
        // Stable: equal priorities keep install order.
        found.sort_by_key(|(priority, ..)| std::cmp::Reverse(*priority));
        found.into_iter().map(|(_, p, c)| (p, c)).collect()
    }

    /// Whether `uid` holds `permission` (none needed: yes). The system and a package's own
    /// uid hold everything of theirs; otherwise the package must request it, and a
    /// signature permission also needs the definer's signers. Permissions no package
    /// defines are the platform's: held when requested.
    pub fn holds(&self, uid: u32, permission: Option<&str>, owner: Option<&str>) -> bool {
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
        let defined = self.all.iter().find_map(|p| {
            let d = p.index.permissions.iter().find(|d| d.name == permission)?;
            Some((p, d.protection))
        });
        match defined {
            None => permission.starts_with("android."),
            Some((definer, protection)) => match protection & PROTECTION_MASK_BASE {
                PROTECTION_SIGNATURE | PROTECTION_SIGNATURE_OR_SYSTEM => {
                    !definer.signers.is_empty() && definer.signers == caller.signers
                }
                // ponytail: app-defined dangerous permissions are held once requested: there is
                // no runtime grant for them yet.
                PROTECTION_DANGEROUS => true,
                _ => true,
            },
        }
    }

    /// Whether package `from` sees package `to` (Android 11 package visibility): itself;
    /// `QUERY_ALL_PACKAGES`; its `<queries>` packages, intents and provider authorities;
    /// and the packages it installed or that installed it.
    pub fn sees(&self, from: &str, to: &str) -> bool {
        if from == to {
            return true;
        }
        let (Some(a), Some(b)) = (self.get(from), self.get(to)) else {
            return false;
        };
        let q = &a.index;
        q.uses.iter().any(|u| u == QUERY_ALL_PACKAGES)
            || q.queries.iter().any(|p| p == to)
            || b.installer.as_deref() == Some(from)
            || a.installer.as_deref() == Some(to)
            || b.index.components.iter().any(|c| {
                c.authorities
                    .iter()
                    .any(|auth| q.query_authorities.contains(auth))
                    || c.filters
                        .iter()
                        .any(|f| q.query_intents.iter().any(|qi| meets(qi, f)))
            })
    }
}

/// Whether a `<queries><intent>` (written as a filter) names something `filter` takes: an
/// intent built from its first action, categories and data.
fn meets(query: &Filter, filter: &Filter) -> bool {
    let data = query
        .schemes
        .first()
        .map(|s| format!("{s}:{}", query.hosts.first().map_or("", |h| h.0.as_str())));
    let intent = Intent {
        action: query.actions.first().cloned(),
        data,
        mime: query.types.first().cloned(),
        categories: query.categories.clone(),
        ..Intent::default()
    };
    filter.matches(&intent, false)
}

/// `dir/signatures`' signer lines, sorted.
fn signers(dir: &Path) -> Vec<String> {
    let mut out: Vec<String> = fs::read_to_string(dir.join("signatures"))
        .unwrap_or_default()
        .lines()
        .filter(|l| l.starts_with("signer "))
        .map(str::to_owned)
        .collect();
    out.sort();
    out
}

#[cfg(test)]
mod tests {
    use system::index::{ENABLED, EXPORTED, PermissionDef};

    use super::*;

    fn package(name: &str, uid: u32, index: Index, signers: &[&str]) -> Package {
        Package {
            name: name.into(),
            uid,
            installer: None,
            index,
            signers: signers.iter().map(|s| s.to_string()).collect(),
        }
    }

    fn packages(all: Vec<Package>) -> Packages {
        let mut p = Packages::new(None);
        for (i, pkg) in all.iter().enumerate() {
            p.by_name.insert(pkg.name.clone(), i);
        }
        p.all = all;
        p
    }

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
                    protection: PROTECTION_SIGNATURE,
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
        let p = packages(vec![
            package("d", 10001, definer, &["signer k1"]),
            package("same", 10002, user.clone(), &["signer k1"]),
            package("other", 10003, user, &["signer k2"]),
            package("none", 10004, Index::default(), &["signer k1"]),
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

    #[test]
    fn visibility() {
        let target = Index {
            components: vec![Component {
                kind: Kind::Service,
                name: "t.S".into(),
                flags: ENABLED | EXPORTED,
                permission: None,
                process: "t".into(),
                filters: vec![Filter {
                    actions: vec!["t.ACTION".into()],
                    ..Filter::default()
                }],
                authorities: Vec::new(),
                read_permission: None,
                write_permission: None,
                authenticator: None,
            }],
            ..Index::default()
        };
        let by_intent = Index {
            query_intents: vec![Filter {
                actions: vec!["t.ACTION".into()],
                ..Filter::default()
            }],
            ..Index::default()
        };
        let by_name = Index {
            queries: vec!["t".into()],
            ..Index::default()
        };
        let p = packages(vec![
            package("t", 10001, target, &[]),
            package("a", 10002, by_intent, &[]),
            package("b", 10003, by_name, &[]),
            package("c", 10004, Index::default(), &[]),
        ]);
        assert!(p.sees("a", "t"));
        assert!(p.sees("b", "t"));
        assert!(!p.sees("c", "t"));
        assert!(p.sees("c", "c"));
        assert!(!p.sees("t", "a"));
    }
}
