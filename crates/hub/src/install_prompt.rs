//! The install prompt: an APK opened with the hub (the desktop's file association, a later
//! `droiduin-hub --install APK`, or "Install APK…") is shown before anything is installed, as
//! Android's package installer asks first. `droiduin inspect` reads it (installing and
//! translating nothing): the app's icon, label, package and version, whether it installs new,
//! updates, reinstalls or downgrades the installed version, the permissions it declares and
//! the file it came from. Install (or Update, …) runs `droiduin install` with the Apps page's
//! progress card; Cancel or Esc drops it. A file that installing would refuse (signed by
//! someone other than the installed app's developer, as Android refuses such an update; a
//! reserved package; native code for other ABIs only) or can't be read says why, with only
//! Cancel. Several files wait in line, one prompt each.
//!
//! `droiduin install` from a terminal still installs without asking.

use std::{
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::atomic::{AtomicU32, Ordering},
};

use crate::{
    apps::AppsPage,
    paths,
    ui::{self, AppIcon, Card, CollapsedSection, Page, Row},
};
use gpui::{
    AppContext as _, Context, IntoElement, ParentElement as _, SharedString, Styled as _, div, img,
    prelude::FluentBuilder as _,
};
use gpui_component::{
    Disableable as _,
    alert::Alert,
    button::{Button, ButtonVariants as _},
    h_flex,
    spinner::Spinner,
    v_flex,
};

/// Up to this many permissions show at once; more go in a collapsed section.
const PERMISSIONS_SHOWN: usize = 6;

/// One APK waiting for the user's answer.
pub struct Prompt {
    pub apk: PathBuf,
    pub state: State,
    /// Where `inspect` writes the APK's icon; removed with the prompt.
    icon: PathBuf,
}

pub enum State {
    Reading,
    Ready(Info),
    /// The file can't be read as an APK (or a bundle): why.
    Failed(SharedString),
}

/// What `droiduin inspect` says about an APK.
#[derive(Debug, Default, PartialEq)]
pub struct Info {
    pub package: String,
    pub version_code: i64,
    pub version_name: String,
    pub label: String,
    pub launchable: bool,
    pub permissions: Vec<String>,
    /// The installed version: code and name.
    pub installed: Option<(i64, String)>,
    /// Why installing it is refused.
    pub refused: Option<String>,
    pub icon: Option<PathBuf>,
}

/// What installing does to the installed version.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Change {
    New,
    Update,
    Reinstall,
    Downgrade,
}

impl Info {
    fn parse(text: &str) -> Info {
        let mut info = Info::default();
        let (mut code, mut name) = (None, None);
        for line in text.lines() {
            let (key, value) = line.split_once(' ').unwrap_or((line, ""));
            match key {
                "package" => info.package = value.to_owned(),
                "version-code" => info.version_code = value.parse().unwrap_or(0),
                "version-name" => info.version_name = value.to_owned(),
                "label" => info.label = value.to_owned(),
                "launchable" => info.launchable = value == "yes",
                "permission" => info.permissions.push(value.to_owned()),
                "installed-version-code" => code = value.parse().ok(),
                "installed-version-name" => name = Some(value.to_owned()),
                "refused" => info.refused = Some(value.to_owned()),
                "icon" => info.icon = Some(PathBuf::from(value)),
                _ => {}
            }
        }
        info.installed = code.map(|c| (c, name.unwrap_or_default()));
        info
    }

    pub fn change(&self) -> Change {
        match self.installed {
            None => Change::New,
            Some((code, _)) if self.version_code > code => Change::Update,
            Some((code, _)) if self.version_code == code => Change::Reinstall,
            Some(_) => Change::Downgrade,
        }
    }

    /// The label, else the package name.
    pub fn name(&self) -> &str {
        match self.label.is_empty() {
            true => &self.package,
            false => &self.label,
        }
    }

    /// Whether the refusal is the signers' (see `droiduin inspect`).
    fn signed_by_someone_else(&self) -> bool {
        self.refused
            .as_deref()
            .is_some_and(|r| r.contains("signatures do not match"))
    }
}

impl Change {
    /// The install button's label.
    pub fn verb(self) -> &'static str {
        match self {
            Change::New => "Install",
            Change::Update => "Update",
            Change::Reinstall => "Reinstall",
            Change::Downgrade => "Downgrade",
        }
    }
}

impl Prompt {
    /// Starts reading `apk`; the page shows the prompt once it is read.
    pub fn start(apk: PathBuf, cx: &mut Context<AppsPage>) -> Prompt {
        static NEXT: AtomicU32 = AtomicU32::new(0);
        let icon = std::env::temp_dir().join(format!(
            "droiduin-hub-{}-{}.icon",
            std::process::id(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        let (file, icon_file) = (apk.clone(), icon.clone());
        cx.spawn(async move |page, cx| {
            let state = cx
                .background_spawn(async move { inspect(&file, &icon_file) })
                .await;
            _ = page.update(cx, |page, cx| page.prompt_read(state, cx));
        })
        .detach();
        Prompt {
            apk,
            state: State::Reading,
            icon,
        }
    }

    pub fn file_name(&self) -> String {
        file_name(&self.apk)
    }
}

impl Drop for Prompt {
    fn drop(&mut self) {
        _ = std::fs::remove_file(&self.icon);
    }
}

pub fn file_name(apk: &Path) -> String {
    apk.file_name()
        .unwrap_or(apk.as_os_str())
        .to_string_lossy()
        .into_owned()
}

/// Runs `droiduin inspect` on `apk` (blocking).
fn inspect(apk: &Path, icon: &Path) -> State {
    let output = Command::new(paths::droiduin())
        .arg("inspect")
        .arg("--icon")
        .arg(icon)
        .arg(apk)
        .stdin(Stdio::null())
        .output();
    match output {
        Ok(out) if out.status.success() => {
            State::Ready(Info::parse(&String::from_utf8_lossy(&out.stdout)))
        }
        Ok(out) => {
            let err = String::from_utf8_lossy(&out.stderr);
            let why = err
                .lines()
                .rev()
                .find(|l| !l.trim().is_empty())
                .map(|l| l.trim_start_matches("droiduin: ").to_owned())
                .unwrap_or_else(|| out.status.to_string());
            State::Failed(why.into())
        }
        Err(e) => State::Failed(e.to_string().into()),
    }
}

/// The prompt's page. Cancel is first and Esc cancels too (the hub's Back); Install runs
/// only on its click.
pub fn page(prompt: &Prompt, cx: &mut Context<AppsPage>) -> Page {
    let file = prompt.file_name();
    let cancel = Button::new("install-cancel")
        .label("Cancel")
        .outline()
        .tooltip("Cancel (Esc)")
        .on_click(cx.listener(|page, _, _, cx| page.cancel_prompt(cx)));
    let info = match &prompt.state {
        State::Reading => {
            return Page::new("install-prompt", "Install app?")
                .description(file)
                .action(cancel)
                .child(
                    h_flex()
                        .gap_3()
                        .child(Spinner::new())
                        .child(ui::muted("Reading the file…", cx)),
                );
        }
        State::Failed(why) => {
            return Page::new("install-prompt", "Can't install this file")
                .description(file.clone())
                .action(cancel)
                .child(Alert::error(
                    "install-failed",
                    format!("{file} isn't an app Droiduin can read: {why}"),
                ));
        }
        State::Ready(info) => info,
    };
    let change = info.change();
    let name = info.name().to_owned();
    let installed = info.installed.as_ref().map(|(_, n)| n.as_str());
    let new = info.version_name.as_str();
    let version = match change {
        Change::New => format!("{new}, a new app."),
        Change::Update => format!("{} → {new}.", installed.unwrap_or_default()),
        Change::Reinstall => format!("{new}, the version already installed."),
        Change::Downgrade => format!(
            "{} → {new}: an older version than the one installed. The app's data may not work \
             with it.",
            installed.unwrap_or_default()
        ),
    };
    let title = match change {
        Change::New => format!("Install {name}?"),
        Change::Update => format!("Update {name}?"),
        Change::Reinstall => format!("Reinstall {name}?"),
        Change::Downgrade => format!("Downgrade {name}?"),
    };
    let refusal = info
        .refused
        .as_ref()
        .map(|why| match info.signed_by_someone_else() {
            true => format!(
                "This file is signed by someone other than the developer of the installed {name}, \
             so it can't update it (Android refuses such updates too). To install it, \
             uninstall {name} first; its data goes with it."
            ),
            false => format!("Droiduin can't install this file: {why}."),
        });
    let icon = match &info.icon {
        Some(path) => img(path.clone())
            .size(gpui::px(56.))
            .flex_shrink_0()
            .into_any_element(),
        None => AppIcon::new(&info.package, &name, 56.).into_any_element(),
    };
    let confirm = Button::new("install-confirm")
        .label(change.verb())
        .primary()
        .disabled(refusal.is_some())
        .on_click(cx.listener(|page, _, _, cx| page.confirm_prompt(cx)));
    let permissions = info
        .permissions
        .iter()
        .map(|p| short_permission(p))
        .collect::<Vec<_>>();
    let permission_card = Card::new().child(ui::block(match permissions.is_empty() {
        true => ui::muted("None.", cx),
        false => v_flex()
            .gap_1()
            .text_sm()
            .children(permissions.iter().map(|p| div().child(p.clone()))),
    }));
    let permission_note = "What the app declares it may use. It gets each only as you allow it, \
                           on its page or when it asks.";
    Page::new("install-prompt", title)
        .icon(icon)
        .description(info.package.clone())
        .action(h_flex().gap_2().child(cancel).child(confirm))
        .when_some(refusal, |page, text| {
            page.child(Alert::error("install-refused", text).title("Can't install"))
        })
        .child(
            Card::new()
                .child(Row::new("Version").description(version))
                .child(Row::new("Type").description(match info.launchable {
                    true => "An app, with an entry in your app menu.",
                    false => "An add-on: no menu entry; another app uses it.",
                }))
                .child(Row::new("File").description(paths::tilde(&prompt.apk))),
        )
        .map(|page| match permissions.len() > PERMISSIONS_SHOWN {
            true => page.child(
                CollapsedSection::new(
                    "install-permissions",
                    format!("Permissions ({})", permissions.len()),
                    permission_note,
                )
                .child(permission_card),
            ),
            false => page.child(
                ui::section(
                    format!("Permissions ({})", permissions.len()),
                    permission_note,
                    cx,
                )
                .child(permission_card),
            ),
        })
}

/// `android.permission.CAMERA` as `CAMERA`; other packages' permissions in full.
fn short_permission(name: &str) -> SharedString {
    name.strip_prefix("android.permission.")
        .unwrap_or(name)
        .to_owned()
        .into()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_what_inspect_prints() {
        let info = Info::parse(
            "package com.example.hello\nversion-code 3\nversion-name 2.0 beta\nlabel Hello \
             World\nlaunchable yes\npermission android.permission.CAMERA\npermission \
             com.example.X\ninstalled-version-code 2\ninstalled-version-name 1.9\nicon /t/i\n",
        );
        assert_eq!(
            info,
            Info {
                package: "com.example.hello".into(),
                version_code: 3,
                version_name: "2.0 beta".into(),
                label: "Hello World".into(),
                launchable: true,
                permissions: vec!["android.permission.CAMERA".into(), "com.example.X".into()],
                installed: Some((2, "1.9".into())),
                refused: None,
                icon: Some("/t/i".into()),
            }
        );
        assert_eq!(info.change(), Change::Update);
        assert_eq!(short_permission(&info.permissions[0]), "CAMERA");
        assert_eq!(short_permission(&info.permissions[1]), "com.example.X");
    }

    #[test]
    fn compares_with_the_installed_version() {
        let with = |installed| Info {
            version_code: 5,
            installed,
            ..Info::default()
        };
        assert_eq!(with(None).change(), Change::New);
        assert_eq!(with(Some((4, String::new()))).change(), Change::Update);
        assert_eq!(with(Some((5, String::new()))).change(), Change::Reinstall);
        assert_eq!(with(Some((6, String::new()))).change(), Change::Downgrade);
        let label = Info {
            package: "p".into(),
            ..Info::default()
        };
        assert_eq!(label.name(), "p");
    }

    #[test]
    fn a_signer_refusal_reads_plainly() {
        let info = Info::parse(
            "package p\nrefused signatures do not match the installed package (update \
             incompatible)\n",
        );
        assert!(info.signed_by_someone_else());
        assert!(!Info::parse("package p\nrefused x\n").signed_by_someone_else());
    }
}
