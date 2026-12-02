//! A layout's gestures: fingers that move by themselves once their trigger is pressed.
//!
//! - A [`Swipe`]: one finger from a point to another over a time, for a jump or a slide.
//! - A [`Pinch`]: two fingers spreading or closing around a center, while one of its two
//!   keys is held or as the mouse wheel turns.
//! - A [`Macro`]: a short list of taps, swipes and waits one finger plays in order, once per
//!   press of its trigger. A macro only ever starts by its trigger: it has no timer, no
//!   repeat and no condition, and it is capped ([`Macro::MAX_STEPS`], [`Macro::MAX_MS`]).
//!
//! Positions are fractions (0..1) of the content area, times are ms. In a layout's text:
//!
//! ```text
//! SWIPE:SPACE@0.5,0.7,0.5,0.3,150
//! PINCH:EQUALS,MINUS,CTRL_WHEEL@0.5,0.5,0.3
//! MACRO:F@tap(0.2,0.8,50);wait(120);swipe(0.5,0.7,0.5,0.3,150)
//! ```
//!
//! A pinch names its key that spreads the fingers (zooms in), then the one that closes them
//! (`-` for none; both may be left out when the wheel drives it), then `WHEEL` or
//! `CTRL_WHEEL` when the mouse wheel does too.

use std::fmt::Write as _;

use super::{fraction, names::code, numbers, push_key};

fn unit(v: f32) -> f32 {
    v.clamp(0.0, 1.0)
}

/// A whole number of ms.
fn ms(text: &str) -> Option<u32> {
    text.parse().ok()
}

/// A trigger that swipes one finger.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Swipe {
    /// The trigger; 0: none yet (the editor's).
    pub key: i32,
    /// Where the finger goes down and where it lifts.
    pub from: (f32, f32),
    pub to: (f32, f32),
    /// How long it takes.
    pub ms: u32,
}

impl Swipe {
    pub const MS: (u32, u32) = (20, 5000);
    /// A quick flick, as a thumb's.
    pub const DEFAULT_MS: u32 = 150;

    pub(super) fn parse(key: &str, at: &str) -> Option<Swipe> {
        let (points, time) = at.rsplit_once(',')?;
        let [x1, y1, x2, y2] = numbers(points)?;
        Some(
            Swipe {
                key: code(key)?,
                from: (x1, y1),
                to: (x2, y2),
                ms: ms(time)?,
            }
            .fit(),
        )
    }

    pub(super) fn fit(mut self) -> Swipe {
        self.from = (unit(self.from.0), unit(self.from.1));
        self.to = (unit(self.to.0), unit(self.to.1));
        self.ms = self.ms.clamp(Self::MS.0, Self::MS.1);
        self
    }

    fn push_points(&self, out: &mut String) {
        let _ = write!(
            out,
            "{},{},{},{},{}",
            fraction(self.from.0),
            fraction(self.from.1),
            fraction(self.to.0),
            fraction(self.to.1),
            self.ms
        );
    }

    pub(super) fn format(&self, out: &mut String) {
        out.push_str(" SWIPE:");
        push_key(out, self.key);
        out.push('@');
        self.push_points(out);
    }
}

/// Whether the mouse wheel pinches.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Wheel {
    Off,
    /// With Ctrl held: the wheel alone stays the app's.
    Ctrl,
    /// Always: the app gets no wheel.
    Plain,
}

/// The pinch's directions, the order of [`Pinch::keys`].
pub const ZOOM_IN: usize = 0;
pub const ZOOM_OUT: usize = 1;

/// Two fingers that spread and close around a center.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Pinch {
    /// The center, fractions of the content area's width and height.
    pub x: f32,
    pub y: f32,
    /// How far from the center each finger goes, a fraction of the content area's shorter
    /// side.
    pub radius: f32,
    /// The keys that spread the fingers ([`ZOOM_IN`]) and close them ([`ZOOM_OUT`]); 0: none.
    pub keys: [i32; 2],
    pub wheel: Wheel,
}

impl Pinch {
    pub const RADIUS: (f32, f32) = (0.05, 1.0);

    /// A pinch around (`x`, `y`), by Ctrl and the mouse wheel.
    pub fn new(x: f32, y: f32) -> Pinch {
        Pinch {
            x,
            y,
            radius: 0.3,
            keys: [0; 2],
            wheel: Wheel::Ctrl,
        }
    }

    /// The center and radius in a content area of `size`, in its units.
    pub fn place(&self, size: (f32, f32)) -> ((f32, f32), f32) {
        (
            (self.x * size.0, self.y * size.1),
            self.radius * size.0.min(size.1),
        )
    }

    /// Whether anything drives it.
    pub fn is_bound(&self) -> bool {
        self.keys != [0; 2] || self.wheel != Wheel::Off
    }

    pub(super) fn parse(keys: &str, at: &str) -> Option<Pinch> {
        let [x, y, radius] = numbers(at)?;
        let mut pinch = Pinch {
            x,
            y,
            radius,
            keys: [0; 2],
            wheel: Wheel::Off,
        };
        let mut n = 0;
        for part in keys.split(',') {
            match part {
                "WHEEL" => pinch.wheel = Wheel::Plain,
                "CTRL_WHEEL" => pinch.wheel = Wheel::Ctrl,
                part => {
                    let key = if part == "-" { 0 } else { code(part)? };
                    *pinch.keys.get_mut(n)? = key;
                    n += 1;
                }
            }
        }
        (n == 2 || (n == 0 && pinch.wheel != Wheel::Off)).then_some(pinch.fit())
    }

    pub(super) fn fit(mut self) -> Pinch {
        self.x = unit(self.x);
        self.y = unit(self.y);
        self.radius = self.radius.clamp(Self::RADIUS.0, Self::RADIUS.1);
        if self.keys[ZOOM_IN] == self.keys[ZOOM_OUT] {
            self.keys[ZOOM_IN] = 0;
        }
        self
    }

    pub(super) fn format(&self, out: &mut String) {
        out.push_str(" PINCH:");
        let keys = self.keys != [0; 2] || self.wheel == Wheel::Off;
        if keys {
            push_key(out, self.keys[ZOOM_IN]);
            out.push(',');
            push_key(out, self.keys[ZOOM_OUT]);
        }
        let wheel = match self.wheel {
            Wheel::Off => "",
            Wheel::Ctrl => "CTRL_WHEEL",
            Wheel::Plain => "WHEEL",
        };
        if keys && !wheel.is_empty() {
            out.push(',');
        }
        out.push_str(wheel);
        let _ = write!(
            out,
            "@{},{},{}",
            fraction(self.x),
            fraction(self.y),
            fraction(self.radius)
        );
    }
}

/// One step of a macro.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Step {
    /// The finger goes down at the point and lifts after `ms`.
    Tap { x: f32, y: f32, ms: u32 },
    /// The finger swipes from a point to another over `ms`.
    Swipe {
        from: (f32, f32),
        to: (f32, f32),
        ms: u32,
    },
    /// Nothing for this long.
    Wait(u32),
}

impl Step {
    /// How long the step takes.
    pub fn ms(&self) -> u32 {
        match *self {
            Step::Tap { ms, .. } | Step::Swipe { ms, .. } | Step::Wait(ms) => ms,
        }
    }

    /// Where the step's finger goes down; a wait has no finger.
    pub fn start(&self) -> Option<(f32, f32)> {
        match *self {
            Step::Tap { x, y, .. } => Some((x, y)),
            Step::Swipe { from, .. } => Some(from),
            Step::Wait(_) => None,
        }
    }

    fn parse(text: &str) -> Option<Step> {
        let (what, rest) = text.split_once('(')?;
        let args = rest.strip_suffix(')')?;
        Some(match what {
            "wait" => Step::Wait(ms(args)?),
            "tap" => {
                let (point, time) = args.rsplit_once(',')?;
                let [x, y] = numbers(point)?;
                Step::Tap {
                    x: unit(x),
                    y: unit(y),
                    ms: ms(time)?,
                }
            }
            "swipe" => {
                let (points, time) = args.rsplit_once(',')?;
                let [x1, y1, x2, y2] = numbers(points)?;
                Step::Swipe {
                    from: (unit(x1), unit(y1)),
                    to: (unit(x2), unit(y2)),
                    ms: ms(time)?,
                }
            }
            _ => return None,
        })
    }

    fn format(&self, out: &mut String) {
        let _ = match *self {
            Step::Wait(ms) => write!(out, "wait({ms})"),
            Step::Tap { x, y, ms } => write!(out, "tap({},{},{ms})", fraction(x), fraction(y)),
            Step::Swipe { from, to, ms } => write!(
                out,
                "swipe({},{},{},{},{ms})",
                fraction(from.0),
                fraction(from.1),
                fraction(to.0),
                fraction(to.1)
            ),
        };
    }
}

/// A trigger that plays steps in order, once per press.
#[derive(Debug, Clone, PartialEq)]
pub struct Macro {
    /// The trigger; 0: none yet (the editor's).
    pub key: i32,
    pub steps: Vec<Step>,
}

impl Macro {
    /// The most steps a macro has, and the longest it runs.
    pub const MAX_STEPS: usize = 32;
    pub const MAX_MS: u32 = 10_000;

    /// How long it runs.
    pub fn ms(&self) -> u32 {
        self.steps.iter().map(Step::ms).sum()
    }

    /// Whether `step` still fits under the caps.
    pub fn has_room(&self, step: &Step) -> bool {
        self.steps.len() < Self::MAX_STEPS && self.ms().saturating_add(step.ms()) <= Self::MAX_MS
    }

    /// Adds `step` when it fits: whether it did.
    pub fn push(&mut self, step: Step) -> bool {
        let fits = self.has_room(&step);
        if fits {
            self.steps.push(step);
        }
        fits
    }

    /// The macro `steps` names for trigger `key`: `None` when a step doesn't parse or it
    /// has none. Steps past the caps are left out, as are waits at its end.
    pub(super) fn parse(key: &str, steps: &str) -> Option<Macro> {
        let mut out = Macro {
            key: code(key)?,
            steps: Vec::new(),
        };
        for text in steps.split(';') {
            if !out.push(Step::parse(text)?) {
                break;
            }
        }
        while let Some(Step::Wait(_)) = out.steps.last() {
            out.steps.pop();
        }
        (!out.steps.is_empty()).then_some(out)
    }

    pub(super) fn format(&self, out: &mut String) {
        out.push_str(" MACRO:");
        push_key(out, self.key);
        out.push('@');
        for (i, step) in self.steps.iter().enumerate() {
            if i > 0 {
                out.push(';');
            }
            step.format(out);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::super::{KeyLayout, Trigger};
    use super::*;

    #[test]
    fn gestures_read_back_as_written() {
        let text = "16:9 A@0.25,0.8 SWIPE:SPACE@0.5,0.7,0.5,0.3,150 SWIPE:MOUSE_RIGHT@0.1,0.5,0.9,0.5,400 \
                    PINCH:EQUALS,MINUS,CTRL_WHEEL@0.5,0.5,0.3 \
                    MACRO:F@tap(0.2,0.8,50);wait(120);swipe(0.5,0.7,0.5,0.3,150) \
                    MACRO:BUTTON_X@tap(0.9,0.1,30)";
        let layout = KeyLayout::parse(text).unwrap();
        assert_eq!(layout.swipes.len(), 2);
        assert_eq!(
            layout.swipes[0],
            Swipe {
                key: 62,
                from: (0.5, 0.7),
                to: (0.5, 0.3),
                ms: 150
            }
        );
        let pinch = layout.pinch.unwrap();
        assert_eq!((pinch.keys, pinch.wheel), ([70, 69], Wheel::Ctrl));
        assert_eq!(layout.macros[0].steps.len(), 3);
        assert_eq!(layout.macros[0].ms(), 320);
        assert_eq!(layout.format(), text);
        assert_eq!(layout.count(), 6);
        // The trigger of each.
        assert_eq!(layout.trigger(62), Some(Trigger::Swipe(layout.swipes[0])));
        assert_eq!(layout.trigger(70), Some(Trigger::Pinch(ZOOM_IN)));
        assert_eq!(layout.trigger(69), Some(Trigger::Pinch(ZOOM_OUT)));
        assert_eq!(layout.trigger(34), Some(Trigger::Macro(0)));
        assert_eq!(layout.trigger(99), Some(Trigger::Macro(1)));
        // A pinch by the wheel alone, by keys alone, by one key.
        for text in [
            "1:1 PINCH:WHEEL@0.5,0.5,0.25",
            "1:1 PINCH:CTRL_WHEEL@0.5,0.5,0.25",
            "1:1 PINCH:Z,X@0.5,0.5,0.25",
            "1:1 PINCH:-,X,WHEEL@0.5,0.5,0.25",
        ] {
            assert_eq!(KeyLayout::parse(text).unwrap().format(), text);
        }
        assert_eq!(
            Pinch {
                radius: 0.25,
                ..Pinch::new(0.5, 0.25)
            }
            .place((800.0, 400.0)),
            ((400.0, 100.0), 100.0)
        );
    }

    #[test]
    fn broken_gestures_are_dropped_or_fitted() {
        for text in [
            "1:1 SWIPE:A@0.5,0.5,0.5,150",
            "1:1 SWIPE:A@0.5,0.5,0.5,0.5,fast",
            "1:1 SWIPE:NOPE@0.5,0.5,0.5,0.5,150",
            "1:1 SWIPE:-@0.5,0.5,0.5,0.5,150",
            "1:1 PINCH:A@0.5,0.5,0.3",
            "1:1 PINCH:A,B,C@0.5,0.5,0.3",
            "1:1 PINCH:@0.5,0.5,0.3",
            "1:1 PINCH:WHEEL@0.5,0.5",
            "1:1 MACRO:A@",
            "1:1 MACRO:A@wait(100)",
            "1:1 MACRO:A@tap(0.5,0.5)",
            "1:1 MACRO:A@tap(0.5,0.5,50);hold(3)",
            "1:1 MACRO:A@tap(0.5,0.5,50",
            "1:1 MACRO:NOPE@tap(0.5,0.5,50)",
            "1:1 REPEAT:A@tap(0.5,0.5,50)",
        ] {
            assert_eq!(KeyLayout::parse(text).unwrap().format(), "1:1", "{text}");
        }
        let layout = KeyLayout::parse(
            "1:1 SWIPE:A@2,-1,0.5,0.5,1 PINCH:B,B,WHEEL@0.5,7,0 MACRO:C@tap(3,0.5,50);wait(20)",
        )
        .unwrap();
        assert_eq!(
            layout.format(),
            "1:1 SWIPE:A@1,0,0.5,0.5,20 PINCH:-,B,WHEEL@0.5,1,0.05 MACRO:C@tap(1,0.5,50)"
        );
    }

    #[test]
    fn a_macro_is_capped() {
        // 40 taps: the first 32 stay.
        let steps = vec!["tap(0.5,0.5,10)"; 40].join(";");
        let layout = KeyLayout::parse(&format!("1:1 MACRO:A@{steps}")).unwrap();
        assert_eq!(layout.macros[0].steps.len(), Macro::MAX_STEPS);
        // Ten seconds: the step that would pass them and those after it are left out, and
        // the wait that then ends it.
        let layout = KeyLayout::parse(
            "1:1 MACRO:A@tap(0.5,0.5,50);wait(9000);swipe(0,0,1,1,951);tap(0.1,0.1,10)",
        )
        .unwrap();
        assert_eq!(layout.format(), "1:1 MACRO:A@tap(0.5,0.5,50)");
        let mut m = Macro {
            key: 29,
            steps: vec![Step::Wait(9990)],
        };
        assert!(m.push(Step::Tap {
            x: 0.5,
            y: 0.5,
            ms: 10
        }));
        assert!(!m.push(Step::Wait(1)));
        assert_eq!(m.ms(), Macro::MAX_MS);
    }

    #[test]
    fn a_trigger_does_one_gesture() {
        let mut layout = KeyLayout::parse(
            "1:1 A@0.1,0.1 SWIPE:A@0,0,1,1,100 SWIPE:B@0,0,1,1,100 PINCH:B,C@0.5,0.5,0.3 \
             MACRO:C@tap(0.5,0.5,50) MACRO:D@tap(0.5,0.5,50)",
        )
        .unwrap();
        // Each took its trigger from what had it before.
        assert_eq!(
            layout.format(),
            "1:1 SWIPE:A@0,0,1,1,100 PINCH:B,-@0.5,0.5,0.3 MACRO:C@tap(0.5,0.5,50) \
             MACRO:D@tap(0.5,0.5,50)"
        );
        // A tap takes a macro's trigger: the macro goes with it.
        layout.bind(31, 0.2, 0.2);
        layout.bind(30, 0.3, 0.3);
        assert_eq!(
            layout.format(),
            "1:1 C@0.2,0.2 B@0.3,0.3 SWIPE:A@0,0,1,1,100 PINCH:-,-@0.5,0.5,0.3 \
             MACRO:D@tap(0.5,0.5,50)"
        );
    }
}
