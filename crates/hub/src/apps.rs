//! The Apps page: installed packages (icon, label, package, version) with a search filter,
//! and the actions that run the `droiduin` CLI (launch, uninstall, install) or clear an
//! app's data. The list reloads when `packages.list` changes. An app's Permissions button
//! opens its permission groups under its row, each with its answer and the app's last real
//! access, then its sandbox switch (`sandbox`).

use std::{
    cell::Cell,
    io::{BufRead as _, BufReader},
    path::Path,
    process::{Command, Stdio},
    rc::Rc,
};

use gpui::{
    AppContext as _, Context, Entity, InteractiveElement as _, IntoElement, ParentElement as _,
    PathPromptOptions, Render, SharedString, Styled as _, Window, div, img,
    prelude::FluentBuilder as _, px,
};
use gpui_component::{
    ActiveTheme as _, IconName, Selectable as _, Sizable as _, StyledExt as _, WindowExt as _,
    button::{Button, ButtonVariants as _},
    checkbox::Checkbox,
    h_flex,
    input::{Input, InputEvent, InputState},
    label::Label,
    scroll::ScrollableElement as _,
    v_flex,
};

use prefix::{
    Prefix,
    packages::{self, Package},
};

use crate::{documents, paths, prefs::Prefs, privacy, sandbox};

pub struct AppsPage {
    prefix: Prefix,
    prefs: Entity<Prefs>,
    packages: Vec<Package>,
    /// The app whose permissions are shown, and its last real accesses.
    expanded: Option<String>,
    access: settings::AccessLog,
    search: Entity<InputState>,
    /// Output of the last CLI command run from this page, and whether it is still running.
    output: Vec<SharedString>,
    running: bool,
}

impl AppsPage {
    pub fn new(
        prefix: Prefix,
        prefs: Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> AppsPage {
        let list = prefix.packages_list();
        let packages = read(&list);
        match crate::packages::watch(&list) {
            Ok(changes) => {
                cx.spawn(async move |this, cx| {
                    while changes.recv().await.is_ok() {
                        let packages = read(&list);
                        if this
                            .update(cx, |p, cx| p.set_packages(packages, cx))
                            .is_err()
                        {
                            break;
                        }
                    }
                })
                .detach();
            }
            Err(e) => eprintln!("hub: watching {} failed: {e}", list.display()),
        }
        let search = cx.new(|cx| InputState::new(window, cx).placeholder("Search apps"));
        cx.subscribe(&search, |_, _, e: &InputEvent, cx| {
            if matches!(e, InputEvent::Change) {
                cx.notify();
            }
        })
        .detach();
        cx.observe(&prefs, |_, _, cx| cx.notify()).detach();
        AppsPage {
            packages,
            prefs,
            expanded: None,
            access: settings::AccessLog::default(),
            prefix,
            search,
            output: Vec::new(),
            running: false,
        }
    }

    /// Filters the list to `package` and opens its permissions (`--page app:<package>`: an
    /// app's settings intent).
    pub fn show_package(&mut self, package: &str, window: &mut Window, cx: &mut Context<Self>) {
        eprintln!("hub: showing app {package}");
        self.search
            .update(cx, |s, cx| s.set_value(package.to_owned(), window, cx));
        self.expanded = None;
        self.toggle_permissions(package, cx);
    }

    /// Opens `package`'s permissions (closing any other app's), or closes them.
    fn toggle_permissions(&mut self, package: &str, cx: &mut Context<Self>) {
        if self.expanded.as_deref() == Some(package) {
            self.expanded = None;
        } else {
            eprintln!("hub: permissions of {package}");
            self.expanded = Some(package.to_owned());
            self.access = settings::AccessLog::load(&settings::access_log_path(&self.prefix.root))
                .unwrap_or_default();
        }
        cx.notify();
    }

    /// `p`'s declared permission groups, each with its answer.
    fn permissions(&self, p: &Package, cx: &mut Context<Self>) -> gpui::Div {
        let perms = self.prefs.read(cx).permissions();
        let app = perms.apps.get(&p.name).cloned().unwrap_or_default();
        let default = perms.new_requests;
        let access = self.access.apps.get(&p.name);
        let muted = cx.theme().muted_foreground;
        let body = if app.declared.is_empty() {
            vec![
                Label::new("No permissions recorded yet. They appear once the app has run.")
                    .text_sm()
                    .text_color(muted)
                    .into_any_element(),
            ]
        } else {
            app.declared
                .iter()
                .map(|&group| {
                    let grant = app.grants.get(&group).copied();
                    let note = match (grant, access.and_then(|a| a.get(&group))) {
                        (None, _) => Some(privacy::not_asked(group, default)),
                        (_, Some(&ms)) => Some(privacy::last_access(group, ms)),
                        _ => None,
                    };
                    privacy::permission_row(
                        None,
                        group.label(),
                        note,
                        privacy::grant_choice(&self.prefs, &p.name, group, grant),
                        cx,
                    )
                    .into_any_element()
                })
                .collect()
        };
        v_flex()
            .pl_12()
            .pr_2()
            .pb_2()
            .border_b_1()
            .border_color(cx.theme().border)
            .bg(cx.theme().secondary)
            .children(body)
            .child(privacy::install_apps(&self.prefs, &p.name, cx))
            .children(documents::given(&self.prefs, &p.name, cx))
            .children(crate::links::app_links(&p.name, &self.packages, cx))
            .children(sandbox::status_note(&self.prefix, cx))
            .child(sandbox::full_access(&self.prefs, &p.name, cx))
    }

    fn set_packages(&mut self, packages: Vec<Package>, cx: &mut Context<Self>) {
        eprintln!("hub: packages.list reloaded ({} apps)", packages.len());
        self.packages = packages;
        cx.notify();
    }

    /// Runs `droiduin <args>`, showing `title` (what is happening, in words) meanwhile, then
    /// "Done." or, when it fails, the command's whole output so the user can see why.
    fn run_cli(&mut self, title: String, args: Vec<String>, cx: &mut Context<Self>) {
        if self.running {
            return;
        }
        self.running = true;
        self.output = vec![title.into()];
        cx.notify();
        let (tx, rx) = async_channel::bounded::<Vec<SharedString>>(1);
        std::thread::spawn(move || {
            let mut lines = Vec::new();
            let result = (|| {
                let (reader, writer) = std::io::pipe()?;
                let mut child = Command::new(paths::droiduin())
                    .args(&args)
                    .stdin(Stdio::null())
                    .stdout(writer.try_clone()?)
                    .stderr(writer)
                    .spawn()?;
                for line in BufReader::new(reader).lines() {
                    lines.push(SharedString::from(line?));
                }
                child.wait()
            })();
            let (outcome, shown) = match result {
                Ok(status) if status.success() => {
                    lines.clear();
                    ("done".into(), "Done.".into())
                }
                Ok(status) => (format!("failed: {status}"), format!("Failed ({status}).")),
                Err(e) => (format!("failed: {e}"), format!("Failed: {e}")),
            };
            eprintln!("hub: droiduin {}: {outcome}", args[0]);
            lines.push(shown.into());
            _ = tx.send_blocking(lines);
        });
        cx.spawn(async move |this, cx| {
            let lines = rx.recv().await.unwrap_or_default();
            _ = this.update(cx, |p, cx| {
                p.output.extend(lines);
                p.running = false;
                cx.notify();
            });
        })
        .detach();
    }

    fn pick_and_install(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let picked = cx.prompt_for_paths(PathPromptOptions {
            files: true,
            directories: false,
            multiple: false,
            prompt: Some("Install".into()),
        });
        cx.spawn_in(window, async move |this, cx| {
            let Ok(Ok(Some(paths))) = picked.await else {
                return;
            };
            let Some(apk) = paths.into_iter().next() else {
                return;
            };
            _ = this.update(cx, |p, cx| p.install_apk(&apk, cx));
        })
        .detach();
    }

    /// Installs `apk` with `droiduin install`, as picking it in the file chooser does.
    pub fn install_apk(&mut self, apk: &Path, cx: &mut Context<Self>) {
        let file = apk.file_name().unwrap_or(apk.as_os_str()).to_string_lossy();
        self.run_cli(
            format!("Installing {file}…"),
            vec!["install".into(), apk.to_string_lossy().into_owned()],
            cx,
        );
    }

    fn confirm_uninstall(&mut self, p: &Package, window: &mut Window, cx: &mut Context<Self>) {
        let this = cx.entity();
        let keep_data = Rc::new(Cell::new(false));
        let (name, label) = (p.name.clone(), p.label.clone());
        window.open_alert_dialog(cx, move |alert, _, _| {
            let (this, keep_data, name) = (this.clone(), keep_data.clone(), name.clone());
            let label = label.clone();
            let keep = keep_data.clone();
            alert
                .title(format!("Uninstall {label}?"))
                .description("Removes the app and its entry in your app menu.")
                .confirm()
                .ok_text("Uninstall")
                .child(
                    Checkbox::new("keep-data")
                        .label("Keep app data")
                        .checked(keep.get())
                        .on_click(move |checked, window, _| {
                            keep.set(*checked);
                            window.refresh();
                        }),
                )
                .on_ok(move |_, _, cx| {
                    let mut args = vec!["uninstall".to_owned()];
                    if keep_data.get() {
                        args.push("--keep-data".into());
                    }
                    args.push(name.clone());
                    let title = format!("Uninstalling {label}…");
                    this.update(cx, |p, cx| p.run_cli(title, args, cx));
                    true
                })
        });
    }

    fn confirm_clear_data(&mut self, p: &Package, window: &mut Window, cx: &mut Context<Self>) {
        // The name comes from packages.list; never let it leave data/data.
        if p.name.contains('/') || p.name.starts_with('.') {
            return;
        }
        let this = cx.entity();
        let (prefix, name) = (self.prefix.clone(), p.name.clone());
        let label = p.label.clone();
        window.open_alert_dialog(cx, move |alert, _, _| {
            let (this, prefix, name) = (this.clone(), prefix.clone(), name.clone());
            let label = label.clone();
            alert
                .title(format!("Clear {label}'s data?"))
                .description(
                    "Deletes the app's files, databases and settings. This can't be undone.",
                )
                .confirm()
                .ok_text("Clear data")
                .on_ok(move |_, _, cx| {
                    let dir = prefix.data_dir(&name);
                    let result = prefix.clear_data(&name);
                    eprintln!("hub: cleared {}: {result:?}", dir.display());
                    this.update(cx, |p, cx| {
                        p.output = vec![match result {
                            Ok(()) => format!("Cleared {label}'s data.").into(),
                            Err(e) => format!("Couldn't clear {label}'s data: {e}").into(),
                        }];
                        cx.notify();
                    });
                    true
                })
        });
    }

    fn row(&self, p: &Package, scale: f32, cx: &mut Context<Self>) -> gpui::Div {
        let launch = p.name.clone();
        let (clear, uninstall) = (p.clone(), p.clone());
        let perms = p.name.clone();
        h_flex()
            .gap_3()
            .px_3()
            .py_2()
            .border_b_1()
            .border_color(cx.theme().border)
            .child(
                img(paths::icon(&p.name, 40., scale))
                    .size(px(40.))
                    .flex_shrink_0(),
            )
            .child(
                v_flex()
                    .flex_1()
                    .overflow_hidden()
                    .child(div().font_semibold().child(p.label.clone()))
                    .child(
                        div()
                            .text_sm()
                            .text_color(cx.theme().muted_foreground)
                            .child(details(p)),
                    ),
            )
            .child(
                Button::new(SharedString::from(format!("launch-{}", p.name)))
                    .icon(IconName::Play)
                    .label("Launch")
                    .small()
                    .primary()
                    .on_click(move |_, _, _| launch_detached(&launch)),
            )
            .child(
                Button::new(SharedString::from(format!("permissions-{}", p.name)))
                    .label("Permissions")
                    .small()
                    .outline()
                    .selected(self.expanded.as_deref() == Some(p.name.as_str()))
                    .on_click(
                        cx.listener(move |this, _, _, cx| this.toggle_permissions(&perms, cx)),
                    ),
            )
            .child(
                Button::new(SharedString::from(format!("clear-{}", p.name)))
                    .label("Clear data")
                    .small()
                    .outline()
                    .on_click(cx.listener(move |this, _, window, cx| {
                        this.confirm_clear_data(&clear, window, cx)
                    })),
            )
            .child(
                Button::new(SharedString::from(format!("uninstall-{}", p.name)))
                    .icon(IconName::Delete)
                    .tooltip("Uninstall")
                    .small()
                    .danger()
                    .on_click(cx.listener(move |this, _, window, cx| {
                        this.confirm_uninstall(&uninstall, window, cx)
                    })),
            )
    }
}

/// Starts `droiduin run --log <package>` (its output goes to the prefix's log/) in its own process group, so it outlives the hub. A
/// thread reaps it.
fn launch_detached(package: &str) {
    use std::os::unix::process::CommandExt as _;
    eprintln!("hub: launch {package}");
    let child = Command::new(paths::droiduin())
        .args(["run", "--log", package])
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .process_group(0)
        .spawn();
    match child {
        Ok(mut child) => _ = std::thread::spawn(move || child.wait()),
        Err(e) => eprintln!("hub: launching {package} failed: {e}"),
    }
}

/// The installed packages; none (logged) if the list is unreadable.
fn read(list: &Path) -> Vec<Package> {
    packages::read(list).unwrap_or_else(|e| {
        eprintln!("hub: {e}");
        Vec::new()
    })
}

/// The second line of an app's row: package name and version.
fn details(p: &Package) -> String {
    format!("{}  ·  Version {}", p.name, p.version_name)
}

/// Whether `p` matches the search box: its label or package name contains `query`,
/// ignoring case. An empty query matches everything.
fn matches(p: &Package, query: &str) -> bool {
    let query = query.to_lowercase();
    p.label.to_lowercase().contains(&query) || p.name.to_lowercase().contains(&query)
}

impl Render for AppsPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let query = self.search.read(cx).value();
        let shown: Vec<Package> = self
            .packages
            .iter()
            .filter(|p| matches(p, &query))
            .cloned()
            .collect();
        let mut rows = Vec::new();
        for p in &shown {
            rows.push(self.row(p, window.scale_factor(), cx));
            if self.expanded.as_deref() == Some(p.name.as_str()) {
                rows.push(self.permissions(p, cx));
            }
        }
        let empty = rows.is_empty();
        v_flex()
            .size_full()
            .p_4()
            .gap_3()
            .child(
                h_flex()
                    .gap_2()
                    .child(
                        div()
                            .flex_1()
                            .child(Input::new(&self.search).cleanable(true)),
                    )
                    .child(
                        Button::new("install")
                            .icon(IconName::Plus)
                            .label("Install APK…")
                            .primary()
                            .loading(self.running)
                            .on_click(
                                cx.listener(|this, _, window, cx| {
                                    this.pick_and_install(window, cx)
                                }),
                            ),
                    ),
            )
            .child(
                div()
                    .id("apps")
                    .flex_1()
                    .border_1()
                    .border_color(cx.theme().border)
                    .rounded(cx.theme().radius)
                    .when_else(
                        empty,
                        |d| {
                            d.p_4().child(
                                Label::new(if self.packages.is_empty() {
                                    "No apps installed yet. Install an APK to get started."
                                } else {
                                    "No apps match your search."
                                })
                                .text_color(cx.theme().muted_foreground),
                            )
                        },
                        |d| d.children(rows),
                    )
                    .overflow_y_scrollbar(),
            )
            .when(!self.output.is_empty(), |d| {
                d.child(
                    div()
                        .id("output")
                        .max_h(px(160.))
                        .p_2()
                        .rounded(cx.theme().radius)
                        .bg(cx.theme().muted)
                        .font_family(cx.theme().mono_font_family.clone())
                        .text_xs()
                        .children(self.output.iter().map(|l| div().child(l.clone())))
                        .overflow_y_scrollbar(),
                )
            })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn package(name: &str, label: &str) -> Package {
        Package {
            name: name.into(),
            version_code: 42,
            version_name: "1.2.3".into(),
            label: label.into(),
            apk: String::new(),
            install_time_ms: 0,
        }
    }

    #[test]
    fn search_matches_label_or_package_ignoring_case() {
        let calc = package("com.darkempire78.opencalc", "OpenCalc");
        assert!(matches(&calc, ""));
        assert!(matches(&calc, "opencalc"));
        assert!(matches(&calc, "CALC"));
        assert!(matches(&calc, "DarkEmpire"));
        assert!(!matches(&calc, "notes"));
        // Case folding is Unicode-aware, not ASCII-only.
        assert!(matches(&package("org.example.o", "Öl"), "öl"));
    }

    #[test]
    fn details_show_package_and_version() {
        assert_eq!(
            details(&package("org.example.one", "One")),
            "org.example.one  ·  Version 1.2.3"
        );
    }
}
