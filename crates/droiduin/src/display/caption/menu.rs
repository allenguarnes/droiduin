//! The title bar's size menu: the app's size modes (the Hub's: Automatic, Resizable, the
//! Phone and Tablet sizes, the current size, locked ratios), Rotate and App info.
//!
//! It is an `xdg_popup` of the toplevel with a grab, below the bar's size button, drawn by the
//! render thread like the bar (`paint`) and handled here: never seen by the framework. A
//! click outside it (`popup_done`) or Escape closes it; the arrow keys, Enter and Space work
//! it from the keyboard. Choosing a mode applies it to the window at once and stores it as the
//! app's mode, as the Hub's app page does (`Display::set_size_mode`).

use settings::{Preset, SizeMode};
use smithay_client_toolkit::seat::pointer::{PointerEvent, PointerEventKind};

use super::{
    super::{Display, Event, Pending, State, WindowId, metrics::logical_to_px, window::Placement},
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
    Mode(SizeMode),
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

/// The size menu's label for `mode` on the bar, turned a quarter when `rotated`.
pub(in crate::display) fn label(mode: SizeMode, rotated: bool) -> String {
    let mode = match mode {
        SizeMode::Size(w, h) if rotated => SizeMode::Size(h, w),
        SizeMode::Ratio(w, h) if rotated => SizeMode::Ratio(h, w),
        m => m,
    };
    match mode {
        SizeMode::Auto => "Auto".into(),
        SizeMode::Resizable => "Resizable".into(),
        SizeMode::Size(w, h) if (w, h) == Preset::Phone.size_dp() => "Phone".into(),
        SizeMode::Size(w, h) if (w, h) == Preset::Tablet.size_dp() => "Tablet".into(),
        SizeMode::Size(w, h) => format!("{w} × {h}"),
        SizeMode::Ratio(w, h) => format!("{w}:{h}"),
    }
}

/// The menu for a window in `mode`, its content now `size_dp`; `can_rotate`: the shown
/// activity doesn't fix its orientation and the window can turn.
pub(super) fn items(mode: SizeMode, size_dp: (u32, u32), can_rotate: bool) -> Vec<Item> {
    let action = |label: &str, detail: String, checked: bool, action: Action| Item::Action {
        label: label.into(),
        detail,
        checked,
        enabled: true,
        action,
    };
    let dims = |(w, h): (u32, u32)| format!("{w} × {h}");
    let phone = Preset::Phone.size_dp();
    let tablet = Preset::Tablet.size_dp();
    let is_size = |s: (u32, u32)| mode == SizeMode::Size(s.0, s.1);
    let own_size = matches!(mode, SizeMode::Size(w, h) if (w, h) != phone && (w, h) != tablet);
    let mut items = vec![
        action(
            "Automatic",
            String::new(),
            mode == SizeMode::Auto,
            Action::Mode(SizeMode::Auto),
        ),
        action(
            "Resizable",
            String::new(),
            mode == SizeMode::Resizable,
            Action::Mode(SizeMode::Resizable),
        ),
        Item::Separator,
        action(
            "Phone",
            dims(phone),
            is_size(phone),
            Action::Mode(SizeMode::Size(phone.0, phone.1)),
        ),
        action(
            "Tablet",
            dims(tablet),
            is_size(tablet),
            Action::Mode(SizeMode::Size(tablet.0, tablet.1)),
        ),
        action(
            "Keep this size",
            dims(match mode {
                SizeMode::Size(w, h) if own_size => (w, h),
                _ => size_dp,
            }),
            own_size,
            Action::Mode(SizeMode::Size(size_dp.0, size_dp.1)),
        ),
        Item::Heading("Locked ratio".into()),
    ];
    for (w, h) in [(9, 16), (3, 4), (16, 9)] {
        items.push(action(
            &format!("{w}:{h}"),
            String::new(),
            mode == SizeMode::Ratio(w, h),
            Action::Mode(SizeMode::Ratio(w, h)),
        ));
    }
    items.push(Item::Separator);
    items.push(Item::Action {
        label: "Rotate".into(),
        detail: String::new(),
        checked: false,
        enabled: can_rotate,
        action: Action::Rotate,
    });
    items.push(action("App info", String::new(), false, Action::AppInfo));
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
            eprintln!("I/droiduin: window {}: size menu {action:?}", m.parent);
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
        let mode = w.policy.mode;
        let size_dp = (
            w.size.width_dp().round() as u32,
            w.size.height_dp().round() as u32,
        );
        let can_rotate = self.state.can_rotate(id);
        let Some(Look::Caption(c)) = self.state.look(id) else {
            return;
        };
        let menu = Menu {
            parent: id,
            popup: 0,
            rows: rows(items(mode, size_dp, can_rotate)),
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
                eprintln!("I/droiduin: window {id}: size menu open");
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
            Action::Mode(mode) => self.set_size_mode(id, mode),
            Action::Rotate => self.rotate(id),
            Action::AppInfo => self.state.events.push_back(Event::AppInfo { window: id }),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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

    #[test]
    fn the_current_mode_is_checked() {
        assert_eq!(
            checked(&items(SizeMode::Auto, (420, 900), true)),
            ["Automatic"]
        );
        assert_eq!(
            checked(&items(SizeMode::Size(420, 900), (420, 900), true)),
            ["Phone"]
        );
        assert_eq!(
            checked(&items(SizeMode::Size(500, 700), (500, 700), true)),
            ["Keep this size"]
        );
        assert_eq!(
            checked(&items(SizeMode::Ratio(16, 9), (900, 506), true)),
            ["16:9"]
        );
        assert_eq!(label(SizeMode::Size(720, 960), false), "Tablet");
        assert_eq!(label(SizeMode::Ratio(3, 4), false), "3:4");
        assert_eq!(label(SizeMode::Ratio(16, 9), true), "9:16");
    }

    #[test]
    fn keys_walk_enabled_items_only() {
        let menu = Menu {
            parent: 0,
            popup: 1,
            rows: rows(items(SizeMode::Auto, (420, 900), false)),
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
        assert_eq!(m.action(up), Some(Action::Mode(SizeMode::Ratio(16, 9))));
        // Separators and headings take no hover.
        assert_eq!(
            m.item_at((20.0, (INSETS[1] as f32 + PAD + 2.0 * ITEM + 2.0) as f64)),
            None
        );
    }
}
