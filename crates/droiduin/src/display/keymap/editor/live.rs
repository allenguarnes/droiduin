//! What the user's input does right now, for the editor to show on its controls, so the
//! overlay doubles as a tester: the keys, controller buttons and mouse buttons held, where
//! the controller's sticks are, where mouse-look's finger is while it is tried out, and the
//! last input nothing is bound to. Nothing of it reaches the app.
//!
//! - A held trigger lights what it is bound to: a marker, a swipe, a macro, a direction of
//!   a joystick or of the pinch, the look's toggle.
//! - A joystick's knob goes where its keys or its controller stick push it, by the rule
//!   its finger follows while playing (`stick::pushed`: keys before the stick, the stick's
//!   dead zone, its inverted axes).
//! - The look shows how far its controller stick is pushed and where. With nothing
//!   selected, its toggle key turns mouse look on over the editor (`looking`), until that
//!   key again: the mouse then moves a dot as it would the finger, and its buttons light
//!   what they are bound to.
//! - A key or button nothing is bound to, or a pushed stick that drives nothing, is named
//!   in the editor's help while it is held and for [`NOTE_MS`] after.
//!
//! The editor is drawn again only when what it shows changed: a stick's noise inside its
//! dead zone changes nothing.

use settings::{
    Joystick, MouseLook, PadStick,
    keymap::{MOUSE_LEFT, key_label},
};

use super::{Editor, KEYCODE_DEL, KEYCODE_ESCAPE, KEYCODE_FORWARD_DEL, Outcome};
use crate::display::keymap::stick;

/// How long (ms) an input nothing is bound to stays named after it is let go.
const NOTE_MS: u64 = 1200;

/// An input nothing is bound to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Stray {
    Key(i32),
    Pad(PadStick),
}

#[derive(Default)]
pub(super) struct Live {
    /// The triggers held: Android key codes, and mouse buttons while mouse look is tried.
    held: Vec<i32>,
    /// The controller's sticks as it reports them, as [`PadStick`]s are numbered.
    pads: [(f32, f32); 3],
    /// Mouse look is on over the editor.
    looking: bool,
    /// Where mouse-look's finger is from the anchor, in reaches, and when it stops showing.
    finger: Option<((f32, f32), u64)>,
    /// The last input nothing is bound to, and when its name goes (none: it is held).
    stray: Option<(Stray, Option<u64>)>,
    /// The look's toggle went down with nothing selected: mouse look is to turn on or off.
    toggle: bool,
}

/// Where a controller stick at `at` shows: past its dead zone, else at rest.
fn shown(at: (f32, f32)) -> (f32, f32) {
    stick::past_rest(at).unwrap_or_default()
}

impl Editor {
    /// A key, a controller button or (while mouse look is tried) a mouse button went down
    /// or up at `now_ms`. Going down it does what [`Self::key`] says first; then it shows
    /// as held.
    pub(in crate::display::keymap) fn hold(
        &mut self,
        code: i32,
        down: bool,
        now_ms: u64,
    ) -> Outcome {
        if !down {
            let Some(i) = self.live.held.iter().position(|c| *c == code) else {
                return Outcome::Nothing;
            };
            self.live.held.swap_remove(i);
            if let Some((Stray::Key(key), until @ None)) = &mut self.live.stray
                && *key == code
            {
                *until = Some(now_ms + NOTE_MS);
            }
            return Outcome::Changed;
        }
        if self.live.held.contains(&code) {
            // Held already: a repeat binds nothing again.
            return Outcome::Nothing;
        }
        let idle = self.selected.is_none() && !self.arming && self.recording.is_none();
        let outcome = self.key(code);
        let own = matches!(code, KEYCODE_ESCAPE | KEYCODE_DEL | KEYCODE_FORWARD_DEL);
        if outcome == Outcome::Done || own || code <= 0 {
            return outcome;
        }
        self.live.held.push(code);
        self.live.stray = None;
        if idle && self.look.is_some_and(|l| l.toggle == code) {
            self.live.toggle = true;
        } else if self.unless_bound(code) == code && self.recording.is_none() {
            self.live.stray = Some((Stray::Key(code), None));
        }
        Outcome::Changed
    }

    /// The controller's sticks are at `at` now (as [`PadStick`]s are numbered), at
    /// `now_ms`; `picked`: how far a stick is pushed to count as meant.
    pub(in crate::display::keymap) fn pads(
        &mut self,
        at: [(f32, f32); 3],
        picked: f32,
        now_ms: u64,
    ) -> Outcome {
        let moved = (self.live.pads.iter().zip(&at)).any(|(old, new)| shown(*old) != shown(*new));
        self.live.pads = at;
        // The hat's directions are keys while it drives nothing: they are named as keys.
        let stray = [PadStick::Left, PadStick::Right]
            .into_iter()
            .find(|p| {
                let (x, y) = at[*p as usize];
                x.abs().max(y.abs()) > picked && !self.drives(*p)
            })
            .map(Stray::Pad);
        let noted = match (&mut self.live.stray, stray) {
            (Some((Stray::Pad(old), None)), Some(Stray::Pad(new))) if *old == new => false,
            (_, Some(stray)) => {
                self.live.stray = Some((stray, None));
                true
            }
            (Some((Stray::Pad(_), until @ None)), None) => {
                *until = Some(now_ms + NOTE_MS);
                false
            }
            _ => false,
        };
        if moved || noted {
            Outcome::Changed
        } else {
            Outcome::Nothing
        }
    }

    /// Nothing is held any more: the window lost the keyboard, and the releases won't come.
    pub(in crate::display::keymap) fn let_go(&mut self) -> Outcome {
        let live = std::mem::take(&mut self.live);
        self.live.looking = live.looking;
        let showed = !live.held.is_empty()
            || live.pads.iter().any(|p| shown(*p) != (0.0, 0.0))
            || live.finger.is_some()
            || live.stray.is_some();
        if showed {
            Outcome::Changed
        } else {
            Outcome::Nothing
        }
    }

    /// The look, when its toggle went down with nothing selected since this was last
    /// asked: mouse look is to turn on over the editor, or off.
    pub(in crate::display::keymap) fn take_look_toggle(&mut self) -> Option<MouseLook> {
        std::mem::take(&mut self.live.toggle)
            .then_some(self.look)
            .flatten()
    }

    /// Mouse look is on over the editor now, or off: off, its finger and the mouse buttons
    /// held go with it.
    pub(in crate::display::keymap) fn set_looking(&mut self, on: bool) -> Outcome {
        if self.live.looking == on {
            return Outcome::Nothing;
        }
        self.live.looking = on;
        self.live.finger = None;
        self.live.held.retain(|c| *c < MOUSE_LEFT);
        if on {
            self.selected = None;
            self.drag = None;
            self.hover = None;
        }
        Outcome::Changed
    }

    /// Mouse-look's finger is `at` from the anchor (in reaches) at `now_ms`; it shows
    /// until `rest_ms` after without a move, as the finger starts over then.
    pub(in crate::display::keymap) fn look_finger(
        &mut self,
        at: (f32, f32),
        now_ms: u64,
        rest_ms: u64,
    ) -> Outcome {
        let moved = self.live.finger.map(|(at, _)| at) != Some(at);
        self.live.finger = Some((at, now_ms + rest_ms));
        if moved {
            Outcome::Changed
        } else {
            Outcome::Nothing
        }
    }

    /// The clock at `now_ms`: what was shown for a while goes.
    pub(in crate::display::keymap) fn tick(&mut self, now_ms: u64) -> Outcome {
        let rested = self.live.finger.take_if(|(_, until)| now_ms >= *until);
        let named = (self.live.stray).take_if(|(_, until)| until.is_some_and(|t| now_ms >= t));
        if rested.is_some() || named.is_some() {
            Outcome::Changed
        } else {
            Outcome::Nothing
        }
    }

    /// Whether something shown goes by the clock ([`Self::tick`]).
    pub(in crate::display::keymap) fn waits(&self) -> bool {
        self.live.finger.is_some() || matches!(self.live.stray, Some((_, Some(_))))
    }

    /// Whether trigger `key` is held (never for no key).
    pub(in crate::display::keymap) fn held(&self, key: i32) -> bool {
        key != 0 && self.live.held.contains(&key)
    }

    /// Where joystick `s` is pushed now, in radii from its center.
    pub(in crate::display::keymap) fn stick_push(&self, s: &Joystick) -> Option<(f32, f32)> {
        let pad = s
            .pad
            .map_or((0.0, 0.0), |p| s.pushed(self.live.pads[p as usize]));
        stick::pushed(s.keys.map(|k| self.held(k)), pad)
    }

    /// Whether mouse look is on over the editor.
    pub(in crate::display::keymap) fn looking(&self) -> bool {
        self.live.looking
    }

    /// Where `look` is turned now, inside a unit circle: mouse-look's finger from the
    /// anchor while it is tried, else its controller stick's push.
    pub(in crate::display::keymap) fn look_turn(&self, look: &MouseLook) -> Option<(f32, f32)> {
        if let Some(((x, y), _)) = self.live.finger {
            let far = x.hypot(y).max(1.0);
            return Some((x / far, y / far));
        }
        let (x, y) = stick::past_rest(self.live.pads[look.pad? as usize])?;
        let flip = |v: f32, inverted: bool| if inverted { -v } else { v };
        Some((flip(x, look.invert.0), flip(y, look.invert.1)))
    }

    /// The input nothing is bound to that is named now.
    pub(super) fn stray(&self) -> Option<String> {
        self.live.stray.map(|(stray, _)| match stray {
            Stray::Key(code) => key_label(code),
            Stray::Pad(pad) => pad.label().to_owned(),
        })
    }

    /// Whether the named input is a controller stick.
    pub(super) fn stray_is_stick(&self) -> bool {
        matches!(self.live.stray, Some((Stray::Pad(_), _)))
    }
}

#[cfg(test)]
mod tests {
    use settings::KeyLayout;

    use super::{super::Item, *};

    const W: i32 = 51;
    const A: i32 = 29;
    const D: i32 = 32;
    const E: i32 = 33;
    const X: i32 = 52;
    const GRAVE: i32 = 68;
    const SPACE: i32 = 62;
    const PICK: f32 = 0.5;

    fn editor() -> Editor {
        let layout = KeyLayout::parse(
            "1:2 E@0.2,0.3 MOUSE_LEFT@0.8,0.3 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.3,0.7,0.2 \
             LOOK:GRAVE,1,PAD_RIGHT,INVERT_X@0.7,0.5,0.2 SWIPE:SPACE@0.5,0.3,0.5,0.2,150 \
             PINCH:EQUALS,MINUS@0.8,0.8,0.1",
        )
        .unwrap();
        Editor::new(Some(&layout))
    }

    fn pads(left: (f32, f32), right: (f32, f32)) -> [(f32, f32); 3] {
        [left, right, (0.0, 0.0)]
    }

    #[test]
    fn a_held_trigger_lights_what_it_is_bound_to_and_binds_nothing() {
        let mut e = editor();
        let before = e.layout((1, 2));
        assert!(!e.held(E));
        assert_eq!(e.hold(E, true, 0), Outcome::Changed);
        assert!(e.held(E) && !e.held(SPACE) && !e.held(0));
        // A repeat is no news; the release puts it out.
        assert_eq!(e.hold(E, true, 10), Outcome::Nothing);
        assert_eq!(e.hold(SPACE, true, 20), Outcome::Changed);
        assert!(e.held(E) && e.held(SPACE));
        assert_eq!(e.hold(E, false, 30), Outcome::Changed);
        assert_eq!(e.hold(E, false, 40), Outcome::Nothing);
        assert!(!e.held(E) && e.held(SPACE));
        // Bound keys are no strays, and nothing was bound or selected by them.
        assert_eq!(e.stray(), None);
        assert_eq!(e.selected, None);
        assert_eq!(e.layout((1, 2)), before);
        // The window lost the keyboard: nothing is held.
        assert_eq!(e.let_go(), Outcome::Changed);
        assert!(!e.held(SPACE));
        assert_eq!(e.let_go(), Outcome::Nothing);
    }

    #[test]
    fn a_key_pressed_for_a_selected_control_binds_it_and_lights_it() {
        let mut e = editor();
        e.press((84.0, 240.0), (420.0, 800.0));
        e.release((84.0, 240.0), (420.0, 800.0), true);
        assert_eq!(e.selected, Some(Item::Tap(0)));
        assert_eq!(e.hold(X, true, 0), Outcome::Changed);
        assert_eq!(e.layout((1, 2)).taps[0].key, X);
        assert!(e.held(X));
        assert_eq!(e.stray(), None);
        // Escape and Delete are the editor's own: never held, never named.
        assert_eq!(e.hold(KEYCODE_DEL, true, 10), Outcome::Nothing);
        assert!(!e.held(KEYCODE_DEL));
        assert_eq!(e.hold(KEYCODE_ESCAPE, true, 20), Outcome::Done);
    }

    #[test]
    fn a_joysticks_knob_follows_its_keys_and_its_stick() {
        let mut e = editor();
        let stick = e.layout((1, 2)).sticks[0];
        assert_eq!(e.stick_push(&stick), None);
        e.hold(W, true, 0);
        assert_eq!(e.stick_push(&stick), Some((0.0, -1.0)));
        e.hold(D, true, 0);
        let (x, y) = e.stick_push(&stick).unwrap();
        assert!(x > 0.7 && y < -0.7 && (x.hypot(y) - 1.0).abs() < 1e-6);
        // Keys win over the stick, as while playing.
        assert_eq!(
            e.pads(pads((-1.0, 0.0), (0.0, 0.0)), PICK, 0),
            Outcome::Changed
        );
        assert!(e.stick_push(&stick).unwrap().0 > 0.7);
        e.hold(W, false, 0);
        e.hold(D, false, 0);
        assert_eq!(e.stick_push(&stick), Some((-1.0, 0.0)));
        // Its y axis is inverted: a push up shows down.
        e.pads(pads((0.0, -1.0), (0.0, 0.0)), PICK, 0);
        assert_eq!(e.stick_push(&stick), Some((0.0, 1.0)));
        // Rest noise inside the dead zone is rest, and no news.
        assert_eq!(
            e.pads(pads((0.05, 0.1), (0.0, 0.0)), PICK, 0),
            Outcome::Changed
        );
        assert_eq!(e.stick_push(&stick), None);
        assert_eq!(
            e.pads(pads((-0.1, 0.02), (0.03, 0.0)), PICK, 0),
            Outcome::Nothing
        );
        // Another joystick's keys are not this one's.
        e.hold(A, true, 0);
        let other = Joystick::new(0.5, 0.5);
        assert_eq!(e.stick_push(&stick), Some((-1.0, 0.0)));
        assert_eq!(
            e.stick_push(&Joystick {
                keys: [0; 4],
                ..other
            }),
            None
        );
    }

    #[test]
    fn the_look_shows_its_stick_and_the_mouse_while_it_is_tried() {
        let mut e = editor();
        let look = e.look().unwrap().0;
        assert_eq!(e.look_turn(&look), None);
        // The right stick turns it, its x direction inverted; the left one does not.
        e.pads(pads((1.0, 0.0), (1.0, 0.0)), PICK, 0);
        assert_eq!(e.look_turn(&look), Some((-1.0, 0.0)));
        e.pads(pads((1.0, 0.0), (0.0, 0.1)), PICK, 0);
        assert_eq!(e.look_turn(&look), None);
        // The toggle with nothing selected asks for mouse look, once.
        assert_eq!(e.take_look_toggle(), None);
        assert_eq!(e.hold(GRAVE, true, 0), Outcome::Changed);
        assert!(e.held(GRAVE));
        assert_eq!(e.take_look_toggle(), Some(look));
        assert_eq!(e.take_look_toggle(), None);
        assert_eq!(e.set_looking(true), Outcome::Changed);
        assert_eq!(e.set_looking(true), Outcome::Nothing);
        assert!(e.looking());
        // The mouse moves the dot as the finger, no farther than the reach, until it
        // rests.
        assert_eq!(e.look_finger((0.3, -0.4), 100, 150), Outcome::Changed);
        assert_eq!(e.look_finger((0.3, -0.4), 110, 150), Outcome::Nothing);
        assert_eq!(e.look_turn(&look), Some((0.3, -0.4)));
        e.look_finger((3.0, 4.0), 120, 150);
        assert_eq!(e.look_turn(&look), Some((0.6, 0.8)));
        assert!(e.waits());
        assert_eq!(e.tick(269), Outcome::Nothing);
        assert_eq!(e.tick(270), Outcome::Changed);
        assert_eq!(e.look_turn(&look), None);
        assert!(!e.waits());
        // Its buttons light what they are bound to, until mouse look ends.
        e.hold(MOUSE_LEFT, true, 300);
        e.look_finger((0.1, 0.0), 300, 150);
        assert!(e.held(MOUSE_LEFT));
        assert_eq!(e.stray(), None);
        assert_eq!(e.set_looking(false), Outcome::Changed);
        assert!(!e.held(MOUSE_LEFT) && e.held(GRAVE) && !e.looking());
        assert_eq!(e.look_turn(&look), None);
        // With the look selected its toggle key binds, and asks for nothing.
        e.hold(GRAVE, false, 400);
        let mut e = editor();
        e.press((294.0, 400.0), (420.0, 800.0));
        e.release((294.0, 400.0), (420.0, 800.0), true);
        assert_eq!(e.selected, Some(Item::Look));
        e.hold(GRAVE, true, 0);
        assert_eq!(e.take_look_toggle(), None);
    }

    #[test]
    fn an_input_nothing_is_bound_to_is_named_for_a_while() {
        let mut e = editor();
        assert_eq!(e.hold(X, true, 1000), Outcome::Changed);
        assert_eq!(e.stray().as_deref(), Some("X"));
        assert!(!e.stray_is_stick());
        // While it is held the clock takes nothing; after, its name stays a while.
        assert!(!e.waits());
        assert_eq!(e.tick(9000), Outcome::Nothing);
        e.hold(X, false, 9000);
        assert!(e.waits());
        assert_eq!(e.tick(9000 + NOTE_MS - 1), Outcome::Nothing);
        assert_eq!(e.stray().as_deref(), Some("X"));
        assert_eq!(e.tick(9000 + NOTE_MS), Outcome::Changed);
        assert_eq!(e.stray(), None);
        assert!(!e.waits());
        // A bound key takes the name away at once.
        e.hold(X, true, 0);
        e.hold(E, true, 0);
        assert_eq!(e.stray(), None);
        // A stick that drives nothing is named while it is pushed far enough to be meant.
        let mut e = Editor::new(None);
        assert_eq!(
            e.pads(pads((0.4, 0.0), (0.0, 0.0)), PICK, 0),
            Outcome::Changed
        );
        assert_eq!(e.stray(), None);
        assert_eq!(
            e.pads(pads((0.9, 0.0), (0.0, 0.0)), PICK, 0),
            Outcome::Changed
        );
        assert_eq!(e.stray().as_deref(), Some("L stick"));
        assert!(e.stray_is_stick());
        e.pads(pads((0.0, 0.0), (0.0, 0.0)), PICK, 100);
        assert_eq!(e.tick(100 + NOTE_MS), Outcome::Changed);
        assert_eq!(e.stray(), None);
        // One that drives a joystick is not.
        let mut e = editor();
        e.pads(pads((0.9, 0.0), (0.9, 0.0)), PICK, 0);
        assert_eq!(e.stray(), None);
    }
}
