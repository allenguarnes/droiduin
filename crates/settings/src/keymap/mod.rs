//! Key mapping: an app's layout of keys bound to points of its window, for games made for
//! touchscreens. Pressing a bound key touches its point (the runtime makes the touch).
//!
//! A [`KeyLayout`] is the content area's aspect ratio it was made at and what is bound on
//! it, every position a fraction (0..1) of the content area:
//!
//! - [`KeyTap`]s: a trigger and a point. A trigger is an Android key code (a keyboard key or
//!   a game controller's button) or a mouse button ([`MOUSE_LEFT`]..., which only tap while
//!   mouse-look has the pointer).
//! - A [`Joystick`]: an on-screen stick (its center and radius, the radius a fraction of the
//!   content's shorter side) a finger drags, driven by four keys and/or a game controller's
//!   stick or D-pad hat.
//! - A [`MouseLook`]: an anchor a finger drags from as the mouse moves, while the toggle key
//!   has turned it on, never farther than its reach (a fraction of the shorter side).
//!
//! - Gestures (`gesture`): [`Swipe`]s, a [`Pinch`] and [`Macro`]s, fingers that move by
//!   themselves once their trigger is pressed.
//!
//! A trigger does one thing. While the app's key mapping is on, its window is locked to the
//! layout's ratio, so the fractions stay where the user put them.
//!
//! In the permissions file a layout is one readable value: the ratio, then each element.
//! A tap is `KEY@x,y`, keys by their `KeyEvent.KEYCODE_*` name without the prefix (`#` and
//! the number for a code without a name here). The joystick is
//! `STICK:up,left,down,right[,PAD_LEFT|PAD_RIGHT|PAD_HAT]@x,y,radius` (`-` for a direction
//! without a key; the keys may be left out when a controller stick drives it), and
//! mouse-look is `LOOK:toggle,sensitivity@x,y,reach`; the gestures are `SWIPE:`, `PINCH:`
//! and `MACRO:` (`gesture`):
//!
//! ```toml
//! key_layout = "9:16 A@0.25,0.8 SPACE@0.5,0.9 BUTTON_A@0.8,0.75"
//! key_layout = "16:9 STICK:W,A,S,D,PAD_LEFT@0.15,0.75,0.12 LOOK:GRAVE,1@0.7,0.5,0.25 MOUSE_LEFT@0.9,0.8"
//! key_layout = "16:9 SWIPE:SPACE@0.5,0.7,0.5,0.3,150 PINCH:EQUALS,MINUS,CTRL_WHEEL@0.5,0.5,0.3 MACRO:F@tap(0.2,0.8,50);wait(120);tap(0.8,0.8,50)"
//! ```
//!
//! Elements that don't parse are dropped, so a layout written by a later version still
//! loads here with what this one knows (a version before the gestures drops them).

pub mod gesture;
mod names;

use std::fmt::Write as _;

pub use gesture::{Macro, Pinch, Swipe};
pub use names::{
    MOUSE_BACK, MOUSE_FORWARD, MOUSE_LEFT, MOUSE_MIDDLE, MOUSE_RIGHT, key_label, mouse_trigger,
};
use names::{code, name};

/// One key bound to one point.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct KeyTap {
    /// The trigger: an Android key code (`KeyEvent.KEYCODE_*`) or a mouse button
    /// ([`MOUSE_LEFT`]...).
    pub key: i32,
    /// The point, fractions of the content area's width and height.
    pub x: f32,
    pub y: f32,
}

/// A game controller's stick that drives the joystick.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PadStick {
    Left,
    Right,
    /// The D-pad, when the controller reports it as a hat.
    Hat,
}

impl PadStick {
    fn name(self) -> &'static str {
        match self {
            PadStick::Left => "PAD_LEFT",
            PadStick::Right => "PAD_RIGHT",
            PadStick::Hat => "PAD_HAT",
        }
    }

    fn named(text: &str) -> Option<PadStick> {
        [PadStick::Left, PadStick::Right, PadStick::Hat]
            .into_iter()
            .find(|p| p.name() == text)
    }

    /// What a marker shows for it.
    pub fn label(self) -> &'static str {
        match self {
            PadStick::Left => "L stick",
            PadStick::Right => "R stick",
            PadStick::Hat => "D-pad",
        }
    }
}

/// The joystick's directions, the order of [`Joystick::keys`].
pub const UP: usize = 0;
pub const LEFT: usize = 1;
pub const DOWN: usize = 2;
pub const RIGHT: usize = 3;

/// An on-screen stick a finger drags from its center.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Joystick {
    /// The center, fractions of the content area's width and height.
    pub x: f32,
    pub y: f32,
    /// How far the finger goes, a fraction of the content area's shorter side.
    pub radius: f32,
    /// The keys for up, left, down and right; 0: none.
    pub keys: [i32; 4],
    /// The game controller stick that moves it too.
    pub pad: Option<PadStick>,
}

impl Joystick {
    pub const RADIUS: (f32, f32) = (0.02, 1.0);

    /// A joystick at (`x`, `y`) with the usual keys: W, A, S and D.
    pub fn new(x: f32, y: f32) -> Joystick {
        Joystick {
            x,
            y,
            radius: 0.12,
            keys: [51, 29, 47, 32],
            pad: None,
        }
    }

    /// The center and radius in a content area of `size`, in its units.
    pub fn place(&self, size: (f32, f32)) -> ((f32, f32), f32) {
        (
            (self.x * size.0, self.y * size.1),
            self.radius * size.0.min(size.1),
        )
    }

    fn fit(mut self) -> Joystick {
        self.x = self.x.clamp(0.0, 1.0);
        self.y = self.y.clamp(0.0, 1.0);
        self.radius = self.radius.clamp(Self::RADIUS.0, Self::RADIUS.1);
        self
    }
}

/// Mouse-look: while on, the mouse drags a finger from the anchor.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct MouseLook {
    /// The anchor, fractions of the content area's width and height.
    pub x: f32,
    pub y: f32,
    /// How far from the anchor the finger goes before it starts over there, a fraction of
    /// the content area's shorter side.
    pub reach: f32,
    /// The key that turns it on and off; 0: none.
    pub toggle: i32,
    /// Finger travel per mouse travel.
    pub sensitivity: f32,
}

impl MouseLook {
    pub const REACH: (f32, f32) = (0.05, 1.0);
    pub const SENSITIVITY: (f32, f32) = (0.1, 10.0);

    /// Mouse-look anchored at (`x`, `y`), toggled by the backquote key.
    pub fn new(x: f32, y: f32) -> MouseLook {
        MouseLook {
            x,
            y,
            reach: 0.25,
            toggle: 68,
            sensitivity: 1.0,
        }
    }

    /// The anchor and reach in a content area of `size`, in its units.
    pub fn place(&self, size: (f32, f32)) -> ((f32, f32), f32) {
        (
            (self.x * size.0, self.y * size.1),
            self.reach * size.0.min(size.1),
        )
    }

    fn fit(mut self) -> MouseLook {
        self.x = self.x.clamp(0.0, 1.0);
        self.y = self.y.clamp(0.0, 1.0);
        self.reach = self.reach.clamp(Self::REACH.0, Self::REACH.1);
        self.sensitivity = self
            .sensitivity
            .clamp(Self::SENSITIVITY.0, Self::SENSITIVITY.1);
        self
    }
}

/// What a trigger does in a layout ([`KeyLayout::trigger`]).
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Trigger {
    /// Touches this point (fractions of the content area).
    Tap(f32, f32),
    /// Pushes the joystick in this direction ([`UP`]...).
    Stick(usize),
    /// Turns mouse-look on or off.
    Look,
    /// Swipes a finger.
    Swipe(Swipe),
    /// Spreads the pinch's fingers or closes them ([`gesture::ZOOM_IN`]...).
    Pinch(usize),
    /// Plays this one of the layout's macros.
    Macro(usize),
}

/// An app's bound keys, and the content area's shape (width : height) they were placed at.
#[derive(Debug, Clone, PartialEq)]
pub struct KeyLayout {
    pub ratio: (u32, u32),
    pub taps: Vec<KeyTap>,
    pub stick: Option<Joystick>,
    pub look: Option<MouseLook>,
    pub swipes: Vec<Swipe>,
    pub pinch: Option<Pinch>,
    pub macros: Vec<Macro>,
}

/// The finite numbers of a comma-separated list, when it has exactly `N`.
fn numbers<const N: usize>(text: &str) -> Option<[f32; N]> {
    let mut out = [0.0; N];
    let mut parts = text.split(',');
    for v in &mut out {
        *v = parts.next()?.parse().ok().filter(|v: &f32| v.is_finite())?;
    }
    parts.next().is_none().then_some(out)
}

fn parse_stick(keys: &str, at: &str) -> Option<Joystick> {
    let [x, y, radius] = numbers(at)?;
    let mut stick = Joystick {
        x,
        y,
        radius,
        keys: [0; 4],
        pad: None,
    };
    let mut n = 0;
    for part in keys.split(',') {
        if let Some(pad) = PadStick::named(part) {
            stick.pad = Some(pad);
        } else {
            let key = if part == "-" { 0 } else { code(part)? };
            *stick.keys.get_mut(n)? = key;
            n += 1;
        }
    }
    (n == 4 || (n == 0 && stick.pad.is_some())).then_some(stick)
}

fn parse_look(keys: &str, at: &str) -> Option<MouseLook> {
    let [x, y, reach] = numbers(at)?;
    let (toggle, sensitivity) = keys.split_once(',')?;
    Some(MouseLook {
        x,
        y,
        reach,
        toggle: if toggle == "-" { 0 } else { code(toggle)? },
        sensitivity: sensitivity.parse().ok().filter(|v: &f32| v.is_finite())?,
    })
}

fn push_key(out: &mut String, key: i32) {
    match name(key) {
        Some(n) => out.push_str(n),
        None if key == 0 => out.push('-'),
        None => {
            let _ = write!(out, "#{key}");
        }
    }
}

impl KeyLayout {
    /// A layout of `ratio` with nothing bound.
    pub fn new(ratio: (u32, u32)) -> KeyLayout {
        KeyLayout {
            ratio,
            taps: Vec::new(),
            stick: None,
            look: None,
            swipes: Vec::new(),
            pinch: None,
            macros: Vec::new(),
        }
    }

    /// The layout `text` holds; `None` when its ratio is missing or malformed. Elements that
    /// don't parse are dropped, and a trigger bound twice keeps what it did last.
    pub fn parse(text: &str) -> Option<KeyLayout> {
        let mut tokens = text.split_whitespace();
        let (w, h) = tokens.next()?.split_once(':')?;
        let ratio = (w.parse().ok()?, h.parse().ok()?);
        if ratio.0 == 0 || ratio.1 == 0 {
            return None;
        }
        let mut layout = KeyLayout::new(ratio);
        for token in tokens {
            let Some((what, at)) = token.split_once('@') else {
                continue;
            };
            if let Some(keys) = what.strip_prefix("STICK:") {
                if let Some(stick) = parse_stick(keys, at) {
                    layout.set_stick(stick);
                }
            } else if let Some(keys) = what.strip_prefix("LOOK:") {
                if let Some(look) = parse_look(keys, at) {
                    layout.set_look(look);
                }
            } else if let Some(key) = what.strip_prefix("SWIPE:") {
                if let Some(swipe) = Swipe::parse(key, at) {
                    layout.add_swipe(swipe);
                }
            } else if let Some(keys) = what.strip_prefix("PINCH:") {
                if let Some(pinch) = Pinch::parse(keys, at) {
                    layout.set_pinch(pinch);
                }
            } else if let Some(key) = what.strip_prefix("MACRO:") {
                if let Some(m) = Macro::parse(key, at) {
                    layout.add_macro(m);
                }
            } else if let (Some(key), Some([x, y])) = (code(what), numbers(at)) {
                layout.bind(key, x, y);
            }
        }
        Some(layout)
    }

    /// The value [`Self::parse`] reads back.
    pub fn format(&self) -> String {
        let mut out = format!("{}:{}", self.ratio.0, self.ratio.1);
        for t in &self.taps {
            out.push(' ');
            push_key(&mut out, t.key);
            let _ = write!(out, "@{},{}", fraction(t.x), fraction(t.y));
        }
        if let Some(s) = &self.stick {
            out.push_str(" STICK:");
            let keys = s.keys != [0; 4] || s.pad.is_none();
            for (i, key) in s.keys.iter().enumerate().filter(|_| keys) {
                if i > 0 {
                    out.push(',');
                }
                push_key(&mut out, *key);
            }
            if let Some(pad) = s.pad {
                if keys {
                    out.push(',');
                }
                out.push_str(pad.name());
            }
            let _ = write!(
                out,
                "@{},{},{}",
                fraction(s.x),
                fraction(s.y),
                fraction(s.radius)
            );
        }
        if let Some(l) = &self.look {
            out.push_str(" LOOK:");
            push_key(&mut out, l.toggle);
            let _ = write!(
                out,
                ",{}@{},{},{}",
                fraction(l.sensitivity),
                fraction(l.x),
                fraction(l.y),
                fraction(l.reach)
            );
        }
        for s in &self.swipes {
            s.format(&mut out);
        }
        if let Some(p) = &self.pinch {
            p.format(&mut out);
        }
        for m in &self.macros {
            m.format(&mut out);
        }
        out
    }

    /// Whether nothing is bound.
    pub fn is_empty(&self) -> bool {
        self.count() == 0
    }

    /// How many controls it has: its taps, the joystick, mouse-look and the gestures.
    pub fn count(&self) -> usize {
        self.taps.len()
            + usize::from(self.stick.is_some())
            + usize::from(self.look.is_some())
            + self.swipes.len()
            + usize::from(self.pinch.is_some())
            + self.macros.len()
    }

    /// Binds `key` to the point (`x`, `y`), clamped into the content area; a key already
    /// bound to a point moves there, and one the joystick or mouse-look had leaves it.
    pub fn bind(&mut self, key: i32, x: f32, y: f32) {
        let tap = KeyTap {
            key,
            x: x.clamp(0.0, 1.0),
            y: y.clamp(0.0, 1.0),
        };
        match self.taps.iter_mut().find(|t| t.key == key) {
            Some(t) => *t = tap,
            None => {
                self.unbind(key);
                self.taps.push(tap);
            }
        }
    }

    /// Makes `stick` the layout's joystick, fitted into its ranges; its keys leave whatever
    /// else they did.
    pub fn set_stick(&mut self, stick: Joystick) {
        self.stick = None;
        for key in stick.keys {
            self.unbind(key);
        }
        self.stick = Some(stick.fit());
    }

    /// Makes `look` the layout's mouse-look, fitted into its ranges; its toggle key leaves
    /// whatever else it did.
    pub fn set_look(&mut self, look: MouseLook) {
        self.look = None;
        self.unbind(look.toggle);
        self.look = Some(look.fit());
    }

    /// Adds `swipe`, fitted into its ranges; its trigger leaves whatever else it did.
    pub fn add_swipe(&mut self, swipe: Swipe) {
        self.unbind(swipe.key);
        self.swipes.push(swipe.fit());
    }

    /// Makes `pinch` the layout's pinch, fitted into its ranges; its keys leave whatever
    /// else they did.
    pub fn set_pinch(&mut self, pinch: Pinch) {
        self.pinch = None;
        for key in pinch.keys {
            self.unbind(key);
        }
        self.pinch = Some(pinch.fit());
    }

    /// Adds macro `m`; its trigger leaves whatever else it did.
    pub fn add_macro(&mut self, m: Macro) {
        self.unbind(m.key);
        self.macros.push(m);
    }

    /// Takes `key` from whatever it does: its tap, swipe or macro goes; a joystick
    /// direction, mouse-look's toggle or a direction of the pinch is left without a key.
    pub fn unbind(&mut self, key: i32) {
        if key == 0 {
            return;
        }
        self.taps.retain(|t| t.key != key);
        self.swipes.retain(|s| s.key != key);
        self.macros.retain(|m| m.key != key);
        if let Some(p) = &mut self.pinch {
            for k in &mut p.keys {
                if *k == key {
                    *k = 0;
                }
            }
        }
        if let Some(s) = &mut self.stick {
            for k in &mut s.keys {
                if *k == key {
                    *k = 0;
                }
            }
        }
        if let Some(l) = self.look.as_mut().filter(|l| l.toggle == key) {
            l.toggle = 0;
        }
    }

    /// What `key` does.
    pub fn trigger(&self, key: i32) -> Option<Trigger> {
        if key == 0 {
            return None;
        }
        if let Some(t) = self.taps.iter().find(|t| t.key == key) {
            return Some(Trigger::Tap(t.x, t.y));
        }
        if let Some(dir) = self
            .stick
            .and_then(|s| s.keys.iter().position(|k| *k == key))
        {
            return Some(Trigger::Stick(dir));
        }
        if self.look.is_some_and(|l| l.toggle == key) {
            return Some(Trigger::Look);
        }
        if let Some(s) = self.swipes.iter().find(|s| s.key == key) {
            return Some(Trigger::Swipe(*s));
        }
        if let Some(dir) = self
            .pinch
            .and_then(|p| p.keys.iter().position(|k| *k == key))
        {
            return Some(Trigger::Pinch(dir));
        }
        self.macros
            .iter()
            .position(|m| m.key == key)
            .map(Trigger::Macro)
    }
}

/// A fraction with four decimals at most (a tenth of a px on a 1000 px side).
fn fraction(v: f32) -> String {
    let s = format!("{v:.4}");
    let s = s.trim_end_matches('0').trim_end_matches('.');
    s.to_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_layout_reads_back_as_written() {
        let text = "9:16 A@0.25,0.8 SPACE@0.5,0.9 BUTTON_A@0.8125,0.75 #300@1,0";
        let layout = KeyLayout::parse(text).unwrap();
        assert_eq!(layout.ratio, (9, 16));
        let keys: Vec<i32> = layout.taps.iter().map(|t| t.key).collect();
        assert_eq!(keys, [29, 62, 96, 300]);
        assert_eq!((layout.taps[2].x, layout.taps[2].y), (0.8125, 0.75));
        assert_eq!(layout.format(), text);
        assert_eq!(KeyLayout::parse("16:9").unwrap().format(), "16:9");
    }

    #[test]
    fn a_joystick_and_mouse_look_read_back_as_written() {
        let text = "16:9 MOUSE_LEFT@0.9,0.8 STICK:W,A,S,D,PAD_LEFT@0.15,0.75,0.12 \
                    LOOK:GRAVE,1.5@0.7,0.5,0.25";
        let layout = KeyLayout::parse(text).unwrap();
        assert_eq!(layout.taps[0].key, MOUSE_LEFT);
        let stick = layout.stick.unwrap();
        assert_eq!(stick.keys, [51, 29, 47, 32]);
        assert_eq!(stick.pad, Some(PadStick::Left));
        assert_eq!(Joystick { pad: None, ..stick }, Joystick::new(0.15, 0.75));
        let look = layout.look.unwrap();
        assert_eq!((look.toggle, look.sensitivity), (68, 1.5));
        let default = MouseLook {
            sensitivity: 1.0,
            ..look
        };
        assert_eq!(default, MouseLook::new(0.7, 0.5));
        assert_eq!(layout.format(), text);
        assert_eq!(layout.count(), 3);
        // A stick alone, directions without a key, no toggle key.
        for text in [
            "1:1 STICK:PAD_HAT@0.5,0.5,0.2",
            "1:1 STICK:DPAD_UP,-,DPAD_DOWN,-@0.5,0.5,0.2",
            "1:1 STICK:-,-,-,#300,PAD_RIGHT@0.5,0.5,0.2 LOOK:-,0.5@0,1,0.05",
        ] {
            assert_eq!(KeyLayout::parse(text).unwrap().format(), text);
        }
        // In a content area the radius and reach are of the shorter side.
        let stick = Joystick {
            radius: 0.125,
            ..Joystick::new(0.25, 0.75)
        };
        assert_eq!(stick.place((1600.0, 800.0)), ((400.0, 600.0), 100.0));
        let look = MouseLook::new(0.5, 0.25);
        assert_eq!(look.place((800.0, 1600.0)), ((400.0, 400.0), 200.0));
    }

    #[test]
    fn broken_joysticks_and_looks_are_dropped_or_fitted() {
        for text in [
            "1:1 STICK:W,A,S@0.5,0.5,0.2",
            "1:1 STICK:W,A,S,D,E@0.5,0.5,0.2",
            "1:1 STICK:W,A,S,NOPE@0.5,0.5,0.2",
            "1:1 STICK:@0.5,0.5,0.2",
            "1:1 STICK:W,A,S,D@0.5,0.5",
            "1:1 STICK:W,A,S,D@0.5,0.5,nan",
            "1:1 LOOK:GRAVE@0.5,0.5,0.2",
            "1:1 LOOK:GRAVE,fast@0.5,0.5,0.2",
            "1:1 LOOK:GRAVE,1@0.5,0.5",
            "1:1 TURBO:A@0.5,0.5",
        ] {
            assert_eq!(KeyLayout::parse(text).unwrap().format(), "1:1", "{text}");
        }
        let layout = KeyLayout::parse("1:1 STICK:W,A,S,D@2,-1,0 LOOK:GRAVE,99@0.5,0.5,7").unwrap();
        assert_eq!(
            layout.format(),
            "1:1 STICK:W,A,S,D@1,0,0.02 LOOK:GRAVE,10@0.5,0.5,1"
        );
    }

    #[test]
    fn a_trigger_does_one_thing() {
        let text = "1:1 W@0.1,0.1 E@0.2,0.2 STICK:W,A,S,D@0.5,0.5,0.2 LOOK:A,1@0.5,0.5,0.2";
        let mut layout = KeyLayout::parse(text).unwrap();
        // The joystick took W from its tap, and mouse-look took A from the joystick.
        assert_eq!(
            layout.format(),
            "1:1 E@0.2,0.2 STICK:W,-,S,D@0.5,0.5,0.2 LOOK:A,1@0.5,0.5,0.2"
        );
        assert_eq!(layout.trigger(33), Some(Trigger::Tap(0.2, 0.2)));
        assert_eq!(layout.trigger(51), Some(Trigger::Stick(UP)));
        assert_eq!(layout.trigger(32), Some(Trigger::Stick(RIGHT)));
        assert_eq!(layout.trigger(29), Some(Trigger::Look));
        assert_eq!(layout.trigger(30), None);
        assert_eq!(layout.trigger(0), None);
        // A tap takes a key back.
        layout.bind(29, 0.3, 0.3);
        layout.bind(47, 0.4, 0.4);
        assert_eq!(
            layout.format(),
            "1:1 E@0.2,0.2 A@0.3,0.3 S@0.4,0.4 STICK:W,-,-,D@0.5,0.5,0.2 LOOK:-,1@0.5,0.5,0.2"
        );
    }

    #[test]
    fn a_broken_layout_keeps_what_parses() {
        // No ratio: no layout.
        assert_eq!(KeyLayout::parse(""), None);
        assert_eq!(KeyLayout::parse("A@0.5,0.5"), None);
        assert_eq!(KeyLayout::parse("0:16 A@0.5,0.5"), None);
        // Unknown names and broken points are dropped; points are clamped into the area.
        let layout = KeyLayout::parse("3:4 NOPE@0.1,0.1 A@x,0.5 B@0.5 C@1.5,-2 D@nan,0").unwrap();
        assert_eq!(layout.format(), "3:4 C@1,0");
    }

    #[test]
    fn a_key_has_one_point() {
        let mut layout = KeyLayout::parse("9:16 A@0.1,0.1 B@0.2,0.2 A@0.3,0.3").unwrap();
        assert_eq!(layout.format(), "9:16 A@0.3,0.3 B@0.2,0.2");
        layout.bind(30, 0.75, 0.5);
        assert_eq!(layout.format(), "9:16 A@0.3,0.3 B@0.75,0.5");
    }
}
