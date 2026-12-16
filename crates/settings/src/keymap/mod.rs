//! Key mapping: an app's layout of keys bound to points of its window, for games made for
//! touchscreens. Pressing a bound key touches its point (the runtime makes the touch).
//!
//! A [`KeyLayout`] is the content area's aspect ratio it was made at and what is bound on
//! it, every position a fraction (0..1) of the content area:
//!
//! - [`KeyTap`]s: a trigger and a point. A trigger is an Android key code (a keyboard key or
//!   a game controller's button) or a mouse button ([`MOUSE_LEFT`]..., which only tap while
//!   mouse-look has the pointer).
//! - [`Joystick`]s, [`Joystick::MAX`] at most: an on-screen stick (its center and radius, the
//!   radius a fraction of the content's shorter side) a finger drags, driven by four keys
//!   and/or a game controller's stick or D-pad hat. Each has a finger of its own, so a game
//!   with a stick to move and one to aim gets both.
//! - A [`MouseLook`], for games that turn the camera by dragging: an anchor a finger drags
//!   from, never farther than its reach (a fraction of the shorter side). The mouse drags
//!   it while the toggle key has turned mouse-look on, and a game controller's stick drags
//!   it whenever it is pushed, faster the farther.
//! - Gestures (`gesture`): [`Swipe`]s, a [`Pinch`] and [`Macro`]s, fingers that move by
//!   themselves once their trigger is pressed.
//!
//! A trigger does one thing, and so does a controller's stick: it drives one joystick or
//! the look. A controller stick's axes can be inverted for a joystick, and either direction
//! of the look for the mouse and the stick alike. While the app's key mapping is on, its window is locked to the
//! layout's ratio, so the fractions stay where the user put them.
//!
//! In the permissions file a layout is one readable value: the ratio, then each element.
//! A tap is `KEY@x,y`, keys by their `KeyEvent.KEYCODE_*` name without the prefix (`#` and
//! the number for a code without a name here). The other elements:
//!
//! ```text
//! STICK:up,left,down,right[,PAD][,INVERT_X][,INVERT_Y]@x,y,radius
//! STICK:PAD[,INVERT_X][,INVERT_Y]@x,y,radius
//! LOOK:toggle,sensitivity[,PAD][,INVERT_X][,INVERT_Y]@x,y,reach
//! PAD = PAD_LEFT | PAD_RIGHT | PAD_HAT
//! ```
//!
//! - `STICK:` a joystick, once for each. `-` stands for a direction without a key, and the
//!   four keys may be left out when a controller stick drives it. `INVERT_X` and `INVERT_Y`
//!   turn the controller stick's axes around (the keys are bound where they should push).
//! - `LOOK:` the look, once. `-` stands for no toggle key (a look only a controller stick
//!   turns). `INVERT_X` and `INVERT_Y` turn the camera the other way, for the mouse and
//!   the stick.
//! - `SWIPE:`, `PINCH:` and `MACRO:` are the gestures (`gesture`).
//!
//! Every option is left out when it is off, so a layout without them reads and writes as
//! it did before they existed.
//!
//! ```toml
//! key_layout = "9:16 A@0.25,0.8 SPACE@0.5,0.9 BUTTON_A@0.8,0.75"
//! key_layout = "16:9 STICK:W,A,S,D,PAD_LEFT@0.15,0.75,0.12 LOOK:GRAVE,1@0.7,0.5,0.25 MOUSE_LEFT@0.9,0.8"
//! key_layout = "16:9 STICK:W,A,S,D,PAD_LEFT@0.15,0.75,0.12 STICK:PAD_HAT@0.5,0.8,0.1 LOOK:GRAVE,1.5,PAD_RIGHT,INVERT_Y@0.7,0.5,0.25"
//! key_layout = "16:9 SWIPE:SPACE@0.5,0.7,0.5,0.3,150 PINCH:EQUALS,MINUS,CTRL_WHEEL@0.5,0.5,0.3 MACRO:F@tap(0.2,0.8,50);wait(120);tap(0.8,0.8,50)"
//! ```
//!
//! Elements that don't parse are dropped, so a layout written by a later version still
//! loads here with what this one knows (a version before the gestures drops them, and one
//! before the options drops a joystick or a look that has one). Of the elements there is
//! one of, the last written counts; joysticks past [`Joystick::MAX`] are dropped.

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

/// A game controller's stick that drives a joystick or the look.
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

    /// Every stick, in the order the editor offers them.
    pub const ALL: [PadStick; 3] = [PadStick::Left, PadStick::Right, PadStick::Hat];

    fn named(text: &str) -> Option<PadStick> {
        PadStick::ALL.into_iter().find(|p| p.name() == text)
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
    /// Whether the controller stick's x and y axes are turned around.
    pub invert: (bool, bool),
}

/// The options a joystick and the look share, as a layout names them.
const INVERT_X: &str = "INVERT_X";
const INVERT_Y: &str = "INVERT_Y";

/// `by` with the axes `invert` names turned around.
fn inverted(by: (f32, f32), invert: (bool, bool)) -> (f32, f32) {
    (
        if invert.0 { -by.0 } else { by.0 },
        if invert.1 { -by.1 } else { by.1 },
    )
}

/// Takes option `part` of a joystick or the look: false when it is none.
fn option(part: &str, pad: &mut Option<PadStick>, invert: &mut (bool, bool)) -> bool {
    match (part, PadStick::named(part)) {
        (_, Some(p)) => *pad = Some(p),
        (INVERT_X, _) => invert.0 = true,
        (INVERT_Y, _) => invert.1 = true,
        _ => return false,
    }
    true
}

/// Writes the options that are on, each after a comma.
fn push_options(out: &mut String, pad: Option<PadStick>, invert: (bool, bool)) {
    let names = [
        pad.map(PadStick::name),
        invert.0.then_some(INVERT_X),
        invert.1.then_some(INVERT_Y),
    ];
    for name in names.into_iter().flatten() {
        out.push(',');
        out.push_str(name);
    }
}

impl Joystick {
    pub const RADIUS: (f32, f32) = (0.02, 1.0);
    /// How many joysticks a layout holds: one for each stick a controller has (its two
    /// sticks and its D-pad), which is also more than a touch game puts on screen.
    pub const MAX: usize = 3;

    /// A joystick at (`x`, `y`) with the usual keys: W, A, S and D.
    pub fn new(x: f32, y: f32) -> Joystick {
        Joystick {
            x,
            y,
            radius: 0.12,
            keys: [51, 29, 47, 32],
            pad: None,
            invert: (false, false),
        }
    }

    /// Where the controller stick at `push` (each axis -1..1) pushes this joystick.
    pub fn pushed(&self, push: (f32, f32)) -> (f32, f32) {
        inverted(push, self.invert)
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

/// The look: the mouse, while mouse-look is on, or a controller's stick drags a finger from
/// the anchor.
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
    /// Finger travel per mouse travel, and how fast a controller stick drags the finger.
    pub sensitivity: f32,
    /// The game controller stick that turns it too.
    pub pad: Option<PadStick>,
    /// Whether the finger goes the other way along x and y.
    pub invert: (bool, bool),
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
            pad: None,
            invert: (false, false),
        }
    }

    /// How far the finger goes for `by` of the mouse or of a controller stick.
    pub fn turn(&self, by: (f32, f32)) -> (f32, f32) {
        let (x, y) = inverted(by, self.invert);
        (x * self.sensitivity, y * self.sensitivity)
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
    /// Pushes this one of the layout's joysticks in this direction ([`UP`]...).
    Stick(usize, usize),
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
    /// The joysticks, [`Joystick::MAX`] at most.
    pub sticks: Vec<Joystick>,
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
        invert: (false, false),
    };
    let mut n = 0;
    for part in keys.split(',') {
        if !option(part, &mut stick.pad, &mut stick.invert) {
            let key = if part == "-" { 0 } else { code(part)? };
            *stick.keys.get_mut(n)? = key;
            n += 1;
        }
    }
    (n == 4 || (n == 0 && stick.pad.is_some())).then_some(stick)
}

fn parse_look(keys: &str, at: &str) -> Option<MouseLook> {
    let [x, y, reach] = numbers(at)?;
    let mut parts = keys.split(',');
    let (toggle, sensitivity) = (parts.next()?, parts.next()?);
    let mut look = MouseLook {
        x,
        y,
        reach,
        toggle: if toggle == "-" { 0 } else { code(toggle)? },
        sensitivity: sensitivity.parse().ok().filter(|v: &f32| v.is_finite())?,
        pad: None,
        invert: (false, false),
    };
    parts
        .all(|part| option(part, &mut look.pad, &mut look.invert))
        .then_some(look)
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
            sticks: Vec::new(),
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
                    layout.add_stick(stick);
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
        for s in &self.sticks {
            out.push_str(" STICK:");
            let mut options = String::new();
            push_options(&mut options, s.pad, s.invert);
            if s.keys != [0; 4] || s.pad.is_none() {
                for (i, key) in s.keys.iter().enumerate() {
                    if i > 0 {
                        out.push(',');
                    }
                    push_key(&mut out, *key);
                }
                out.push_str(&options);
            } else {
                // No keys: the options alone, without the comma before the first.
                out.push_str(&options[1..]);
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
            let _ = write!(out, ",{}", fraction(l.sensitivity));
            push_options(&mut out, l.pad, l.invert);
            let _ = write!(
                out,
                "@{},{},{}",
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

    /// How many controls it has: its taps, the joysticks, the look and the gestures.
    pub fn count(&self) -> usize {
        self.taps.len()
            + self.sticks.len()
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

    /// Adds joystick `stick`, fitted into its ranges, unless the layout is full of them
    /// ([`Joystick::MAX`]); its keys and its controller stick leave whatever else they did.
    pub fn add_stick(&mut self, stick: Joystick) {
        if self.sticks.len() == Joystick::MAX {
            return;
        }
        for key in stick.keys {
            self.unbind(key);
        }
        self.unpad(stick.pad);
        self.sticks.push(stick.fit());
    }

    /// Makes `look` the layout's look, fitted into its ranges; its toggle key and its
    /// controller stick leave whatever else they did.
    pub fn set_look(&mut self, look: MouseLook) {
        self.look = None;
        self.unbind(look.toggle);
        self.unpad(look.pad);
        self.look = Some(look.fit());
    }

    /// Takes controller stick `pad` from the joystick or the look it drives.
    fn unpad(&mut self, pad: Option<PadStick>) {
        if pad.is_none() {
            return;
        }
        let sticks = self.sticks.iter_mut().map(|s| &mut s.pad);
        for p in sticks.chain(self.look.iter_mut().map(|l| &mut l.pad)) {
            if *p == pad {
                *p = None;
            }
        }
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
        for k in self.sticks.iter_mut().flat_map(|s| &mut s.keys) {
            if *k == key {
                *k = 0;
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
        for (i, s) in self.sticks.iter().enumerate() {
            if let Some(dir) = s.keys.iter().position(|k| *k == key) {
                return Some(Trigger::Stick(i, dir));
            }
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
        let stick = layout.sticks[0];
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
            "1:1 LOOK:GRAVE,1,PAD_UP@0.5,0.5,0.2",
            "1:1 LOOK:GRAVE,1,INVERT@0.5,0.5,0.2",
            "1:1 STICK:INVERT_X@0.5,0.5,0.2",
            "1:1 STICK:W,A,S,D,INVERT_Z@0.5,0.5,0.2",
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
    fn several_joysticks_a_stick_for_the_look_and_inverted_axes_read_back() {
        let text = "16:9 STICK:W,A,S,D,PAD_LEFT@0.15,0.75,0.12 \
                    STICK:DPAD_UP,DPAD_LEFT,DPAD_DOWN,DPAD_RIGHT,INVERT_X,INVERT_Y@0.5,0.8,0.1 \
                    STICK:PAD_HAT,INVERT_Y@0.85,0.75,0.12 \
                    LOOK:GRAVE,1.5,PAD_RIGHT,INVERT_Y@0.7,0.4,0.25";
        let layout = KeyLayout::parse(text).unwrap();
        assert_eq!(layout.format(), text);
        assert_eq!(layout.count(), 4);
        let pads: Vec<_> = layout.sticks.iter().map(|s| (s.pad, s.invert)).collect();
        assert_eq!(
            pads,
            [
                (Some(PadStick::Left), (false, false)),
                (None, (true, true)),
                (Some(PadStick::Hat), (false, true))
            ]
        );
        let look = layout.look.unwrap();
        assert_eq!(
            (look.pad, look.invert),
            (Some(PadStick::Right), (false, true))
        );
        // Each joystick's keys are its own.
        assert_eq!(layout.trigger(51), Some(Trigger::Stick(0, UP)));
        assert_eq!(layout.trigger(22), Some(Trigger::Stick(1, RIGHT)));
        // Inverted axes turn a push around; the look's sensitivity scales it too.
        assert_eq!(layout.sticks[1].pushed((0.5, -1.0)), (-0.5, 1.0));
        assert_eq!(layout.sticks[2].pushed((0.5, -1.0)), (0.5, 1.0));
        assert_eq!(look.turn((2.0, -4.0)), (3.0, 6.0));
        // Every other spelling of the options, each alone.
        for text in [
            "1:1 STICK:W,A,S,D,INVERT_X@0.5,0.5,0.2",
            "1:1 STICK:PAD_RIGHT,INVERT_X,INVERT_Y@0.5,0.5,0.2",
            "1:1 LOOK:-,1,PAD_LEFT@0.5,0.5,0.2",
            "1:1 LOOK:GRAVE,1,INVERT_X@0.5,0.5,0.2",
            "1:1 LOOK:-,2,PAD_HAT,INVERT_X,INVERT_Y@0.5,0.5,0.2",
        ] {
            assert_eq!(KeyLayout::parse(text).unwrap().format(), text);
        }
        // The options in any order are written in the one order.
        let layout = KeyLayout::parse("1:1 STICK:INVERT_Y,W,A,PAD_LEFT,S,D@0.5,0.5,0.2").unwrap();
        assert_eq!(
            layout.format(),
            "1:1 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.5,0.5,0.2"
        );
    }

    #[test]
    fn a_controller_stick_drives_one_thing_and_joysticks_have_a_cap() {
        // The look took the right stick from the first joystick, and the third joystick the
        // left one from the second; W went to the joystick that asked last.
        let text = "1:1 STICK:W,A,S,D,PAD_RIGHT@0.2,0.5,0.1 STICK:PAD_LEFT@0.4,0.5,0.1 \
                    LOOK:-,1,PAD_RIGHT@0.5,0.2,0.2 STICK:W,-,-,-,PAD_LEFT@0.6,0.5,0.1";
        let mut layout = KeyLayout::parse(text).unwrap();
        assert_eq!(
            layout.format(),
            "1:1 STICK:-,A,S,D@0.2,0.5,0.1 STICK:-,-,-,-@0.4,0.5,0.1 \
             STICK:W,-,-,-,PAD_LEFT@0.6,0.5,0.1 LOOK:-,1,PAD_RIGHT@0.5,0.2,0.2"
        );
        // Full: a fourth is not added, and takes nothing from the others.
        layout.add_stick(Joystick {
            pad: Some(PadStick::Left),
            ..Joystick::new(0.8, 0.5)
        });
        assert_eq!(layout.sticks.len(), Joystick::MAX);
        assert_eq!(layout.sticks[2].pad, Some(PadStick::Left));
        assert_eq!(layout.trigger(29), Some(Trigger::Stick(0, LEFT)));
        // A second look replaces the first.
        let layout = KeyLayout::parse("1:1 LOOK:A,1@0.5,0.2,0.2 LOOK:B,2@0.5,0.5,0.2").unwrap();
        assert_eq!(layout.format(), "1:1 LOOK:B,2@0.5,0.5,0.2");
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
        assert_eq!(layout.trigger(51), Some(Trigger::Stick(0, UP)));
        assert_eq!(layout.trigger(32), Some(Trigger::Stick(0, RIGHT)));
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
