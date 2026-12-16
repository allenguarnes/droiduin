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
//! - It glides where it is pushed, a radius in [`RADIUS_MS`] at most, by the same clock: a
//!   real finger never jumps. A jump of a whole radius in one move is all a game's drag
//!   threshold sees (uGUI's, a map's pan): it takes the jump as the drag's start, and a
//!   finger then held still never moves the drag on. A flip to the other side passes the
//!   center on the way, as a thumb does, instead of landing two radii off in one move.
//! - A push back toward the center waits [`INWARD_MS`] before the finger follows it: a
//!   released stick springs back through it in a few reports, and a thumb lets go where it
//!   is, not after a quick slide back (a drag's fling the wrong way). Back at rest by then,
//!   it lifts where it was; still pushed, it glides there.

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

/// How long (ms) the finger takes at least to travel a radius: a quick thumb's pace, in 6
/// moves of the clock.
const RADIUS_MS: u64 = 48;

/// How long (ms) a push back toward the center waits: longer than a stick's spring back.
const INWARD_MS: u64 = 40;

/// The longest (ms) a glide's move covers: a 60 Hz screen's frame. A finger at rest that is
/// pushed again starts from there, not from when it last moved.
const MOVE_MS: u64 = 16;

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
    /// When it last moved, and whether it is still short of where it is pushed.
    moved_ms: u64,
    gliding: bool,
    /// Since when it is pushed back toward the center, while that waits.
    inward_ms: Option<u64>,
}

/// Where the directions held push: a unit vector, or nothing (none held, or they cancel).
fn direction(held: [bool; 4]) -> (f32, f32) {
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

/// Where a joystick is pushed, in radii from its center: by the directions `held`, else by
/// its controller stick at `pad`; `None`: nothing pushes it.
pub(super) fn pushed(held: [bool; 4], pad: (f32, f32)) -> Option<(f32, f32)> {
    if held.contains(&true) {
        return Some(direction(held));
    }
    past_rest(pad)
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

    /// Whether the finger is down and its first move waits for the clock, or it glides by
    /// the clock to where it is pushed.
    pub(super) fn waits(&self) -> bool {
        self.first_move_ms.is_some() || self.gliding
    }

    /// Where the finger is pushed, in radii from the center; `None`: nothing pushes it.
    fn push(&self) -> Option<(f32, f32)> {
        pushed(self.keys.map(|k| k != 0), self.pad)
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
        let off = |p: (f32, f32)| (p.0 - center.0).hypot(p.1 - center.1);
        if off(to) < off(from) - 0.5 {
            let since = *self.inward_ms.get_or_insert(now_ms);
            if now_ms < since + INWARD_MS {
                // The clock comes back for it.
                self.gliding = true;
                return steps;
            }
        } else {
            self.inward_ms = None;
        }
        let (dx, dy) = (to.0 - from.0, to.1 - from.1);
        let far = dx.hypot(dy);
        let ms = now_ms.saturating_sub(self.moved_ms).min(MOVE_MS);
        let reach = radius * ms as f32 / RADIUS_MS as f32;
        let at = if far <= reach {
            to
        } else {
            (from.0 + dx * reach / far, from.1 + dy * reach / far)
        };
        self.gliding = at != to;
        if at != from {
            steps.push(TouchKind::Motion, at);
            self.moved_ms = now_ms;
        }
        self.at = Some(at);
        steps
    }

    /// Lifts the finger where it is.
    pub(super) fn lift(&mut self) -> Steps {
        let mut steps = Steps::default();
        self.first_move_ms = None;
        self.gliding = false;
        self.inward_ms = None;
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

    /// Touch steps as kinds and points.
    type Touches = Vec<(TouchKind, (f32, f32))>;

    fn list(steps: Steps) -> Touches {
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

    /// Runs the clock from `now`: syncs then, and every 8 ms while the finger waits or
    /// glides. Returns every step and the time it settled.
    fn run(f: &mut StickFinger, mut now: u64) -> (Touches, u64) {
        let mut all = list(f.sync(C, R, now));
        for _ in 0..100 {
            if !f.waits() {
                return (all, now);
            }
            now += 8;
            all.extend(list(f.sync(C, R, now)));
        }
        panic!("the finger never settled: {all:?}");
    }

    /// Where `steps` left the finger, and that no move took it farther than a third of the
    /// radius (a frame's glide).
    fn ends(steps: &[(TouchKind, (f32, f32))]) -> (TouchKind, (f32, f32)) {
        for w in steps.windows(2) {
            let ((_, a), (_, b)) = (w[0], w[1]);
            assert!(
                (b.0 - a.0).hypot(b.1 - a.1) <= R / 3.0 + 1e-3,
                "a jump: {steps:?}"
            );
        }
        let (kind, (x, y)) = *steps.last().expect("no step");
        (kind, (x.round(), y.round()))
    }

    #[test]
    fn keys_drag_the_finger_from_the_center() {
        let mut f = StickFinger::default();
        assert_eq!(list(f.sync(C, R, 0)), []);
        f.press(UP, W);
        let (steps, t) = run(&mut f, 0);
        assert_eq!(steps[0], (Down, (200.0, 600.0)));
        assert_eq!(ends(&steps), (Motion, (200.0, 500.0)));
        // Nothing changed: nothing moves.
        assert_eq!(list(f.sync(C, R, t + 100)), []);
        f.press(RIGHT, D);
        let diagonal = (R * std::f32::consts::FRAC_1_SQRT_2).round();
        let (steps, t) = run(&mut f, t + 200);
        assert_eq!(ends(&steps), (Motion, (200.0 + diagonal, 600.0 - diagonal)));
        assert!(f.release(W));
        let (steps, t) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (300.0, 600.0)));
        // The opposite key too: the finger rests on the center, still down.
        f.press(LEFT, A);
        let (steps, t) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (200.0, 600.0)));
        assert!(f.release(D));
        let (steps, t) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (100.0, 600.0)));
        assert!(!f.release(S));
        assert!(f.release(A));
        assert_eq!(list(f.sync(C, R, t + 100)), [(Up, (100.0, 600.0))]);
        assert!(!f.is_down());
    }

    #[test]
    fn the_first_move_waits_then_glides_to_the_push() {
        let mut f = StickFinger::default();
        f.set_pad((0.3, 0.0));
        assert_eq!(list(f.sync(C, R, 100)), [(Down, (200.0, 600.0))]);
        assert!(f.waits());
        // Pushed on meanwhile: nothing moves until the wait is over.
        f.set_pad((-1.0, 0.0));
        assert_eq!(list(f.sync(C, R, 100 + FIRST_MOVE_MS - 1)), []);
        // Then a frame's glide at most, the clock running until it is there.
        let first = list(f.sync(C, R, 100 + FIRST_MOVE_MS));
        let [(Motion, (x, 600.0))] = first[..] else {
            panic!("{first:?}");
        };
        assert!((200.0 - R / 3.0 - 1e-3..200.0).contains(&x));
        assert!(f.waits());
        let (steps, t) = run(&mut f, 100 + FIRST_MOVE_MS + 8);
        assert_eq!(ends(&steps), (Motion, (100.0, 600.0)));
        assert!(!f.waits());
        assert!(t - 100 - FIRST_MOVE_MS >= RADIUS_MS - MOVE_MS);
        // A flip to the other side passes the center, never jumping.
        f.set_pad((1.0, 0.0));
        let (steps, t) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (300.0, 600.0)));
        assert!(steps.len() >= 6);
        // Back at rest it lifts where it is, mid-glide too.
        f.set_pad((-1.0, 0.0));
        let _ = f.sync(C, R, t + 100);
        f.set_pad((0.0, 0.0));
        let up = list(f.sync(C, R, t + 108));
        assert!(
            matches!(up[..], [(Up, (x, 600.0))] if x > 200.0 && x < 300.0),
            "{up:?}"
        );
        assert!(!f.waits());
        // Back at rest during the wait: it lifts where it went down.
        f.press(UP, W);
        assert_eq!(list(f.sync(C, R, 500)), [(Down, (200.0, 600.0))]);
        f.release(W);
        assert_eq!(list(f.sync(C, R, 510)), [(Up, (200.0, 600.0))]);
        assert!(!f.waits());
    }

    #[test]
    fn a_stick_drags_in_proportion_and_lifts_at_rest() {
        let mut f = StickFinger::default();
        // Half way past the dead zone is half the radius.
        let half = DEAD_ZONE + (1.0 - DEAD_ZONE) / 2.0;
        assert!(f.set_pad((half, 0.0)));
        assert!(!f.set_pad((half, 0.0)));
        let (steps, t) = run(&mut f, 0);
        assert_eq!(steps[0], (Down, (200.0, 600.0)));
        assert_eq!(ends(&steps), (Motion, (250.0, 600.0)));
        f.set_pad((0.0, -half));
        let (steps, t) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (200.0, 550.0)));
        // The stick's edge and a corner of its square are on the ring.
        f.set_pad((0.0, 1.0));
        let (steps, t) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (200.0, 700.0)));
        f.set_pad((1.0, 1.0));
        let (steps, t) = run(&mut f, t + 100);
        let (_, (x, y)) = *steps.last().unwrap();
        assert!(((x - 200.0).hypot(y - 600.0) - R).abs() < 1e-3);
        // Rest noise inside the dead zone is rest: the finger lifts.
        f.set_pad((0.08, -0.1));
        assert_eq!(list(f.sync(C, R, t + 100)), [(Up, (x, y))]);
        assert_eq!(list(f.sync(C, R, t + 200)), []);
        // A key held wins over the stick; the stick has the finger again after it.
        f.set_pad((1.0, 0.0));
        f.press(DOWN, S);
        let (steps, t) = run(&mut f, t + 300);
        assert_eq!(steps[0], (Down, (200.0, 600.0)));
        assert_eq!(ends(&steps), (Motion, (200.0, 700.0)));
        f.release(S);
        let (steps, _) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (300.0, 600.0)));
    }

    #[test]
    fn a_released_stick_lifts_where_it_was() {
        let mut f = StickFinger::default();
        f.set_pad((1.0, 0.0));
        let (_, t) = run(&mut f, 0);
        // Springing back in three reports: the finger stays, then lifts on the ring.
        f.set_pad((0.66, 0.0));
        assert_eq!(list(f.sync(C, R, t + 100)), []);
        f.set_pad((0.33, 0.0));
        assert_eq!(list(f.sync(C, R, t + 108)), []);
        f.set_pad((0.0, 0.0));
        assert_eq!(list(f.sync(C, R, t + 116)), [(Up, (300.0, 600.0))]);
        // Pulled back and held there: the finger follows once the wait is over.
        f.set_pad((1.0, 0.0));
        let (_, t) = run(&mut f, t + 200);
        let half = DEAD_ZONE + (1.0 - DEAD_ZONE) / 2.0;
        f.set_pad((half, 0.0));
        let (steps, end) = run(&mut f, t + 100);
        assert_eq!(ends(&steps), (Motion, (250.0, 600.0)));
        assert!(end >= t + 100 + INWARD_MS);
    }

    #[test]
    fn dropped_keys_lift_the_finger() {
        let mut f = StickFinger::default();
        f.press(UP, W);
        let (_, t) = run(&mut f, 0);
        assert_eq!(list(f.drop_keys()), [(Up, (200.0, 500.0))]);
        assert_eq!(list(f.drop_keys()), []);
        // W's release never came, and none is needed.
        assert!(!f.release(W));
        assert_eq!(list(f.sync(C, R, t + 100)), []);
    }
}
