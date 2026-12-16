//! The look by a game controller's stick: the stick the layout gives the look drags the
//! look's finger from its anchor while it is pushed, for games that turn the camera by
//! dragging. It needs no toggle and leaves the pointer alone.
//!
//! - The stick sets a speed, not a place: past its dead zone (`stick`'s, as a joystick's)
//!   the finger travels [`SPEED`] × the push × the look's sensitivity each second, so a
//!   light push turns slowly and a full one fast. The clock (`gestures`) moves it, a touch
//!   point each tick.
//! - It is the finger mouse-look drags (`mouselook`), with its rules: out of reach of the
//!   anchor it lifts and starts over there, which turns nothing in a game. While
//!   mouse-look has the pointer the stick moves that same finger, never a second one (two
//!   fingers would be a pinch).
//! - The stick back at rest lifts the finger.

use super::{LOOK_ID, gestures::MIN_GAP_MS, mouselook, stick::past_rest};
use crate::display::{State, WindowId, input::monotonic_ms};

/// How far a stick pushed all the way drags the finger each second at sensitivity 1, in
/// shorter sides of the content: a turn is as fast in a window of any size.
const SPEED: f32 = 1.0;

/// The longest time (ms) one move stands for: after a stall of the main thread the finger
/// goes on as from a slow frame, not in one leap.
const MAX_STEP_MS: u64 = 50;
/// The time the first move after rest stands for: a tick of the clock.
const FIRST_STEP_MS: u64 = 8;

/// The look's controller stick, and the finger it drags while mouse-look is off.
#[derive(Default)]
pub(super) struct PadLook {
    /// The stick's push, each axis -1..1.
    push: (f32, f32),
    /// When the finger last moved for it, while it is pushed.
    turned_ms: Option<u64>,
    finger: mouselook::LookFinger,
    /// The toplevel the stick turns the look of.
    window: WindowId,
}

impl PadLook {
    /// How far the stick's push takes the finger by `now_ms`, in shorter sides of the
    /// content at sensitivity 1; `None`: the stick is at rest.
    fn travel(&mut self, now_ms: u64) -> Option<(f32, f32)> {
        let Some((x, y)) = past_rest(self.push) else {
            self.turned_ms = None;
            return None;
        };
        let ms = match self.turned_ms.map(|t| now_ms.saturating_sub(t)) {
            // The main thread wakes for other things too: no sooner than a finger moves.
            Some(ms) if ms < MIN_GAP_MS => return Some((0.0, 0.0)),
            Some(ms) => ms.min(MAX_STEP_MS),
            None => FIRST_STEP_MS,
        };
        self.turned_ms = Some(now_ms);
        let k = SPEED * ms as f32 / 1000.0;
        Some((x * k, y * k))
    }

    /// Whether the stick is at rest and its finger up: nothing to do.
    fn idle(&self) -> bool {
        self.push == (0.0, 0.0) && self.turned_ms.is_none() && !self.finger.is_down()
    }

    /// Window `id` is going away: nothing is left to lift the finger from.
    pub(super) fn forget(&mut self, id: WindowId) {
        if self.window == id {
            *self = PadLook::default();
        }
    }
}

impl State {
    /// The look's controller stick is at `push` now, for toplevel `root`: the clock turns
    /// the look while it is pushed.
    pub(super) fn pad_look(&mut self, root: WindowId, push: (f32, f32)) {
        let p = &mut self.keys.pad_look;
        if p.push == push {
            return;
        }
        if p.turned_ms.is_none() {
            p.window = root;
        }
        p.push = push;
        self.keys.gestures.tick();
        self.turn_pad_look();
    }

    /// Moves the look's finger as far as its controller stick pushed it since it last
    /// moved, or lifts it when the stick is at rest (or the layout's look has no stick any
    /// more). True while the stick turns the look: the clock is to go on.
    pub(super) fn turn_pad_look(&mut self) -> bool {
        if self.keys.pad_look.idle() {
            return false;
        }
        let now = monotonic_ms();
        let window = self.keys.pad_look.window;
        let look = crate::live_settings::key_mapping_with(|l| l.look.filter(|l| l.pad.is_some()));
        let (Some(look), Some(size)) = (look.flatten(), self.win(window).map(|w| w.size)) else {
            self.drop_pad_look();
            return false;
        };
        let Some(by) = self.keys.pad_look.travel(now) else {
            let steps = self.keys.pad_look.finger.lift();
            self.finger(window, LOOK_ID, steps, now);
            return false;
        };
        let px = (size.width_px as f32, size.height_px as f32);
        let short = px.0.min(px.1);
        let by = look.turn((by.0 * short, by.1 * short));
        let (anchor, reach) = look.place(px);
        let area = mouselook::Area {
            anchor,
            reach,
            size: px,
        };
        // Mouse-look's finger while it has the pointer here, else the stick's own.
        let finger = match &mut self.keys.look {
            Some(l) if l.window == window => &mut l.finger,
            _ => &mut self.keys.pad_look.finger,
        };
        let steps = finger.motion(by, now, &area);
        self.finger(window, LOOK_ID, steps, now);
        true
    }

    /// The look's controller stick turns nothing more until it moves again: its finger
    /// lifts.
    pub(super) fn drop_pad_look(&mut self) {
        let p = &mut self.keys.pad_look;
        p.push = (0.0, 0.0);
        p.turned_ms = None;
        let (window, steps) = (p.window, p.finger.lift());
        self.finger(window, LOOK_ID, steps, monotonic_ms());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_pushed_stick_sets_the_fingers_speed() {
        let mut p = PadLook::default();
        // At rest, and inside the dead zone: nothing.
        assert_eq!(p.travel(1000), None);
        p.push = (0.1, -0.05);
        assert_eq!(p.travel(1000), None);
        // All the way right: a shorter side a second. The first move is a tick's worth.
        p.push = (1.0, 0.0);
        assert_eq!(p.travel(1000), Some((FIRST_STEP_MS as f32 / 1000.0, 0.0)));
        assert_eq!(p.travel(1016), Some((0.016, 0.0)));
        // Sooner than a finger moves: no travel yet, and the time is not lost.
        assert_eq!(p.travel(1018), Some((0.0, 0.0)));
        assert_eq!(p.travel(1026), Some((0.01, 0.0)));
        // Half way past the dead zone is half the speed, in the push's direction.
        let (_, y) = past_rest((0.0, -0.575)).unwrap();
        assert!((y + 0.5).abs() < 1e-6);
        p.push = (0.0, -0.575);
        let (x, y) = p.travel(1046).unwrap();
        assert!(x == 0.0 && (y + 0.01).abs() < 1e-6);
        // A stall is one slow frame, not a leap.
        p.push = (1.0, 0.0);
        assert_eq!(p.travel(5000), Some((0.05, 0.0)));
        // Back at rest and pushed again: from a first move.
        p.push = (0.0, 0.0);
        assert_eq!(p.travel(5010), None);
        p.push = (-1.0, 0.0);
        assert_eq!(p.travel(9000), Some((-0.008, 0.0)));
    }

    #[test]
    fn the_finger_drags_from_the_anchor_and_starts_over_out_of_reach() {
        use crate::display::TouchKind::{Down, Motion, Up};
        // A 400 px square, the anchor in the middle with 100 px of reach: a full push is
        // 400 px a second, 20 px each 50 ms.
        let area = mouselook::Area {
            anchor: (200.0, 200.0),
            reach: 100.0,
            size: (400.0, 400.0),
        };
        let mut p = PadLook {
            push: (1.0, 0.0),
            turned_ms: Some(1000),
            ..PadLook::default()
        };
        let mut seen = Vec::new();
        for i in 1..=7u64 {
            let (x, y) = p.travel(1000 + i * 50).unwrap();
            let steps = p
                .finger
                .motion((x * 400.0, y * 400.0), 1000 + i * 50, &area);
            seen.extend(steps.iter());
        }
        assert_eq!(
            seen,
            [
                (Down, (200.0, 200.0)),
                (Motion, (220.0, 200.0)),
                (Motion, (240.0, 200.0)),
                (Motion, (260.0, 200.0)),
                (Motion, (280.0, 200.0)),
                (Motion, (300.0, 200.0)),
                // Out of reach: lifted, and on from the anchor.
                (Up, (300.0, 200.0)),
                (Down, (200.0, 200.0)),
                (Motion, (220.0, 200.0)),
                (Motion, (240.0, 200.0)),
            ]
        );
    }
}
