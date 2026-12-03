//! The title bar's Input menu: what the primary mouse button is to the app (Mouse or Touch:
//! the app's Touch input switch), and its key mapping (`keymap`): the switch, whether the
//! bound keys show while playing, and the editor.
//!
//! Mouse or Touch is stored as the Hub's switch is (`live_settings::set_touch_input`) and
//! needs no restart: the app reads it at its next pointer enter or press. The key mapping's
//! switches are stored the same way and followed at once (`Display::sync_key_mapping`).

use super::Item;
use crate::display::{Display, WindowId};

/// What an Input menu item does.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(in crate::display) enum Action {
    /// The primary mouse button is a finger (Touch) or the mouse (Mouse).
    TouchInput(bool),
    /// Turns the app's Key mapping on or off (`keymap`).
    KeyMapping(bool),
    /// Shows the app's bound keys over it while it runs, or stops.
    KeyHints(bool),
    /// Opens the key mapping editor over the window.
    EditKeys,
}

/// An app's key mapping as the menu shows it: its switch, whether it has bound keys (without
/// any the switch does nothing: with both, the window is locked to the layout's ratio), and
/// whether they show while playing.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
struct Keys {
    on: bool,
    bound: bool,
    hints: bool,
}

/// The menu's items for an app whose Touch input switch is `touch` and whose key mapping is
/// `keys`.
fn items(touch: bool, keys: Keys) -> Vec<Item> {
    let action = |label: &str, checked: bool, action: Action| Item::Action {
        label: label.into(),
        detail: String::new(),
        checked,
        enabled: true,
        action: super::Action::Input(action),
    };
    vec![
        Item::Heading("Pointer".into()),
        action("Mouse", !touch, Action::TouchInput(false)),
        action("Touch", touch, Action::TouchInput(true)),
        Item::Separator,
        Item::Heading("Keys".into()),
        Item::Action {
            label: "Key mapping".into(),
            detail: if keys.bound {
                String::new()
            } else {
                "no keys yet".into()
            },
            checked: keys.on && keys.bound,
            enabled: keys.bound,
            action: super::Action::Input(Action::KeyMapping(!keys.on)),
        },
        action(
            "Show keys while playing",
            keys.hints,
            Action::KeyHints(!keys.hints),
        ),
        action("Edit key mapping…", false, Action::EditKeys),
    ]
}

/// The Input menu's items for the app as its settings are now.
pub(super) fn items_now() -> Vec<Item> {
    let package = crate::live_settings::package();
    let touch = package
        .and_then(|p| crate::live_settings::with(|s| s.permissions.touch_input(p)))
        .unwrap_or(false);
    let keys = package
        .and_then(|p| {
            crate::live_settings::with(|s| {
                let app = s.permissions.apps.get(p)?;
                Some(Keys {
                    on: app.key_mapping,
                    bound: app.key_layout.as_ref().is_some_and(|l| !l.is_empty()),
                    hints: app.key_hints,
                })
            })
        })
        .flatten()
        .unwrap_or_default();
    items(touch, keys)
}

impl Display {
    /// Does what an Input menu item says for toplevel `id`.
    pub(super) fn input_action(&mut self, id: WindowId, action: Action) {
        match action {
            Action::TouchInput(on) => {
                if let Err(e) = crate::live_settings::set_touch_input(on) {
                    eprintln!("E/droiduin: storing the touch input switch: {e}");
                }
            }
            Action::KeyMapping(on) => {
                if let Err(e) = crate::live_settings::set_key_mapping(on) {
                    eprintln!("E/droiduin: storing the key mapping switch: {e}");
                }
                self.sync_key_mapping();
            }
            Action::KeyHints(on) => {
                if let Err(e) = crate::live_settings::set_key_hints(on) {
                    eprintln!("E/droiduin: storing the key hints switch: {e}");
                }
                self.sync_key_mapping();
            }
            Action::EditKeys => self.edit_keys(id),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{
        super::tests::{checked, labels},
        *,
    };

    #[test]
    fn the_menu_shows_the_apps_input_settings() {
        let keys = |on, bound, hints| Keys { on, bound, hints };
        let menu = items(false, Keys::default());
        assert_eq!(
            labels(&menu),
            [
                "[Pointer]",
                "Mouse",
                "Touch",
                "-",
                "[Keys]",
                "Key mapping (no keys yet)",
                "Show keys while playing",
                "Edit key mapping…",
            ]
        );
        assert_eq!(checked(&menu), ["Mouse"]);
        assert_eq!(checked(&items(true, Keys::default())), ["Touch"]);
        assert_eq!(
            checked(&items(false, keys(true, true, false))),
            ["Mouse", "Key mapping"]
        );
        // On without bound keys does nothing, and shows as off.
        assert_eq!(checked(&items(false, keys(true, false, false))), ["Mouse"]);
        assert_eq!(
            checked(&items(false, keys(false, true, true))),
            ["Mouse", "Show keys while playing"]
        );
    }

    #[test]
    fn key_mapping_needs_bound_keys() {
        let switch = |keys| {
            items(false, keys).into_iter().find_map(|i| match i {
                Item::Action {
                    enabled,
                    action: super::super::Action::Input(Action::KeyMapping(on)),
                    ..
                } => Some((enabled, on)),
                _ => None,
            })
        };
        assert_eq!(switch(Keys::default()), Some((false, true)));
        let bound = Keys {
            on: true,
            bound: true,
            hints: false,
        };
        assert_eq!(switch(bound), Some((true, false)));
    }
}
