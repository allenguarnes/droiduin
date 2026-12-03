//! The title bar's menus: the size menu (`size`) below the bar's size button, and the Input
//! menu (`input`) below its Input button. This module is what they share: a menu's rows, its
//! popup, and its pointer and keyboard handling.
//!
//! A menu is an `xdg_popup` of the toplevel with a grab, below its button, drawn by the
//! render thread like the bar (`paint`) and handled here: never seen by the framework. One
//! is open at a time. A click outside it (`popup_done`) or Escape closes it; the arrow keys,
//! Enter and Space work it from the keyboard. An item acts once the menu has closed
//! (`Pending::Action`).

mod input;
mod size;

use smithay_client_toolkit::seat::pointer::{PointerEvent, PointerEventKind};

use super::{
    super::{Display, Pending, State, WindowId, metrics::logical_to_px, window::Placement},
    Look, Theme,
    paint::MenuLook,
};
pub(super) use size::bar_label;

/// Padding inside a menu, and row heights.
pub(in crate::display) const PAD: f32 = 4.0;
const ITEM: f32 = 32.0;
const SEPARATOR: f32 = 9.0;
const HEADING: f32 = 28.0;
/// A menu's width, logical.
const WIDTH: u32 = 248;
/// Room for a menu's shadow: left, top, right, bottom.
const INSETS: [u32; 4] = [14, 10, 14, 18];
/// A press on a menu's button this soon after that menu closed (the same click dismissed it)
/// does not open it again.
const REOPEN_MS: u128 = 250;
/// `xdg_positioner` anchor and gravity: bottom right, bottom left.
const BOTTOM_RIGHT: u32 = 8;
const BOTTOM_LEFT: u32 = 6;

/// One of the bar's menus.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::display) enum Kind {
    Size,
    Input,
}

impl Kind {
    /// The menu's name in the log.
    fn name(self) -> &'static str {
        match self {
            Kind::Size => "size",
            Kind::Input => "input",
        }
    }
}

/// What a menu item does.
#[derive(Clone, Copy, PartialEq)]
pub(in crate::display) enum Action {
    Size(size::Action),
    Input(input::Action),
}

impl std::fmt::Debug for Action {
    /// The menu's own action, as the log names it.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Action::Size(a) => a.fmt(f),
            Action::Input(a) => a.fmt(f),
        }
    }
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

/// An open menu.
pub(in crate::display) struct Menu {
    /// The toplevel it belongs to, and its own popup window.
    pub parent: WindowId,
    pub popup: WindowId,
    kind: Kind,
    rows: Vec<Row>,
    hover: Option<usize>,
    /// An item was pressed (it acts on release).
    pressed: bool,
}

impl Menu {
    fn new(parent: WindowId, kind: Kind, items: Vec<Item>) -> Menu {
        Menu {
            parent,
            popup: 0,
            kind,
            rows: rows(items),
            hover: None,
            pressed: false,
        }
    }

    pub(super) fn kind(&self) -> Kind {
        self.kind
    }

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
    /// Whether `id` is the open menu's popup (the framework never hears of it).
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
                eprintln!(
                    "I/droiduin: window {}: {} menu {action:?}",
                    m.parent,
                    m.kind.name()
                );
            }
            let (parent, popup) = (m.parent, m.popup);
            self.pending.push((popup, Pending::CloseMenu));
            self.pending.push((parent, Pending::Action(action)));
        }
    }
}

impl Display {
    /// Opens the menu toplevel `id`'s bar asked for below its button, or closes it when it
    /// is open.
    pub(in crate::display) fn toggle_menu(&mut self, id: WindowId) {
        let Some(d) = self.state.win(id).and_then(|w| w.decor.as_ref()) else {
            return;
        };
        let (kind, closed) = (d.menu_asked, d.menu_closed);
        if let Some(m) = &self.state.menu {
            let (popup, same) = (m.popup, m.parent == id && m.kind == kind);
            self.close_menu(popup);
            if same {
                return;
            }
        } else if closed == Some(kind)
            && self
                .state
                .menu_closed
                .is_some_and(|t| t.elapsed().as_millis() < REOPEN_MS)
        {
            return;
        }
        let Some(scale) = self.state.win(id).map(|w| w.size.scale_120) else {
            return;
        };
        let items = match kind {
            Kind::Size => self.size_items(id),
            Kind::Input => Some(input::items_now()),
        };
        let (Some(items), Some(Look::Caption(c))) = (items, self.state.look(id)) else {
            return;
        };
        let menu = Menu::new(id, kind, items);
        // The menu's button in the window geometry, then relative to the content, which
        // popups are placed from.
        let [gx, gy, ..] = c.geometry;
        let (lx, ly) = self.state.content_offset_logical(id);
        let content = (lx as f32 - gx, ly as f32 - gy);
        let (x0, x1) = match kind {
            Kind::Size => c.layout.size,
            Kind::Input => c.layout.input,
        };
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
                    eprintln!("I/droiduin: window {id}: {} menu open", kind.name());
                }
                self.state.menu = Some(Menu { popup, ..menu });
                // The bar shows its button held while its menu is open.
                self.state.redecorate(id);
            }
            Err(e) => eprintln!("E/droiduin: window {id}: {} menu: {e}", kind.name()),
        }
    }

    /// Closes the open menu (popup `popup`).
    pub(in crate::display) fn close_menu(&mut self, popup: WindowId) {
        let Some(m) = self.state.menu.take_if(|m| m.popup == popup) else {
            return;
        };
        self.state.menu_closed = Some(std::time::Instant::now());
        if let Some(d) = self.state.win_mut(m.parent).and_then(|w| w.decor.as_mut()) {
            d.menu_closed = Some(m.kind);
        }
        self.state.redecorate(m.parent);
        self.destroy_window(popup);
    }

    /// Does what a menu item says for toplevel `id`.
    pub(in crate::display) fn menu_action(&mut self, id: WindowId, action: Action) {
        match action {
            Action::Size(action) => self.size_action(id, action),
            Action::Input(action) => self.input_action(id, action),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The labels of the checked items.
    pub(super) fn checked(items: &[Item]) -> Vec<&str> {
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

    /// The items as text: `label (detail)`, `-` for a separator, `[heading]`.
    pub(super) fn labels(items: &[Item]) -> Vec<String> {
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

    fn item(label: &str, enabled: bool, action: input::Action) -> Item {
        Item::Action {
            label: label.into(),
            detail: String::new(),
            checked: false,
            enabled,
            action: Action::Input(action),
        }
    }

    #[test]
    fn keys_and_the_pointer_take_enabled_items_only() {
        use input::Action::{EditKeys, KeyHints, KeyMapping, TouchInput};
        let menu = Menu::new(
            0,
            Kind::Input,
            vec![
                Item::Heading("Pointer".into()),
                item("Mouse", true, TouchInput(false)),
                item("Touch", true, TouchInput(true)),
                Item::Separator,
                item("Key mapping", false, KeyMapping(true)),
                item("Show keys while playing", true, KeyHints(true)),
                item("Edit key mapping…", true, EditKeys),
            ],
        );
        let first = menu.step(1).unwrap();
        assert_eq!(menu.action(first), Some(Action::Input(TouchInput(false))));
        // Up from nothing wraps to the last item.
        let last = menu.step(-1).unwrap();
        assert_eq!(menu.action(last), Some(Action::Input(EditKeys)));
        let m = Menu {
            hover: Some(last),
            ..menu
        };
        // Down from the last item wraps to the first.
        assert_eq!(m.step(1), Some(first));
        let hints = m.step(-1).unwrap();
        assert_eq!(m.action(hints), Some(Action::Input(KeyHints(true))));
        // A disabled item takes no hover and does nothing: up from the hints is Touch.
        let m = Menu {
            hover: Some(hints),
            ..m
        };
        let touch = m.step(-1).unwrap();
        assert_eq!(m.action(touch), Some(Action::Input(TouchInput(true))));
        assert_eq!(m.action(4), None);
        // Headings, separators and disabled items are not under the pointer; items are.
        let y = |row: f32| (INSETS[1] as f32 + PAD + row) as f64;
        let x = INSETS[0] as f64 + 20.0;
        assert_eq!(m.item_at((x, y(HEADING / 2.0))), None);
        assert_eq!(m.item_at((x, y(HEADING + 2.0 * ITEM + 2.0))), None);
        let disabled = HEADING + 2.0 * ITEM + SEPARATOR + 2.0;
        assert_eq!(m.item_at((x, y(disabled))), None);
        assert_eq!(m.item_at((x, y(HEADING + ITEM + 2.0))), Some(touch));
        assert_eq!(m.item_at((INSETS[0] as f64 - 2.0, y(HEADING + 2.0))), None);
    }
}
