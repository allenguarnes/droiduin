//! The install prompt: an APK opened with the hub (the desktop's file association, a later
//! `droiduin-hub --install APK`, or "Install APK…") is shown before anything is installed, as
//! Android's package installer asks first. `droiduin inspect` reads it (installing and
//! translating nothing): the app's icon, label, package and version, whether it installs new,
//! updates, reinstalls or downgrades the installed version, what its native code would run as
//! (`native_code`: for a bundle, the splits chosen for this PC), the permissions it declares
//! and the file it came from. Install (or Update, …) runs `droiduin install` with the Apps page's
//! progress card; Cancel or Esc drops it. A file that installing would refuse (a reserved
//! package; native code for other ABIs only, or incomplete for this PC: it needs ARM
//! translation) or can't be read says why, with only Cancel.
//! Several files wait in line, one prompt each.
//!
//! An app that ships a protection library (anti-tamper, app shielding) shows a notice that
//! its terms of service may not allow running it here (`protection`).
//!
//! Signatures: an unsigned file shows a warning, and still installs with one click. A file
//! whose signature doesn't verify (changed after it was signed) installs only as unsigned
//! (`install --as-unsigned`), and an update signed by someone other than the installed app's
//! developer only replacing it and keeping its data (`install --replace-signers`). Each such
//! [`Risk`] takes two steps ([`Step`]): the prompt explains it, with Continue… instead of
//! Install; then a final confirmation restates it, with Cancel focused and a danger button
//! naming the action. Esc cancels at any step.
//!
//! `droiduin install` from a terminal still installs without asking.

use std::{
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::atomic::{AtomicU32, Ordering},
};

use crate::{
    apps::AppsPage,
    native_code::Planned,
    paths,
    ui::{self, AppIcon, Card, CollapsedSection, Page, Row},
};
use gpui::{
    AppContext as _, Context, FocusHandle, IntoElement, ParentElement as _, SharedString,
    Styled as _, Window, div, img, prelude::FluentBuilder as _,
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
    step: Step,
    /// The Cancel button's, focused on a final confirmation.
    cancel_focus: FocusHandle,
}

pub enum State {
    Reading,
    Ready(Box<Info>),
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
    pub signature: Signature,
    /// The installed package has other signers.
    pub signers_differ: bool,
    pub icon: Option<PathBuf>,
    /// What the app's native code would run as.
    pub native_code: Option<Planned>,
    /// The protection libraries it ships, by product (`protection`).
    pub protection: Vec<String>,
}

/// The APK's signature, as `droiduin inspect` checked it.
#[derive(Debug, Default, Clone, PartialEq)]
pub enum Signature {
    #[default]
    Verified,
    Unsigned,
    /// It doesn't verify: why (for the log).
    Broken(String),
}

/// A risk the user takes only after both steps of its confirmation.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Risk {
    /// Install a file whose signature doesn't verify as unsigned.
    AsUnsigned,
    /// Replace an app signed by someone else, keeping its data.
    ReplaceSigners,
}

/// Where the prompt is.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Step {
    /// What installing does, and its risks explained.
    Review,
    /// The final confirmation of one risk.
    Confirm(Risk),
    /// Everything confirmed: install.
    Install,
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
                "signature" => {
                    info.signature = match value.split_once(' ').unwrap_or((value, "")) {
                        ("unsigned", _) => Signature::Unsigned,
                        ("broken", why) => Signature::Broken(why.to_owned()),
                        _ => Signature::Verified,
                    }
                }
                "signers-differ" => info.signers_differ = value == "yes",
                "icon" => info.icon = Some(PathBuf::from(value)),
                "native-code" => info.native_code = Planned::parse(value),
                "protection" => info.protection = crate::protection::parse(value),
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

    /// The risks installing it takes, in the order they are confirmed.
    pub fn risks(&self) -> Vec<Risk> {
        let broken = matches!(self.signature, Signature::Broken(_));
        [
            (broken, Risk::AsUnsigned),
            (self.signers_differ, Risk::ReplaceSigners),
        ]
        .into_iter()
        .filter_map(|(taken, risk)| taken.then_some(risk))
        .collect()
    }

    /// The signature and protection notes for the hub's log: empty, or `, unsigned` and the
    /// like.
    pub fn notes(&self) -> String {
        let mut notes = String::new();
        match &self.signature {
            Signature::Verified => {}
            Signature::Unsigned => notes.push_str(", unsigned"),
            Signature::Broken(why) => notes.push_str(&format!(", broken signature: {why}")),
        }
        if self.signers_differ {
            notes.push_str(", signers differ");
        }
        if !self.protection.is_empty() {
            notes.push_str(&format!(", protection: {}", self.protection.join(", ")));
        }
        notes
    }
}

impl Risk {
    /// The `droiduin install` flag that takes it.
    fn flag(self) -> &'static str {
        match self {
            Risk::AsUnsigned => "--as-unsigned",
            Risk::ReplaceSigners => "--replace-signers",
        }
    }
}

impl Step {
    /// The step after this one, for a file with `risks`.
    fn next(self, risks: &[Risk]) -> Step {
        let after = match self {
            Step::Review => 0,
            Step::Confirm(risk) => risks.iter().position(|r| *r == risk).map_or(0, |i| i + 1),
            Step::Install => return Step::Install,
        };
        risks
            .get(after)
            .map_or(Step::Install, |r| Step::Confirm(*r))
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
            step: Step::Review,
            cancel_focus: cx.focus_handle(),
        }
    }

    /// The prompt's main button (Install, Continue…, or a final confirmation's): its next
    /// step. Returns the `droiduin install` arguments once every risk is confirmed; `None`
    /// before, or for a file that doesn't install.
    pub fn advance(
        &mut self,
        window: &mut Window,
        cx: &mut Context<AppsPage>,
    ) -> Option<Vec<String>> {
        let State::Ready(info) = &self.state else {
            return None;
        };
        if info.refused.is_some() {
            return None;
        }
        let risks = info.risks();
        self.step = self.step.next(&risks);
        eprintln!("hub: install prompt step: {:?}", self.step);
        if self.step != Step::Install {
            self.cancel_focus.focus(window, cx);
            return None;
        }
        let mut args = vec!["install".to_owned()];
        args.extend(risks.iter().map(|r| r.flag().to_owned()));
        args.push(self.apk.to_string_lossy().into_owned());
        Some(args)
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
            State::Ready(Box::new(Info::parse(&String::from_utf8_lossy(&out.stdout))))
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
/// only on its click, after a risk's two steps.
pub fn page(prompt: &Prompt, cx: &mut Context<AppsPage>) -> Page {
    let file = prompt.file_name();
    let cancel = Button::new("install-cancel")
        .label("Cancel")
        .outline()
        .tooltip("Cancel (Esc)")
        .track_focus(&prompt.cancel_focus)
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
    let name = info.name().to_owned();
    let icon = match &info.icon {
        Some(path) => img(path.clone())
            .size(gpui::px(56.))
            .flex_shrink_0()
            .into_any_element(),
        None => AppIcon::new(&info.package, &name, 56.).into_any_element(),
    };
    let next = |page: &mut AppsPage, _: &_, window: &mut Window, cx: &mut Context<AppsPage>| {
        page.confirm_prompt(window, cx)
    };
    if let Step::Confirm(risk) = prompt.step {
        let (title, consequence, action) = final_confirmation(risk, &name);
        return Page::new("install-prompt", title)
            .icon(icon)
            .description(info.package.clone())
            .action(
                h_flex().gap_2().child(cancel).child(
                    Button::new("install-risk-confirm")
                        .label(action)
                        .danger()
                        .on_click(cx.listener(next)),
                ),
            )
            .child(Alert::error("install-risk-final", consequence).title("Are you sure?"));
    }
    let change = info.change();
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
        .map(|why| format!("Droiduin can't install this file: {why}."));
    let risky = !info.risks().is_empty();
    let confirm = Button::new("install-confirm")
        .disabled(refusal.is_some())
        .on_click(cx.listener(next));
    let confirm = match risky {
        true => confirm.label("Continue…").secondary(),
        false => confirm.label(change.verb()).primary(),
    };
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
        .when(info.refused.is_none(), |page| {
            page.children(signature_warnings(info, &name))
                .children(crate::protection::notice(
                    "install-protection",
                    &info.protection,
                ))
        })
        .child(
            Card::new()
                .child(Row::new("Version").description(version))
                .child(Row::new("Type").description(match info.launchable {
                    true => "An app, with an entry in your app menu.",
                    false => "An add-on: no menu entry; another app uses it.",
                }))
                .children(info.native_code.map(Planned::row))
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

/// The warning (unsigned) or risk explanations (a broken signature, other signers) shown
/// above the details, before the main button is pressed.
fn signature_warnings(info: &Info, name: &str) -> Vec<Alert> {
    let mut alerts = Vec::new();
    match info.signature {
        Signature::Verified => {}
        Signature::Unsigned => alerts.push(
            Alert::warning(
                "install-unsigned",
                format!(
                    "Nothing proves who made this file or that it wasn't changed. Any later \
                     unsigned build of {name}, from anywhere, can replace it when you install \
                     it. Install it only if you trust where it came from."
                ),
            )
            .title("This app isn't signed"),
        ),
        Signature::Broken(_) => alerts.push(
            Alert::error(
                "install-broken-signature",
                "Its signature doesn't match its contents: the file was changed after its \
                 developer signed it, maybe by someone who added harmful code. Droiduin can \
                 install it only as unsigned, with no signature. Then it can't pass for its \
                 developer's app: it gets none of the developer's updates, signature \
                 permissions or trust from Google Play services (microG). An update signed by \
                 the real developer will then install over it only with Replace and keep data. \
                 Continue only if you changed the file yourself or trust who did.",
            )
            .title("This file was changed after it was signed"),
        ),
    }
    if info.signers_differ {
        alerts.push(
            Alert::error(
                "install-signers-differ",
                format!(
                    "This file isn't signed by the developer of the installed {name}. If you \
                     continue, it gets {name}'s data: its signed-in accounts and tokens, its \
                     files and the permissions you gave it. A look-alike app could steal them. \
                     The safe way is to uninstall {name} first, which deletes its data: cancel, \
                     uninstall {name} from its page in Apps, then open this file again."
                ),
            )
            .title("Signed by a different developer"),
        );
    }
    alerts
}

/// A risk's final confirmation: the page title, the consequence in one sentence, and the
/// danger button's label.
fn final_confirmation(risk: Risk, name: &str) -> (String, String, &'static str) {
    match risk {
        Risk::AsUnsigned => (
            format!("Install {name} as unsigned?"),
            format!(
                "{name} will be installed with no signature from a file someone changed after \
                 it was signed."
            ),
            "Install as unsigned",
        ),
        Risk::ReplaceSigners => (
            format!("Replace {name}?"),
            format!(
                "An app from a different developer will get {name}'s data, accounts and \
                 permissions."
            ),
            "Replace and keep data",
        ),
    }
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
             com.example.X\ninstalled-version-code 2\ninstalled-version-name 1.9\nicon /t/i\nnative-code \
             arm64-v8a\nprotection Google PairIP, NetEase Yidun\n",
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
                signature: Signature::Verified,
                signers_differ: false,
                icon: Some("/t/i".into()),
                native_code: Some(Planned::Runs(prefix::native_code::NativeCode::Bridged)),
                protection: vec!["Google PairIP".into(), "NetEase Yidun".into()],
            }
        );
        assert_eq!(info.change(), Change::Update);
        assert_eq!(info.notes(), ", protection: Google PairIP, NetEase Yidun");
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
    fn reads_the_signature_lines() {
        let info = Info::parse("package p\nsignature unsigned\n");
        assert_eq!(info.signature, Signature::Unsigned);
        assert!(info.risks().is_empty());
        assert_eq!(info.notes(), ", unsigned");
        let info = Info::parse(
            "package p\nsignature broken /x.apk: APK content digest mismatch\nsigners-differ \
             yes\n",
        );
        assert_eq!(
            info.signature,
            Signature::Broken("/x.apk: APK content digest mismatch".into())
        );
        assert!(info.signers_differ);
        assert_eq!(info.risks(), [Risk::AsUnsigned, Risk::ReplaceSigners]);
        let info = Info::parse("package p\nsigners-differ yes\n");
        assert_eq!(
            (info.signature.clone(), info.risks()),
            (Signature::Verified, vec![Risk::ReplaceSigners])
        );
        assert_eq!(info.notes(), ", signers differ");
    }

    /// Each risk takes its own final confirmation, in order, before the install.
    #[test]
    fn steps_through_each_risk() {
        assert_eq!(Step::Review.next(&[]), Step::Install);
        let one = [Risk::ReplaceSigners];
        assert_eq!(Step::Review.next(&one), Step::Confirm(Risk::ReplaceSigners));
        assert_eq!(
            Step::Confirm(Risk::ReplaceSigners).next(&one),
            Step::Install
        );
        let both = [Risk::AsUnsigned, Risk::ReplaceSigners];
        let mut step = Step::Review;
        let mut seen = Vec::new();
        while step != Step::Install {
            step = step.next(&both);
            seen.push(step);
        }
        assert_eq!(
            seen,
            [
                Step::Confirm(Risk::AsUnsigned),
                Step::Confirm(Risk::ReplaceSigners),
                Step::Install
            ]
        );
        assert_eq!(Step::Install.next(&both), Step::Install);
    }
}
