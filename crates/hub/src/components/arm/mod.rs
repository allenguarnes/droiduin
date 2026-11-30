//! The ARM translation component (`components/arm64-bridge`): the translator that runs
//! native code built only for ARM phones, and the ARM system libraries that code needs.
//! Used when ARM translation is on (the Developer page's Experimental section, which links
//! here while the component is missing). For now it is installed from a file, the archive
//! the source tree's `bridge/package.sh` makes (`install`); a download is offered once one is
//! published ([`DOWNLOAD`]). Check its files, remove it; and the credits of what it holds.
//!
//! `DROIDUIN_ARM_COMPONENT_ARCHIVE` names the archive "Install from file…" installs without
//! asking for one (tests). Log lines start with `hub: components`.

mod install;

use std::path::Path;

use gpui::{Context, Entity, PathPromptOptions, SharedString, Window};
use gpui_component::{
    Disableable as _, IconName,
    button::{Button, ButtonVariants as _},
};
use prefix::components::Component;

use super::{
    ComponentsPage,
    card::{ComponentCard, Credit, Status},
};
use crate::{
    prefs::Prefs,
    ui::{self, Row},
};

/// The entry's key: `--page components:arm`.
pub const KEY: &str = "arm";

/// Where the component is downloaded from: nowhere yet (no release is published), so the
/// Download button is disabled.
const DOWNLOAD: Option<&str> = None;

pub struct Arm {
    component: Component,
    prefs: Entity<Prefs>,
    /// The last job's result.
    message: Option<SharedString>,
}

/// What the component holds, with its licenses.
const CREDITS: [Credit; 4] = [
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
];

impl Arm {
    pub fn new(prefix: &prefix::Prefix, prefs: Entity<Prefs>) -> Arm {
        Arm {
            component: prefix.arm64_bridge(),
            prefs,
            message: None,
        }
    }

    fn report(&mut self, result: Result<String, String>) {
        let line = result.unwrap_or_else(|e| format!("Failed: {e}"));
        eprintln!("hub: components: {line}");
        self.message = Some(line.into());
    }

    // shortcut: unpacks and checks on the UI thread (31 MB, well under a second in a release
    // build); move it to a thread with progress, as the other components', when it downloads.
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
        let on = self.prefs.read(cx).store().arm_translation();
        let status = match installed {
            true => Status::Installed,
            false => Status::NotInstalled,
        };
        let mut card = ComponentCard::new(
            KEY,
            "ARM translation",
            "Runs apps, or parts of apps, that were built only for ARM phones by translating \
             their code for this computer. Experimental, and slower than apps built for PCs.",
            status,
            version,
        )
        .row(Row::new("ARM translation").control(ui::muted(
            match on {
                true => "On",
                false => "Off (Developer → Experimental)",
            },
            cx,
        )))
        .action(
            Button::new("arm-install-file")
                .icon(IconName::FolderOpen)
                .label("Install from file…")
                .primary()
                .on_click(cx.listener(|p, _, window, cx| {
                    p.arm.pick_and_install(window, cx);
                    cx.notify();
                })),
        )
        .action(
            Button::new("arm-download")
                .icon(IconName::ArrowDown)
                .label("Download")
                .outline()
                .disabled(DOWNLOAD.is_none())
                .accessibility_label("Download (not available yet)"),
        );
        if installed {
            card = card
                .action(
                    Button::new("arm-verify")
                        .label("Check files")
                        .outline()
                        .on_click(cx.listener(|p, _, _, cx| {
                            p.arm.verify();
                            cx.notify();
                        })),
                )
                .action(
                    Button::new("arm-remove")
                        .label("Remove")
                        .outline()
                        .on_click(cx.listener(|p, _, _, cx| {
                            p.arm.remove();
                            cx.notify();
                        })),
                );
        }
        let message = self.message.clone().or_else(|| {
            DOWNLOAD.is_none().then(|| {
                "No download is published yet: install the archive built from Droiduin's \
                 source (bridge/package.sh)."
                    .into()
            })
        });
        card.message(message).credits(
            "Built from the Android Open Source Project and the Digitalis project's sources.",
            &CREDITS,
        )
    }
}
