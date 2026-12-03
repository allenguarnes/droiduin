//! Key mapping in the display: the app's keys bound to points of its window
//! (`settings::keymap`), for games made for touchscreens.
//!
//! - **Taps.** The framework asks for each key and game controller button that goes down
//!   ([`Display::key_tap`]): a bound one, while the app's Key mapping is on, is a finger at its
//!   point (the layout's fractions of the content, in px) instead of a key event. The
//!   framework holds and lifts the finger (`droiduin.display.KeyTaps`), on the touch path
//!   real touches take. The point is in the app's toplevel whatever sub-window has the
//!   keyboard, as a finger on a phone's screen.
//! - **Joysticks.** A key bound to a direction of one of the layout's joysticks, or a game
//!   controller's stick that drives it ([`Display::pad_sticks`]), drags that joystick's
//!   finger around its center (`stick`): each joystick has a finger of its own. The finger
//!   is made here, as touch events on the path real touches take; the framework only says
//!   when the key comes up ([`Display::key_up`]). Its first move waits for the clock
//!   (`gestures`), so the app sees it go down alone, and it glides by the clock, never
//!   jumping.
//! - **Mouse-look.** The layout's toggle key locks the pointer on the window (`capture`) and
//!   the mouse's relative motion drags a finger from the layout's anchor (`looking`,
//!   `mouselook`), until the key, Ctrl+Shift+Esc, the window losing the keyboard or the
//!   editor ends it. While it is on, mouse buttons are triggers too, and nothing else of
//!   the mouse reaches the app.
//! - **Stick look.** The controller stick the layout gives the look drags the same finger
//!   from the same anchor by the clock while it is pushed, faster the farther (`padlook`):
//!   no toggle, and the pointer stays free.
//! - **Gestures.** A trigger bound to a swipe or a macro starts a finger that plays it by
//!   the clock, and the pinch's keys or the mouse wheel move its two fingers (`gestures`).
//! - **Ratio lock.** While the mapping is on and the app has a layout, its toplevels are
//!   locked to the layout's ratio (`sizing::Policy::keys`), whatever their size mode, which
//!   stays stored and applies again once the mapping is off. The lock follows the settings
//!   live ([`Display::sync_key_mapping`]), without a restart.
//! - **Editor.** The title bar menu's "Edit key mapping…", or the Hub's button for a window
//!   without Droiduin's title bar ([`Display::edit_key_mapping`]), opens the editor
//!   (`editor`) over the window's content: drawn here (`overlay`), never by the app, which keeps running below
//!   and gets no input meanwhile. The window's pointer, touches and keys go to the editor
//!   (the title bar keeps working), and the framework is told ([`Event::KeyEditing`]) so it
//!   cancels held gestures and keeps game controllers from the app. Finishing stores the
//!   layout with the content's ratio as it is then and turns the mapping on. Meanwhile it
//!   shows what the user's input does on its controls (`editor::live`): it hears the keys
//!   and buttons go up too, where the controller's sticks are, and, when the look's toggle
//!   key is pressed with nothing selected, the mouse under mouse-look's own lock.
//! - **Hints.** With "Show keys while playing" the bound keys, the joystick, mouse-look's
//!   anchor and the gestures are drawn faintly over the running app.
//!
//! What the editor and the hints show is drawn over the window's content as its overlay
//! (`overlay`, `paint`).

mod editor;
mod gestures;
mod looking;
mod mouselook;
mod overlay;
mod padlook;
mod paint;
mod pinch;
mod play;
mod stick;

use std::{os::fd::OwnedFd, sync::Arc};

use settings::{
    Joystick, KeyLayout, PadStick,
    keymap::{Trigger, mouse_trigger},
};
use smithay_client_toolkit::seat::pointer::{PointerEvent, PointerEventKind};
use wayland_client::Connection;

use super::{
    Display, Event, Pending, State, TouchKind, WindowId, input::monotonic_ms,
    keycode::android_keycode, metrics::SCALE_DENOM, window::Shell,
};
use editor::{Editor, Outcome};

const BTN_LEFT: u32 = 0x110;

/// The touch point ids of the joysticks' fingers ([`STICK_ID`] and the ids above it, one a
/// joystick) and of the look's: negative, which no Wayland touch point is, and far below a
/// key's (`-1 - keyCode`, in the framework and here).
const STICK_ID: i32 = -0x4000_0000;
const LOOK_ID: i32 = STICK_ID - 1;

/// How far a game controller's stick is pushed to pick it in the editor.
const PICK: f32 = 0.5;

/// What a mapped finger does next: up to three touch points, in order.
#[derive(Debug, Default, Clone, Copy, PartialEq)]
pub(super) struct Steps {
    steps: [Option<(TouchKind, (f32, f32))>; 3],
}

impl Steps {
    fn push(&mut self, kind: TouchKind, at: (f32, f32)) {
        if let Some(free) = self.steps.iter_mut().find(|s| s.is_none()) {
            *free = Some((kind, at));
        }
    }

    fn iter(self) -> impl Iterator<Item = (TouchKind, (f32, f32))> {
        self.steps.into_iter().flatten()
    }
}

/// The display's key mapping state.
pub(super) struct KeyMapping {
    /// The open editor, and the toplevel it edits.
    editor: Option<(WindowId, Editor)>,
    /// Keys (evdev codes) whose press the editor took: their releases are not the app's.
    taken: Vec<u32>,
    /// Windows whose overlay is to be recorded again ([`Display::flush_keys`]).
    stale: Vec<WindowId>,
    /// The joysticks' fingers, as the layout's joysticks are numbered.
    sticks: [Stick; Joystick::MAX],
    look: Option<looking::Looking>,
    pad_look: padlook::PadLook,
    gestures: gestures::Gestures,
}

/// One joystick's finger, and the toplevel it touches while it is down.
#[derive(Default)]
struct Stick {
    finger: stick::StickFinger,
    window: WindowId,
}

impl KeyMapping {
    /// `wake`: the display's wake eventfd, for the gestures' clock.
    pub(super) fn new(wake: Arc<OwnedFd>) -> KeyMapping {
        KeyMapping {
            editor: None,
            taken: Vec::new(),
            stale: Vec::new(),
            sticks: Default::default(),
            look: None,
            pad_look: padlook::PadLook::default(),
            gestures: gestures::Gestures::new(wake),
        }
    }
}

/// What a key or game controller button going down is ([`Display::key_tap`]).
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum KeyTap {
    /// A key for the app.
    Key,
    /// The key mapping editor's: nothing for the app.
    Taken,
    /// A finger at this point (content px) of this toplevel.
    Tap { window: WindowId, x: f32, y: f32 },
    /// The key mapping's (a joystick direction, mouse-look's toggle, a key the editor
    /// shows as held): nothing for the app, and its release is to come back
    /// ([`Display::key_up`]).
    Held,
}

/// The smallest whole-number terms of `w : h`.
fn reduced((w, h): (u32, u32)) -> (u32, u32) {
    let (mut a, mut b) = (w.max(1), h.max(1));
    while b != 0 {
        (a, b) = (b, a % b);
    }
    (w.max(1) / a, h.max(1) / a)
}

impl State {
    /// Whether the key mapping editor is open on window `id`.
    pub(super) fn editing_keys(&self, id: WindowId) -> bool {
        self.keys.editor.as_ref().is_some_and(|(w, _)| *w == id)
    }

    /// Whether `id` is a toplevel key mapping applies to: an app window, not an overlay.
    fn takes_keys(&self, id: WindowId) -> bool {
        self.win(id)
            .is_some_and(|w| matches!(w.shell, Shell::Toplevel(_)) && !w.overlay)
    }

    /// Window `id`'s content size, logical.
    fn key_area(&self, id: WindowId) -> (f32, f32) {
        self.win(id).map_or((0.0, 0.0), |w| {
            (w.size.width_logical as f32, w.size.height_logical as f32)
        })
    }

    /// Window `id`'s content size in px.
    fn key_px(&self, id: WindowId) -> (f32, f32) {
        self.win(id).map_or((0.0, 0.0), |w| {
            (w.size.width_px as f32, w.size.height_px as f32)
        })
    }

    /// Touch point `id` of window `window` takes `steps`, as touches the compositor sent.
    fn finger(&mut self, window: WindowId, id: i32, steps: Steps, time_ms: u64) {
        for (kind, (x, y)) in steps.iter() {
            self.events.push_back(Event::Touch {
                window,
                id,
                x,
                y,
                kind,
                time_ms,
            });
        }
    }

    /// Takes the finger of joystick `i` where its keys and the controller's stick put it
    /// now, on toplevel `window` unless it is down already. Without that joystick (the
    /// mapping went off, or the layout lost it) it lifts.
    fn move_stick(&mut self, i: usize, window: WindowId) {
        let s = &mut self.keys.sticks[i];
        if !s.finger.is_down() {
            s.window = window;
        }
        let window = s.window;
        let stick = crate::live_settings::key_mapping_with(|l| l.sticks.get(i).copied());
        let now = monotonic_ms();
        let steps = match stick.flatten() {
            Some(j) => {
                let (center, radius) = j.place(self.key_px(window));
                self.keys.sticks[i].finger.sync(center, radius, now)
            }
            None => self.keys.sticks[i].finger.lift(),
        };
        self.finger(window, STICK_ID + i as i32, steps, now);
        if self.keys.sticks[i].finger.waits() {
            // Its held first move goes by the gestures' clock.
            self.keys.gestures.tick();
        }
    }

    /// Moves the joysticks' fingers whose first move waits, and says whether one still
    /// does.
    fn move_waiting_sticks(&mut self) -> bool {
        for i in 0..Joystick::MAX {
            if self.keys.sticks[i].finger.waits() {
                self.move_stick(i, self.keys.sticks[i].window);
            }
        }
        self.keys.sticks.iter().any(|s| s.finger.waits())
    }

    /// The key mapping's own fingers end: the window lost the keyboard (the keys' releases
    /// won't come), the editor opened, or the mapping went off. The joysticks' fingers,
    /// the look's and the gestures' lift, and mouse-look gives the pointer back.
    pub(super) fn drop_key_fingers(&mut self, conn: &Connection) {
        let now = monotonic_ms();
        for i in 0..Joystick::MAX {
            let steps = self.keys.sticks[i].finger.drop_keys();
            self.finger(self.keys.sticks[i].window, STICK_ID + i as i32, steps, now);
        }
        self.drop_pad_look();
        self.drop_gestures();
        self.drop_look(conn);
        // The editor shows nothing as held any more.
        if let Some((id, editor)) = &mut self.keys.editor {
            let (id, outcome) = (*id, editor.let_go());
            self.editor_did(id, outcome);
        }
    }

    /// A key, a controller button or (under mouse-look's lock) a mouse button, as trigger
    /// `key`, went down or up for the open editor: it binds what is selected, and shows as
    /// held until it goes up.
    fn editor_hold(&mut self, key: i32, down: bool) -> Outcome {
        let Some((id, editor)) = &mut self.keys.editor else {
            return Outcome::Nothing;
        };
        let (id, outcome) = (*id, editor.hold(key, down, monotonic_ms()));
        if editor.waits() {
            self.keys.gestures.tick();
        }
        self.editor_did(id, outcome);
        outcome
    }

    /// The clock for the open editor: what it showed for a while goes. True while
    /// something still waits for it.
    pub(super) fn tick_editor(&mut self) -> bool {
        let Some((id, editor)) = &mut self.keys.editor else {
            return false;
        };
        let (id, outcome, waits) = (*id, editor.tick(monotonic_ms()), editor.waits());
        self.editor_did(id, outcome);
        waits
    }

    /// Takes what an input did to the editor of window `id`.
    fn editor_did(&mut self, id: WindowId, outcome: Outcome) {
        match outcome {
            Outcome::Nothing => {}
            Outcome::Changed => self.keys_stale(id),
            Outcome::Done => self.pending.push((id, Pending::KeysDone)),
        }
    }

    /// A press, drag or release at `at` (content, logical) for the editor of window `id`:
    /// `kind` as a touch point's; `mouse`: the mouse's primary button, not a finger.
    fn editor_point(&mut self, id: WindowId, kind: TouchKind, at: (f32, f32), mouse: bool) {
        let size = self.key_area(id);
        let Some((_, editor)) = &mut self.keys.editor else {
            return;
        };
        editor.clock(monotonic_ms());
        let outcome = match kind {
            TouchKind::Down => editor.press(at, size),
            TouchKind::Motion => editor.motion(at, size),
            TouchKind::Up => editor.release(at, size, mouse),
        };
        self.editor_did(id, outcome);
    }

    /// A pointer event on the content of window `id` while its editor is open.
    pub(super) fn editor_pointer(&mut self, id: WindowId, e: &PointerEvent) {
        let (ox, oy) = self.content_offset_logical(id);
        let at = (
            (e.position.0 - ox as f64) as f32,
            (e.position.1 - oy as f64) as f32,
        );
        let kind = match e.kind {
            PointerEventKind::Press { button, .. } if button == BTN_LEFT => TouchKind::Down,
            PointerEventKind::Release { button, .. } if button == BTN_LEFT => TouchKind::Up,
            PointerEventKind::Motion { .. } => TouchKind::Motion,
            // Another button on the selected marker binds it.
            PointerEventKind::Press { button, .. } => {
                let size = self.key_area(id);
                if let (Some(code), Some((_, editor))) =
                    (mouse_trigger(button), &mut self.keys.editor)
                {
                    let outcome = editor.button(code, at, size);
                    self.editor_did(id, outcome);
                }
                return;
            }
            _ => return,
        };
        self.editor_point(id, kind, at, true);
    }

    /// A touch point at `px` (content px) of window `id` while its editor is open.
    pub(super) fn editor_touch(&mut self, id: WindowId, kind: TouchKind, px: (f32, f32)) {
        let Some(scale) = self.win(id).map(|w| w.size.scale_120.max(1)) else {
            return;
        };
        let logical = SCALE_DENOM as f32 / scale as f32;
        self.editor_point(id, kind, (px.0 * logical, px.1 * logical), false);
    }

    /// A keyboard key (evdev code) for the focused window: true when it is the editor's, as
    /// is the release of a key the editor took.
    pub(super) fn editor_key(&mut self, pressed: bool, code: u32) -> bool {
        if !pressed {
            let Some(i) = self.keys.taken.iter().position(|&c| c == code) else {
                return false;
            };
            self.keys.taken.swap_remove(i);
            self.editor_hold(android_keycode(code), false);
            return true;
        }
        if !self.key_focus.is_some_and(|w| self.editing_keys(w)) {
            return false;
        }
        if !self.keys.taken.contains(&code) {
            self.keys.taken.push(code);
        }
        self.editor_hold(android_keycode(code), true);
        true
    }

    /// The toplevel window `id` is a sub-window of (itself, for a toplevel).
    fn root_of(&self, mut id: WindowId) -> WindowId {
        while let Some(parent) = self.win(id).and_then(|w| w.parent) {
            id = parent;
        }
        id
    }
}

impl Display {
    /// What key (or game controller button) `key`, an Android key code, going down for
    /// window `window` is: the editor's while it is open; while the app's Key mapping is on,
    /// a finger at the key's point, a push of the joystick, mouse-look's toggle or the start
    /// of a gesture, as the key is bound; else a key.
    pub fn key_tap(&mut self, window: WindowId, key: i32) -> KeyTap {
        let s = &mut self.state;
        if s.keys.editor.is_some() {
            let outcome = s.editor_hold(key, true);
            self.flush_chrome();
            // Its release comes back for what it lights, unless it ended the editing.
            return if outcome == Outcome::Done {
                KeyTap::Taken
            } else {
                KeyTap::Held
            };
        }
        let root = s.root_of(window);
        if !s.takes_keys(root) {
            return KeyTap::Key;
        }
        let bound = crate::live_settings::key_mapping_with(|l| (l.trigger(key), l.look));
        match bound {
            Some((Some(Trigger::Tap(x, y)), _)) => {
                let px = s.key_px(root);
                KeyTap::Tap {
                    window: root,
                    x: x * px.0,
                    y: y * px.1,
                }
            }
            Some((Some(Trigger::Stick(i, dir)), _)) => {
                s.keys.sticks[i].finger.press(dir, key);
                s.move_stick(i, root);
                KeyTap::Held
            }
            Some((Some(Trigger::Look), Some(look))) => {
                self.toggle_look(root, look, false);
                KeyTap::Held
            }
            Some((Some(trigger), _)) if s.gesture(root, key, trigger) => KeyTap::Held,
            _ => KeyTap::Key,
        }
    }

    /// Key `key`, which [`Self::key_tap`] held, went up.
    pub fn key_up(&mut self, key: i32) {
        if self.state.editor_hold(key, false) == Outcome::Changed {
            self.flush_chrome();
        }
        let s = &mut self.state;
        for i in 0..Joystick::MAX {
            if s.keys.sticks[i].finger.release(key) {
                s.move_stick(i, s.keys.sticks[i].window);
            }
        }
        s.gesture_key_up(key);
    }

    /// A game controller's sticks moved while window `window` has the keyboard: `at` is the
    /// left stick's x and y, the right stick's and the D-pad hat's, each -1..1 and 0 at
    /// rest. Returns which of them are not the app's (bit 0 the left stick, 1 the right, 2
    /// the hat): those that drive the layout's joysticks or its look, and in the editor
    /// both sticks, and the hat when it was picked for a joystick or the look or drives
    /// one already (its directions are keys to bind otherwise).
    pub fn pad_sticks(&mut self, window: WindowId, at: [f32; 6]) -> u8 {
        let of = |pad: PadStick| match pad {
            PadStick::Left => (at[0], at[1]),
            PadStick::Right => (at[2], at[3]),
            PadStick::Hat => (at[4], at[5]),
        };
        let bit = |pad: PadStick| 1 << pad as u8;
        let s = &mut self.state;
        if let Some((id, editor)) = &mut s.keys.editor {
            let id = *id;
            let pushed = PadStick::ALL
                .into_iter()
                .find(|p| of(*p).0.abs().max(of(*p).1.abs()) > PICK);
            let picked = pushed.and_then(|p| editor.pad(p));
            // Where they are shows on what they drive.
            let moved = editor.pads(PadStick::ALL.map(of), PICK, monotonic_ms());
            let mut taken = bit(PadStick::Left) | bit(PadStick::Right);
            if picked.is_some() || editor.drives(PadStick::Hat) {
                taken |= bit(PadStick::Hat);
            }
            if editor.waits() {
                s.keys.gestures.tick();
            }
            if picked == Some(Outcome::Changed) || moved == Outcome::Changed {
                s.editor_did(id, Outcome::Changed);
                self.flush_chrome();
            }
            return taken;
        }
        let root = s.root_of(window);
        // Each joystick's push (none: at rest), and the look's stick.
        let mut pushes = [None; Joystick::MAX];
        let mut look = None;
        if s.takes_keys(root) {
            crate::live_settings::key_mapping_with(|l| {
                for (push, j) in pushes.iter_mut().zip(&l.sticks) {
                    *push = j.pad.map(|pad| (pad, j.pushed(of(pad))));
                }
                look = l.look.and_then(|l| l.pad);
            });
        }
        let mut taken = 0;
        for (i, push) in pushes.into_iter().enumerate() {
            taken |= push.map_or(0, |(pad, _)| bit(pad));
            if s.keys.sticks[i]
                .finger
                .set_pad(push.map_or((0.0, 0.0), |(_, at)| at))
            {
                s.move_stick(i, root);
            }
        }
        s.pad_look(root, look.map_or((0.0, 0.0), of));
        taken | look.map_or(0, bit)
    }

    /// Follows the app's key mapping settings as they are now: locks its toplevels to its
    /// layout's ratio while the mapping is on (a floating window takes the shape at once, as
    /// a live resize), and shows or hides the hints.
    pub fn sync_key_mapping(&mut self) {
        let (layout, _) = crate::live_settings::key_mapping();
        let ratio = layout.map(|l| l.ratio);
        if ratio.is_none() {
            self.state.drop_key_fingers(&self.conn);
        }
        for id in 0..self.state.windows.len() as WindowId {
            if !self.state.takes_keys(id) {
                continue;
            }
            if let Some(w) = self.state.win_mut(id)
                && w.policy.keys != ratio
            {
                w.policy.keys = ratio;
                self.state.relabel(id);
                self.relock(id, true, None, "key mapping");
            }
            self.state.keys_stale(id);
        }
        self.flush_chrome();
    }

    /// Opens the key mapping editor on toplevel `id` (the title bar menu's item), with the
    /// app's layout as it is stored.
    pub(super) fn edit_keys(&mut self, id: WindowId) {
        if self.state.keys.editor.is_some() || !self.state.takes_keys(id) {
            return;
        }
        // Before the app hears of the editor: its fingers lift as fingers do.
        self.state.drop_key_fingers(&self.conn);
        let layout = crate::live_settings::key_layout();
        self.state.keys.editor = Some((id, Editor::new(layout.as_ref())));
        self.state.events.push_back(Event::KeyEditing {
            window: id,
            editing: true,
        });
        self.state.keys_stale(id);
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {id}: key mapping editor open");
        }
    }

    /// Opens the key mapping editor on the app's window, asked for from outside it (the
    /// Hub's button, for a window without Droiduin's title bar and its menu): the toplevel
    /// with the keyboard, else the app's first.
    pub fn edit_key_mapping(&mut self) {
        let s = &self.state;
        let focused = s.key_focus.map(|w| s.root_of(w));
        let id = focused
            .into_iter()
            .chain(0..s.windows.len() as WindowId)
            .find(|id| s.takes_keys(*id));
        if let Some(id) = id {
            self.edit_keys(id);
            self.flush_chrome();
        }
    }

    /// The editor of toplevel `id` finished: stores its keys with the content's ratio now,
    /// turns the app's Key mapping on when it has keys, and locks the window to the ratio.
    pub(super) fn finish_key_editing(&mut self, id: WindowId) {
        if !self.state.editing_keys(id) {
            return;
        }
        // Mouse look tried out over the editor ends with it.
        self.state.drop_look(&self.conn);
        let Some((_, editor)) = self.state.keys.editor.take() else {
            return;
        };
        self.state.events.push_back(Event::KeyEditing {
            window: id,
            editing: false,
        });
        let ratio = self.state.win(id).map_or((1, 1), |w| {
            reduced((w.size.width_logical, w.size.height_logical))
        });
        let layout: KeyLayout = editor.layout(ratio);
        let bound = !layout.is_empty();
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: window {id}: key mapping saved: {}",
                layout.format()
            );
        }
        let stored = crate::live_settings::set_key_layout(layout).and_then(|()| {
            if bound {
                crate::live_settings::set_key_mapping(true)
            } else {
                Ok(())
            }
        });
        if let Err(e) = stored {
            eprintln!("E/droiduin: storing the key mapping: {e}");
        }
        self.sync_key_mapping();
    }

    /// Window `id` is going away: its editor goes with it, unsaved.
    pub(super) fn forget_keys(&mut self, id: WindowId) {
        if self.state.keys.editor.take_if(|(w, _)| *w == id).is_some() {
            // The app's other windows get their input again.
            self.state.events.push_back(Event::KeyEditing {
                window: id,
                editing: false,
            });
        }
        self.state.keys.stale.retain(|w| *w != id);
        for s in &mut self.state.keys.sticks {
            if s.window == id {
                // Nothing is left to lift it from.
                s.finger.drop_keys();
            }
        }
        self.state.keys.pad_look.forget(id);
        self.state.keys.gestures.forget(id);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_saved_ratio_is_in_lowest_terms() {
        assert_eq!(reduced((450, 800)), (9, 16));
        assert_eq!(reduced((1024, 576)), (16, 9));
        assert_eq!(reduced((437, 777)), (437, 777));
        assert_eq!(reduced((0, 5)), (1, 5));
    }
}
