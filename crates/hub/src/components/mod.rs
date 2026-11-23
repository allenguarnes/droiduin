//! The Components page: the CEF (Chromium) component behind `android.webkit.WebView`, with
//! its status, Install / Update now / Roll back / Uninstall, an update notice, and automatic
//! updates (on by default: WebView shows untrusted web content). When a version is installed,
//! the hub checks the index at start, at most once a day, and installs a newer compatible
//! version itself if automatic updates are on.
//!
//! Network and disk work runs on a thread; its progress comes back over a channel. Log lines
//! start with `hub: components`.

mod index;
mod install;

use std::path::PathBuf;

use gpui::{
    Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window,
    prelude::FluentBuilder as _,
};
use gpui_component::{
    Disableable as _, IconName, Sizable as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    spinner::Spinner,
    switch::Switch,
    tag::Tag,
};
use prefix::{Prefix, components::Component};

use self::{
    index::Build,
    install::{Progress, UpdateState},
};
use crate::{
    paths,
    ui::{self, Card, Page, Row},
};

pub struct ComponentsPage {
    cef: Component,
    helper: PathBuf,
    state: UpdateState,
    /// A newer compatible build than the installed one.
    available: Option<Build>,
    /// What the running job is doing.
    busy: Option<SharedString>,
    /// The last job's error or result.
    message: Option<SharedString>,
}

/// Messages from a job's thread.
enum Report {
    Progress(Progress),
    Found(Option<Build>),
    Done(Result<String, String>),
}

/// What a job does.
#[derive(Clone, Copy, PartialEq)]
enum Job {
    /// Check the index; install if automatic updates are on.
    Check,
    /// Install (or update to) the newest build.
    Install,
}

impl ComponentsPage {
    pub fn new(prefix: &Prefix, cx: &mut Context<Self>) -> ComponentsPage {
        let cef = prefix.cef();
        let state = UpdateState::load(&cef);
        let mut page = ComponentsPage {
            helper: paths::webview_helper(prefix),
            cef,
            state,
            available: None,
            busy: None,
            message: None,
        };
        if page.cef.current().is_some() && page.state.due(install::now()) {
            page.run(Job::Check, cx);
        }
        page
    }

    fn run(&mut self, job: Job, cx: &mut Context<Self>) {
        if self.busy.is_some() {
            return;
        }
        self.busy = Some(Progress::Index.describe().into());
        self.message = None;
        cx.notify();
        let (tx, rx) = async_channel::unbounded::<Report>();
        let cef = self.cef.clone();
        let helper = self.helper.clone();
        let mut state = self.state.clone();
        std::thread::spawn(move || {
            let report = |r| _ = tx.send_blocking(r);
            let result = (|| {
                let url = index::url();
                let api = install::helper_api_version(&helper)?;
                let build = install::newest(&url, api)?;
                state.checked = install::now();
                state.latest = Some(build.version.clone());
                let current = cef.current();
                let newer = install::is_newer(&build, current.as_deref());
                report(Report::Found(newer.then(|| build.clone())));
                let wanted = match job {
                    Job::Install => true,
                    Job::Check => {
                        newer
                            && state.auto
                            && current.is_some()
                            && state.failed.as_deref() != Some(&build.version)
                    }
                };
                if !wanted || !newer {
                    _ = state.save(&cef);
                    return Ok(match newer {
                        true => format!("Version {} is available", build.version),
                        false => "Up to date".to_owned(),
                    });
                }
                eprintln!("hub: components: installing CEF {}", build.version);
                let check = install::helper_check(&helper);
                let installed =
                    install::install(&cef, &build, &url, &check, &|p| report(Report::Progress(p)));
                state.failed = installed.is_err().then(|| build.version.clone());
                _ = state.save(&cef);
                installed?;
                report(Report::Found(None));
                Ok(format!("Installed {}", build.version))
            })();
            report(Report::Done(result));
        });
        cx.spawn(async move |this, cx| {
            while let Ok(report) = rx.recv().await {
                let alive = this.update(cx, |p, cx| {
                    match report {
                        Report::Progress(progress) => p.busy = Some(progress.describe().into()),
                        Report::Found(build) => p.available = build,
                        Report::Done(result) => {
                            let line = match &result {
                                Ok(m) => m.clone(),
                                Err(e) => format!("Failed: {e}"),
                            };
                            eprintln!("hub: components: {line}");
                            p.busy = None;
                            p.message = Some(line.into());
                            p.state = UpdateState::load(&p.cef);
                        }
                    }
                    cx.notify();
                });
                if alive.is_err() {
                    break;
                }
            }
        })
        .detach();
    }

    fn roll_back(&mut self, cx: &mut Context<Self>) {
        let line = match self.cef.roll_back() {
            Ok(v) => format!("Rolled back to {v}"),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        self.message = Some(line.into());
        cx.notify();
    }

    fn uninstall(&mut self, cx: &mut Context<Self>) {
        let line = match install::uninstall(&self.cef) {
            Ok(()) => "Uninstalled".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        self.available = None;
        self.message = Some(line.into());
        cx.notify();
    }

    fn set_auto(&mut self, auto: bool, cx: &mut Context<Self>) {
        self.state.auto = auto;
        if let Err(e) = self.state.save(&self.cef) {
            eprintln!("hub: components: saving update settings failed: {e}");
        }
        eprintln!(
            "hub: components: automatic updates {}",
            if auto { "on" } else { "off" }
        );
        cx.notify();
    }
}

/// "3 hours ago" for a check time.
fn ago(checked: u64) -> String {
    if checked == 0 {
        return "never".into();
    }
    crate::ago::ago(install::now().saturating_sub(checked))
}

impl Render for ComponentsPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let current = self.cef.current();
        let previous = self.cef.previous();
        let busy = self.busy.is_some();
        let installed = current.is_some();
        let value = |v: String| Label::new(v).text_sm();
        let status = match installed {
            true => Tag::success().outline().child("Installed"),
            false => Tag::secondary().child("Not installed"),
        };
        let actions = h_flex()
            .gap_2()
            .flex_wrap()
            .child(
                Button::new("cef-install")
                    .icon(IconName::ArrowDown)
                    .label(if installed { "Update now" } else { "Install" })
                    .primary()
                    .disabled(busy)
                    .on_click(cx.listener(|this, _, _, cx| this.run(Job::Install, cx))),
            )
            .child(
                Button::new("cef-rollback")
                    .label("Roll back")
                    .outline()
                    .disabled(busy || previous.is_none())
                    .on_click(cx.listener(|this, _, _, cx| this.roll_back(cx))),
            )
            .child(
                Button::new("cef-uninstall")
                    .label("Uninstall")
                    .outline()
                    .disabled(busy || !installed)
                    .on_click(cx.listener(|this, _, _, cx| this.uninstall(cx))),
            );
        let section = ui::section(
            "WebView (Chromium)",
            "Apps that show web pages need the Chromium web engine (CEF). Droiduin downloads it \
             from cef-builds.spotifycdn.com and can keep it up to date.",
            cx,
        )
        .when_some(self.available.clone().filter(|_| installed), |d, b| {
            d.child(Alert::info(
                "cef-update",
                format!("Update available: {} (Chromium {})", b.version, b.chromium),
            ))
        })
        .child(
            Card::new()
                .child(Row::new("Status").control(status))
                .child(
                    Row::new("Version")
                        .control(value(current.clone().unwrap_or_else(|| "–".into()))),
                )
                .when_some(previous.clone(), |d, p| {
                    d.child(Row::new("Previous version").control(value(p)))
                })
                .child(Row::new("Last checked").control(value(ago(self.state.checked))))
                .child(
                    Row::new("Update automatically").control(
                        Switch::new("cef-auto")
                            .checked(self.state.auto)
                            .accessibility_label("Update automatically")
                            .on_click(cx.listener(|this, on: &bool, _, cx| this.set_auto(*on, cx))),
                    ),
                ),
        )
        .child(actions)
        .when_some(self.busy.clone(), |d, b| {
            d.child(
                h_flex()
                    .gap_2()
                    .child(Spinner::new().small())
                    .child(Label::new(b).text_sm()),
            )
        })
        .when_some(self.message.clone(), |d, m| d.child(ui::muted(m, cx)));
        Page::new("components-page", "Components")
            .description("Parts that some apps need, downloaded separately.")
            .child(section)
    }
}
