//! The gestures in the display: the fingers of the layout's swipes, pinch and macros, made
//! here as touch events on the path real touches take.
//!
//! - **Swipes and macros** (`play`). A trigger going down starts its finger, which then
//!   plays by the clock to the end. The trigger's release does not end it (a swipe is
//!   shorter than most key presses, and a macro is something asked for, not held), and a
//!   press of the trigger while its finger still plays is ignored: one run per press, never
//!   two at once. A trigger held down starts nothing more until it has come up, however its
//!   press repeats. Nothing but its trigger ever starts one.
//! - **Pinch** (`pinch`). Its two keys hold the fingers and move them; the mouse wheel over
//!   the window does too, alone or with Ctrl as the layout says (with Ctrl the wheel alone
//!   stays the app's, for its lists and menus; a plain wheel is for games that take none).
//! - **Clock.** While a finger plays, a thread wakes the main thread every [`TICK`] (the
//!   display's wake eventfd, as its reader does), which moves the fingers on
//!   ([`State::play_gestures`]): a touch point each tick, as a screen reports a moving
//!   finger each frame. It also takes a joystick's held first move and glide (`stick`) and the
//!   look's finger while a controller stick turns it (`padlook`), and what the open editor
//!   shows only for a while (`editor::live`). No thread runs otherwise.
//! - **End.** The window losing the keyboard, the editor opening or the mapping going off
//!   lifts every finger where it is and ends every play (`State::drop_key_fingers`).
//!
//! Every finger has a touch point id of its own, below the joystick's and mouse-look's: a
//! play's by its trigger, the pinch's two. They are pointers of the window's one gesture
//! with the other mapped fingers and real touches.

use std::{
    collections::VecDeque,
    os::fd::OwnedFd,
    sync::{
        Arc,
        atomic::{AtomicU64, Ordering},
    },
    thread,
    time::Duration,
};

use settings::keymap::{
    Trigger,
    gesture::{Step, Wheel},
    key_label,
};

use super::{LOOK_ID, pinch, play::Play};
use crate::display::{Event, State, TouchKind, WindowId, input::monotonic_ms, reader};

/// The pinch's fingers have [`PINCH_ID`] and the id below it; a play's has [`PLAY_ID`] less
/// its trigger's code.
const PINCH_ID: i32 = LOOK_ID - 1;
const PLAY_ID: i32 = LOOK_ID - 0x100_0000;

/// How often the playing fingers move.
const TICK: Duration = Duration::from_millis(8);
/// The main thread wakes for other things too: the fingers move no sooner than this after
/// they last did (ms), as no screen reports a finger twice in a frame.
pub(super) const MIN_GAP_MS: u64 = 4;

/// A finger playing a swipe or a macro.
struct Playing {
    /// Its trigger.
    key: i32,
    window: WindowId,
    play: Play,
}

/// Wakes the main thread every [`TICK`] while it is on.
struct Ticker {
    wake: Arc<OwnedFd>,
    /// The number of the thread that may run: a thread of an earlier number ends.
    run: Arc<AtomicU64>,
    on: bool,
}

impl Ticker {
    fn start(&mut self) {
        if self.on {
            return;
        }
        let me = self.run.fetch_add(1, Ordering::Relaxed) + 1;
        let (run, wake) = (self.run.clone(), self.wake.clone());
        let ticking = move || {
            while run.load(Ordering::Relaxed) == me {
                thread::sleep(TICK);
                reader::signal(&wake);
            }
        };
        match thread::Builder::new()
            .name("droiduin-gestures".into())
            .spawn(ticking)
        {
            Ok(_) => self.on = true,
            Err(e) => eprintln!("E/droiduin: key mapping gestures: no clock thread: {e}"),
        }
    }

    fn stop(&mut self) {
        if self.on {
            self.on = false;
            self.run.fetch_add(1, Ordering::Relaxed);
        }
    }
}

/// The gestures' fingers.
pub(super) struct Gestures {
    plays: Vec<Playing>,
    /// The swipes' and macros' triggers that are down: a press of one is a repeat.
    held: Vec<i32>,
    pinch: pinch::PinchFingers,
    /// The toplevel the pinch's fingers touch while they are down.
    pinch_window: WindowId,
    /// When the fingers last moved by the clock.
    played_ms: u64,
    ticker: Ticker,
}

impl Gestures {
    pub(super) fn new(wake: Arc<OwnedFd>) -> Gestures {
        Gestures {
            plays: Vec::new(),
            held: Vec::new(),
            pinch: pinch::PinchFingers::default(),
            pinch_window: 0,
            played_ms: 0,
            ticker: Ticker {
                wake,
                run: Arc::new(AtomicU64::new(0)),
                on: false,
            },
        }
    }

    /// Runs the clock, for a joystick's finger's held first move (`stick`) or a controller
    /// stick turning the look (`padlook`): it stops once nothing plays, waits or turns.
    pub(super) fn tick(&mut self) {
        self.ticker.start();
    }

    /// Window `id` is going away: nothing is left to lift its fingers from.
    pub(super) fn forget(&mut self, id: WindowId) {
        self.plays.retain(|p| p.window != id);
        if self.pinch_window == id {
            self.pinch = pinch::PinchFingers::default();
        }
    }
}

/// Queues touch point `id` of `window`.
fn touch(
    events: &mut VecDeque<Event>,
    window: WindowId,
    id: i32,
    kind: TouchKind,
    (x, y): (f32, f32),
    time_ms: u64,
) {
    events.push_back(Event::Touch {
        window,
        id,
        x,
        y,
        kind,
        time_ms,
    });
}

/// Where the pinch's fingers send their touch points: the finger (0 or 1), then the point.
type PinchSink<'a> = &'a mut dyn FnMut(usize, TouchKind, (f32, f32));

impl State {
    /// The pinch as it is in toplevel `window` now, when the layout has one.
    fn pinch_area(&self, window: WindowId) -> Option<pinch::Area> {
        let pinch = crate::live_settings::key_mapping_with(|l| l.pinch).flatten()?;
        let size = self.key_px(window);
        let (center, radius) = pinch.place(size);
        Some(pinch::Area {
            center,
            radius,
            size,
        })
    }

    /// Has `act` move the pinch's fingers: it gets them, the time, and where their touch
    /// points go. The clock runs while they are down.
    fn pinch_fingers(&mut self, act: impl FnOnce(&mut pinch::PinchFingers, u64, PinchSink)) {
        let now = monotonic_ms();
        let State { keys, events, .. } = self;
        let g = &mut keys.gestures;
        let window = g.pinch_window;
        act(&mut g.pinch, now, &mut |i, kind, at| {
            touch(events, window, PINCH_ID - i as i32, kind, at, now)
        });
        if g.pinch.is_down() {
            g.ticker.start();
        }
    }

    /// The pinch's area for a key or the wheel that moves its fingers from toplevel `root`:
    /// in the toplevel they touch already, when they are down.
    fn pinch_from(&mut self, root: WindowId) -> Option<pinch::Area> {
        let g = &mut self.keys.gestures;
        if !g.pinch.is_down() {
            g.pinch_window = root;
        }
        self.pinch_area(self.keys.gestures.pinch_window)
    }

    /// Trigger `key` went down for toplevel `root` and is bound to `trigger`: starts the
    /// gesture when it is one. False: it is none.
    pub(super) fn gesture(&mut self, root: WindowId, key: i32, trigger: Trigger) -> bool {
        let held = &mut self.keys.gestures.held;
        if matches!(trigger, Trigger::Swipe(_) | Trigger::Macro(_)) {
            if held.contains(&key) {
                return true;
            }
            held.push(key);
        }
        match trigger {
            Trigger::Swipe(s) => {
                let step = Step::Swipe {
                    from: s.from,
                    to: s.to,
                    ms: s.ms,
                };
                self.start_play(root, key, &[step]);
            }
            Trigger::Macro(i) => {
                let steps = crate::live_settings::key_mapping_with(|l| {
                    l.macros.get(i).map(|m| m.steps.clone())
                });
                if let Some(steps) = steps.flatten() {
                    self.start_play(root, key, &steps);
                }
            }
            Trigger::Pinch(dir) => {
                if let Some(area) = self.pinch_from(root) {
                    self.pinch_fingers(|p, now, mut emit| p.press(key, dir, now, &area, &mut emit));
                }
            }
            Trigger::Tap(..) | Trigger::Stick(..) | Trigger::Look => return false,
        }
        true
    }

    /// Starts a finger playing `steps` on toplevel `window` for trigger `key`, unless the
    /// trigger's finger still plays.
    fn start_play(&mut self, window: WindowId, key: i32, steps: &[Step]) {
        let verbose = crate::run::verbose();
        if self.keys.gestures.plays.iter().any(|p| p.key == key) {
            if verbose {
                eprintln!(
                    "I/droiduin: window {window}: {} still plays: ignored",
                    key_label(key)
                );
            }
            return;
        }
        let play = Play::new(steps, self.key_px(window), monotonic_ms());
        self.keys.gestures.plays.push(Playing { key, window, play });
        self.keys.gestures.ticker.start();
        if verbose {
            eprintln!(
                "I/droiduin: window {window}: {} plays {} step(s)",
                key_label(key),
                steps.len()
            );
        }
        // Its first touch point now, not a tick later.
        self.keys.gestures.played_ms = 0;
        self.play_gestures();
    }

    /// Trigger `key` went up: the pinch's fingers lift when it held them.
    pub(super) fn gesture_key_up(&mut self, key: i32) {
        self.keys.gestures.held.retain(|k| *k != key);
        self.pinch_fingers(|p, _, mut emit| p.release(key, &mut emit));
    }

    /// The mouse wheel turned by `notches` (positive: away from the user) over window
    /// `window`, with Ctrl held or not: true when the layout's pinch takes it, which the
    /// app then never sees.
    pub(in crate::display) fn pinch_wheel(
        &mut self,
        window: WindowId,
        notches: f32,
        ctrl: bool,
    ) -> bool {
        let root = self.root_of(window);
        if !self.takes_keys(root) || self.keys.editor.is_some() {
            return false;
        }
        let wheel = crate::live_settings::key_mapping_with(|l| l.pinch.map(|p| p.wheel));
        let taken = match wheel.flatten() {
            Some(Wheel::Plain) => true,
            Some(Wheel::Ctrl) => ctrl,
            Some(Wheel::Off) | None => false,
        };
        if taken && let Some(area) = self.pinch_from(root) {
            self.pinch_fingers(|p, now, mut emit| p.wheel(notches, now, &area, &mut emit));
        }
        taken
    }

    /// Moves the playing fingers to where they are now, the joysticks' fingers whose first
    /// move waits and the look's finger a controller stick turns, lets the open editor drop
    /// what it showed for a while, and stops the clock when none is left. The main thread calls it whenever it wakes.
    pub(in crate::display) fn play_gestures(&mut self) {
        let waits = self.move_waiting_sticks() | self.turn_pad_look() | self.tick_editor();
        let g = &mut self.keys.gestures;
        if g.plays.is_empty() && !g.pinch.is_down() {
            if !waits {
                g.ticker.stop();
            }
            return;
        }
        let now = monotonic_ms();
        if now.saturating_sub(g.played_ms) < MIN_GAP_MS {
            return;
        }
        let area = self.pinch_area(self.keys.gestures.pinch_window);
        let State { keys, events, .. } = self;
        keys.gestures.played_ms = now;
        keys.gestures.plays.retain_mut(|p| {
            let (window, id) = (p.window, PLAY_ID - p.key);
            p.play.advance(now, &mut |kind, at, time_ms| {
                touch(events, window, id, kind, at, time_ms)
            })
        });
        self.pinch_fingers(|p, now, mut emit| match area {
            Some(area) => {
                p.tick(now, &area, &mut emit);
            }
            // The layout lost its pinch under the fingers.
            None => p.lift(&mut emit),
        });
        let g = &mut self.keys.gestures;
        if g.plays.is_empty() && !g.pinch.is_down() && !waits {
            g.ticker.stop();
        }
    }

    /// Ends every gesture: its fingers lift where they are.
    pub(super) fn drop_gestures(&mut self) {
        let now = monotonic_ms();
        let State { keys, events, .. } = self;
        for mut p in keys.gestures.plays.drain(..) {
            let (window, id) = (p.window, PLAY_ID - p.key);
            p.play.stop(now, &mut |kind, at, time_ms| {
                touch(events, window, id, kind, at, time_ms)
            });
        }
        self.pinch_fingers(|p, _, mut emit| p.lift(&mut emit));
        self.keys.gestures.held.clear();
        self.keys.gestures.ticker.stop();
    }
}
