//! The title bar's size menu: the app's size modes (Automatic, Resizable, the default mode,
//! the user's sizes shown in the menu, the current size, their ratios), the Foldable preview
//! (`fold`; with its Half-opened posture while on), the Input section (Mouse or Touch: the
//! app's Touch input switch; Key mapping, its hints and its editor: `keymap`), Rotate and
//! App info.
//!
//! It is an `xdg_popup` of the toplevel with a grab, below the bar's size button, drawn by the
//! render thread like the bar (`paint`) and handled here: never seen by the framework. A
//! click outside it (`popup_done`) or Escape closes it; the arrow keys, Enter and Space work
//! it from the keyboard. Choosing a mode applies it to the window at once and stores it as the
//! app's mode, as the Hub's app page does (`Display::set_size_mode`), ending the Foldable
//! preview, which is never stored. Mouse or Touch is stored as the Hub's switch is
//! (`live_settings::set_touch_input`) and needs no restart: the app reads it at its next
//! pointer enter or press. A mode chosen, or the Foldable preview turned on or off,
//! restarts the app at the new size, as Android's per-app aspect ratio setting does
//! (`Event::Restart`); Rotate and the hinge's posture are live changes, as dragging the
//! window's edge is. The sizes and ratios are the Hub's lists (`settings::WindowPresets`) as
//! they are when the menu opens.

use settings::{PresetKind, SizeMode, WindowPresets};
use smithay_client_toolkit::seat::pointer::{PointerEvent, PointerEventKind};

use super::{
    super::{
        Display, Event, Pending, State, WindowId, fold::Posture, metrics::logical_to_px,
        window::Placement,
    },
    Look, Theme,
    paint::MenuLook,
};

/// Padding inside the menu, and row heights.
pub(in crate::display) const PAD: f32 = 4.0;
const ITEM: f32 = 32.0;
const SEPARATOR: f32 = 9.0;
const HEADING: f32 = 28.0;
const WIDTH: u32 = 248;
/// Room for the menu's shadow: left, top, right, bottom.
const INSETS: [u32; 4] = [14, 10, 14, 18];
/// A press on the size button this soon after the menu closed (the same click dismissed it)
/// does not open it again.
const REOPEN_MS: u128 = 250;
/// `xdg_positioner` anchor and gravity: bottom right, bottom left.
const BOTTOM_RIGHT: u32 = 8;
const BOTTOM_LEFT: u32 = 6;

/// What a menu item does.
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
    /// The primary mouse button is a finger (Touch) or the mouse (Mouse).
    TouchInput(bool),
    /// Turns the app's Key mapping on or off (`keymap`).
    KeyMapping(bool),
    /// Shows the app's bound keys over it while it runs, or stops.
    KeyHints(bool),
    /// Opens the key mapping editor over the window.
    EditKeys,
    Rotate,
    AppInfo,
}

#[derive(Debug, Clone, PartialEq)]
pub(in crate::display) enum Item {
    Action {
        label: String,
        /// Secondary text at the right (a size).
        detail: String,
        checked: bool,
        enabled: bool,
        action: Action,
    },
    Separator,
    Heading(String),
}

/// An item at its place: `top` and `height` from the menu's top, logical.
#[derive(Debug, Clone, PartialEq)]
pub(in crate::display) struct Row {
    pub top: f32,
    pub height: f32,
    pub item: Item,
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
pub(in crate::display) fn bar_label(mode: SizeMode, rotated: bool) -> String {
    crate::live_settings::with(|s| label(mode, rotated, &s.permissions.window_presets))
        .unwrap_or_else(|| label(mode, rotated, &WindowPresets::default()))
}

/// What the menu shows: the window's mode, whether it is the app's own, the default mode,
/// the content's size now, whether it can turn (the shown activity doesn't fix its
/// orientation), and the user's lists.
pub(super) struct Choices<'a> {
    pub mode: SizeMode,
    pub own: bool,
    pub default: SizeMode,
    pub size_dp: (u32, u32),
    pub can_rotate: bool,
    pub presets: &'a WindowPresets,
    /// The Foldable preview's posture while it is on.
    pub fold: Option<Posture>,
    /// The app's Touch input switch.
    pub touch: bool,
    /// The app's key mapping.
    pub keys: Keys,
}

/// An app's key mapping as the menu shows it: its switch, whether it has bound keys (without
/// any the switch does nothing: with both, the window is locked to the layout's ratio), and
/// whether they show while playing.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub(super) struct Keys {
    pub on: bool,
    pub bound: bool,
    pub hints: bool,
}

/// The menu's items for `c`. Only the app's own mode is checked: "Use default" when it
/// has none.
pub(super) fn items(c: &Choices) -> Vec<Item> {
    let action = |label: String, detail: String, checked: bool, action: Action| Item::Action {
        label,
        detail,
        checked,
        enabled: true,
        action,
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
    items.push(Item::Heading("Input".into()));
    for (label, touch) in [("Mouse", false), ("Touch", true)] {
        items.push(action(
            label.into(),
            String::new(),
            c.touch == touch,
            Action::TouchInput(touch),
        ));
    }
    items.push(Item::Action {
        label: "Key mapping".into(),
        detail: String::new(),
        checked: c.keys.on && c.keys.bound,
        enabled: c.keys.bound,
        action: Action::KeyMapping(!c.keys.on),
    });
    items.push(action(
        "Show keys while playing".into(),
        String::new(),
        c.keys.hints,
        Action::KeyHints(!c.keys.hints),
    ));
    items.push(action(
        "Edit key mapping…".into(),
        String::new(),
        false,
        Action::EditKeys,
    ));
    items.push(Item::Separator);
    // A key mapping's layout is of one shape: the window can't turn under it.
    let key_locked = c.keys.on && c.keys.bound;
    items.push(Item::Action {
        label: "Rotate".into(),
        detail: if key_locked {
            "off with key mapping".into()
        } else {
            String::new()
        },
        checked: false,
        enabled: c.can_rotate && !key_locked,
        action: Action::Rotate,
    });
    items.push(action(
        "App info".into(),
        String::new(),
        false,
        Action::AppInfo,
    ));
    items
}

/// `items` stacked from the top, after the menu's padding.
fn rows(items: Vec<Item>) -> Vec<Row> {
    let mut top = PAD;
    items
        .into_iter()
        .map(|item| {
            let height = match item {
                Item::Action { .. } => ITEM,
                Item::Separator => SEPARATOR,
                Item::Heading(_) => HEADING,
            };
            let row = Row { top, height, item };
            top += height;
            row
        })
        .collect()
}

/// An open size menu.
pub(in crate::display) struct Menu {
    /// The toplevel it belongs to, and its own popup window.
    pub parent: WindowId,
    pub popup: WindowId,
    rows: Vec<Row>,
    hover: Option<usize>,
    /// An item was pressed (it acts on release).
    pressed: bool,
}

impl Menu {
    fn height(&self) -> f32 {
        self.rows.last().map_or(0.0, |r| r.top + r.height) + PAD
    }

    pub(super) fn look(&self, theme: Theme) -> Look {
        Look::Menu(MenuLook {
            content: [
                INSETS[0] as f32,
                INSETS[1] as f32,
                WIDTH as f32,
                self.height(),
            ],
            rows: self.rows.clone(),
            hover: self.hover,
            theme,
        })
    }

    /// The enabled item at `pos` (surface-local, logical).
    fn item_at(&self, (x, y): (f64, f64)) -> Option<usize> {
        let (x, y) = (x as f32 - INSETS[0] as f32, y as f32 - INSETS[1] as f32);
        if x < 0.0 || x >= WIDTH as f32 {
            return None;
        }
        self.rows.iter().position(|r| {
            y >= r.top
                && y < r.top + r.height
                && matches!(r.item, Item::Action { enabled: true, .. })
        })
    }

    /// The enabled item `step` (±1) away from the hovered one, wrapping.
    fn step(&self, step: isize) -> Option<usize> {
        let enabled: Vec<usize> = (0..self.rows.len())
            .filter(|&i| matches!(self.rows[i].item, Item::Action { enabled: true, .. }))
            .collect();
        let n = enabled.len() as isize;
        if n == 0 {
            return None;
        }
        let at = self
            .hover
            .and_then(|h| enabled.iter().position(|&i| i == h))
            .map_or(if step > 0 { -1 } else { 0 }, |p| p as isize);
        Some(enabled[(at + step).rem_euclid(n) as usize])
    }

    fn action(&self, row: usize) -> Option<Action> {
        match self.rows.get(row)?.item {
            Item::Action {
                action,
                enabled: true,
                ..
            } => Some(action),
            _ => None,
        }
    }
}

impl State {
    /// Whether `id` is the size menu's popup (the framework never hears of it).
    pub(in crate::display) fn is_menu(&self, id: WindowId) -> bool {
        self.menu.as_ref().is_some_and(|m| m.popup == id)
    }

    fn set_menu_hover(&mut self, hover: Option<usize>) {
        if let Some(m) = &mut self.menu
            && m.hover != hover
        {
            m.hover = hover;
            let popup = m.popup;
            self.redecorate(popup);
        }
    }

    /// A pointer event on the menu.
    pub(in crate::display) fn menu_pointer(&mut self, e: &PointerEvent) {
        let Some(m) = &self.menu else {
            return;
        };
        let at = m.item_at(e.position);
        match e.kind {
            PointerEventKind::Enter { .. } | PointerEventKind::Motion { .. } => {
                self.set_menu_hover(at)
            }
            PointerEventKind::Leave { .. } => self.set_menu_hover(None),
            PointerEventKind::Press { serial, .. } => {
                self.input_serial = serial;
                if let Some(m) = &mut self.menu {
                    m.pressed = at.is_some();
                }
                self.set_menu_hover(at);
            }
            PointerEventKind::Release { .. } => {
                let pressed = self
                    .menu
                    .as_mut()
                    .is_some_and(|m| std::mem::take(&mut m.pressed));
                if pressed && let Some(row) = at {
                    self.choose(row);
                }
            }
            _ => {}
        }
    }

    /// A key press (evdev code) while the menu has the keyboard.
    pub(in crate::display) fn menu_key(&mut self, code: u32) {
        let Some(m) = &self.menu else {
            return;
        };
        match code {
            103 => self.set_menu_hover(m.step(-1)), // Up
            108 => self.set_menu_hover(m.step(1)),  // Down
            28 | 57 | 96 => {
                // Enter, Space, keypad Enter.
                if let Some(row) = m.hover {
                    self.choose(row);
                }
            }
            1 => {
                // Escape.
                let popup = m.popup;
                self.pending.push((popup, Pending::CloseMenu));
            }
            _ => {}
        }
    }

    /// The compositor dismissed popup `id` (a click outside it): when it is the menu, close it.
    pub(in crate::display) fn menu_dismissed(&mut self, id: WindowId) -> bool {
        if !self.is_menu(id) {
            return false;
        }
        self.pending.push((id, Pending::CloseMenu));
        true
    }

    fn choose(&mut self, row: usize) {
        let Some(m) = &self.menu else {
            return;
        };
        if let Some(action) = m.action(row) {
            if crate::run::verbose() {
                eprintln!("I/droiduin: window {}: size menu {action:?}", m.parent);
            }
            let (parent, popup) = (m.parent, m.popup);
            self.pending.push((popup, Pending::CloseMenu));
            self.pending.push((parent, Pending::Action(action)));
        }
    }
}

impl Display {
    /// Opens toplevel `id`'s size menu below its size button, or closes it when open.
    pub(in crate::display) fn toggle_menu(&mut self, id: WindowId) {
        if let Some(m) = &self.state.menu {
            let popup = m.popup;
            self.close_menu(popup);
            return;
        }
        if self
            .state
            .menu_closed
            .is_some_and(|t| t.elapsed().as_millis() < REOPEN_MS)
        {
            return;
        }
        let Some(w) = self.state.win(id) else {
            return;
        };
        let scale = w.size.scale_120;
        let (mode, own, fold) = (w.policy.mode, w.policy.own, w.fold);
        let size_dp = (
            w.size.width_dp().round() as u32,
            w.size.height_dp().round() as u32,
        );
        let can_rotate = self.state.can_rotate(id);
        let (presets, default) = crate::live_settings::with(|s| {
            let p = &s.permissions;
            (p.window_presets.clone(), p.window_defaults.mode)
        })
        .unwrap_or((WindowPresets::default(), w.policy.defaults.mode));
        let touch = crate::live_settings::package()
            .and_then(|p| crate::live_settings::with(|s| s.permissions.touch_input(p)))
            .unwrap_or(false);
        let keys = crate::live_settings::package()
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
        let Some(Look::Caption(c)) = self.state.look(id) else {
            return;
        };
        let menu = Menu {
            parent: id,
            popup: 0,
            rows: rows(items(&Choices {
                mode,
                own,
                default,
                size_dp,
                can_rotate,
                presets: &presets,
                fold,
                touch,
                keys,
            })),
            hover: None,
            pressed: false,
        };
        // The size button in the window geometry, then relative to the content, which
        // popups are placed from.
        let [gx, gy, ..] = c.geometry;
        let (lx, ly) = self.state.content_offset_logical(id);
        let content = (lx as f32 - gx, ly as f32 - gy);
        let (x0, x1) = c.layout.size;
        let pill_top = (c.bar - 28.0) / 2.0;
        let px = |v: f32| (v * scale as f32 / 120.0).round() as i32;
        let place = Placement {
            anchor_rect: [
                px(x0 - content.0),
                px(pill_top - content.1),
                px(x1 - x0),
                px(28.0),
            ],
            anchor: BOTTOM_RIGHT,
            gravity: BOTTOM_LEFT,
            offset: (0, px(4.0)),
            size: (
                logical_to_px(WIDTH, scale),
                logical_to_px(menu.height().ceil() as u32, scale),
            ),
        };
        let insets = INSETS.map(|v| logical_to_px(v, scale));
        match self.create_popup(id, &place, true, true, insets) {
            Ok(popup) => {
                if crate::run::verbose() {
                    eprintln!("I/droiduin: window {id}: size menu open");
                }
                self.state.menu = Some(Menu { popup, ..menu });
            }
            Err(e) => eprintln!("E/droiduin: window {id}: size menu: {e}"),
        }
    }

    /// Closes the size menu (popup `popup`).
    pub(in crate::display) fn close_menu(&mut self, popup: WindowId) {
        if self.state.is_menu(popup) {
            self.state.menu = None;
            self.state.menu_closed = Some(std::time::Instant::now());
            self.destroy_window(popup);
        }
    }

    /// Does what a size menu item says for toplevel `id`.
    pub(in crate::display) fn menu_action(&mut self, id: WindowId, action: Action) {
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
            Action::Rotate => self.rotate(id),
            Action::AppInfo => self.state.events.push_back(Event::AppInfo { window: id }),
        }
    }
}

#[cfg(test)]
mod tests {
    use settings::WindowPreset;

    use super::*;

    fn choices(mode: SizeMode, presets: &WindowPresets) -> Choices<'_> {
        Choices {
            mode,
            own: true,
            default: SizeMode::Auto,
            size_dp: (420, 900),
            can_rotate: true,
            presets,
            fold: None,
            touch: false,
            keys: Keys::default(),
        }
    }

    fn checked(items: &[Item]) -> Vec<&str> {
        items
            .iter()
            .filter_map(|i| match i {
                Item::Action {
                    label,
                    checked: true,
                    ..
                } => Some(label.as_str()),
                _ => None,
            })
            .collect()
    }

    fn labels(items: &[Item]) -> Vec<String> {
        items
            .iter()
            .map(|i| match i {
                Item::Action { label, detail, .. } if detail.is_empty() => label.clone(),
                Item::Action { label, detail, .. } => format!("{label} ({detail})"),
                Item::Separator => "-".into(),
                Item::Heading(h) => format!("[{h}]"),
            })
            .collect()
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
                "[Input]",
                "Mouse",
                "Touch",
                "Key mapping",
                "Show keys while playing",
                "Edit key mapping…",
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
            (labels[at..labels.len() - 10].to_vec(), checked)
        };
        assert_eq!(on(None).0, ["Foldable preview"]);
        let (flat, checked) = on(Some(Posture::Flat));
        assert_eq!(flat, ["Foldable preview", "Half-opened"]);
        assert_eq!(checked, ["Automatic", "Foldable preview", "Mouse"]);
        let (_, checked) = on(Some(Posture::HalfOpened));
        assert_eq!(
            checked,
            ["Automatic", "Foldable preview", "Half-opened", "Mouse"]
        );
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
        assert_eq!(checked(&menu), ["Use default", "Mouse"]);
        // A hidden or unknown ratio of the app's own still shows, checked.
        let own = items(&choices(SizeMode::Ratio(9, 16), &p));
        assert_eq!(checked(&own), ["9:16", "Mouse"]);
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
        assert_eq!(check(SizeMode::Auto), ["Automatic", "Mouse"]);
        assert_eq!(check(SizeMode::Size(450, 800)), ["Phone", "Mouse"]);
        assert_eq!(check(SizeMode::Size(500, 700)), ["Keep this size", "Mouse"]);
        assert_eq!(check(SizeMode::Ratio(16, 9)), ["16:9", "Mouse"]);
        let touch = items(&Choices {
            touch: true,
            ..choices(SizeMode::Auto, &p)
        });
        assert_eq!(checked(&touch), ["Automatic", "Touch"]);
        let keys = |on, bound, hints| {
            checked(&items(&Choices {
                keys: Keys { on, bound, hints },
                ..choices(SizeMode::Auto, &p)
            }))
            .into_iter()
            .map(str::to_owned)
            .collect::<Vec<_>>()
        };
        assert_eq!(
            keys(true, true, false),
            ["Automatic", "Mouse", "Key mapping"]
        );
        // On without bound keys does nothing, and shows as off.
        assert_eq!(keys(true, false, false), ["Automatic", "Mouse"]);
        assert_eq!(
            keys(false, true, true),
            ["Automatic", "Mouse", "Show keys while playing"]
        );
        // The window can't turn under a key mapping, and Rotate says why.
        let rotate = |on, bound| {
            let all = items(&Choices {
                keys: Keys {
                    on,
                    bound,
                    hints: false,
                },
                ..choices(SizeMode::Auto, &p)
            });
            all.into_iter().find_map(|i| match i {
                Item::Action {
                    detail,
                    enabled,
                    action: Action::Rotate,
                    ..
                } => Some((enabled, detail)),
                _ => None,
            })
        };
        assert_eq!(
            rotate(true, true),
            Some((false, "off with key mapping".into()))
        );
        assert_eq!(rotate(true, false), Some((true, String::new())));
        assert_eq!(rotate(false, true), Some((true, String::new())));
        assert_eq!(label(SizeMode::Size(720, 960), false, &p), "Tablet");
        assert_eq!(label(SizeMode::Auto, false, &p), "Auto");
        assert_eq!(label(SizeMode::Ratio(3, 4), false, &p), "3:4");
        assert_eq!(label(SizeMode::Ratio(16, 9), true, &p), "9:16");
    }

    #[test]
    fn keys_walk_enabled_items_only() {
        let p = WindowPresets::default();
        let menu = Menu {
            parent: 0,
            popup: 1,
            rows: rows(items(&Choices {
                can_rotate: false,
                ..choices(SizeMode::Auto, &p)
            })),
            hover: None,
            pressed: false,
        };
        let first = menu.step(1).unwrap();
        assert_eq!(menu.action(first), Some(Action::Mode(SizeMode::Auto)));
        // Up from nothing wraps to the last item, App info; Rotate is disabled and skipped.
        let last = menu.step(-1).unwrap();
        assert_eq!(menu.action(last), Some(Action::AppInfo));
        let m = Menu {
            hover: Some(last),
            ..menu
        };
        let up = m.step(-1).unwrap();
        assert_eq!(m.action(up), Some(Action::EditKeys));
        // Key mapping takes no hover until the app has bound keys.
        let up = Menu {
            hover: Some(up),
            ..m
        };
        let hints = up.step(-1).unwrap();
        assert_eq!(up.action(hints), Some(Action::KeyHints(true)));
        let m = Menu {
            hover: Some(hints),
            ..up
        };
        let touch = m.step(-1).unwrap();
        assert_eq!(m.action(touch), Some(Action::TouchInput(true)));
        // Separators and headings take no hover.
        assert_eq!(
            m.item_at((20.0, (INSETS[1] as f32 + PAD + 3.0 * ITEM + 2.0) as f64)),
            None
        );
    }
}
