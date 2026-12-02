//! The pinch's two fingers: where its keys and the mouse wheel put them, and the touch
//! points that take them there. Positions are px of the window's content.
//!
//! The fingers are either side of the center, on a horizontal line, as far from it as each
//! other: between [`NEAR`] of the radius and the radius (less where the content's edge is
//! nearer the center than that). Spreading them zooms in, closing them zooms out.
//!
//! - A key held puts them down (close together to spread, apart to close) and moves them
//!   at a steady speed, the whole way in [`TRAVEL_MS`], until the key comes up, which lifts
//!   them; at the end of the way they rest there. The other key meanwhile does nothing.
//! - A notch of the mouse wheel puts them down the same way and moves them [`NOTCH`] of the
//!   way; further notches move them on, either way. At the end of the way they lift and
//!   start over, and they lift when the wheel has rested for [`IDLE_MS`].

use settings::keymap::gesture::ZOOM_IN;

use crate::display::TouchKind;

/// How close the fingers come, of the radius: their span never gets too small for an app
/// to take as a pinch (Android's `ScaleGestureDetector` wants a minimum span).
pub(super) const NEAR: f32 = 0.4;
/// A held key takes the fingers the whole way in this long.
const TRAVEL_MS: f32 = 300.0;
/// How much of the way one notch of the wheel is.
const NOTCH: f32 = 0.2;
/// The wheel's rest after which the fingers lift.
pub(super) const IDLE_MS: u64 = 200;

/// Where the pinch is.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) struct Area {
    pub center: (f32, f32),
    pub radius: f32,
    /// The content's size.
    pub size: (f32, f32),
}

impl Area {
    /// The fingers `t` of the way apart (0: close, 1: apart).
    pub(super) fn points(&self, t: f32) -> [(f32, f32); 2] {
        let (x, y) = self.center;
        let room = x.min(self.size.0 - x).max(0.0);
        let d = self.radius.min(room) * (NEAR + (1.0 - NEAR) * t);
        [(x - d, y), (x + d, y)]
    }
}

/// The pinch's fingers.
#[derive(Default)]
pub(super) struct PinchFingers {
    /// While they are down: how far apart they are (0..1 of the way), and where.
    down: Option<(f32, [(f32, f32); 2])>,
    /// The key held, and whether it spreads them.
    key: Option<(i32, bool)>,
    /// When they last moved, or were read by the clock.
    moved_ms: u64,
}

impl PinchFingers {
    pub(super) fn is_down(&self) -> bool {
        self.down.is_some()
    }

    /// Puts the fingers `t` of the way apart, down first when they are up.
    fn put(&mut self, t: f32, area: &Area, emit: &mut impl FnMut(usize, TouchKind, (f32, f32))) {
        let to = area.points(t);
        match self.down {
            None => {
                for (i, at) in to.into_iter().enumerate() {
                    emit(i, TouchKind::Down, at);
                }
            }
            Some((_, from)) => {
                for (i, at) in to.into_iter().enumerate() {
                    if at != from[i] {
                        emit(i, TouchKind::Motion, at);
                    }
                }
            }
        }
        self.down = Some((t, to));
    }

    /// Key `key` of direction `dir` went down at `now_ms`.
    pub(super) fn press(
        &mut self,
        key: i32,
        dir: usize,
        now_ms: u64,
        area: &Area,
        emit: &mut impl FnMut(usize, TouchKind, (f32, f32)),
    ) {
        if self.key.is_some() {
            return;
        }
        let spread = dir == ZOOM_IN;
        self.key = Some((key, spread));
        self.moved_ms = now_ms;
        if self.down.is_none() {
            self.put(if spread { 0.0 } else { 1.0 }, area, emit);
        }
    }

    /// Key `key` went up: the fingers lift when it held them.
    pub(super) fn release(
        &mut self,
        key: i32,
        emit: &mut impl FnMut(usize, TouchKind, (f32, f32)),
    ) {
        if self.key.is_some_and(|(k, _)| k == key) {
            self.lift(emit);
        }
    }

    /// The wheel turned by `notches` (positive spreads the fingers) at `now_ms`.
    pub(super) fn wheel(
        &mut self,
        notches: f32,
        now_ms: u64,
        area: &Area,
        emit: &mut impl FnMut(usize, TouchKind, (f32, f32)),
    ) {
        if self.key.is_some() || notches == 0.0 {
            return;
        }
        let (start, end) = if notches > 0.0 {
            (0.0, 1.0)
        } else {
            (1.0, 0.0)
        };
        let from = match self.down {
            // At the end of the way: start over.
            Some((t, _)) if t == end => {
                self.lift(emit);
                None
            }
            Some((t, _)) => Some(t),
            None => None,
        };
        let from = from.unwrap_or_else(|| {
            self.put(start, area, emit);
            start
        });
        self.put((from + notches * NOTCH).clamp(0.0, 1.0), area, emit);
        self.moved_ms = now_ms;
    }

    /// The clock reads `now_ms`: a held key moves the fingers on, and the wheel's fingers
    /// lift once it has rested. False when the fingers are up.
    pub(super) fn tick(
        &mut self,
        now_ms: u64,
        area: &Area,
        emit: &mut impl FnMut(usize, TouchKind, (f32, f32)),
    ) -> bool {
        let Some((t, _)) = self.down else {
            return false;
        };
        let since = now_ms.saturating_sub(self.moved_ms);
        match self.key {
            Some((_, spread)) => {
                let by = since as f32 / TRAVEL_MS;
                let to = if spread { t + by } else { t - by };
                self.put(to.clamp(0.0, 1.0), area, emit);
                self.moved_ms = now_ms;
            }
            None if since >= IDLE_MS => self.lift(emit),
            None => {}
        }
        self.down.is_some()
    }

    /// Lifts the fingers where they are, the second first; no key holds them any more.
    pub(super) fn lift(&mut self, emit: &mut impl FnMut(usize, TouchKind, (f32, f32))) {
        self.key = None;
        if let Some((_, at)) = self.down.take() {
            emit(1, TouchKind::Up, at[1]);
            emit(0, TouchKind::Up, at[0]);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use TouchKind::{Down, Motion, Up};
    use settings::keymap::gesture::ZOOM_OUT;

    const AREA: Area = Area {
        center: (200.0, 400.0),
        radius: 100.0,
        size: (400.0, 800.0),
    };
    const Z: i32 = 54;
    const X: i32 = 52;

    type Points = Vec<(usize, TouchKind, (f32, f32))>;

    fn take(f: impl FnOnce(&mut dyn FnMut(usize, TouchKind, (f32, f32)))) -> Points {
        let mut out = Vec::new();
        f(&mut |i, kind, at| out.push((i, kind, at)));
        out
    }

    #[test]
    fn the_fingers_are_symmetric_about_the_center() {
        assert_eq!(AREA.points(0.0), [(160.0, 400.0), (240.0, 400.0)]);
        assert_eq!(AREA.points(0.5), [(130.0, 400.0), (270.0, 400.0)]);
        assert_eq!(AREA.points(1.0), [(100.0, 400.0), (300.0, 400.0)]);
        // Near an edge they stay inside, still as far from the center as each other.
        let edge = Area {
            center: (50.0, 400.0),
            ..AREA
        };
        assert_eq!(edge.points(1.0), [(0.0, 400.0), (100.0, 400.0)]);
        assert_eq!(edge.points(0.0), [(30.0, 400.0), (70.0, 400.0)]);
    }

    #[test]
    fn a_held_key_spreads_or_closes_them_until_it_comes_up() {
        let mut p = PinchFingers::default();
        // Zoom in: down close together, the first finger first.
        assert_eq!(
            take(|e| p.press(Z, ZOOM_IN, 1000, &AREA, &mut { e })),
            [(0, Down, (160.0, 400.0)), (1, Down, (240.0, 400.0))]
        );
        // Half the way in half the time.
        let mut on = false;
        assert_eq!(
            take(|e| on = p.tick(1150, &AREA, &mut { e })),
            [(0, Motion, (130.0, 400.0)), (1, Motion, (270.0, 400.0))]
        );
        assert!(on);
        // The other key does nothing meanwhile, nor does the wheel.
        assert_eq!(take(|e| p.press(X, ZOOM_OUT, 1160, &AREA, &mut { e })), []);
        assert_eq!(take(|e| p.release(X, &mut { e })), []);
        assert_eq!(take(|e| p.wheel(-1.0, 1170, &AREA, &mut { e })), []);
        // At the end of the way they rest, held.
        assert_eq!(
            take(|e| on = p.tick(1500, &AREA, &mut { e })),
            [(0, Motion, (100.0, 400.0)), (1, Motion, (300.0, 400.0))]
        );
        assert_eq!(take(|e| on = p.tick(1600, &AREA, &mut { e })), []);
        assert!(on);
        // The key up lifts them, the second finger first.
        assert_eq!(
            take(|e| p.release(Z, &mut { e })),
            [(1, Up, (300.0, 400.0)), (0, Up, (100.0, 400.0))]
        );
        assert!(!p.tick(1700, &AREA, &mut |_, _, _| {}));
        // Zoom out starts apart and closes.
        assert_eq!(
            take(|e| p.press(X, ZOOM_OUT, 2000, &AREA, &mut { e })),
            [(0, Down, (100.0, 400.0)), (1, Down, (300.0, 400.0))]
        );
        assert_eq!(
            take(|e| on = p.tick(2300, &AREA, &mut { e })),
            [(0, Motion, (160.0, 400.0)), (1, Motion, (240.0, 400.0))]
        );
    }

    #[test]
    fn the_wheel_moves_them_by_notches_and_its_rest_lifts_them() {
        let mut p = PinchFingers::default();
        let at = |t: f32| AREA.points(t);
        // A notch up: down close together, then a fifth of the way apart.
        assert_eq!(
            take(|e| p.wheel(1.0, 1000, &AREA, &mut { e })),
            [
                (0, Down, at(0.0)[0]),
                (1, Down, at(0.0)[1]),
                (0, Motion, at(0.2)[0]),
                (1, Motion, at(0.2)[1]),
            ]
        );
        // Back a notch with the same fingers.
        assert_eq!(
            take(|e| p.wheel(-1.0, 1050, &AREA, &mut { e })),
            [(0, Motion, at(0.0)[0]), (1, Motion, at(0.0)[1])]
        );
        // At the end of the way they start over: closing more from close together.
        assert_eq!(
            take(|e| p.wheel(-1.0, 1100, &AREA, &mut { e })),
            [
                (1, Up, at(0.0)[1]),
                (0, Up, at(0.0)[0]),
                (0, Down, at(1.0)[0]),
                (1, Down, at(1.0)[1]),
                (0, Motion, at(0.8)[0]),
                (1, Motion, at(0.8)[1]),
            ]
        );
        // Still turning: they stay down. Rested: they lift.
        let mut on = false;
        assert_eq!(take(|e| on = p.tick(1250, &AREA, &mut { e })), []);
        assert!(on);
        assert_eq!(
            take(|e| on = p.tick(1100 + IDLE_MS, &AREA, &mut { e })),
            [(1, Up, at(0.8)[1]), (0, Up, at(0.8)[0])]
        );
        assert!(!on && !p.is_down());
        // A key takes over the wheel's fingers where they are.
        p.wheel(2.0, 2000, &AREA, &mut |_, _, _| {});
        assert_eq!(take(|e| p.press(X, ZOOM_OUT, 2010, &AREA, &mut { e })), []);
        assert_eq!(
            take(|e| on = p.tick(2040, &AREA, &mut { e })),
            [(0, Motion, at(0.3)[0]), (1, Motion, at(0.3)[1])]
        );
    }
}
