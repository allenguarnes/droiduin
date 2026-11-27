//! How the Apps page lists packages: which ones ([`Filter`]: all, apps, add-ons or
//! components), in what order ([`Sort`]: name, package name, or most recently used first) and
//! how ([`View`]: a list or a grid of cards). The choices are the hub's own settings, kept in
//! the settings store's `droiduin` table (`hub_apps_filter`, `hub_apps_sort`,
//! `hub_apps_view`), which apps don't read.
//!
//! An app was last used when its last run ended (its exit record, `prefix::last_exit`) or
//! wrote its log, whichever is later; a running app counts as used now.

use std::{path::Path, time::SystemTime};

use settings::{Namespace, Store};

/// A choice stored under `KEY` as one of `KEYS`; the first is the default.
pub trait Choice: Copy + PartialEq + 'static {
    const KEY: &'static str;
    const ALL: &'static [Self];
    /// The stored value.
    fn key(self) -> &'static str;
    /// What the page calls it.
    fn label(self) -> &'static str;

    fn read(store: &Store) -> Self {
        let stored = store.get(Namespace::Droiduin, Self::KEY);
        Self::ALL
            .iter()
            .copied()
            .find(|c| Some(c.key()) == stored)
            .unwrap_or(Self::ALL[0])
    }

    /// Stores `self`; the default removes the key.
    fn write(self, store: &mut Store) {
        match self == Self::ALL[0] {
            true => _ = store.remove(Namespace::Droiduin, Self::KEY),
            false => store.set(Namespace::Droiduin, Self::KEY, self.key()),
        }
    }

    fn index(self) -> usize {
        Self::ALL.iter().position(|c| *c == self).unwrap_or(0)
    }
}

/// Which packages the list shows.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Filter {
    All,
    /// Packages with a launcher activity.
    Apps,
    /// Add-ons (no launcher activity) not installed by a component.
    AddOns,
    /// Packages a Components entry installed.
    Components,
}

impl Choice for Filter {
    const KEY: &'static str = "hub_apps_filter";
    const ALL: &'static [Filter] = &[
        Filter::All,
        Filter::Apps,
        Filter::AddOns,
        Filter::Components,
    ];

    fn key(self) -> &'static str {
        match self {
            Filter::All => "all",
            Filter::Apps => "apps",
            Filter::AddOns => "add-ons",
            Filter::Components => "components",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Filter::All => "All",
            Filter::Apps => "Apps",
            Filter::AddOns => "Add-ons",
            Filter::Components => "Components",
        }
    }
}

impl Filter {
    /// Whether a package is shown: `app` when it has a launcher activity, `component` when a
    /// Components entry installed it (which puts it under Components only).
    pub fn shows(self, app: bool, component: bool) -> bool {
        match self {
            Filter::All => true,
            Filter::Apps => app && !component,
            Filter::AddOns => !app && !component,
            Filter::Components => component,
        }
    }
}

/// The list's order.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Sort {
    Name,
    Package,
    /// Most recently used first; never used last, by name.
    Recent,
}

impl Choice for Sort {
    const KEY: &'static str = "hub_apps_sort";
    const ALL: &'static [Sort] = &[Sort::Name, Sort::Package, Sort::Recent];

    fn key(self) -> &'static str {
        match self {
            Sort::Name => "name",
            Sort::Package => "package",
            Sort::Recent => "recent",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Sort::Name => "Name",
            Sort::Package => "Package name",
            Sort::Recent => "Recently used",
        }
    }
}

/// One listed package, as [`Sort::order`] compares it.
pub struct Entry<'a> {
    pub label: &'a str,
    pub package: &'a str,
    pub last_used: Option<SystemTime>,
}

impl Sort {
    /// Sorts `entries` (ties by package name, so the order is stable).
    pub fn order(self, entries: &mut [Entry]) {
        let name = |e: &Entry| e.label.to_lowercase();
        match self {
            Sort::Name => entries.sort_by_cached_key(|e| (name(e), e.package.to_owned())),
            Sort::Package => entries.sort_by(|a, b| a.package.cmp(b.package)),
            Sort::Recent => entries.sort_by_cached_key(|e| {
                (
                    std::cmp::Reverse(e.last_used),
                    name(e),
                    e.package.to_owned(),
                )
            }),
        }
    }
}

/// How the list is drawn.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum View {
    List,
    Grid,
}

impl Choice for View {
    const KEY: &'static str = "hub_apps_view";
    const ALL: &'static [View] = &[View::List, View::Grid];

    fn key(self) -> &'static str {
        match self {
            View::List => "list",
            View::Grid => "grid",
        }
    }

    fn label(self) -> &'static str {
        match self {
            View::List => "List",
            View::Grid => "Grid",
        }
    }
}

/// When `package` was last used (see the module docs): `None` if never.
pub fn last_used(prefix: &prefix::Prefix, package: &str, running: bool) -> Option<SystemTime> {
    if running {
        return Some(SystemTime::now());
    }
    let modified = |p: &Path| std::fs::metadata(p).and_then(|m| m.modified()).ok();
    modified(&prefix.last_exit(package)).max(modified(&prefix.log_file(package)))
}

#[cfg(test)]
mod tests {
    use std::time::Duration;

    use super::*;

    #[test]
    fn choices_round_trip_through_the_store_and_default_to_the_first() {
        let mut store = Store::default();
        assert_eq!(Filter::read(&store), Filter::All);
        assert_eq!(Sort::read(&store), Sort::Name);
        assert_eq!(View::read(&store), View::List);
        Filter::Components.write(&mut store);
        Sort::Recent.write(&mut store);
        View::Grid.write(&mut store);
        assert_eq!(
            store.get(Namespace::Droiduin, "hub_apps_sort"),
            Some("recent")
        );
        assert_eq!(
            (Filter::read(&store), Sort::read(&store), View::read(&store)),
            (Filter::Components, Sort::Recent, View::Grid)
        );
        View::List.write(&mut store);
        assert_eq!(store.get(Namespace::Droiduin, "hub_apps_view"), None);
        store.set(Namespace::Droiduin, "hub_apps_filter", "nonsense");
        assert_eq!(Filter::read(&store), Filter::All);
    }

    #[test]
    fn filters_put_component_packages_under_components_only() {
        let cases = [
            // (app, component): All, Apps, AddOns, Components
            ((true, false), [true, true, false, false]),
            ((false, false), [true, false, true, false]),
            ((false, true), [true, false, false, true]),
            ((true, true), [true, false, false, true]),
        ];
        for ((app, component), want) in cases {
            for (filter, want) in Filter::ALL.iter().zip(want) {
                assert_eq!(
                    filter.shows(app, component),
                    want,
                    "{filter:?} {app} {component}"
                );
            }
        }
    }

    #[test]
    fn sorts_by_name_package_or_most_recent_use() {
        let t = |s| Some(SystemTime::UNIX_EPOCH + Duration::from_secs(s));
        let entries = || {
            vec![
                Entry {
                    label: "notes",
                    package: "org.b.notes",
                    last_used: t(10),
                },
                Entry {
                    label: "Atlas",
                    package: "zz.atlas",
                    last_used: None,
                },
                Entry {
                    label: "Calc",
                    package: "org.a.calc",
                    last_used: t(30),
                },
                Entry {
                    label: "Calc",
                    package: "net.calc",
                    last_used: None,
                },
            ]
        };
        let order = |sort: Sort| {
            let mut e = entries();
            sort.order(&mut e);
            e.iter().map(|e| e.package).collect::<Vec<_>>()
        };
        assert_eq!(
            order(Sort::Name),
            ["zz.atlas", "net.calc", "org.a.calc", "org.b.notes"]
        );
        assert_eq!(
            order(Sort::Package),
            ["net.calc", "org.a.calc", "org.b.notes", "zz.atlas"]
        );
        assert_eq!(
            order(Sort::Recent),
            ["org.a.calc", "org.b.notes", "zz.atlas", "net.calc"]
        );
    }
}
