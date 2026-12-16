//! The WebView component: the CEF (Chromium) build behind `android.webkit.WebView`, with
//! Install / Update now / Roll back / Uninstall, an update notice, and automatic updates (on
//! by default: WebView shows untrusted web content). When a version is installed, the hub
//! checks the index at start, at most once a day, and installs a newer compatible version
//! itself if automatic updates are on.
//!
//! Network and disk work runs on a thread; its progress comes back over a channel. Log lines
//! start with `hub: components`.

mod index;

pub(super) use index::numbers;
mod install;

use std::path::PathBuf;

use gpui::{Context, ParentElement as _, SharedString, Styled as _};
use gpui_component::{
    Disableable as _, IconName, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    spinner::Spinner,
    switch::Switch,
};
use prefix::{Prefix, components::Component};

use self::{
    index::Build,
    install::{Progress, UpdateState},
};
use super::{
    ComponentsPage,
    card::{ComponentCard, Credit, Status},
    megabytes,
};
use crate::{paths, ui::Row};

/// The entry's key: `--page components:webview`.
pub const KEY: &str = "webview";

pub struct WebView {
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

/// What a download installs, with its licenses.
const CREDITS: [Credit; 2] = [
    Credit {
        name: "Chromium Embedded Framework",
        by: "Marshall A. Greenblatt and the CEF authors",
        license: "BSD-3-Clause",
        url: "https://github.com/chromiumembedded/cef/blob/master/LICENSE.txt",
    },
    Credit {
        name: "Chromium",
        by: "The Chromium Authors",
        license: "BSD-3-Clause and others",
        url: "https://chromium.googlesource.com/chromium/src/+/main/LICENSE",
    },
];

impl WebView {
    pub fn new(prefix: &Prefix) -> WebView {
        let cef = prefix.cef();
        let state = UpdateState::load(&cef);
        WebView {
            helper: paths::webview_helper(prefix),
            cef,
            state,
            available: None,
            busy: None,
            message: None,
        }
    }

    /// Checks for updates at start, when one is installed and a check is due.
    pub fn start(page: &mut ComponentsPage, cx: &mut Context<ComponentsPage>) {
        let w = &page.webview;
        if w.cef.current().is_some() && w.state.due(install::now()) {
            Self::run(page, Job::Check, cx);
        }
    }

    fn run(page: &mut ComponentsPage, job: Job, cx: &mut Context<ComponentsPage>) {
        let w = &mut page.webview;
        if w.busy.is_some() {
            return;
        }
        w.busy = Some(Progress::Index.describe().into());
        w.message = None;
        cx.notify();
        let (tx, rx) = async_channel::unbounded::<Report>();
        let cef = w.cef.clone();
        let helper = w.helper.clone();
        let mut state = w.state.clone();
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
                    let w = &mut p.webview;
                    match report {
                        Report::Progress(progress) => w.busy = Some(progress.describe().into()),
                        Report::Found(build) => w.available = build,
                        Report::Done(result) => {
                            let line = match &result {
                                Ok(m) => m.clone(),
                                Err(e) => format!("Failed: {e}"),
                            };
                            eprintln!("hub: components: {line}");
                            w.busy = None;
                            w.message = Some(line.into());
                            w.state = UpdateState::load(&w.cef);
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

    fn roll_back(&mut self) {
        let line = match self.cef.roll_back() {
            Ok(v) => format!("Rolled back to {v}"),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        self.message = Some(line.into());
    }

    fn uninstall(&mut self) {
        let line = match self.cef.remove_all() {
            Ok(()) => "Uninstalled".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        self.available = None;
        self.message = Some(line.into());
    }

    fn set_auto(&mut self, auto: bool) {
        self.state.auto = auto;
        if let Err(e) = self.state.save(&self.cef) {
            eprintln!("hub: components: saving update settings failed: {e}");
        }
        eprintln!(
            "hub: components: automatic updates {}",
            if auto { "on" } else { "off" }
        );
    }

    pub fn card(&self, cx: &mut Context<ComponentsPage>) -> ComponentCard {
        let current = self.cef.current();
        let previous = self.cef.previous();
        let busy = self.busy.is_some();
        let installed = current.is_some();
        let available = self.available.clone().filter(|_| installed);
        let value = |id: &'static str, v: String| Label::new(v).id(id).text_sm();
        let status = match (installed, &available) {
            (false, _) => Status::NotInstalled,
            (true, None) => Status::Installed,
            (true, Some(_)) => Status::Outdated,
        };
        let progress = self.busy.clone().map(|b| {
            h_flex()
                .gap_2()
                .child(Spinner::new().small())
                .child(Label::new(b).text_sm())
        });
        ComponentCard::new(
            KEY,
            "WebView (Chromium)",
            "Apps that show web pages need the Chromium web engine (CEF). Droiduin downloads it \
             from cef-builds.spotifycdn.com and can keep it up to date.",
            status,
            current,
        )
        .size(
            self.available
                .as_ref()
                .filter(|b| b.size > 0)
                .map(|b| format!("{} MB", megabytes(b.size))),
        )
        .notice(
            available.map(|b| {
                format!("Update available: {} (Chromium {})", b.version, b.chromium).into()
            }),
        )
        .row(
            previous
                .clone()
                .map(|p| Row::new("Previous version").control(value("previous", p))),
        )
        .row(Row::new("Last checked").control(value("checked", ago(self.state.checked))))
        .row(
            Row::new("Update automatically").control(
                Switch::new("cef-auto")
                    .checked(self.state.auto)
                    .accessibility_label("Update automatically")
                    .on_click(cx.listener(|p, on: &bool, _, cx| {
                        p.webview.set_auto(*on);
                        cx.notify();
                    })),
            ),
        )
        .action(
            Button::new("cef-install")
                .icon(IconName::ArrowDown)
                .label(if installed { "Update now" } else { "Install" })
                .primary()
                .disabled(busy)
                .on_click(cx.listener(|p, _, _, cx| Self::run(p, Job::Install, cx))),
        )
        .action(
            Button::new("cef-rollback")
                .label("Roll back")
                .outline()
                .disabled(busy || previous.is_none())
                .on_click(cx.listener(|p, _, _, cx| {
                    p.webview.roll_back();
                    cx.notify();
                })),
        )
        .action(
            Button::new("cef-uninstall")
                .label("Uninstall")
                .outline()
                .disabled(busy || !installed)
                .on_click(cx.listener(|p, _, _, cx| {
                    p.webview.uninstall();
                    cx.notify();
                })),
        )
        .progress(progress)
        .message(self.message.clone())
        .credits("Downloaded from cef-builds.spotifycdn.com.", &CREDITS)
    }
}

/// "3 hours ago" for a check time.
fn ago(checked: u64) -> String {
    if checked == 0 {
        return "never".into();
    }
    crate::ago::ago(install::now().saturating_sub(checked))
}
