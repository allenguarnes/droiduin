//! The editor's geometry: where its controls, its toolbar and the toolbar's buttons are, and
//! what a point is on. Logical units of the window's content area; `paint` and `chrome` draw
//! by the same numbers.
//!
//! The toolbar is a panel centered along the content's top: while editing, a tile for each
//! control to add, a divider and Done; while a macro is recorded, the recording's status, a
//! divider, Undo and Stop. On a narrow content its tiles are smaller and lose their labels.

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
/// The row of options under the selected joystick or look: its height, the widths of its
/// cells (the controller stick, Invert X, Invert Y), and the padding around and between
/// them.
const OPTIONS: f32 = 26.0;
const OPTION_CELLS: [f32; 3] = [62.0, 60.0, 60.0];
const OPTION_PAD: f32 = 3.0;
/// How far under the look's anchor its options are: below its − and +.
pub(in crate::display::keymap) const LOOK_OPTIONS_AT: f32 = 70.0;
/// The selected pinch's wheel button: its size, and its center from the pinch's.
pub(in crate::display::keymap) const WHEEL: (f32, f32) = (96.0, 22.0);
pub(in crate::display::keymap) const WHEEL_AT: (f32, f32) = (0.0, 68.0);
/// The toolbar's distance from the content's top, and the least from its sides.
pub(in crate::display::keymap) const MARGIN: f32 = 12.0;
/// Padding inside the toolbar, the room its divider takes, and the gap between Undo and
/// Stop.
const PAD: f32 = 6.0;
const DIVIDER: f32 = 9.0;
const GAP: f32 = 4.0;
/// The tiles that add the controls.
const TOOLS: [Control; 5] = [
    Control::AddStick,
    Control::AddLook,
    Control::AddSwipe,
    Control::AddPinch,
    Control::AddMacro,
];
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

/// The sizes of the toolbar's parts in a content area `width` wide.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(in crate::display::keymap) struct Sizes {
    /// A tile: a control to add, or Undo.
    pub tile: (f32, f32),
    /// The width of Done and of Stop.
    main: f32,
    /// The width of the recording's status.
    status: f32,
    /// Too narrow for labels: the tiles show their icons only.
    pub compact: bool,
}

impl Sizes {
    const FULL: Sizes = Sizes {
        tile: (56.0, 48.0),
        main: 60.0,
        status: 148.0,
        compact: false,
    };
    const COMPACT: Sizes = Sizes {
        tile: (40.0, 40.0),
        main: 44.0,
        status: 96.0,
        compact: true,
    };

    pub(in crate::display::keymap) fn of(width: f32) -> Sizes {
        if Sizes::FULL.editing() + 2.0 * MARGIN <= width {
            Sizes::FULL
        } else {
            Sizes::COMPACT
        }
    }

    /// The toolbar's width while editing, and while recording.
    fn editing(&self) -> f32 {
        2.0 * PAD + TOOLS.len() as f32 * self.tile.0 + DIVIDER + self.main
    }

    fn recording(&self) -> f32 {
        2.0 * PAD + self.status + DIVIDER + self.tile.0 + GAP + self.main
    }
}

/// A joystick of `radius`: the radius of its cap at rest, how far from its center its
/// keys' tags are (apart enough to read on a small ring), and how far under it its options
/// (below the tag of its down key).
pub(in crate::display::keymap) fn stick_parts(radius: f32) -> (f32, f32, f32) {
    let cap = (radius * 0.36).clamp(12.0, 30.0);
    let tags = (radius * 0.7).max(cap + 13.0);
    (cap, tags, tags + 28.0)
}

/// The rect of the options' row `below` the control at `center`, kept inside a content
/// area of `size`.
pub(in crate::display::keymap) fn options_rect(
    center: (f32, f32),
    below: f32,
    size: (f32, f32),
) -> [f32; 4] {
    let w = OPTION_CELLS.iter().sum::<f32>() + 4.0 * OPTION_PAD;
    let x = (center.0 - w / 2.0).min(size.0 - w - 2.0).max(2.0);
    let y = (center.1 + below - OPTIONS / 2.0)
        .min(size.1 - OPTIONS - 2.0)
        .max(2.0);
    [x.round(), y.round(), w, OPTIONS]
}

/// The cells of the options' `row`, left to right: the controller stick, Invert X and
/// Invert Y.
pub(in crate::display::keymap) fn option_cells([x, y, _, h]: [f32; 4]) -> [[f32; 4]; 3] {
    let mut left = x + OPTION_PAD;
    OPTION_CELLS.map(|w| {
        let cell = [left, y + OPTION_PAD, w, h - 2.0 * OPTION_PAD];
        left += w + OPTION_PAD;
        cell
    })
}

/// The toolbar's rect (x, y, width, height) in a content area `width` wide, while a macro
/// is `recording` or not.
pub(in crate::display::keymap) fn toolbar_rect(recording: bool, width: f32) -> [f32; 4] {
    let s = Sizes::of(width);
    let w = if recording {
        s.recording()
    } else {
        s.editing()
    };
    let x = ((width - w) / 2.0).floor().max(0.0);
    [x, MARGIN, w, s.tile.1 + 2.0 * PAD]
}

/// The rect of the recording's status, at the toolbar's left.
pub(in crate::display::keymap) fn status_rect(width: f32) -> [f32; 4] {
    let s = Sizes::of(width);
    let [x, y, ..] = toolbar_rect(true, width);
    [x + PAD, y + PAD, s.status, s.tile.1]
}

/// Where the toolbar's divider is: its x, and its top and bottom.
pub(in crate::display::keymap) fn divider(recording: bool, width: f32) -> (f32, f32, f32) {
    let s = Sizes::of(width);
    let [x, y, ..] = toolbar_rect(recording, width);
    let before = if recording {
        s.status
    } else {
        TOOLS.len() as f32 * s.tile.0
    };
    let x = x + PAD + before + DIVIDER / 2.0;
    (x, y + PAD + 6.0, y + PAD + s.tile.1 - 6.0)
}

/// The rect (x, y, width, height) of one of the toolbar's buttons, in a content area
/// `width` wide.
pub(in crate::display::keymap) fn button_rect(control: Control, width: f32) -> [f32; 4] {
    let s = Sizes::of(width);
    let recording = matches!(control, Control::Stop | Control::Undo);
    let [x, y, ..] = toolbar_rect(recording, width);
    let (x, y) = (x + PAD, y + PAD);
    let tile = |x: f32| [x, y, s.tile.0, s.tile.1];
    let main = |x: f32| [x, y, s.main, s.tile.1];
    let undo = x + s.status + DIVIDER;
    match control {
        Control::Undo => tile(undo),
        Control::Stop => main(undo + s.tile.0 + GAP),
        tool => match TOOLS.iter().position(|t| *t == tool) {
            Some(i) => tile(x + i as f32 * s.tile.0),
            None => main(x + TOOLS.len() as f32 * s.tile.0 + DIVIDER),
        },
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
            Item::Stick(i) => (self.sticks[i].x, self.sticks[i].y),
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
            Item::Stick(i) => Some(self.sticks[i].place(size).1),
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
        let ringed = || {
            let sticks = (0..self.sticks.len()).rev().map(Item::Stick);
            sticks.chain([Item::Look, Item::Pinch])
        };
        let mut centers = (0..self.taps.len())
            .rev()
            .map(Item::Tap)
            .chain((0..self.swipes.len()).rev().map(Item::Swipe))
            .chain((0..self.macros.len()).rev().map(Item::Macro))
            .chain(ringed());
        if let Some(item) = centers.find(|i| on(*i)) {
            return Some((item, Part::Center));
        }
        let end = |s: &Swipe| far(at, (s.to.0 * size.0, s.to.1 * size.1)) <= END + 4.0;
        if let Some(i) = self.swipes.iter().rposition(end) {
            return Some((Item::Swipe(i), Part::End));
        }
        ringed().find(|i| on_ring(*i)).map(|i| (i, Part::Ring))
    }

    /// The rect of the options' row under `item`, a joystick or the look.
    pub(super) fn options_row(&self, item: Item, size: (f32, f32)) -> Option<[f32; 4]> {
        let below = match item {
            Item::Stick(_) => stick_parts(self.radius(item, size)?).2,
            Item::Look => LOOK_OPTIONS_AT,
            _ => return None,
        };
        Some(options_rect(self.center(item, size)?, below, size))
    }

    /// Whether `at` is on the toolbar: its buttons, or the panel around them.
    pub(super) fn on_toolbar(&self, at: (f32, f32), size: (f32, f32)) -> bool {
        within(at, toolbar_rect(self.recording.is_some(), size.0))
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
        let option = || {
            let cells = option_cells(self.options_row(selected, size)?);
            let i = cells.iter().position(|cell| within(at, *cell))?;
            Some([Control::Source, Control::InvertX, Control::InvertY][i])
        };
        match selected {
            Item::Look | Item::Swipe(_) => {
                if on(SPEED_AT, SPEED) {
                    Some(Control::More)
                } else if on((-SPEED_AT.0, SPEED_AT.1), SPEED) {
                    Some(Control::Less)
                } else {
                    option()
                }
            }
            Item::Stick(_) => option(),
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

#[cfg(test)]
mod tests {
    use super::*;

    /// The toolbar's buttons in a content area `width` wide, left to right.
    fn buttons(recording: bool, width: f32) -> Vec<[f32; 4]> {
        let controls: &[Control] = if recording {
            &[Control::Undo, Control::Stop]
        } else {
            &[
                Control::AddStick,
                Control::AddLook,
                Control::AddSwipe,
                Control::AddPinch,
                Control::AddMacro,
                Control::Done,
            ]
        };
        controls.iter().map(|c| button_rect(*c, width)).collect()
    }

    #[test]
    fn the_toolbar_is_centered_and_holds_its_buttons() {
        for (recording, width) in [(false, 420.0), (true, 420.0), (false, 300.0), (true, 300.0)] {
            let [x, y, w, h] = toolbar_rect(recording, width);
            assert_eq!(y, MARGIN);
            assert!(x >= MARGIN && ((x + w / 2.0) - width / 2.0).abs() <= 0.5);
            let mut right = if recording {
                let [sx, _, sw, _] = status_rect(width);
                assert_eq!(sx, x + PAD);
                sx + sw
            } else {
                x + PAD
            };
            let rects = buttons(recording, width);
            for [bx, by, bw, bh] in &rects {
                // Left to right without overlap, inside the panel's padding.
                assert!(*bx >= right, "{recording} {width}");
                right = bx + bw;
                assert_eq!((*by, *bh), (y + PAD, h - 2.0 * PAD));
            }
            assert_eq!(right, x + w - PAD);
            let (dx, top, bottom) = divider(recording, width);
            assert!(dx > x && dx < rects[rects.len() - 1][0]);
            assert!(top > y && bottom < y + h);
        }
    }

    #[test]
    fn the_options_row_stays_inside_the_content() {
        let size = (420.0, 860.0);
        // Under its control, centered on it.
        let [x, y, w, h] = options_rect((210.0, 400.0), 70.0, size);
        assert_eq!((x + w / 2.0, y + h / 2.0), (210.0, 470.0));
        // Its three cells left to right inside it, without overlap.
        let mut right = x;
        for [cx, cy, cw, ch] in option_cells([x, y, w, h]) {
            assert!(cx > right && cy > y && cy + ch < y + h);
            right = cx + cw;
        }
        assert!(right < x + w);
        // At a corner of the content it moves in.
        let [x, y, w, h] = options_rect((10.0, 850.0), 70.0, size);
        assert_eq!((x, y + h), (2.0, 858.0));
        let [x, ..] = options_rect((415.0, 100.0), 70.0, size);
        assert_eq!(x + w, 418.0);
        // A larger joystick has its keys, and its options, farther out.
        assert!(stick_parts(200.0).2 > stick_parts(50.0).2);
        assert_eq!(stick_parts(50.0), (18.0, 35.0, 63.0));
    }

    #[test]
    fn a_narrow_content_gets_small_tiles() {
        assert!(!Sizes::of(420.0).compact);
        assert_eq!(
            button_rect(Control::AddStick, 420.0),
            [35.0, 18.0, 56.0, 48.0]
        );
        assert_eq!(button_rect(Control::Done, 420.0), [324.0, 18.0, 60.0, 48.0]);
        assert_eq!(button_rect(Control::Stop, 420.0), [288.0, 18.0, 60.0, 48.0]);
        assert!(Sizes::of(360.0).compact);
        assert_eq!(button_rect(Control::AddStick, 360.0)[2..], [40.0, 40.0]);
        // Narrower than the toolbar: it starts at the content's edge.
        assert_eq!(toolbar_rect(false, 200.0)[0], 0.0);
    }
}
