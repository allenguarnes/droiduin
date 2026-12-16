//! The key mapping editor's state: the layout being edited, which of its controls is
//! selected or dragged, and what each click and key does to them. Positions are logical
//! units of the window's content area (`geometry`); `paint` draws the controls by the same
//! geometry, and `chrome` the editor's own toolbar and its line of help.
//!
//! - A click on empty space adds a marker and selects it; the next key (or game controller
//!   button) binds it. A click on the selected marker binds the mouse button clicked instead
//!   (mouse buttons are triggers while mouse-look is on).
//! - The Joystick button adds a joystick and selects it, until the layout has all it holds:
//!   the first on W, A, S and D, the second on the arrow keys, the third on I, J, K and L
//!   (where they are free), each at a place of its own. While one is selected, keys bind its
//!   directions in turn (up, left, down, right), and pushing a game controller's stick or
//!   D-pad makes that stick drive it.
//! - The Look button adds the look's anchor (mouse-look toggled by the backquote key and
//!   turned by a controller's right stick, where they are free) and selects it. While it
//!   is selected, a key becomes its toggle, pushing a controller's stick makes that stick
//!   turn it, and the − and + under it change its sensitivity.
//! - Under a selected joystick or look is a row of its options: the controller stick that
//!   drives it (a click goes on to the next stick nothing else has, then to none), and
//!   Invert X and Invert Y. A controller stick drives one thing: pushed for another, it
//!   leaves the first.
//! - The Swipe button arms a swipe: the next drag draws it, from where the finger goes
//!   down to where it lifts (a click gives a short swipe upward). While a swipe is
//!   selected, a key becomes its trigger, the − and + under it change how long it takes,
//!   and either end can be dragged.
//! - The Pinch button adds the pinch and selects it. While it is selected, keys bind its
//!   two directions in turn (zoom in, zoom out), and the button under it says what the
//!   mouse wheel does: pinch with Ctrl held, pinch always, or nothing.
//! - The Macro button starts recording a macro (`record`): until Stop (or Escape), every
//!   click on the overlay is a tap and every drag a swipe of it, with the time they took
//!   and the waits between them; Undo (or Delete) takes back the last step. Recording
//!   stops by itself at the macro's caps. The macro is selected then: a key becomes its
//!   trigger.
//! - A press on a control selects it; dragging moves it (a macro with all its steps), and
//!   dragging the ring of the joystick, of mouse-look or of the pinch sets its radius.
//! - Delete or Backspace, or the selected control's remove badge, removes it.
//! - Escape or the Done button ends the editing. Markers, swipes and macros never bound
//!   are not kept, nor is a pinch nothing drives.
//! - The toolbar's buttons light up under the pointer, and a click on the toolbar between
//!   them does nothing.
//! - What the user's input does shows on the controls as it happens (`live`): held keys
//!   and buttons light what they are bound to, a joystick's knob follows its keys and its
//!   controller stick, and the look its stick or, tried out, the mouse.
//!
//! A trigger does one thing: bound again, it leaves what it did (its marker goes; a swipe
//! or a macro stays, without a trigger). Escape, Delete and Backspace are the editor's
//! own, so they can't be bound.

mod chrome;
mod geometry;
mod live;
mod record;
#[cfg(test)]
mod tests;

use settings::{
    Joystick, KeyLayout, KeyTap, MouseLook, PadStick,
    keymap::{
        MOUSE_LEFT, Macro, Pinch, Swipe, UP,
        gesture::{Step, Wheel},
    },
};

pub(super) use chrome::{Chrome, draw as draw_chrome};
pub(super) use geometry::{
    END, LOOK_OPTIONS_AT, MARKER, REMOVE, REMOVE_AT, SPEED, SPEED_AT, WHEEL, WHEEL_AT,
    option_cells, options_rect, stick_parts,
};
use geometry::{Part, far, fractions};
use record::Recorder;

/// How far a press may move and still be a click.
const CLICK: f32 = 4.0;
/// A swipe placed by a click goes this far up, of the content's height.
const SWIPE_UP: f32 = 0.25;
/// One press of a swipe's − or +.
const SWIPE_STEP_MS: i32 = 25;

/// Android key codes the editor keeps for itself.
const KEYCODE_DEL: i32 = 67;
const KEYCODE_ESCAPE: i32 = 111;
const KEYCODE_FORWARD_DEL: i32 = 112;

/// One of the layout's controls.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Item {
    Tap(usize),
    Stick(usize),
    Look,
    Swipe(usize),
    Pinch,
    Macro(usize),
}

/// What the pointer pressed besides a control of the layout.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Control {
    Done,
    AddStick,
    AddLook,
    AddSwipe,
    AddPinch,
    AddMacro,
    /// Ends the recording.
    Stop,
    /// Takes back the last recorded step.
    Undo,
    Remove,
    /// The − and + under mouse-look and a swipe.
    Less,
    More,
    /// The options under a joystick or the look: the controller stick that drives it, and
    /// its axes inverted.
    Source,
    InvertX,
    InvertY,
    /// What the mouse wheel does to the pinch.
    Wheel,
}

/// What an input did.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Outcome {
    Nothing,
    /// The controls or their looks changed: draw again.
    Changed,
    /// The user finished: save and close.
    Done,
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Drag {
    /// Moving the control, the pointer this far from its center.
    Move(Item, (f32, f32)),
    /// Setting the radius of the joystick, of mouse-look or of the pinch.
    Ring(Item),
    /// Moving this swipe's far end.
    End(usize),
}

pub(super) struct Editor {
    /// The markers; key 0 until bound.
    taps: Vec<KeyTap>,
    sticks: Vec<Joystick>,
    look: Option<MouseLook>,
    swipes: Vec<Swipe>,
    pinch: Option<Pinch>,
    macros: Vec<Macro>,
    selected: Option<Item>,
    /// The direction the next key binds, while the joystick or the pinch is selected.
    next: usize,
    drag: Option<Drag>,
    /// The press was on the marker already selected, here: released without a move, it
    /// was a click.
    click: Option<(f32, f32)>,
    pressed: Option<Control>,
    /// The toolbar button under the pointer.
    hover: Option<Control>,
    /// The Swipe button armed a swipe: the next press starts it.
    arming: bool,
    /// The swipe a press just started, and where: released without a move, it gets its
    /// usual length.
    placing: Option<(usize, (f32, f32))>,
    /// The macro being recorded.
    recording: Option<(usize, Recorder)>,
    /// The time of the pointer event being handled (`clock`).
    now_ms: u64,
    /// What the user's input does right now.
    live: live::Live,
}

/// Where each new joystick goes (fractions of the content) and the keys it starts on: W, A,
/// S and D on the left, the arrow keys on the right, I, J, K and L between them.
const NEW_STICKS: [((f32, f32), [i32; 4]); Joystick::MAX] = [
    ((0.25, 0.75), [51, 29, 47, 32]),
    ((0.75, 0.75), [19, 21, 20, 22]),
    ((0.5, 0.75), [37, 38, 39, 40]),
];

/// Moves every point of `m` by `by`, each staying inside the content.
fn shift(m: &mut Macro, by: (f32, f32)) {
    let moved = |(x, y): (f32, f32)| ((x + by.0).clamp(0.0, 1.0), (y + by.1).clamp(0.0, 1.0));
    for step in &mut m.steps {
        match step {
            Step::Tap { x, y, .. } => (*x, *y) = moved((*x, *y)),
            Step::Swipe { from, to, .. } => (*from, *to) = (moved(*from), moved(*to)),
            Step::Wait(_) => {}
        }
    }
}

impl Editor {
    /// An editor of `layout` (none: a new layout).
    pub(super) fn new(layout: Option<&KeyLayout>) -> Editor {
        Editor {
            taps: layout.map_or_else(Vec::new, |l| l.taps.clone()),
            sticks: layout.map_or_else(Vec::new, |l| l.sticks.clone()),
            look: layout.and_then(|l| l.look),
            swipes: layout.map_or_else(Vec::new, |l| l.swipes.clone()),
            pinch: layout.and_then(|l| l.pinch),
            macros: layout.map_or_else(Vec::new, |l| l.macros.clone()),
            selected: None,
            next: UP,
            drag: None,
            click: None,
            pressed: None,
            hover: None,
            arming: false,
            placing: None,
            recording: None,
            now_ms: 0,
            live: live::Live::default(),
        }
    }

    /// The pointer events that follow happen at `now_ms` (a recording times its steps).
    pub(super) fn clock(&mut self, now_ms: u64) {
        self.now_ms = now_ms;
    }

    /// The markers: each tap, and whether it is selected.
    pub(super) fn markers(&self) -> impl Iterator<Item = (KeyTap, bool)> + '_ {
        self.taps
            .iter()
            .enumerate()
            .map(|(i, t)| (*t, self.selected == Some(Item::Tap(i))))
    }

    /// The joysticks, and for the selected one the direction the next key binds.
    pub(super) fn sticks(&self) -> impl Iterator<Item = (Joystick, Option<usize>)> + '_ {
        self.sticks.iter().enumerate().map(|(i, s)| {
            let next = (self.selected == Some(Item::Stick(i))).then_some(self.next);
            (*s, next)
        })
    }

    /// Whether the layout has every joystick it holds.
    pub(super) fn sticks_full(&self) -> bool {
        self.sticks.len() == Joystick::MAX
    }

    /// Mouse-look, and whether it is selected.
    pub(super) fn look(&self) -> Option<(MouseLook, bool)> {
        self.look.map(|l| (l, self.selected == Some(Item::Look)))
    }

    /// The swipes, and whether each is selected.
    pub(super) fn swipes(&self) -> impl Iterator<Item = (Swipe, bool)> + '_ {
        self.swipes
            .iter()
            .enumerate()
            .map(|(i, s)| (*s, self.selected == Some(Item::Swipe(i))))
    }

    /// The pinch, and while it is selected the direction the next key binds.
    pub(super) fn pinch(&self) -> Option<(Pinch, Option<usize>)> {
        let next = (self.selected == Some(Item::Pinch)).then_some(self.next);
        self.pinch.map(|p| (p, next))
    }

    /// The macros, and whether each is selected or being recorded (its steps show then).
    pub(super) fn macros(&self) -> impl Iterator<Item = (&Macro, bool)> + '_ {
        let recorded = self.recording.as_ref().map(|(i, _)| *i);
        self.macros.iter().enumerate().map(move |(i, m)| {
            (
                m,
                self.selected == Some(Item::Macro(i)) || recorded == Some(i),
            )
        })
    }

    /// The toolbar's buttons now, left to right, with their labels.
    fn buttons(&self) -> &'static [(Control, &'static str)] {
        if self.recording.is_some() {
            &[(Control::Undo, "Undo"), (Control::Stop, "Stop")]
        } else {
            &[
                (Control::AddStick, "Joystick"),
                (Control::AddLook, "Look"),
                (Control::AddSwipe, "Swipe"),
                (Control::AddPinch, "Pinch"),
                (Control::AddMacro, "Macro"),
                (Control::Done, "Done"),
            ]
        }
    }

    /// What is bound, as a layout of `ratio`.
    pub(super) fn layout(&self, ratio: (u32, u32)) -> KeyLayout {
        let mut layout = KeyLayout::new(ratio);
        layout.taps.extend(self.taps.iter().filter(|t| t.key != 0));
        layout.sticks.clone_from(&self.sticks);
        layout.look = self.look;
        layout
            .swipes
            .extend(self.swipes.iter().filter(|s| s.key != 0));
        layout.pinch = self.pinch.filter(Pinch::is_bound);
        let bound = |m: &&Macro| m.key != 0 && !m.steps.is_empty();
        layout
            .macros
            .extend(self.macros.iter().filter(bound).cloned());
        layout
    }

    /// The pointer left the content: no toolbar button is under it.
    pub(super) fn unhover(&mut self) -> Outcome {
        if self.hover.take().is_some() {
            Outcome::Changed
        } else {
            Outcome::Nothing
        }
    }

    /// Whether a macro is being recorded.
    pub(super) fn is_recording(&self) -> bool {
        self.recording.is_some()
    }

    fn on_toolbar_button(&self, control: Control) -> bool {
        self.buttons().iter().any(|(c, _)| *c == control)
    }

    fn select(&mut self, item: Item) {
        if self.selected != Some(item) {
            self.next = UP;
        }
        self.selected = Some(item);
    }

    /// The primary button went down at `at` in a content area of `size`.
    pub(super) fn press(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        if size.0 <= 0.0 || size.1 <= 0.0 {
            return Outcome::Nothing;
        }
        self.click = None;
        self.pressed = self.control_at(at, size);
        if self.pressed.is_some() {
            return Outcome::Changed;
        }
        if let Some((_, recorder)) = &mut self.recording {
            recorder.press(at, self.now_ms);
            return Outcome::Nothing;
        }
        if std::mem::take(&mut self.arming) {
            let from = fractions(at, size);
            self.swipes.push(Swipe {
                key: 0,
                from,
                to: from,
                ms: Swipe::DEFAULT_MS,
            });
            let i = self.swipes.len() - 1;
            self.select(Item::Swipe(i));
            self.drag = Some(Drag::End(i));
            self.placing = Some((i, at));
            return Outcome::Changed;
        }
        match self.item_at(at, size) {
            Some((item, Part::Ring)) => {
                self.select(item);
                self.drag = Some(Drag::Ring(item));
            }
            Some((Item::Swipe(i), Part::End)) => {
                self.select(Item::Swipe(i));
                self.drag = Some(Drag::End(i));
            }
            Some((item, _)) => {
                if self.selected == Some(item) && matches!(item, Item::Tap(_)) {
                    self.click = Some(at);
                }
                let (cx, cy) = self.center(item, size).unwrap_or(at);
                self.select(item);
                self.drag = Some(Drag::Move(item, (at.0 - cx, at.1 - cy)));
            }
            // The toolbar is not the game: no key goes under it by a click on it.
            None if self.on_toolbar(at, size) => return Outcome::Nothing,
            None => {
                let (x, y) = fractions(at, size);
                self.taps.push(KeyTap { key: 0, x, y });
                self.select(Item::Tap(self.taps.len() - 1));
            }
        }
        Outcome::Changed
    }

    /// The pointer moved to `at`: a held control follows it, inside the content, or its
    /// ring or far end does.
    pub(super) fn motion(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        let Some(drag) = self.drag else {
            // Nothing held: the toolbar button under the pointer lights up.
            let hover = self
                .control_at(at, size)
                .filter(|c| self.on_toolbar_button(*c));
            let changed = std::mem::replace(&mut self.hover, hover) != hover;
            return if changed {
                Outcome::Changed
            } else {
                Outcome::Nothing
            };
        };
        if size.0 <= 0.0 || size.1 <= 0.0 {
            return Outcome::Nothing;
        }
        if self.click.is_some_and(|from| far(at, from) <= CLICK) {
            return Outcome::Nothing;
        }
        self.click = None;
        if self.placing.is_some_and(|(_, from)| far(at, from) > CLICK) {
            self.placing = None;
        }
        match drag {
            Drag::Move(item, (dx, dy)) => {
                let to = fractions((at.0 - dx, at.1 - dy), size);
                let (x, y) = to;
                match item {
                    Item::Tap(i) => (self.taps[i].x, self.taps[i].y) = to,
                    Item::Stick(i) => (self.sticks[i].x, self.sticks[i].y) = to,
                    Item::Look => {
                        if let Some(l) = &mut self.look {
                            (l.x, l.y) = to;
                        }
                    }
                    Item::Swipe(i) => self.swipes[i].from = to,
                    Item::Pinch => {
                        if let Some(p) = &mut self.pinch {
                            (p.x, p.y) = to;
                        }
                    }
                    Item::Macro(i) => {
                        if let Some(from) = self.macros[i].steps.iter().find_map(Step::start) {
                            shift(&mut self.macros[i], (x - from.0, y - from.1));
                        }
                    }
                }
            }
            Drag::End(i) => self.swipes[i].to = fractions(at, size),
            Drag::Ring(item) => {
                let Some(center) = self.center(item, size) else {
                    return Outcome::Nothing;
                };
                let r = far(at, center) / size.0.min(size.1);
                match item {
                    Item::Stick(i) => {
                        self.sticks[i].radius = r.clamp(Joystick::RADIUS.0, Joystick::RADIUS.1);
                    }
                    Item::Look => {
                        if let Some(l) = &mut self.look {
                            l.reach = r.clamp(MouseLook::REACH.0, MouseLook::REACH.1);
                        }
                    }
                    Item::Pinch => {
                        if let Some(p) = &mut self.pinch {
                            p.radius = r.clamp(Pinch::RADIUS.0, Pinch::RADIUS.1);
                        }
                    }
                    Item::Tap(_) | Item::Swipe(_) | Item::Macro(_) => {}
                }
            }
        }
        Outcome::Changed
    }

    /// The primary button went up at `at`: a control pressed and released on acts.
    /// `mouse`: it was a mouse's button (a click on the selected marker binds it), not a
    /// finger.
    pub(super) fn release(&mut self, at: (f32, f32), size: (f32, f32), mouse: bool) -> Outcome {
        self.drag = None;
        if let Some((i, _)) = self.placing.take() {
            // Clicked, not dragged: a short swipe upward.
            let s = &mut self.swipes[i];
            s.to = (s.from.0, (s.from.1 - SWIPE_UP).clamp(0.0, 1.0));
            if s.to == s.from {
                s.to.1 = SWIPE_UP;
            }
            return Outcome::Changed;
        }
        if self.click.take().is_some() && mouse {
            return self.key(MOUSE_LEFT);
        }
        let Some(pressed) = self.pressed.take() else {
            return self.record(at, size);
        };
        if self.control_at(at, size) != Some(pressed) {
            return Outcome::Changed;
        }
        self.arming = false;
        match pressed {
            Control::Done => return Outcome::Done,
            Control::Remove => {
                self.remove_selected();
            }
            Control::AddStick => self.add_stick(),
            Control::AddLook => {
                if self.look.is_none() {
                    let mut look = MouseLook::new(0.7, 0.45);
                    look.toggle = self.unless_bound(look.toggle);
                    // A controller's right stick turns the camera, as in its own games.
                    look.pad = Some(PadStick::Right).filter(|p| !self.drives(*p));
                    self.look = Some(look);
                }
                self.select(Item::Look);
            }
            Control::AddSwipe => {
                self.selected = None;
                self.arming = true;
            }
            Control::AddPinch => {
                self.pinch.get_or_insert(Pinch::new(0.5, 0.5));
                self.select(Item::Pinch);
            }
            Control::AddMacro => {
                self.selected = None;
                self.macros.push(Macro {
                    key: 0,
                    steps: Vec::new(),
                });
                self.recording = Some((self.macros.len() - 1, Recorder::default()));
            }
            Control::Stop => self.stop_recording(),
            Control::Undo => self.undo_step(),
            Control::Source => {
                if let Some(item) = self.selected {
                    // The next stick nothing else has, then none.
                    let from = self.source(item).map_or(0, |p| p as usize + 1);
                    let next = PadStick::ALL[from..].iter().find(|p| !self.drives(**p));
                    self.set_source(item, next.copied());
                }
            }
            Control::InvertX | Control::InvertY => {
                let invert = match self.selected {
                    Some(Item::Stick(i)) => Some(&mut self.sticks[i].invert),
                    Some(Item::Look) => self.look.as_mut().map(|l| &mut l.invert),
                    _ => None,
                };
                if let Some((x, y)) = invert {
                    let axis = if pressed == Control::InvertX { x } else { y };
                    *axis = !*axis;
                }
            }
            Control::Wheel => {
                if let Some(p) = &mut self.pinch {
                    p.wheel = match p.wheel {
                        Wheel::Ctrl => Wheel::Plain,
                        Wheel::Plain => Wheel::Off,
                        Wheel::Off => Wheel::Ctrl,
                    };
                }
            }
            Control::Less | Control::More => {
                let sign = if pressed == Control::More { 1 } else { -1 };
                match self.selected {
                    Some(Item::Swipe(i)) => {
                        let s = &mut self.swipes[i];
                        let ms = s.ms as i32 + sign * SWIPE_STEP_MS;
                        s.ms = (ms.max(0) as u32).clamp(Swipe::MS.0, Swipe::MS.1);
                    }
                    _ => {
                        if let Some(l) = &mut self.look {
                            let tenths = (l.sensitivity * 10.0).round() + sign as f32;
                            let (min, max) = MouseLook::SENSITIVITY;
                            l.sensitivity = (tenths / 10.0).clamp(min, max);
                        }
                    }
                }
            }
        }
        Outcome::Changed
    }

    /// A press on the overlay ended at `at` while a macro is recorded: its next step.
    fn record(&mut self, at: (f32, f32), size: (f32, f32)) -> Outcome {
        let Some((i, recorder)) = &mut self.recording else {
            return Outcome::Nothing;
        };
        let m = &mut self.macros[*i];
        let first = m.steps.is_empty();
        let Some((wait, step)) = recorder.release(at, self.now_ms, size, CLICK, first) else {
            return Outcome::Nothing;
        };
        let fits = wait.is_none_or(|w| m.push(w)) && m.push(step);
        if !fits || m.steps.len() == Macro::MAX_STEPS {
            // At its caps: what fits is the macro.
            self.stop_recording();
        }
        Outcome::Changed
    }

    /// Ends the recording: its macro is selected for its trigger, or goes when it has no
    /// step.
    fn stop_recording(&mut self) {
        let Some((i, _)) = self.recording.take() else {
            return;
        };
        let m = &mut self.macros[i];
        while let Some(Step::Wait(_)) = m.steps.last() {
            m.steps.pop();
        }
        if m.steps.is_empty() {
            self.macros.remove(i);
            self.selected = None;
        } else {
            self.select(Item::Macro(i));
        }
    }

    /// Takes back the last recorded step, with the wait before it.
    fn undo_step(&mut self) {
        let Some((i, recorder)) = &mut self.recording else {
            return;
        };
        let steps = &mut self.macros[*i].steps;
        steps.pop();
        while let Some(Step::Wait(_)) = steps.last() {
            steps.pop();
        }
        recorder.rewind();
    }

    /// Another mouse button (the trigger `code`) went down at `at`: on the selected marker,
    /// it binds it.
    pub(super) fn button(&mut self, code: i32, at: (f32, f32), size: (f32, f32)) -> Outcome {
        if self.recording.is_some() {
            return Outcome::Nothing;
        }
        match (self.selected, self.item_at(at, size)) {
            (Some(Item::Tap(i)), Some((Item::Tap(j), _))) if i == j => self.key(code),
            _ => Outcome::Nothing,
        }
    }

    /// Adds a joystick, at the first of the new joysticks' places that is free and on that
    /// place's keys, and selects it; nothing when the layout is full of them.
    fn add_stick(&mut self) {
        if self.sticks_full() {
            return;
        }
        let free = |at: (f32, f32)| self.sticks.iter().all(|s| far((s.x, s.y), at) > 0.05);
        let ((x, y), keys) = NEW_STICKS
            .into_iter()
            .find(|(at, _)| free(*at))
            .unwrap_or(NEW_STICKS[0]);
        let mut stick = Joystick::new(x, y);
        stick.keys = keys.map(|key| self.unless_bound(key));
        self.sticks.push(stick);
        self.select(Item::Stick(self.sticks.len() - 1));
    }

    /// The controller stick that drives `item`.
    fn source(&self, item: Item) -> Option<PadStick> {
        match item {
            Item::Stick(i) => self.sticks[i].pad,
            Item::Look => self.look.and_then(|l| l.pad),
            _ => None,
        }
    }

    /// Whether controller stick `pad` drives a joystick or the look.
    pub(super) fn drives(&self, pad: PadStick) -> bool {
        let look = self.look.and_then(|l| l.pad);
        (self.sticks.iter().map(|s| s.pad).chain([look])).any(|p| p == Some(pad))
    }

    /// Controller stick `pad` (or none) drives `item`, a joystick or the look, and nothing
    /// else any more.
    fn set_source(&mut self, item: Item, pad: Option<PadStick>) {
        let sticks = self.sticks.iter_mut().map(|s| &mut s.pad);
        for p in sticks.chain(self.look.iter_mut().map(|l| &mut l.pad)) {
            if pad.is_some() && *p == pad {
                *p = None;
            }
        }
        match item {
            Item::Stick(i) => self.sticks[i].pad = pad,
            Item::Look => {
                if let Some(l) = &mut self.look {
                    l.pad = pad;
                }
            }
            _ => {}
        }
    }

    /// A game controller's stick or D-pad was pushed: it drives the joystick or the look
    /// that is selected. `None`: the push is not the editor's.
    pub(super) fn pad(&mut self, pad: PadStick) -> Option<Outcome> {
        let item = self
            .selected
            .filter(|i| matches!(i, Item::Stick(_) | Item::Look))?;
        Some(if self.source(item) == Some(pad) {
            Outcome::Nothing
        } else {
            self.set_source(item, Some(pad));
            Outcome::Changed
        })
    }

    /// `key`, or no key when something is bound to it already.
    fn unless_bound(&self, key: i32) -> i32 {
        let bound = self.taps.iter().any(|t| t.key == key)
            || self.sticks.iter().any(|s| s.keys.contains(&key))
            || self.look.is_some_and(|l| l.toggle == key)
            || self.swipes.iter().any(|s| s.key == key)
            || self.pinch.is_some_and(|p| p.keys.contains(&key))
            || self.macros.iter().any(|m| m.key == key);
        if bound { 0 } else { key }
    }

    /// Takes trigger `code` from whatever it does (its marker goes), but for marker `keep`:
    /// returns where that marker is then.
    fn free(&mut self, code: i32, keep: Option<usize>) -> Option<usize> {
        let mut keep = keep;
        let mut i = 0;
        while i < self.taps.len() {
            if self.taps[i].key == code && keep != Some(i) {
                self.taps.remove(i);
                keep = keep.map(|k| if i < k { k - 1 } else { k });
            } else {
                i += 1;
            }
        }
        let stick = self.sticks.iter_mut().flat_map(|s| &mut s.keys);
        let pinch = self.pinch.iter_mut().flat_map(|p| &mut p.keys);
        let look = self.look.iter_mut().map(|l| &mut l.toggle);
        let swipes = self.swipes.iter_mut().map(|s| &mut s.key);
        let macros = self.macros.iter_mut().map(|m| &mut m.key);
        for key in stick.chain(pinch).chain(look).chain(swipes).chain(macros) {
            if *key == code {
                *key = 0;
            }
        }
        keep
    }

    /// A key or game controller button (Android key code) went down.
    pub(super) fn key(&mut self, code: i32) -> Outcome {
        if self.recording.is_some() {
            // The recording's own: Escape stops it, Delete takes a step back, and nothing
            // is bound meanwhile.
            match code {
                KEYCODE_ESCAPE => self.stop_recording(),
                KEYCODE_DEL | KEYCODE_FORWARD_DEL => self.undo_step(),
                _ => return Outcome::Nothing,
            }
            return Outcome::Changed;
        }
        match code {
            KEYCODE_ESCAPE => return Outcome::Done,
            KEYCODE_DEL | KEYCODE_FORWARD_DEL => {
                return if self.remove_selected() {
                    Outcome::Changed
                } else {
                    Outcome::Nothing
                };
            }
            code if code <= 0 => return Outcome::Nothing,
            _ => {}
        }
        self.drag = None;
        match self.selected {
            None => return Outcome::Nothing,
            Some(Item::Tap(i)) => {
                if let Some(i) = self.free(code, Some(i)) {
                    self.taps[i].key = code;
                }
                self.selected = None;
            }
            Some(Item::Stick(i)) => {
                self.free(code, None);
                self.sticks[i].keys[self.next] = code;
                self.turn(4);
            }
            Some(Item::Pinch) => {
                self.free(code, None);
                if let Some(p) = &mut self.pinch {
                    p.keys[self.next] = code;
                }
                self.turn(2);
            }
            Some(Item::Look) => {
                self.free(code, None);
                if let Some(l) = &mut self.look {
                    l.toggle = code;
                }
                self.selected = None;
            }
            Some(Item::Swipe(i)) => {
                self.free(code, None);
                self.swipes[i].key = code;
                self.selected = None;
            }
            Some(Item::Macro(i)) => {
                self.free(code, None);
                self.macros[i].key = code;
                self.selected = None;
            }
        }
        Outcome::Changed
    }

    /// The next of the selected control's `count` directions takes the next key; after the
    /// last, its turn ends.
    fn turn(&mut self, count: usize) {
        self.next += 1;
        if self.next == count {
            self.next = UP;
            self.selected = None;
        }
    }

    fn remove_selected(&mut self) -> bool {
        self.drag = None;
        match self.selected.take() {
            Some(Item::Tap(i)) => {
                self.taps.remove(i);
            }
            Some(Item::Stick(i)) => {
                self.sticks.remove(i);
            }
            Some(Item::Look) => self.look = None,
            Some(Item::Swipe(i)) => {
                self.swipes.remove(i);
            }
            Some(Item::Pinch) => self.pinch = None,
            Some(Item::Macro(i)) => {
                self.macros.remove(i);
            }
            None => return false,
        }
        true
    }
}
