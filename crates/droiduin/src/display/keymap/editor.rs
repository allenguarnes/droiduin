//! The key mapping editor's state: the markers being edited, which one is selected or
//! dragged, and what each click and key does to them. Positions are logical units of the
//! window's content area; `paint` draws the same geometry.
//!
//! - A click on empty space adds a marker and selects it; the next key (or game controller
//!   button) binds it. A key already on another marker moves here: that marker goes.
//! - A press on a marker selects it; dragging moves it.
//! - Delete or Backspace, or the selected marker's remove badge, removes the selected marker.
//! - Escape or the Done button ends the editing. Markers never bound are not kept.
//!
//! Escape, Delete and Backspace are the editor's own, so they can't be bound.

use settings::{KeyLayout, KeyTap};

/// A marker's radius.
pub(super) const MARKER: f32 = 22.0;
/// The selected marker's remove badge: its radius, and its center from the marker's.
pub(super) const REMOVE: f32 = 9.0;
pub(super) const REMOVE_AT: (f32, f32) = (17.0, -17.0);
/// The Done button's size, and its distance from the content's top right corner.
const DONE: (f32, f32) = (72.0, 32.0);
pub(super) const MARGIN: f32 = 12.0;

/// Android key codes the editor keeps for itself.
const KEYCODE_DEL: i32 = 67;
const KEYCODE_ESCAPE: i32 = 111;
const KEYCODE_FORWARD_DEL: i32 = 112;

/// What the pointer pressed besides a marker.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Control {
    Done,
    Remove,
}

/// What an input did.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Outcome {
    Nothing,
    /// The markers or their looks changed: draw again.
    Changed,
    /// The user finished: save and close.
    Done,
}

pub(super) struct Editor {
    /// The markers; key 0 until bound.
    taps: Vec<KeyTap>,
    selected: Option<usize>,
    /// The marker being dragged, and the pointer's offset from its center.
    drag: Option<(usize, (f32, f32))>,
    pressed: Option<Control>,
}

/// The Done button (x, y, width, height) in a content area `width` wide.
pub(super) fn done_rect(width: f32) -> [f32; 4] {
    [width - MARGIN - DONE.0, MARGIN, DONE.0, DONE.1]
}

fn within((x, y): (f32, f32), [rx, ry, rw, rh]: [f32; 4]) -> bool {
    x >= rx && x < rx + rw && y >= ry && y < ry + rh
}

impl Editor {
    /// An editor of `layout`'s keys (none: a new layout).
    pub(super) fn new(layout: Option<&KeyLayout>) -> Editor {
        Editor {
            taps: layout.map_or_else(Vec::new, |l| l.taps.clone()),
            selected: None,
            drag: None,
            pressed: None,
        }
    }

    /// The markers: each tap, and whether it is selected.
    pub(super) fn markers(&self) -> impl Iterator<Item = (KeyTap, bool)> + '_ {
        self.taps
            .iter()
            .enumerate()
            .map(|(i, t)| (*t, self.selected == Some(i)))
    }

    pub(super) fn done_pressed(&self) -> bool {
        self.pressed == Some(Control::Done)
    }

    /// The bound markers as a layout of `ratio`.
    pub(super) fn layout(&self, ratio: (u32, u32)) -> KeyLayout {
        let mut layout = KeyLayout {
            ratio,
            taps: Vec::new(),
        };
        for t in self.taps.iter().filter(|t| t.key != 0) {
            layout.bind(t.key, t.x, t.y);
        }
        layout
    }

    fn center(&self, i: usize, size: (f32, f32)) -> (f32, f32) {
        (self.taps[i].x * size.0, self.taps[i].y * size.1)
    }

    /// The topmost marker at `at`.
    fn marker_at(&self, at: (f32, f32), size: (f32, f32)) -> Option<usize> {
        (0..self.taps.len()).rev().find(|&i| {
            let (cx, cy) = self.center(i, size);
            (at.0 - cx).hypot(at.1 - cy) <= MARKER
        })
    }

    fn control_at(&self, at: (f32, f32), size: (f32, f32)) -> Option<Control> {
        if within(at, done_rect(size.0)) {
            return Some(Control::Done);
        }
        let (cx, cy) = self.center(self.selected?, size);
        // A little more than the badge: it is small.
        let far = (at.0 - cx - REMOVE_AT.0).hypot(at.1 - cy - REMOVE_AT.1);
        (far <= REMOVE + 3.0).then_some(Control::Remove)
    }

    /// The primary button went down at `at` in a content area of `size`.
    pub(super) fn press(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        if size.0 <= 0.0 || size.1 <= 0.0 {
            return Outcome::Nothing;
        }
        self.pressed = self.control_at(at, size);
        if self.pressed.is_some() {
            return Outcome::Changed;
        }
        match self.marker_at(at, size) {
            Some(i) => {
                let (cx, cy) = self.center(i, size);
                self.selected = Some(i);
                self.drag = Some((i, (at.0 - cx, at.1 - cy)));
            }
            None => {
                self.taps.push(KeyTap {
                    key: 0,
                    x: (at.0 / size.0).clamp(0.0, 1.0),
                    y: (at.1 / size.1).clamp(0.0, 1.0),
                });
                self.selected = Some(self.taps.len() - 1);
            }
        }
        Outcome::Changed
    }

    /// The pointer moved to `at`: a held marker follows it, inside the content.
    pub(super) fn motion(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        let Some((i, (dx, dy))) = self.drag else {
            return Outcome::Nothing;
        };
        if size.0 <= 0.0 || size.1 <= 0.0 {
            return Outcome::Nothing;
        }
        let t = &mut self.taps[i];
        t.x = ((at.0 - dx) / size.0).clamp(0.0, 1.0);
        t.y = ((at.1 - dy) / size.1).clamp(0.0, 1.0);
        Outcome::Changed
    }

    /// The primary button went up at `at`: a control pressed and released on acts.
    pub(super) fn release(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        self.drag = None;
        let Some(pressed) = self.pressed.take() else {
            return Outcome::Nothing;
        };
        if self.control_at(at, size) != Some(pressed) {
            return Outcome::Changed;
        }
        match pressed {
            Control::Done => Outcome::Done,
            Control::Remove => {
                self.remove_selected();
                Outcome::Changed
            }
        }
    }

    /// A key or game controller button (Android key code) went down.
    pub(super) fn key(&mut self, code: i32) -> Outcome {
        match code {
            KEYCODE_ESCAPE => Outcome::Done,
            KEYCODE_DEL | KEYCODE_FORWARD_DEL => {
                if self.remove_selected() {
                    Outcome::Changed
                } else {
                    Outcome::Nothing
                }
            }
            code if code > 0 => match self.selected.take() {
                Some(mut i) => {
                    self.drag = None;
                    // One point per key: a marker that had it goes.
                    if let Some(old) =
                        (0..self.taps.len()).find(|&j| j != i && self.taps[j].key == code)
                    {
                        self.taps.remove(old);
                        if old < i {
                            i -= 1;
                        }
                    }
                    self.taps[i].key = code;
                    Outcome::Changed
                }
                None => Outcome::Nothing,
            },
            _ => Outcome::Nothing,
        }
    }

    fn remove_selected(&mut self) -> bool {
        self.drag = None;
        match self.selected.take() {
            Some(i) => {
                self.taps.remove(i);
                true
            }
            None => false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const SIZE: (f32, f32) = (400.0, 800.0);
    const A: i32 = 29;
    const B: i32 = 30;

    fn click(e: &mut Editor, at: (f32, f32)) -> Outcome {
        e.press(at, SIZE);
        e.release(at, SIZE)
    }

    fn text(e: &Editor) -> String {
        e.layout((1, 2)).format()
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
        let layout = KeyLayout::parse("1:2 A@0.25,0.75").unwrap();
        let mut e = Editor::new(Some(&layout));
        // Grabbed 10 px right of its center: it keeps that offset.
        e.press((110.0, 600.0), SIZE);
        assert_eq!(e.motion((210.0, 400.0), SIZE), Outcome::Changed);
        e.release((210.0, 400.0), SIZE);
        assert_eq!(text(&e), "1:2 A@0.5,0.5");
        // Released: motion moves nothing.
        assert_eq!(e.motion((0.0, 0.0), SIZE), Outcome::Nothing);
        // Out of the window: it stays inside.
        e.press((200.0, 400.0), SIZE);
        e.motion((900.0, -50.0), SIZE);
        e.release((900.0, -50.0), SIZE);
        assert_eq!(text(&e), "1:2 A@1,0");
    }

    #[test]
    fn a_key_already_bound_moves_to_the_selected_marker() {
        let layout = KeyLayout::parse("1:2 A@0.25,0.25 B@0.75,0.75").unwrap();
        let mut e = Editor::new(Some(&layout));
        // Select B's marker and press A: A is here now, and its old marker is gone.
        e.press((300.0, 600.0), SIZE);
        e.release((300.0, 600.0), SIZE);
        assert_eq!(e.key(A), Outcome::Changed);
        assert_eq!(text(&e), "1:2 A@0.75,0.75");
        // A new marker taking a bound key the same way.
        click(&mut e, (40.0, 80.0));
        e.key(A);
        assert_eq!(text(&e), "1:2 A@0.1,0.1");
    }

    #[test]
    fn delete_and_the_badge_remove_the_selected_marker() {
        let layout = KeyLayout::parse("1:2 A@0.25,0.25 B@0.75,0.75").unwrap();
        let mut e = Editor::new(Some(&layout));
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
        assert_eq!(e.release((10.0, 700.0), SIZE), Outcome::Changed);
        assert_eq!(text(&e), "1:2 B@0.75,0.75");
        assert_eq!(click(&mut e, badge), Outcome::Changed);
        assert_eq!(text(&e), "1:2");
    }

    #[test]
    fn escape_and_done_finish() {
        let mut e = Editor::new(None);
        assert_eq!(e.key(KEYCODE_ESCAPE), Outcome::Done);
        let [x, y, w, h] = done_rect(SIZE.0);
        let on = (x + w / 2.0, y + h / 2.0);
        assert_eq!(e.press(on, SIZE), Outcome::Changed);
        assert!(e.done_pressed());
        assert_eq!(e.release(on, SIZE), Outcome::Done);
        // Done added no marker.
        assert_eq!(e.markers().count(), 0);
    }
}
