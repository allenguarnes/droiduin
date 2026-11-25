//! The Natural voices component: Kokoro's neural English voices for text-to-speech
//! (`speech::engine::kokoro`). Download with progress and cancel, update when this hub installs
//! a newer version (the old one is then removed: no rollback), check its files, remove; and
//! the credits of what it downloads. When a download finishes and no default engine was
//! chosen, Natural voices become the default; removing them while they are the default goes
//! back to the helper's.
//!
//! Network and disk work runs on a thread; its progress comes back over a channel. Log lines
//! start with `hub: components`.

mod install;

use std::sync::{
    Arc,
    atomic::{AtomicBool, Ordering},
};

use gpui::{
    Context, Entity, ParentElement as _, SharedString, Styled as _, prelude::FluentBuilder as _,
};
use gpui_component::{
    Disableable as _, IconName, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    progress::Progress as ProgressBar,
    spinner::Spinner,
    v_flex,
};
use prefix::components::Component;
use speech::engine::kokoro::{self, component::Progress};

use self::install::State;
use super::{
    ComponentsPage, Event,
    card::{ComponentCard, Credit, Status},
    megabytes,
};
use crate::prefs::Prefs;

/// The entry's key: `--page components:natural`.
pub const KEY: &str = "natural";

pub struct Natural {
    kokoro: Component,
    prefs: Entity<Prefs>,
    /// Bytes a download fetches.
    download_size: u64,
    /// The job running.
    job: Option<Job>,
    /// The last job's result.
    message: Option<SharedString>,
}

#[derive(Clone, Copy, PartialEq)]
enum JobKind {
    Install,
    Verify,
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

/// What a download installs, with its licenses.
const CREDITS: [Credit; 3] = [
    Credit {
        name: "Kokoro-82M",
        by: "hexgrad; ONNX export by onnx-community",
        license: "Apache-2.0",
        url: "https://huggingface.co/hexgrad/Kokoro-82M",
    },
    Credit {
        name: "ONNX Runtime",
        by: "Microsoft",
        license: "MIT",
        url: "https://github.com/microsoft/onnxruntime/blob/main/LICENSE",
    },
    Credit {
        name: "CMU Pronouncing Dictionary",
        by: "Carnegie Mellon University",
        license: "BSD-2-Clause",
        url: "https://github.com/cmusphinx/cmudict/blob/master/LICENSE",
    },
];

/// A download's size in MB, for the Speech page's offer.
pub fn download_megabytes() -> u64 {
    megabytes(kokoro::component::download_size())
}

impl Natural {
    pub fn new(prefix: &prefix::Prefix, prefs: Entity<Prefs>) -> Natural {
        Natural {
            kokoro: kokoro::component(&prefix.root),
            prefs,
            download_size: kokoro::component::download_size(),
            job: None,
            message: None,
        }
    }

    fn edit(&self, cx: &mut Context<ComponentsPage>, f: impl FnOnce(&mut settings::Store)) {
        self.prefs.update(cx, |p, cx| p.edit(cx, f));
    }

    fn run(page: &mut ComponentsPage, kind: JobKind, cx: &mut Context<ComponentsPage>) {
        let n = &mut page.natural;
        if n.job.is_some() {
            return;
        }
        let cancel = Arc::new(AtomicBool::new(false));
        n.job = Some(Job {
            kind,
            progress: None,
            cancel: cancel.clone(),
        });
        n.message = None;
        cx.notify();
        let (tx, rx) = async_channel::unbounded::<Report>();
        let component = n.kokoro.clone();
        std::thread::spawn(move || {
            let result = match kind {
                JobKind::Install => {
                    eprintln!(
                        "hub: components: downloading Natural voices {}",
                        kokoro::component::VERSION
                    );
                    install::install(&component, cancel, &mut |p| {
                        _ = tx.send_blocking(Report::Progress(p));
                    })
                    .map(|replaced| {
                        if let Some(v) = replaced {
                            eprintln!("hub: components: removed Natural voices {v}");
                        }
                        "Natural voices installed".to_owned()
                    })
                }
                JobKind::Verify => match component.current_dir() {
                    Some(dir) => install::verify(dir)
                        .map(|()| "All files are intact".to_owned())
                        .map_err(|e| format!("{e}. Remove the voices and download them again.")),
                    None => Err("not installed".into()),
                },
            };
            _ = tx.send_blocking(Report::Done(result));
        });
        cx.spawn(async move |this, cx| {
            while let Ok(report) = rx.recv().await {
                let alive = this.update(cx, |p, cx| {
                    match report {
                        Report::Progress(progress) => {
                            if let Some(job) = &mut p.natural.job {
                                job.progress = Some(progress);
                            }
                        }
                        Report::Done(result) => p.natural.finished(kind, result, cx),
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

    fn finished(
        &mut self,
        kind: JobKind,
        result: Result<String, String>,
        cx: &mut Context<ComponentsPage>,
    ) {
        self.job = None;
        let line = match &result {
            Ok(m) => m.clone(),
            Err(e) if e == install::CANCELLED => "Download cancelled".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        self.message = Some(line.into());
        if kind == JobKind::Install && result.is_ok() {
            if self.prefs.read(cx).store().tts_engine().is_none() {
                eprintln!("hub: components: Natural voices are now the default");
                self.edit(cx, |s| s.set_tts_engine(Some(kokoro::ID)));
            }
            cx.emit(Event::NaturalVoicesChanged);
        }
    }

    fn cancel(&mut self) {
        if let Some(job) = &self.job {
            eprintln!("hub: components: cancelling");
            job.cancel.store(true, Ordering::Relaxed);
        }
    }

    fn remove(&mut self, cx: &mut Context<ComponentsPage>) {
        let line = match self.kokoro.remove_all() {
            Ok(()) => "Natural voices removed".to_owned(),
            Err(e) => format!("Failed: {e}"),
        };
        eprintln!("hub: components: {line}");
        if self.prefs.read(cx).store().tts_engine() == Some(kokoro::ID) {
            // Back to the first engine the helper has, and Natural voices become the default
            // again when downloaded again.
            self.edit(cx, |s| s.set_tts_engine(None));
        }
        self.message = Some(line.into());
        cx.emit(Event::NaturalVoicesChanged);
    }

    pub fn card(&self, cx: &mut Context<ComponentsPage>) -> ComponentCard {
        let state = install::state(&self.kokoro);
        let size = megabytes(self.download_size);
        let busy = self.job.is_some();
        let status = match &state {
            State::Installed => Status::Installed,
            State::Outdated(_) => Status::Outdated,
            State::NotInstalled => Status::NotInstalled,
        };
        let mut card = ComponentCard::new(
            KEY,
            "Natural voices",
            "Kokoro's neural English voices for apps that read aloud, run on this computer's \
             processor: what apps read aloud never leaves it.",
            status,
            self.kokoro.current(),
        )
        .size(Some(format!("{size} MB")))
        .notice(match &state {
            State::Outdated(v) => Some(
                format!(
                    "A newer version of the Natural voices is available ({} replaces {v}).",
                    kokoro::component::VERSION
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
            State::NotInstalled => {
                card.action(install(format!("Download ({size} MB)"), "tts-download"))
            }
            State::Outdated(_) => card.action(install(format!("Update ({size} MB)"), "tts-update")),
            State::Installed => card,
        };
        if state != State::NotInstalled {
            card = card
                .action(
                    Button::new("tts-verify")
                        .label("Check files")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|p, _, _, cx| Self::run(p, JobKind::Verify, cx))),
                )
                .action(
                    Button::new("tts-remove")
                        .label("Remove")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|p, _, _, cx| {
                            p.natural.remove(cx);
                            cx.notify();
                        })),
                );
        }
        let progress = self.job.as_ref().map(|job| {
            let (text, fraction) = match (job.kind, job.progress) {
                (JobKind::Verify, _) => ("Checking files…".to_owned(), None),
                (JobKind::Install, None) => ("Connecting…".to_owned(), None),
                (JobKind::Install, Some(p)) => (
                    format!(
                        "Downloading… {} of {} MB",
                        megabytes(p.done),
                        megabytes(p.total)
                    ),
                    Some(p.done as f32 / p.total.max(1) as f32),
                ),
            };
            let cancelling = job.cancel.load(Ordering::Relaxed);
            v_flex()
                .gap_2()
                .when_some(fraction, |d, f| {
                    d.child(
                        ProgressBar::new("tts-progress")
                            .value(f * 100.)
                            .accessibility_label("Download progress"),
                    )
                })
                .child(
                    h_flex()
                        .gap_2()
                        .child(Spinner::new().small())
                        .child(Label::new(text).text_sm())
                        .when(job.kind == JobKind::Install, |d| {
                            d.child(
                                Button::new("tts-cancel")
                                    .label("Cancel")
                                    .small()
                                    .ghost()
                                    .ml_auto()
                                    .disabled(cancelling)
                                    .on_click(cx.listener(|p, _, _, cx| {
                                        p.natural.cancel();
                                        cx.notify();
                                    })),
                            )
                        }),
                )
        });
        card.progress(progress)
            .message(self.message.clone())
            .credits(
                "Downloaded from Hugging Face, GitHub and the Python Package Index.",
                &CREDITS,
            )
    }
}
