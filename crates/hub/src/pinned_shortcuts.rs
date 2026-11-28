//! The shortcuts of an app the user added to the app menu ("Add to home screen" in the app,
//! confirmed in Droiduin's dialog), on its page, each with a Remove button. The `droiduin
//! pinned-shortcuts` CLI lists and removes them.

use std::process::{Command, Stdio};

use gpui::{App, ClickEvent, IntoElement, ParentElement as _, SharedString, Window};
use gpui_component::{Sizable as _, button::Button};

use crate::{
    paths,
    ui::{self, AppIcon, Card, Row},
};

/// A pinned shortcut as the CLI lists it.
#[derive(Clone, Debug, PartialEq)]
pub struct Pinned {
    pub id: String,
    pub label: String,
    /// Its icon theme name.
    pub icon: String,
}

/// `package`'s pinned shortcuts (none when the CLI fails).
pub fn read(package: &str) -> Vec<Pinned> {
    let out = Command::new(paths::droiduin())
        .args(["pinned-shortcuts", package])
        .stdin(Stdio::null())
        .stderr(Stdio::null())
        .output();
    match out {
        Ok(out) if out.status.success() => parse(&String::from_utf8_lossy(&out.stdout)),
        Ok(out) => {
            eprintln!("hub: {package}: pinned shortcuts: {}", out.status);
            Vec::new()
        }
        Err(e) => {
            eprintln!("hub: {package}: pinned shortcuts: {e}");
            Vec::new()
        }
    }
}

fn parse(text: &str) -> Vec<Pinned> {
    text.lines()
        .filter_map(|line| {
            let mut f = line.split('\t');
            Some(Pinned {
                id: f.next()?.to_owned(),
                label: f.next()?.to_owned(),
                icon: f.next().unwrap_or_default().to_owned(),
            })
        })
        .collect()
}

/// The section of the pinned shortcuts, each with its Remove button's click handler; nothing
/// when there are none.
pub fn section(
    pinned: Vec<(
        Pinned,
        impl Fn(&ClickEvent, &mut Window, &mut App) + 'static,
    )>,
    cx: &App,
) -> Option<impl IntoElement> {
    if pinned.is_empty() {
        return None;
    }
    let rows = pinned.into_iter().enumerate().map(|(i, (p, on_remove))| {
        let remove = Button::new(SharedString::from(format!("pinned-remove-{i}")))
            .label("Remove")
            .small()
            .outline()
            .accessibility_label(format!("Remove {}", p.label))
            .on_click(on_remove);
        // `AppIcon` finds `droiduin-<name>.png`.
        let name = p.icon.strip_prefix("droiduin-").unwrap_or(&p.icon);
        Row::new(p.label.clone())
            .leading(AppIcon::new(name, &p.label, 32.))
            .control(remove)
    });
    Some(
        ui::section(
            "App menu shortcuts",
            "Shortcuts of the app you added to your app menu.",
            cx,
        )
        .child(Card::new().children(rows)),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_the_cli_listing() {
        assert_eq!(
            parse("p1\tPinned one\tdroiduin-a.b.shortcut.p1\nbad\n"),
            [Pinned {
                id: "p1".into(),
                label: "Pinned one".into(),
                icon: "droiduin-a.b.shortcut.p1".into(),
            }]
        );
    }
}
