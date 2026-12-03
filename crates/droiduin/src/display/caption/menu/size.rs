//! The title bar's size menu: the app's size modes (Automatic, Resizable, the default mode,
//! the user's sizes shown in the menu, the current size, their ratios), the Foldable preview
//! (`fold`; with its Half-opened posture while on), Rotate and App info.
//!
//! Choosing a mode applies it to the window at once and stores it as the app's mode, as the
//! Hub's app page does (`Display::set_size_mode`), ending the Foldable preview, which is never
//! stored. A mode chosen, or the Foldable preview turned on or off, restarts the app at the
//! new size, as Android's per-app aspect ratio setting does (`Event::Restart`); Rotate and the
//! hinge's posture are live changes, as dragging the window's edge is. The sizes and ratios
//! are the Hub's lists (`settings::WindowPresets`) as they are when the menu opens.

use settings::{PresetKind, SizeMode, WindowPresets};

use super::Item;
use crate::display::{Display, Event, WindowId, fold::Posture};

/// What a size menu item does.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(in crate::display) enum Action {
    /// Makes this the app's own mode.
    Mode(SizeMode),
    /// The app follows the default mode again.
    UseDefault,
    /// Turns the Foldable preview on (flat) or off.
    Foldable,
    /// Turns the preview's hinge half-opened or flat again.
    HalfOpened,
    Rotate,
    AppInfo,
}

/// The size menu's label for `mode` on the bar, turned a quarter when `rotated`: a size or
/// ratio by its name in `presets`, else its value.
fn label(mode: SizeMode, rotated: bool, presets: &WindowPresets) -> String {
    match mode {
        SizeMode::Auto => "Auto".into(),
        SizeMode::Size(w, h) if rotated => presets.label(SizeMode::Size(h, w)),
        SizeMode::Ratio(w, h) if rotated => presets.label(SizeMode::Ratio(h, w)),
        m => presets.label(m),
    }
}

/// [`label`] with the user's names as they are now.
pub(in crate::display::caption) fn bar_label(mode: SizeMode, rotated: bool) -> String {
    crate::live_settings::with(|s| label(mode, rotated, &s.permissions.window_presets))
        .unwrap_or_else(|| label(mode, rotated, &WindowPresets::default()))
}

/// What the menu shows: the window's mode, whether it is the app's own, the default mode,
/// the content's size now, whether it can turn (the shown activity doesn't fix its
/// orientation), and the user's lists.
struct Choices<'a> {
    mode: SizeMode,
    own: bool,
    default: SizeMode,
    size_dp: (u32, u32),
    can_rotate: bool,
    presets: &'a WindowPresets,
    /// The Foldable preview's posture while it is on.
    fold: Option<Posture>,
    /// The app's key mapping locks the window to its layout's ratio.
    key_locked: bool,
}

/// The menu's items for `c`. Only the app's own mode is checked: "Use default" when it
/// has none.
fn items(c: &Choices) -> Vec<Item> {
    let action = |label: String, detail: String, checked: bool, action: Action| Item::Action {
        label,
        detail,
        checked,
        enabled: true,
        action: super::Action::Size(action),
    };
    let own = |m: SizeMode| c.own && c.mode == m;
    let mut items = vec![
        action(
            "Automatic".into(),
            String::new(),
            own(SizeMode::Auto),
            Action::Mode(SizeMode::Auto),
        ),
        action(
            "Resizable".into(),
            String::new(),
            own(SizeMode::Resizable),
            Action::Mode(SizeMode::Resizable),
        ),
        action(
            "Use default".into(),
            c.presets.label(c.default),
            !c.own,
            Action::UseDefault,
        ),
        Item::Separator,
    ];
    // Each list's shown entries, then the app's own value when none of them has it.
    for kind in [PresetKind::Size, PresetKind::Ratio] {
        let shown: Vec<_> = c.presets.list(kind).iter().filter(|p| p.shown).collect();
        let mine = match (kind, c.mode) {
            (PresetKind::Size, SizeMode::Size(w, h))
            | (PresetKind::Ratio, SizeMode::Ratio(w, h))
                if c.own =>
            {
                Some((w, h))
            }
            _ => None,
        };
        if kind == PresetKind::Ratio && (!shown.is_empty() || mine.is_some()) {
            items.push(Item::Heading("Locked ratio".into()));
        }
        for p in &shown {
            // A named ratio shows its value at the right; a size always does.
            let detail = if kind == PresetKind::Size || !p.name.is_empty() {
                kind.dims(p.dims)
            } else {
                String::new()
            };
            items.push(action(
                p.label(kind),
                detail,
                mine == Some(p.dims),
                Action::Mode(kind.mode(p.dims)),
            ));
        }
        let listed = mine.is_some_and(|m| shown.iter().any(|p| p.dims == m));
        match kind {
            PresetKind::Size => {
                let own_size = mine.filter(|_| !listed);
                let keep = own_size.unwrap_or(c.size_dp);
                items.push(action(
                    "Keep this size".into(),
                    kind.dims(keep),
                    own_size.is_some(),
                    Action::Mode(SizeMode::Size(c.size_dp.0, c.size_dp.1)),
                ));
            }
            PresetKind::Ratio => {
                if let Some(m) = mine.filter(|_| !listed) {
                    items.push(action(
                        c.presets.label(SizeMode::Ratio(m.0, m.1)),
                        String::new(),
                        true,
                        Action::Mode(SizeMode::Ratio(m.0, m.1)),
                    ));
                }
            }
        }
    }
    items.push(Item::Separator);
    items.push(action(
        "Foldable preview".into(),
        String::new(),
        c.fold.is_some(),
        Action::Foldable,
    ));
    if c.fold.is_some() {
        items.push(action(
            "Half-opened".into(),
            String::new(),
            c.fold == Some(Posture::HalfOpened),
            Action::HalfOpened,
        ));
    }
    items.push(Item::Separator);
    // A key mapping's layout is of one shape: the window can't turn under it.
    items.push(Item::Action {
        label: "Rotate".into(),
        detail: if c.key_locked {
            "off with key mapping".into()
        } else {
            String::new()
        },
        checked: false,
        enabled: c.can_rotate && !c.key_locked,
        action: super::Action::Size(Action::Rotate),
    });
    items.push(action(
        "App info".into(),
        String::new(),
        false,
        Action::AppInfo,
    ));
    items
}

impl Display {
    /// The size menu's items for toplevel `id` as it is now.
    pub(super) fn size_items(&self, id: WindowId) -> Option<Vec<Item>> {
        let w = self.state.win(id)?;
        let size_dp = (
            w.size.width_dp().round() as u32,
            w.size.height_dp().round() as u32,
        );
        let (presets, default) = crate::live_settings::with(|s| {
            let p = &s.permissions;
            (p.window_presets.clone(), p.window_defaults.mode)
        })
        .unwrap_or((WindowPresets::default(), w.policy.defaults.mode));
        Some(items(&Choices {
            mode: w.policy.mode,
            own: w.policy.own,
            default,
            size_dp,
            can_rotate: self.state.can_rotate(id),
            presets: &presets,
            fold: w.fold,
            key_locked: w.policy.keys.is_some(),
        }))
    }

    /// Does what a size menu item says for toplevel `id`.
    pub(super) fn size_action(&mut self, id: WindowId, action: Action) {
        match action {
            Action::Mode(mode) => self.set_size_mode(id, Some(mode)),
            Action::UseDefault => self.set_size_mode(id, None),
            Action::Foldable => {
                let on = self.state.win(id).is_some_and(|w| w.fold.is_some());
                self.set_fold(id, (!on).then_some(Posture::Flat));
            }
            Action::HalfOpened => {
                let fold = self.state.win(id).and_then(|w| w.fold);
                if let Some(posture) = fold {
                    self.set_fold(
                        id,
                        Some(match posture {
                            Posture::Flat => Posture::HalfOpened,
                            Posture::HalfOpened => Posture::Flat,
                        }),
                    );
                }
            }
            Action::Rotate => self.rotate(id),
            Action::AppInfo => self.state.events.push_back(Event::AppInfo { window: id }),
        }
    }
}

#[cfg(test)]
mod tests {
    use settings::WindowPreset;

    use super::{
        super::tests::{checked, labels},
        *,
    };

    fn choices(mode: SizeMode, presets: &WindowPresets) -> Choices<'_> {
        Choices {
            mode,
            own: true,
            default: SizeMode::Auto,
            size_dp: (420, 900),
            can_rotate: true,
            presets,
            fold: None,
            key_locked: false,
        }
    }

    #[test]
    fn the_default_lists_make_the_menu() {
        let p = WindowPresets::default();
        assert_eq!(
            labels(&items(&choices(SizeMode::Auto, &p))),
            [
                "Automatic",
                "Resizable",
                "Use default (Automatic)",
                "-",
                "Phone (450 × 800)",
                "Tall phone (390 × 910)",
                "Tablet (720 × 960)",
                "Landscape (1024 × 576)",
                "Keep this size (420 × 900)",
                "[Locked ratio]",
                "9:16",
                "9:21",
                "3:4",
                "16:9",
                "-",
                "Foldable preview",
                "-",
                "Rotate",
                "App info",
            ]
        );
    }

    #[test]
    fn the_foldable_preview_shows_its_posture() {
        let p = WindowPresets::default();
        let on = |fold| {
            let menu = items(&Choices {
                fold,
                ..choices(SizeMode::Auto, &p)
            });
            let labels = labels(&menu);
            let at = labels.iter().position(|l| l == "Foldable preview").unwrap();
            let checked = checked(&menu)
                .into_iter()
                .map(str::to_owned)
                .collect::<Vec<_>>();
            (labels[at..labels.len() - 3].to_vec(), checked)
        };
        assert_eq!(on(None).0, ["Foldable preview"]);
        let (flat, checked) = on(Some(Posture::Flat));
        assert_eq!(flat, ["Foldable preview", "Half-opened"]);
        assert_eq!(checked, ["Automatic", "Foldable preview"]);
        let (_, checked) = on(Some(Posture::HalfOpened));
        assert_eq!(checked, ["Automatic", "Foldable preview", "Half-opened"]);
    }

    #[test]
    fn the_menu_shows_the_users_shown_presets() {
        let mut p = WindowPresets::default();
        p.sizes.retain(|e| e.name == "Tablet");
        p.ratios[0].shown = false;
        p.ratios.insert(
            0,
            WindowPreset {
                name: "Cinema".into(),
                dims: (21, 9),
                shown: true,
            },
        );
        let c = Choices {
            own: false,
            default: SizeMode::Ratio(21, 9),
            ..choices(SizeMode::Ratio(21, 9), &p)
        };
        let menu = items(&c);
        assert_eq!(
            labels(&menu)[2..12],
            [
                "Use default (Cinema)",
                "-",
                "Tablet (720 × 960)",
                "Keep this size (420 × 900)",
                "[Locked ratio]",
                "Cinema (21:9)",
                "9:21",
                "3:4",
                "16:9",
                "-",
            ]
        );
        // Following the default mode: only "Use default" is checked.
        assert_eq!(checked(&menu), ["Use default"]);
        // A hidden or unknown ratio of the app's own still shows, checked.
        let own = items(&choices(SizeMode::Ratio(9, 16), &p));
        assert_eq!(checked(&own), ["9:16"]);
        // Turned, 9:21 is 21:9, which has a name.
        assert_eq!(label(SizeMode::Ratio(9, 21), true, &p), "Cinema");
        assert_eq!(label(SizeMode::Ratio(9, 21), false, &p), "9:21");
        assert_eq!(label(SizeMode::Ratio(21, 9), false, &p), "Cinema");
    }

    #[test]
    fn the_current_mode_is_checked() {
        let p = WindowPresets::default();
        let check = |mode| {
            checked(&items(&choices(mode, &p)))
                .into_iter()
                .map(str::to_owned)
                .collect::<Vec<_>>()
        };
        assert_eq!(check(SizeMode::Auto), ["Automatic"]);
        assert_eq!(check(SizeMode::Size(450, 800)), ["Phone"]);
        assert_eq!(check(SizeMode::Size(500, 700)), ["Keep this size"]);
        assert_eq!(check(SizeMode::Ratio(16, 9)), ["16:9"]);
        assert_eq!(label(SizeMode::Size(720, 960), false, &p), "Tablet");
        assert_eq!(label(SizeMode::Auto, false, &p), "Auto");
        assert_eq!(label(SizeMode::Ratio(3, 4), false, &p), "3:4");
        assert_eq!(label(SizeMode::Ratio(16, 9), true, &p), "9:16");
    }

    #[test]
    fn rotate_is_off_under_a_key_mapping() {
        let p = WindowPresets::default();
        // The window can't turn under a key mapping, and Rotate says why.
        let rotate = |key_locked, can_rotate| {
            let all = items(&Choices {
                key_locked,
                can_rotate,
                ..choices(SizeMode::Auto, &p)
            });
            all.into_iter().find_map(|i| match i {
                Item::Action {
                    detail,
                    enabled,
                    action: super::super::Action::Size(Action::Rotate),
                    ..
                } => Some((enabled, detail)),
                _ => None,
            })
        };
        assert_eq!(
            rotate(true, true),
            Some((false, "off with key mapping".into()))
        );
        assert_eq!(rotate(false, true), Some((true, String::new())));
        assert_eq!(rotate(false, false), Some((false, String::new())));
    }
}
