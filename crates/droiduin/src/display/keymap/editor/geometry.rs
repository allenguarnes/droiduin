//! The editor's geometry: where its controls and buttons are, and what a point is on.
//! Logical units of the window's content area; `paint` draws by the same numbers.

use settings::keymap::{Swipe, gesture::Step};

use super::{Control, Editor, Item};

/// A marker's radius.
pub(in crate::display::keymap) const MARKER: f32 = 22.0;
/// The radius of a swipe's far end.
pub(in crate::display::keymap) const END: f32 = 9.0;
/// The selected control's remove badge: its radius, and its center from the control's.
pub(in crate::display::keymap) const REMOVE: f32 = 9.0;
pub(in crate::display::keymap) const REMOVE_AT: (f32, f32) = (17.0, -17.0);
/// The − and + of the selected mouse-look (its sensitivity) or swipe (its time): their
/// radius, and the center of the + from the control's (the − mirrors it).
pub(in crate::display::keymap) const SPEED: f32 = 10.0;
pub(in crate::display::keymap) const SPEED_AT: (f32, f32) = (30.0, 40.0);
/// The badge that takes the controller's stick off the selected joystick: its radius, and
/// its center from the joystick's.
pub(in crate::display::keymap) const UNPAD: f32 = 7.0;
pub(in crate::display::keymap) const UNPAD_AT: (f32, f32) = (0.0, 20.0);
/// The selected pinch's wheel button: its size, and its center from the pinch's.
pub(in crate::display::keymap) const WHEEL: (f32, f32) = (96.0, 22.0);
pub(in crate::display::keymap) const WHEEL_AT: (f32, f32) = (0.0, 68.0);
/// The Done button's size, and its distance from the content's top right corner.
const DONE: (f32, f32) = (72.0, 32.0);
/// The buttons under it that add the controls.
const ADD: (f32, f32) = (104.0, 28.0);
pub(in crate::display::keymap) const MARGIN: f32 = 12.0;
const GAP: f32 = 8.0;
/// How near its ring a press is on it.
const RING: f32 = 8.0;

/// The part of a control a press is on.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Part {
    Center,
    Ring,
    /// A swipe's far end.
    End,
}

/// The rect (x, y, width, height) of one of the buttons along the content's right edge, in
/// a content area `width` wide.
pub(in crate::display::keymap) fn button_rect(control: Control, width: f32) -> [f32; 4] {
    let add = |row: f32| {
        [
            width - MARGIN - ADD.0,
            MARGIN + DONE.1 + GAP + row * (ADD.1 + GAP),
            ADD.0,
            ADD.1,
        ]
    };
    match control {
        Control::AddStick | Control::Undo => add(0.0),
        Control::AddLook => add(1.0),
        Control::AddSwipe => add(2.0),
        Control::AddPinch => add(3.0),
        Control::AddMacro => add(4.0),
        _ => [width - MARGIN - DONE.0, MARGIN, DONE.0, DONE.1],
    }
}

pub(super) fn within((x, y): (f32, f32), [rx, ry, rw, rh]: [f32; 4]) -> bool {
    x >= rx && x < rx + rw && y >= ry && y < ry + rh
}

pub(super) fn far(a: (f32, f32), b: (f32, f32)) -> f32 {
    (a.0 - b.0).hypot(a.1 - b.1)
}

/// `at` as fractions of a content area of `size`, inside it.
pub(super) fn fractions(at: (f32, f32), size: (f32, f32)) -> (f32, f32) {
    (
        (at.0 / size.0).clamp(0.0, 1.0),
        (at.1 / size.1).clamp(0.0, 1.0),
    )
}

impl Editor {
    pub(super) fn center(&self, item: Item, size: (f32, f32)) -> Option<(f32, f32)> {
        let (x, y) = match item {
            Item::Tap(i) => (self.taps[i].x, self.taps[i].y),
            Item::Stick => self.stick.map(|s| (s.x, s.y))?,
            Item::Look => self.look.map(|l| (l.x, l.y))?,
            Item::Swipe(i) => self.swipes[i].from,
            Item::Pinch => self.pinch.map(|p| (p.x, p.y))?,
            Item::Macro(i) => self.macros[i].steps.iter().find_map(Step::start)?,
        };
        Some((x * size.0, y * size.1))
    }

    /// The radius of the joystick's ring, of mouse-look's reach or of the pinch.
    pub(super) fn radius(&self, item: Item, size: (f32, f32)) -> Option<f32> {
        match item {
            Item::Stick => self.stick.map(|s| s.place(size).1),
            Item::Look => self.look.map(|l| l.place(size).1),
            Item::Pinch => self.pinch.map(|p| p.place(size).1),
            Item::Tap(_) | Item::Swipe(_) | Item::Macro(_) => None,
        }
    }

    /// The topmost control at `at`: a marker, a swipe or a macro, then a center, then a
    /// swipe's far end, then a ring.
    pub(super) fn item_at(&self, at: (f32, f32), size: (f32, f32)) -> Option<(Item, Part)> {
        let on = |item| {
            self.center(item, size)
                .is_some_and(|c| far(at, c) <= MARKER)
        };
        let on_ring = |item| {
            let ring = self.center(item, size).zip(self.radius(item, size));
            ring.is_some_and(|(c, r)| (far(at, c) - r).abs() <= RING)
        };
        const RINGED: [Item; 3] = [Item::Stick, Item::Look, Item::Pinch];
        let centers = (0..self.taps.len())
            .rev()
            .map(Item::Tap)
            .chain((0..self.swipes.len()).rev().map(Item::Swipe))
            .chain((0..self.macros.len()).rev().map(Item::Macro))
            .chain(RINGED);
        if let Some(item) = centers.into_iter().find(|i| on(*i)) {
            return Some((item, Part::Center));
        }
        let end = |s: &Swipe| far(at, (s.to.0 * size.0, s.to.1 * size.1)) <= END + 4.0;
        if let Some(i) = self.swipes.iter().rposition(end) {
            return Some((Item::Swipe(i), Part::End));
        }
        RINGED
            .into_iter()
            .find(|i| on_ring(*i))
            .map(|i| (i, Part::Ring))
    }

    pub(super) fn control_at(&self, at: (f32, f32), size: (f32, f32)) -> Option<Control> {
        for (button, _) in self.buttons() {
            if within(at, button_rect(*button, size.0)) {
                return Some(*button);
            }
        }
        if self.recording.is_some() {
            return None;
        }
        let selected = self.selected?;
        let (cx, cy) = self.center(selected, size)?;
        // A little more than the badges: they are small.
        let on = |(dx, dy): (f32, f32), r: f32| far(at, (cx + dx, cy + dy)) <= r + 3.0;
        if on(REMOVE_AT, REMOVE) {
            return Some(Control::Remove);
        }
        match selected {
            Item::Look | Item::Swipe(_) => {
                if on(SPEED_AT, SPEED) {
                    Some(Control::More)
                } else if on((-SPEED_AT.0, SPEED_AT.1), SPEED) {
                    Some(Control::Less)
                } else {
                    None
                }
            }
            Item::Stick => {
                let pad = self.stick.is_some_and(|s| s.pad.is_some());
                (pad && on(UNPAD_AT, UNPAD)).then_some(Control::Unpad)
            }
            Item::Pinch => {
                let rect = [
                    cx + WHEEL_AT.0 - WHEEL.0 / 2.0,
                    cy + WHEEL_AT.1 - WHEEL.1 / 2.0,
                    WHEEL.0,
                    WHEEL.1,
                ];
                within(at, rect).then_some(Control::Wheel)
            }
            Item::Tap(_) | Item::Macro(_) => None,
        }
    }
}
