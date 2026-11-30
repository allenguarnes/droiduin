//! An app's two stores of a group with a store of Droiduin's own (the calendar, contacts and
//! call log: `Group::has_private_store`) on its page: allowed it, the app uses the store
//! every allowed app shares (Calendar or Contacts Storage); allowed it privately, a store of
//! its own. Changing the answer moves nothing, so the page offers "Move this app's calendars
//! to private" (or "… to shared", and the same for contacts and the call log) while the other
//! store holds some of the app's data, with how much and a confirmation. The counts and the
//! move come from `droiduin calendar|contacts|call-log` (crates/droiduin's `private_stores`),
//! which stops the app for the move.

use std::process::{Command, Stdio};

use gpui::{App, ParentElement as _, SharedString, Window};
use gpui_component::{Sizable as _, WindowExt as _, button::Button};
use settings::Group;

use crate::{
    paths,
    ui::{Card, Row},
};

/// The groups with stores to move between, in the order their cards show.
pub const GROUPS: [Group; 3] = [Group::Calendar, Group::Contacts, Group::CallLog];

/// How the page speaks of a group's stores.
struct Words {
    /// The `droiduin` command counting and moving them.
    command: &'static str,
    /// What moves: "calendars".
    things: &'static str,
    /// The store: "calendar", in "Droiduin's shared calendar".
    store: &'static str,
    /// Whom the shared store serves: "every app you allow the calendar".
    allowed: &'static str,
    /// What the counts count, one and many each.
    counted: &'static [(&'static str, &'static str)],
    /// What goes along: " with their reminders".
    along: &'static str,
    /// Whether the shared store's data belongs to apps (else all of it is any app's).
    owned: bool,
}

fn words(group: Group) -> Words {
    match group {
        Group::Contacts => Words {
            command: "contacts",
            things: "contacts",
            store: "contacts",
            allowed: "every app you allow contacts",
            counted: &[("contact", "contacts"), ("group", "groups")],
            along: " with their photos",
            owned: true,
        },
        Group::CallLog => Words {
            command: "call-log",
            things: "call log",
            store: "call log",
            allowed: "every app you allow the call log",
            counted: &[("call", "calls")],
            along: "",
            owned: false,
        },
        _ => Words {
            command: "calendar",
            things: "calendars",
            store: "calendar",
            allowed: "every app you allow the calendar",
            counted: &[("calendar", "calendars"), ("event", "events")],
            along: " with their reminders",
            owned: true,
        },
    }
}

/// The `droiduin` command of `group`'s stores.
pub fn command(group: Group) -> &'static str {
    words(group).command
}

/// What moves: "calendars".
pub fn things(group: Group) -> &'static str {
    words(group).things
}

/// The app's data in each store (`droiduin <command> <package>`): what [`Words::counted`]
/// counts, in that order.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Stores {
    pub shared: Vec<u64>,
    pub private: Vec<u64>,
}

impl Stores {
    /// Asks `droiduin` (blocking: from a background thread); `None` when it fails.
    pub fn read(group: Group, package: &str) -> Option<Stores> {
        let out = Command::new(paths::droiduin())
            .args([command(group), package])
            .stdin(Stdio::null())
            .stderr(Stdio::null())
            .output()
            .ok()?;
        out.status
            .success()
            .then(|| Stores::parse(&String::from_utf8_lossy(&out.stdout)))
            .flatten()
    }

    fn parse(text: &str) -> Option<Stores> {
        let mut stores = Stores::default();
        for line in text.lines() {
            let mut words = line.split_whitespace();
            let Some(which) = words.next() else {
                continue;
            };
            let counts = words
                .map(str::parse)
                .collect::<Result<Vec<u64>, _>>()
                .ok()?;
            match which {
                "shared" => stores.shared = counts,
                "private" => stores.private = counts,
                _ => {}
            }
        }
        Some(stores)
    }
}

/// "2 calendars and 15 events".
fn amount(group: Group, counts: &[u64]) -> String {
    let parts: Vec<String> = words(group)
        .counted
        .iter()
        .zip(counts)
        .map(|((one, many), &n)| format!("{n} {}", if n == 1 { one } else { many }))
        .collect();
    parts.join(" and ")
}

/// The card with a Move row for each of `group`'s stores holding some of the app's data, or
/// none; `on_move(to_private)` asks to move it into the other store.
pub fn card(
    group: Group,
    package: &str,
    stores: &Stores,
    on_move: impl Fn(bool, &mut Window, &mut App) + Clone + 'static,
) -> Option<Card> {
    let w = words(group);
    let mut rows = Vec::new();
    for (to_private, from) in [(true, &stores.shared), (false, &stores.private)] {
        if from.first().is_none_or(|&n| n == 0) {
            continue;
        }
        let (label, description) = match to_private {
            true => (
                format!("Move this app's {} to private", w.things),
                format!(
                    "{}{} in Droiduin's shared {}, which {} sees.{} Moved, only this app sees \
                     them, when you allow it privately.",
                    amount(group, from),
                    if w.owned { " of this app are" } else { " are" },
                    w.store,
                    w.allowed,
                    if w.owned {
                        ""
                    } else {
                        " It belongs to no app: all of it moves."
                    },
                ),
            ),
            false => (
                format!("Move this app's {} to shared", w.things),
                format!(
                    "{} are in this app's private {}. Moved, {} sees them, this app too once \
                     you allow it.",
                    amount(group, from),
                    w.store,
                    w.allowed
                ),
            ),
        };
        let on_move = on_move.clone();
        let id = SharedString::from(format!(
            "{}-move-{}-{package}",
            w.command,
            if to_private { "private" } else { "shared" }
        ));
        rows.push(
            Row::new(label).description(description).control(
                Button::new(id)
                    .label("Move…")
                    .small()
                    .outline()
                    .on_click(move |_, window, cx| on_move(to_private, window, cx)),
            ),
        );
    }
    (!rows.is_empty()).then(|| Card::new().children(rows))
}

/// Asks before moving `label`'s data of `group` (`stores`) into the other store; `confirmed`
/// runs the move.
pub fn confirm(
    group: Group,
    label: &str,
    stores: &Stores,
    to_private: bool,
    window: &mut Window,
    cx: &mut App,
    confirmed: impl Fn(&mut App) + 'static,
) {
    let w = words(group);
    let (from, title, what) = match to_private {
        true => (
            &stores.shared,
            format!("Move {label}'s {} to private?", w.things),
            "Other apps will no longer see them.".to_owned(),
        ),
        false => (
            &stores.private,
            format!("Move {label}'s {} to shared?", w.things),
            format!("{} will see them.", capitalized(w.allowed)),
        ),
    };
    let description = format!(
        "Moves {}{}. {what} {label} stops first.",
        amount(group, from),
        w.along
    );
    let confirmed = std::rc::Rc::new(confirmed);
    window.open_alert_dialog(cx, move |alert, _, _| {
        let confirmed = confirmed.clone();
        alert
            .title(title.clone())
            .description(description.clone())
            .confirm()
            .ok_text("Move")
            .on_ok(move |_, _, cx| {
                confirmed(cx);
                true
            })
    });
}

fn capitalized(s: &str) -> String {
    let mut chars = s.chars();
    chars
        .next()
        .map(|c| c.to_uppercase().chain(chars).collect())
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_counts_and_says_them() {
        let stores = Stores::parse("shared 2 15\nprivate 1 1\n").unwrap();
        assert_eq!(stores.shared, [2, 15]);
        assert_eq!(stores.private, [1, 1]);
        assert_eq!(Stores::parse("shared x 1\n"), None);
        assert_eq!(
            amount(Group::Calendar, &stores.shared),
            "2 calendars and 15 events"
        );
        assert_eq!(
            amount(Group::Calendar, &stores.private),
            "1 calendar and 1 event"
        );
        assert_eq!(amount(Group::Contacts, &[3, 1]), "3 contacts and 1 group");
        let calls = Stores::parse("shared 4\nprivate 0\n").unwrap();
        assert_eq!(amount(Group::CallLog, &calls.shared), "4 calls");
        assert_eq!(capitalized("every app"), "Every app");
    }
}
