//! A joystick's finger (one for each of the layout's joysticks): where the keys held and a game controller's stick put it, and the
//! touch points that take it there. Positions are px of the window's content; y grows down,
//! as a stick's axis does.
//!
//! - The first direction key down puts the finger on the joystick's center and drags it to
//!   center + radius × direction: one of eight directions, a diagonal as long as a straight
//!   one. Other keys going down or up drag it on; opposite keys held cancel out (the finger
//!   rests on the center). The last key up lifts it.
//! - A controller's stick drags it in proportion, inside the radius, while no key is held,
//!   and lifts it when it comes back to rest. Rest is a radial dead zone ([`DEAD_ZONE`]): a
//!   released stick reports small noise as often as an exact 0, and a finger held there
//!   would never lift. The push past it is scaled so the stick's edge still reaches the ring.
//!   (Only the finger's: the app's own axes stay unfiltered, as Android's, which leaves the
//!   dead zone to the app's `getFlat`.)
//! - The finger goes down alone: its first move waits [`FIRST_MOVE_MS`], then goes straight
//!   to where it is pushed by then. A real finger always reaches an app on its own first,
//!   and a floating joystick (Unity's and others') puts its base wherever the touch is
//!   first seen in a frame: a down and a far move in one frame would anchor it off-center,
//!   out of reach of the opposite side. Pushed back to rest meanwhile, it lifts.

use settings::keymap::{DOWN, LEFT, RIGHT, UP};

use super::Steps;
use crate::display::TouchKind;

/// How far (of the unit range) a controller's stick is from the center while it counts as at
/// rest. 0.15: above the rest noise of worn sticks (about 0.1), well under XInput's own
/// 0.24 so a light push still moves the finger.
const DEAD_ZONE: f32 = 0.15;

/// How long (ms) after the finger goes down its first move waits: longer than a frame at
/// 30 fps (33 ms), so the app sees the down in a frame of its own.
pub(super) const FIRST_MOVE_MS: u64 = 40;

/// The joystick's finger.
#[derive(Default)]
pub(super) struct StickFinger {
    /// The key holding each direction; 0: none.
    keys: [i32; 4],
    /// The controller stick's push, each axis -1..1.
    pad: (f32, f32),
    /// Where the finger is, while it is down.
    at: Option<(f32, f32)>,
    /// When its held first move may go, while it waits.
    first_move_ms: Option<u64>,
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

/// How far a controller's stick at (`x`, `y`) is pushed past its dead zone, the stick's edge
/// being 1; `None`: it is at rest.
pub(super) fn past_rest((x, y): (f32, f32)) -> Option<(f32, f32)> {
    let far = x.hypot(y);
    if far <= DEAD_ZONE {
        return None;
    }
    // A stick's range is a square: its corners reach no farther than its sides.
    let push = (far.min(1.0) - DEAD_ZONE) / (1.0 - DEAD_ZONE);
    Some((x / far * push, y / far * push))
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

    /// Whether the finger is down and its first move waits for the clock.
    pub(super) fn waits(&self) -> bool {
        self.first_move_ms.is_some()
    }

    /// Where the finger is pushed, in radii from the center; `None`: nothing pushes it.
    fn push(&self) -> Option<(f32, f32)> {
        let held = self.keys.map(|k| k != 0);
        if held.contains(&true) {
            return Some(direction(held));
        }
        past_rest(self.pad)
    }

    /// Takes the finger where the keys and the stick put it at `now_ms` on a joystick at
    /// `center` of `radius`.
    pub(super) fn sync(&mut self, center: (f32, f32), radius: f32, now_ms: u64) -> Steps {
        let mut steps = Steps::default();
        let Some((x, y)) = self.push() else {
            return self.lift();
        };
        let Some(from) = self.at else {
            steps.push(TouchKind::Down, center);
            self.at = Some(center);
            self.first_move_ms = Some(now_ms + FIRST_MOVE_MS);
            return steps;
        };
        if self.first_move_ms.is_some_and(|t| now_ms < t) {
            return steps;
        }
        self.first_move_ms = None;
        let to = (center.0 + x * radius, center.1 + y * radius);
        if from != to {
            steps.push(TouchKind::Motion, to);
        }
        self.at = Some(to);
        steps
    }

    /// Lifts the finger where it is.
    pub(super) fn lift(&mut self) -> Steps {
        let mut steps = Steps::default();
        self.first_move_ms = None;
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

    /// A time well after any first move's wait.
    const LATE: u64 = 1000;

    #[test]
    fn keys_drag_the_finger_from_the_center() {
        let mut f = StickFinger::default();
        assert_eq!(list(f.sync(C, R, 0)), []);
        f.press(UP, W);
        assert_eq!(list(f.sync(C, R, 0)), [(Down, (200.0, 600.0))]);
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (200.0, 500.0))]);
        // Nothing changed: nothing moves.
        assert_eq!(list(f.sync(C, R, LATE)), []);
        f.press(RIGHT, D);
        let diagonal = R * std::f32::consts::FRAC_1_SQRT_2;
        assert_eq!(
            list(f.sync(C, R, LATE)),
            [(Motion, (200.0 + diagonal, 600.0 - diagonal))]
        );
        assert!(f.release(W));
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (300.0, 600.0))]);
        // The opposite key too: the finger rests on the center, still down.
        f.press(LEFT, A);
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (200.0, 600.0))]);
        assert!(f.release(D));
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (100.0, 600.0))]);
        assert!(!f.release(S));
        assert!(f.release(A));
        assert_eq!(list(f.sync(C, R, LATE)), [(Up, (100.0, 600.0))]);
        assert!(!f.is_down());
    }

    #[test]
    fn the_first_move_waits_and_goes_to_the_push_then() {
        let mut f = StickFinger::default();
        f.set_pad((0.3, 0.0));
        assert_eq!(list(f.sync(C, R, 100)), [(Down, (200.0, 600.0))]);
        assert!(f.waits());
        // Pushed on meanwhile: nothing moves until the wait is over.
        f.set_pad((-1.0, 0.0));
        assert_eq!(list(f.sync(C, R, 100 + FIRST_MOVE_MS - 1)), []);
        assert_eq!(
            list(f.sync(C, R, 100 + FIRST_MOVE_MS)),
            [(Motion, (100.0, 600.0))]
        );
        assert!(!f.waits());
        // Later moves go at once.
        f.set_pad((1.0, 0.0));
        assert_eq!(list(f.sync(C, R, 141)), [(Motion, (300.0, 600.0))]);
        f.set_pad((0.0, 0.0));
        assert_eq!(list(f.sync(C, R, 142)), [(Up, (300.0, 600.0))]);
        // Back at rest during the wait: it lifts where it went down.
        f.press(UP, W);
        assert_eq!(list(f.sync(C, R, 200)), [(Down, (200.0, 600.0))]);
        f.release(W);
        assert_eq!(list(f.sync(C, R, 210)), [(Up, (200.0, 600.0))]);
        assert!(!f.waits());
    }

    #[test]
    fn a_stick_drags_in_proportion_and_lifts_at_rest() {
        let mut f = StickFinger::default();
        // Half way past the dead zone is half the radius.
        let half = DEAD_ZONE + (1.0 - DEAD_ZONE) / 2.0;
        assert!(f.set_pad((half, 0.0)));
        assert!(!f.set_pad((half, 0.0)));
        assert_eq!(list(f.sync(C, R, 0)), [(Down, (200.0, 600.0))]);
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (250.0, 600.0))]);
        f.set_pad((0.0, -half));
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (200.0, 550.0))]);
        // The stick's edge and a corner of its square are on the ring.
        f.set_pad((0.0, 1.0));
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (200.0, 700.0))]);
        f.set_pad((1.0, 1.0));
        let Some((Motion, (x, y))) = f.sync(C, R, LATE).iter().next() else {
            panic!("no move");
        };
        assert!(((x - 200.0).hypot(y - 600.0) - R).abs() < 1e-3);
        // Rest noise inside the dead zone is rest: the finger lifts.
        f.set_pad((0.08, -0.1));
        assert_eq!(list(f.sync(C, R, LATE)), [(Up, (x, y))]);
        assert_eq!(list(f.sync(C, R, LATE)), []);
        // A key held wins over the stick; the stick has the finger again after it.
        f.set_pad((1.0, 0.0));
        f.press(DOWN, S);
        assert_eq!(list(f.sync(C, R, 0)), [(Down, (200.0, 600.0))]);
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (200.0, 700.0))]);
        f.release(S);
        assert_eq!(list(f.sync(C, R, LATE)), [(Motion, (300.0, 600.0))]);
    }

    #[test]
    fn dropped_keys_lift_the_finger() {
        let mut f = StickFinger::default();
        f.press(UP, W);
        f.sync(C, R, 0);
        f.sync(C, R, LATE);
        assert_eq!(list(f.drop_keys()), [(Up, (200.0, 500.0))]);
        assert_eq!(list(f.drop_keys()), []);
        // W's release never came, and none is needed.
        assert!(!f.release(W));
        assert_eq!(list(f.sync(C, R, LATE)), []);
    }
}
