//! A finger that plays a swipe or a macro's steps by the clock: where it is at each moment,
//! and the touch points that take it there. Positions are px of the window's content, times
//! ms on the touch events' clock.
//!
//! The steps follow one another without a gap, each starting when the one before ended
//! (not when the clock was next read, so a late tick shortens nothing and delays nothing
//! after it):
//! - a tap puts the finger down at the step's start and lifts it at its end;
//! - a swipe puts it down, moves it along the straight line at a steady speed (a touch
//!   point each time the clock is read, as a screen reports a finger each frame; the steady
//!   speed is what a fling is measured from) and lifts it at the end point when the time is
//!   up;
//! - a wait does nothing.

use settings::keymap::gesture::Step;

use crate::display::TouchKind;

/// A finger playing steps.
pub(super) struct Play {
    /// The steps, their points in px.
    steps: Vec<Step>,
    /// The step under way.
    step: usize,
    /// When it began.
    began_ms: u64,
    /// Where the finger is, while it is down.
    at: Option<(f32, f32)>,
}

impl Play {
    /// A finger to play `steps` (fractions of a content area of `size` px) from `now_ms`.
    pub(super) fn new(steps: &[Step], size: (f32, f32), now_ms: u64) -> Play {
        let px = |(x, y): (f32, f32)| (x * size.0, y * size.1);
        let steps = steps
            .iter()
            .map(|s| match *s {
                Step::Tap { x, y, ms } => {
                    let (x, y) = px((x, y));
                    Step::Tap { x, y, ms }
                }
                Step::Swipe { from, to, ms } => Step::Swipe {
                    from: px(from),
                    to: px(to),
                    ms,
                },
                wait => wait,
            })
            .collect();
        Play {
            steps,
            step: 0,
            began_ms: now_ms,
            at: None,
        }
    }

    /// Takes the finger to where it is at `now_ms`, each touch point to `emit` with its
    /// time. False once the last step has ended.
    pub(super) fn advance(
        &mut self,
        now_ms: u64,
        emit: &mut impl FnMut(TouchKind, (f32, f32), u64),
    ) -> bool {
        loop {
            let Some(step) = self.steps.get(self.step) else {
                return false;
            };
            let began = self.began_ms;
            let end = began + u64::from(step.ms());
            let now = now_ms.clamp(began, end);
            match *step {
                Step::Wait(_) => {}
                Step::Tap { x, y, .. } => {
                    if self.at.is_none() {
                        emit(TouchKind::Down, (x, y), began);
                        self.at = Some((x, y));
                    }
                }
                Step::Swipe { from, to, ms } => {
                    let at = *self.at.get_or_insert_with(|| {
                        emit(TouchKind::Down, from, began);
                        from
                    });
                    let t = if now == end {
                        1.0
                    } else {
                        (now - began) as f32 / ms as f32
                    };
                    let next = (from.0 + (to.0 - from.0) * t, from.1 + (to.1 - from.1) * t);
                    if next != at {
                        emit(TouchKind::Motion, next, now);
                        self.at = Some(next);
                    }
                }
            }
            if now_ms < end {
                return true;
            }
            if let Some(at) = self.at.take() {
                emit(TouchKind::Up, at, end);
            }
            self.step += 1;
            self.began_ms = end;
        }
    }

    /// Ends the play at `now_ms`: the finger lifts where it is.
    pub(super) fn stop(&mut self, now_ms: u64, emit: &mut impl FnMut(TouchKind, (f32, f32), u64)) {
        self.step = self.steps.len();
        if let Some(at) = self.at.take() {
            emit(TouchKind::Up, at, now_ms);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use TouchKind::{Down, Motion, Up};

    const SIZE: (f32, f32) = (400.0, 800.0);

    type Points = Vec<(TouchKind, (f32, f32), u64)>;

    /// What reading the clock at each of `times` emits, and whether the play goes on after
    /// the last.
    fn run(play: &mut Play, times: &[u64]) -> (Points, bool) {
        let mut out = Vec::new();
        let mut on = true;
        for &t in times {
            on = play.advance(t, &mut |kind, at, ms| out.push((kind, at, ms)));
        }
        (out, on)
    }

    #[test]
    fn a_swipe_goes_from_a_to_b_in_its_time() {
        let swipe = Step::Swipe {
            from: (0.5, 0.75),
            to: (0.5, 0.25),
            ms: 100,
        };
        let mut play = Play::new(&[swipe], SIZE, 1000);
        let (points, on) = run(&mut play, &[1000, 1025, 1050, 1075]);
        assert!(on);
        assert_eq!(
            points,
            [
                (Down, (200.0, 600.0), 1000),
                (Motion, (200.0, 500.0), 1025),
                (Motion, (200.0, 400.0), 1050),
                (Motion, (200.0, 300.0), 1075),
            ]
        );
        // Read late: it ends on B at its own end all the same.
        let (points, on) = run(&mut play, &[1130]);
        assert!(!on);
        assert_eq!(
            points,
            [(Motion, (200.0, 200.0), 1100), (Up, (200.0, 200.0), 1100)]
        );
        assert_eq!(run(&mut play, &[1200]), (vec![], false));
    }

    #[test]
    fn a_macro_plays_its_steps_in_order_with_its_waits() {
        let steps = [
            Step::Tap {
                x: 0.25,
                y: 0.5,
                ms: 50,
            },
            Step::Wait(100),
            Step::Swipe {
                from: (0.0, 0.0),
                to: (1.0, 1.0),
                ms: 40,
            },
            Step::Tap {
                x: 0.75,
                y: 0.5,
                ms: 30,
            },
        ];
        let mut play = Play::new(&steps, SIZE, 0);
        let (points, on) = run(&mut play, &[0, 20, 60, 149]);
        assert!(on);
        assert_eq!(
            points,
            [(Down, (100.0, 400.0), 0), (Up, (100.0, 400.0), 50)]
        );
        // One late reading plays the swipe whole and starts the tap after it, each on its
        // own time.
        let (points, on) = run(&mut play, &[200]);
        assert!(on);
        assert_eq!(
            points,
            [
                (Down, (0.0, 0.0), 150),
                (Motion, (400.0, 800.0), 190),
                (Up, (400.0, 800.0), 190),
                (Down, (300.0, 400.0), 190),
            ]
        );
        let (points, on) = run(&mut play, &[220]);
        assert!(!on);
        assert_eq!(points, [(Up, (300.0, 400.0), 220)]);
    }

    #[test]
    fn stopping_lifts_the_finger_where_it_is() {
        let swipe = Step::Swipe {
            from: (0.0, 0.5),
            to: (1.0, 0.5),
            ms: 100,
        };
        let mut play = Play::new(&[swipe, Step::Wait(50), swipe], SIZE, 0);
        run(&mut play, &[0, 50]);
        let mut out = Vec::new();
        play.stop(60, &mut |kind, at, ms| out.push((kind, at, ms)));
        assert_eq!(out, [(Up, (200.0, 400.0), 60)]);
        // Nothing is left to play.
        assert_eq!(run(&mut play, &[500]), (vec![], false));
        // During a wait no finger is down to lift.
        let mut play = Play::new(&[Step::Wait(50), swipe], SIZE, 0);
        run(&mut play, &[10]);
        out.clear();
        play.stop(20, &mut |kind, at, ms| out.push((kind, at, ms)));
        assert_eq!(out, []);
    }
}
