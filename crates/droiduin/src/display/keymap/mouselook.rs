//! Mouse-look's finger: the mouse's relative motion as a finger dragging from the anchor,
//! and when it starts over there. Positions are px of the window's content.
//!
//! The first motion puts the finger on the anchor and drags it by the motion. It can't go
//! on forever: a motion that would take it out of reach of the anchor (or out of the
//! content) lifts it where it is, puts it down on the anchor again and drags on from there,
//! as does the first motion after a pause of [`IDLE_MS`] (the finger starts each turn with
//! its whole reach). A game takes the camera from how the finger moves, so starting over
//! turns nothing.

use super::Steps;
use crate::display::TouchKind;

/// The pause in the mouse's motion after which the finger starts over at the anchor.
pub(super) const IDLE_MS: u64 = 150;

/// Where mouse-look's finger may be.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) struct Area {
    pub anchor: (f32, f32),
    /// How far from the anchor.
    pub reach: f32,
    /// The content's size.
    pub size: (f32, f32),
}

impl Area {
    fn holds(&self, (x, y): (f32, f32)) -> bool {
        (x - self.anchor.0).hypot(y - self.anchor.1) <= self.reach
            && (0.0..=self.size.0).contains(&x)
            && (0.0..=self.size.1).contains(&y)
    }

    /// The point of the area toward `at` from the anchor.
    fn nearest(&self, at: (f32, f32)) -> (f32, f32) {
        let (dx, dy) = (at.0 - self.anchor.0, at.1 - self.anchor.1);
        let far = dx.hypot(dy);
        let k = if far > self.reach {
            self.reach / far
        } else {
            1.0
        };
        (
            (self.anchor.0 + dx * k).clamp(0.0, self.size.0),
            (self.anchor.1 + dy * k).clamp(0.0, self.size.1),
        )
    }
}

/// Mouse-look's finger.
#[derive(Default)]
pub(super) struct LookFinger {
    /// Where the finger is, while it is down.
    at: Option<(f32, f32)>,
    /// When it last moved.
    moved_ms: u64,
}

impl LookFinger {
    /// The mouse moved by `by` (px of finger travel) at `now_ms`.
    pub(super) fn motion(&mut self, by: (f32, f32), now_ms: u64, area: &Area) -> Steps {
        let mut steps = Steps::default();
        if by == (0.0, 0.0) {
            return steps;
        }
        let rested = now_ms.saturating_sub(self.moved_ms) >= IDLE_MS;
        let mut from = self.at.filter(|_| !rested);
        let step = |from: (f32, f32)| (from.0 + by.0, from.1 + by.1);
        let mut to = step(from.unwrap_or(area.anchor));
        if !area.holds(to) {
            // Out of reach: start over at the anchor (a finger just put there goes as far
            // as it can).
            from = None;
            to = area.nearest(step(area.anchor));
        }
        if from.is_none() {
            if let Some(old) = self.at {
                steps.push(TouchKind::Up, old);
            }
            steps.push(TouchKind::Down, area.anchor);
        }
        if to != from.unwrap_or(area.anchor) {
            steps.push(TouchKind::Motion, to);
        }
        self.at = Some(to);
        self.moved_ms = now_ms;
        steps
    }

    pub(super) fn is_down(&self) -> bool {
        self.at.is_some()
    }

    /// Lifts the finger where it is.
    pub(super) fn lift(&mut self) -> Steps {
        let mut steps = Steps::default();
        if let Some(at) = self.at.take() {
            steps.push(TouchKind::Up, at);
        }
        steps
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use TouchKind::{Down, Motion, Up};

    const AREA: Area = Area {
        anchor: (300.0, 200.0),
        reach: 100.0,
        size: (420.0, 420.0),
    };

    fn list(steps: Steps) -> Vec<(TouchKind, (f32, f32))> {
        steps.iter().collect()
    }

    #[test]
    fn motion_drags_a_finger_from_the_anchor() {
        let mut f = LookFinger::default();
        assert_eq!(
            list(f.motion((10.0, -5.0), 1000, &AREA)),
            [(Down, (300.0, 200.0)), (Motion, (310.0, 195.0))]
        );
        assert_eq!(
            list(f.motion((20.0, 5.0), 1010, &AREA)),
            [(Motion, (330.0, 200.0))]
        );
        assert_eq!(list(f.motion((0.0, 0.0), 1020, &AREA)), []);
        assert_eq!(list(f.lift()), [(Up, (330.0, 200.0))]);
        assert_eq!(list(f.lift()), []);
    }

    #[test]
    fn out_of_reach_starts_over_at_the_anchor() {
        let mut f = LookFinger::default();
        f.motion((90.0, 0.0), 1000, &AREA);
        // 30 more would be 120 from the anchor: lift at 390, down on the anchor, 30 on.
        assert_eq!(
            list(f.motion((30.0, 0.0), 1010, &AREA)),
            [
                (Up, (390.0, 200.0)),
                (Down, (300.0, 200.0)),
                (Motion, (330.0, 200.0))
            ]
        );
        // Exactly at reach is still in.
        assert_eq!(
            list(f.motion((70.0, 0.0), 1020, &AREA)),
            [(Motion, (400.0, 200.0))]
        );
        // One motion longer than the reach goes as far as it can.
        assert_eq!(
            list(f.motion((0.0, 500.0), 1030, &AREA)),
            [
                (Up, (400.0, 200.0)),
                (Down, (300.0, 200.0)),
                (Motion, (300.0, 300.0))
            ]
        );
    }

    #[test]
    fn the_content_edge_is_out_of_reach_too() {
        // The anchor 20 px from the right edge.
        let area = Area {
            anchor: (400.0, 200.0),
            ..AREA
        };
        let mut f = LookFinger::default();
        f.motion((15.0, 0.0), 1000, &area);
        assert_eq!(
            list(f.motion((15.0, 0.0), 1010, &area)),
            [
                (Up, (415.0, 200.0)),
                (Down, (400.0, 200.0)),
                (Motion, (415.0, 200.0))
            ]
        );
        assert_eq!(
            list(f.motion((60.0, 0.0), 1020, &area)),
            [
                (Up, (415.0, 200.0)),
                (Down, (400.0, 200.0)),
                (Motion, (420.0, 200.0))
            ]
        );
    }

    #[test]
    fn a_pause_starts_over_at_the_anchor() {
        let mut f = LookFinger::default();
        f.motion((40.0, 0.0), 1000, &AREA);
        assert_eq!(
            list(f.motion((10.0, 0.0), 1000 + IDLE_MS - 1, &AREA)),
            [(Motion, (350.0, 200.0))]
        );
        assert_eq!(
            list(f.motion((10.0, 0.0), 1000 + 2 * IDLE_MS, &AREA)),
            [
                (Up, (350.0, 200.0)),
                (Down, (300.0, 200.0)),
                (Motion, (310.0, 200.0))
            ]
        );
    }
}
