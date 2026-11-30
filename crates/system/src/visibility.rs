//! Package visibility (Android 11+): whether one installed package sees another, from their
//! component indexes (`crate::index`). The one rule both sides apply: the broker's activity
//! manager (binding, providers, intent resolution) and the launcher (PackageManager's
//! answers, the packages the sandbox binds in).
//!
//! An app sees itself, and everything when it targets API 29 or lower (visibility applies
//! from API 30 on; an index without a target, version 1, counts as filtered) or requests
//! `QUERY_ALL_PACKAGES`. Otherwise it sees the packages its `<queries>` names, those with a
//! component matching one of its `<queries><intent>`s or a provider with one of its
//! `<queries><provider>` authorities, those it installed and the one that installed it
//! (the installer in `packages.list`), the force-queryable system packages, and the packages
//! that interacted with it: started or bound one of its services, used one of its providers,
//! or started one of its activities (AOSP `AppsFilterImpl.grantImplicitAccess`, from the
//! activity manager's calls). The broker records those in the prefix's `queryable` file
//! ([`interacted`], [`record`]), one `<recipient>\t<visible>` line each, and starts it anew
//! when it starts, as a reboot forgets Android's.
//!
//! Force-queryable follows AOSP `AppsFilterImpl.addPackageInternal`: a system package whose
//! manifest says `<application android:forceQueryable="true">` is visible to every app (as
//! Google Play services and the Play Store are on a phone). Droiduin's system packages are the
//! ones the hub's Components page installs (installer [`microg::INSTALLER`], which `droiduin
//! install` takes only for microG's packages signed with its pinned certificate) and the
//! preinstalled ones (`prefix::preinstalled`, Calendar and Contacts Storage); an app's own
//! `forceQueryable` counts for nothing, as on Android.
//!
//! Spec: <https://developer.android.com/training/package-visibility>; AOSP
//! `AppsFilterImpl.shouldFilterApplication` and `AppsFilterUtils.canQueryViaComponents`. Not
//! here: interactions the activity manager doesn't see (an input method's client, URI grants).

use std::{
    borrow::Borrow,
    fs,
    io::{self, Write as _},
    path::Path,
};

use prefix::{microg, preinstalled};

use crate::{
    index::Index,
    intent::{Filter, Intent},
};

const QUERY_ALL_PACKAGES: &str = "android.permission.QUERY_ALL_PACKAGES";
/// The first API level whose apps see only some packages (Android 11, `R`).
const FILTERED_FROM_SDK: u32 = 30;

/// The package that looks.
pub struct Viewer<'a> {
    pub name: &'a str,
    /// Who installed it (`packages.list`).
    pub installer: Option<&'a str>,
    pub index: &'a Index,
    /// The packages that interacted with it ([`interacted`]).
    pub interacted: &'a [String],
}

/// The packages that interacted with `recipient`, from the `queryable` file at `path`.
pub fn interacted(path: &Path, recipient: &str) -> Vec<String> {
    let text = fs::read_to_string(path).unwrap_or_default();
    text.lines()
        .filter_map(|l| l.split_once('\t'))
        .filter(|(r, _)| *r == recipient)
        .map(|(_, v)| v.to_owned())
        .collect()
}

/// Records in the `queryable` file at `path` that `visible` interacted with `recipient`.
pub fn record(path: &Path, recipient: &str, visible: &str) -> io::Result<()> {
    fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(path)?
        .write_all(format!("{recipient}\t{visible}\n").as_bytes())
}

/// Whether `from` sees package `to`, installed by `installer`, whose index `index` gives
/// (asked for only when the rule needs it: reading one costs a file).
pub fn sees<I: Borrow<Index>>(
    from: &Viewer,
    to: &str,
    installer: Option<&str>,
    index: impl FnOnce() -> I,
) -> bool {
    let q = from.index;
    if from.name == to
        || (q.target_sdk != 0 && q.target_sdk < FILTERED_FROM_SDK)
        || q.uses.iter().any(|u| u == QUERY_ALL_PACKAGES)
        || q.queries.iter().any(|p| p == to)
        || from.interacted.iter().any(|p| p == to)
        || installer == Some(from.name)
        || from.installer == Some(to)
    {
        return true;
    }
    let system = installer == Some(microg::INSTALLER) || preinstalled::is(to, installer);
    if !system && q.query_authorities.is_empty() && q.query_intents.is_empty() {
        return false;
    }
    let index = index();
    let index = index.borrow();
    (system && index.force_queryable)
        || index.components.iter().any(|c| {
            c.authorities
                .iter()
                .any(|a| q.query_authorities.contains(a))
                || c.filters
                    .iter()
                    .any(|f| q.query_intents.iter().any(|qi| meets(qi, f)))
        })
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::index::{Component, ENABLED, EXPORTED, Kind};

    const APP: &str = "com.example.app";

    fn viewer(index: &Index) -> Viewer<'_> {
        Viewer {
            name: APP,
            installer: None,
            index,
            interacted: &[],
        }
    }

    /// An index targeting API 35.
    fn filtered() -> Index {
        Index {
            target_sdk: 35,
            ..Index::default()
        }
    }

    fn never() -> Index {
        panic!("the index was not needed")
    }

    #[test]
    fn force_queryable_system_packages_are_seen_by_every_app() {
        let me = filtered();
        let gms = Index {
            force_queryable: true,
            ..Index::default()
        };
        let system = Some(microg::INSTALLER);
        assert!(sees(&viewer(&me), "com.google.android.gms", system, || {
            &gms
        }));
        // A component whose manifest doesn't ask for it is not.
        assert!(!sees(
            &viewer(&me),
            "com.google.android.gms",
            system,
            Index::default
        ));
        // Nor is an ordinary app that says it is force-queryable.
        for installer in [None, Some("com.example.store")] {
            assert!(!sees(&viewer(&me), "com.example.other", installer, || &gms));
        }
        // Preinstalled Calendar Storage is; under its name from another installer, it is not.
        let calendar = preinstalled::PACKAGES[0].0;
        let preinstalled = Some(preinstalled::INSTALLER);
        assert!(sees(&viewer(&me), calendar, preinstalled, || &gms));
        assert!(!sees(&viewer(&me), calendar, None, || &gms));
        assert!(!sees(
            &viewer(&me),
            "com.example.other",
            preinstalled,
            || &gms
        ));
    }

    #[test]
    fn apps_targeting_api_29_or_lower_see_everything() {
        let old = Index {
            target_sdk: 29,
            ..Index::default()
        };
        assert!(sees(&viewer(&old), "com.example.other", None, never));
        // An index without a target (version 1) is filtered.
        assert!(!sees(
            &viewer(&Index::default()),
            "com.example.other",
            None,
            never
        ));
        let all = Index {
            uses: vec![QUERY_ALL_PACKAGES.into()],
            ..filtered()
        };
        assert!(sees(&viewer(&all), "com.example.other", None, never));
    }

    #[test]
    fn queried_installed_and_installer_packages_are_seen() {
        let me = Index {
            queries: vec!["com.example.queried".into()],
            ..filtered()
        };
        let mut v = viewer(&me);
        v.installer = Some("com.example.store");
        assert!(sees(&v, APP, None, never));
        assert!(sees(&v, "com.example.queried", None, never));
        assert!(sees(&v, "com.example.installed", Some(APP), never));
        assert!(sees(&v, "com.example.store", None, never));
        assert!(!sees(
            &v,
            "com.example.unrelated",
            Some("com.example.store"),
            never
        ));
        // A package that bound or started one of its components.
        let caller = ["com.example.caller".to_owned()];
        v.interacted = &caller;
        assert!(sees(&v, "com.example.caller", None, never));
        assert!(!sees(&v, "com.example.unrelated", None, never));
    }

    #[test]
    fn interactions_are_recorded_per_recipient() {
        let dir = std::env::temp_dir().join(format!("droiduin-queryable-{}", std::process::id()));
        let _ = fs::remove_file(&dir);
        record(&dir, "a", "b").unwrap();
        record(&dir, "c", "d").unwrap();
        record(&dir, "a", "e").unwrap();
        assert_eq!(interacted(&dir, "a"), ["b", "e"]);
        assert!(interacted(&dir, "b").is_empty());
        fs::remove_file(&dir).unwrap();
    }

    #[test]
    fn queried_intents_and_authorities_see_matching_components() {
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
                authorities: vec!["t.files".into()],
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
            ..filtered()
        };
        let by_authority = Index {
            query_authorities: vec!["t.files".into()],
            ..filtered()
        };
        let other = Index {
            query_intents: vec![Filter {
                actions: vec!["t.OTHER".into()],
                ..Filter::default()
            }],
            ..filtered()
        };
        assert!(sees(&viewer(&by_intent), "t", None, || &target));
        assert!(sees(&viewer(&by_authority), "t", None, || &target));
        assert!(!sees(&viewer(&other), "t", None, || &target));
    }
}
