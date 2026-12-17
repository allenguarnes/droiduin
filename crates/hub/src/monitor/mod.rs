//! The Monitor page: what Droiduin's apps use now. A row per installed app and one for
//! Droiduin's own processes ("Droiduin system"), with CPU (percent of all CPUs), memory
//! (PSS), threads, uptime and storage, totals, and sorting by any column. A row opens to its
//! processes (main, `:<name>` and isolated ones, and the launcher's helpers; see `sampler`),
//! a CPU and a memory graph of the last [`HISTORY`] samples, its storage (`storage`) and its
//! actions: Open in Apps, Clear cache and Force stop (`droiduin stop`, after the same
//! confirmation as the app's page). The list shows every installed app or only the running
//! ones ([`Rows`], remembered as the hub's `hub_monitor_rows` setting, as the Apps page
//! remembers its choices); the totals always cover all of them.
//!
//! Sampling costs only while the page is looked at: every [`INTERVAL`] while it shows and
//! the hub's window is active, on the background executor; nothing runs otherwise. The
//! graphs' history goes when the page is left. Storage is measured (walking the apps' dirs,
//! off the UI thread) when the page opens and the last measure is older than
//! [`STORAGE_FRESH`], and again for an app whose cache was cleared.

mod procfs;
mod sampler;
mod storage;
mod view;

pub use sampler::runs_unsandboxed;

use std::{
    collections::{HashMap, HashSet, VecDeque},
    io::{BufRead as _, BufReader},
    process::{Command, Stdio},
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

use gpui::{
    AppContext as _, Context, Entity, EventEmitter, IntoElement, Render, SharedString,
    Subscription, Task, Window,
};
use gpui_component::{WindowExt as _, button::ButtonVariant};
use prefix::{
    Prefix,
    packages::{self, Package},
};

use self::{
    sampler::{Group, Key, Sampler},
    storage::Storage,
};
use crate::{app_list::Choice, paths, prefs::Prefs};

/// How often the page samples while it is looked at.
const INTERVAL: Duration = Duration::from_secs(1);
/// How many samples the graphs keep.
const HISTORY: usize = 60;
/// How old a storage measure may be when the page opens again.
const STORAGE_FRESH: Duration = Duration::from_secs(60);

/// Asks for `package`'s page under Apps.
pub struct OpenApp(pub String);

impl EventEmitter<OpenApp> for MonitorPage {}

/// What the rows are sorted by.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Column {
    Name,
    Cpu,
    Memory,
    Threads,
    Uptime,
    Storage,
}

/// Which apps the list shows (Droiduin's own row always shows).
#[derive(Debug, Clone, Copy, PartialEq)]
enum Rows {
    All,
    Running,
}

impl Choice for Rows {
    const KEY: &'static str = "hub_monitor_rows";
    const ALL: &'static [Rows] = &[Rows::All, Rows::Running];

    fn key(self) -> &'static str {
        match self {
            Rows::All => "all",
            Rows::Running => "running",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Rows::All => "All",
            Rows::Running => "Running",
        }
    }
}

/// A CPU and memory sample, for the graphs.
#[derive(Clone, Copy)]
struct Point {
    cpu: f32,
    memory: u64,
}

/// The last outcome of an action, shown under the totals.
struct Notice {
    text: SharedString,
    failed: bool,
}

pub struct MonitorPage {
    prefix: Prefix,
    prefs: Entity<Prefs>,
    packages: Vec<Package>,
    sampler: Arc<Mutex<Sampler>>,
    /// The last sample, and each row's history.
    groups: Vec<Group>,
    history: HashMap<Key, VecDeque<Point>>,
    storage: HashMap<String, Storage>,
    storage_at: Option<Instant>,
    measuring: bool,
    expanded: HashSet<Key>,
    /// The column and whether it is sorted high to low.
    sort: (Column, bool),
    /// Packages being stopped.
    stopping: HashSet<String>,
    notice: Option<Notice>,
    shown: bool,
    active: bool,
    sampling: Option<Task<()>>,
    _activation: Subscription,
}

impl MonitorPage {
    pub fn new(
        prefix: Prefix,
        prefs: Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> MonitorPage {
        cx.observe(&prefs, |_, _, cx| cx.notify()).detach();
        MonitorPage {
            sampler: Arc::new(Mutex::new(Sampler::new(&prefix))),
            prefix,
            prefs,
            packages: Vec::new(),
            groups: Vec::new(),
            history: HashMap::new(),
            storage: HashMap::new(),
            storage_at: None,
            measuring: false,
            expanded: HashSet::new(),
            sort: (Column::Cpu, true),
            stopping: HashSet::new(),
            notice: None,
            shown: false,
            active: true,
            sampling: None,
            _activation: cx.observe_window_activation(window, |page, window, cx| {
                page.active = window.is_window_active();
                page.update_sampling(cx);
            }),
        }
    }

    /// Whether the page is the one showing: it samples only then.
    pub fn set_shown(&mut self, shown: bool, cx: &mut Context<Self>) {
        if self.shown != shown {
            self.shown = shown;
            if !shown {
                // The history is kept only while the page is open.
                self.history.clear();
                self.groups.clear();
                self.sampler.lock().unwrap().reset();
            }
            self.update_sampling(cx);
        }
    }

    /// Starts sampling when the page is shown in the active window, stops it otherwise.
    fn update_sampling(&mut self, cx: &mut Context<Self>) {
        let want = self.shown && self.active;
        if want == self.sampling.is_some() {
            return;
        }
        if !want {
            eprintln!("hub: monitor paused");
            self.sampling = None;
            return;
        }
        eprintln!("hub: monitor sampling");
        self.packages = packages::read(&self.prefix.packages_list()).unwrap_or_else(|e| {
            eprintln!("hub: {e}");
            Vec::new()
        });
        if self.storage_at.is_none_or(|t| t.elapsed() > STORAGE_FRESH) {
            let names = self.packages.iter().map(|p| p.name.clone()).collect();
            self.measure_storage(names, cx);
        }
        let (sampler, prefix) = (self.sampler.clone(), self.prefix.clone());
        let names: Vec<String> = self.packages.iter().map(|p| p.name.clone()).collect();
        let clock = Instant::now();
        self.sampling = Some(cx.spawn(async move |this, cx| {
            loop {
                let (sampler, prefix, names) = (sampler.clone(), prefix.clone(), names.clone());
                let groups = cx
                    .background_spawn(async move {
                        let now = clock.elapsed().as_secs_f64();
                        sampler.lock().unwrap().sample(&prefix, &names, now)
                    })
                    .await;
                if this.update(cx, |p, cx| p.take(groups, cx)).is_err() {
                    break;
                }
                cx.background_executor().timer(INTERVAL).await;
            }
        }));
    }

    /// Takes a sample.
    fn take(&mut self, groups: Vec<Group>, cx: &mut Context<Self>) {
        self.history
            .retain(|k, _| groups.iter().any(|g| &g.key == k));
        for g in &groups {
            let points = self.history.entry(g.key.clone()).or_default();
            if points.len() == HISTORY {
                points.pop_front();
            }
            points.push_back(Point {
                cpu: g.cpu,
                memory: g.memory,
            });
        }
        // Logged when it changes, for tests.
        let running = |gs: &[Group]| {
            gs.iter()
                .filter_map(|g| match &g.key {
                    Key::App(p) => Some(p.clone()),
                    Key::System => None,
                })
                .collect::<Vec<_>>()
        };
        let now = running(&groups);
        if now != running(&self.groups) {
            for g in groups.iter().filter(|g| matches!(g.key, Key::App(_))) {
                if let Key::App(p) = &g.key {
                    eprintln!(
                        "hub: monitor: {p} runs, {} processes, {} bytes",
                        g.processes.len(),
                        g.memory
                    );
                }
            }
            eprintln!("hub: monitor: {} apps running", now.len());
        }
        self.groups = groups;
        cx.notify();
    }

    /// Measures the storage of `packages` in the background.
    fn measure_storage(&mut self, packages: Vec<String>, cx: &mut Context<Self>) {
        if self.measuring {
            return;
        }
        self.measuring = true;
        let prefix = self.prefix.clone();
        cx.spawn(async move |this, cx| {
            let measured: Vec<(String, Storage)> = cx
                .background_spawn(async move {
                    packages
                        .into_iter()
                        .map(|p| {
                            let s = storage::measure(&prefix, &p);
                            (p, s)
                        })
                        .collect()
                })
                .await;
            _ = this.update(cx, |p, cx| {
                p.measuring = false;
                p.storage_at = Some(Instant::now());
                p.storage.extend(measured);
                cx.notify();
            });
        })
        .detach();
    }

    fn toggle(&mut self, key: Key, cx: &mut Context<Self>) {
        if !self.expanded.remove(&key) {
            self.expanded.insert(key);
        }
        cx.notify();
    }

    /// Which apps the list shows.
    fn rows(&self, cx: &gpui::App) -> Rows {
        Rows::read(self.prefs.read(cx).store())
    }

    fn set_rows(&mut self, rows: Rows, cx: &mut Context<Self>) {
        eprintln!("hub: monitor: rows = {}", rows.key());
        self.prefs
            .update(cx, |p, cx| p.edit(cx, move |s| rows.write(s)));
    }

    /// Sorts by `column`; again, the other way.
    fn sort_by(&mut self, column: Column, cx: &mut Context<Self>) {
        self.sort = match self.sort {
            (c, down) if c == column => (c, !down),
            _ => (column, column != Column::Name),
        };
        cx.notify();
    }

    /// Empties `package`'s cache dirs, then measures its storage again.
    fn clear_cache(&mut self, package: &str, label: &str, cx: &mut Context<Self>) {
        let result = storage::clear_cache(&self.prefix, package);
        eprintln!("hub: monitor: cleared {package}'s cache: {result:?}");
        self.notice = Some(match result {
            Ok(()) => Notice {
                text: format!("Cleared {label}'s cache.").into(),
                failed: false,
            },
            Err(e) => Notice {
                text: format!("Couldn't clear {label}'s cache: {e}").into(),
                failed: true,
            },
        });
        self.measure_storage(vec![package.to_owned()], cx);
        cx.notify();
    }

    /// Asks before force stopping `package` (`droiduin stop`), as the app's page does.
    fn confirm_stop(
        &mut self,
        package: &str,
        label: &str,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        let this = cx.entity();
        let (name, label) = (package.to_owned(), label.to_owned());
        window.open_alert_dialog(cx, move |alert, _, _| {
            let (this, name, label) = (this.clone(), name.clone(), label.clone());
            alert
                .title(format!("Force stop {label}?"))
                .description(
                    "Ends the app and all its processes now, even if it isn't responding. \
                     Anything it hasn't saved is lost.",
                )
                .confirm()
                .ok_text("Force stop")
                .ok_variant(ButtonVariant::Danger)
                .on_ok(move |_, _, cx| {
                    this.update(cx, |p, cx| p.stop(&name, &label, cx));
                    true
                })
        });
    }

    /// Runs `droiduin stop <package>`.
    fn stop(&mut self, package: &str, label: &str, cx: &mut Context<Self>) {
        if !self.stopping.insert(package.to_owned()) {
            return;
        }
        eprintln!("hub: monitor: force stopping {package}");
        cx.notify();
        let name = package.to_owned();
        let label = label.to_owned();
        cx.spawn(async move |this, cx| {
            let stopped = name.clone();
            let result = cx
                .background_spawn(async move {
                    let output = Command::new(paths::droiduin())
                        .args(["stop", &stopped])
                        .stdin(Stdio::null())
                        .stderr(Stdio::piped())
                        .stdout(Stdio::null())
                        .spawn()
                        .and_then(|mut child| {
                            let last = child.stderr.take().and_then(|e| {
                                BufReader::new(e).lines().map_while(Result::ok).last()
                            });
                            Ok((child.wait()?, last))
                        });
                    match output {
                        Ok((status, _)) if status.success() => Ok(()),
                        Ok((status, last)) => Err(last.unwrap_or_else(|| status.to_string())),
                        Err(e) => Err(e.to_string()),
                    }
                })
                .await;
            eprintln!("hub: monitor: droiduin stop {name}: {result:?}");
            _ = this.update(cx, |p, cx| {
                p.stopping.remove(&name);
                p.notice = result.err().map(|e| Notice {
                    text: format!("Couldn't stop {label}: {e}").into(),
                    failed: true,
                });
                cx.notify();
            });
        })
        .detach();
    }
}

impl Render for MonitorPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        view::page(self, cx)
    }
}
