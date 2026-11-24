//! Device identity in the hub: each app's "Device identity" row (Special access) and the
//! default for apps without their own choice (Privacy page), each a menu of Droiduin and
//! the phone profiles (`settings::Identity`), with a help icon whose tooltip says when a
//! profile helps and what it can't do. The choice lives in `permissions.toml`; a running
//! app stops when its identity changes, since apps read it once at launch.

use gpui::{Anchor, App, Entity, IntoElement, ParentElement as _, SharedString, Styled as _};
use gpui_component::{
    Icon, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    menu::{DropdownMenu as _, PopupMenuItem},
};
use gpui_kit_assets::IconName as Lucide;
use settings::Identity;

use crate::{
    prefs::Prefs,
    ui::{self, Card, Row},
};

const LABEL: &str = "Device identity";

/// The help icon's tooltip, one paragraph or list item per line ([`wrap`] breaks them).
const HELP: &str = "Apps normally see this computer as a Droiduin device, and some only work \
    on phones they recognize. Try a phone profile when an app:
• says it isn't compatible with your device
• can't sign in and shows a server or \"device not supported\" error (app stores such as \
    Aurora Store)
• lists fewer apps or features than on your phone
• hides features meant for one phone maker
A profile changes only the name and build details the app reads. It doesn't pass Google \
    Play Integrity or other checks that need certified hardware, and some services' terms \
    don't allow it. A running app closes when you change this and uses the new identity \
    when it starts again.";

/// Tooltips size to their text: `text` with each line broken before `width` characters
/// (list items continue indented), so the help reads as a narrow block.
fn wrap(text: &str, width: usize) -> String {
    let mut out = String::with_capacity(text.len() + text.len() / width * 3);
    for line in text.lines() {
        let indent = if line.starts_with('•') { "  " } else { "" };
        let mut len = 0;
        for word in line.split(' ') {
            if len > 0 && len + 1 + word.chars().count() > width {
                out.push('\n');
                out.push_str(indent);
                len = indent.len();
            } else if len > 0 {
                out.push(' ');
                len += 1;
            }
            out.push_str(word);
            len += word.chars().count();
        }
        out.push('\n');
    }
    out.pop();
    out
}

/// The "Device identity" row of `package`: use the default, or a choice of its own.
pub fn app_row(prefs: &Entity<Prefs>, package: &str, cx: &App) -> Row {
    let perms = prefs.read(cx).permissions();
    let own = perms.apps.get(package).and_then(|a| a.device);
    let default = perms.default_device;
    let mut options = vec![(
        SharedString::from(format!("Use default ({})", default.name())),
        None,
    )];
    options.extend(Identity::all().map(|i| (SharedString::from(i.name()), Some(i))));
    let selected = options.iter().position(|(_, o)| *o == own).unwrap_or(0);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    Row::new(LABEL)
        .description(format!(
            "What the app sees as the device it runs on: {}.",
            own.unwrap_or(default).name()
        ))
        .control(control(
            SharedString::from(format!("device-{package}")),
            options,
            selected,
            move |choice, cx| {
                eprintln!(
                    "hub: {owned} device = {}",
                    choice.map_or("default", Identity::key)
                );
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| {
                        ps.apps.entry(owned.clone()).or_default().device = choice
                    })
                });
            },
        ))
}

/// The Privacy page's section: the identity of apps without their own choice.
pub fn default_section(prefs: &Entity<Prefs>, cx: &App) -> gpui::Div {
    let default = prefs.read(cx).permissions().default_device;
    let options: Vec<_> = Identity::all()
        .map(|i| (SharedString::from(i.name()), i))
        .collect();
    let selected = options.iter().position(|(_, i)| *i == default).unwrap_or(0);
    let prefs = prefs.clone();
    ui::section(
        LABEL,
        "What apps see as the device they run on, unless you choose otherwise on an app's \
         page.",
        cx,
    )
    .child(
        Card::new().child(
            Row::new("Default for apps")
                .description(
                    "Droiduin (recommended) tells apps what they really run on; choose a \
                     phone here only if most of your apps need one.",
                )
                .control(control(
                    "device-default".into(),
                    options,
                    selected,
                    move |choice, cx| {
                        eprintln!("hub: default device = {}", choice.key());
                        prefs.update(cx, |p, cx| {
                            p.edit_permissions(cx, |ps| ps.default_device = choice)
                        });
                    },
                )),
        ),
    )
}

/// The help icon and a menu button showing `options[selected]`; `on_pick` gets the picked
/// option's value.
fn control<T: Copy + 'static>(
    id: SharedString,
    options: Vec<(SharedString, T)>,
    selected: usize,
    on_pick: impl Fn(T, &mut App) + 'static,
) -> impl IntoElement {
    let on_pick = std::rc::Rc::new(on_pick);
    let current = options[selected].0.clone();
    let menu = Button::new(id.clone())
        .label(current)
        .small()
        .outline()
        .dropdown_caret(true)
        .accessibility_label(LABEL)
        .dropdown_menu_with_anchor(Anchor::TopRight, move |mut menu, _, _| {
            for (i, (label, value)) in options.iter().enumerate() {
                let (on_pick, value) = (on_pick.clone(), *value);
                menu = menu.item(
                    PopupMenuItem::new(label.clone())
                        .checked(i == selected)
                        .on_click(move |_, _, cx| on_pick(value, cx)),
                );
            }
            menu
        });
    h_flex()
        .gap_1()
        .child(
            Button::new(SharedString::from(format!("{id}-help")))
                .icon(Icon::new(Lucide::Info))
                .small()
                .ghost()
                .accessibility_label("About device identity")
                .tooltip(wrap(HELP, 60)),
        )
        .child(menu)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn help_wraps_into_a_narrow_block() {
        assert_eq!(
            wrap("one two three\n• four five six", 9),
            "one two\nthree\n• four\n  five\n  six"
        );
        assert!(wrap(HELP, 60).lines().all(|l| l.chars().count() <= 60));
    }
}
