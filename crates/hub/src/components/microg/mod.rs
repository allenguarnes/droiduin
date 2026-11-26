//! The Google Play services component: microG's GmsCore and Companion, free replacements for
//! Google's, installed as packages (`install`). Before the first download the entry explains
//! in plain words what microG is and what turning it on tells Google, and asks to continue.
//! Download with progress and cancel (cancel works while downloading; installing, which
//! translates the apps, runs to its end), update when this hub pins a newer release (the
//! packages update in place, keeping their data), check the installed APKs, remove (the
//! packages and their data), and the credits of what microG bundles. Once installed, the
//! entry links to the Google Play services page (`crate::play_services`), where its accounts
//! and settings are.
//!
//! Network, disk and `droiduin` work runs on a thread; its progress comes back over a
//! channel. Log lines start with `hub: components`.

mod install;

pub use install::droiduin;

use std::sync::{
    Arc,
    atomic::{AtomicBool, Ordering},
};

use gpui::{Context, ParentElement as _, SharedString, Styled as _, prelude::FluentBuilder as _};
use gpui_component::{
    Disableable as _, IconName, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    progress::Progress as ProgressBar,
    spinner::Spinner,
    v_flex,
};
use prefix::{Prefix, components::Component};

use self::install::{Progress, State};
use super::{
    ComponentsPage, Event,
    card::{ComponentCard, Credit, Status},
    megabytes,
};
use crate::http;

/// The entry's key: `--page components:microg`.
pub const KEY: &str = "microg";

const NAME: &str = "Google Play services (microG)";

/// Shown before the first download, and its confirmation.
const NOTICE: &str = "microG is a free, open-source stand-in for Google Play services, which \
    some apps need for signing in with Google, maps, notifications or license checks. Apps \
    see it as Google Play services: Droiduin shows them Google's signature for this \
    download only, which it checks against microG's own signing key.\n\n\
    microG doesn't register this computer with Google unless you turn on the Google device \
    check afterwards, on the Google Play services page (off by default). Apps that check \
    Play Integrity or SafetyNet may still not work. Push notifications stay off until you \
    turn them on.";

pub struct MicroG {
    prefix: Prefix,
    component: Component,
    download_size: u64,
    /// The notice is showing and waits for Continue.
    confirming: bool,
    job: Option<Job>,
    message: Option<SharedString>,
}

#[derive(Clone, Copy, PartialEq)]
enum JobKind {
    Install,
    Verify,
    Remove,
}

struct Job {
    kind: JobKind,
    progress: Option<Progress>,
    cancel: Arc<AtomicBool>,
}

enum Report {
    Progress(Progress),
    Done(Result<String, String>),
}

/// microG and what its APKs bundle, with their licenses.
const CREDITS: [Credit; 5] = [
    Credit {
        name: "microG Services and Companion",
        by: "microG Project Team",
        license: "Apache-2.0",
        url: "https://github.com/microg/GmsCore/blob/master/LICENSE",
    },
    Credit {
        name: "Cronet (Chromium network stack)",
        by: "The Chromium Authors",
        license: "BSD-3-Clause",
        url: "https://chromium.googlesource.com/chromium/src/+/main/LICENSE",
    },
    Credit {
        name: "MapLibre / Mapbox GL Native",
        by: "MapLibre contributors, Mapbox",
        license: "BSD-2-Clause",
        url: "https://github.com/maplibre/maplibre-native/blob/main/LICENSE.md",
    },
    Credit {
        name: "Conscrypt",
        by: "The Android Open Source Project",
        license: "Apache-2.0",
        url: "https://github.com/google/conscrypt/blob/master/LICENSE",
    },
    Credit {
        name: "OpenCV",
        by: "OpenCV team",
        license: "Apache-2.0",
        url: "https://github.com/opencv/opencv/blob/4.x/LICENSE",
    },
];

impl MicroG {
    pub fn new(prefix: &Prefix) -> MicroG {
        MicroG {
            prefix: prefix.clone(),
            component: install::component(prefix),
            download_size: install::download_size(),
            confirming: false,
            job: None,
            message: None,
        }
    }

    fn run(page: &mut ComponentsPage, kind: JobKind, cx: &mut Context<ComponentsPage>) {
        let m = &mut page.microg;
        if m.job.is_some() {
            return;
        }
        let cancel = Arc::new(AtomicBool::new(false));
        m.confirming = false;
        m.job = Some(Job {
            kind,
            progress: None,
            cancel: cancel.clone(),
        });
        m.message = None;
        cx.notify();
        let (tx, rx) = async_channel::unbounded::<Report>();
        let (prefix, component) = (m.prefix.clone(), m.component.clone());
        std::thread::spawn(move || {
            let result = match kind {
                JobKind::Install => {
                    eprintln!("hub: components: downloading microG {}", install::VERSION);
                    install::install(
                        &prefix,
                        &cancel,
                        &mut |p| _ = tx.send_blocking(Report::Progress(p)),
                        &mut http::open,
                        &mut install::droiduin,
                    )
                    .map(|()| format!("{NAME} installed"))
                }
                JobKind::Verify => install::verify(&prefix, &component)
                    .map(|()| "All files are intact".to_owned())
                    .map_err(|e| format!("{e}. Remove microG and download it again.")),
                JobKind::Remove => install::uninstall(&prefix, &component, &mut install::droiduin)
                    .map(|()| format!("{NAME} removed")),
            };
            _ = tx.send_blocking(Report::Done(result));
        });
        cx.spawn(async move |this, cx| {
            while let Ok(report) = rx.recv().await {
                let alive = this.update(cx, |p, cx| {
                    match report {
                        Report::Progress(progress) => {
                            if let Some(job) = &mut p.microg.job {
                                job.progress = Some(progress);
                            }
                        }
                        Report::Done(result) => p.microg.finished(result),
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

    /// Whether microG's packages are installed (the Google Play services page is offered).
    pub fn installed(&self) -> bool {
        install::state(&self.component) != State::NotInstalled
    }

    fn finished(&mut self, result: Result<String, String>) {
        self.job = None;
        let line = match result {
            Ok(m) => m,
            Err(e) if e == install::CANCELLED => "Download cancelled".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        self.message = Some(line.into());
    }

    pub fn card(&self, cx: &mut Context<ComponentsPage>) -> ComponentCard {
        let state = install::state(&self.component);
        let size = megabytes(self.download_size);
        let busy = self.job.is_some();
        let status = match &state {
            State::Installed => Status::Installed,
            State::Outdated(_) => Status::Outdated,
            State::NotInstalled => Status::NotInstalled,
        };
        let mut card = ComponentCard::new(
            KEY,
            NAME,
            "microG, a free stand-in for Google Play services, for apps that need it.",
            status,
            self.component.current(),
        )
        .size(Some(format!("{size} MB")))
        .notice(match &state {
            _ if self.confirming => Some(NOTICE.into()),
            State::Outdated(v) => Some(
                format!(
                    "A newer version of microG is available ({} replaces {v}).",
                    install::VERSION
                )
                .into(),
            ),
            _ => None,
        });
        let install = |label: String, id: &'static str| {
            Button::new(id)
                .icon(IconName::ArrowDown)
                .label(label)
                .primary()
                .disabled(busy || self.download_size == 0)
                .on_click(cx.listener(|p, _, _, cx| Self::run(p, JobKind::Install, cx)))
        };
        card = match &state {
            State::NotInstalled if self.confirming => card
                .action(install(
                    format!("I understand, download ({size} MB)"),
                    "microg-continue",
                ))
                .action(
                    Button::new("microg-back")
                        .label("Not now")
                        .outline()
                        .on_click(cx.listener(|p, _, _, cx| {
                            p.microg.confirming = false;
                            cx.notify();
                        })),
                ),
            State::NotInstalled => card.action(
                Button::new("microg-download")
                    .icon(IconName::ArrowDown)
                    .label(format!("Download ({size} MB)"))
                    .primary()
                    .disabled(busy || self.download_size == 0)
                    .on_click(cx.listener(|p, _, _, cx| {
                        eprintln!("hub: components: microG notice shown");
                        p.microg.confirming = true;
                        cx.notify();
                    })),
            ),
            State::Outdated(_) => {
                card.action(install(format!("Update ({size} MB)"), "microg-update"))
            }
            State::Installed => card,
        };
        if state != State::NotInstalled {
            card = card
                .action(
                    Button::new("microg-verify")
                        .label("Check files")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|p, _, _, cx| Self::run(p, JobKind::Verify, cx))),
                )
                .action(
                    Button::new("microg-remove")
                        .label("Remove")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|p, _, _, cx| Self::run(p, JobKind::Remove, cx))),
                )
                .action(
                    Button::new("microg-settings")
                        .label("Accounts and settings")
                        .outline()
                        .on_click(cx.listener(|_, _, _, cx| {
                            eprintln!("hub: components: microG's accounts and settings");
                            cx.emit(Event::ShowPlayServices);
                        })),
                );
        }
        let progress = self.job.as_ref().map(|job| {
            let (text, fraction) = match (job.kind, &job.progress) {
                (JobKind::Verify, _) => ("Checking files…".to_owned(), None),
                (JobKind::Remove, _) => ("Removing…".to_owned(), None),
                (JobKind::Install, None) => ("Connecting…".to_owned(), None),
                (JobKind::Install, Some(Progress::Downloading { done, total })) => (
                    format!(
                        "Downloading… {} of {} MB",
                        megabytes(*done),
                        megabytes(*total)
                    ),
                    Some(*done as f32 / (*total).max(1) as f32),
                ),
                (JobKind::Install, Some(Progress::Installing(package))) => {
                    (format!("Installing {package}…"), None)
                }
            };
            let cancellable = job.kind == JobKind::Install
                && !matches!(job.progress, Some(Progress::Installing(_)));
            let cancelling = job.cancel.load(Ordering::Relaxed);
            v_flex()
                .gap_2()
                .when_some(fraction, |d, f| {
                    d.child(
                        ProgressBar::new("microg-progress")
                            .value(f * 100.)
                            .accessibility_label("Download progress"),
                    )
                })
                .child(
                    h_flex()
                        .gap_2()
                        .child(Spinner::new().small())
                        .child(Label::new(text).text_sm())
                        .when(cancellable, |d| {
                            d.child(
                                Button::new("microg-cancel")
                                    .label("Cancel")
                                    .small()
                                    .ghost()
                                    .ml_auto()
                                    .disabled(cancelling)
                                    .on_click(cx.listener(|p, _, _, cx| {
                                        if let Some(job) = &p.microg.job {
                                            eprintln!("hub: components: cancelling");
                                            job.cancel.store(true, Ordering::Relaxed);
                                        }
                                        cx.notify();
                                    })),
                            )
                        }),
                )
        });
        card.progress(progress)
            .message(self.message.clone())
            .credits("Downloaded from microG's releases on GitHub.", &CREDITS)
    }
}
