//! Key mapping in the display: the app's keys bound to points of its window
//! (`settings::keymap`), for games made for touchscreens.
//!
//! - **Taps.** The framework asks for each key and game controller button that goes down
//!   ([`Display::key_tap`]): a bound one, while the app's Key mapping is on, is a finger at its
//!   point (the layout's fractions of the content, in px) instead of a key event. The
//!   framework holds and lifts the finger (`droiduin.display.KeyTaps`), on the touch path
//!   real touches take. The point is in the app's toplevel whatever sub-window has the
//!   keyboard, as a finger on a phone's screen.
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
//! - **Hints.** With "Show keys while playing" the bound keys are drawn faintly over the
//!   running app.
//!
//! The overlay is a picture in the content's px that the render thread draws over each frame
//! (`Renderer::set_cover`), recorded again when the window's size, the editor or the settings
//! change.

mod editor;
mod paint;

use settings::{KeyLayout, keymap::key_label};
use smithay_client_toolkit::seat::pointer::{PointerEvent, PointerEventKind};

use super::{
    Display, Event, Pending, State, TouchKind, WindowId, keycode::android_keycode,
    metrics::SCALE_DENOM, window::Shell,
};
use editor::{Editor, Outcome};

const BTN_LEFT: u32 = 0x110;

/// The display's key mapping state.
#[derive(Default)]
pub(super) struct KeyMapping {
    /// The open editor, and the toplevel it edits.
    editor: Option<(WindowId, Editor)>,
    /// Keys (evdev codes) whose press the editor took: their releases are not the app's.
    taken: Vec<u32>,
    /// Windows whose overlay is to be recorded again ([`Display::flush_keys`]).
    stale: Vec<WindowId>,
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
    /// `kind` as a touch point's.
    fn editor_point(&mut self, id: WindowId, kind: TouchKind, at: (f32, f32)) {
        let size = self.key_area(id);
        let Some((_, editor)) = &mut self.keys.editor else {
            return;
        };
        let outcome = match kind {
            TouchKind::Down => editor.press(at, size),
            TouchKind::Motion => editor.motion(at, size),
            TouchKind::Up => editor.release(at, size),
        };
        self.editor_did(id, outcome);
    }

    /// A pointer event on the content of window `id` while its editor is open.
    pub(super) fn editor_pointer(&mut self, id: WindowId, e: &PointerEvent) {
        let kind = match e.kind {
            PointerEventKind::Press { button, .. } if button == BTN_LEFT => TouchKind::Down,
            PointerEventKind::Release { button, .. } if button == BTN_LEFT => TouchKind::Up,
            PointerEventKind::Motion { .. } => TouchKind::Motion,
            _ => return,
        };
        let (ox, oy) = self.content_offset_logical(id);
        let at = (
            (e.position.0 - ox as f64) as f32,
            (e.position.1 - oy as f64) as f32,
        );
        self.editor_point(id, kind, at);
    }

    /// A touch point at `px` (content px) of window `id` while its editor is open.
    pub(super) fn editor_touch(&mut self, id: WindowId, kind: TouchKind, px: (f32, f32)) {
        let Some(scale) = self.win(id).map(|w| w.size.scale_120.max(1)) else {
            return;
        };
        let logical = SCALE_DENOM as f32 / scale as f32;
        self.editor_point(id, kind, (px.0 * logical, px.1 * logical));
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
        let marker = |t: settings::KeyTap, selected| paint::Marker {
            at: (t.x * size.0, t.y * size.1),
            label: if t.key == 0 {
                String::new()
            } else {
                key_label(t.key)
            },
            selected,
        };
        if let Some((_, editor)) = self.keys.editor.as_ref().filter(|(w, _)| *w == id) {
            return Some(paint::Look {
                size,
                markers: editor.markers().map(|(t, s)| marker(t, s)).collect(),
                editing: Some(editor.done_pressed()),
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
    /// window `window` is: the editor's while it is open, a finger at the key's point while
    /// the app's Key mapping is on and the key is bound, else a key.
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
        let Some(size) = s.win(root).map(|w| w.size) else {
            return KeyTap::Key;
        };
        let (layout, _) = crate::live_settings::key_mapping();
        let px = (size.width_px as f32, size.height_px as f32);
        match layout.and_then(|l| l.point(key, px)) {
            Some((x, y)) => KeyTap::Tap { window: root, x, y },
            None => KeyTap::Key,
        }
    }

    /// Follows the app's key mapping settings as they are now: locks its toplevels to its
    /// layout's ratio while the mapping is on (a floating window takes the shape at once, as
    /// a live resize), and shows or hides the hints.
    pub fn sync_key_mapping(&mut self) {
        let (layout, _) = crate::live_settings::key_mapping();
        let ratio = layout.map(|l| l.ratio);
        for id in 0..self.state.windows.len() as WindowId {
            if !self.state.takes_keys(id) {
                continue;
            }
            if let Some(w) = self.state.win_mut(id)
                && w.policy.keys != ratio
            {
                w.policy.keys = ratio;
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
        let bound = !layout.taps.is_empty();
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
