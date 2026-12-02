//! The key mapping editor's state: the layout being edited, which of its controls is
//! selected or dragged, and what each click and key does to them. Positions are logical
//! units of the window's content area; `paint` draws the same geometry.
//!
//! - A click on empty space adds a marker and selects it; the next key (or game controller
//!   button) binds it. A click on the selected marker binds the mouse button clicked instead
//!   (mouse buttons tap while mouse-look is on).
//! - The Joystick button adds the joystick (W, A, S and D, where they are free) and selects
//!   it. While it is selected, keys bind its directions in turn (up, left, down, right), and
//!   pushing a game controller's stick or D-pad makes that stick drive it.
//! - The Mouse look button adds mouse-look's anchor (toggled by the backquote key, when it
//!   is free) and selects it. While it is selected, a key becomes its toggle, and the − and
//!   + under it change its sensitivity.
//! - A press on a control selects it; dragging moves it, and dragging the ring of the
//!   joystick or of mouse-look sets its radius.
//! - Delete or Backspace, or the selected control's remove badge, removes it.
//! - Escape or the Done button ends the editing. Markers never bound are not kept.
//!
//! A trigger does one thing: bound again, it leaves what it did. Escape, Delete and
//! Backspace are the editor's own, so they can't be bound.

use settings::{
    Joystick, KeyLayout, KeyTap, MouseLook, PadStick,
    keymap::{MOUSE_LEFT, UP},
};

/// A marker's radius.
pub(super) const MARKER: f32 = 22.0;
/// The selected control's remove badge: its radius, and its center from the control's.
pub(super) const REMOVE: f32 = 9.0;
pub(super) const REMOVE_AT: (f32, f32) = (17.0, -17.0);
/// Mouse-look's sensitivity buttons while it is selected: their radius, and the center of
/// the faster one from the anchor (the slower one mirrors it).
pub(super) const SPEED: f32 = 10.0;
pub(super) const SPEED_AT: (f32, f32) = (30.0, 40.0);
/// The Done button's size, and its distance from the content's top right corner.
const DONE: (f32, f32) = (72.0, 32.0);
/// The buttons under it that add the joystick and mouse-look.
const ADD: (f32, f32) = (104.0, 28.0);
pub(super) const MARGIN: f32 = 12.0;
const GAP: f32 = 8.0;
/// How near its ring a press is on it.
const RING: f32 = 8.0;
/// How far a press may move and still be a click.
const CLICK: f32 = 4.0;

/// Android key codes the editor keeps for itself.
const KEYCODE_DEL: i32 = 67;
const KEYCODE_ESCAPE: i32 = 111;
const KEYCODE_FORWARD_DEL: i32 = 112;

/// One of the layout's controls.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Item {
    Tap(usize),
    Stick,
    Look,
}

/// What the pointer pressed besides a control of the layout.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Control {
    Done,
    AddStick,
    AddLook,
    Remove,
    Slower,
    Faster,
}

/// What an input did.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Outcome {
    Nothing,
    /// The controls or their looks changed: draw again.
    Changed,
    /// The user finished: save and close.
    Done,
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Drag {
    /// Moving the control, the pointer this far from its center.
    Move(Item, (f32, f32)),
    /// Setting the radius of the joystick or of mouse-look.
    Ring(Item),
}

pub(super) struct Editor {
    /// The markers; key 0 until bound.
    taps: Vec<KeyTap>,
    stick: Option<Joystick>,
    look: Option<MouseLook>,
    selected: Option<Item>,
    /// The joystick direction the next key binds, while the joystick is selected.
    next: usize,
    drag: Option<Drag>,
    /// The press was on the marker already selected, here: released without a move, it
    /// was a click.
    click: Option<(f32, f32)>,
    pressed: Option<Control>,
}

/// The rect (x, y, width, height) of the Done button or of one that adds a control, in a
/// content area `width` wide.
pub(super) fn button_rect(control: Control, width: f32) -> [f32; 4] {
    let add = |row: f32| {
        [
            width - MARGIN - ADD.0,
            MARGIN + DONE.1 + GAP + row * (ADD.1 + GAP),
            ADD.0,
            ADD.1,
        ]
    };
    match control {
        Control::AddStick => add(0.0),
        Control::AddLook => add(1.0),
        _ => [width - MARGIN - DONE.0, MARGIN, DONE.0, DONE.1],
    }
}

fn within((x, y): (f32, f32), [rx, ry, rw, rh]: [f32; 4]) -> bool {
    x >= rx && x < rx + rw && y >= ry && y < ry + rh
}

fn far(a: (f32, f32), b: (f32, f32)) -> f32 {
    (a.0 - b.0).hypot(a.1 - b.1)
}

impl Editor {
    /// An editor of `layout` (none: a new layout).
    pub(super) fn new(layout: Option<&KeyLayout>) -> Editor {
        Editor {
            taps: layout.map_or_else(Vec::new, |l| l.taps.clone()),
            stick: layout.and_then(|l| l.stick),
            look: layout.and_then(|l| l.look),
            selected: None,
            next: UP,
            drag: None,
            click: None,
            pressed: None,
        }
    }

    /// The markers: each tap, and whether it is selected.
    pub(super) fn markers(&self) -> impl Iterator<Item = (KeyTap, bool)> + '_ {
        self.taps
            .iter()
            .enumerate()
            .map(|(i, t)| (*t, self.selected == Some(Item::Tap(i))))
    }

    /// The joystick, and while it is selected the direction the next key binds.
    pub(super) fn stick(&self) -> Option<(Joystick, Option<usize>)> {
        let next = (self.selected == Some(Item::Stick)).then_some(self.next);
        self.stick.map(|s| (s, next))
    }

    /// Mouse-look, and whether it is selected.
    pub(super) fn look(&self) -> Option<(MouseLook, bool)> {
        self.look.map(|l| (l, self.selected == Some(Item::Look)))
    }

    /// The button held down.
    pub(super) fn pressed(&self) -> Option<Control> {
        self.pressed
    }

    /// What is bound, as a layout of `ratio`.
    pub(super) fn layout(&self, ratio: (u32, u32)) -> KeyLayout {
        let mut layout = KeyLayout::new(ratio);
        layout.taps.extend(self.taps.iter().filter(|t| t.key != 0));
        layout.stick = self.stick;
        layout.look = self.look;
        layout
    }

    fn center(&self, item: Item, size: (f32, f32)) -> Option<(f32, f32)> {
        let (x, y) = match item {
            Item::Tap(i) => (self.taps[i].x, self.taps[i].y),
            Item::Stick => self.stick.map(|s| (s.x, s.y))?,
            Item::Look => self.look.map(|l| (l.x, l.y))?,
        };
        Some((x * size.0, y * size.1))
    }

    /// The radius of the joystick's ring or of mouse-look's reach.
    fn radius(&self, item: Item, size: (f32, f32)) -> Option<f32> {
        match item {
            Item::Tap(_) => None,
            Item::Stick => self.stick.map(|s| s.place(size).1),
            Item::Look => self.look.map(|l| l.place(size).1),
        }
    }

    /// The topmost control at `at`: a marker, then a center, then a ring.
    fn item_at(&self, at: (f32, f32), size: (f32, f32)) -> Option<(Item, bool)> {
        let on = |item| {
            self.center(item, size)
                .is_some_and(|c| far(at, c) <= MARKER)
        };
        let on_ring = |item| {
            let ring = self.center(item, size).zip(self.radius(item, size));
            ring.is_some_and(|(c, r)| (far(at, c) - r).abs() <= RING)
        };
        let centers = (0..self.taps.len())
            .rev()
            .map(Item::Tap)
            .chain([Item::Stick, Item::Look]);
        if let Some(item) = centers.into_iter().find(|i| on(*i)) {
            return Some((item, false));
        }
        [Item::Stick, Item::Look]
            .into_iter()
            .find(|i| on_ring(*i))
            .map(|i| (i, true))
    }

    fn control_at(&self, at: (f32, f32), size: (f32, f32)) -> Option<Control> {
        for button in [Control::Done, Control::AddStick, Control::AddLook] {
            if within(at, button_rect(button, size.0)) {
                return Some(button);
            }
        }
        let selected = self.selected?;
        let (cx, cy) = self.center(selected, size)?;
        // A little more than the badges: they are small.
        let on = |dx: f32, dy: f32, r: f32| far(at, (cx + dx, cy + dy)) <= r + 3.0;
        if on(REMOVE_AT.0, REMOVE_AT.1, REMOVE) {
            Some(Control::Remove)
        } else if selected != Item::Look {
            None
        } else if on(SPEED_AT.0, SPEED_AT.1, SPEED) {
            Some(Control::Faster)
        } else if on(-SPEED_AT.0, SPEED_AT.1, SPEED) {
            Some(Control::Slower)
        } else {
            None
        }
    }

    fn select(&mut self, item: Item) {
        if self.selected != Some(item) {
            self.next = UP;
        }
        self.selected = Some(item);
    }

    /// The primary button went down at `at` in a content area of `size`.
    pub(super) fn press(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        if size.0 <= 0.0 || size.1 <= 0.0 {
            return Outcome::Nothing;
        }
        self.click = None;
        self.pressed = self.control_at(at, size);
        if self.pressed.is_some() {
            return Outcome::Changed;
        }
        match self.item_at(at, size) {
            Some((item, true)) => {
                self.select(item);
                self.drag = Some(Drag::Ring(item));
            }
            Some((item, false)) => {
                if self.selected == Some(item) && matches!(item, Item::Tap(_)) {
                    self.click = Some(at);
                }
                let (cx, cy) = self.center(item, size).unwrap_or(at);
                self.select(item);
                self.drag = Some(Drag::Move(item, (at.0 - cx, at.1 - cy)));
            }
            None => {
                self.taps.push(KeyTap {
                    key: 0,
                    x: (at.0 / size.0).clamp(0.0, 1.0),
                    y: (at.1 / size.1).clamp(0.0, 1.0),
                });
                self.select(Item::Tap(self.taps.len() - 1));
            }
        }
        Outcome::Changed
    }

    /// The pointer moved to `at`: a held control follows it, inside the content, or its
    /// ring does.
    pub(super) fn motion(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        let Some(drag) = self.drag else {
            return Outcome::Nothing;
        };
        if size.0 <= 0.0 || size.1 <= 0.0 {
            return Outcome::Nothing;
        }
        if self.click.is_some_and(|from| far(at, from) <= CLICK) {
            return Outcome::Nothing;
        }
        self.click = None;
        match drag {
            Drag::Move(item, (dx, dy)) => {
                let x = ((at.0 - dx) / size.0).clamp(0.0, 1.0);
                let y = ((at.1 - dy) / size.1).clamp(0.0, 1.0);
                match item {
                    Item::Tap(i) => (self.taps[i].x, self.taps[i].y) = (x, y),
                    Item::Stick => {
                        if let Some(s) = &mut self.stick {
                            (s.x, s.y) = (x, y);
                        }
                    }
                    Item::Look => {
                        if let Some(l) = &mut self.look {
                            (l.x, l.y) = (x, y);
                        }
                    }
                }
            }
            Drag::Ring(item) => {
                let Some(center) = self.center(item, size) else {
                    return Outcome::Nothing;
                };
                let r = far(at, center) / size.0.min(size.1);
                match item {
                    Item::Stick => {
                        if let Some(s) = &mut self.stick {
                            s.radius = r.clamp(Joystick::RADIUS.0, Joystick::RADIUS.1);
                        }
                    }
                    Item::Look => {
                        if let Some(l) = &mut self.look {
                            l.reach = r.clamp(MouseLook::REACH.0, MouseLook::REACH.1);
                        }
                    }
                    Item::Tap(_) => {}
                }
            }
        }
        Outcome::Changed
    }

    /// The primary button went up at `at`: a control pressed and released on acts.
    /// `mouse`: it was a mouse's button (a click on the selected marker binds it), not a
    /// finger.
    pub(super) fn release(&mut self, at: (f32, f32), size: (f32, f32), mouse: bool) -> Outcome {
        self.drag = None;
        if self.click.take().is_some() && mouse {
            return self.key(MOUSE_LEFT);
        }
        let Some(pressed) = self.pressed.take() else {
            return Outcome::Nothing;
        };
        if self.control_at(at, size) != Some(pressed) {
            return Outcome::Changed;
        }
        match pressed {
            Control::Done => return Outcome::Done,
            Control::Remove => {
                self.remove_selected();
            }
            Control::AddStick => {
                if self.stick.is_none() {
                    let mut stick = Joystick::new(0.25, 0.75);
                    for key in &mut stick.keys {
                        *key = self.unless_bound(*key);
                    }
                    self.stick = Some(stick);
                }
                self.select(Item::Stick);
            }
            Control::AddLook => {
                if self.look.is_none() {
                    let mut look = MouseLook::new(0.7, 0.45);
                    look.toggle = self.unless_bound(look.toggle);
                    self.look = Some(look);
                }
                self.select(Item::Look);
            }
            Control::Slower | Control::Faster => {
                if let Some(l) = &mut self.look {
                    let tenths = (l.sensitivity * 10.0).round()
                        + if pressed == Control::Faster {
                            1.0
                        } else {
                            -1.0
                        };
                    let (min, max) = MouseLook::SENSITIVITY;
                    l.sensitivity = (tenths / 10.0).clamp(min, max);
                }
            }
        }
        Outcome::Changed
    }

    /// Another mouse button (the trigger `code`) went down at `at`: on the selected marker,
    /// it binds it.
    pub(super) fn button(&mut self, code: i32, at: (f32, f32), size: (f32, f32)) -> Outcome {
        match (self.selected, self.item_at(at, size)) {
            (Some(Item::Tap(i)), Some((Item::Tap(j), _))) if i == j => self.key(code),
            _ => Outcome::Nothing,
        }
    }

    /// A game controller's stick or D-pad was pushed: it drives the joystick while the
    /// joystick is selected. `None`: the push is not the editor's.
    pub(super) fn pad(&mut self, pad: PadStick) -> Option<Outcome> {
        let stick = self.stick.as_mut()?;
        if self.selected != Some(Item::Stick) {
            return None;
        }
        Some(if stick.pad.replace(pad) == Some(pad) {
            Outcome::Nothing
        } else {
            Outcome::Changed
        })
    }

    /// `key`, or no key when something is bound to it already.
    fn unless_bound(&self, key: i32) -> i32 {
        let bound = self.taps.iter().any(|t| t.key == key)
            || self.stick.is_some_and(|s| s.keys.contains(&key))
            || self.look.is_some_and(|l| l.toggle == key);
        if bound { 0 } else { key }
    }

    /// Takes trigger `code` from whatever it does (its marker goes), but for marker `keep`:
    /// returns where that marker is then.
    fn free(&mut self, code: i32, keep: Option<usize>) -> Option<usize> {
        let mut keep = keep;
        let mut i = 0;
        while i < self.taps.len() {
            if self.taps[i].key == code && keep != Some(i) {
                self.taps.remove(i);
                keep = keep.map(|k| if i < k { k - 1 } else { k });
            } else {
                i += 1;
            }
        }
        if let Some(s) = &mut self.stick {
            for k in s.keys.iter_mut().filter(|k| **k == code) {
                *k = 0;
            }
        }
        if let Some(l) = self.look.as_mut().filter(|l| l.toggle == code) {
            l.toggle = 0;
        }
        keep
    }

    /// A key or game controller button (Android key code) went down.
    pub(super) fn key(&mut self, code: i32) -> Outcome {
        match code {
            KEYCODE_ESCAPE => return Outcome::Done,
            KEYCODE_DEL | KEYCODE_FORWARD_DEL => {
                return if self.remove_selected() {
                    Outcome::Changed
                } else {
                    Outcome::Nothing
                };
            }
            code if code <= 0 => return Outcome::Nothing,
            _ => {}
        }
        self.drag = None;
        match self.selected {
            None => return Outcome::Nothing,
            Some(Item::Tap(i)) => {
                if let Some(i) = self.free(code, Some(i)) {
                    self.taps[i].key = code;
                }
                self.selected = None;
            }
            Some(Item::Stick) => {
                self.free(code, None);
                if let Some(s) = &mut self.stick {
                    s.keys[self.next] = code;
                }
                self.next += 1;
                if self.next == 4 {
                    self.next = UP;
                    self.selected = None;
                }
            }
            Some(Item::Look) => {
                self.free(code, None);
                if let Some(l) = &mut self.look {
                    l.toggle = code;
                }
                self.selected = None;
            }
        }
        Outcome::Changed
    }

    fn remove_selected(&mut self) -> bool {
        self.drag = None;
        match self.selected.take() {
            Some(Item::Tap(i)) => {
                self.taps.remove(i);
            }
            Some(Item::Stick) => self.stick = None,
            Some(Item::Look) => self.look = None,
            None => return false,
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const SIZE: (f32, f32) = (400.0, 800.0);
    const A: i32 = 29;
    const B: i32 = 30;
    const W: i32 = 51;

    fn click(e: &mut Editor, at: (f32, f32)) -> Outcome {
        e.press(at, SIZE);
        e.release(at, SIZE, true)
    }

    fn button(e: &mut Editor, control: Control) -> Outcome {
        let [x, y, w, h] = button_rect(control, SIZE.0);
        click(e, (x + w / 2.0, y + h / 2.0))
    }

    fn text(e: &Editor) -> String {
        e.layout((1, 2)).format()
    }

    fn editor(layout: &str) -> Editor {
        Editor::new(Some(&KeyLayout::parse(layout).unwrap()))
    }

    #[test]
    fn a_click_adds_a_marker_and_a_key_binds_it() {
        let mut e = Editor::new(None);
        // Keys bind nothing until a marker is selected.
        assert_eq!(e.key(A), Outcome::Nothing);
        click(&mut e, (100.0, 600.0));
        assert_eq!(
            e.markers().map(|(t, s)| (t.key, s)).collect::<Vec<_>>(),
            [(0, true)]
        );
        // Not bound yet: not in the layout.
        assert_eq!(text(&e), "1:2");
        assert_eq!(e.key(A), Outcome::Changed);
        assert_eq!(text(&e), "1:2 A@0.25,0.75");
        // Bound and no longer selected: the next key is not for it.
        assert_eq!(e.key(B), Outcome::Nothing);
        assert_eq!(text(&e), "1:2 A@0.25,0.75");
    }

    #[test]
    fn dragging_moves_a_marker_inside_the_content() {
        let mut e = editor("1:2 A@0.25,0.75");
        // Grabbed 10 px right of its center: it keeps that offset.
        e.press((110.0, 600.0), SIZE);
        assert_eq!(e.motion((210.0, 400.0), SIZE), Outcome::Changed);
        e.release((210.0, 400.0), SIZE, true);
        assert_eq!(text(&e), "1:2 A@0.5,0.5");
        // Released: motion moves nothing.
        assert_eq!(e.motion((0.0, 0.0), SIZE), Outcome::Nothing);
        // Out of the window: it stays inside. The marker was selected, but a drag is no
        // click: it keeps its key.
        e.press((200.0, 400.0), SIZE);
        e.motion((900.0, -50.0), SIZE);
        e.release((900.0, -50.0), SIZE, true);
        assert_eq!(text(&e), "1:2 A@1,0");
    }

    #[test]
    fn a_key_already_bound_moves_to_the_selected_marker() {
        let mut e = editor("1:2 A@0.25,0.25 B@0.75,0.75");
        // Select B's marker and press A: A is here now, and its old marker is gone.
        click(&mut e, (300.0, 600.0));
        assert_eq!(e.key(A), Outcome::Changed);
        assert_eq!(text(&e), "1:2 A@0.75,0.75");
        // A new marker taking a bound key the same way.
        click(&mut e, (40.0, 80.0));
        e.key(A);
        assert_eq!(text(&e), "1:2 A@0.1,0.1");
    }

    #[test]
    fn a_click_on_the_selected_marker_binds_the_mouse_button() {
        let mut e = editor("1:2 A@0.25,0.25");
        // The first click selects; the second, without a move to speak of, binds.
        assert_eq!(click(&mut e, (100.0, 200.0)), Outcome::Nothing);
        e.press((100.0, 200.0), SIZE);
        assert_eq!(e.motion((102.0, 201.0), SIZE), Outcome::Nothing);
        assert_eq!(e.release((102.0, 201.0), SIZE, true), Outcome::Changed);
        assert_eq!(text(&e), "1:2 MOUSE_LEFT@0.25,0.25");
        // A finger's tap on the selected marker binds nothing.
        click(&mut e, (100.0, 200.0));
        e.press((100.0, 200.0), SIZE);
        assert_eq!(e.release((100.0, 200.0), SIZE, false), Outcome::Nothing);
        // Another button, on the selected marker only.
        let right = settings::keymap::MOUSE_RIGHT;
        assert_eq!(e.button(right, (300.0, 600.0), SIZE), Outcome::Nothing);
        assert_eq!(e.button(right, (100.0, 200.0), SIZE), Outcome::Changed);
        assert_eq!(text(&e), "1:2 MOUSE_RIGHT@0.25,0.25");
        // Not selected any more.
        assert_eq!(e.button(right, (100.0, 200.0), SIZE), Outcome::Nothing);
    }

    #[test]
    fn delete_and_the_badge_remove_the_selected_marker() {
        let mut e = editor("1:2 A@0.25,0.25 B@0.75,0.75");
        // Nothing selected: Delete does nothing.
        assert_eq!(e.key(KEYCODE_DEL), Outcome::Nothing);
        click(&mut e, (100.0, 200.0));
        assert_eq!(e.key(KEYCODE_FORWARD_DEL), Outcome::Changed);
        assert_eq!(text(&e), "1:2 B@0.75,0.75");
        // The badge of the selected marker, pressed and released on it.
        click(&mut e, (300.0, 600.0));
        let badge = (300.0 + REMOVE_AT.0, 600.0 + REMOVE_AT.1);
        e.press(badge, SIZE);
        // Released elsewhere: nothing happens.
        assert_eq!(e.release((10.0, 700.0), SIZE, true), Outcome::Changed);
        assert_eq!(text(&e), "1:2 B@0.75,0.75");
        assert_eq!(click(&mut e, badge), Outcome::Changed);
        assert_eq!(text(&e), "1:2");
    }

    #[test]
    fn escape_and_done_finish() {
        let mut e = Editor::new(None);
        assert_eq!(e.key(KEYCODE_ESCAPE), Outcome::Done);
        let [x, y, w, h] = button_rect(Control::Done, SIZE.0);
        let on = (x + w / 2.0, y + h / 2.0);
        assert_eq!(e.press(on, SIZE), Outcome::Changed);
        assert_eq!(e.pressed(), Some(Control::Done));
        assert_eq!(e.release(on, SIZE, true), Outcome::Done);
        // Done added no marker.
        assert_eq!(e.markers().count(), 0);
    }

    #[test]
    fn the_joystick_is_added_moved_sized_and_bound() {
        let mut e = editor("1:2 W@0.5,0.1");
        assert_eq!(button(&mut e, Control::AddStick), Outcome::Changed);
        // W is taken: up has no key yet, and is the direction the next key binds.
        assert_eq!(text(&e), "1:2 W@0.5,0.1 STICK:-,A,S,D@0.25,0.75,0.12");
        assert_eq!(e.stick().unwrap().1, Some(UP));
        // Its center is at (100,600), its ring 48 from it. Dragging the center moves it.
        e.press((100.0, 600.0), SIZE);
        e.motion((200.0, 400.0), SIZE);
        e.release((200.0, 400.0), SIZE, true);
        // Dragging the ring sets the radius: 100 of the 400 px shorter side.
        e.press((248.0, 400.0), SIZE);
        e.motion((200.0, 300.0), SIZE);
        e.release((200.0, 300.0), SIZE, true);
        assert_eq!(text(&e), "1:2 W@0.5,0.1 STICK:-,A,S,D@0.5,0.5,0.25");
        // Keys bind the directions in turn; W leaves its marker, B is bound twice and
        // keeps its last direction; the fourth key ends the turn.
        for key in [W, B, B, A] {
            assert_eq!(e.key(key), Outcome::Changed);
        }
        assert_eq!(text(&e), "1:2 STICK:W,-,B,A@0.5,0.5,0.25");
        assert_eq!(e.stick().unwrap().1, None);
        assert_eq!(e.key(B), Outcome::Nothing);
        // A controller's stick drives it while it is selected, and only then.
        assert_eq!(e.pad(PadStick::Left), None);
        assert_eq!(button(&mut e, Control::AddStick), Outcome::Changed);
        assert_eq!(e.pad(PadStick::Hat), Some(Outcome::Changed));
        assert_eq!(e.pad(PadStick::Hat), Some(Outcome::Nothing));
        assert_eq!(text(&e), "1:2 STICK:W,-,B,A,PAD_HAT@0.5,0.5,0.25");
        // Selected again from its center, and removed.
        click(&mut e, (40.0, 700.0));
        e.key(KEYCODE_ESCAPE);
        click(&mut e, (200.0, 400.0));
        assert_eq!(e.key(KEYCODE_DEL), Outcome::Changed);
        assert_eq!(e.stick(), None);
        assert_eq!(e.pad(PadStick::Left), None);
    }

    #[test]
    fn mouse_look_is_added_bound_and_tuned() {
        let mut e = Editor::new(None);
        assert_eq!(button(&mut e, Control::AddLook), Outcome::Changed);
        assert_eq!(text(&e), "1:2 LOOK:GRAVE,1@0.7,0.45,0.25");
        assert_eq!(e.look().map(|(_, selected)| selected), Some(true));
        // Its anchor is at (280,360). The + and − under it, while it is selected.
        let faster = (280.0 + SPEED_AT.0, 360.0 + SPEED_AT.1);
        let slower = (280.0 - SPEED_AT.0, 360.0 + SPEED_AT.1);
        click(&mut e, faster);
        click(&mut e, faster);
        assert_eq!(text(&e), "1:2 LOOK:GRAVE,1.2@0.7,0.45,0.25");
        for _ in 0..20 {
            click(&mut e, slower);
        }
        assert_eq!(text(&e), "1:2 LOOK:GRAVE,0.1@0.7,0.45,0.25");
        // The next key is its toggle, and ends its turn: the − is empty space again.
        assert_eq!(e.key(A), Outcome::Changed);
        assert_eq!(text(&e), "1:2 LOOK:A,0.1@0.7,0.45,0.25");
        click(&mut e, slower);
        assert_eq!(e.markers().count(), 1);
        e.key(KEYCODE_DEL);
        // Its ring (100 from the anchor) sets its reach.
        e.press((280.0, 460.0), SIZE);
        e.motion((280.0, 560.0), SIZE);
        e.release((280.0, 560.0), SIZE, true);
        assert_eq!(text(&e), "1:2 LOOK:A,0.1@0.7,0.45,0.5");
        // A marker taking its toggle leaves it without one.
        click(&mut e, (40.0, 80.0));
        e.key(A);
        assert_eq!(text(&e), "1:2 A@0.1,0.1 LOOK:-,0.1@0.7,0.45,0.5");
        // Selected from its center, and removed by its badge.
        click(&mut e, (280.0, 360.0));
        click(&mut e, (280.0 + REMOVE_AT.0, 360.0 + REMOVE_AT.1));
        assert_eq!(text(&e), "1:2 A@0.1,0.1");
    }
}
