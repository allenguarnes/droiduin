//! Key mapping in the display: the app's keys bound to points of its window
//! (`settings::keymap`), for games made for touchscreens.
//!
//! - **Taps.** The framework asks for each key and game controller button that goes down
//!   ([`Display::key_tap`]): a bound one, while the app's Key mapping is on, is a finger at its
//!   point (the layout's fractions of the content, in px) instead of a key event. The
//!   framework holds and lifts the finger (`droiduin.display.KeyTaps`), on the touch path
//!   real touches take. The point is in the app's toplevel whatever sub-window has the
//!   keyboard, as a finger on a phone's screen.
//! - **Joystick.** A key bound to a direction of the layout's joystick, or a game
//!   controller's stick that drives it ([`Display::pad_sticks`]), drags one finger around the
//!   joystick's center (`stick`). The finger is made here, as touch events on the path real
//!   touches take; the framework only says when the key comes up ([`Display::key_up`]).
//! - **Mouse-look.** The layout's toggle key locks the pointer on the window (`capture`) and
//!   the mouse's relative motion drags a finger from the layout's anchor (`mouselook`), until
//!   the key, Ctrl+Shift+Esc, the window losing the keyboard or the editor ends it. While it
//!   is on, mouse buttons bound to points are fingers there, and nothing else of the mouse
//!   reaches the app.
//! - **Ratio lock.** While the mapping is on and the app has a layout, its toplevels are
//!   locked to the layout's ratio (`sizing::Policy::keys`), whatever their size mode, which
//!   stays stored and applies again once the mapping is off. The lock follows the settings
//!   live ([`Display::sync_key_mapping`]), without a restart.
//! - **Editor.** The title bar menu's "Edit key mapping…" opens the editor (`editor`) over
//!   the window's content: drawn here (`paint`), never by the app, which keeps running below
//!   and gets no input meanwhile. The window's pointer, touches and keys go to the editor
//!   (the title bar keeps working), and the framework is told ([`Event::KeyEditing`]) so it
//!   cancels held gestures and keeps game controllers from the app. Finishing stores the
//!   layout with the content's ratio as it is then and turns the mapping on.
//! - **Hints.** With "Show keys while playing" the bound keys, the joystick and mouse-look's
//!   anchor are drawn faintly over the running app.
//!
//! The overlay is a picture in the content's px that the render thread draws over each frame
//! (`Renderer::set_cover`), recorded again when the window's size, the editor or the settings
//! change.

mod editor;
mod mouselook;
mod paint;
mod stick;

use settings::{
    KeyLayout, MouseLook, PadStick,
    keymap::{Trigger, key_label, mouse_trigger},
};
use smithay_client_toolkit::seat::pointer::{PointerEvent, PointerEventKind};
use wayland_client::Connection;

use super::{
    Display, Event, Pending, State, TouchKind, WindowId, input::monotonic_ms,
    keycode::android_keycode, metrics::SCALE_DENOM, window::Shell,
};
use editor::{Editor, Outcome};

const BTN_LEFT: u32 = 0x110;

/// The touch point ids of the joystick's finger and of mouse-look's: negative, which no
/// Wayland touch point is, and far below a key's (`-1 - keyCode`, in the framework and
/// here).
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

/// Mouse-look from its toggle until it ends: asked for, then on once the compositor locks
/// the pointer.
struct Looking {
    window: WindowId,
    /// The layout's mouse-look as it was turned on.
    config: MouseLook,
    finger: mouselook::LookFinger,
    /// The mouse buttons held as fingers: their trigger and point (content px).
    taps: Vec<(i32, (f32, f32))>,
}

/// The display's key mapping state.
#[derive(Default)]
pub(super) struct KeyMapping {
    /// The open editor, and the toplevel it edits.
    editor: Option<(WindowId, Editor)>,
    /// Keys (evdev codes) whose press the editor took: their releases are not the app's.
    taken: Vec<u32>,
    /// Windows whose overlay is to be recorded again ([`Display::flush_keys`]).
    stale: Vec<WindowId>,
    /// The joystick's finger, and the toplevel it touches while it is down.
    stick: stick::StickFinger,
    stick_window: WindowId,
    look: Option<Looking>,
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
    /// The key mapping's (a joystick direction, mouse-look's toggle): nothing for the app,
    /// and its release is to come back ([`Display::key_up`]).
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

    /// Takes the joystick's finger where its keys and the controller's stick put it now, on
    /// toplevel `window` unless it is down already. Without a joystick (the mapping went
    /// off) it lifts.
    fn move_stick(&mut self, window: WindowId) {
        if !self.keys.stick.is_down() {
            self.keys.stick_window = window;
        }
        let window = self.keys.stick_window;
        let stick = crate::live_settings::key_mapping_with(|l| l.stick).flatten();
        let steps = match stick {
            Some(s) => {
                let (center, radius) = s.place(self.key_px(window));
                self.keys.stick.sync(center, radius)
            }
            None => self.keys.stick.lift(),
        };
        self.finger(window, STICK_ID, steps, monotonic_ms());
    }

    /// The mouse moved by `by` (the device's counts) at `time_ms` while mouse-look has the
    /// pointer.
    pub(super) fn look_motion(&mut self, by: (f32, f32), time_ms: u64) {
        let Some(l) = &self.keys.look else {
            return;
        };
        let window = l.window;
        let Some(size) = self.win(window).map(|w| w.size) else {
            return;
        };
        let px = (size.width_px as f32, size.height_px as f32);
        // Finger travel in logical units per count, so a turn is as long at any scale.
        let k = l.config.sensitivity * size.scale_120.max(1) as f32 / SCALE_DENOM as f32;
        let (anchor, reach) = l.config.place(px);
        let area = mouselook::Area {
            anchor,
            reach,
            size: px,
        };
        let Some(l) = &mut self.keys.look else {
            return;
        };
        let steps = l.finger.motion((by.0 * k, by.1 * k), time_ms, &area);
        self.finger(window, LOOK_ID, steps, time_ms);
    }

    /// Mouse button `button` (evdev) went down or up while mouse-look has the pointer: a
    /// finger at its point when it is bound to one, and nothing for the app either way.
    pub(super) fn look_button(&mut self, button: u32, down: bool, time_ms: u64) {
        let Some(code) = mouse_trigger(button) else {
            return;
        };
        let Some(window) = self.keys.look.as_ref().map(|l| l.window) else {
            return;
        };
        let px = self.key_px(window);
        let Some(l) = &mut self.keys.look else {
            return;
        };
        let held = l.taps.iter().position(|(c, _)| *c == code);
        let (kind, at) = match (down, held) {
            (true, None) => {
                let point = crate::live_settings::key_mapping_with(|l| l.trigger(code));
                let Some(Some(Trigger::Tap(x, y))) = point else {
                    return;
                };
                let at = (x * px.0, y * px.1);
                l.taps.push((code, at));
                (TouchKind::Down, at)
            }
            (false, Some(i)) => (TouchKind::Up, l.taps.swap_remove(i).1),
            _ => return,
        };
        self.events.push_back(Event::Touch {
            window,
            id: -1 - code,
            x: at.0,
            y: at.1,
            kind,
            time_ms,
        });
    }

    /// The pointer lock of mouse-look on `window` is gone (`capture`): its fingers lift.
    pub(super) fn look_ended(&mut self, window: WindowId) {
        let Some(mut l) = self.keys.look.take_if(|l| l.window == window) else {
            return;
        };
        let now = monotonic_ms();
        let steps = l.finger.lift();
        self.finger(window, LOOK_ID, steps, now);
        for (code, (x, y)) in l.taps {
            self.events.push_back(Event::Touch {
                window,
                id: -1 - code,
                x,
                y,
                kind: TouchKind::Up,
                time_ms: now,
            });
        }
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {window}: mouse look off");
        }
    }

    /// The key mapping's own fingers end: the window lost the keyboard (the keys' releases
    /// won't come), the editor opened, or the mapping went off. The joystick's finger
    /// lifts, and mouse-look gives the pointer back.
    pub(super) fn drop_key_fingers(&mut self, conn: &Connection) {
        let steps = self.keys.stick.drop_keys();
        self.finger(self.keys.stick_window, STICK_ID, steps, monotonic_ms());
        self.drop_look(conn);
    }

    /// Mouse-look ends, if it is on or asked for: the pointer is free again.
    fn drop_look(&mut self, conn: &Connection) {
        if let Some(window) = self.keys.look.as_ref().map(|l| l.window) {
            // Ends it through `look_ended`, as every end of the lock does.
            self.release_capture(conn, Some(window));
        }
    }

    /// Window `id`'s overlay is to be recorded again.
    pub(super) fn keys_stale(&mut self, id: WindowId) {
        if !self.keys.stale.contains(&id) {
            self.keys.stale.push(id);
        }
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
            let taken = self.keys.taken.iter().position(|&c| c == code);
            return taken.map(|i| self.keys.taken.swap_remove(i)).is_some();
        }
        let Some(id) = self.key_focus.filter(|&w| self.editing_keys(w)) else {
            return false;
        };
        if !self.keys.taken.contains(&code) {
            self.keys.taken.push(code);
        }
        if let Some((_, editor)) = &mut self.keys.editor {
            let outcome = editor.key(android_keycode(code));
            self.editor_did(id, outcome);
        }
        true
    }

    /// What is drawn over window `id`'s content: its editor, or the bound keys as hints.
    fn key_look(&self, id: WindowId) -> Option<paint::Look> {
        let size = self.key_area(id);
        let name = |key: i32| {
            if key == 0 {
                String::new()
            } else {
                key_label(key)
            }
        };
        let marker = |t: settings::KeyTap, selected| paint::Marker {
            at: (t.x * size.0, t.y * size.1),
            label: name(t.key),
            selected,
        };
        let stick = |s: settings::Joystick, next: Option<usize>, selected| {
            let (at, radius) = s.place(size);
            paint::Stick {
                at,
                radius,
                keys: s.keys.map(name),
                pad: s.pad.map_or("", PadStick::label),
                selected,
                next,
            }
        };
        let anchor = |l: MouseLook, selected| {
            let (at, reach) = l.place(size);
            paint::Anchor {
                at,
                reach,
                key: name(l.toggle),
                sensitivity: l.sensitivity,
                selected,
            }
        };
        if let Some((_, editor)) = self.keys.editor.as_ref().filter(|(w, _)| *w == id) {
            return Some(paint::Look {
                size,
                markers: editor.markers().map(|(t, s)| marker(t, s)).collect(),
                stick: editor
                    .stick()
                    .map(|(s, next)| stick(s, next, next.is_some())),
                anchor: editor.look().map(|(l, selected)| anchor(l, selected)),
                editing: Some(editor.pressed()),
            });
        }
        if !self.takes_keys(id) {
            return None;
        }
        let (layout, hints) = crate::live_settings::key_mapping();
        let layout = layout.filter(|_| hints)?;
        Some(paint::Look {
            size,
            markers: layout.taps.iter().map(|t| marker(*t, false)).collect(),
            stick: layout.stick.map(|s| stick(s, None, false)),
            anchor: layout.look.map(|l| anchor(l, false)),
            editing: None,
        })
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
    /// a finger at the key's point, a push of the joystick or mouse-look's toggle, as the
    /// key is bound; else a key.
    pub fn key_tap(&mut self, window: WindowId, key: i32) -> KeyTap {
        let s = &mut self.state;
        if let Some((id, editor)) = &mut s.keys.editor {
            let id = *id;
            let outcome = editor.key(key);
            s.editor_did(id, outcome);
            self.flush_chrome();
            return KeyTap::Taken;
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
            Some((Some(Trigger::Stick(dir)), _)) => {
                s.keys.stick.press(dir, key);
                s.move_stick(root);
                KeyTap::Held
            }
            Some((Some(Trigger::Look), Some(look))) => {
                self.toggle_look(root, look);
                KeyTap::Held
            }
            _ => KeyTap::Key,
        }
    }

    /// Key `key`, which [`Self::key_tap`] held, went up.
    pub fn key_up(&mut self, key: i32) {
        let s = &mut self.state;
        if s.keys.stick.release(key) {
            s.move_stick(s.keys.stick_window);
        }
    }

    /// A game controller's sticks moved while window `window` has the keyboard: `at` is the
    /// left stick's x and y, the right stick's and the D-pad hat's, each -1..1 and 0 at
    /// rest. Returns which of them are not the app's (bit 0 the left stick, 1 the right, 2
    /// the hat): the one that drives the layout's joystick, and in the editor both sticks,
    /// and the hat when it was picked for the joystick (its directions are keys to bind
    /// otherwise).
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
            let pushed = [PadStick::Left, PadStick::Right, PadStick::Hat]
                .into_iter()
                .find(|p| of(*p).0.abs().max(of(*p).1.abs()) > PICK);
            let sticks = bit(PadStick::Left) | bit(PadStick::Right);
            let Some(outcome) = pushed.and_then(|p| editor.pad(p)) else {
                return sticks;
            };
            s.editor_did(id, outcome);
            self.flush_chrome();
            return sticks | bit(PadStick::Hat);
        }
        let root = s.root_of(window);
        let pad = crate::live_settings::key_mapping_with(|l| l.stick.and_then(|j| j.pad))
            .flatten()
            .filter(|_| s.takes_keys(root));
        if s.keys.stick.set_pad(pad.map_or((0.0, 0.0), of)) {
            s.move_stick(root);
        }
        pad.map_or(0, bit)
    }

    /// Mouse-look's toggle key went down for toplevel `root`: turns it on (the pointer is
    /// locked on the window once the compositor grants it), or off.
    fn toggle_look(&mut self, root: WindowId, config: MouseLook) {
        if self.state.keys.look.is_some() {
            self.state.drop_look(&self.conn);
            return;
        }
        if self.lock_pointer(root, true) {
            self.state.keys.look = Some(Looking {
                window: root,
                config,
                finger: mouselook::LookFinger::default(),
                taps: Vec::new(),
            });
        } else if crate::run::verbose() {
            eprintln!("I/droiduin: window {root}: mouse look: the pointer can't be locked here");
        }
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

    /// The editor of toplevel `id` finished: stores its keys with the content's ratio now,
    /// turns the app's Key mapping on when it has keys, and locks the window to the ratio.
    pub(super) fn finish_key_editing(&mut self, id: WindowId) {
        let Some((_, editor)) = self.state.keys.editor.take_if(|(w, _)| *w == id) else {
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
        if self.state.keys.stick_window == id {
            // Nothing is left to lift it from.
            self.state.keys.stick.drop_keys();
        }
    }

    /// Records the overlays of windows whose look changed and hands them to the render
    /// thread.
    pub(super) fn flush_keys(&mut self) {
        for id in std::mem::take(&mut self.state.keys.stale) {
            let look = self.state.key_look(id);
            let Some(w) = self.state.win_mut(id) else {
                continue;
            };
            if look.is_none() && !w.key_cover {
                continue;
            }
            w.key_cover = look.is_some();
            let scale = w.size.scale_120 as f32 / SCALE_DENOM as f32;
            let configured = w.configured;
            let picture = look.and_then(|l| paint::picture(&l, scale));
            self.renderer.set_cover(id, picture);
            if configured && let Some((size, layout)) = self.state.frame_target(id) {
                self.renderer.redraw(id, size, layout);
            }
        }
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
