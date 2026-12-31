//! The ARM translation component (`components/arm64-bridge`): the translator that runs
//! native code built only for ARM phones, and the ARM system libraries that code needs.
//! Used when ARM translation is on (the default; the Advanced page's ARM translation section
//! turns it off, and links here). A release build downloads the archive published
//! with it ([`download`]: progress and cancel, checked against the SHA-256 and size the hub
//! carries); any build can build it on this computer ([`build`]: `droiduin component build
//! arm64-bridge`, with its progress and output) or install it from a file, the archive the
//! source tree's `bridge/package.sh` makes (`prefix::arm64_bridge`, which a download goes
//! through too). Check its files, remove it; and the credits of what it holds. An installed
//! version older than this Droiduin's ([`newer`]) is shown as outdated.
//!
//! `DROIDUIN_ARM_COMPONENT_ARCHIVE` names the archive "Install from file…" installs without
//! asking for one, `DROIDUIN_ARM_COMPONENT_DOWNLOAD` the archive Download fetches
//! ([`download`]), and `DROIDUIN_ARM_BUILD_STANDIN` (read by the command) a script the build
//! runs instead of the real one (tests). Log lines start with `hub: components`.

mod build;
mod download;

use std::{
    collections::VecDeque,
    path::Path,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
};

use gpui::{
    Context, ParentElement as _, PathPromptOptions, SharedString, Styled as _, Window, div,
    prelude::FluentBuilder as _,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, IconName, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    progress::Progress as ProgressBar,
    spinner::Spinner,
    v_flex,
};
use prefix::{arm64_bridge as install, components::Component};

use super::{
    ComponentsPage,
    card::{ComponentCard, Credit, Status},
    megabytes,
    webview::numbers,
};
use crate::http;

/// The entry's key: `--page components:arm`.
pub const KEY: &str = "arm";

/// The packaging script of the component this Droiduin's Download and Build install.
const PACKAGE: &str = include_str!("../../../../../bridge/package.sh");

/// This Droiduin's version of the component, when it is newer than the `installed` one.
pub fn newer(installed: &str) -> Option<&'static str> {
    let ours = PACKAGE.lines().find_map(|l| l.strip_prefix("VERSION="))?;
    (numbers(ours) > numbers(installed)).then_some(ours)
}

pub struct Arm {
    component: Component,
    /// What Download fetches; `None` in a build from source.
    download: Option<download::Published>,
    /// The running download.
    downloading: Option<Downloading>,
    /// The last job's result.
    message: Option<SharedString>,
    /// The running build.
    building: Option<Building>,
    /// The last lines of the running or last failed build's output.
    log: VecDeque<SharedString>,
}

struct Building {
    pid: u32,
    /// Its current step (the command's last `== <step>` line).
    step: SharedString,
    cancelled: bool,
}

struct Downloading {
    /// Bytes downloaded.
    done: u64,
    cancel: Arc<AtomicBool>,
}

/// How many of the build's last output lines are shown.
const LOG_LINES: usize = 12;

/// What the component holds, with its licenses.
const CREDITS: [Credit; 5] = [
    Credit {
        name: "Berberis",
        by: "The Android Open Source Project; maintained by the Digitalis project",
        license: "Apache-2.0",
        url: "https://android.googlesource.com/platform/frameworks/libs/binary_translation/+/refs/heads/main/LICENSE",
    },
    Credit {
        name: "Android system libraries for ARM (bionic and others)",
        by: "The Android Open Source Project; built by the Digitalis project",
        license: "Apache-2.0 and others",
        url: "https://source.android.com/license",
    },
    Credit {
        name: "libc++",
        by: "LLVM Project",
        license: "Apache-2.0 WITH LLVM-exception",
        url: "https://github.com/llvm/llvm-project/blob/main/libcxx/LICENSE.TXT",
    },
    Credit {
        name: "{fmt}",
        by: "Victor Zverovich and contributors",
        license: "MIT",
        url: "https://github.com/fmtlib/fmt/blob/master/LICENSE",
    },
    Credit {
        name: "Vulkan registry (the Vulkan proxy's type descriptions)",
        by: "The Khronos Group Inc.",
        license: "Apache-2.0 OR MIT",
        url: "https://github.com/KhronosGroup/Vulkan-Headers/blob/main/LICENSE.md",
    },
];

impl Arm {
    pub fn new(prefix: &prefix::Prefix) -> Arm {
        Arm {
            component: prefix.arm64_bridge(),
            download: download::published(),
            downloading: None,
            message: None,
            building: None,
            log: VecDeque::new(),
        }
    }

    fn busy(&self) -> bool {
        self.building.is_some() || self.downloading.is_some()
    }

    fn download(page: &mut ComponentsPage, cx: &mut Context<ComponentsPage>) {
        let arm = &mut page.arm;
        let Some(published) = arm.download.clone().filter(|_| !arm.busy()) else {
            return;
        };
        eprintln!(
            "hub: components: downloading ARM translation from {}",
            published.url
        );
        let cancel = Arc::new(AtomicBool::new(false));
        arm.downloading = Some(Downloading {
            done: 0,
            cancel: cancel.clone(),
        });
        arm.message = None;
        arm.log.clear();
        let (tx, rx) = async_channel::unbounded::<Result<u64, Result<String, String>>>();
        let component = arm.component.clone();
        std::thread::spawn(move || {
            let result = download::install(
                &component,
                &published,
                &cancel,
                &mut |n| _ = tx.send_blocking(Ok(n)),
                &mut http::open,
            );
            _ = tx.send_blocking(Err(result));
        });
        cx.spawn(async move |this, cx| {
            while let Ok(report) = rx.recv().await {
                let alive = this.update(cx, |p, cx| {
                    let arm = &mut p.arm;
                    match report {
                        Ok(n) => {
                            if let Some(d) = &mut arm.downloading {
                                d.done = n;
                            }
                        }
                        Err(result) => {
                            arm.downloading = None;
                            arm.report(match result {
                                Ok(version) => Ok(format!("ARM translation {version} installed")),
                                Err(e) if e == http::CANCELLED => Ok("Download cancelled".into()),
                                Err(e) => Err(e),
                            });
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
        cx.notify();
    }

    fn cancel_download(&mut self) {
        if let Some(d) = &self.downloading {
            eprintln!("hub: components: cancelling the ARM translation download");
            d.cancel.store(true, Ordering::Relaxed);
        }
    }

    fn build(page: &mut ComponentsPage, cx: &mut Context<ComponentsPage>) {
        let arm = &mut page.arm;
        if arm.busy() {
            return;
        }
        eprintln!("hub: components: building ARM translation");
        let (pid, reports) = match build::start() {
            Ok(started) => started,
            Err(e) => return arm.report(Err(format!("couldn't start the build: {e}"))),
        };
        arm.building = Some(Building {
            pid,
            step: "Starting".into(),
            cancelled: false,
        });
        arm.message = None;
        arm.log.clear();
        cx.spawn(async move |this, cx| {
            while let Ok(report) = reports.recv().await {
                let alive = this.update(cx, |p, cx| {
                    let arm = &mut p.arm;
                    match report {
                        build::Report::Line(line) => {
                            if let (Some(step), Some(b)) =
                                (line.strip_prefix("== "), &mut arm.building)
                            {
                                b.step = step.to_owned().into();
                            }
                            if arm.log.len() == LOG_LINES {
                                arm.log.pop_front();
                            }
                            arm.log.push_back(line.into());
                        }
                        build::Report::Done(result) => {
                            let cancelled = arm.building.take().is_some_and(|b| b.cancelled);
                            match (result, cancelled) {
                                (Ok(line), _) => {
                                    arm.log.clear();
                                    arm.report(Ok(line));
                                }
                                (Err(_), true) => arm.report(Ok("Build cancelled".into())),
                                (Err(e), false) => arm.report(Err(e)),
                            }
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
        cx.notify();
    }

    fn cancel_build(&mut self) {
        if let Some(b) = &mut self.building {
            eprintln!("hub: components: cancelling the ARM translation build");
            b.cancelled = true;
            build::cancel(b.pid);
        }
    }

    fn report(&mut self, result: Result<String, String>) {
        let line = result.unwrap_or_else(|e| format!("Failed: {e}"));
        eprintln!("hub: components: {line}");
        self.message = Some(line.into());
    }

    // shortcut: unpacks and checks on the UI thread (31 MB, well under a second in a release
    // build); Download installs on its own thread.
    fn install(&mut self, archive: &Path) {
        eprintln!("hub: components: installing ARM translation from a file");
        let result = install::install(&self.component, archive)
            .map(|version| format!("ARM translation {version} installed"));
        self.report(result);
    }

    fn pick_and_install(&mut self, window: &mut Window, cx: &mut Context<ComponentsPage>) {
        if let Some(archive) =
            std::env::var_os("DROIDUIN_ARM_COMPONENT_ARCHIVE").filter(|p| !p.is_empty())
        {
            return self.install(Path::new(&archive));
        }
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
            let Some(archive) = paths.into_iter().next() else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                p.arm.install(&archive);
                cx.notify();
            });
        })
        .detach();
    }

    fn verify(&mut self) {
        let result = match self.component.current_dir() {
            Some(dir) => install::verify(&dir)
                .map(|()| "All files are intact".to_owned())
                .map_err(|e| format!("{e}. Remove the component and install it again.")),
            None => Err("not installed".into()),
        };
        self.report(result);
    }

    fn remove(&mut self) {
        let result = (self.component.remove_all())
            .map(|()| "ARM translation removed".to_owned())
            .map_err(|e| e.to_string());
        self.report(result);
    }

    pub fn card(&self, cx: &mut Context<ComponentsPage>) -> ComponentCard {
        let version = self.component.current();
        let installed = version.is_some();
        let busy = self.busy();
        let update = version.as_deref().and_then(newer);
        let status = match (installed, update) {
            (_, Some(_)) => Status::Outdated,
            (true, None) => Status::Installed,
            (false, None) => Status::NotInstalled,
        };
        let mut card = ComponentCard::new(
            KEY,
            "ARM translation",
            "Runs apps, or parts of apps, that were built only for 64-bit ARM phones by \
             translating their code for this computer. They may be slightly slower than apps \
             built for PCs (x86_64).",
            status,
            version,
        )
        .size((self.download.as_ref()).map(|d| format!("{} MB", megabytes(d.size).max(1))))
        .notice(update.map(|v| format!("Update available: {v}").into()))
        .action(
            Button::new("arm-build")
                .icon(IconName::Settings)
                .label("Build ARM translation")
                .when(self.download.is_none(), |b| b.primary())
                .when(self.download.is_some(), |b| b.outline())
                .disabled(busy)
                .tooltip("Builds it on this computer from its pinned sources (a few minutes)")
                .on_click(cx.listener(|p, _, _, cx| Self::build(p, cx))),
        )
        .action(
            Button::new("arm-install-file")
                .icon(IconName::FolderOpen)
                .label("Install from file…")
                .outline()
                .disabled(busy)
                .on_click(cx.listener(|p, _, window, cx| {
                    p.arm.pick_and_install(window, cx);
                    cx.notify();
                })),
        )
        .action(match &self.download {
            Some(d) => Button::new("arm-download")
                .icon(IconName::ArrowDown)
                .label(format!(
                    "{} ({} MB)",
                    if update.is_some() {
                        "Update"
                    } else {
                        "Download"
                    },
                    megabytes(d.size).max(1)
                ))
                .primary()
                .disabled(busy)
                .on_click(cx.listener(|p, _, _, cx| Self::download(p, cx))),
            None => Button::new("arm-download")
                .icon(IconName::ArrowDown)
                .label("Download")
                .outline()
                .disabled(true)
                .accessibility_label("Download (not available in this build)"),
        });
        if installed {
            card = card
                .action(
                    Button::new("arm-verify")
                        .label("Check files")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|p, _, _, cx| {
                            p.arm.verify();
                            cx.notify();
                        })),
                )
                .action(
                    Button::new("arm-remove")
                        .label("Remove")
                        .outline()
                        .disabled(busy)
                        .on_click(cx.listener(|p, _, _, cx| {
                            p.arm.remove();
                            cx.notify();
                        })),
                );
        }
        let message = self.message.clone().or_else(|| {
            (self.download.is_none() && !busy).then(|| {
                "This build of Droiduin, made from source, has no download: build it on this \
                 computer (a few minutes; it needs clang, LLVM, make, Python 3, zstd, git, curl \
                 and patch, and downloads its pinned sources), or install an archive made from \
                 Droiduin's source (bridge/package.sh). Droiduin's release packages download it."
                    .into()
            })
        });
        let downloading = self.downloading.as_ref().map(|d| {
            let total = self.download.as_ref().map_or(0, |p| p.size);
            let (text, cancellable) = match d.done {
                done if done >= total => ("Installing…".to_owned(), false),
                done => (
                    format!(
                        "Downloading… {} of {} MB",
                        megabytes(done),
                        megabytes(total).max(1)
                    ),
                    !d.cancel.load(Ordering::Relaxed),
                ),
            };
            v_flex()
                .gap_2()
                .child(
                    ProgressBar::new("arm-download-progress")
                        .value(d.done as f32 * 100. / total.max(1) as f32)
                        .accessibility_label("Download progress"),
                )
                .child(
                    h_flex()
                        .gap_2()
                        .child(Spinner::new().small())
                        .child(Label::new(text).text_sm())
                        .when(cancellable, |d| {
                            d.child(
                                Button::new("arm-download-cancel")
                                    .label("Cancel")
                                    .small()
                                    .ghost()
                                    .ml_auto()
                                    .on_click(cx.listener(|p, _, _, cx| {
                                        p.arm.cancel_download();
                                        cx.notify();
                                    })),
                            )
                        }),
                )
        });
        let progress = self.building.as_ref().map(|b| {
            let can_cancel = !b.cancelled && &*b.step != "Installing";
            h_flex()
                .gap_2()
                .child(Spinner::new().small())
                .child(Label::new(format!("{}…", b.step)).text_sm())
                .when(can_cancel, |d| {
                    d.child(
                        Button::new("arm-build-cancel")
                            .label("Cancel")
                            .small()
                            .ghost()
                            .ml_auto()
                            .on_click(cx.listener(|p, _, _, cx| {
                                p.arm.cancel_build();
                                cx.notify();
                            })),
                    )
                })
        });
        let log = (!self.log.is_empty()).then(|| {
            let theme = cx.theme();
            v_flex()
                .px_4()
                .py_2()
                .rounded(theme.radius)
                .bg(theme.muted)
                .font_family(theme.mono_font_family.clone())
                .text_xs()
                .children(self.log.iter().map(|l| div().child(l.clone())))
        });
        let progress = match (downloading, progress, log) {
            (None, None, None) => None,
            (d, p, l) => Some(v_flex().gap_2().children(d).children(p).children(l)),
        };
        card.progress(progress).message(message).credits(
            "Built from the Android Open Source Project and the Digitalis project's sources.",
            &CREDITS,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_an_older_version_is_outdated() {
        let ours = newer("0.0.1").unwrap();
        assert!(prefix::components::valid_version(ours), "{ours}");
        assert_eq!(newer(ours), None);
        assert_eq!(newer("999.0.0+local"), None);
    }
}
