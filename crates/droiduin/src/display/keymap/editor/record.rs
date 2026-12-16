//! Recording a macro in the editor: the user's clicks and drags on the overlay as the
//! macro's steps, with the time they really took. A press released where it went down is a
//! tap held that long; one released elsewhere is a swipe between the two points over that
//! long; the time from one release to the next press is the wait between them. Positions
//! are logical units of the content, times ms.

use settings::keymap::{Swipe, gesture::Step};

/// The wait before a step recorded without a release to time it from (the first after an
/// undo).
pub(super) const GAP_MS: u32 = 100;
/// The shortest tap: a click can be quicker than a game takes a finger for.
const TAP_MS: u32 = 20;

#[derive(Default)]
pub(super) struct Recorder {
    /// When the last step ended.
    ended_ms: Option<u64>,
    /// The press under way: where and when.
    press: Option<((f32, f32), u64)>,
}

impl Recorder {
    pub(super) fn press(&mut self, at: (f32, f32), now_ms: u64) {
        self.press = Some((at, now_ms));
    }

    /// The press ended at `at`: the wait before the step (none before a macro's `first`)
    /// and the step, its points fractions of a content area of `size`. `click`: how far a
    /// press may move and still be a tap.
    pub(super) fn release(
        &mut self,
        at: (f32, f32),
        now_ms: u64,
        size: (f32, f32),
        click: f32,
        first: bool,
    ) -> Option<(Option<Step>, Step)> {
        let (from, pressed_ms) = self.press.take()?;
        let wait = match self.ended_ms {
            Some(ended) => pressed_ms.saturating_sub(ended) as u32,
            None if first => 0,
            None => GAP_MS,
        };
        self.ended_ms = Some(now_ms);
        let held = now_ms.saturating_sub(pressed_ms) as u32;
        let point =
            |(x, y): (f32, f32)| ((x / size.0).clamp(0.0, 1.0), (y / size.1).clamp(0.0, 1.0));
        let step = if (at.0 - from.0).hypot(at.1 - from.1) <= click {
            let (x, y) = point(from);
            Step::Tap {
                x,
                y,
                ms: held.max(TAP_MS),
            }
        } else {
            Step::Swipe {
                from: point(from),
                to: point(at),
                ms: held.clamp(Swipe::MS.0, Swipe::MS.1),
            }
        };
        Some(((wait > 0).then_some(Step::Wait(wait)), step))
    }

    /// The last step was taken back: the next one's wait can't be timed from it.
    pub(super) fn rewind(&mut self) {
        *self = Recorder::default();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const SIZE: (f32, f32) = (400.0, 800.0);

    #[test]
    fn clicks_and_drags_become_steps_with_their_timing() {
        let mut r = Recorder::default();
        // No press: nothing.
        assert_eq!(r.release((0.0, 0.0), 5, SIZE, 4.0, true), None);
        r.press((100.0, 400.0), 1000);
        // Released 2 px off: still a tap, where it went down. The first step has no wait.
        assert_eq!(
            r.release((102.0, 400.0), 1060, SIZE, 4.0, true),
            Some((
                None,
                Step::Tap {
                    x: 0.25,
                    y: 0.5,
                    ms: 60
                }
            ))
        );
        // A drag 340 ms later.
        r.press((200.0, 600.0), 1400);
        assert_eq!(
            r.release((200.0, 200.0), 1550, SIZE, 4.0, false),
            Some((
                Some(Step::Wait(340)),
                Step::Swipe {
                    from: (0.5, 0.75),
                    to: (0.5, 0.25),
                    ms: 150
                }
            ))
        );
        // A click too quick to be a finger is held a little longer; out of the content,
        // it is on its edge.
        r.press((500.0, -10.0), 1600);
        assert_eq!(
            r.release((500.0, -10.0), 1601, SIZE, 4.0, false),
            Some((
                Some(Step::Wait(50)),
                Step::Tap {
                    x: 1.0,
                    y: 0.0,
                    ms: 20
                }
            ))
        );
        // After an undo the wait is the usual gap.
        r.rewind();
        r.press((100.0, 400.0), 9000);
        let (wait, _) = r.release((100.0, 400.0), 9050, SIZE, 4.0, false).unwrap();
        assert_eq!(wait, Some(Step::Wait(GAP_MS)));
    }
}
