//! The Diagnostics page: what `droiduin doctor --json` finds (the Java runtime, the
//! framework, optional tools, the installation, the components and the apps), grouped as the
//! CLI groups it, with a summary on top. The checks run on a thread each time the page is
//! opened and on "Check again"; "Fix problems" (while a check is fixable) runs `doctor --fix
//! --json` and shows what it did. A check about a component links to its Components entry:
//! components are installed only there. Log lines start with `hub: diagnostics`.

use std::process::{Command, Stdio};

use gpui::{
    App, Context, EventEmitter, IntoElement, ParentElement as _, Render, SharedString, Styled as _,
    Window, div, prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, IconName, Sizable as _, StyledExt as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
};
use serde_json::Value;

use crate::{
    apps::ShowComponent,
    components::{arm, microg, natural},
    paths,
    ui::{self, Card, Page, Row},
};

/// A check's status.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Status {
    Ok,
    Info,
    Warn,
    Error,
}

/// The CLI's groups, in page order.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Group {
    Required,
    Optional,
    Install,
    Components,
    Apps,
}

impl Group {
    const ALL: [Group; 5] = [
        Group::Required,
        Group::Optional,
        Group::Install,
        Group::Components,
        Group::Apps,
    ];

    fn title(self) -> &'static str {
        match self {
            Group::Required => "Required",
            Group::Optional => "Optional",
            Group::Install => "Install",
            Group::Components => "Components",
            Group::Apps => "Apps",
        }
    }

    fn description(self) -> &'static str {
        match self {
            Group::Required => "What Droiduin needs to run apps at all.",
            Group::Optional => "What some features need.",
            Group::Install => "Droiduin's own files and folders.",
            Group::Components => "Parts downloaded separately, on the Components page.",
            Group::Apps => "The installed apps.",
        }
    }
}

/// One check of `droiduin doctor --json`.
#[derive(Debug, Clone, PartialEq)]
struct Check {
    id: String,
    group: Group,
    title: String,
    status: Status,
    detail: String,
    hint: Option<String>,
    fixable: bool,
    /// What `--fix` did about it.
    fixed: Option<String>,
    /// The Components entry the problem is about.
    component: Option<&'static str>,
}

/// What a doctor run found.
#[derive(Debug, Clone, PartialEq)]
struct Report {
    checks: Vec<Check>,
}

impl Report {
    fn count(&self, status: Status) -> usize {
        self.checks.iter().filter(|c| c.status == status).count()
    }

    fn fixable(&self) -> bool {
        self.checks.iter().any(|c| c.fixable)
    }

    /// "Everything looks good", or "2 problems, 1 warning".
    fn summary(&self) -> String {
        let plural = |n: usize, one: &str| match n {
            1 => format!("1 {one}"),
            n => format!("{n} {one}s"),
        };
        let parts: Vec<String> = [(Status::Error, "problem"), (Status::Warn, "warning")]
            .into_iter()
            .map(|(s, word)| (self.count(s), word))
            .filter(|(n, _)| *n > 0)
            .map(|(n, word)| plural(n, word))
            .collect();
        match parts.is_empty() {
            true => "Everything looks good".to_owned(),
            false => parts.join(", "),
        }
    }

    /// The checks by group, in page order; groups without checks left out.
    fn grouped(&self) -> Vec<(Group, Vec<&Check>)> {
        Group::ALL
            .into_iter()
            .map(|g| (g, self.checks.iter().filter(|c| c.group == g).collect()))
            .filter(|(_, checks): &(Group, Vec<&Check>)| !checks.is_empty())
            .collect()
    }
}

/// `doctor --json`'s output.
fn parse(stdout: &str) -> Result<Report, String> {
    let json: Value = serde_json::from_str(stdout).map_err(|e| e.to_string())?;
    let checks = json
        .get("checks")
        .and_then(Value::as_array)
        .ok_or("no checks")?;
    let checks = checks.iter().map(check).collect::<Result<_, _>>()?;
    Ok(Report { checks })
}

fn check(v: &Value) -> Result<Check, String> {
    let text = |key: &str| v.get(key).and_then(Value::as_str);
    let id = text("id").ok_or("a check without an id")?;
    let field = |key: &str| text(key).ok_or_else(|| format!("check {id}: no {key}"));
    let group = match field("group")? {
        "required" => Group::Required,
        "optional" => Group::Optional,
        "install" => Group::Install,
        "components" => Group::Components,
        "apps" => Group::Apps,
        g => return Err(format!("check {id}: unknown group {g}")),
    };
    let status = match field("status")? {
        "ok" => Status::Ok,
        "info" => Status::Info,
        "warn" => Status::Warn,
        "error" => Status::Error,
        s => return Err(format!("check {id}: unknown status {s}")),
    };
    // The CLI names CEF; the Components page calls its entry WebView.
    let component = match text("component") {
        Some("cef") => Some("webview"),
        Some("natural") => Some(natural::KEY),
        Some("microg") => Some(microg::KEY),
        Some("arm") => Some(arm::KEY),
        _ => None,
    };
    Ok(Check {
        id: id.to_owned(),
        group,
        title: field("title")?.to_owned(),
        status,
        detail: text("detail").unwrap_or_default().to_owned(),
        hint: text("hint").map(str::to_owned),
        fixable: v.get("fixable").and_then(Value::as_bool).unwrap_or(false),
        fixed: text("fixed").map(str::to_owned),
        component,
    })
}

/// Runs `droiduin doctor [--fix] --json`. Exit code 1 (some check has an error) is a normal
/// answer.
fn run(fix: bool) -> Result<Report, String> {
    let out = Command::new(paths::droiduin())
        .arg("doctor")
        .args(fix.then_some("--fix"))
        .arg("--json")
        .stdin(Stdio::null())
        .output()
        .map_err(|e| format!("Couldn't run droiduin: {e}"))?;
    match out.status.code() {
        Some(0 | 1) => parse(&String::from_utf8_lossy(&out.stdout))
            .map_err(|e| format!("droiduin doctor gave an answer the hub can't read ({e}).")),
        code => {
            let stderr = String::from_utf8_lossy(&out.stderr);
            let last = stderr.lines().rev().map(str::trim).find(|l| !l.is_empty());
            let why = last.map_or_else(
                || match code {
                    Some(c) => format!("exit code {c}"),
                    None => "it was stopped".to_owned(),
                },
                |l| l.trim_start_matches("droiduin: ").to_owned(),
            );
            Err(format!("droiduin doctor failed: {why}"))
        }
    }
}

pub struct DiagnosticsPage {
    /// The last run's result.
    report: Option<Report>,
    /// Why the last run gave no result.
    error: Option<SharedString>,
    /// What runs now: `Some(true)` while fixing.
    running: Option<bool>,
}

impl EventEmitter<ShowComponent> for DiagnosticsPage {}

impl DiagnosticsPage {
    pub fn new() -> DiagnosticsPage {
        DiagnosticsPage {
            report: None,
            error: None,
            running: None,
        }
    }

    /// The page is (about to be) looked at: runs the checks again.
    pub fn shown(&mut self, cx: &mut Context<Self>) {
        self.start(false, cx);
    }

    /// On a thread: runs the checks (and the fixes).
    fn start(&mut self, fix: bool, cx: &mut Context<Self>) {
        if self.running.is_some() {
            return;
        }
        eprintln!(
            "hub: diagnostics: {}",
            if fix { "fixing" } else { "checking" }
        );
        self.running = Some(fix);
        cx.notify();
        let (tx, rx) = async_channel::bounded(1);
        std::thread::spawn(move || _ = tx.send_blocking(run(fix)));
        cx.spawn(async move |this, cx| {
            let Ok(result) = rx.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                p.running = None;
                match result {
                    Ok(report) => {
                        eprintln!("hub: diagnostics: {}", report.summary());
                        p.report = Some(report);
                        p.error = None;
                    }
                    Err(e) => {
                        eprintln!("hub: diagnostics: {e}");
                        p.error = Some(e.into());
                    }
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn row(check: &Check, cx: &mut Context<Self>) -> Row {
        let (icon, color) = match check.status {
            Status::Ok => (IconName::CircleCheck, cx.theme().success),
            Status::Info => (IconName::Info, cx.theme().info),
            Status::Warn => (IconName::TriangleAlert, cx.theme().warning),
            Status::Error => (IconName::CircleX, cx.theme().danger),
        };
        let description = match &check.hint {
            Some(hint) if !check.detail.is_empty() => format!("{}\n{hint}", check.detail),
            Some(hint) => hint.clone(),
            None => check.detail.clone(),
        };
        Row::new(check.title.clone())
            .leading(Icon::new(icon).text_color(color))
            .description_opt((!description.is_empty()).then_some(description))
            .when_some(check.component, |row, entry| {
                row.control(
                    Button::new(SharedString::from(format!("diagnostics-{}", check.id)))
                        .label("Open Components")
                        .small()
                        .outline()
                        .accessibility_label(format!("Open Components for {}", check.title))
                        .on_click(cx.listener(move |_, _, _, cx| cx.emit(ShowComponent(entry)))),
                )
            })
            .when_some(check.fixed.clone(), |row, fixed| {
                row.below(fixed_note(fixed, cx))
            })
    }
}

/// What `--fix` did about a check, under its row.
fn fixed_note(fixed: String, cx: &App) -> gpui::Div {
    h_flex()
        .gap_2()
        .text_sm()
        .text_color(cx.theme().success)
        .child(Icon::new(IconName::Check).small())
        .child(div().child(format!("Fixed: {fixed}")))
}

impl Render for DiagnosticsPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let busy = self.running.is_some();
        let check_again = Button::new("diagnostics-check")
            .label("Check again")
            .icon(IconName::RefreshCw)
            .small()
            .outline()
            .disabled(busy)
            .on_click(cx.listener(|p, _, _, cx| p.start(false, cx)));
        let mut page = Page::new("diagnostics-page", "Diagnostics")
            .description("Whether everything Droiduin needs is in place.")
            .action(check_again);
        if let Some(fixing) = self.running {
            let what = match fixing {
                true => "Fixing problems…",
                false => "Checking…",
            };
            page = page.child(ui::muted(what, cx));
        }
        if let Some(e) = &self.error {
            page = page.child(Alert::error("diagnostics-error", e.clone()));
        }
        let Some(report) = &self.report else {
            return page;
        };
        let fix = report.fixable().then(|| {
            Button::new("diagnostics-fix")
                .label("Fix problems")
                .small()
                .primary()
                .disabled(busy)
                .on_click(cx.listener(|p, _, _, cx| p.start(true, cx)))
        });
        let summary = h_flex()
            .gap_4()
            .flex_wrap()
            .child(
                div()
                    .flex_1()
                    .text_base()
                    .font_semibold()
                    .child(report.summary()),
            )
            .children(fix);
        let sections: Vec<gpui::Div> = report
            .grouped()
            .into_iter()
            .map(|(group, checks)| {
                ui::section(group.title(), group.description(), cx)
                    .child(Card::new().children(checks.into_iter().map(|c| Self::row(c, cx))))
            })
            .collect();
        page.child(summary).children(sections)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = r#"{
        "version": "0.1.0",
        "checks": [
            {"id": "java", "group": "required", "title": "Java", "status": "ok",
             "detail": "JDK 25", "hint": null, "fixable": false, "fixed": null, "component": null},
            {"id": "framework", "group": "required", "title": "Framework", "status": "error",
             "detail": "framework.jar missing", "hint": "run install.sh again",
             "fixable": true, "fixed": null, "component": null},
            {"id": "ffmpeg", "group": "optional", "title": "FFmpeg", "status": "warn",
             "detail": "not found", "hint": null, "fixable": false, "fixed": null, "component": null},
            {"id": "cef", "group": "components", "title": "WebView", "status": "info",
             "detail": "not installed", "hint": null, "fixable": false, "fixed": null,
             "component": "cef"}
        ]
    }"#;

    #[test]
    fn reads_the_checks() {
        let report = parse(SAMPLE).unwrap();
        assert_eq!(report.checks.len(), 4);
        let framework = &report.checks[1];
        assert_eq!(framework.group, Group::Required);
        assert_eq!(framework.status, Status::Error);
        assert_eq!(framework.hint.as_deref(), Some("run install.sh again"));
        assert!(framework.fixable);
        assert_eq!(report.checks[0].hint, None);
        assert_eq!(report.checks[3].component, Some("webview"));
        assert!(crate::components::ComponentsPage::has("webview"));
    }

    #[test]
    fn reads_what_fix_did() {
        let json = r#"{"version": "x", "checks": [{"id": "a", "group": "install",
            "title": "A", "status": "ok", "detail": "", "hint": null, "fixable": false,
            "fixed": "recreated the folder", "component": null}]}"#;
        let report = parse(json).unwrap();
        assert_eq!(
            report.checks[0].fixed.as_deref(),
            Some("recreated the folder")
        );
    }

    #[test]
    fn refuses_what_isnt_the_contract() {
        assert!(parse("").is_err());
        assert!(parse("Required\n  ok Java").is_err());
        assert!(parse(r#"{"checks": 3}"#).is_err());
        let bad_status = r#"{"checks": [{"id": "a", "group": "apps", "title": "A",
            "status": "great"}]}"#;
        assert!(
            parse(bad_status)
                .unwrap_err()
                .contains("unknown status great")
        );
        let bad_group = r#"{"checks": [{"id": "a", "group": "misc", "title": "A",
            "status": "ok"}]}"#;
        assert!(parse(bad_group).unwrap_err().contains("unknown group misc"));
    }

    #[test]
    fn groups_in_page_order() {
        let report = parse(SAMPLE).unwrap();
        let groups: Vec<(Group, usize)> = report
            .grouped()
            .into_iter()
            .map(|(g, c)| (g, c.len()))
            .collect();
        assert_eq!(
            groups,
            [
                (Group::Required, 2),
                (Group::Optional, 1),
                (Group::Components, 1)
            ]
        );
    }

    #[test]
    fn sums_up() {
        let mut report = parse(SAMPLE).unwrap();
        assert_eq!(report.summary(), "1 problem, 1 warning");
        assert!(report.fixable());
        report.checks[2].status = Status::Error;
        assert_eq!(report.summary(), "2 problems");
        report
            .checks
            .iter_mut()
            .for_each(|c| c.status = Status::Info);
        assert_eq!(report.summary(), "Everything looks good");
    }
}
