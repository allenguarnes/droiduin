//! How the Monitor page draws: its totals, the table of rows (sortable headings), and an
//! open row's graphs, processes, storage and actions, from the hub's shared widgets (`ui`).

use std::cmp::Ordering;

use gpui::{
    AnyElement, App, Context, Hsla, InteractiveElement as _, IntoElement, ParentElement as _,
    Pixels, SharedString, StatefulInteractiveElement as _, Styled as _, div,
    prelude::FluentBuilder as _, px,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, IconName, Sizable as _, StyledExt as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    chart::AreaChart,
    h_flex, v_flex,
};
use gpui_kit_assets::IconName as Lucide;
use prefix::packages::Package;

use super::{
    Column, MonitorPage, OpenApp, Point, Rows,
    sampler::{Group, Key, Process},
    storage::Storage,
};
use crate::{
    app_list::Choice as _,
    sandbox,
    ui::{self, AppIcon, Card, Page},
};

/// The numeric columns' widths, and the open/close chevron's.
const NUMBER: Pixels = px(76.);
const THREADS: Pixels = px(60.);
const CHEVRON: Pixels = px(20.);

/// One row: an installed app, or the system processes.
struct Entry<'a> {
    key: Key,
    package: Option<&'a Package>,
    group: Option<&'a Group>,
    storage: Option<&'a Storage>,
}

impl Entry<'_> {
    fn label(&self) -> SharedString {
        match self.package {
            Some(p) => p.label.clone().into(),
            None => "Droiduin system".into(),
        }
    }

    /// What the row sorts by in `column`: its number, or its label.
    fn value(&self, column: Column) -> f64 {
        let g = self.group;
        match column {
            Column::Name => 0.,
            Column::Cpu => g.map_or(-1., |g| g.cpu as f64),
            Column::Memory => g.map_or(-1., |g| g.memory as f64),
            Column::Threads => g.map_or(-1., |g| g.threads as f64),
            Column::Uptime => g.and_then(|g| g.uptime).unwrap_or(-1.),
            Column::Storage => self.storage.map_or(-1., |s| s.total() as f64),
        }
    }
}

pub(super) fn page(p: &MonitorPage, cx: &mut Context<MonitorPage>) -> Page {
    let rows = p.rows(cx);
    let group = |name: &str| {
        p.groups
            .iter()
            .find(|g| matches!(&g.key, Key::App(n) if n == name))
    };
    let mut entries: Vec<Entry> = p
        .packages
        .iter()
        .filter(|pkg| rows == Rows::All || group(&pkg.name).is_some())
        .map(|pkg| Entry {
            key: Key::App(pkg.name.clone()),
            package: Some(pkg),
            group: group(&pkg.name),
            storage: p.storage.get(&pkg.name),
        })
        .collect();
    let (column, down) = p.sort;
    entries.sort_by(|a, b| {
        let order = match column {
            Column::Name => a.label().to_lowercase().cmp(&b.label().to_lowercase()),
            c => a
                .value(c)
                .partial_cmp(&b.value(c))
                .unwrap_or(Ordering::Equal),
        };
        let order = if down { order.reverse() } else { order };
        order.then_with(|| a.label().cmp(&b.label()))
    });
    let shown = entries.len();
    // Droiduin's own processes stay last.
    entries.push(Entry {
        key: Key::System,
        package: None,
        group: p.groups.iter().find(|g| g.key == Key::System),
        storage: None,
    });
    let mut table = Card::new().child(headings(p, cx));
    if shown == 0 && rows == Rows::Running {
        table = table.child(ui::muted("No apps running.", cx).px_4().py_3());
    }
    for entry in &entries {
        table = table.child(row(p, entry, cx));
        if p.expanded.contains(&entry.key) {
            table = table.child(details(p, entry, cx));
        }
    }
    Page::new("monitor-page", "Monitor")
        .description("What Droiduin apps use now: CPU, memory and storage.")
        .child(totals(p, cx))
        .when_some(p.notice.as_ref(), |page, n| {
            page.child(match n.failed {
                true => Alert::error("monitor-notice", n.text.clone()),
                false => Alert::info("monitor-notice", n.text.clone()),
            })
        })
        .child(
            v_flex()
                .gap_3()
                .child(apps_heading(p, rows, shown, cx))
                .child(table),
        )
}

/// The Apps section's heading, with the choice of rows at its right: all apps, or only the
/// running ones (then saying how many of how many, and that the totals still cover all).
fn apps_heading(
    p: &MonitorPage,
    rows: Rows,
    shown: usize,
    cx: &mut Context<MonitorPage>,
) -> impl IntoElement {
    let description: SharedString = match rows {
        Rows::All => {
            "Each app's processes together. Open one for its processes and history.".into()
        }
        Rows::Running => format!(
            "Running apps only: {shown} of {}. The totals above cover all apps.",
            p.packages.len()
        )
        .into(),
    };
    let page = cx.entity();
    h_flex()
        .gap_4()
        .flex_wrap()
        .child(
            ui::section_heading("Apps", description, cx)
                .flex_1()
                .min_w(px(240.)),
        )
        .child(ui::segmented(
            "monitor-rows",
            Rows::ALL.iter().map(|r| (r.key(), r.label())),
            Some(rows.index()),
            move |i, _, cx| page.update(cx, |p, cx| p.set_rows(Rows::ALL[i], cx)),
        ))
}

/// The totals: all of Droiduin's processes, and every app's storage, whichever rows the list
/// shows.
fn totals(p: &MonitorPage, cx: &App) -> impl IntoElement {
    let running = p
        .groups
        .iter()
        .filter(|g| matches!(g.key, Key::App(_)))
        .count();
    let sampled = !p.groups.is_empty();
    let cpu: f32 = p.groups.iter().map(|g| g.cpu).sum();
    let memory: u64 = p.groups.iter().map(|g| g.memory).sum();
    let storage: u64 = p.storage.values().map(Storage::total).sum();
    let tile = |label: &'static str, value: String| {
        v_flex()
            .flex_1()
            .min_w(px(120.))
            .px_4()
            .py_3()
            .gap_0p5()
            .child(ui::muted(label, cx))
            .child(div().text_lg().font_semibold().child(value))
    };
    let dash = || "–".to_owned();
    Card::new().child(
        h_flex()
            .flex_wrap()
            .child(tile(
                "Apps running",
                if sampled { running.to_string() } else { dash() },
            ))
            .child(tile("CPU", if sampled { percent(cpu) } else { dash() }))
            .child(tile("Memory", if sampled { bytes(memory) } else { dash() }))
            .child(tile(
                "Storage, all apps",
                if p.storage.is_empty() {
                    dash()
                } else {
                    bytes(storage)
                },
            )),
    )
}

/// The column headings; a click sorts by that column.
fn headings(p: &MonitorPage, cx: &mut Context<MonitorPage>) -> impl IntoElement {
    let (sorted, down) = p.sort;
    let heading = |column: Column, label: &'static str, width: Option<Pixels>| {
        let arrow = (sorted == column).then_some(match down {
            true => IconName::ChevronDown,
            false => IconName::ChevronUp,
        });
        let button = Button::new(SharedString::from(format!("sort-{label}")))
            .label(label)
            .ghost()
            .xsmall()
            .accessibility_label(format!("Sort by {label}"))
            .when_some(arrow, |b, icon| b.icon(icon))
            .on_click(cx.listener(move |page, _, _, cx| page.sort_by(column, cx)));
        match width {
            Some(w) => h_flex().w(w).flex_shrink_0().justify_end().child(button),
            None => h_flex().flex_1().min_w_0().child(button),
        }
    };
    h_flex()
        .px_2()
        .py_1()
        .gap_2()
        .bg(cx.theme().secondary.opacity(0.5))
        .child(div().w(CHEVRON))
        .child(heading(Column::Name, "Name", None))
        .child(heading(Column::Cpu, "CPU", Some(NUMBER)))
        .child(heading(Column::Memory, "Memory", Some(NUMBER)))
        .child(heading(Column::Threads, "Threads", Some(THREADS)))
        .child(heading(Column::Uptime, "Uptime", Some(NUMBER)))
        .child(heading(Column::Storage, "Storage", Some(NUMBER)))
}

/// A cell of a number column, right-aligned; muted when the row has no figure.
fn cell(width: Pixels, value: Option<String>, cx: &App) -> gpui::Div {
    let missing = value.is_none();
    div()
        .w(width)
        .flex_shrink_0()
        .text_right()
        .text_sm()
        .when(missing, |d| d.text_color(cx.theme().muted_foreground))
        .child(value.unwrap_or_else(|| "–".into()))
}

fn row(p: &MonitorPage, e: &Entry, cx: &mut Context<MonitorPage>) -> impl IntoElement {
    let open = p.expanded.contains(&e.key);
    let key = e.key.clone();
    let id = match &e.key {
        Key::App(name) => format!("monitor-{name}"),
        Key::System => "monitor-system".into(),
    };
    let icon: AnyElement = match e.package {
        Some(pkg) => AppIcon::new(&pkg.name, &pkg.label, 24.).into_any_element(),
        None => div()
            .size(px(24.))
            .flex()
            .items_center()
            .justify_center()
            .child(Icon::new(IconName::Cpu).text_color(cx.theme().muted_foreground))
            .into_any_element(),
    };
    let state = match (e.group, e.package) {
        (Some(_), Some(_)) => "Running",
        (None, Some(_)) => "Not running",
        (_, None) => "Broker, helpers and this window",
    };
    let g = e.group;
    h_flex()
        .id(SharedString::from(id.clone()))
        .px_2()
        .py_2()
        .gap_2()
        .hover(|d| d.bg(cx.theme().list_hover))
        .on_click(cx.listener(move |page, _, _, cx| page.toggle(key.clone(), cx)))
        .child(
            div().w(CHEVRON).flex_shrink_0().child(
                Icon::new(match open {
                    true => IconName::ChevronDown,
                    false => IconName::ChevronRight,
                })
                .small()
                .text_color(cx.theme().muted_foreground),
            ),
        )
        .child(
            h_flex().flex_1().min_w_0().gap_2().child(icon).child(
                v_flex()
                    .min_w_0()
                    .child(
                        h_flex()
                            .min_w_0()
                            .gap_2()
                            .child(
                                div()
                                    .min_w_0()
                                    .truncate()
                                    .text_sm()
                                    .font_medium()
                                    .child(e.label()),
                            )
                            .when(g.is_some_and(Group::unsandboxed), |d| {
                                d.child(sandbox::unsandboxed_tag(
                                    format!("{id}-unsandboxed"),
                                    sandbox::RUNS_UNSANDBOXED,
                                ))
                            }),
                    )
                    .child(ui::muted(state, cx).text_xs().truncate()),
            ),
        )
        .child(cell(NUMBER, g.map(|g| percent(g.cpu)), cx))
        .child(cell(NUMBER, g.map(|g| bytes(g.memory)), cx))
        .child(cell(THREADS, g.map(|g| g.threads.to_string()), cx))
        .child(cell(NUMBER, g.and_then(|g| g.uptime).map(duration), cx))
        .child(cell(NUMBER, e.storage.map(|s| bytes(s.total())), cx))
}

/// An open row: its actions, graphs, processes, then notes and storage.
fn details(p: &MonitorPage, e: &Entry, cx: &mut Context<MonitorPage>) -> impl IntoElement {
    let history: Vec<Point> = p
        .history
        .get(&e.key)
        .map(|h| h.iter().copied().collect())
        .unwrap_or_default();
    let mut notes = Vec::new();
    if let Some(g) = e.group {
        notes.push(format!("CPU time {}", duration(g.cpu_time)));
        if let Some(m) = g.scope_memory {
            notes.push(format!("In its scope {} (file cache included)", bytes(m)));
        }
        if let Some(m) = g.gpu {
            notes.push(format!("GPU memory {}", bytes(m)));
        }
    }
    if let Some(s) = e.storage {
        notes.push(format!(
            "App {}  ·  Data {} (cache {})  ·  Media {}",
            bytes(s.app),
            bytes(s.data),
            bytes(s.cache),
            bytes(s.media)
        ));
    }
    let id = match &e.key {
        Key::App(name) => name.clone(),
        Key::System => "system".into(),
    };
    v_flex()
        .px_4()
        .py_3()
        .gap_3()
        .bg(cx.theme().secondary.opacity(0.3))
        .when_some(e.package, |d, pkg| {
            d.child(actions(p, pkg, e.group.is_some(), cx))
        })
        .when(e.group.is_some(), |d| {
            d.child(
                h_flex()
                    .gap_4()
                    .child(graph(
                        format!("cpu-{id}"),
                        "CPU",
                        &history,
                        |p| p.cpu as f64,
                        cx.theme().chart_1,
                        cx,
                    ))
                    .child(graph(
                        format!("memory-{id}"),
                        "Memory",
                        &history,
                        |p| p.memory as f64,
                        cx.theme().chart_2,
                        cx,
                    )),
            )
        })
        .when_some(e.group, |d, g| d.child(processes(g, e.package, cx)))
        .children(notes.into_iter().map(|n| ui::muted(n, cx)))
}

/// A graph of the last samples, its latest value above it.
fn graph(
    id: String,
    label: &'static str,
    history: &[Point],
    value: fn(&Point) -> f64,
    color: Hsla,
    cx: &App,
) -> impl IntoElement {
    let latest = history.last().map(|p| match label {
        "CPU" => percent(p.cpu),
        _ => bytes(p.memory),
    });
    // The CPU graph spans at least 10 %, the memory one starts at 0.
    let top = history.iter().map(value).fold(0., f64::max);
    let top = match label {
        "CPU" => top.max(10.),
        _ => top.max(1.),
    } * 1.1;
    let points: Vec<(usize, f64)> = history.iter().map(value).enumerate().collect();
    v_flex()
        .flex_1()
        .min_w_0()
        .gap_1()
        .child(
            h_flex()
                .justify_between()
                .child(ui::muted(format!("{label}, last minute"), cx).text_xs())
                .child(div().text_xs().children(latest)),
        )
        .child(
            div().h(px(48.)).child(
                AreaChart::new(points)
                    .id(SharedString::from(id))
                    .x(|p: &(usize, f64)| SharedString::from(p.0.to_string()))
                    .y(|p: &(usize, f64)| p.1)
                    .stroke(color)
                    .fill(color.opacity(0.2))
                    .linear()
                    .x_axis(false)
                    .grid(false)
                    .interactive(false)
                    .appear(false)
                    .point_count(super::HISTORY)
                    .y_domain(0., top),
            ),
        )
}

/// A row's processes: what each is, its pid, CPU, PSS, USS and threads.
fn processes(g: &Group, package: Option<&Package>, cx: &App) -> impl IntoElement {
    let package = package.map(|p| p.name.as_str());
    let line = |name: AnyElement, cells: [Option<String>; 5], header: bool| {
        h_flex()
            .gap_2()
            .text_xs()
            .when(header, |d| d.text_color(cx.theme().muted_foreground))
            .child(div().flex_1().min_w_0().truncate().child(name))
            .children(
                cells
                    .into_iter()
                    .zip([px(56.), NUMBER, NUMBER, NUMBER, THREADS])
                    .map(|(value, width)| {
                        div()
                            .w(width)
                            .flex_shrink_0()
                            .text_right()
                            .child(value.unwrap_or_else(|| "–".into()))
                    }),
            )
    };
    let heading = line(
        "Process".into_any_element(),
        ["PID", "CPU", "PSS", "USS", "Threads"].map(|s| Some(s.to_owned())),
        true,
    );
    v_flex()
        .gap_1()
        .child(heading)
        .children(g.processes.iter().map(|pr: &Process| {
            line(
                pr.role.label(package).into_any_element(),
                [
                    Some(pr.pid.to_string()),
                    Some(percent(pr.cpu)),
                    Some(bytes(pr.memory())),
                    pr.uss.map(bytes),
                    Some(pr.threads.to_string()),
                ],
                false,
            )
        }))
}

/// An app's actions.
fn actions(
    p: &MonitorPage,
    pkg: &Package,
    running: bool,
    cx: &mut Context<MonitorPage>,
) -> impl IntoElement {
    let (open, clear, stop) = (pkg.name.clone(), pkg.clone(), pkg.clone());
    let stopping = p.stopping.contains(&pkg.name);
    h_flex()
        .gap_2()
        .flex_wrap()
        .child(
            Button::new(SharedString::from(format!("monitor-open-{}", pkg.name)))
                .label("Open in Apps")
                .small()
                .outline()
                .on_click(cx.listener(move |_, _, _, cx| {
                    eprintln!("hub: monitor: open {open}");
                    cx.emit(OpenApp(open.clone()));
                })),
        )
        .child(
            Button::new(SharedString::from(format!("monitor-clear-{}", pkg.name)))
                .label("Clear cache")
                .small()
                .outline()
                .on_click(cx.listener(move |page, _, _, cx| {
                    page.clear_cache(&clear.name, &clear.label, cx)
                })),
        )
        .when(running, |d| {
            d.child(
                Button::new(SharedString::from(format!("monitor-stop-{}", pkg.name)))
                    .icon(Icon::new(Lucide::CircleX))
                    .label("Force stop")
                    .small()
                    .danger()
                    .loading(stopping)
                    .disabled(stopping)
                    .accessibility_label(format!("Force stop {}", pkg.label))
                    .on_click(cx.listener(move |page, _, window, cx| {
                        page.confirm_stop(&stop.name, &stop.label, window, cx)
                    })),
            )
        })
}

fn percent(cpu: f32) -> String {
    match cpu {
        c if c < 0.05 => "0%".into(),
        c if c < 10. => format!("{c:.1}%"),
        c => format!("{c:.0}%"),
    }
}

/// `n` bytes in binary units, as file managers and system monitors show them.
fn bytes(n: u64) -> String {
    const UNITS: [&str; 4] = ["KB", "MB", "GB", "TB"];
    if n < 1024 {
        return format!("{n} B");
    }
    let mut value = n as f64 / 1024.;
    let mut unit = 0;
    while value >= 1024. && unit + 1 < UNITS.len() {
        value /= 1024.;
        unit += 1;
    }
    match value < 10. {
        true => format!("{value:.1} {}", UNITS[unit]),
        false => format!("{value:.0} {}", UNITS[unit]),
    }
}

/// `secs` as the two largest units: "45 s", "12 min 5 s", "3 h 20 min", "2 d 4 h".
fn duration(secs: f64) -> String {
    let s = secs as u64;
    match s {
        0..60 => format!("{s} s"),
        60..3600 => format!("{} min {} s", s / 60, s % 60),
        3600..86400 => format!("{} h {} min", s / 3600, s % 3600 / 60),
        _ => format!("{} d {} h", s / 86400, s % 86400 / 3600),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn figures_read_short() {
        assert_eq!(percent(0.01), "0%");
        assert_eq!(percent(2.345), "2.3%");
        assert_eq!(percent(57.6), "58%");
        assert_eq!(bytes(512), "512 B");
        assert_eq!(bytes(1536), "1.5 KB");
        assert_eq!(bytes(300 << 20), "300 MB");
        assert_eq!(bytes(3 << 30), "3.0 GB");
        assert_eq!(duration(45.9), "45 s");
        assert_eq!(duration(725.), "12 min 5 s");
        assert_eq!(duration(12000.), "3 h 20 min");
        assert_eq!(duration(187200.), "2 d 4 h");
    }
}
