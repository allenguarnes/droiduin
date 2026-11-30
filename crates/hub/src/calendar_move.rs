//! An app's two calendar stores on its page: allowed its calendar, it uses the store every
//! allowed app shares (Calendar Storage); allowed it privately, a store of its own. Changing
//! the answer moves nothing, so the page offers "Move this app's calendars to private" (or
//! "… to shared") while the other store holds some of the app's calendars, with how many and
//! a confirmation. The counts and the move come from `droiduin calendar` (crates/droiduin's
//! `calendar_stores`), which stops the app for the move.

use std::process::{Command, Stdio};

use gpui::{App, ParentElement as _, SharedString, Window};
use gpui_component::{Sizable as _, WindowExt as _, button::Button};

use crate::{
    paths,
    ui::{Card, Row},
};

/// The app's calendars and events in each store (`droiduin calendar <package>`).
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Stores {
    pub shared: (u64, u64),
    pub private: (u64, u64),
}

impl Stores {
    /// Asks `droiduin calendar` (blocking: from a background thread); `None` when it fails.
    pub fn read(package: &str) -> Option<Stores> {
        let out = Command::new(paths::droiduin())
            .args(["calendar", package])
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
            let (Some(which), Some(calendars), Some(events)) =
                (words.next(), words.next(), words.next())
            else {
                continue;
            };
            let counts = (calendars.parse().ok()?, events.parse().ok()?);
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
fn amount((calendars, events): (u64, u64)) -> String {
    let plural = |n: u64, one: &str, many: &str| format!("{n} {}", if n == 1 { one } else { many });
    format!(
        "{} and {}",
        plural(calendars, "calendar", "calendars"),
        plural(events, "event", "events")
    )
}

/// The card with a Move row for each store holding some of the app's calendars, or none;
/// `on_move(to_private)` asks to move them into the other store.
pub fn card(
    package: &str,
    stores: &Stores,
    on_move: impl Fn(bool, &mut Window, &mut App) + Clone + 'static,
) -> Option<Card> {
    let mut rows = Vec::new();
    for (to_private, from) in [(true, stores.shared), (false, stores.private)] {
        if from.0 == 0 {
            continue;
        }
        let (label, description) = match to_private {
            true => (
                "Move this app's calendars to private",
                format!(
                    "{} of this app are in Droiduin's shared calendar, which every app you \
                     allow the calendar sees. Moved, only this app sees them, when you allow \
                     it privately.",
                    amount(from)
                ),
            ),
            false => (
                "Move this app's calendars to shared",
                format!(
                    "{} are in this app's private calendar. Moved, every app you allow the \
                     calendar sees them, this app too once you allow it.",
                    amount(from)
                ),
            ),
        };
        let on_move = on_move.clone();
        let id = SharedString::from(format!(
            "calendar-move-{}-{package}",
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

/// Asks before moving `label`'s calendars (`stores`) into the other store; `confirmed` runs
/// the move.
pub fn confirm(
    label: &str,
    stores: &Stores,
    to_private: bool,
    window: &mut Window,
    cx: &mut App,
    confirmed: impl Fn(&mut App) + 'static,
) {
    let (from, title, what) = match to_private {
        true => (
            stores.shared,
            format!("Move {label}'s calendars to private?"),
            "Other apps will no longer see them.",
        ),
        false => (
            stores.private,
            format!("Move {label}'s calendars to shared?"),
            "Every app you allow the calendar will see them.",
        ),
    };
    let description = format!(
        "Moves {} with their reminders. {what} {label} stops first.",
        amount(from)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_counts_and_says_them() {
        let stores = Stores::parse("shared 2 15\nprivate 1 1\n").unwrap();
        assert_eq!(stores.shared, (2, 15));
        assert_eq!(stores.private, (1, 1));
        assert_eq!(Stores::parse("shared x 1\n"), None);
        assert_eq!(amount(stores.shared), "2 calendars and 15 events");
        assert_eq!(amount(stores.private), "1 calendar and 1 event");
    }
}
