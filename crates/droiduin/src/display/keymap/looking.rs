//! Mouse-look in the display, from its toggle until it ends: the pointer locked on the
//! window (`capture`), the mouse's relative motion dragging mouse-look's finger
//! (`mouselook`), and the mouse buttons as triggers.
//!
//! While it is on, a mouse button bound to a point is a finger there, one bound to a
//! gesture starts it, and nothing else of the mouse reaches the app. A button that was
//! already down for the app when the pointer locked is the exception: its release is still
//! the app's, which would otherwise hold that button for good.
//!
//! Over the key mapping editor it is tried out, not played ([`Looking::preview`]): the
//! editor shows where the finger would be and which buttons are held (`editor::live`), and
//! no finger reaches the app.

use settings::{
    MouseLook,
    keymap::{Trigger, mouse_trigger},
};
use wayland_client::Connection;

use super::{LOOK_ID, mouselook};
use crate::display::{
    Display, Event, State, TouchKind, WindowId, input::monotonic_ms, metrics::SCALE_DENOM,
};

/// Mouse-look from its toggle until it ends: asked for, then on once the compositor locks
/// the pointer.
pub(super) struct Looking {
    pub(super) window: WindowId,
    /// The layout's mouse-look as it was turned on.
    config: MouseLook,
    pub(super) finger: mouselook::LookFinger,
    /// The mouse buttons held as fingers: their trigger and point (content px).
    taps: Vec<(i32, (f32, f32))>,
    /// The mouse buttons (evdev) that went down since the pointer locked: their releases
    /// are mouse-look's too.
    pressed: Vec<u32>,
    /// Tried out over the editor, which shows what it would do: nothing reaches the app.
    preview: bool,
}

impl State {
    /// The mouse moved by `by` (the device's counts) at `time_ms` while mouse-look has the
    /// pointer.
    pub(in crate::display) fn look_motion(&mut self, by: (f32, f32), time_ms: u64) {
        let Some(l) = &self.keys.look else {
            return;
        };
        let window = l.window;
        let Some(size) = self.win(window).map(|w| w.size) else {
            return;
        };
        let px = (size.width_px as f32, size.height_px as f32);
        // Finger travel in logical units per count, so a turn is as long at any scale.
        let k = size.scale_120.max(1) as f32 / SCALE_DENOM as f32;
        let by = l.config.turn((by.0 * k, by.1 * k));
        let (anchor, reach) = l.config.place(px);
        let area = mouselook::Area {
            anchor,
            reach,
            size: px,
        };
        let Some(l) = &mut self.keys.look else {
            return;
        };
        let steps = l.finger.motion(by, time_ms, &area);
        if !l.preview {
            self.finger(window, LOOK_ID, steps, time_ms);
        } else if let (Some((_, at)), Some((id, editor))) =
            (steps.iter().last(), &mut self.keys.editor)
        {
            let from = (
                (at.0 - anchor.0) / reach.max(1.0),
                (at.1 - anchor.1) / reach.max(1.0),
            );
            let (id, outcome) = (*id, editor.look_finger(from, time_ms, mouselook::IDLE_MS));
            self.keys.gestures.tick();
            self.editor_did(id, outcome);
        }
    }

    /// Mouse button `button` (evdev) went down or up while mouse-look has the pointer: a
    /// finger at its point or a gesture when it is bound to one, and nothing for the app.
    /// False for the release of a button that went down before the pointer locked: that
    /// press was the app's, and so is its release.
    pub(in crate::display) fn look_button(
        &mut self,
        button: u32,
        down: bool,
        time_ms: u64,
    ) -> bool {
        let Some(l) = &mut self.keys.look else {
            return true;
        };
        let window = l.window;
        if down {
            if !l.pressed.contains(&button) {
                l.pressed.push(button);
            }
        } else {
            match l.pressed.iter().position(|b| *b == button) {
                Some(i) => l.pressed.swap_remove(i),
                None => return false,
            };
        }
        let Some(code) = mouse_trigger(button) else {
            return true;
        };
        if l.preview {
            self.editor_hold(code, down);
            return true;
        }
        if !down {
            self.gesture_key_up(code);
        }
        let px = self.key_px(window);
        let Some(l) = &mut self.keys.look else {
            return true;
        };
        let held = l.taps.iter().position(|(c, _)| *c == code);
        let (kind, at) = match (down, held) {
            (true, None) => {
                match crate::live_settings::key_mapping_with(|l| l.trigger(code)).flatten() {
                    Some(Trigger::Tap(x, y)) => {
                        let at = (x * px.0, y * px.1);
                        l.taps.push((code, at));
                        (TouchKind::Down, at)
                    }
                    Some(trigger) => {
                        self.gesture(window, code, trigger);
                        return true;
                    }
                    None => return true,
                }
            }
            (false, Some(i)) => (TouchKind::Up, l.taps.swap_remove(i).1),
            _ => return true,
        };
        self.events.push_back(Event::Touch {
            window,
            id: -1 - code,
            x: at.0,
            y: at.1,
            kind,
            time_ms,
        });
        true
    }

    /// The pointer lock of mouse-look on `window` is gone (`capture`): its fingers lift.
    pub(in crate::display) fn look_ended(&mut self, window: WindowId) {
        let Some(mut l) = self.keys.look.take_if(|l| l.window == window) else {
            return;
        };
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {window}: mouse look off");
        }
        if l.preview {
            if let Some((id, editor)) = &mut self.keys.editor {
                let (id, outcome) = (*id, editor.set_looking(false));
                self.editor_did(id, outcome);
            }
            return;
        }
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
    }

    /// Mouse-look ends, if it is on or asked for: the pointer is free again.
    pub(super) fn drop_look(&mut self, conn: &Connection) {
        if let Some(window) = self.keys.look.as_ref().map(|l| l.window) {
            // Ends it through `look_ended`, as every end of the lock does.
            self.release_capture(conn, Some(window));
        }
    }
}

impl Display {
    /// Mouse-look's toggle key went down for toplevel `root`: turns it on (the pointer is
    /// locked on the window once the compositor grants it), or off. `preview`: over the
    /// editor, to try it out.
    pub(super) fn toggle_look(&mut self, root: WindowId, config: MouseLook, preview: bool) {
        if self.state.keys.look.is_some() {
            self.state.drop_look(&self.conn);
            return;
        }
        if self.lock_pointer(root, true) {
            // One finger looks: the mouse has it from here, and a pushed stick moves it too.
            self.state.drop_pad_look();
            self.state.keys.look = Some(Looking {
                window: root,
                config,
                finger: mouselook::LookFinger::default(),
                taps: Vec::new(),
                pressed: Vec::new(),
                preview,
            });
        } else if crate::run::verbose() {
            eprintln!("I/droiduin: window {root}: mouse look: the pointer can't be locked here");
        }
    }
}
