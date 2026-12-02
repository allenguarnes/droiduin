//! The joystick's finger: where the keys held and a game controller's stick put it, and the
//! touch points that take it there. Positions are px of the window's content; y grows down,
//! as a stick's axis does.
//!
//! - The first direction key down puts the finger on the joystick's center and drags it to
//!   center + radius × direction: one of eight directions, a diagonal as long as a straight
//!   one. Other keys going down or up drag it on; opposite keys held cancel out (the finger
//!   rests on the center). The last key up lifts it.
//! - A controller's stick drags it in proportion, inside the radius, while no key is held,
//!   and lifts it when it comes back to rest.

use settings::keymap::{DOWN, LEFT, RIGHT, UP};

use super::Steps;
use crate::display::TouchKind;

/// The joystick's finger.
#[derive(Default)]
pub(super) struct StickFinger {
    /// The key holding each direction; 0: none.
    keys: [i32; 4],
    /// The controller stick's push, each axis -1..1.
    pad: (f32, f32),
    /// Where the finger is, while it is down.
    at: Option<(f32, f32)>,
}

/// Where the directions held push: a unit vector, or nothing (none held, or they cancel).
pub(super) fn direction(held: [bool; 4]) -> (f32, f32) {
    let axis = |plus: usize, minus: usize| f32::from(held[plus]) - f32::from(held[minus]);
    let (x, y) = (axis(RIGHT, LEFT), axis(DOWN, UP));
    if x != 0.0 && y != 0.0 {
        (
            x * std::f32::consts::FRAC_1_SQRT_2,
            y * std::f32::consts::FRAC_1_SQRT_2,
        )
    } else {
        (x, y)
    }
}

impl StickFinger {
    /// Key `key` went down for direction `dir`.
    pub(super) fn press(&mut self, dir: usize, key: i32) {
        self.keys[dir] = key;
    }

    /// Key `key` went up: whether it held a direction.
    pub(super) fn release(&mut self, key: i32) -> bool {
        let mut held = false;
        for k in self.keys.iter_mut().filter(|k| **k == key) {
            *k = 0;
            held = true;
        }
        held
    }

    /// The controller's stick is at `push` now: whether that is news.
    pub(super) fn set_pad(&mut self, push: (f32, f32)) -> bool {
        let changed = self.pad != push;
        self.pad = push;
        changed
    }

    pub(super) fn is_down(&self) -> bool {
        self.at.is_some()
    }

    /// Where the finger is pushed, in radii from the center; `None`: nothing pushes it.
    fn push(&self) -> Option<(f32, f32)> {
        let held = self.keys.map(|k| k != 0);
        if held.contains(&true) {
            return Some(direction(held));
        }
        let (x, y) = self.pad;
        let far = x.hypot(y);
        match far {
            0.0 => None,
            // A stick's range is a square: its corners reach no farther than its sides.
            f if f > 1.0 => Some((x / f, y / f)),
            _ => Some((x, y)),
        }
    }

    /// Takes the finger where the keys and the stick put it on a joystick at `center` of
    /// `radius`.
    pub(super) fn sync(&mut self, center: (f32, f32), radius: f32) -> Steps {
        let mut steps = Steps::default();
        let Some((x, y)) = self.push() else {
            return self.lift();
        };
        let to = (center.0 + x * radius, center.1 + y * radius);
        let from = self.at.unwrap_or_else(|| {
            steps.push(TouchKind::Down, center);
            center
        });
        if from != to {
            steps.push(TouchKind::Motion, to);
        }
        self.at = Some(to);
        steps
    }

    /// Lifts the finger where it is.
    pub(super) fn lift(&mut self) -> Steps {
        let mut steps = Steps::default();
        if let Some(at) = self.at.take() {
            steps.push(TouchKind::Up, at);
        }
        steps
    }

    /// The keys' releases won't come (the window lost the keyboard): none is held, and the
    /// finger lifts.
    pub(super) fn drop_keys(&mut self) -> Steps {
        self.keys = [0; 4];
        self.lift()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use TouchKind::{Down, Motion, Up};

    const C: (f32, f32) = (200.0, 600.0);
    const R: f32 = 100.0;
    const W: i32 = 51;
    const A: i32 = 29;
    const S: i32 = 47;
    const D: i32 = 32;

    fn list(steps: Steps) -> Vec<(TouchKind, (f32, f32))> {
        steps.iter().collect()
    }

    #[test]
    fn eight_directions_of_one_length() {
        let d = |up, left, down, right| direction([up, left, down, right]);
        assert_eq!(d(true, false, false, false), (0.0, -1.0));
        assert_eq!(d(false, true, false, false), (-1.0, 0.0));
        assert_eq!(d(false, false, true, false), (0.0, 1.0));
        assert_eq!(d(false, false, false, true), (1.0, 0.0));
        let (x, y) = d(true, false, false, true);
        assert!(x > 0.0 && y < 0.0 && (x.hypot(y) - 1.0).abs() < 1e-6);
        let (x, y) = d(false, true, true, false);
        assert!(x < 0.0 && y > 0.0 && (x.hypot(y) - 1.0).abs() < 1e-6);
        // Opposites cancel; three keys leave the odd one.
        assert_eq!(d(true, false, true, false), (0.0, 0.0));
        assert_eq!(d(true, true, true, false), (-1.0, 0.0));
        assert_eq!(d(false, false, false, false), (0.0, 0.0));
    }

    #[test]
    fn keys_drag_the_finger_from_the_center() {
        let mut f = StickFinger::default();
        assert_eq!(list(f.sync(C, R)), []);
        f.press(UP, W);
        assert_eq!(
            list(f.sync(C, R)),
            [(Down, (200.0, 600.0)), (Motion, (200.0, 500.0))]
        );
        // Nothing changed: nothing moves.
        assert_eq!(list(f.sync(C, R)), []);
        f.press(RIGHT, D);
        let diagonal = R * std::f32::consts::FRAC_1_SQRT_2;
        assert_eq!(
            list(f.sync(C, R)),
            [(Motion, (200.0 + diagonal, 600.0 - diagonal))]
        );
        assert!(f.release(W));
        assert_eq!(list(f.sync(C, R)), [(Motion, (300.0, 600.0))]);
        // The opposite key too: the finger rests on the center, still down.
        f.press(LEFT, A);
        assert_eq!(list(f.sync(C, R)), [(Motion, (200.0, 600.0))]);
        assert!(f.release(D));
        assert_eq!(list(f.sync(C, R)), [(Motion, (100.0, 600.0))]);
        assert!(!f.release(S));
        assert!(f.release(A));
        assert_eq!(list(f.sync(C, R)), [(Up, (100.0, 600.0))]);
        assert!(!f.is_down());
    }

    #[test]
    fn a_stick_drags_in_proportion_and_lifts_at_rest() {
        let mut f = StickFinger::default();
        assert!(f.set_pad((0.5, 0.0)));
        assert!(!f.set_pad((0.5, 0.0)));
        assert_eq!(
            list(f.sync(C, R)),
            [(Down, (200.0, 600.0)), (Motion, (250.0, 600.0))]
        );
        f.set_pad((0.0, -0.25));
        assert_eq!(list(f.sync(C, R)), [(Motion, (200.0, 575.0))]);
        // A corner of the stick's square is on the ring.
        f.set_pad((1.0, 1.0));
        let Some((Motion, (x, y))) = f.sync(C, R).iter().next() else {
            panic!("no move");
        };
        assert!(((x - 200.0).hypot(y - 600.0) - R).abs() < 1e-3);
        f.set_pad((0.0, 0.0));
        assert_eq!(list(f.sync(C, R)), [(Up, (x, y))]);
        // A key held wins over the stick; the stick has the finger again after it.
        f.set_pad((1.0, 0.0));
        f.press(DOWN, S);
        assert_eq!(
            list(f.sync(C, R)),
            [(Down, (200.0, 600.0)), (Motion, (200.0, 700.0))]
        );
        f.release(S);
        assert_eq!(list(f.sync(C, R)), [(Motion, (300.0, 600.0))]);
    }

    #[test]
    fn dropped_keys_lift_the_finger() {
        let mut f = StickFinger::default();
        f.press(UP, W);
        f.sync(C, R);
        assert_eq!(list(f.drop_keys()), [(Up, (200.0, 500.0))]);
        assert_eq!(list(f.drop_keys()), []);
        // W's release never came, and none is needed.
        assert!(!f.release(W));
        assert_eq!(list(f.sync(C, R)), []);
    }
}
